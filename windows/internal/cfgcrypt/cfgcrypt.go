package cfgcrypt

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/base64"
	"strings"
)

const magic = "IUENC1:"

// 32-byte AES key — same as Android/admin app
var key = []byte{
	0x49, 0x55, 0x6b, 0x37, 0x51, 0x2d, 0x39, 0x66, 0x5a, 0x31, 0x78, 0x43, 0x76, 0x4e, 0x38, 0x77,
	0x62, 0x47, 0x33, 0x6a, 0x4d, 0x35, 0x70, 0x59, 0x32, 0x72, 0x44, 0x38, 0x51, 0x74, 0x4c, 0x30,
}

// IsEncrypted checks if a string is CfgCrypt-encrypted.
func IsEncrypted(s string) bool {
	return strings.HasPrefix(strings.TrimSpace(s), magic)
}

// Encrypt encrypts plaintext using AES-256-GCM with the shared app key.
func Encrypt(text string) (string, error) {
	block, err := aes.NewCipher(key)
	if err != nil {
		return "", err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return "", err
	}
	iv := make([]byte, 12)
	if _, err := rand.Read(iv); err != nil {
		return "", err
	}
	ct := gcm.Seal(nil, iv, []byte(text), nil)
	blob := append(iv, ct...)
	return magic + base64.StdEncoding.EncodeToString(blob), nil
}

// Decrypt decrypts a CfgCrypt-encrypted string. Returns empty string on failure.
func Decrypt(s string) string {
	s = strings.TrimSpace(s)
	if !strings.HasPrefix(s, magic) {
		return ""
	}
	blob, err := base64.StdEncoding.DecodeString(s[len(magic):])
	if err != nil {
		// try RawStd and URL variants
		blob, err = base64.RawStdEncoding.DecodeString(s[len(magic):])
		if err != nil {
			return ""
		}
	}
	if len(blob) < 12+16 {
		return ""
	}
	iv := blob[:12]
	ct := blob[12:]
	block, err := aes.NewCipher(key)
	if err != nil {
		return ""
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return ""
	}
	plain, err := gcm.Open(nil, iv, ct, nil)
	if err != nil {
		return ""
	}
	return string(plain)
}

// Open returns plaintext: decrypts if encrypted, otherwise returns input unchanged.
func Open(s string) string {
	if IsEncrypted(s) {
		if d := Decrypt(s); d != "" {
			return d
		}
	}
	return s
}

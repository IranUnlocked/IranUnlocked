package activation

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/sha256"
	"encoding/base64"
	"errors"
	"fmt"
	"math/big"
	"runtime"
	"strings"
	"time"

	"golang.org/x/sys/windows/registry"
)

// ECDSA P-256 public key (SPKI base64) — same as Android app's Activation.PUBLIC_KEY
const publicKeySPKI = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEHOrGiM5hKzJYnZdQJjg+9KyBYU/GAmryhoGwfp/E9+runR9ez4KayUxB9BCO3wX68GJn9gnIBQ9QzFB4NnbRsQ=="

// Crockford Base32 alphabet — same as Android
const crockford = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

const packageName = "com.iranunlocked.vpn"

type ActivationInfo struct {
	DeviceID string
	Days     int
	Expiry   time.Time
}

// DeviceBytes returns the 6-byte device fingerprint, using the same algorithm as Android:
// SHA-256("IranUnlocked-device:" + stableId + ":com.iranunlocked.vpn")[:6]
func DeviceBytes() []byte {
	id := getStableID()
	msg := "IranUnlocked-device:" + id + ":" + packageName
	h := sha256.Sum256([]byte(msg))
	return h[:6]
}

// DeviceCode returns the 10-char Crockford base32 code, same as Android's Activation.deviceCode()
func DeviceCode() string {
	bytes := DeviceBytes()
	// Convert 6 bytes (48 bits) to Crockford base32 (10 chars × 5 bits = 50 bits, top 2 bits zero)
	val := new(big.Int).SetBytes(bytes)
	chars := make([]byte, 10)
	mask := big.NewInt(31)
	for i := 9; i >= 0; i-- {
		idx := new(big.Int).And(val, mask).Int64()
		chars[i] = crockford[idx]
		val.Rsh(val, 5)
	}
	return string(chars)
}

// FormatDeviceCode returns "XXXXX-XXXXX" format
func FormatDeviceCode() string {
	code := DeviceCode()
	if len(code) >= 10 {
		return code[:5] + "-" + code[5:]
	}
	return code
}

// getStableID returns a stable per-machine identifier (Windows MachineGuid)
func getStableID() string {
	if runtime.GOOS != "windows" {
		return "dev-mode"
	}
	k, err := registry.OpenKey(registry.LOCAL_MACHINE,
		`SOFTWARE\Microsoft\Cryptography`, registry.READ)
	if err == nil {
		defer k.Close()
		val, _, err := k.GetStringValue("MachineGuid")
		if err == nil && val != "" {
			return val
		}
	}
	return "unknown"
}

// Verify checks an IU-... activation code against this device.
// Uses the same ECDSA verification as Android's Activation.verify()
func Verify(code string) (*ActivationInfo, error) {
	code = strings.TrimSpace(code)
	if code == "" {
		return nil, errors.New("کد فعال‌سازی خالی است")
	}

	// Extract IU-... pattern
	extracted := extractCode(code)
	if extracted == "" {
		return nil, errors.New("کد فعال‌سازی نامعتبر است")
	}

	// Remove "IU-" prefix, decode base64url
	payload64 := strings.TrimPrefix(extracted, "IU-")
	all := b64urlDecode(payload64)
	if all == nil || len(all) != 83 {
		return nil, errors.New("فرمت کد نامعتبر است")
	}

	// Version check
	if all[0] != 1 {
		return nil, errors.New("نسخه کد پشتیبانی نمی‌شود")
	}

	payload := all[:19]
	sig := all[19:83]

	// Verify ECDSA signature
	if !verifySPKI(payload, sig) {
		return nil, errors.New("امضای کد نامعتبر است")
	}

	// Check device bytes match
	device := DeviceBytes()
	codeDevice := payload[1:7]
	match := true
	for i := 0; i < 6; i++ {
		if device[i] != codeDevice[i] {
			match = false
			break
		}
	}
	if !match {
		return nil, errors.New("این کد برای دستگاه دیگری صادر شده")
	}

	// Read expiry (4 bytes big-endian at offset 7)
	expiry := int64(0)
	for i := 7; i < 11; i++ {
		expiry = (expiry << 8) | int64(payload[i])
	}

	now := time.Now().Unix()
	if expiry <= now {
		return nil, errors.New("کد منقضی شده")
	}

	days := int((expiry - now) / 86400)
	if days < 1 {
		days = 1
	}

	return &ActivationInfo{
		DeviceID: DeviceCode(),
		Days:     days,
		Expiry:   time.Unix(expiry, 0),
	}, nil
}

// verifySPKI verifies ECDSA P-256 signature using the SPKI public key
func verifySPKI(payload, sig []byte) bool {
	if len(sig) != 64 {
		return false
	}

	// Parse SPKI public key
	spkiBytes, err := base64.StdEncoding.DecodeString(publicKeySPKI)
	if err != nil {
		return false
	}

	// SPKI for P-256: 26 bytes header + 65 bytes point (04 || x || y)
	if len(spkiBytes) < 91 {
		return false
	}
	point := spkiBytes[len(spkiBytes)-65:]
	if point[0] != 0x04 {
		return false
	}
	x := new(big.Int).SetBytes(point[1:33])
	y := new(big.Int).SetBytes(point[33:65])

	pubKey := &ecdsa.PublicKey{
		Curve: elliptic.P256(),
		X:     x,
		Y:     y,
	}

	// raw r||s → ASN.1 DER
	r := new(big.Int).SetBytes(sig[:32])
	s := new(big.Int).SetBytes(sig[32:])

	hash := sha256.Sum256(payload)
	return ecdsa.Verify(pubKey, hash[:], r, s)
}

// extractCode finds "IU-..." pattern in text
func extractCode(text string) string {
	idx := strings.Index(text, "IU-")
	if idx < 0 {
		return ""
	}
	end := idx + 3
	for end < len(text) {
		c := text[end]
		if (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' {
			end++
		} else {
			break
		}
	}
	if end-idx < 103 { // IU- + 100+ chars
		return ""
	}
	return text[idx:end]
}

// b64urlDecode decodes base64url (no padding)
func b64urlDecode(s string) []byte {
	const alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
	var out []byte
	buf := 0
	bits := 0
	for _, ch := range s {
		c := ch
		if c == '-' {
			c = '+'
		} else if c == '_' {
			c = '/'
		}
		v := strings.IndexRune(alpha, c)
		if v < 0 {
			return nil
		}
		buf = (buf << 6) | v
		bits += 6
		if bits >= 8 {
			bits -= 8
			out = append(out, byte((buf>>bits)&0xFF))
		}
	}
	return out
}

// GetDeviceID returns the Crockford device code (backward compat)
func GetDeviceID() string {
	return DeviceCode()
}

// Legacy: needed by app.go for the old Verify path, but Verify now uses DeviceBytes directly
var _ = fmt.Sprintf // keep fmt import

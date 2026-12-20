package backup

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"encoding/json"
	"fmt"

	"github.com/IranUnlocked/IranUnlocked/windows/internal/store"

	"golang.org/x/crypto/pbkdf2"
)

var magic = []byte("IUBK1\n")

const (
	saltLen = 16
	ivLen   = 12
	iter    = 120_000
	keyLen  = 32
)

func deriveKey(password string, salt []byte) []byte {
	return pbkdf2.Key([]byte(password), salt, iter, keyLen, sha256.New)
}

type backupData struct {
	V        int              `json:"v"`
	Subs     []store.Subscription `json:"subs"`
	Profiles []store.Profile      `json:"profiles"`
}

// Export creates an encrypted backup of all subscriptions and profiles.
func Export(st *store.Store, password string) ([]byte, error) {
	data := backupData{
		V:        1,
		Subs:     st.Subscriptions,
		Profiles: st.Profiles,
	}

	plaintext, err := json.Marshal(data)
	if err != nil {
		return nil, fmt.Errorf("marshal: %w", err)
	}

	salt := make([]byte, saltLen)
	if _, err := rand.Read(salt); err != nil {
		return nil, fmt.Errorf("random salt: %w", err)
	}

	key := deriveKey(password, salt)
	block, err := aes.NewCipher(key)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}

	iv := make([]byte, ivLen)
	if _, err := rand.Read(iv); err != nil {
		return nil, fmt.Errorf("random iv: %w", err)
	}

	ciphertext := gcm.Seal(nil, iv, plaintext, nil)

	out := make([]byte, 0, len(magic)+saltLen+ivLen+len(ciphertext))
	out = append(out, magic...)
	out = append(out, salt...)
	out = append(out, iv...)
	out = append(out, ciphertext...)
	return out, nil
}

// Import decrypts a backup and merges into the store. Returns count of new profiles added.
func Import(st *store.Store, data []byte, password string) (int, error) {
	minLen := len(magic) + saltLen + ivLen + 16 // at least tag
	if len(data) < minLen {
		return 0, fmt.Errorf("bad backup file")
	}
	if string(data[:len(magic)]) != string(magic) {
		return 0, fmt.Errorf("bad backup file")
	}

	off := len(magic)
	salt := data[off : off+saltLen]
	off += saltLen
	iv := data[off : off+ivLen]
	off += ivLen
	body := data[off:]

	key := deriveKey(password, salt)
	block, err := aes.NewCipher(key)
	if err != nil {
		return 0, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return 0, err
	}

	plaintext, err := gcm.Open(nil, iv, body, nil)
	if err != nil {
		return 0, fmt.Errorf("wrong password or corrupted backup")
	}

	var bd backupData
	if err := json.Unmarshal(plaintext, &bd); err != nil {
		return 0, fmt.Errorf("invalid backup data: %w", err)
	}

	// Merge subscriptions by URL
	existingURLs := make(map[string]bool)
	for _, s := range st.Subscriptions {
		existingURLs[s.URL] = true
	}
	for _, s := range bd.Subs {
		if !existingURLs[s.URL] {
			st.Subscriptions = append(st.Subscriptions, s)
			existingURLs[s.URL] = true
		}
	}

	// Merge profiles by Config
	existingConfigs := make(map[string]bool)
	for _, p := range st.Profiles {
		existingConfigs[p.Config] = true
	}
	added := 0
	for _, p := range bd.Profiles {
		if p.Config != "" && !existingConfigs[p.Config] {
			st.Profiles = append(st.Profiles, p)
			existingConfigs[p.Config] = true
			added++
		}
	}

	st.Save()
	return added, nil
}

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

// ECDSA P-256 public key for activation verification (same as Android app)
const publicKeyX = "PUT_X_COORDINATE_HERE"
const publicKeyY = "PUT_Y_COORDINATE_HERE"

type ActivationInfo struct {
	DeviceID string
	Days     int
	Expiry   time.Time
}

// Verify checks an activation code and returns activation info.
// Code format: base64(json{"d":"deviceId","t":timestamp,"days":N,"sig":"base64sig"})
func Verify(code string) (*ActivationInfo, error) {
	code = strings.TrimSpace(code)
	if code == "" {
		return nil, errors.New("کد فعال‌سازی خالی است")
	}

	// decode base64
	raw, err := base64.StdEncoding.DecodeString(code)
	if err != nil {
		// try URL-safe base64
		raw, err = base64.URLEncoding.DecodeString(code)
		if err != nil {
			return nil, errors.New("کد فعال‌سازی نامعتبر است")
		}
	}

	// parse fields: d=deviceId, t=timestamp, days=N, sig=signature
	parts := strings.Split(string(raw), "|")
	if len(parts) < 4 {
		return nil, errors.New("فرمت کد نامعتبر است")
	}

	deviceID := parts[0]
	timestamp := parts[1]
	days := parts[2]
	sig := parts[3]

	// verify device ID matches this machine
	myDeviceID := GetDeviceID()
	if deviceID != myDeviceID {
		return nil, errors.New("این کد برای دستگاه دیگری صادر شده")
	}

	// verify signature
	message := fmt.Sprintf("%s|%s|%s", deviceID, timestamp, days)
	if !verifySignature(message, sig) {
		return nil, errors.New("امضای کد نامعتبر است")
	}

	// parse days
	var d int
	fmt.Sscanf(days, "%d", &d)
	if d <= 0 {
		return nil, errors.New("تعداد روز نامعتبر است")
	}

	return &ActivationInfo{
		DeviceID: deviceID,
		Days:     d,
		Expiry:   time.Now().Add(time.Duration(d) * 24 * time.Hour),
	}, nil
}

func verifySignature(message, sigB64 string) bool {
	sigBytes, err := base64.StdEncoding.DecodeString(sigB64)
	if err != nil {
		return false
	}
	if len(sigBytes) != 64 {
		return false
	}

	r := new(big.Int).SetBytes(sigBytes[:32])
	s := new(big.Int).SetBytes(sigBytes[32:])

	xBytes, _ := base64.StdEncoding.DecodeString(publicKeyX)
	yBytes, _ := base64.StdEncoding.DecodeString(publicKeyY)

	pubKey := &ecdsa.PublicKey{
		Curve: elliptic.P256(),
		X:     new(big.Int).SetBytes(xBytes),
		Y:     new(big.Int).SetBytes(yBytes),
	}

	hash := sha256.Sum256([]byte(message))
	return ecdsa.Verify(pubKey, hash[:], r, s)
}

// GetDeviceID returns a unique hardware identifier for this Windows machine.
func GetDeviceID() string {
	if runtime.GOOS != "windows" {
		return "dev-mode"
	}
	// try MachineGuid from registry
	k, err := registry.OpenKey(registry.LOCAL_MACHINE,
		`SOFTWARE\Microsoft\Cryptography`, registry.READ)
	if err == nil {
		defer k.Close()
		val, _, err := k.GetStringValue("MachineGuid")
		if err == nil && val != "" {
			h := sha256.Sum256([]byte(val))
			return fmt.Sprintf("%x", h[:8])
		}
	}
	return "unknown"
}

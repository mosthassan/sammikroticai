package watchdog

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"fmt"
	"io"
	"strings"
)

var (
	ErrMasterKeyMissing = errors.New("WATCHDOG_MASTER_KEY_BASE64 is not configured")
	ErrMasterKeyInvalid = errors.New("WATCHDOG_MASTER_KEY_BASE64 must decode to 32 bytes (AES-256)")
)

// CredentialCipher encrypts and decrypts read-only RouterOS watchdog credentials at rest
// using AES-256-GCM with a random 12-byte nonce per encryption.
type CredentialCipher struct {
	aead cipher.AEAD
}

func NewCredentialCipher(masterKeyBase64 string) (*CredentialCipher, error) {
	clean := strings.TrimSpace(masterKeyBase64)
	if clean == "" {
		return nil, ErrMasterKeyMissing
	}
	rawKey, err := decodeBase64Any(clean)
	if err != nil {
		return nil, fmt.Errorf("%w: %v", ErrMasterKeyInvalid, err)
	}
	if len(rawKey) != 32 {
		return nil, fmt.Errorf("%w (got %d bytes)", ErrMasterKeyInvalid, len(rawKey))
	}
	block, err := aes.NewCipher(rawKey)
	if err != nil {
		return nil, err
	}
	aead, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return &CredentialCipher{aead: aead}, nil
}

func (c *CredentialCipher) Encrypt(plaintext string) (string, error) {
	if c == nil || c.aead == nil {
		return "", ErrMasterKeyMissing
	}
	nonce := make([]byte, c.aead.NonceSize())
	if _, err := io.ReadFull(rand.Reader, nonce); err != nil {
		return "", fmt.Errorf("generate nonce: %w", err)
	}
	sealed := c.aead.Seal(nonce, nonce, []byte(plaintext), nil)
	return base64.StdEncoding.EncodeToString(sealed), nil
}

func (c *CredentialCipher) Decrypt(encoded string) (string, error) {
	if c == nil || c.aead == nil {
		return "", ErrMasterKeyMissing
	}
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(encoded))
	if err != nil {
		return "", fmt.Errorf("decode ciphertext: %w", err)
	}
	nonceSize := c.aead.NonceSize()
	if len(raw) < nonceSize+c.aead.Overhead() {
		return "", errors.New("ciphertext too short")
	}
	nonce, body := raw[:nonceSize], raw[nonceSize:]
	plain, err := c.aead.Open(nil, nonce, body, nil)
	if err != nil {
		return "", fmt.Errorf("decrypt ciphertext: %w", err)
	}
	return string(plain), nil
}

func decodeBase64Any(s string) ([]byte, error) {
	if b, err := base64.StdEncoding.DecodeString(s); err == nil {
		return b, nil
	}
	if b, err := base64.RawStdEncoding.DecodeString(s); err == nil {
		return b, nil
	}
	if b, err := base64.URLEncoding.DecodeString(s); err == nil {
		return b, nil
	}
	return base64.RawURLEncoding.DecodeString(s)
}

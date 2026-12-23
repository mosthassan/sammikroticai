package gateway

import (
	"bytes"
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"os/exec"
	"strings"
)

// DefaultGenerateWGKeypair generates an ephemeral WireGuard keypair in memory using
// the container's wireguard-tools (`wg genkey` -> `wg pubkey`).
// The private key is returned ONLY to embed into the one-step RouterOS script and
// must never be logged or persisted to disk, routers.json, or Firestore.
func DefaultGenerateWGKeypair() (privateKey string, publicKey string, err error) {
	genCmd := exec.Command("wg", "genkey")
	var privOut bytes.Buffer
	genCmd.Stdout = &privOut
	if runErr := genCmd.Run(); runErr != nil {
		return "", "", fmt.Errorf("wireguard key generation failed: %w", runErr)
	}
	priv := strings.TrimSpace(privOut.String())
	if priv == "" {
		return "", "", errors.New("wireguard key generation returned empty key")
	}

	pubCmd := exec.Command("wg", "pubkey")
	pubCmd.Stdin = strings.NewReader(priv + "\n")
	var pubOut bytes.Buffer
	pubCmd.Stdout = &pubOut
	if runErr := pubCmd.Run(); runErr != nil {
		return "", "", fmt.Errorf("wireguard public key derivation failed: %w", runErr)
	}
	pub := strings.TrimSpace(pubOut.String())
	if pub == "" {
		return "", "", errors.New("wireguard public key derivation returned empty key")
	}
	return priv, pub, nil
}

// GenerateRandomRouterID generates a cryptographically random router identifier
// formatted as `rtr_<16hex>`.
func GenerateRandomRouterID() (string, error) {
	b := make([]byte, 8)
	if _, err := rand.Read(b); err != nil {
		return "", fmt.Errorf("generate random router id: %w", err)
	}
	return "rtr_" + hex.EncodeToString(b), nil
}

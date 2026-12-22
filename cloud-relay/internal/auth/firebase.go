package auth

import (
	"context"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	firebaseSecureTokenCertsURL = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"
	firebaseAppCheckJWKSURL     = "https://firebaseappcheck.googleapis.com/v1/jwks"
	googleOAuthTokenURL         = "https://oauth2.googleapis.com/token"
	firestoreScope              = "https://www.googleapis.com/auth/datastore https://www.googleapis.com/auth/firebase.messaging"
)

var cacheControlMaxAgeRe = regexp.MustCompile(`max-age=(\d+)`)

type VerifiedUser struct {
	UID           string
	Email         string
	EmailVerified bool
	AppCheckValid bool
}

type TokenVerifier interface {
	VerifyIDToken(ctx context.Context, rawToken string) (VerifiedUser, error)
	VerifyAppCheck(ctx context.Context, rawToken string) error
}

type jwtHeader struct {
	Alg string `json:"alg"`
	Kid string `json:"kid"`
	Typ string `json:"typ"`
}

type firebaseIDClaims struct {
	Iss           string `json:"iss"`
	Aud           string `json:"aud"`
	Sub           string `json:"sub"`
	UserID        string `json:"user_id"`
	Email         string `json:"email"`
	EmailVerified bool   `json:"email_verified"`
	Exp           int64  `json:"exp"`
	Iat           int64  `json:"iat"`
	AuthTime      int64  `json:"auth_time"`
}

type appCheckClaims struct {
	Iss string   `json:"iss"`
	Aud []string `json:"aud"`
	Sub string   `json:"sub"`
	Exp int64    `json:"exp"`
	Iat int64    `json:"iat"`
}

type jwkSet struct {
	Keys []jwkKey `json:"keys"`
}

type jwkKey struct {
	Kid string `json:"kid"`
	Kty string `json:"kty"`
	Alg string `json:"alg"`
	Use string `json:"use"`
	N   string `json:"n"`
	E   string `json:"e"`
}

// FirebaseJWTVerifier verifies Firebase Auth ID tokens (RS256) and Firebase App Check tokens
// using only the Go standard library.
type FirebaseJWTVerifier struct {
	projectID     string
	projectNumber string
	httpClient    *http.Client

	mu              sync.RWMutex
	idKeys          map[string]*rsa.PublicKey
	idKeysExpires   time.Time
	idKeysLastFetch time.Time
	acKeys          map[string]*rsa.PublicKey
	acKeysExpires   time.Time
	acKeysLastFetch time.Time

	idRefreshMu sync.Mutex
	acRefreshMu sync.Mutex
}

const minKeyRefreshInterval = 30 * time.Second

func NewFirebaseJWTVerifier(projectID string, projectNumber string) *FirebaseJWTVerifier {
	return &FirebaseJWTVerifier{
		projectID:     strings.TrimSpace(projectID),
		projectNumber: strings.TrimSpace(projectNumber),
		httpClient:    &http.Client{Timeout: 8 * time.Second},
		idKeys:        make(map[string]*rsa.PublicKey),
		acKeys:        make(map[string]*rsa.PublicKey),
	}
}

func (v *FirebaseJWTVerifier) VerifyIDToken(ctx context.Context, rawToken string) (VerifiedUser, error) {
	if v.projectID == "" {
		return VerifiedUser{}, errors.New("FIREBASE_PROJECT_ID is not configured")
	}
	header, payloadBytes, sigBytes, signingInput, err := splitAndDecodeJWT(rawToken)
	if err != nil {
		return VerifiedUser{}, err
	}
	if header.Alg != "RS256" || header.Kid == "" {
		return VerifiedUser{}, errors.New("invalid firebase id token header")
	}

	pubKey, err := v.getFirebasePublicKey(ctx, header.Kid)
	if err != nil {
		return VerifiedUser{}, err
	}
	if err := verifyRS256Signature(pubKey, signingInput, sigBytes); err != nil {
		return VerifiedUser{}, fmt.Errorf("invalid firebase id token signature: %w", err)
	}

	var claims firebaseIDClaims
	if err := json.Unmarshal(payloadBytes, &claims); err != nil {
		return VerifiedUser{}, fmt.Errorf("decode firebase claims: %w", err)
	}

	now := time.Now().Unix()
	expectedIss := "https://securetoken.google.com/" + v.projectID
	if claims.Iss != expectedIss {
		return VerifiedUser{}, errors.New("firebase id token issuer mismatch")
	}
	if claims.Aud != v.projectID {
		return VerifiedUser{}, errors.New("firebase id token audience mismatch")
	}
	uid := strings.TrimSpace(claims.Sub)
	if uid == "" {
		uid = strings.TrimSpace(claims.UserID)
	}
	if uid == "" {
		return VerifiedUser{}, errors.New("firebase id token missing sub")
	}
	if claims.Exp <= now {
		return VerifiedUser{}, errors.New("firebase id token expired")
	}
	if claims.Iat > now+60 {
		return VerifiedUser{}, errors.New("firebase id token issued in the future")
	}

	return VerifiedUser{
		UID:           uid,
		Email:         strings.TrimSpace(claims.Email),
		EmailVerified: claims.EmailVerified,
	}, nil
}

func (v *FirebaseJWTVerifier) VerifyAppCheck(ctx context.Context, rawToken string) error {
	if strings.TrimSpace(rawToken) == "" {
		return errors.New("missing X-Firebase-AppCheck token")
	}
	header, payloadBytes, sigBytes, signingInput, err := splitAndDecodeJWT(rawToken)
	if err != nil {
		return err
	}
	if header.Alg != "RS256" || header.Kid == "" {
		return errors.New("invalid app check token header")
	}

	pubKey, err := v.getAppCheckPublicKey(ctx, header.Kid)
	if err != nil {
		return err
	}
	if err := verifyRS256Signature(pubKey, signingInput, sigBytes); err != nil {
		return fmt.Errorf("invalid app check signature: %w", err)
	}

	var claims appCheckClaims
	if err := json.Unmarshal(payloadBytes, &claims); err != nil {
		return fmt.Errorf("decode app check claims: %w", err)
	}

	now := time.Now().Unix()
	if claims.Exp <= now {
		return errors.New("app check token expired")
	}
	if claims.Iat > now+60 {
		return errors.New("app check token issued in the future")
	}
	if !strings.HasPrefix(claims.Iss, "https://firebaseappcheck.googleapis.com/") {
		return errors.New("app check issuer mismatch")
	}
	if v.projectNumber == "" && v.projectID == "" {
		return errors.New("app check verification requires FIREBASE_PROJECT_NUMBER or FIREBASE_PROJECT_ID")
	}
	found := false
	for _, a := range claims.Aud {
		if (v.projectNumber != "" && a == "projects/"+v.projectNumber) ||
			(v.projectID != "" && a == "projects/"+v.projectID) {
			found = true
			break
		}
	}
	if !found {
		return errors.New("app check audience mismatch")
	}
	return nil
}

func (v *FirebaseJWTVerifier) getFirebasePublicKey(ctx context.Context, kid string) (*rsa.PublicKey, error) {
	v.mu.RLock()
	now := time.Now()
	if now.Before(v.idKeysExpires) {
		if key, ok := v.idKeys[kid]; ok {
			v.mu.RUnlock()
			return key, nil
		}
		if !v.idKeysLastFetch.IsZero() && now.Sub(v.idKeysLastFetch) < minKeyRefreshInterval {
			v.mu.RUnlock()
			return nil, fmt.Errorf("unknown firebase signing key id %q", kid)
		}
	}
	v.mu.RUnlock()

	if err := v.refreshFirebaseKeys(ctx); err != nil {
		return nil, err
	}

	v.mu.RLock()
	key, ok := v.idKeys[kid]
	v.mu.RUnlock()
	if !ok {
		return nil, fmt.Errorf("unknown firebase signing key id %q", kid)
	}
	return key, nil
}

func (v *FirebaseJWTVerifier) refreshFirebaseKeys(ctx context.Context) error {
	v.idRefreshMu.Lock()
	defer v.idRefreshMu.Unlock()

	v.mu.RLock()
	recentlyFetched := !v.idKeysLastFetch.IsZero() && time.Since(v.idKeysLastFetch) < minKeyRefreshInterval
	v.mu.RUnlock()
	if recentlyFetched {
		return nil
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, firebaseSecureTokenCertsURL, nil)
	if err != nil {
		return err
	}
	resp, err := v.httpClient.Do(req)
	if err != nil {
		return fmt.Errorf("fetch firebase public certs: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("fetch firebase public certs status %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 512*1024))
	if err != nil {
		return err
	}

	rawCerts := make(map[string]string)
	if err := json.Unmarshal(body, &rawCerts); err != nil {
		return fmt.Errorf("parse firebase certs json: %w", err)
	}

	parsed := make(map[string]*rsa.PublicKey, len(rawCerts))
	for kid, pemStr := range rawCerts {
		block, _ := pem.Decode([]byte(pemStr))
		if block == nil {
			continue
		}
		cert, err := x509.ParseCertificate(block.Bytes)
		if err != nil {
			continue
		}
		if rsaKey, ok := cert.PublicKey.(*rsa.PublicKey); ok {
			parsed[kid] = rsaKey
		}
	}
	if len(parsed) == 0 {
		return errors.New("no valid rsa keys returned by firebase certs endpoint")
	}

	ttl := parseMaxAge(resp.Header.Get("Cache-Control"), 1*time.Hour)
	now := time.Now()
	v.mu.Lock()
	v.idKeys = parsed
	v.idKeysExpires = now.Add(ttl)
	v.idKeysLastFetch = now
	v.mu.Unlock()
	return nil
}

func (v *FirebaseJWTVerifier) getAppCheckPublicKey(ctx context.Context, kid string) (*rsa.PublicKey, error) {
	v.mu.RLock()
	now := time.Now()
	if now.Before(v.acKeysExpires) {
		if key, ok := v.acKeys[kid]; ok {
			v.mu.RUnlock()
			return key, nil
		}
		if !v.acKeysLastFetch.IsZero() && now.Sub(v.acKeysLastFetch) < minKeyRefreshInterval {
			v.mu.RUnlock()
			return nil, fmt.Errorf("unknown app check key id %q", kid)
		}
	}
	v.mu.RUnlock()

	v.acRefreshMu.Lock()
	defer v.acRefreshMu.Unlock()

	v.mu.RLock()
	if time.Now().Before(v.acKeysExpires) {
		if key, ok := v.acKeys[kid]; ok {
			v.mu.RUnlock()
			return key, nil
		}
		if !v.acKeysLastFetch.IsZero() && time.Since(v.acKeysLastFetch) < minKeyRefreshInterval {
			v.mu.RUnlock()
			return nil, fmt.Errorf("unknown app check key id %q", kid)
		}
	}
	v.mu.RUnlock()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, firebaseAppCheckJWKSURL, nil)
	if err != nil {
		return nil, err
	}
	resp, err := v.httpClient.Do(req)
	if err != nil {
		return nil, fmt.Errorf("fetch app check jwks: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("fetch app check jwks status %d", resp.StatusCode)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 512*1024))
	if err != nil {
		return nil, err
	}
	var set jwkSet
	if err := json.Unmarshal(body, &set); err != nil {
		return nil, err
	}

	parsed := make(map[string]*rsa.PublicKey, len(set.Keys))
	for _, k := range set.Keys {
		if k.Kty != "RSA" || k.Kid == "" {
			continue
		}
		nBytes, err1 := base64.RawURLEncoding.DecodeString(k.N)
		eBytes, err2 := base64.RawURLEncoding.DecodeString(k.E)
		if err1 != nil || err2 != nil || len(nBytes) == 0 || len(eBytes) == 0 {
			continue
		}
		n := new(big.Int).SetBytes(nBytes)
		eInt := int(new(big.Int).SetBytes(eBytes).Int64())
		if eInt <= 1 {
			continue
		}
		parsed[k.Kid] = &rsa.PublicKey{N: n, E: eInt}
	}

	ttl := parseMaxAge(resp.Header.Get("Cache-Control"), 1*time.Hour)
	fetchedAt := time.Now()
	v.mu.Lock()
	v.acKeys = parsed
	v.acKeysExpires = fetchedAt.Add(ttl)
	v.acKeysLastFetch = fetchedAt
	v.mu.Unlock()

	key, ok := parsed[kid]
	if !ok {
		return nil, fmt.Errorf("unknown app check key id %q", kid)
	}
	return key, nil
}

func splitAndDecodeJWT(rawToken string) (jwtHeader, []byte, []byte, []byte, error) {
	parts := strings.Split(strings.TrimSpace(rawToken), ".")
	if len(parts) != 3 {
		return jwtHeader{}, nil, nil, nil, errors.New("malformed jwt")
	}
	headerBytes, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return jwtHeader{}, nil, nil, nil, errors.New("invalid jwt header encoding")
	}
	var header jwtHeader
	if err := json.Unmarshal(headerBytes, &header); err != nil {
		return jwtHeader{}, nil, nil, nil, errors.New("invalid jwt header json")
	}
	payloadBytes, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return jwtHeader{}, nil, nil, nil, errors.New("invalid jwt payload encoding")
	}
	sigBytes, err := base64.RawURLEncoding.DecodeString(parts[2])
	if err != nil {
		return jwtHeader{}, nil, nil, nil, errors.New("invalid jwt signature encoding")
	}
	signingInput := []byte(parts[0] + "." + parts[1])
	return header, payloadBytes, sigBytes, signingInput, nil
}

func verifyRS256Signature(pub *rsa.PublicKey, signingInput, sigBytes []byte) error {
	sum := sha256.Sum256(signingInput)
	return rsa.VerifyPKCS1v15(pub, crypto.SHA256, sum[:], sigBytes)
}

func parseMaxAge(cacheControl string, fallback time.Duration) time.Duration {
	m := cacheControlMaxAgeRe.FindStringSubmatch(cacheControl)
	if len(m) != 2 {
		return fallback
	}
	sec, err := strconv.Atoi(m[1])
	if err != nil || sec <= 0 {
		return fallback
	}
	return time.Duration(sec) * time.Second
}

// ServiceAccountCredentials models a Firebase/GCP service account JSON file.
type ServiceAccountCredentials struct {
	ProjectID    string `json:"project_id"`
	PrivateKeyID string `json:"private_key_id"`
	PrivateKey   string `json:"private_key"`
	ClientEmail  string `json:"client_email"`
	TokenURI     string `json:"token_uri"`
}

// GoogleServiceAccountAuth obtains and caches OAuth2 Bearer access tokens for Firestore REST API.
type GoogleServiceAccountAuth struct {
	creds      ServiceAccountCredentials
	privateKey *rsa.PrivateKey
	httpClient *http.Client

	mu          sync.Mutex
	cachedToken string
	expiresAt   time.Time
}

func LoadServiceAccountAuth(filePath, rawJSON string) (*GoogleServiceAccountAuth, error) {
	var data []byte
	if strings.TrimSpace(rawJSON) != "" {
		data = []byte(rawJSON)
	} else if strings.TrimSpace(filePath) != "" {
		b, err := os.ReadFile(filePath)
		if err != nil {
			return nil, fmt.Errorf("read service account file: %w", err)
		}
		data = b
	} else {
		return nil, errors.New("missing service account credentials")
	}

	var creds ServiceAccountCredentials
	if err := json.Unmarshal(data, &creds); err != nil {
		return nil, fmt.Errorf("parse service account json: %w", err)
	}
	if creds.ClientEmail == "" || creds.PrivateKey == "" || creds.ProjectID == "" {
		return nil, errors.New("service account json missing required fields")
	}
	if creds.TokenURI == "" {
		creds.TokenURI = googleOAuthTokenURL
	}

	block, _ := pem.Decode([]byte(creds.PrivateKey))
	if block == nil {
		return nil, errors.New("failed to decode service account PEM private key")
	}
	var rsaKey *rsa.PrivateKey
	if parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes); err == nil {
		k, ok := parsed.(*rsa.PrivateKey)
		if !ok {
			return nil, errors.New("service account private key is not RSA")
		}
		rsaKey = k
	} else if k, err2 := x509.ParsePKCS1PrivateKey(block.Bytes); err2 == nil {
		rsaKey = k
	} else {
		return nil, fmt.Errorf("parse service account private key: %w", err)
	}

	return &GoogleServiceAccountAuth{
		creds:      creds,
		privateKey: rsaKey,
		httpClient: &http.Client{Timeout: 8 * time.Second},
	}, nil
}

func (g *GoogleServiceAccountAuth) ProjectID() string {
	return g.creds.ProjectID
}

func (g *GoogleServiceAccountAuth) AccessToken(ctx context.Context) (string, error) {
	g.mu.Lock()
	if g.cachedToken != "" && time.Now().Add(60*time.Second).Before(g.expiresAt) {
		tok := g.cachedToken
		g.mu.Unlock()
		return tok, nil
	}
	g.mu.Unlock()

	now := time.Now().Unix()
	headerJSON, _ := json.Marshal(map[string]string{
		"alg": "RS256",
		"typ": "JWT",
		"kid": g.creds.PrivateKeyID,
	})
	claimsJSON, _ := json.Marshal(map[string]any{
		"iss":   g.creds.ClientEmail,
		"scope": firestoreScope,
		"aud":   g.creds.TokenURI,
		"iat":   now,
		"exp":   now + 3600,
	})

	signingInput := base64.RawURLEncoding.EncodeToString(headerJSON) + "." +
		base64.RawURLEncoding.EncodeToString(claimsJSON)
	sum := sha256.Sum256([]byte(signingInput))
	sig, err := rsa.SignPKCS1v15(nil, g.privateKey, crypto.SHA256, sum[:])
	if err != nil {
		return "", fmt.Errorf("sign oauth assertion: %w", err)
	}
	assertion := signingInput + "." + base64.RawURLEncoding.EncodeToString(sig)

	form := url.Values{}
	form.Set("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
	form.Set("assertion", assertion)

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, g.creds.TokenURI, strings.NewReader(form.Encode()))
	if err != nil {
		return "", err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")

	resp, err := g.httpClient.Do(req)
	if err != nil {
		return "", fmt.Errorf("exchange service account token: %w", err)
	}
	defer resp.Body.Close()

	body, _ := io.ReadAll(io.LimitReader(resp.Body, 64*1024))
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("oauth token endpoint status %d: %s", resp.StatusCode, string(body))
	}

	var tokenResp struct {
		AccessToken string `json:"access_token"`
		ExpiresIn   int64  `json:"expires_in"`
	}
	if err := json.Unmarshal(body, &tokenResp); err != nil || tokenResp.AccessToken == "" {
		return "", errors.New("invalid oauth token response")
	}

	ttl := time.Duration(tokenResp.ExpiresIn) * time.Second
	if ttl <= 0 {
		ttl = 55 * time.Minute
	}

	g.mu.Lock()
	g.cachedToken = tokenResp.AccessToken
	g.expiresAt = time.Now().Add(ttl)
	g.mu.Unlock()

	return tokenResp.AccessToken, nil
}

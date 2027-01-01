package ops

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	sessionCookieName = "sam_ops_session"
	defaultPBKDF2Iter = 120000
	defaultSaltBytes  = 16
	defaultKeyBytes   = 32

	maxLoginFailures = 5
	loginLockoutDur  = 15 * time.Minute
	maxLimiterKeys   = 256
)

// sessionPayload is stored inside the HMAC-SHA256 signed session cookie.
type sessionPayload struct {
	Username  string `json:"u"`
	ExpiresAt int64  `json:"exp"`
	CSRF      string `json:"csrf"`
}

// HashPassword derives a PBKDF2-HMAC-SHA256 password hash using a random 16-byte salt.
// Format: pbkdf2-sha256$120000$<saltHex>$<dkHex>
func HashPassword(password string) (string, error) {
	if len(password) == 0 {
		return "", errors.New("password cannot be empty")
	}
	salt := make([]byte, defaultSaltBytes)
	if _, err := rand.Read(salt); err != nil {
		return "", fmt.Errorf("generate salt: %w", err)
	}
	dk := pbkdf2HMACSHA256([]byte(password), salt, defaultPBKDF2Iter, defaultKeyBytes)
	return fmt.Sprintf("pbkdf2-sha256$%d$%s$%s",
		defaultPBKDF2Iter,
		hex.EncodeToString(salt),
		hex.EncodeToString(dk),
	), nil
}

// VerifyPassword checks password against an encoded hash in constant time.
// Supports:
//   - pbkdf2-sha256$<iter>$<saltHex>$<dkHex>
//   - sha256$<saltHex>$<hashHex>
func VerifyPassword(password, encoded string) bool {
	encoded = strings.TrimSpace(encoded)
	if password == "" || encoded == "" {
		return false
	}
	parts := strings.Split(encoded, "$")
	switch parts[0] {
	case "pbkdf2-sha256":
		if len(parts) != 4 {
			return false
		}
		iter, err := strconv.Atoi(parts[1])
		if err != nil || iter < 1000 || iter > 2000000 {
			return false
		}
		salt, err := hex.DecodeString(parts[2])
		if err != nil || len(salt) == 0 {
			return false
		}
		expected, err := hex.DecodeString(parts[3])
		if err != nil || len(expected) == 0 {
			return false
		}
		actual := pbkdf2HMACSHA256([]byte(password), salt, iter, len(expected))
		return subtle.ConstantTimeCompare(actual, expected) == 1

	case "sha256":
		if len(parts) != 3 {
			return false
		}
		salt, err := hex.DecodeString(parts[1])
		if err != nil || len(salt) == 0 {
			return false
		}
		expected, err := hex.DecodeString(parts[2])
		if err != nil || len(expected) != sha256.Size {
			return false
		}
		h := sha256.New()
		h.Write(salt)
		h.Write([]byte(password))
		actual := h.Sum(nil)
		return subtle.ConstantTimeCompare(actual, expected) == 1

	default:
		return false
	}
}

// pbkdf2HMACSHA256 implements RFC 2898 PBKDF2 with HMAC-SHA256 using only the Go stdlib.
func pbkdf2HMACSHA256(password, salt []byte, iter, keyLen int) []byte {
	hashLen := sha256.Size
	numBlocks := (keyLen + hashLen - 1) / hashLen

	var buf [4]byte
	dk := make([]byte, 0, numBlocks*hashLen)
	u := make([]byte, hashLen)
	t := make([]byte, hashLen)

	for block := 1; block <= numBlocks; block++ {
		prf := hmac.New(sha256.New, password)
		prf.Write(salt)
		binary.BigEndian.PutUint32(buf[:], uint32(block))
		prf.Write(buf[:])
		dk = prf.Sum(dk)
		copy(t, dk[len(dk)-hashLen:])
		copy(u, t)

		for n := 2; n <= iter; n++ {
			prf.Reset()
			prf.Write(u)
			u = prf.Sum(u[:0])
			for i := 0; i < hashLen; i++ {
				t[i] ^= u[i]
			}
		}
		copy(dk[len(dk)-hashLen:], t)
	}
	return dk[:keyLen]
}

type sessionManager struct {
	secret       []byte
	ttl          time.Duration
	secureCookie bool
	now          func() time.Time
}

func newSessionManager(secretRaw string, ttl time.Duration, secureCookie bool) (*sessionManager, error) {
	if ttl <= 0 {
		ttl = 12 * time.Hour
	}
	var secret []byte
	trimmed := strings.TrimSpace(secretRaw)
	if trimmed != "" {
		sum := sha256.Sum256([]byte("sam-ops-session-v1:" + trimmed))
		secret = sum[:]
	} else {
		secret = make([]byte, 32)
		if _, err := rand.Read(secret); err != nil {
			return nil, fmt.Errorf("generate ephemeral session secret: %w", err)
		}
	}
	return &sessionManager{
		secret:       secret,
		ttl:          ttl,
		secureCookie: secureCookie,
		now:          time.Now,
	}, nil
}

func (sm *sessionManager) createSession(username string) (cookie *http.Cookie, payload sessionPayload, err error) {
	csrfBytes := make([]byte, 24)
	if _, err = rand.Read(csrfBytes); err != nil {
		return nil, sessionPayload{}, fmt.Errorf("generate csrf token: %w", err)
	}
	payload = sessionPayload{
		Username:  username,
		ExpiresAt: sm.now().Add(sm.ttl).UnixMilli(),
		CSRF:      base64.RawURLEncoding.EncodeToString(csrfBytes),
	}
	raw, err := json.Marshal(payload)
	if err != nil {
		return nil, sessionPayload{}, err
	}
	encoded := base64.RawURLEncoding.EncodeToString(raw)
	sig := sm.sign(encoded)
	value := encoded + "." + base64.RawURLEncoding.EncodeToString(sig)

	cookie = &http.Cookie{
		Name:     sessionCookieName,
		Value:    value,
		Path:     "/ops",
		HttpOnly: true,
		Secure:   sm.secureCookie,
		SameSite: http.SameSiteStrictMode,
		MaxAge:   int(sm.ttl.Seconds()),
	}
	return cookie, payload, nil
}

func (sm *sessionManager) clearCookie() *http.Cookie {
	return &http.Cookie{
		Name:     sessionCookieName,
		Value:    "",
		Path:     "/ops",
		HttpOnly: true,
		Secure:   sm.secureCookie,
		SameSite: http.SameSiteStrictMode,
		MaxAge:   -1,
		Expires:  time.Unix(0, 0),
	}
}

func (sm *sessionManager) parseRequest(r *http.Request) (sessionPayload, bool) {
	c, err := r.Cookie(sessionCookieName)
	if err != nil || c == nil || c.Value == "" {
		return sessionPayload{}, false
	}
	dot := strings.IndexByte(c.Value, '.')
	if dot <= 0 || dot >= len(c.Value)-1 {
		return sessionPayload{}, false
	}
	encoded := c.Value[:dot]
	sigEncoded := c.Value[dot+1:]

	gotSig, err := base64.RawURLEncoding.DecodeString(sigEncoded)
	if err != nil {
		return sessionPayload{}, false
	}
	expectedSig := sm.sign(encoded)
	if !hmac.Equal(gotSig, expectedSig) {
		return sessionPayload{}, false
	}

	raw, err := base64.RawURLEncoding.DecodeString(encoded)
	if err != nil {
		return sessionPayload{}, false
	}
	var payload sessionPayload
	if err := json.Unmarshal(raw, &payload); err != nil {
		return sessionPayload{}, false
	}
	if payload.Username == "" || payload.CSRF == "" {
		return sessionPayload{}, false
	}
	if payload.ExpiresAt <= sm.now().UnixMilli() {
		return sessionPayload{}, false
	}
	return payload, true
}

func (sm *sessionManager) sign(encodedPayload string) []byte {
	mac := hmac.New(sha256.New, sm.secret)
	mac.Write([]byte(encodedPayload))
	return mac.Sum(nil)
}

func verifyCSRF(r *http.Request, sess sessionPayload) bool {
	got := strings.TrimSpace(r.Header.Get("X-Ops-CSRF"))
	if got == "" || sess.CSRF == "" {
		return false
	}
	if subtle.ConstantTimeCompare([]byte(got), []byte(sess.CSRF)) != 1 {
		return false
	}
	return verifySameOriginIfPresent(r)
}

func verifySameOriginIfPresent(r *http.Request) bool {
	reqHost := strings.ToLower(strings.TrimSpace(r.Host))
	if reqHost == "" {
		return true
	}
	if origin := strings.TrimSpace(r.Header.Get("Origin")); origin != "" {
		u, err := url.Parse(origin)
		if err != nil || !strings.EqualFold(u.Host, reqHost) {
			return false
		}
	}
	if ref := strings.TrimSpace(r.Header.Get("Referer")); ref != "" {
		u, err := url.Parse(ref)
		if err != nil || !strings.EqualFold(u.Host, reqHost) {
			return false
		}
	}
	return true
}

func extractClientIP(r *http.Request) string {
	remoteHost := strings.TrimSpace(r.RemoteAddr)
	if h, _, err := net.SplitHostPort(remoteHost); err == nil {
		remoteHost = h
	}
	// Trust X-Forwarded-For only when behind a loopback reverse proxy (Caddy/Nginx).
	if ip := net.ParseIP(remoteHost); ip != nil && ip.IsLoopback() {
		if xff := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xff != "" {
			first := strings.TrimSpace(strings.Split(xff, ",")[0])
			if parsed := net.ParseIP(first); parsed != nil {
				return parsed.String()
			}
		}
		if realIP := strings.TrimSpace(r.Header.Get("X-Real-IP")); realIP != "" {
			if parsed := net.ParseIP(realIP); parsed != nil {
				return parsed.String()
			}
		}
	}
	if remoteHost == "" {
		return "unknown"
	}
	return remoteHost
}

type failEntry struct {
	failures    int
	lockedUntil time.Time
	lastSeen    time.Time
}

type loginRateLimiter struct {
	mu      sync.Mutex
	entries map[string]failEntry
	now     func() time.Time
}

func newLoginRateLimiter() *loginRateLimiter {
	return &loginRateLimiter{
		entries: make(map[string]failEntry),
		now:     time.Now,
	}
}

func (l *loginRateLimiter) checkAllowed(ip string) (allowed bool, retryAfterSec int) {
	l.mu.Lock()
	defer l.mu.Unlock()

	now := l.now()
	entry, ok := l.entries[ip]
	if !ok {
		return true, 0
	}
	if entry.lockedUntil.After(now) {
		secs := int(entry.lockedUntil.Sub(now).Seconds())
		if secs < 1 {
			secs = 1
		}
		return false, secs
	}
	if !entry.lockedUntil.IsZero() && !entry.lockedUntil.After(now) {
		delete(l.entries, ip)
	}
	return true, 0
}

func (l *loginRateLimiter) recordFailure(ip string) (locked bool, retryAfterSec int) {
	l.mu.Lock()
	defer l.mu.Unlock()

	now := l.now()
	if len(l.entries) > maxLimiterKeys {
		for k, e := range l.entries {
			if now.Sub(e.lastSeen) > loginLockoutDur && !e.lockedUntil.After(now) {
				delete(l.entries, k)
			}
		}
	}

	entry := l.entries[ip]
	if !entry.lockedUntil.IsZero() && !entry.lockedUntil.After(now) {
		entry.failures = 0
		entry.lockedUntil = time.Time{}
	}
	entry.failures++
	entry.lastSeen = now
	if entry.failures >= maxLoginFailures {
		entry.lockedUntil = now.Add(loginLockoutDur)
		l.entries[ip] = entry
		return true, int(loginLockoutDur.Seconds())
	}
	l.entries[ip] = entry
	return false, 0
}

func (l *loginRateLimiter) recordSuccess(ip string) {
	l.mu.Lock()
	delete(l.entries, ip)
	l.mu.Unlock()
}

func constantTimeEquals(a, b string) bool {
	if len(a) == 0 && len(b) == 0 {
		return true
	}
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}

package ops

import (
	"bufio"
	"bytes"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"sammikrotik/cloud-relay/internal/config"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/winbox"
)

func TestPasswordHashingAndVerification(t *testing.T) {
	hash, err := HashPassword("StrongPass!2026")
	if err != nil {
		t.Fatalf("HashPassword: %v", err)
	}
	if !strings.HasPrefix(hash, "pbkdf2-sha256$") {
		t.Fatalf("unexpected hash prefix: %s", hash)
	}
	if !VerifyPassword("StrongPass!2026", hash) {
		t.Fatalf("expected valid PBKDF2 password to verify")
	}
	if VerifyPassword("WrongPass", hash) {
		t.Fatalf("expected wrong PBKDF2 password to fail")
	}

	// Legacy salted sha256 format support
	salt := make([]byte, 8)
	_, _ = rand.Read(salt)
	sum := sha256.New()
	sum.Write(salt)
	sum.Write([]byte("legacy-secret"))
	legacyHash := fmt.Sprintf("sha256$%s$%s", hex.EncodeToString(salt), hex.EncodeToString(sum.Sum(nil)))
	if !VerifyPassword("legacy-secret", legacyHash) {
		t.Fatalf("expected legacy sha256 hash to verify")
	}
	if VerifyPassword("bad", legacyHash) {
		t.Fatalf("expected wrong password against legacy sha256 hash to fail")
	}
}

func newTestOpsHandler(t *testing.T, password string) (*Handler, *registry.Store, *winbox.Manager) {
	t.Helper()
	hash, err := HashPassword(password)
	if err != nil {
		t.Fatalf("HashPassword: %v", err)
	}
	store, err := registry.NewStore(filepath.Join(t.TempDir(), "routers.json"), "100.96", "100.96.0.1", registry.NoopProvisioner{})
	if err != nil {
		t.Fatalf("NewStore: %v", err)
	}
	wbMgr := winbox.NewManager("winbox.test.local", 46100, 46140, func(_ context.Context, _ string) (net.Conn, error) {
		c1, c2 := net.Pipe()
		go func() {
			defer c2.Close()
			_, _ = io.Copy(c2, c2)
		}()
		return c1, nil
	})
	t.Cleanup(wbMgr.CloseAll)

	cfg := config.Config{
		OpsDashboardEnabled:  true,
		OpsAdminUsername:     "admin",
		OpsAdminPasswordHash: hash,
		OpsSessionSecret:     "unit-test-secret-key-at-least-32-bytes",
		OpsSessionTTL:        time.Hour,
		OpsSecureCookie:      false,
		OpsProbeInterval:     15 * time.Second,
		OpsMonitorServices:   "sam-relay|self|127.0.0.1:8080|SamMikrotik Relay",
		OpsExternalLinks:     "كرت أبراد|https://abrad.samtecai.com",
		EnableWGCLI:          false,
	}

	dialFn := func(_ context.Context, addr string) (net.Conn, error) {
		switch {
		case strings.HasPrefix(addr, "100.96.0.10:"):
			c1, c2 := net.Pipe()
			go func() { _ = c2.Close() }()
			return c1, nil
		case strings.HasPrefix(addr, "100.96.0.11:"):
			return nil, errors.New("dial tcp: connect: connection refused")
		case strings.HasPrefix(addr, "100.96.0.12:"):
			return nil, context.DeadlineExceeded
		default:
			return nil, errors.New("dial tcp: connect: no route to host")
		}
	}

	h, err := NewHandler(Dependencies{
		Config:   cfg,
		Registry: store,
		Winbox:   wbMgr,
		DialFn:   dialFn,
	})
	if err != nil {
		t.Fatalf("NewHandler: %v", err)
	}
	return h, store, wbMgr
}

func loginTestOps(t *testing.T, h *Handler, password string) (*http.Cookie, string) {
	t.Helper()
	body, _ := json.Marshal(map[string]string{
		"username": "admin",
		"password": password,
	})
	req := httptest.NewRequest(http.MethodPost, "/ops/api/login", bytes.NewReader(body))
	req.RemoteAddr = "203.0.113.10:12345"
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("expected login 200, got %d: %s", rec.Code, rec.Body.String())
	}
	var resp struct {
		Authenticated bool   `json:"authenticated"`
		CSRFToken     string `json:"csrfToken"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &resp); err != nil {
		t.Fatalf("decode login response: %v", err)
	}
	if !resp.Authenticated || resp.CSRFToken == "" {
		t.Fatalf("unexpected login response: %+v", resp)
	}
	cookies := rec.Result().Cookies()
	if len(cookies) == 0 {
		t.Fatalf("expected session cookie")
	}
	return cookies[0], resp.CSRFToken
}

func TestAuthLoginCookieCSRFAndRateLimiting(t *testing.T) {
	h, _, _ := newTestOpsHandler(t, "Secret#123")

	// Unauthenticated overview must fail with 401.
	unauthReq := httptest.NewRequest(http.MethodGet, "/ops/api/overview", nil)
	unauthRec := httptest.NewRecorder()
	h.ServeHTTP(unauthRec, unauthReq)
	if unauthRec.Code != http.StatusUnauthorized {
		t.Fatalf("expected 401 unauthenticated, got %d", unauthRec.Code)
	}

	cookie, csrf := loginTestOps(t, h, "Secret#123")

	// Mutating request without CSRF must be rejected with 403.
	noCSRF := httptest.NewRequest(http.MethodPost, "/ops/api/routers/probe-all", nil)
	noCSRF.AddCookie(cookie)
	noCSRFRec := httptest.NewRecorder()
	h.ServeHTTP(noCSRFRec, noCSRF)
	if noCSRFRec.Code != http.StatusForbidden {
		t.Fatalf("expected 403 without CSRF token, got %d", noCSRFRec.Code)
	}

	// Mutating request with CSRF succeeds.
	withCSRF := httptest.NewRequest(http.MethodPost, "/ops/api/routers/probe-all", nil)
	withCSRF.AddCookie(cookie)
	withCSRF.Header.Set("X-Ops-CSRF", csrf)
	withCSRFRec := httptest.NewRecorder()
	h.ServeHTTP(withCSRFRec, withCSRF)
	if withCSRFRec.Code != http.StatusOK {
		t.Fatalf("expected 200 with CSRF token, got %d: %s", withCSRFRec.Code, withCSRFRec.Body.String())
	}

	// Rate limit after 5 failed attempts from a distinct IP.
	for i := 0; i < maxLoginFailures; i++ {
		badBody, _ := json.Marshal(map[string]string{"username": "admin", "password": "wrong"})
		badReq := httptest.NewRequest(http.MethodPost, "/ops/api/login", bytes.NewReader(badBody))
		badReq.RemoteAddr = "198.51.100.44:5000"
		badRec := httptest.NewRecorder()
		h.ServeHTTP(badRec, badReq)
		expected := http.StatusUnauthorized
		if i == maxLoginFailures-1 {
			expected = http.StatusTooManyRequests
		}
		if badRec.Code != expected {
			t.Fatalf("attempt %d: expected %d, got %d", i+1, expected, badRec.Code)
		}
	}
}

func TestProberClassifiesOpenRefusedTimeoutOffline(t *testing.T) {
	dialFn := func(_ context.Context, addr string) (net.Conn, error) {
		switch {
		case strings.HasPrefix(addr, "100.96.0.10:"):
			c1, c2 := net.Pipe()
			go func() { _ = c2.Close() }()
			return c1, nil
		case strings.HasPrefix(addr, "100.96.0.11:"):
			return nil, errors.New("connect: connection refused")
		case strings.HasPrefix(addr, "100.96.0.12:"):
			return nil, context.DeadlineExceeded
		default:
			return nil, errors.New("connect: no route to host")
		}
	}
	prober := NewProber("wg0", false, dialFn, nil)
	routers := []registry.RouterRecord{
		{RouterID: "r_open", Protocol: registry.ProtocolSSTP, TunnelIP: "100.96.0.10"},
		{RouterID: "r_refused", Protocol: registry.ProtocolSSTP, TunnelIP: "100.96.0.11"},
		{RouterID: "r_timeout", Protocol: registry.ProtocolSSTP, TunnelIP: "100.96.0.12"},
		{RouterID: "r_offline", Protocol: registry.ProtocolSSTP, TunnelIP: "100.96.0.13"},
	}
	prober.ProbeAll(context.Background(), routers)
	snaps := prober.BuildSnapshot(routers, nil, nil)
	got := make(map[string]string)
	for _, s := range snaps {
		got[s.RouterID] = s.WinboxPort.Status
	}
	if got["r_open"] != PortStatusOpen ||
		got["r_refused"] != PortStatusRefused ||
		got["r_timeout"] != PortStatusTimeout ||
		got["r_offline"] != PortStatusOffline {
		t.Fatalf("unexpected probe classification: %+v", got)
	}
}

func TestRouterWinboxControlsOpenResetToggleClose(t *testing.T) {
	h, store, _ := newTestOpsHandler(t, "Secret#123")
	rec, err := store.PairRouter(context.Background(), registry.PairInput{
		RouterID:   "rtr_test01",
		OwnerUID:   "owner-1",
		RouterName: "Main Router",
		Protocol:   registry.ProtocolSSTP,
	})
	if err != nil {
		t.Fatalf("PairRouter: %v", err)
	}

	cookie, csrf := loginTestOps(t, h, "Secret#123")
	doReq := func(method, target string, body string) *httptest.ResponseRecorder {
		var reader io.Reader
		if body != "" {
			reader = strings.NewReader(body)
		}
		req := httptest.NewRequest(method, target, reader)
		req.AddCookie(cookie)
		req.Header.Set("X-Ops-CSRF", csrf)
		rr := httptest.NewRecorder()
		h.ServeHTTP(rr, req)
		return rr
	}

	openRR := doReq(http.MethodPost, "/ops/api/routers/"+rec.RouterID+"/winbox/open", `{"ttlMinutes":30}`)
	if openRR.Code != http.StatusOK {
		t.Fatalf("open expected 200, got %d: %s", openRR.Code, openRR.Body.String())
	}
	var opened winbox.Session
	if err := json.Unmarshal(openRR.Body.Bytes(), &opened); err != nil {
		t.Fatalf("decode open response: %v", err)
	}
	if !opened.FirstIPLockEnabled || opened.Port <= 0 {
		t.Fatalf("unexpected opened session: %+v", opened)
	}

	// Disable lock.
	toggleOff := doReq(http.MethodPost, "/ops/api/routers/"+rec.RouterID+"/winbox/toggle-lock", `{"enabled":false}`)
	if toggleOff.Code != http.StatusOK {
		t.Fatalf("toggle off expected 200, got %d: %s", toggleOff.Code, toggleOff.Body.String())
	}
	var offSess winbox.Session
	_ = json.Unmarshal(toggleOff.Body.Bytes(), &offSess)
	if offSess.FirstIPLockEnabled {
		t.Fatalf("expected FirstIPLockEnabled=false after toggle")
	}

	// Reset lock re-arms lock and clears IP.
	resetRR := doReq(http.MethodPost, "/ops/api/routers/"+rec.RouterID+"/winbox/reset-lock", "")
	if resetRR.Code != http.StatusOK {
		t.Fatalf("reset lock expected 200, got %d: %s", resetRR.Code, resetRR.Body.String())
	}
	var resetSess winbox.Session
	_ = json.Unmarshal(resetRR.Body.Bytes(), &resetSess)
	if !resetSess.FirstIPLockEnabled || resetSess.LockedClientIP != "" {
		t.Fatalf("unexpected reset session: %+v", resetSess)
	}

	// Close session.
	closeRR := doReq(http.MethodDelete, "/ops/api/routers/"+rec.RouterID+"/winbox", "")
	if closeRR.Code != http.StatusOK {
		t.Fatalf("close expected 200, got %d: %s", closeRR.Code, closeRR.Body.String())
	}
}

func TestSSEStreamInitialEvent(t *testing.T) {
	h, _, _ := newTestOpsHandler(t, "Secret#123")
	cookie, _ := loginTestOps(t, h, "Secret#123")

	ctx, cancel := context.WithCancel(context.Background())
	req := httptest.NewRequest(http.MethodGet, "/ops/api/stream", nil).WithContext(ctx)
	req.AddCookie(cookie)
	rec := httptest.NewRecorder()

	done := make(chan struct{})
	go func() {
		defer close(done)
		h.ServeHTTP(rec, req)
	}()

	time.Sleep(80 * time.Millisecond)
	cancel()
	<-done

	if ct := rec.Header().Get("Content-Type"); !strings.HasPrefix(ct, "text/event-stream") {
		t.Fatalf("expected text/event-stream content type, got %q", ct)
	}
	sc := bufio.NewScanner(rec.Body)
	foundEvent := false
	foundData := false
	for sc.Scan() {
		line := sc.Text()
		if line == "event: overview" {
			foundEvent = true
		}
		if strings.HasPrefix(line, "data: {") {
			foundData = true
		}
	}
	if !foundEvent || !foundData {
		t.Fatalf("expected initial SSE overview event and JSON data, got:\n%s", rec.Body.String())
	}
}

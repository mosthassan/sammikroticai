package gateway

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"sammikrotik/cloud-relay/internal/auth"
	"sammikrotik/cloud-relay/internal/config"
	"sammikrotik/cloud-relay/internal/entitlement"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/winbox"
)

type stubVerifier struct {
	users map[string]auth.VerifiedUser
}

func (s *stubVerifier) VerifyIDToken(_ context.Context, rawToken string) (auth.VerifiedUser, error) {
	if u, ok := s.users[rawToken]; ok {
		return u, nil
	}
	return auth.VerifiedUser{}, errors.New("invalid token")
}

func (s *stubVerifier) VerifyAppCheck(_ context.Context, rawToken string) error {
	if rawToken == "" {
		return errors.New("missing app check")
	}
	return nil
}

type memoryFirestore struct {
	mu       sync.Mutex
	subs     map[string]*firestore.SubscriptionDoc
	bindings map[string]*firestore.DeviceBindingDoc
}

func (m *memoryFirestore) GetUserSubscription(_ context.Context, uid string) (*firestore.SubscriptionDoc, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if s, ok := m.subs[uid]; ok {
		return s, nil
	}
	return nil, firestore.ErrNotFound
}

func (m *memoryFirestore) GetDeviceBinding(_ context.Context, uid string) (*firestore.DeviceBindingDoc, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if b, ok := m.bindings[uid]; ok {
		return b, nil
	}
	return nil, firestore.ErrNotFound
}

func (m *memoryFirestore) ListUsedVouchersByUID(_ context.Context, _ string) ([]firestore.VoucherDoc, error) {
	return nil, nil
}

func (m *memoryFirestore) UpsertCloudRouter(_ context.Context, _ string, _ firestore.CloudRouterDoc) error {
	return nil
}

func (m *memoryFirestore) DeleteCloudRouter(_ context.Context, _ string, _ string) error {
	return nil
}

func TestGateway_PairOwnershipSubscriptionAndSSRFGates(t *testing.T) {
	fs := &memoryFirestore{
		subs: map[string]*firestore.SubscriptionDoc{
			"owner-ent":  {Tier: "ENTERPRISE", ExpirationEpochMs: time.Now().Add(24 * time.Hour).UnixMilli(), IsActive: true},
			"owner-pro":  {Tier: "PRO", ExpirationEpochMs: time.Now().Add(24 * time.Hour).UnixMilli(), IsActive: true},
			"owner-free": {Tier: "FREE", IsActive: true},
			"other-ent":  {Tier: "ENTERPRISE", ExpirationEpochMs: time.Now().Add(24 * time.Hour).UnixMilli(), IsActive: true},
		},
	}
	verifier := &stubVerifier{
		users: map[string]auth.VerifiedUser{
			"tok-ent":   {UID: "owner-ent", Email: "ent@isp.com"},
			"tok-pro":   {UID: "owner-pro", Email: "pro@isp.com"},
			"tok-free":  {UID: "owner-free", Email: "free@isp.com"},
			"tok-other": {UID: "other-ent", Email: "other@isp.com"},
		},
	}
	entChecker, err := entitlement.NewChecker(fs, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	store, err := registry.NewStore("", "100.96", "100.96.0.1", registry.NoopProvisioner{})
	if err != nil {
		t.Fatalf("NewStore: %v", err)
	}

	var dialedTarget string
	srv := NewServer(Dependencies{
		Config: config.Config{
			PublicRelayEndpoint: "wss://relay.example.com",
			PublicVPNHost:       "vpn.example.com",
			WGListenPort:        51820,
			WGServerPublicKey:   "SRV_PUB_KEY",
			TunnelServerIP:      "100.96.0.1",
			DefaultSocksPort:    1080,
			MaxSessionsPerUser:  3,
			SessionMaxKbps:      2048,
			IdleTimeout:         time.Minute,
		},
		Verifier:    verifier,
		Entitlement: entChecker,
		Registry:    store,
		Firestore:   fs,
		DialTarget: func(_ context.Context, r registry.RouterRecord, host string, port int, tlsUnwrap bool, _ string) (net.Conn, error) {
			dialedTarget = host
			c1, c2 := net.Pipe()
			_ = c2.Close()
			return c1, nil
		},
	})

	// 1. Free user rejected with 402 Payment Required
	reqFree := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(`{"protocol":"SSTP","routerName":"R1"}`))
	reqFree.Header.Set("Authorization", "Bearer tok-free")
	wFree := httptest.NewRecorder()
	srv.ServeHTTP(wFree, reqFree)
	if wFree.Code != http.StatusPaymentRequired {
		t.Fatalf("expected 402 for free user, got %d (%s)", wFree.Code, wFree.Body.String())
	}

	// 1b. Pro user rejected with 402 Payment Required (remote access is exclusive to ENTERPRISE / Pro Max)
	reqPro := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(`{"protocol":"SSTP","routerName":"R2"}`))
	reqPro.Header.Set("Authorization", "Bearer tok-pro")
	wPro := httptest.NewRecorder()
	srv.ServeHTTP(wPro, reqPro)
	if wPro.Code != http.StatusPaymentRequired {
		t.Fatalf("expected 402 for PRO user, got %d (%s)", wPro.Code, wPro.Body.String())
	}

	// 2. Enterprise (Pro Max) user pairs WireGuard router successfully
	reqPair := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(`{"routerId":"r-pro-1","protocol":"WIREGUARD","wgPublicKey":"CLIENT_PUB_KEY","routerName":"Tower-1"}`))
	reqPair.Header.Set("Authorization", "Bearer tok-ent")
	wPair := httptest.NewRecorder()
	srv.ServeHTTP(wPair, reqPair)
	if wPair.Code != http.StatusOK {
		t.Fatalf("expected 200 pair, got %d (%s)", wPair.Code, wPair.Body.String())
	}
	var pairResp map[string]any
	if err := json.Unmarshal(wPair.Body.Bytes(), &pairResp); err != nil {
		t.Fatalf("unmarshal pair: %v", err)
	}
	if pairResp["tunnelIp"] != "100.96.0.10" {
		t.Fatalf("expected first allocated tunnelIp 100.96.0.10, got %v", pairResp["tunnelIp"])
	}
	script, _ := pairResp["routerOsScript"].(string)
	for _, needle := range []string{
		"public-key=\"SRV_PUB_KEY\"",
		"persistent-keepalive=25s",
		"dst-port=8728,8729,8291,1080",
		"/ip service set api disabled=no port=8728",
		"/ip service set winbox disabled=no",
	} {
		if !bytes.Contains([]byte(script), []byte(needle)) {
			t.Fatalf("expected routerOsScript to contain %q, got:\n%s", needle, script)
		}
	}

	// 3. Another user cannot access r-pro-1 (403 Forbidden)
	reqCross := httptest.NewRequest(http.MethodGet, "/v1/tunnel/r-pro-1?targetHost=ROUTER_SELF&targetPort=8729", nil)
	reqCross.Header.Set("Authorization", "Bearer tok-other")
	wCross := httptest.NewRecorder()
	srv.ServeHTTP(wCross, reqCross)
	if wCross.Code != http.StatusForbidden {
		t.Fatalf("expected 403 cross-tenant denial, got %d", wCross.Code)
	}

	// 4. SSRF target rejected (400 Bad Request)
	reqSSRF := httptest.NewRequest(http.MethodGet, "/v1/tunnel/r-pro-1?targetHost=169.254.169.254&targetPort=80", nil)
	reqSSRF.Header.Set("Authorization", "Bearer tok-ent")
	wSSRF := httptest.NewRecorder()
	srv.ServeHTTP(wSSRF, reqSSRF)
	if wSSRF.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 SSRF rejection, got %d", wSSRF.Code)
	}

	// 5. Status check succeeds for owner
	reqStatus := httptest.NewRequest(http.MethodGet, "/v1/routers/r-pro-1/status", nil)
	reqStatus.Header.Set("Authorization", "Bearer tok-ent")
	wStatus := httptest.NewRecorder()
	srv.ServeHTTP(wStatus, reqStatus)
	if wStatus.Code != http.StatusOK || dialedTarget != "ROUTER_SELF" {
		t.Fatalf("expected status 200 and dialedTarget=ROUTER_SELF, got %d / %s", wStatus.Code, dialedTarget)
	}

	// 6. RouterOS v6 SSTP provisioning script includes TLS 1.2 compatibility flags
	reqSstp := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(`{"routerId":"r-v6-1","protocol":"SSTP","routerName":"Legacy-v6"}`))
	reqSstp.Header.Set("Authorization", "Bearer tok-ent")
	wSstp := httptest.NewRecorder()
	srv.ServeHTTP(wSstp, reqSstp)
	if wSstp.Code != http.StatusOK {
		t.Fatalf("expected 200 SSTP pair, got %d (%s)", wSstp.Code, wSstp.Body.String())
	}
	var sstpResp map[string]any
	if err := json.Unmarshal(wSstp.Body.Bytes(), &sstpResp); err != nil {
		t.Fatalf("unmarshal sstp pair: %v", err)
	}
	sstpScript, _ := sstpResp["routerOsScript"].(string)
	for _, needle := range []string{
		"tls-version=only-1.2",
		"verify-server-certificate=no",
		"verify-server-address-from-certificate=no",
		"/ip service set api disabled=no port=8728",
	} {
		if !bytes.Contains([]byte(sstpScript), []byte(needle)) {
			t.Fatalf("expected SSTP script to contain %q, got:\n%s", needle, sstpScript)
		}
	}

	// 7. Invalid routerId with traversal / illegal chars rejected (400 Bad Request)
	reqBadID := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(`{"routerId":"../evil","protocol":"SSTP","routerName":"Bad"}`))
	reqBadID.Header.Set("Authorization", "Bearer tok-ent")
	wBadID := httptest.NewRecorder()
	srv.ServeHTTP(wBadID, reqBadID)
	if wBadID.Code != http.StatusBadRequest {
		t.Fatalf("expected 400 for invalid routerId, got %d (%s)", wBadID.Code, wBadID.Body.String())
	}
}

func TestGateway_SupportPassEngineersDeviceMismatchAndWinbox(t *testing.T) {
	fs := &memoryFirestore{
		subs: map[string]*firestore.SubscriptionDoc{
			"owner-ent": {Tier: "ENTERPRISE", ExpirationEpochMs: time.Now().Add(24 * time.Hour).UnixMilli(), IsActive: true},
		},
		bindings: map[string]*firestore.DeviceBindingDoc{
			"owner-ent": {BoundDeviceIDs: []string{"OWNER-DEV-1"}, MaxDevices: 1},
		},
	}
	verifier := &stubVerifier{
		users: map[string]auth.VerifiedUser{
			"tok-owner":      {UID: "owner-ent", Email: "owner@isp.com", EmailVerified: true},
			"tok-eng":        {UID: "eng-1", Email: "eng@isp.com", EmailVerified: true},
			"tok-eng-unver":  {UID: "eng-2", Email: "eng@isp.com", EmailVerified: false},
			"tok-stranger":   {UID: "stranger-1", Email: "stranger@isp.com", EmailVerified: true},
		},
	}
	entChecker, err := entitlement.NewChecker(fs, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	store, err := registry.NewStore("", "100.96", "100.96.0.1", registry.NoopProvisioner{})
	if err != nil {
		t.Fatalf("NewStore: %v", err)
	}
	wbMgr := winbox.NewManager("winbox.test.local", 45000, 45010, func(_ context.Context, _ string) (net.Conn, error) {
		c1, c2 := net.Pipe()
		_ = c2.Close()
		return c1, nil
	})
	defer wbMgr.CloseAll()

	srv := NewServer(Dependencies{
		Config: config.Config{
			PublicRelayEndpoint: "wss://relay.example.com",
			PublicVPNHost:       "vpn.example.com",
			WGListenPort:        51820,
			WGServerPublicKey:   "SRV_PUB_KEY",
			TunnelServerIP:      "100.96.0.1",
			DefaultSocksPort:    1080,
			MaxSessionsPerUser:  3,
			SessionMaxKbps:      2048,
			IdleTimeout:         time.Minute,
		},
		Verifier:    verifier,
		Entitlement: entChecker,
		Registry:    store,
		Firestore:   fs,
		Winbox:      wbMgr,
		DialTarget: func(_ context.Context, _ registry.RouterRecord, _ string, _ int, _ bool, _ string) (net.Conn, error) {
			c1, c2 := net.Pipe()
			_ = c2.Close()
			return c1, nil
		},
	})

	// Pair router on bound owner device
	reqPair := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(`{"routerId":"rtr_test0001","protocol":"WIREGUARD","wgPublicKey":"PUB1","routerName":"Main"}`))
	reqPair.Header.Set("Authorization", "Bearer tok-owner")
	reqPair.Header.Set("X-Sam-Device-Id", "OWNER-DEV-1")
	wPair := httptest.NewRecorder()
	srv.ServeHTTP(wPair, reqPair)
	if wPair.Code != http.StatusOK {
		t.Fatalf("expected 200 pair, got %d (%s)", wPair.Code, wPair.Body.String())
	}

	// Owner from a different device gets 403 DEVICE_MISMATCH
	reqMismatch := httptest.NewRequest(http.MethodGet, "/v1/routers/rtr_test0001/status", nil)
	reqMismatch.Header.Set("Authorization", "Bearer tok-owner")
	reqMismatch.Header.Set("X-Sam-Device-Id", "OTHER-DEV-9")
	wMismatch := httptest.NewRecorder()
	srv.ServeHTTP(wMismatch, reqMismatch)
	if wMismatch.Code != http.StatusForbidden {
		t.Fatalf("expected 403 DEVICE_MISMATCH, got %d (%s)", wMismatch.Code, wMismatch.Body.String())
	}

	// Create support pass and verify access for stranger with pass
	reqCreatePass := httptest.NewRequest(http.MethodPost, "/v1/routers/rtr_test0001/support-pass", bytes.NewBufferString(`{"ttlHours":6}`))
	reqCreatePass.Header.Set("Authorization", "Bearer tok-owner")
	reqCreatePass.Header.Set("X-Sam-Device-Id", "OWNER-DEV-1")
	wPass := httptest.NewRecorder()
	srv.ServeHTTP(wPass, reqCreatePass)
	if wPass.Code != http.StatusOK {
		t.Fatalf("expected 200 create support pass, got %d (%s)", wPass.Code, wPass.Body.String())
	}
	var passResp map[string]any
	_ = json.Unmarshal(wPass.Body.Bytes(), &passResp)
	passCode, _ := passResp["code"].(string)
	if passCode == "" {
		t.Fatalf("expected non-empty support pass code")
	}

	reqUsePass := httptest.NewRequest(http.MethodGet, "/v1/routers/rtr_test0001/status", nil)
	reqUsePass.Header.Set("Authorization", "Bearer tok-stranger")
	reqUsePass.Header.Set("X-Sam-Support-Pass", passCode)
	wUsePass := httptest.NewRecorder()
	srv.ServeHTTP(wUsePass, reqUsePass)
	if wUsePass.Code != http.StatusOK {
		t.Fatalf("expected 200 status via support pass, got %d (%s)", wUsePass.Code, wUsePass.Body.String())
	}

	// Revoke pass -> stranger rejected with 403
	reqRevoke := httptest.NewRequest(http.MethodDelete, "/v1/routers/rtr_test0001/support-pass", nil)
	reqRevoke.Header.Set("Authorization", "Bearer tok-owner")
	reqRevoke.Header.Set("X-Sam-Device-Id", "OWNER-DEV-1")
	wRevoke := httptest.NewRecorder()
	srv.ServeHTTP(wRevoke, reqRevoke)
	if wRevoke.Code != http.StatusOK {
		t.Fatalf("expected 200 revoke pass, got %d", wRevoke.Code)
	}
	reqAfterRevoke := httptest.NewRequest(http.MethodGet, "/v1/routers/rtr_test0001/status", nil)
	reqAfterRevoke.Header.Set("Authorization", "Bearer tok-stranger")
	reqAfterRevoke.Header.Set("X-Sam-Support-Pass", passCode)
	wAfterRevoke := httptest.NewRecorder()
	srv.ServeHTTP(wAfterRevoke, reqAfterRevoke)
	if wAfterRevoke.Code != http.StatusForbidden {
		t.Fatalf("expected 403 after pass revoke, got %d", wAfterRevoke.Code)
	}

	// Authorized engineer emails: verified passes, unverified rejected
	reqSetEng := httptest.NewRequest(http.MethodPut, "/v1/routers/rtr_test0001/engineers", bytes.NewBufferString(`{"emails":["eng@isp.com"]}`))
	reqSetEng.Header.Set("Authorization", "Bearer tok-owner")
	reqSetEng.Header.Set("X-Sam-Device-Id", "OWNER-DEV-1")
	wSetEng := httptest.NewRecorder()
	srv.ServeHTTP(wSetEng, reqSetEng)
	if wSetEng.Code != http.StatusOK {
		t.Fatalf("expected 200 set engineers, got %d (%s)", wSetEng.Code, wSetEng.Body.String())
	}

	reqEngOK := httptest.NewRequest(http.MethodGet, "/v1/routers/rtr_test0001/status", nil)
	reqEngOK.Header.Set("Authorization", "Bearer tok-eng")
	wEngOK := httptest.NewRecorder()
	srv.ServeHTTP(wEngOK, reqEngOK)
	if wEngOK.Code != http.StatusOK {
		t.Fatalf("expected 200 verified engineer status, got %d (%s)", wEngOK.Code, wEngOK.Body.String())
	}

	reqEngUnver := httptest.NewRequest(http.MethodGet, "/v1/routers/rtr_test0001/status", nil)
	reqEngUnver.Header.Set("Authorization", "Bearer tok-eng-unver")
	wEngUnver := httptest.NewRecorder()
	srv.ServeHTTP(wEngUnver, reqEngUnver)
	if wEngUnver.Code != http.StatusForbidden {
		t.Fatalf("expected 403 unverified engineer, got %d", wEngUnver.Code)
	}

	// WinBox temporary session open & close
	reqWbOpen := httptest.NewRequest(http.MethodPost, "/v1/routers/rtr_test0001/winbox-session", bytes.NewBufferString(`{"ttlMinutes":30}`))
	reqWbOpen.Header.Set("Authorization", "Bearer tok-owner")
	reqWbOpen.Header.Set("X-Sam-Device-Id", "OWNER-DEV-1")
	wWbOpen := httptest.NewRecorder()
	srv.ServeHTTP(wWbOpen, reqWbOpen)
	if wWbOpen.Code != http.StatusOK {
		t.Fatalf("expected 200 winbox open, got %d (%s)", wWbOpen.Code, wWbOpen.Body.String())
	}
	reqWbClose := httptest.NewRequest(http.MethodDelete, "/v1/routers/rtr_test0001/winbox-session", nil)
	reqWbClose.Header.Set("Authorization", "Bearer tok-owner")
	reqWbClose.Header.Set("X-Sam-Device-Id", "OWNER-DEV-1")
	wWbClose := httptest.NewRecorder()
	srv.ServeHTTP(wWbClose, reqWbClose)
	if wWbClose.Code != http.StatusOK {
		t.Fatalf("expected 200 winbox close, got %d", wWbClose.Code)
	}
}

func dialTestWebSocket(t *testing.T, tsURL, path string, headers map[string]string) (net.Conn, *bufio.Reader) {
	t.Helper()
	addr := strings.TrimPrefix(tsURL, "http://")
	conn, err := net.DialTimeout("tcp", addr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial ws server %s: %v", addr, err)
	}
	var req strings.Builder
	req.WriteString("GET " + path + " HTTP/1.1\r\n")
	req.WriteString("Host: " + addr + "\r\n")
	req.WriteString("Upgrade: websocket\r\n")
	req.WriteString("Connection: Upgrade\r\n")
	req.WriteString("Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n")
	req.WriteString("Sec-WebSocket-Version: 13\r\n")
	for k, v := range headers {
		req.WriteString(fmt.Sprintf("%s: %s\r\n", k, v))
	}
	req.WriteString("\r\n")
	if _, err := conn.Write([]byte(req.String())); err != nil {
		_ = conn.Close()
		t.Fatalf("write ws upgrade: %v", err)
	}
	br := bufio.NewReader(conn)
	statusLine, err := br.ReadString('\n')
	if err != nil || !strings.Contains(statusLine, "101") {
		_ = conn.Close()
		t.Fatalf("expected 101 Switching Protocols, got %q (err=%v)", statusLine, err)
	}
	for {
		line, err := br.ReadString('\n')
		if err != nil {
			_ = conn.Close()
			t.Fatalf("read ws headers: %v", err)
		}
		if line == "\r\n" || line == "\n" {
			break
		}
	}
	return conn, br
}

func waitForWsClosed(t *testing.T, conn net.Conn, br *bufio.Reader, timeout time.Duration) {
	t.Helper()
	_ = conn.SetReadDeadline(time.Now().Add(timeout))
	buf := make([]byte, 256)
	for {
		n, err := br.Read(buf)
		if err != nil {
			if netErr, ok := err.(net.Error); ok && netErr.Timeout() {
				t.Fatalf("expected WebSocket session to be closed within %v, but timed out", timeout)
			}
			return
		}
		// Close control frame opcode (0x88) signals server-initiated close.
		if n >= 2 && (buf[0]&0x0F) == 0x08 {
			return
		}
	}
}

func TestGateway_SupportPassRotationAutoExpiryAndProtocolNormalization(t *testing.T) {
	fs := &memoryFirestore{
		subs: map[string]*firestore.SubscriptionDoc{
			"owner-ent": {Tier: "ENTERPRISE", ExpirationEpochMs: time.Now().Add(24 * time.Hour).UnixMilli(), IsActive: true},
		},
	}
	verifier := &stubVerifier{
		users: map[string]auth.VerifiedUser{
			"tok-owner": {UID: "owner-ent", Email: "owner@isp.com", EmailVerified: true},
			"tok-tech":  {UID: "tech-1", Email: "tech@isp.com", EmailVerified: true},
		},
	}
	entChecker, err := entitlement.NewChecker(fs, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	store, err := registry.NewStore("", "100.96", "100.96.0.1", registry.NoopProvisioner{})
	if err != nil {
		t.Fatalf("NewStore: %v", err)
	}

	// 1. handlePair must reject empty WGServerPublicKey for "" and lowercase "wireguard"
	srvNoWG := NewServer(Dependencies{
		Config: config.Config{
			PublicRelayEndpoint: "wss://relay.example.com",
			PublicVPNHost:       "vpn.example.com",
			WGListenPort:        51820,
			WGServerPublicKey:   "",
			TunnelServerIP:      "100.96.0.1",
			DefaultSocksPort:    1080,
		},
		Verifier:    verifier,
		Entitlement: entChecker,
		Registry:    store,
		Firestore:   fs,
	})
	for _, payload := range []string{
		`{"routerId":"rtr_emptyproto","protocol":"","wgPublicKey":"PUB1","routerName":"R1"}`,
		`{"routerId":"rtr_lowerproto","protocol":"wireguard","wgPublicKey":"PUB1","routerName":"R2"}`,
	} {
		req := httptest.NewRequest(http.MethodPost, "/v1/pair", bytes.NewBufferString(payload))
		req.Header.Set("Authorization", "Bearer tok-owner")
		w := httptest.NewRecorder()
		srvNoWG.ServeHTTP(w, req)
		if w.Code != http.StatusInternalServerError {
			t.Fatalf("expected 500 missing WGServerPublicKey for payload %s, got %d (%s)", payload, w.Code, w.Body.String())
		}
	}

	// 2. Live WebSocket server for support pass rotation & automatic TTL expiry tests
	srv := NewServer(Dependencies{
		Config: config.Config{
			PublicRelayEndpoint: "wss://relay.example.com",
			PublicVPNHost:       "vpn.example.com",
			WGListenPort:        51820,
			WGServerPublicKey:   "SRV_PUB_KEY",
			TunnelServerIP:      "100.96.0.1",
			DefaultSocksPort:    1080,
			MaxSessionsPerUser:  5,
			SessionMaxKbps:      2048,
			IdleTimeout:         time.Minute,
		},
		Verifier:    verifier,
		Entitlement: entChecker,
		Registry:    store,
		Firestore:   fs,
		DialTarget: func(_ context.Context, _ registry.RouterRecord, _ string, _ int, _ bool, _ string) (net.Conn, error) {
			c1, c2 := net.Pipe()
			t.Cleanup(func() { _ = c2.Close() })
			return c1, nil
		},
	})
	ts := httptest.NewServer(srv)
	defer func() {
		srv.CloseAllTunnels()
		ts.Close()
	}()

	// Pair router
	if _, err := store.PairRouter(context.Background(), registry.PairInput{
		RouterID:    "rtr_ws_test1",
		OwnerUID:    "owner-ent",
		RouterName:  "WS-Main",
		Protocol:    registry.ProtocolWireGuard,
		WGPublicKey: "CLIENT_PUB_1",
	}); err != nil {
		t.Fatalf("PairRouter: %v", err)
	}

	// Create support pass P1
	pass1, _, err := store.SetSupportPass("rtr_ws_test1", "owner-ent", 1)
	if err != nil {
		t.Fatalf("SetSupportPass: %v", err)
	}

	// Query-string ?supportPass= MUST be rejected (header-only enforcement)
	reqQuery := httptest.NewRequest(http.MethodGet, "/v1/routers/rtr_ws_test1/status?supportPass="+pass1, nil)
	reqQuery.Header.Set("Authorization", "Bearer tok-tech")
	wQuery := httptest.NewRecorder()
	srv.ServeHTTP(wQuery, reqQuery)
	if wQuery.Code != http.StatusForbidden {
		t.Fatalf("expected 403 when supportPass is supplied via query param, got %d", wQuery.Code)
	}

	// Open active WS tunnel using P1 in X-Sam-Support-Pass header
	ws1, br1 := dialTestWebSocket(t, ts.URL, "/v1/tunnel/rtr_ws_test1?targetHost=ROUTER_SELF&targetPort=8728", map[string]string{
		"Authorization":      "Bearer tok-tech",
		"X-Sam-Support-Pass": pass1,
	})
	defer ws1.Close()

	// Rotate support pass via POST /support-pass -> active WS session MUST close immediately
	reqRotate := httptest.NewRequest(http.MethodPost, "/v1/routers/rtr_ws_test1/support-pass", bytes.NewBufferString(`{"ttlHours":1}`))
	reqRotate.Header.Set("Authorization", "Bearer tok-owner")
	wRotate := httptest.NewRecorder()
	srv.ServeHTTP(wRotate, reqRotate)
	if wRotate.Code != http.StatusOK {
		t.Fatalf("expected 200 pass rotation, got %d (%s)", wRotate.Code, wRotate.Body.String())
	}
	waitForWsClosed(t, ws1, br1, 2*time.Second)

	// 3. Short-TTL support pass WS session MUST auto-close when ExpiresAtEpochMs is reached
	shortPass, _, err := store.SetSupportPassWithTTL("rtr_ws_test1", "owner-ent", 250*time.Millisecond)
	if err != nil {
		t.Fatalf("SetSupportPassWithTTL: %v", err)
	}
	ws2, br2 := dialTestWebSocket(t, ts.URL, "/v1/tunnel/rtr_ws_test1?targetHost=ROUTER_SELF&targetPort=8728", map[string]string{
		"Authorization":      "Bearer tok-tech",
		"X-Sam-Support-Pass": shortPass,
	})
	defer ws2.Close()

	waitForWsClosed(t, ws2, br2, 2*time.Second)
}



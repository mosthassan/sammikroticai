package gateway

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"sync"
	"testing"
	"time"

	"sammikrotik/cloud-relay/internal/auth"
	"sammikrotik/cloud-relay/internal/config"
	"sammikrotik/cloud-relay/internal/entitlement"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/registry"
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
	mu   sync.Mutex
	subs map[string]*firestore.SubscriptionDoc
}

func (m *memoryFirestore) GetUserSubscription(_ context.Context, uid string) (*firestore.SubscriptionDoc, error) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if s, ok := m.subs[uid]; ok {
		return s, nil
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
		"dst-port=8728,8729,1080",
		"/ip service set api disabled=no port=8728",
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

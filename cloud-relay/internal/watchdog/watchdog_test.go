package watchdog

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"net"
	"path/filepath"
	"testing"

	"sammikrotik/cloud-relay/internal/entitlement"
	"sammikrotik/cloud-relay/internal/fcm"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/registry"
)

func testMasterKeyB64(t *testing.T) string {
	t.Helper()
	key := make([]byte, 32)
	if _, err := rand.Read(key); err != nil {
		t.Fatalf("rand.Read: %v", err)
	}
	return base64.StdEncoding.EncodeToString(key)
}

func TestCredentialCipher_RoundTripAndTamperRejection(t *testing.T) {
	cipher, err := NewCredentialCipher(testMasterKeyB64(t))
	if err != nil {
		t.Fatalf("NewCredentialCipher: %v", err)
	}
	secret := "RoWatchdogPass_2026_Secure"
	enc, err := cipher.Encrypt(secret)
	if err != nil {
		t.Fatalf("Encrypt: %v", err)
	}
	if enc == secret {
		t.Fatal("ciphertext must not equal plaintext")
	}
	dec, err := cipher.Decrypt(enc)
	if err != nil {
		t.Fatalf("Decrypt: %v", err)
	}
	if dec != secret {
		t.Fatalf("expected %q, got %q", secret, dec)
	}

	// Tamper with a byte -> must fail authentication
	raw, _ := base64.StdEncoding.DecodeString(enc)
	raw[len(raw)-1] ^= 0xFF
	tampered := base64.StdEncoding.EncodeToString(raw)
	if _, err := cipher.Decrypt(tampered); err == nil {
		t.Fatal("expected tampered ciphertext to fail AES-GCM authentication")
	}
}

func TestEvaluateSample_BaselineFreezeAndDebounceAndRecovery(t *testing.T) {
	intPtr := func(v int) *int { return &v }
	var base *RollingBaseline
	ts := int64(1_700_000_000_000)

	// Warmup 6 healthy samples
	for i := 0; i < 6; i++ {
		out := EvaluateSample(TelemetrySample{
			DeviceID:         "ap_1",
			DeviceName:       "Sector North",
			DeviceIP:         "10.10.1.20",
			NoiseFloorDbm:    intPtr(-95),
			CCQPercent:       intPtr(95),
			ConnectedClients: intPtr(18),
			CapturedAtMs:     ts,
		}, base, 25, 14)
		if out.Transition != TransitionNone {
			t.Fatalf("unexpected transition during warmup: %s", out.Transition)
		}
		b := out.UpdatedBaseline
		base = &b
		ts += 180_000
	}
	baselineNoiseBeforeAttack := base.EwmaNoiseFloorDbm

	// 3 consecutive degraded samples -> alert on 3rd, baseline frozen!
	for i := 1; i <= 3; i++ {
		out := EvaluateSample(TelemetrySample{
			DeviceID:         "ap_1",
			DeviceName:       "Sector North",
			DeviceIP:         "10.10.1.20",
			NoiseFloorDbm:    intPtr(-80),
			CCQPercent:       intPtr(50),
			ConnectedClients: intPtr(18),
			CapturedAtMs:     ts,
		}, base, 30, 20)
		b := out.UpdatedBaseline
		base = &b
		if base.EwmaNoiseFloorDbm != baselineNoiseBeforeAttack {
			t.Fatalf("baseline must stay frozen during degradation: before=%.2f after=%.2f", baselineNoiseBeforeAttack, base.EwmaNoiseFloorDbm)
		}
		if i < 2 && out.Transition != TransitionNone {
			t.Fatalf("alert fired too early on check %d", i)
		}
		if i == 2 && out.HealthScore < criticalHealthThreshold && out.Transition != TransitionAlertDegraded {
			t.Fatalf("expected critical alert on 2nd check, got %s (score=%d)", out.Transition, out.HealthScore)
		}
		ts += 180_000
	}
	if !base.IsAlertActive {
		t.Fatal("expected alert to be active after sustained interference")
	}

	// 2 consecutive healthy checks -> RECOVERED
	var lastTrans Transition
	for i := 0; i < 2; i++ {
		out := EvaluateSample(TelemetrySample{
			DeviceID:         "ap_1",
			DeviceName:       "Sector North",
			DeviceIP:         "10.10.1.20",
			NoiseFloorDbm:    intPtr(-95),
			CCQPercent:       intPtr(94),
			ConnectedClients: intPtr(18),
			CapturedAtMs:     ts,
		}, base, 25, 21)
		b := out.UpdatedBaseline
		base = &b
		lastTrans = out.Transition
		ts += 180_000
	}
	if lastTrans != TransitionRecovered {
		t.Fatalf("expected RECOVERED transition, got %s", lastTrans)
	}
}

type stubRouterLookup struct {
	rec registry.RouterRecord
}

func (s stubRouterLookup) GetByID(routerID string) (registry.RouterRecord, error) {
	if routerID == s.rec.RouterID {
		return s.rec, nil
	}
	return registry.RouterRecord{}, registry.ErrRouterNotFound
}

type stubEntitlement struct {
	dec entitlement.Decision
}

func (s stubEntitlement) CheckOwnerSubscriptionOnly(context.Context, string) entitlement.Decision {
	return s.dec
}

type recordingWatchdogStore struct {
	tokens        []string
	deletedTokens []string
	notifs        []firestore.NotificationDoc
}

func (r *recordingWatchdogStore) ListUserFCMTokens(context.Context, string) ([]string, error) {
	return r.tokens, nil
}
func (r *recordingWatchdogStore) DeleteUserFCMToken(_ context.Context, _ string, tok string) error {
	r.deletedTokens = append(r.deletedTokens, tok)
	return nil
}
func (r *recordingWatchdogStore) WriteUserNotification(_ context.Context, _ string, doc firestore.NotificationDoc) error {
	r.notifs = append(r.notifs, doc)
	return nil
}

type recordingPusher struct {
	msgs []fcm.PushMessage
	err  error
}

func (r *recordingPusher) Send(_ context.Context, msg fcm.PushMessage) error {
	r.msgs = append(r.msgs, msg)
	return r.err
}

func TestScheduler_SkipsWhenActiveWebSocketSessionOrNonProMax(t *testing.T) {
	cipher, _ := NewCredentialCipher(testMasterKeyB64(t))
	stateFile := filepath.Join(t.TempDir(), "watchdog.json")
	dialCount := 0
	dialFn := func(context.Context, registry.RouterRecord, string, int, bool, string) (net.Conn, error) {
		dialCount++
		c1, c2 := net.Pipe()
		_ = c2.Close()
		return c1, nil
	}

	// Case 1: Active WebSocket session -> must skip with 0 dials
	sched, err := NewScheduler(SchedulerDeps{
		StateFile:        stateFile,
		Cipher:           cipher,
		Registry:         stubRouterLookup{rec: registry.RouterRecord{RouterID: "rtr_1", OwnerUID: "owner_1", TunnelIP: "100.96.0.10"}},
		Entitlement:      stubEntitlement{dec: entitlement.Decision{Allowed: true, Tier: "ENTERPRISE"}},
		WatchdogStore:    &recordingWatchdogStore{},
		FCMPusher:        &recordingPusher{},
		DialTarget:       dialFn,
		HasActiveSession: func(routerID string) bool { return routerID == "rtr_1" },
	})
	if err != nil {
		t.Fatalf("NewScheduler: %v", err)
	}
	_, err = sched.Configure(ConfigureInput{
		RouterID: "rtr_1",
		OwnerUID: "owner_1",
		Enabled:  true,
		Targets:  []WatchTarget{{DeviceID: "ap1", DeviceName: "AP1", DeviceIP: "10.10.1.2"}},
	})
	if err != nil {
		t.Fatalf("Configure: %v", err)
	}
	sched.RunOnce(context.Background())
	if dialCount != 0 {
		t.Fatalf("expected 0 dials when owner has active WS tunnel, got %d", dialCount)
	}

	// Case 2: Non-Pro-Max subscription -> must skip with 0 dials
	sched.deps.HasActiveSession = func(string) bool { return false }
	sched.deps.Entitlement = stubEntitlement{dec: entitlement.Decision{Allowed: false, Tier: "PRO"}}
	sched.RunOnce(context.Background())
	if dialCount != 0 {
		t.Fatalf("expected 0 dials for non-Pro-Max tier, got %d", dialCount)
	}
}

func TestROSWordLengthRoundTrip(t *testing.T) {
	lengths := []int{0, 1, 127, 128, 16383, 16384, 65535}
	for _, n := range lengths {
		enc := encodeWordLength(n)
		got, err := readWordLength(bytes.NewReader(enc))
		if err != nil {
			t.Fatalf("readWordLength(%d): %v", n, err)
		}
		if got != n {
			t.Fatalf("word length mismatch: want %d, got %d", n, got)
		}
	}
}

func TestROSReadOnlyCommandAllowlist(t *testing.T) {
	if !isAllowedReadOnlyCommand("/interface/wireless/monitor") {
		t.Fatal("passive monitor must be allowed")
	}
	if isAllowedReadOnlyCommand("/interface/wireless/scan") {
		t.Fatal("disruptive wireless scan must be blocked")
	}
	if isAllowedReadOnlyCommand("/interface/wireless/set") {
		t.Fatal("write command must be blocked")
	}
}

func TestScheduler_DynamicProbePortAndFallback80To443(t *testing.T) {
	cipher, _ := NewCredentialCipher(testMasterKeyB64(t))
	stateFile := filepath.Join(t.TempDir(), "watchdog_ports.json")
	var dialedPorts []int
	dialFn := func(_ context.Context, _ registry.RouterRecord, _ string, port int, _ bool, _ string) (net.Conn, error) {
		dialedPorts = append(dialedPorts, port)
		if port == 80 {
			return nil, net.ErrClosed
		}
		c1, c2 := net.Pipe()
		_ = c2.Close()
		return c1, nil
	}

	sched, err := NewScheduler(SchedulerDeps{
		StateFile:        stateFile,
		Cipher:           cipher,
		Registry:         stubRouterLookup{rec: registry.RouterRecord{RouterID: "rtr_p", OwnerUID: "owner_p", TunnelIP: "100.96.0.12"}},
		Entitlement:      stubEntitlement{dec: entitlement.Decision{Allowed: true, Tier: "ENTERPRISE"}},
		WatchdogStore:    &recordingWatchdogStore{},
		FCMPusher:        &recordingPusher{},
		DialTarget:       dialFn,
		HasActiveSession: func(string) bool { return false },
	})
	if err != nil {
		t.Fatalf("NewScheduler: %v", err)
	}
	_, err = sched.Configure(ConfigureInput{
		RouterID: "rtr_p",
		OwnerUID: "owner_p",
		Enabled:  true,
		Targets: []WatchTarget{
			{DeviceID: "mt_sec", DeviceName: "MT Sector", DeviceIP: "10.10.1.10", ProbePort: 8728},
			{DeviceID: "ubnt_ac", DeviceName: "AC8 Sector", DeviceIP: "10.10.1.20", ProbePort: 0},
		},
	})
	if err != nil {
		t.Fatalf("Configure: %v", err)
	}
	sched.RunOnce(context.Background())

	saw8728 := false
	saw443Fallback := false
	for _, p := range dialedPorts {
		if p == 8728 {
			saw8728 = true
		}
		if p == 443 {
			saw443Fallback = true
		}
	}
	if !saw8728 {
		t.Fatalf("expected configured port 8728 to be probed, got %v", dialedPorts)
	}
	if !saw443Fallback {
		t.Fatalf("expected fallback from closed port 80 to 443, got %v", dialedPorts)
	}
}

func TestScheduler_NotificationIDMatchesFirestoreAndCleansDeadFCMToken(t *testing.T) {
	intPtr := func(v int) *int { return &v }
	store := &recordingWatchdogStore{tokens: []string{"dead_tok_404"}}
	pusher := &recordingPusher{err: &fcm.SendError{StatusCode: 404, Body: `{"error":{"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}`}}
	sched, err := NewScheduler(SchedulerDeps{
		StateFile:     filepath.Join(t.TempDir(), "watchdog_fcm.json"),
		WatchdogStore: store,
		FCMPusher:     pusher,
	})
	if err != nil {
		t.Fatalf("NewScheduler: %v", err)
	}

	ts := int64(1_700_000_000_000)
	for i := 0; i < 6; i++ {
		sched.recordAndNotify(context.Background(), "owner_1", "rtr_1", TelemetrySample{
			DeviceID:      "ap_fcm",
			DeviceName:    "Sector East",
			DeviceIP:      "10.10.1.30",
			NoiseFloorDbm: intPtr(-95),
			CCQPercent:    intPtr(96),
			CapturedAtMs:  ts,
		}, 20, 12)
		ts += 180_000
	}
	for i := 0; i < 2; i++ {
		sched.recordAndNotify(context.Background(), "owner_1", "rtr_1", TelemetrySample{
			DeviceID:      "ap_fcm",
			DeviceName:    "Sector East",
			DeviceIP:      "10.10.1.30",
			NoiseFloorDbm: intPtr(-78),
			CCQPercent:    intPtr(42),
			CapturedAtMs:  ts,
		}, 25, 13)
		ts += 180_000
	}

	if len(store.notifs) != 1 || len(pusher.msgs) != 1 {
		t.Fatalf("expected 1 Firestore notif and 1 FCM push, got notifs=%d pushes=%d", len(store.notifs), len(pusher.msgs))
	}
	if pusher.msgs[0].NotificationID != store.notifs[0].ID {
		t.Fatalf("FCM notificationId (%q) must match Firestore doc ID (%q)", pusher.msgs[0].NotificationID, store.notifs[0].ID)
	}
	if len(store.deletedTokens) != 1 || store.deletedTokens[0] != "dead_tok_404" {
		t.Fatalf("expected dead 404 token to be deleted, got %v", store.deletedTokens)
	}
}


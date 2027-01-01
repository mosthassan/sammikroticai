package entitlement

import (
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"errors"
	"sync/atomic"
	"testing"
	"time"

	"sammikrotik/cloud-relay/internal/firestore"
)

type fakeFirestoreStore struct {
	sub      *firestore.SubscriptionDoc
	subErr   error
	binding  *firestore.DeviceBindingDoc
	bindErr  error
	vouchers []firestore.VoucherDoc
	calls    atomic.Int32
}

func (f *fakeFirestoreStore) GetUserSubscription(_ context.Context, _ string) (*firestore.SubscriptionDoc, error) {
	f.calls.Add(1)
	return f.sub, f.subErr
}

func (f *fakeFirestoreStore) GetDeviceBinding(_ context.Context, _ string) (*firestore.DeviceBindingDoc, error) {
	if f.bindErr != nil {
		return nil, f.bindErr
	}
	if f.binding == nil {
		return nil, firestore.ErrNotFound
	}
	return f.binding, nil
}

func (f *fakeFirestoreStore) ListUsedVouchersByUID(_ context.Context, _ string) ([]firestore.VoucherDoc, error) {
	return f.vouchers, nil
}

func (f *fakeFirestoreStore) UpsertCloudRouter(_ context.Context, _ string, _ firestore.CloudRouterDoc) error {
	return nil
}

func (f *fakeFirestoreStore) DeleteCloudRouter(_ context.Context, _ string, _ string) error {
	return nil
}

func TestChecker_FirestoreEnterpriseCachedForFiveMinutes(t *testing.T) {
	now := time.Unix(1700000000, 0)
	store := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "ENTERPRISE",
			ExpirationEpochMs: now.Add(24 * time.Hour).UnixMilli(),
			IsActive:          true,
		},
	}

	checker, err := NewChecker(store, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	checker.now = func() time.Time { return now }

	d1 := checker.CheckAccess(context.Background(), "uid-1", "owner@isp.com", true, "", "SAM-1")
	if !d1.Allowed || d1.Tier != "ENTERPRISE" {
		t.Fatalf("expected ENTERPRISE allowed, got %+v", d1)
	}
	d2 := checker.CheckAccess(context.Background(), "uid-1", "owner@isp.com", true, "", "SAM-1")
	if !d2.Allowed || store.calls.Load() != 1 {
		t.Fatalf("expected cached hit with 1 store call, got calls=%d", store.calls.Load())
	}

	// Advance past 5-minute TTL and expire subscription
	now = now.Add(6 * time.Minute)
	store.sub = &firestore.SubscriptionDoc{
		Tier:              "FREE",
		ExpirationEpochMs: 0,
		IsActive:          true,
	}
	d3 := checker.CheckAccess(context.Background(), "uid-1", "owner@isp.com", true, "", "SAM-1")
	if d3.Allowed {
		t.Fatalf("expected expired/FREE to be denied, got %+v", d3)
	}
	if store.calls.Load() != 2 {
		t.Fatalf("expected 2 store calls after TTL expiry, got %d", store.calls.Load())
	}
}

func TestChecker_OfflineGraceAndResellerVoucher(t *testing.T) {
	now := time.Unix(1700000000, 0)
	// Expired 3 days ago -> within 7-day grace period (ENTERPRISE allowed)
	store := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "ENTERPRISE",
			ExpirationEpochMs: now.Add(-3 * 24 * time.Hour).UnixMilli(),
			IsActive:          true,
		},
	}
	checker, _ := NewChecker(store, "", 5*time.Minute)
	checker.now = func() time.Time { return now }

	if d := checker.CheckAccess(context.Background(), "uid-grace", "", false, "", ""); !d.Allowed {
		t.Fatalf("expected 3-day expired ENTERPRISE subscription to pass within 7-day grace, got %+v", d)
	}

	// Active PRO subscription must be denied (remote access is exclusive to ENTERPRISE / Pro Max)
	storePro := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "PRO",
			ExpirationEpochMs: now.Add(30 * 24 * time.Hour).UnixMilli(),
			IsActive:          true,
		},
	}
	checkerPro, _ := NewChecker(storePro, "", 5*time.Minute)
	checkerPro.now = func() time.Time { return now }
	if d := checkerPro.CheckAccess(context.Background(), "uid-pro", "", false, "", ""); d.Allowed {
		t.Fatalf("expected PRO subscription to be denied for remote access, got %+v", d)
	}

	// Expired 10 days ago, but has active reseller voucher
	store2 := &fakeFirestoreStore{
		subErr: firestore.ErrNotFound,
		vouchers: []firestore.VoucherDoc{
			{
				Tier:           "ENTERPRISE",
				Status:         "USED",
				DurationMonths: 3,
				UsedByUID:      "uid-v",
				UsedAtEpochMs:  now.Add(-10 * 24 * time.Hour).UnixMilli(),
			},
		},
	}
	checker2, _ := NewChecker(store2, "", 5*time.Minute)
	checker2.now = func() time.Time { return now }
	d := checker2.CheckAccess(context.Background(), "uid-v", "", false, "", "")
	if !d.Allowed || d.Tier != "ENTERPRISE" || d.Source != "RESELLER_VOUCHER" {
		t.Fatalf("expected active reseller voucher, got %+v", d)
	}
}

func TestChecker_RSALicenseTokenAndAdminAllowlist(t *testing.T) {
	priv, err := rsa.GenerateKey(rand.Reader, 2048)
	if err != nil {
		t.Fatalf("generate rsa: %v", err)
	}
	pubDER, err := x509.MarshalPKIXPublicKey(&priv.PublicKey)
	if err != nil {
		t.Fatalf("marshal pub: %v", err)
	}
	pubB64 := base64.StdEncoding.EncodeToString(pubDER)

	now := time.Unix(1700000000, 0)
	checker, err := NewChecker(nil, pubB64, 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	checker.now = func() time.Time { return now }

	exp := now.Add(30 * 24 * time.Hour).UnixMilli()
	payload, _ := json.Marshal(rsaLicensePayload{
		DeviceID:          "SAM-AAAA-BBBB",
		Tier:              "ENTERPRISE",
		ExpirationEpochMs: &exp,
		IssuedAtEpochMs:   now.UnixMilli(),
	})
	sum := sha256.Sum256(payload)
	sig, err := rsa.SignPKCS1v15(rand.Reader, priv, crypto.SHA256, sum[:])
	if err != nil {
		t.Fatalf("sign: %v", err)
	}
	token := base64.StdEncoding.EncodeToString(payload) + "." + base64.StdEncoding.EncodeToString(sig)

	// Matching deviceId passes
	d := checker.CheckAccess(context.Background(), "uid-rsa", "user@example.com", true, token, "SAM-AAAA-BBBB")
	if !d.Allowed || d.Source != "RSA_OFFLINE_TOKEN" {
		t.Fatalf("expected RSA token allowed, got %+v", d)
	}

	// Same UID on a DIFFERENT deviceId MUST be rejected (RSA decision must not poison UID cache)
	dSameUidOtherDev := checker.CheckAccess(context.Background(), "uid-rsa", "user@example.com", true, "", "SAM-OTHER")
	if dSameUidOtherDev.Allowed {
		t.Fatalf("expected same UID on different device without valid RSA token to be denied, got %+v", dSameUidOtherDev)
	}

	// Wrong deviceId rejected
	dBad := checker.CheckAccess(context.Background(), "uid-rsa-2", "user@example.com", true, token, "SAM-OTHER")
	if dBad.Allowed {
		t.Fatalf("expected mismatched deviceId to be denied, got %+v", dBad)
	}

	// Unverified admin email MUST be rejected
	dAdminUnverified := checker.CheckAccess(context.Background(), "uid-admin", "mosthassan.ye@gmail.com", false, "", "")
	if dAdminUnverified.Allowed {
		t.Fatalf("expected unverified admin email to be denied, got %+v", dAdminUnverified)
	}

	// Verified Super Admin email passes via SHA-256 allowlist
	dAdmin := checker.CheckAccess(context.Background(), "uid-admin", "mosthassan.ye@gmail.com", true, "", "")
	if !dAdmin.Allowed || dAdmin.Source != "ADMIN_POLICY" {
		t.Fatalf("expected admin allowlist, got %+v", dAdmin)
	}
}

func TestChecker_DeviceBindingAndOwnerOnlyBypass(t *testing.T) {
	now := time.Unix(1700000000, 0)
	store := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "ENTERPRISE",
			ExpirationEpochMs: now.Add(24 * time.Hour).UnixMilli(),
			IsActive:          true,
		},
		binding: &firestore.DeviceBindingDoc{
			BoundDeviceIDs: []string{"DEV-A"},
			MaxDevices:     1,
		},
	}
	checker, err := NewChecker(store, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	checker.now = func() time.Time { return now }

	// Matching device allowed
	if d := checker.CheckAccess(context.Background(), "uid-bind", "owner@isp.com", true, "", "dev-a"); !d.Allowed {
		t.Fatalf("expected bound device DEV-A allowed, got %+v", d)
	}

	// Second device blocked with DEVICE_MISMATCH
	d2 := checker.CheckAccess(context.Background(), "uid-bind", "owner@isp.com", true, "", "DEV-B")
	if d2.Allowed || d2.Source != "DEVICE_MISMATCH" {
		t.Fatalf("expected DEVICE_MISMATCH for DEV-B, got %+v", d2)
	}

	// Owner-only check (used for authorized engineer / support pass) bypasses device binding
	if dOwner := checker.CheckOwnerSubscriptionOnly(context.Background(), "uid-bind"); !dOwner.Allowed {
		t.Fatalf("expected CheckOwnerSubscriptionOnly to allow owner subscription, got %+v", dOwner)
	}

	// Invalidate clears all device-specific cache entries for uid-bind
	store.binding = &firestore.DeviceBindingDoc{
		BoundDeviceIDs: []string{"DEV-B"},
		MaxDevices:     1,
	}
	checker.Invalidate("uid-bind")
	if dAfter := checker.CheckAccess(context.Background(), "uid-bind", "owner@isp.com", true, "", "DEV-B"); !dAfter.Allowed {
		t.Fatalf("expected DEV-B allowed after binding transfer + Invalidate, got %+v", dAfter)
	}

	// ErrNotFound binding doc keeps backward-compatible grace allow
	storeNoBind := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "ENTERPRISE",
			ExpirationEpochMs: now.Add(24 * time.Hour).UnixMilli(),
			IsActive:          true,
		},
		bindErr: firestore.ErrNotFound,
	}
	checkerGrace, _ := NewChecker(storeNoBind, "", 5*time.Minute)
	checkerGrace.now = func() time.Time { return now }
	if d := checkerGrace.CheckAccess(context.Background(), "uid-legacy", "legacy@isp.com", true, "", "DEV-ANY"); !d.Allowed {
		t.Fatalf("expected ErrNotFound device_binding to allow legacy subscriber, got %+v", d)
	}
}

func TestChecker_OwnerOnlyCacheKeyCannotBeSpoofedAndTransientErrorFailsClosed(t *testing.T) {
	now := time.Unix(1700000000, 0)
	store := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "ENTERPRISE",
			ExpirationEpochMs: now.Add(24 * time.Hour).UnixMilli(),
			IsActive:          true,
		},
		binding: &firestore.DeviceBindingDoc{
			BoundDeviceIDs: []string{"DEV-A"},
			MaxDevices:     1,
		},
	}
	checker, err := NewChecker(store, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	checker.now = func() time.Time { return now }

	// Populate owner-only cache entry (as used for authorized engineer / support pass)
	if dOwner := checker.CheckOwnerSubscriptionOnly(context.Background(), "uid-spoof"); !dOwner.Allowed {
		t.Fatalf("expected CheckOwnerSubscriptionOnly to allow owner, got %+v", dOwner)
	}

	// Spoofing X-Sam-Device-Id: __OWNER_SUB_ONLY__ MUST NOT bypass device binding lock
	dSpoof := checker.CheckAccess(context.Background(), "uid-spoof", "owner@isp.com", true, "", "__OWNER_SUB_ONLY__")
	if dSpoof.Allowed || dSpoof.Source != "DEVICE_MISMATCH" {
		t.Fatalf("expected __OWNER_SUB_ONLY__ deviceId spoof to be denied with DEVICE_MISMATCH, got %+v", dSpoof)
	}

	// Transient Firestore error MUST fail closed (Allowed == false) with short 10s negative cache
	checker.Invalidate("uid-spoof")
	store.bindErr = errors.New("firestore 503 unavailable")
	dErr := checker.CheckAccess(context.Background(), "uid-spoof", "owner@isp.com", true, "", "DEV-A")
	if dErr.Allowed || dErr.Source != "DEVICE_BINDING_ERROR" {
		t.Fatalf("expected transient Firestore error to fail closed with DEVICE_BINDING_ERROR, got %+v", dErr)
	}

	// After 11s (> 10s transient negative cache TTL), ErrNotFound allows legacy user gracefully
	now = now.Add(11 * time.Second)
	store.bindErr = firestore.ErrNotFound
	store.binding = nil
	dRecovered := checker.CheckAccess(context.Background(), "uid-spoof", "owner@isp.com", true, "", "DEV-A")
	if !dRecovered.Allowed {
		t.Fatalf("expected ErrNotFound after transient error expiry to allow gracefully, got %+v", dRecovered)
	}
}

func TestChecker_AdminTrialNoGracePeriod(t *testing.T) {
	now := time.Unix(1700000000, 0)
	expiry := now.Add(7 * 24 * time.Hour)
	store := &fakeFirestoreStore{
		sub: &firestore.SubscriptionDoc{
			Tier:              "ENTERPRISE",
			ExpirationEpochMs: expiry.UnixMilli(),
			IsActive:          true,
			IsTrial:           true,
			Source:            "ADMIN_TRIAL_7D",
		},
		bindErr: firestore.ErrNotFound,
	}
	checker, err := NewChecker(store, "", 5*time.Minute)
	if err != nil {
		t.Fatalf("NewChecker: %v", err)
	}
	checker.now = func() time.Time { return now }

	// Active during the 7-day trial window
	dActive := checker.CheckAccess(context.Background(), "uid-trial", "trial@isp.com", true, "", "DEV-1")
	if !dActive.Allowed || dActive.Source != "ADMIN_TRIAL_7D" {
		t.Fatalf("expected active 7-day trial to be allowed with ADMIN_TRIAL_7D, got %+v", dActive)
	}

	// 1 hour past expiration MUST be denied immediately (NO 7-day offline grace period)
	checker.Invalidate("uid-trial")
	now = expiry.Add(1 * time.Hour)
	dExpired := checker.CheckAccess(context.Background(), "uid-trial", "trial@isp.com", true, "", "DEV-1")
	if dExpired.Allowed {
		t.Fatalf("expected expired 7-day trial to be denied immediately without grace period, got %+v", dExpired)
	}

	// Even if only Source == ADMIN_TRIAL_7D is set (IsTrial omitted), still zero grace period
	store.sub.IsTrial = false
	checker.Invalidate("uid-trial")
	dSourceExpired := checker.CheckAccess(context.Background(), "uid-trial", "trial@isp.com", true, "", "DEV-1")
	if dSourceExpired.Allowed {
		t.Fatalf("expected ADMIN_TRIAL_7D source to deny immediately without grace period, got %+v", dSourceExpired)
	}
}




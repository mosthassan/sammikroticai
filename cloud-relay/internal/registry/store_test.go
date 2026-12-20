package registry

import (
	"context"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
)

type blockingProvisioner struct {
	mu           sync.Mutex
	applyStarted chan struct{}
	applyRelease chan struct{}
	removeStart  chan struct{}
	removeRel    chan struct{}
	syncCalls    int
	lastSynced   []RouterRecord
}

func (p *blockingProvisioner) ApplyPeer(ctx context.Context, record RouterRecord) error {
	if p.applyStarted != nil {
		select {
		case p.applyStarted <- struct{}{}:
		default:
		}
	}
	if p.applyRelease != nil {
		select {
		case <-p.applyRelease:
		case <-ctx.Done():
			return ctx.Err()
		}
	}
	return nil
}

func (p *blockingProvisioner) RemovePeer(ctx context.Context, record RouterRecord) error {
	if p.removeStart != nil {
		select {
		case p.removeStart <- struct{}{}:
		default:
		}
	}
	if p.removeRel != nil {
		select {
		case <-p.removeRel:
		case <-ctx.Done():
			return ctx.Err()
		}
	}
	return nil
}

func (p *blockingProvisioner) SyncAll(ctx context.Context, records []RouterRecord) error {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.syncCalls++
	p.lastSynced = append([]RouterRecord(nil), records...)
	return nil
}

func TestUnpairRouter_BlocksConcurrentPairAndUnpairRace(t *testing.T) {
	dir := t.TempDir()
	stateFile := filepath.Join(dir, "routers.json")

	prov := &blockingProvisioner{
		applyStarted: make(chan struct{}, 1),
		applyRelease: make(chan struct{}),
		removeStart:  make(chan struct{}, 1),
		removeRel:    make(chan struct{}),
	}

	store, err := NewStore(stateFile, "100.96", "100.96.0.1", prov)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	// Initial pair without blocking
	close(prov.applyRelease)
	_, err = store.PairRouter(context.Background(), PairInput{
		RouterID:    "rtr_race_01",
		OwnerUID:    "owner_1",
		RouterName:  "Main",
		Protocol:    ProtocolWireGuard,
		WGPublicKey: "pubKey1111111111111111111111111111111111111=",
	})
	if err != nil {
		t.Fatalf("initial PairRouter failed: %v", err)
	}

	// Start UnpairRouter and pause it inside RemovePeer
	unpairDone := make(chan error, 1)
	go func() {
		unpairDone <- store.UnpairRouter(context.Background(), "rtr_race_01", "owner_1")
	}()
	<-prov.removeStart

	// Concurrent PairRouter for the same routerID must be rejected while UnpairRouter is in flight
	prov.applyRelease = make(chan struct{})
	close(prov.applyRelease)
	_, pairErr := store.PairRouter(context.Background(), PairInput{
		RouterID:    "rtr_race_01",
		OwnerUID:    "owner_1",
		RouterName:  "Resurrected",
		Protocol:    ProtocolWireGuard,
		WGPublicKey: "pubKey2222222222222222222222222222222222222=",
	})
	if pairErr == nil {
		t.Fatalf("expected concurrent PairRouter to fail while UnpairRouter is in flight")
	}

	// Concurrent second UnpairRouter for the same routerID must also be rejected
	if secondUnpairErr := store.UnpairRouter(context.Background(), "rtr_race_01", "owner_1"); secondUnpairErr == nil {
		t.Fatalf("expected concurrent UnpairRouter to fail while UnpairRouter is in flight")
	}

	// Release the first UnpairRouter and verify clean removal
	close(prov.removeRel)
	if err := <-unpairDone; err != nil {
		t.Fatalf("first UnpairRouter failed: %v", err)
	}
	if _, err := store.GetAuthorized("rtr_race_01", "owner_1"); err != ErrRouterNotFound {
		t.Fatalf("expected deleted router to stay removed, got err=%v", err)
	}
}

func TestPairRouter_BlocksConcurrentUnpairWhilePairInFlight(t *testing.T) {
	dir := t.TempDir()
	stateFile := filepath.Join(dir, "routers.json")

	prov := &blockingProvisioner{
		applyStarted: make(chan struct{}, 2),
		applyRelease: make(chan struct{}),
	}
	store, err := NewStore(stateFile, "100.96", "100.96.0.1", prov)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	close(prov.applyRelease)
	if _, err := store.PairRouter(context.Background(), PairInput{
		RouterID:    "rtr_race_02",
		OwnerUID:    "owner_2",
		RouterName:  "Initial",
		Protocol:    ProtocolWireGuard,
		WGPublicKey: "pubKeyInitial111111111111111111111111111111=",
	}); err != nil {
		t.Fatalf("initial pair failed: %v", err)
	}

	// Re-pair and block inside ApplyPeer
	prov.applyRelease = make(chan struct{})
	// Drain buffered signal from first pair
	select {
	case <-prov.applyStarted:
	default:
	}

	pairDone := make(chan error, 1)
	go func() {
		_, e := store.PairRouter(context.Background(), PairInput{
			RouterID:    "rtr_race_02",
			OwnerUID:    "owner_2",
			RouterName:  "Updated",
			Protocol:    ProtocolWireGuard,
			WGPublicKey: "pubKeyUpdated222222222222222222222222222222=",
		})
		pairDone <- e
	}()
	<-prov.applyStarted

	if err := store.UnpairRouter(context.Background(), "rtr_race_02", "owner_2"); err == nil {
		t.Fatalf("expected UnpairRouter to fail while PairRouter is in flight")
	}

	close(prov.applyRelease)
	if err := <-pairDone; err != nil {
		t.Fatalf("re-pair failed: %v", err)
	}
}

func TestPairRouter_SSTPToWireGuardTransitionCleansChapSecrets(t *testing.T) {
	dir := t.TempDir()
	stateFile := filepath.Join(dir, "routers.json")
	chapFile := filepath.Join(dir, "chap-secrets")

	prov := &LinuxPeerProvisioner{
		WGInterface:         "wg0",
		EnableWGCLI:         false,
		SSTPChapSecretsFile: chapFile,
	}
	store, err := NewStore(stateFile, "100.96", "100.96.0.1", prov)
	if err != nil {
		t.Fatalf("NewStore failed: %v", err)
	}

	sstpRec, err := store.PairRouter(context.Background(), PairInput{
		RouterID:   "rtr_switch_01",
		OwnerUID:   "owner_3",
		RouterName: "RouterOS v6",
		Protocol:   ProtocolSSTP,
	})
	if err != nil {
		t.Fatalf("SSTP PairRouter failed: %v", err)
	}
	if sstpRec.SSTPUsername == "" || sstpRec.SSTPSecret == "" {
		t.Fatalf("expected SSTP credentials to be generated")
	}

	rawAfterSSTP, err := os.ReadFile(chapFile)
	if err != nil {
		t.Fatalf("failed reading chap-secrets after SSTP pair: %v", err)
	}
	if !strings.Contains(string(rawAfterSSTP), sstpRec.SSTPUsername) || !strings.Contains(string(rawAfterSSTP), sstpRec.SSTPSecret) {
		t.Fatalf("expected chap-secrets to contain SSTP user and secret, got:\n%s", string(rawAfterSSTP))
	}

	wgRec, err := store.PairRouter(context.Background(), PairInput{
		RouterID:    "rtr_switch_01",
		OwnerUID:    "owner_3",
		RouterName:  "RouterOS v7 Upgraded",
		Protocol:    ProtocolWireGuard,
		WGPublicKey: "pubKeyWG33333333333333333333333333333333333=",
	})
	if err != nil {
		t.Fatalf("WIREGUARD PairRouter failed: %v", err)
	}
	if wgRec.Protocol != ProtocolWireGuard {
		t.Fatalf("expected protocol WIREGUARD, got %s", wgRec.Protocol)
	}
	if wgRec.SSTPUsername != "" || wgRec.SSTPSecret != "" {
		t.Fatalf("expected stale SSTP credentials to be cleared after switching to WIREGUARD")
	}

	rawAfterWG, err := os.ReadFile(chapFile)
	if err != nil {
		t.Fatalf("failed reading chap-secrets after WIREGUARD switch: %v", err)
	}
	if strings.Contains(string(rawAfterWG), sstpRec.SSTPUsername) || strings.Contains(string(rawAfterWG), sstpRec.SSTPSecret) {
		t.Fatalf("expected old SSTP secret to be removed from chap-secrets after switching to WIREGUARD, got:\n%s", string(rawAfterWG))
	}
}

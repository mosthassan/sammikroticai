package winbox

import (
	"context"
	"fmt"
	"io"
	"net"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestManager_PortAllocationSingleSessionAndTarget8291(t *testing.T) {
	var mu sync.Mutex
	var dialedAddrs []string

	mgr := NewManager("winbox.test.local", 45100, 45120, func(_ context.Context, addr string) (net.Conn, error) {
		mu.Lock()
		dialedAddrs = append(dialedAddrs, addr)
		mu.Unlock()
		c1, c2 := net.Pipe()
		go func() {
			defer c2.Close()
			buf := make([]byte, 16)
			_, _ = c2.Read(buf)
		}()
		return c1, nil
	})
	defer mgr.CloseAll()

	// Reject invalid TTL and invalid tunnel IP
	if _, err := mgr.OpenSession("r1", "u1", "100.96.0.10", 5); err != ErrInvalidTTL {
		t.Fatalf("expected ErrInvalidTTL, got %v", err)
	}
	if _, err := mgr.OpenSession("r1", "u1", "not-an-ip", 30); err != ErrInvalidTarget {
		t.Fatalf("expected ErrInvalidTarget, got %v", err)
	}

	s1, err := mgr.OpenSession("r1", "u1", "100.96.0.10", 30)
	if err != nil {
		t.Fatalf("OpenSession s1: %v", err)
	}
	if !strings.HasPrefix(s1.WinboxAddress, "winbox.test.local:") {
		t.Fatalf("unexpected winboxAddress: %s", s1.WinboxAddress)
	}

	// Opening a second session for the same router replaces the first
	s2, err := mgr.OpenSession("r1", "u1", "100.96.0.10", 60)
	if err != nil {
		t.Fatalf("OpenSession s2: %v", err)
	}
	if s2.ExpiresAtEpochMs <= s1.ExpiresAtEpochMs {
		t.Fatalf("expected newer expiry for replacement session")
	}

	// Connect once -> First-IP Lock engages and dial target is strictly :8291
	conn, err := net.DialTimeout("tcp", net.JoinHostPort("127.0.0.1", strings.Split(s2.WinboxAddress, ":")[1]), 2*time.Second)
	if err != nil {
		t.Fatalf("dial bridge port %d: %v", s2.Port, err)
	}
	_, _ = conn.Write([]byte("hi"))
	time.Sleep(50 * time.Millisecond)
	_ = conn.Close()

	mu.Lock()
	got := append([]string(nil), dialedAddrs...)
	mu.Unlock()
	if len(got) == 0 || got[0] != "100.96.0.10:8291" {
		t.Fatalf("expected dial target 100.96.0.10:8291, got %v", got)
	}

	gotSess, ok := mgr.GetSession("r1")
	if !ok || gotSess.LockedClientIP == "" {
		t.Fatalf("expected session locked to client IP, got ok=%v sess=%+v", ok, gotSess)
	}

	// Close session frees it immediately
	if !mgr.CloseSession("r1") {
		t.Fatalf("expected CloseSession true")
	}
	if _, ok := mgr.GetSession("r1"); ok {
		t.Fatalf("expected session removed after CloseSession")
	}
}

func TestManager_FirstIPLockConcurrentLimitTTLExpiryAndRaceSafety(t *testing.T) {
	mgr := NewManager("winbox.test.local", 45200, 45240, func(_ context.Context, _ string) (net.Conn, error) {
		c1, c2 := net.Pipe()
		// Echo loop so each bridged TCP client can verify active bidirectional traffic.
		go func() {
			defer c2.Close()
			_, _ = io.Copy(c2, c2)
		}()
		return c1, nil
	})
	defer mgr.CloseAll()

	// 1. Verify 3 concurrent TCP clients are allowed from the same IP and the 4th is rejected.
	sessInfo, err := mgr.OpenSession("r-limit", "u1", "100.96.0.15", 30)
	if err != nil {
		t.Fatalf("OpenSession r-limit: %v", err)
	}
	bridgeAddr := fmt.Sprintf("127.0.0.1:%d", sessInfo.Port)

	var activeConns []net.Conn
	for i := 0; i < MaxConcurrentTCP; i++ {
		c, err := net.DialTimeout("tcp", bridgeAddr, 2*time.Second)
		if err != nil {
			t.Fatalf("dial client %d: %v", i+1, err)
		}
		activeConns = append(activeConns, c)
		msg := fmt.Sprintf("ping-%d", i)
		_ = c.SetDeadline(time.Now().Add(2 * time.Second))
		if _, err := c.Write([]byte(msg)); err != nil {
			t.Fatalf("write client %d: %v", i+1, err)
		}
		buf := make([]byte, len(msg))
		if _, err := io.ReadFull(c, buf); err != nil {
			t.Fatalf("echo client %d failed (expected 3 concurrent clients allowed): %v", i+1, err)
		}
		if string(buf) != msg {
			t.Fatalf("echo client %d mismatch: got %q want %q", i+1, string(buf), msg)
		}
	}

	// 4th concurrent connection from the same IP must be rejected immediately.
	c4, err := net.DialTimeout("tcp", bridgeAddr, 2*time.Second)
	if err == nil {
		_ = c4.SetReadDeadline(time.Now().Add(500 * time.Millisecond))
		_, _ = c4.Write([]byte("ping-4"))
		buf := make([]byte, 6)
		if _, rErr := io.ReadFull(c4, buf); rErr == nil {
			_ = c4.Close()
			t.Fatalf("expected 4th concurrent TCP connection to be rejected, but echo succeeded")
		}
		_ = c4.Close()
	}
	for _, c := range activeConns {
		_ = c.Close()
	}
	mgr.CloseSession("r-limit")

	// 2. Verify First-IP Lock rejects connections from a second IP.
	lockInfo, err := mgr.OpenSession("r-lock", "u1", "100.96.0.16", 30)
	if err != nil {
		t.Fatalf("OpenSession r-lock: %v", err)
	}
	mgr.mu.Lock()
	lockedSess := mgr.sessions["r-lock"]
	mgr.mu.Unlock()
	lockedSess.mu.Lock()
	lockedSess.info.LockedClientIP = "198.51.100.10"
	lockedSess.mu.Unlock()

	cWrongIP, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", lockInfo.Port), 2*time.Second)
	if err == nil {
		_ = cWrongIP.SetReadDeadline(time.Now().Add(500 * time.Millisecond))
		_, _ = cWrongIP.Write([]byte("blocked"))
		buf := make([]byte, 7)
		if _, rErr := io.ReadFull(cWrongIP, buf); rErr == nil {
			_ = cWrongIP.Close()
			t.Fatalf("expected second IP connection to be rejected by First-IP Lock")
		}
		_ = cWrongIP.Close()
	}
	mgr.CloseSession("r-lock")

	// 3. Verify TTL expiry closes the listener and removes session.
	ttlInfo, err := mgr.openSessionWithDuration("r-ttl", "u1", "100.96.0.17", 120*time.Millisecond)
	if err != nil {
		t.Fatalf("openSessionWithDuration r-ttl: %v", err)
	}
	time.Sleep(260 * time.Millisecond)
	if _, ok := mgr.GetSession("r-ttl"); ok {
		t.Fatalf("expected r-ttl session to be closed after TTL expiry")
	}
	if connAfterTTL, dialErr := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", ttlInfo.Port), 300*time.Millisecond); dialErr == nil {
		_ = connAfterTTL.Close()
		t.Fatalf("expected listener on port %d to be closed after TTL expiry", ttlInfo.Port)
	}

	// 4. Concurrent OpenSession stress test: zero port leaks and zero data races under -race.
	var wg sync.WaitGroup
	for i := 0; i < 8; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			_, _ = mgr.OpenSession("r-race", "u1", "100.96.0.18", 30)
		}()
	}
	wg.Wait()

	mgr.mu.Lock()
	sessCount := len(mgr.sessions)
	portCount := len(mgr.usedPort)
	mgr.mu.Unlock()
	if sessCount != 1 || portCount != 1 {
		t.Fatalf("expected exactly 1 session and 1 usedPort after concurrent OpenSession, got sessions=%d ports=%d", sessCount, portCount)
	}

	mgr.CloseAll()
	mgr.mu.Lock()
	afterSess := len(mgr.sessions)
	afterPorts := len(mgr.usedPort)
	mgr.mu.Unlock()
	if afterSess != 0 || afterPorts != 0 {
		t.Fatalf("expected 0 sessions and 0 usedPorts after CloseAll, got sessions=%d ports=%d", afterSess, afterPorts)
	}
}

func TestManager_ListSessionsResetLockAndToggleLock(t *testing.T) {
	mgr := NewManager("winbox.test.local", 45300, 45340, func(_ context.Context, _ string) (net.Conn, error) {
		c1, c2 := net.Pipe()
		go func() {
			defer c2.Close()
			_, _ = io.Copy(c2, c2)
		}()
		return c1, nil
	})
	defer mgr.CloseAll()

	if _, err := mgr.OpenSession("r-b", "u1", "100.96.0.21", 30); err != nil {
		t.Fatalf("OpenSession r-b: %v", err)
	}
	sessA, err := mgr.OpenSession("r-a", "u1", "100.96.0.20", 30)
	if err != nil {
		t.Fatalf("OpenSession r-a: %v", err)
	}
	if !sessA.FirstIPLockEnabled {
		t.Fatalf("expected FirstIPLockEnabled to default to true")
	}

	listed := mgr.ListSessions()
	if len(listed) != 2 || listed[0].RouterID != "r-a" || listed[1].RouterID != "r-b" {
		t.Fatalf("expected sorted sessions [r-a, r-b], got %+v", listed)
	}

	bridgeAddr := fmt.Sprintf("127.0.0.1:%d", sessA.Port)
	// Connect once to engage First-IP Lock.
	c1, err := net.DialTimeout("tcp", bridgeAddr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial c1: %v", err)
	}
	_ = c1.SetDeadline(time.Now().Add(2 * time.Second))
	if _, err := c1.Write([]byte("ok")); err != nil {
		t.Fatalf("write c1: %v", err)
	}
	echo := make([]byte, 2)
	if _, err := io.ReadFull(c1, echo); err != nil {
		t.Fatalf("read c1: %v", err)
	}

	got, ok := mgr.GetSession("r-a")
	if !ok || got.LockedClientIP == "" || got.ActiveClientConns != 1 {
		t.Fatalf("expected locked session with 1 active conn, got ok=%v %+v", ok, got)
	}

	// Simulate lock bound to a different IP and verify rejection.
	mgr.mu.Lock()
	active := mgr.sessions["r-a"]
	mgr.mu.Unlock()
	active.mu.Lock()
	active.info.LockedClientIP = "198.51.100.99"
	active.mu.Unlock()

	cBlocked, err := net.DialTimeout("tcp", bridgeAddr, 2*time.Second)
	if err == nil {
		_ = cBlocked.SetReadDeadline(time.Now().Add(400 * time.Millisecond))
		_, _ = cBlocked.Write([]byte("no"))
		buf := make([]byte, 2)
		if _, rErr := io.ReadFull(cBlocked, buf); rErr == nil {
			_ = cBlocked.Close()
			t.Fatalf("expected blocked connection while locked to another IP")
		}
		_ = cBlocked.Close()
	}

	// ResetLock clears LockedClientIP, keeps lock enabled, drops old conn, and keeps listener alive.
	resetSnap, ok := mgr.ResetLock("r-a")
	if !ok {
		t.Fatalf("expected ResetLock to succeed")
	}
	if resetSnap.LockedClientIP != "" || !resetSnap.FirstIPLockEnabled || resetSnap.ActiveClientConns != 0 {
		t.Fatalf("unexpected ResetLock snapshot: %+v", resetSnap)
	}

	_ = c1.SetReadDeadline(time.Now().Add(400 * time.Millisecond))
	tmp := make([]byte, 1)
	if _, rErr := c1.Read(tmp); rErr == nil {
		t.Fatalf("expected old client connection to be closed after ResetLock")
	}
	_ = c1.Close()

	// Disable lock: clears IP and allows connections without recording LockedClientIP.
	offSnap, ok := mgr.SetLockEnabled("r-a", false)
	if !ok || offSnap.FirstIPLockEnabled || offSnap.LockedClientIP != "" {
		t.Fatalf("unexpected SetLockEnabled(false) snapshot: ok=%v %+v", ok, offSnap)
	}

	cUnlocked, err := net.DialTimeout("tcp", bridgeAddr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial cUnlocked: %v", err)
	}
	_ = cUnlocked.SetDeadline(time.Now().Add(2 * time.Second))
	if _, err := cUnlocked.Write([]byte("hi")); err != nil {
		t.Fatalf("write cUnlocked: %v", err)
	}
	if _, err := io.ReadFull(cUnlocked, echo); err != nil {
		t.Fatalf("read cUnlocked: %v", err)
	}
	_ = cUnlocked.Close()

	afterUnlocked, ok := mgr.GetSession("r-a")
	if !ok || afterUnlocked.LockedClientIP != "" || afterUnlocked.FirstIPLockEnabled {
		t.Fatalf("expected unlocked session to leave LockedClientIP empty, got %+v", afterUnlocked)
	}

	// Re-enable lock: arms lock for the next incoming IP.
	onSnap, ok := mgr.SetLockEnabled("r-a", true)
	if !ok || !onSnap.FirstIPLockEnabled {
		t.Fatalf("expected SetLockEnabled(true) to re-arm lock, got ok=%v %+v", ok, onSnap)
	}

	cRelock, err := net.DialTimeout("tcp", bridgeAddr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial cRelock: %v", err)
	}
	_ = cRelock.SetDeadline(time.Now().Add(2 * time.Second))
	if _, err := cRelock.Write([]byte("go")); err != nil {
		t.Fatalf("write cRelock: %v", err)
	}
	if _, err := io.ReadFull(cRelock, echo); err != nil {
		t.Fatalf("read cRelock: %v", err)
	}
	_ = cRelock.Close()

	relocked, ok := mgr.GetSession("r-a")
	if !ok || relocked.LockedClientIP == "" || !relocked.FirstIPLockEnabled {
		t.Fatalf("expected session to re-lock on next connection, got %+v", relocked)
	}

	if _, ok := mgr.ResetLock("missing"); ok {
		t.Fatalf("expected ResetLock false for missing session")
	}
	if _, ok := mgr.SetLockEnabled("missing", false); ok {
		t.Fatalf("expected SetLockEnabled false for missing session")
	}
}

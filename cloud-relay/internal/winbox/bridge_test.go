package winbox

import (
	"context"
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

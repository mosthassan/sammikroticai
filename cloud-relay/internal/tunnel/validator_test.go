package tunnel

import "testing"

func TestValidateTarget(t *testing.T) {
	validCases := []struct {
		host     string
		port     int
		wantSelf bool
	}{
		{"", 8728, true},
		{"ROUTER_SELF", 8729, true},
		{"10.0.0.2", 80, false},
		{"172.16.10.5", 443, false},
		{"172.31.255.254", 8291, false},
		{"192.168.88.254", 22, false},
	}

	for _, tc := range validCases {
		_, isSelf, err := ValidateTarget(tc.host, tc.port)
		if err != nil {
			t.Fatalf("expected %s:%d valid, got error: %v", tc.host, tc.port, err)
		}
		if isSelf != tc.wantSelf {
			t.Fatalf("expected isSelf=%v for %s, got %v", tc.wantSelf, tc.host, isSelf)
		}
	}

	invalidCases := []struct {
		host string
		port int
	}{
		{"8.8.8.8", 80},
		{"169.254.169.254", 80},
		{"127.0.0.1", 8080},
		{"100.64.0.1", 80},
		{"172.15.255.255", 80},
		{"172.32.0.1", 80},
		{"010.0.0.1", 80},
		{"router.local", 80},
		{"::1", 80},
		{"192.168.1.1", 25},
		{"192.168.1.1", 465},
		{"192.168.1.1", 587},
		{"192.168.1.1", 0},
		{"192.168.1.1", 70000},
	}

	for _, tc := range invalidCases {
		if _, _, err := ValidateTarget(tc.host, tc.port); err == nil {
			t.Fatalf("expected %s:%d to be rejected", tc.host, tc.port)
		}
	}
}

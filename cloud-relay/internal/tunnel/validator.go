package tunnel

import (
	"errors"
	"fmt"
	"net"
	"strings"
)

const RouterSelfHost = "ROUTER_SELF"

var blockedPorts = map[int]struct{}{
	25:  {},
	465: {},
	587: {},
}

// ValidateTarget enforces strict SSRF containment matching PrivateIpGuard in Android:
// - targetHost must be empty / "ROUTER_SELF" OR a literal RFC1918 IPv4 address.
// - Rejects loopback, link-local (169.254/16), CGNAT (100.64/10), multicast, public IPs, hostnames, IPv6.
// - Rejects out-of-range ports and SMTP ports (25, 465, 587).
func ValidateTarget(targetHost string, targetPort int) (normalizedHost string, isRouterSelf bool, err error) {
	if targetPort < 1 || targetPort > 65535 {
		return "", false, fmt.Errorf("invalid target port %d", targetPort)
	}
	if _, blocked := blockedPorts[targetPort]; blocked {
		return "", false, fmt.Errorf("blocked target port %d", targetPort)
	}

	clean := strings.TrimSpace(targetHost)
	if clean == "" || strings.EqualFold(clean, RouterSelfHost) {
		return RouterSelfHost, true, nil
	}

	if !IsStrictPrivateRFC1918IPv4(clean) {
		return "", false, errors.New("targetHost must be ROUTER_SELF or an RFC1918 private IPv4 address")
	}
	return clean, false, nil
}

// IsStrictPrivateRFC1918IPv4 checks literal RFC1918 IPv4 without octal leading zeros or hostnames.
func IsStrictPrivateRFC1918IPv4(host string) bool {
	clean := strings.TrimSpace(host)
	if clean == "" || len(clean) > 15 {
		return false
	}
	parts := strings.Split(clean, ".")
	if len(parts) != 4 {
		return false
	}
	for _, p := range parts {
		if len(p) == 0 || (len(p) > 1 && p[0] == '0') {
			return false
		}
		for i := 0; i < len(p); i++ {
			if p[i] < '0' || p[i] > '9' {
				return false
			}
		}
	}

	ip := net.ParseIP(clean)
	if ip == nil {
		return false
	}
	ip4 := ip.To4()
	if ip4 == nil {
		return false
	}

	switch {
	case ip4[0] == 10:
		return true
	case ip4[0] == 172 && ip4[1] >= 16 && ip4[1] <= 31:
		return true
	case ip4[0] == 192 && ip4[1] == 168:
		return true
	default:
		return false
	}
}

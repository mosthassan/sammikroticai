package config

import (
	"os"
	"strconv"
	"strings"
	"time"
)

// DefaultRSAPublicKeyBase64 matches LicenseManager.PUBLIC_KEY_BASE64 in the Android app.
const DefaultRSAPublicKeyBase64 = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAlalzCzzIEGf8zmlwME26" +
	"Kz48konrtG/E+EYMIb/yLtiMkvMkygaZkZM6lnnFYBJRWs5yNa1EXqy+0RoTXMh0" +
	"RPaQK03ycqsp6lcsAG+0singND7rCIqtj/vb7rkxwEKAAs3aoVU8S9cV6dElbi5y" +
	"Rf9pIjxmhsGw7mHb20VFL+jLedzOJwujNGxe9bozGpCe4lZwYVKWNI7QTj/hIsBZ" +
	"isk4x73vy9qzntp4KheJu5FYjr67ktgFiL0CsNZXRzD7qQs3D2AGU58D8ijn8Cnh" +
	"RLUKGm5qd3JTgIm1A64wf0xCIEp/DlH+G4UxJAWZ+wc4Re8+1BcS7/mfdlxZKOuZ" +
	"MQIDAQAB"

type Config struct {
	ListenAddr                 string
	PublicRelayEndpoint        string
	PublicVPNHost              string
	WGInterface                string
	WGListenPort               int
	WGServerPublicKey          string
	TunnelServerIP             string
	TunnelSubnetPrefix         string
	DefaultSocksPort           int
	FirebaseProjectID          string
	FirebaseServiceAccountFile string
	FirebaseServiceAccountJSON string
	RequireAppCheck            bool
	EntitlementCacheTTL        time.Duration
	MaxSessionsPerUser         int
	SessionMaxKbps             int
	IdleTimeout                time.Duration
	StateFile                  string
	SSTPChapSecretsFile        string
	EnableWGCLI                bool
	RSAPublicKeyBase64         string
	WinboxPublicHost           string
	WinboxPortMin              int
	WinboxPortMax              int
	WatchdogEnabled            bool
	WatchdogStateFile          string
	WatchdogInterval           time.Duration
	WatchdogMasterKeyBase64    string
	AdminEmails                []string
	OpsDashboardEnabled        bool
	OpsAdminUsername           string
	OpsAdminPasswordHash       string
	OpsSessionSecret           string
	OpsSessionTTL              time.Duration
	OpsSecureCookie            bool
	OpsProbeInterval           time.Duration
	OpsMonitorServices         string
	OpsExternalLinks           string
}

func LoadFromEnv() Config {
	return Config{
		ListenAddr:                 envStr("LISTEN_ADDR", ":8080"),
		PublicRelayEndpoint:        strings.TrimRight(envStr("PUBLIC_RELAY_ENDPOINT", "wss://relay.example.com"), "/"),
		PublicVPNHost:              envStr("PUBLIC_VPN_HOST", "vpn.example.com"),
		WGInterface:                envStr("WG_INTERFACE", "wg0"),
		WGListenPort:               envInt("WG_LISTEN_PORT", 51820),
		WGServerPublicKey:          envStr("WG_SERVER_PUBLIC_KEY", ""),
		TunnelServerIP:             envStr("TUNNEL_SERVER_IP", "100.96.0.1"),
		TunnelSubnetPrefix:         envStr("TUNNEL_SUBNET_PREFIX", "100.96"),
		DefaultSocksPort:           envInt("DEFAULT_SOCKS_PORT", 1080),
		FirebaseProjectID:          envStr("FIREBASE_PROJECT_ID", ""),
		FirebaseServiceAccountFile: envStr("FIREBASE_SERVICE_ACCOUNT_FILE", ""),
		FirebaseServiceAccountJSON: envStr("FIREBASE_SERVICE_ACCOUNT_JSON", ""),
		RequireAppCheck:            envBool("REQUIRE_APP_CHECK", true),
		EntitlementCacheTTL:        time.Duration(envInt("ENTITLEMENT_CACHE_TTL_SEC", 300)) * time.Second,
		MaxSessionsPerUser:         envInt("MAX_SESSIONS_PER_USER", 5),
		SessionMaxKbps:             envInt("SESSION_MAX_KBPS", 2048),
		IdleTimeout:                time.Duration(envInt("IDLE_TIMEOUT_SEC", 900)) * time.Second,
		StateFile:                  envStr("STATE_FILE", "/var/lib/sam-relay/routers.json"),
		SSTPChapSecretsFile:        envStr("SSTP_CHAP_SECRETS_FILE", "/etc/accel-ppp/chap-secrets"),
		EnableWGCLI:                envBool("ENABLE_WG_CLI", true),
		RSAPublicKeyBase64:         envStr("RSA_PUBLIC_KEY_BASE64", DefaultRSAPublicKeyBase64),
		WinboxPublicHost:           envStr("WINBOX_PUBLIC_HOST", "winbox.samtecai.com"),
		WinboxPortMin:              envInt("WINBOX_PORT_MIN", 30000),
		WinboxPortMax:              envInt("WINBOX_PORT_MAX", 39999),
		WatchdogEnabled:            envBool("WATCHDOG_ENABLED", true),
		WatchdogStateFile:          envStr("WATCHDOG_STATE_FILE", "/var/lib/sam-relay/watchdog.json"),
		WatchdogInterval:           time.Duration(envInt("WATCHDOG_INTERVAL_SEC", 180)) * time.Second,
		WatchdogMasterKeyBase64:    envStr("WATCHDOG_MASTER_KEY_BASE64", ""),
		AdminEmails:                envCSV("ADMIN_EMAILS", "mosthassan.ye@gmail.com,mosthassan.ye4@gmail.com"),
		OpsDashboardEnabled:        envBool("OPS_DASHBOARD_ENABLED", false),
		OpsAdminUsername:           envStr("OPS_ADMIN_USERNAME", "admin"),
		OpsAdminPasswordHash:       envStr("OPS_ADMIN_PASSWORD_HASH", ""),
		OpsSessionSecret:           envStr("OPS_SESSION_SECRET", ""),
		OpsSessionTTL:              time.Duration(envInt("OPS_SESSION_TTL_HOURS", 12)) * time.Hour,
		OpsSecureCookie:            envBool("OPS_SECURE_COOKIE", true),
		OpsProbeInterval:           time.Duration(envInt("OPS_PROBE_INTERVAL_SEC", 20)) * time.Second,
		OpsMonitorServices:         envStr("OPS_MONITOR_SERVICES", "sam-relay|self|127.0.0.1:8080|SamMikrotik Relay;accel-ppp|tcp|127.0.0.1:8444|SSTP VPN (accel-ppp);wg0|wg|wg0|WireGuard (wg0);onecard-api|http|http://127.0.0.1:4000/health|OneCard Backend API;onecard-web|tcp|127.0.0.1:3000|OneCard Web Portal;onecard-db|tcp|127.0.0.1:5432|OneCard PostgreSQL;onecard-radius|udp-port|1812|OneCard FreeRADIUS"),
		OpsExternalLinks:           envStr("OPS_EXTERNAL_LINKS", "لوحة كرت أبراد|https://abrad.samtecai.com"),
	}
}

func envCSV(key, fallback string) []string {
	raw := envStr(key, fallback)
	parts := strings.Split(raw, ",")
	out := make([]string, 0, len(parts))
	seen := make(map[string]struct{}, len(parts))
	for _, p := range parts {
		clean := strings.ToLower(strings.TrimSpace(p))
		if clean == "" {
			continue
		}
		if _, dup := seen[clean]; dup {
			continue
		}
		seen[clean] = struct{}{}
		out = append(out, clean)
	}
	return out
}

func envStr(key, fallback string) string {
	val := strings.TrimSpace(os.Getenv(key))
	if val == "" {
		return fallback
	}
	return val
}

func envInt(key string, fallback int) int {
	val := strings.TrimSpace(os.Getenv(key))
	if val == "" {
		return fallback
	}
	parsed, err := strconv.Atoi(val)
	if err != nil || parsed <= 0 {
		return fallback
	}
	return parsed
}

func envBool(key string, fallback bool) bool {
	val := strings.TrimSpace(strings.ToLower(os.Getenv(key)))
	switch val {
	case "1", "true", "yes", "on":
		return true
	case "0", "false", "no", "off":
		return false
	default:
		return fallback
	}
}

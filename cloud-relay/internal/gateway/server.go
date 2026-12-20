package gateway

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"sammikrotik/cloud-relay/internal/auth"
	"sammikrotik/cloud-relay/internal/config"
	"sammikrotik/cloud-relay/internal/entitlement"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/tunnel"
	"sammikrotik/cloud-relay/internal/ws"
)

type DialTargetFunc func(
	ctx context.Context,
	router registry.RouterRecord,
	targetHost string,
	targetPort int,
	tlsUnwrapLan bool,
	certSha256 string,
) (net.Conn, error)

type Dependencies struct {
	Config      config.Config
	Verifier    auth.TokenVerifier
	Entitlement *entitlement.Checker
	Registry    *registry.Store
	Firestore   firestore.Store
	DialTarget  DialTargetFunc
	Logger      *log.Logger
}

type Server struct {
	deps          Dependencies
	mux           *http.ServeMux
	activeTunnels atomic.Int64

	sessMu         sync.Mutex
	userSessions   map[string]int
	activeWsConns  map[*ws.Conn]struct{}
}

func NewServer(deps Dependencies) *Server {
	if deps.DialTarget == nil {
		deps.DialTarget = tunnel.DialTarget
	}
	if deps.Logger == nil {
		deps.Logger = log.Default()
	}
	s := &Server{
		deps:          deps,
		mux:           http.NewServeMux(),
		userSessions:  make(map[string]int),
		activeWsConns: make(map[*ws.Conn]struct{}),
	}
	s.routes()
	return s
}

func (s *Server) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	s.mux.ServeHTTP(w, r)
}

func (s *Server) CloseAllTunnels() {
	s.sessMu.Lock()
	conns := make([]*ws.Conn, 0, len(s.activeWsConns))
	for c := range s.activeWsConns {
		conns = append(conns, c)
	}
	s.sessMu.Unlock()

	for _, c := range conns {
		_ = c.WriteClose(1001, "server_shutdown")
	}
}

func (s *Server) routes() {
	s.mux.HandleFunc("/healthz", s.handleHealth)
	s.mux.HandleFunc("/v1/pair", s.handlePair)
	s.mux.HandleFunc("/v1/pair/", s.handleUnpair)
	s.mux.HandleFunc("/v1/routers/", s.handleRouterStatus)
	s.mux.HandleFunc("/v1/tunnel/", s.handleTunnel)
}

func (s *Server) handleHealth(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"status":        "ok",
		"pairedRouters": s.deps.Registry.Count(),
		"activeTunnels": s.activeTunnels.Load(),
	})
}

func (s *Server) authenticateAndCheckSubscription(w http.ResponseWriter, r *http.Request) (auth.VerifiedUser, entitlement.Decision, bool) {
	authHeader := strings.TrimSpace(r.Header.Get("Authorization"))
	if !strings.HasPrefix(strings.ToLower(authHeader), "bearer ") {
		writeJSONError(w, http.StatusUnauthorized, "Missing Authorization Bearer token")
		return auth.VerifiedUser{}, entitlement.Decision{}, false
	}
	idToken := strings.TrimSpace(authHeader[len("bearer "):])
	user, err := s.deps.Verifier.VerifyIDToken(r.Context(), idToken)
	if err != nil {
		writeJSONError(w, http.StatusUnauthorized, "Invalid or expired Firebase ID token")
		return auth.VerifiedUser{}, entitlement.Decision{}, false
	}

	if s.deps.Config.RequireAppCheck {
		appCheckToken := strings.TrimSpace(r.Header.Get("X-Firebase-AppCheck"))
		if err := s.deps.Verifier.VerifyAppCheck(r.Context(), appCheckToken); err != nil {
			writeJSONError(w, http.StatusForbidden, "App Check verification failed")
			return auth.VerifiedUser{}, entitlement.Decision{}, false
		}
		user.AppCheckValid = true
	}

	rsaLicense := strings.TrimSpace(r.Header.Get("X-Sam-License-Token"))
	deviceID := strings.TrimSpace(r.Header.Get("X-Sam-Device-Id"))
	dec := s.deps.Entitlement.CheckAccess(r.Context(), user.UID, user.Email, user.EmailVerified, rsaLicense, deviceID)
	if !dec.Allowed {
		writeJSONError(w, http.StatusPaymentRequired, dec.Reason)
		return user, dec, false
	}
	return user, dec, true
}

func (s *Server) handlePair(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, dec, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}

	var req struct {
		RouterID            string `json:"routerId"`
		RouterName          string `json:"routerName"`
		Protocol            string `json:"protocol"`
		WGPublicKey         string `json:"wgPublicKey"`
		SocksPort           int    `json:"socksPort"`
		RouterTLSCertSHA256 string `json:"routerTlsCertSha256"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 64*1024)).Decode(&req); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}

	if req.Protocol == registry.ProtocolWireGuard {
		pubKey := strings.TrimSpace(s.deps.Config.WGServerPublicKey)
		if pubKey == "" || pubKey == "REPLACE_WITH_WG_PUBLIC_KEY" {
			writeJSONError(w, http.StatusInternalServerError, "server WireGuard public key is not configured in .env")
			return
		}
	}

	socksPort := req.SocksPort
	if socksPort <= 0 {
		socksPort = s.deps.Config.DefaultSocksPort
	}

	rec, err := s.deps.Registry.PairRouter(r.Context(), registry.PairInput{
		RouterID:            req.RouterID,
		OwnerUID:            user.UID,
		RouterName:          req.RouterName,
		Protocol:            req.Protocol,
		WGPublicKey:         req.WGPublicKey,
		SocksPort:           socksPort,
		RouterTLSCertSHA256: req.RouterTLSCertSHA256,
	})
	if err != nil {
		if errors.Is(err, registry.ErrForbidden) {
			writeJSONError(w, http.StatusForbidden, "Router belongs to another account")
			return
		}
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	if s.deps.Firestore != nil {
		if fsErr := s.deps.Firestore.UpsertCloudRouter(r.Context(), user.UID, firestore.CloudRouterDoc{
			RouterID:            rec.RouterID,
			OwnerUID:            rec.OwnerUID,
			RouterName:          rec.RouterName,
			Protocol:            rec.Protocol,
			TunnelIP:            rec.TunnelIP,
			WGPublicKey:         rec.WGPublicKey,
			SSTPUsername:        rec.SSTPUsername,
			SocksPort:           rec.SocksPort,
			RouterTLSCertSHA256: rec.RouterTLSCertSHA256,
			UpdatedAtEpochMs:    rec.UpdatedAtEpochMs,
		}); fsErr != nil {
			s.deps.Logger.Printf("warn: firestore UpsertCloudRouter(%s): %v", rec.RouterID, fsErr)
		}
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"routerId":          rec.RouterID,
		"protocol":          rec.Protocol,
		"tunnelIp":          rec.TunnelIP,
		"tunnelServerIp":    s.deps.Config.TunnelServerIP,
		"relayEndpoint":     s.deps.Config.PublicRelayEndpoint,
		"vpnHost":           s.deps.Config.PublicVPNHost,
		"wgListenPort":      s.deps.Config.WGListenPort,
		"wgServerPublicKey": s.deps.Config.WGServerPublicKey,
		"sstpUsername":      rec.SSTPUsername,
		"sstpSecret":        rec.SSTPSecret,
		"socksPort":         rec.SocksPort,
		"socksUsername":     rec.SocksUsername,
		"socksPassword":     rec.SocksPassword,
		"subscriptionTier":  dec.Tier,
		"routerOsScript":    s.buildProvisioningScript(rec),
	})
}

func (s *Server) handleUnpair(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodDelete {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	routerID := strings.TrimSpace(strings.TrimPrefix(r.URL.Path, "/v1/pair/"))
	if err := registry.ValidateRouterID(routerID); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	err := s.deps.Registry.UnpairRouter(r.Context(), routerID, user.UID)
	if err != nil {
		switch {
		case errors.Is(err, registry.ErrRouterNotFound):
			writeJSONError(w, http.StatusNotFound, "router not found")
		case errors.Is(err, registry.ErrForbidden):
			writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
		default:
			writeJSONError(w, http.StatusInternalServerError, err.Error())
		}
		return
	}
	if s.deps.Firestore != nil {
		_ = s.deps.Firestore.DeleteCloudRouter(r.Context(), user.UID, routerID)
	}
	writeJSON(w, http.StatusOK, map[string]any{"removed": true, "routerId": routerID})
}

func (s *Server) handleRouterStatus(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	trimmed := strings.TrimPrefix(r.URL.Path, "/v1/routers/")
	if !strings.HasSuffix(trimmed, "/status") {
		writeJSONError(w, http.StatusNotFound, "not found")
		return
	}
	routerID := strings.TrimSpace(strings.TrimSuffix(trimmed, "/status"))
	if err := registry.ValidateRouterID(routerID); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	rec, err := s.deps.Registry.GetAuthorized(routerID, user.UID)
	if err != nil {
		if errors.Is(err, registry.ErrRouterNotFound) {
			writeJSONError(w, http.StatusNotFound, "router not found")
		} else {
			writeJSONError(w, http.StatusForbidden, "forbidden")
		}
		return
	}

	probePort := 8728
	if p, err := strconv.Atoi(r.URL.Query().Get("port")); err == nil && p > 0 && p <= 65535 {
		probePort = p
	}

	start := time.Now()
	dialCtx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
	defer cancel()
	conn, dialErr := s.deps.DialTarget(dialCtx, rec, tunnel.RouterSelfHost, probePort, false, "")
	if dialErr != nil {
		writeJSON(w, http.StatusOK, map[string]any{
			"routerId": rec.RouterID,
			"tunnelIp": rec.TunnelIP,
			"protocol": rec.Protocol,
			"isOnline": false,
			"error":    dialErr.Error(),
		})
		return
	}
	_ = conn.Close()
	latencyMs := time.Since(start).Milliseconds()
	if latencyMs < 1 {
		latencyMs = 1
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"routerId":  rec.RouterID,
		"tunnelIp":  rec.TunnelIP,
		"protocol":  rec.Protocol,
		"isOnline":  true,
		"latencyMs": latencyMs,
	})
}

func (s *Server) handleTunnel(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}

	routerID := strings.TrimSpace(strings.TrimPrefix(r.URL.Path, "/v1/tunnel/"))
	if err := registry.ValidateRouterID(routerID); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	rec, err := s.deps.Registry.GetAuthorized(routerID, user.UID)
	if err != nil {
		if errors.Is(err, registry.ErrRouterNotFound) {
			writeJSONError(w, http.StatusNotFound, "router not registered on relay")
		} else {
			writeJSONError(w, http.StatusForbidden, "router access denied")
		}
		return
	}

	q := r.URL.Query()
	targetHost := q.Get("targetHost")
	targetPort := 8728
	if rawPort := strings.TrimSpace(q.Get("targetPort")); rawPort != "" {
		parsedPort, pErr := strconv.Atoi(rawPort)
		if pErr != nil {
			writeJSONError(w, http.StatusBadRequest, "invalid targetPort")
			return
		}
		targetPort = parsedPort
	}
	tlsUnwrapLan := strings.EqualFold(strings.TrimSpace(q.Get("tlsUnwrapLan")), "true")
	certSha256 := strings.TrimSpace(q.Get("certSha256"))

	if _, _, valErr := tunnel.ValidateTarget(targetHost, targetPort); valErr != nil {
		writeJSONError(w, http.StatusBadRequest, valErr.Error())
		return
	}

	if !s.acquireSessionSlot(user.UID) {
		writeJSONError(w, http.StatusTooManyRequests, "maximum concurrent cloud tunnel sessions reached")
		return
	}
	defer s.releaseSessionSlot(user.UID)

	dialCtx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	targetConn, dialErr := s.deps.DialTarget(dialCtx, rec, targetHost, targetPort, tlsUnwrapLan, certSha256)
	cancel()
	if dialErr != nil {
		statusCode := http.StatusBadGateway
		if errors.Is(dialErr, context.DeadlineExceeded) {
			statusCode = http.StatusGatewayTimeout
		}
		writeJSONError(w, statusCode, fmt.Sprintf("tunnel target unreachable: %v", dialErr))
		return
	}

	wsConn, wsErr := ws.Upgrade(w, r)
	if wsErr != nil {
		_ = targetConn.Close()
		return
	}

	s.trackWsConn(wsConn, true)
	s.activeTunnels.Add(1)
	defer func() {
		s.activeTunnels.Add(-1)
		s.trackWsConn(wsConn, false)
	}()

	_ = tunnel.PipeBidirectional(
		r.Context(),
		wsConn,
		targetConn,
		s.deps.Config.IdleTimeout,
		s.deps.Config.SessionMaxKbps,
	)
}

func (s *Server) acquireSessionSlot(uid string) bool {
	maxSessions := s.deps.Config.MaxSessionsPerUser
	if maxSessions <= 0 {
		maxSessions = 5
	}
	s.sessMu.Lock()
	defer s.sessMu.Unlock()
	cur := s.userSessions[uid]
	if cur >= maxSessions {
		return false
	}
	s.userSessions[uid] = cur + 1
	return true
}

func (s *Server) releaseSessionSlot(uid string) {
	s.sessMu.Lock()
	defer s.sessMu.Unlock()
	cur := s.userSessions[uid]
	if cur <= 1 {
		delete(s.userSessions, uid)
	} else {
		s.userSessions[uid] = cur - 1
	}
}

func (s *Server) trackWsConn(conn *ws.Conn, add bool) {
	s.sessMu.Lock()
	if add {
		s.activeWsConns[conn] = struct{}{}
	} else {
		delete(s.activeWsConns, conn)
	}
	s.sessMu.Unlock()
}

func (s *Server) buildProvisioningScript(rec registry.RouterRecord) string {
	srvIP := s.deps.Config.TunnelServerIP
	var b strings.Builder
	b.WriteString("# SamMikrotik Cloud Relay Auto-Provisioning\n")
	if rec.Protocol == registry.ProtocolWireGuard {
		b.WriteString("/interface wireguard add name=sam_cloud comment=\"SamMikrotik Cloud\"\n")
		b.WriteString(fmt.Sprintf("/interface wireguard peers add interface=sam_cloud public-key=\"%s\" endpoint-address=%s endpoint-port=%d allowed-address=%s/32 persistent-keepalive=25s\n",
			s.deps.Config.WGServerPublicKey, s.deps.Config.PublicVPNHost, s.deps.Config.WGListenPort, srvIP))
		b.WriteString(fmt.Sprintf("/ip address add address=%s/16 interface=sam_cloud comment=\"SamMikrotik Cloud Tunnel\"\n", rec.TunnelIP))
	} else {
		b.WriteString(fmt.Sprintf("/interface sstp-client add name=sam_cloud connect-to=%s:443 user=\"%s\" password=\"%s\" tls-version=only-1.2 verify-server-certificate=no verify-server-address-from-certificate=no disabled=no comment=\"SamMikrotik Cloud\"\n",
			s.deps.Config.PublicVPNHost, rec.SSTPUsername, rec.SSTPSecret))
	}
	b.WriteString(fmt.Sprintf("/ip firewall filter add chain=input in-interface=sam_cloud src-address=%s/32 protocol=tcp dst-port=8728,8729,%d action=accept place-before=0 comment=\"SamMikrotik Cloud Relay\"\n",
		srvIP, rec.SocksPort))
	b.WriteString("/ip firewall filter add chain=input in-interface=sam_cloud action=drop comment=\"SamMikrotik Cloud Block Unsolicited\"\n")
	b.WriteString("/ip service set api disabled=no port=8728\n")
	b.WriteString(fmt.Sprintf("/ip socks set enabled=yes port=%d version=5 auth-method=password\n", rec.SocksPort))
	b.WriteString(fmt.Sprintf("/ip socks users add name=\"%s\" password=\"%s\"\n", rec.SocksUsername, rec.SocksPassword))
	b.WriteString(fmt.Sprintf("/ip firewall nat add chain=srcnat src-address=%s/32 action=masquerade comment=\"SamMikrotik Cloud AP Masquerade\"\n", srvIP))
	return b.String()
}

func writeJSON(w http.ResponseWriter, code int, body any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(body)
}

func writeJSONError(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]any{
		"error": msg,
		"code":  code,
	})
}

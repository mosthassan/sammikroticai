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
	"sammikrotik/cloud-relay/internal/watchdog"
	"sammikrotik/cloud-relay/internal/winbox"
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
	Config            config.Config
	Verifier          auth.TokenVerifier
	Entitlement       *entitlement.Checker
	Registry          *registry.Store
	Firestore         firestore.Store
	UserLookup        firestore.UserLookup
	Winbox            *winbox.Manager
	Watchdog          *watchdog.Scheduler
	OpsHandler        http.Handler
	DialTarget        DialTargetFunc
	GenerateWGKeypair func() (privateKey, publicKey string, err error)
	Logger            *log.Logger
}

type wsSessionMeta struct {
	routerID   string
	actorUID   string
	accessRole string // OWNER, ENGINEER_EMAIL, SUPPORT_PASS
	email      string
}

type Server struct {
	deps          Dependencies
	mux           *http.ServeMux
	activeTunnels atomic.Int64

	sessMu        sync.Mutex
	userSessions  map[string]int
	activeWsConns map[*ws.Conn]wsSessionMeta
}

func NewServer(deps Dependencies) *Server {
	if deps.DialTarget == nil {
		deps.DialTarget = tunnel.DialTarget
	}
	if deps.GenerateWGKeypair == nil {
		deps.GenerateWGKeypair = DefaultGenerateWGKeypair
	}
	if deps.UserLookup == nil {
		if ul, ok := deps.Firestore.(firestore.UserLookup); ok {
			deps.UserLookup = ul
		}
	}
	if deps.Logger == nil {
		deps.Logger = log.Default()
	}
	s := &Server{
		deps:          deps,
		mux:           http.NewServeMux(),
		userSessions:  make(map[string]int),
		activeWsConns: make(map[*ws.Conn]wsSessionMeta),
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

	var wg sync.WaitGroup
	for _, c := range conns {
		wg.Add(1)
		go func(conn *ws.Conn) {
			defer wg.Done()
			_ = conn.WriteCloseWithTimeout(1001, "server_shutdown", 2*time.Second)
		}(c)
	}
	done := make(chan struct{})
	go func() {
		wg.Wait()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(2500 * time.Millisecond):
	}
	if s.deps.Winbox != nil {
		s.deps.Winbox.CloseAll()
	}
}

func (s *Server) closeWsSessionsMatching(pred func(wsSessionMeta) bool, reason string) {
	s.sessMu.Lock()
	targets := make([]*ws.Conn, 0)
	for c, meta := range s.activeWsConns {
		if pred(meta) {
			targets = append(targets, c)
		}
	}
	s.sessMu.Unlock()
	for _, c := range targets {
		go func(conn *ws.Conn) {
			_ = conn.WriteCloseWithTimeout(1008, reason, 2*time.Second)
		}(c)
	}
}

// HasActiveSessionForRouter reports whether any live WebSocket tunnel is currently open
// for routerID so the 24/7 Cloud Watchdog never competes with an active owner session.
func (s *Server) HasActiveSessionForRouter(routerID string) bool {
	cleanID := strings.TrimSpace(routerID)
	if cleanID == "" {
		return false
	}
	s.sessMu.Lock()
	defer s.sessMu.Unlock()
	for _, meta := range s.activeWsConns {
		if meta.routerID == cleanID {
			return true
		}
	}
	return false
}

// ActiveTunnelCount returns the number of currently active WebSocket tunnel sessions.
func (s *Server) ActiveTunnelCount() int64 {
	return s.activeTunnels.Load()
}

func (s *Server) routes() {
	s.mux.HandleFunc("/healthz", s.handleHealth)
	s.mux.HandleFunc("/v1/pair", s.handlePair)
	s.mux.HandleFunc("/v1/pair/", s.handleUnpair)
	s.mux.HandleFunc("/v1/admin/pair", s.handleAdminPair)
	s.mux.HandleFunc("/v1/admin/routers", s.handleAdminRouters)
	s.mux.HandleFunc("/v1/routers/", s.handleRouterRoutes)
	s.mux.HandleFunc("/v1/tunnel/", s.handleTunnel)
	s.mux.HandleFunc("/v1/watchdog/configure", s.handleWatchdogConfigure)
	if s.deps.OpsHandler != nil {
		s.mux.Handle("/ops", s.deps.OpsHandler)
		s.mux.Handle("/ops/", s.deps.OpsHandler)
	}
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

func (s *Server) authenticateUser(w http.ResponseWriter, r *http.Request) (auth.VerifiedUser, bool) {
	authHeader := strings.TrimSpace(r.Header.Get("Authorization"))
	if !strings.HasPrefix(strings.ToLower(authHeader), "bearer ") {
		writeJSONError(w, http.StatusUnauthorized, "Missing Authorization Bearer token")
		return auth.VerifiedUser{}, false
	}
	idToken := strings.TrimSpace(authHeader[len("bearer "):])
	user, err := s.deps.Verifier.VerifyIDToken(r.Context(), idToken)
	if err != nil {
		writeJSONError(w, http.StatusUnauthorized, "Invalid or expired Firebase ID token")
		return auth.VerifiedUser{}, false
	}

	if s.deps.Config.RequireAppCheck {
		appCheckToken := strings.TrimSpace(r.Header.Get("X-Firebase-AppCheck"))
		if err := s.deps.Verifier.VerifyAppCheck(r.Context(), appCheckToken); err != nil {
			writeJSONError(w, http.StatusForbidden, "App Check verification failed")
			return auth.VerifiedUser{}, false
		}
		user.AppCheckValid = true
	}
	return user, true
}

func (s *Server) authenticateAndCheckSubscription(w http.ResponseWriter, r *http.Request) (auth.VerifiedUser, entitlement.Decision, bool) {
	user, ok := s.authenticateUser(w, r)
	if !ok {
		return auth.VerifiedUser{}, entitlement.Decision{}, false
	}

	rsaLicense := strings.TrimSpace(r.Header.Get("X-Sam-License-Token"))
	deviceID := strings.TrimSpace(r.Header.Get("X-Sam-Device-Id"))
	dec := s.deps.Entitlement.CheckAccess(r.Context(), user.UID, user.Email, user.EmailVerified, rsaLicense, deviceID)
	if !dec.Allowed {
		statusCode := http.StatusPaymentRequired
		if dec.Source == "DEVICE_MISMATCH" {
			statusCode = http.StatusForbidden
		} else if dec.Source == "DEVICE_BINDING_ERROR" {
			statusCode = http.StatusServiceUnavailable
		}
		writeJSONError(w, statusCode, dec.Reason)
		return user, dec, false
	}
	return user, dec, true
}

func (s *Server) authorizeRouterAccess(
	w http.ResponseWriter,
	r *http.Request,
	routerID string,
	user auth.VerifiedUser,
) (registry.RouterRecord, string, bool) {
	rec, err := s.deps.Registry.GetByID(routerID)
	if err != nil {
		writeJSONError(w, http.StatusNotFound, "router not found")
		return registry.RouterRecord{}, "", false
	}

	// 1. Owner access (full entitlement + device binding lock check)
	if rec.OwnerUID == user.UID {
		rsaLicense := strings.TrimSpace(r.Header.Get("X-Sam-License-Token"))
		deviceID := strings.TrimSpace(r.Header.Get("X-Sam-Device-Id"))
		dec := s.deps.Entitlement.CheckAccess(r.Context(), user.UID, user.Email, user.EmailVerified, rsaLicense, deviceID)
		if !dec.Allowed {
			statusCode := http.StatusPaymentRequired
			if dec.Source == "DEVICE_MISMATCH" {
				statusCode = http.StatusForbidden
			} else if dec.Source == "DEVICE_BINDING_ERROR" {
				statusCode = http.StatusServiceUnavailable
			}
			writeJSONError(w, statusCode, dec.Reason)
			return registry.RouterRecord{}, "", false
		}
		return rec, "OWNER", true
	}

	// 2. Temporary Support Pass (strictly via X-Sam-Support-Pass header; never query string)
	supportPass := strings.TrimSpace(r.Header.Get("X-Sam-Support-Pass"))
	if supportPass != "" {
		if !registry.VerifySupportPass(rec, supportPass, time.Now().UnixMilli()) {
			writeJSONError(w, http.StatusForbidden, "كود تصريح الدعم الفني غير صالح أو منتهي الصلاحية.")
			return registry.RouterRecord{}, "", false
		}
		ownerDec := s.deps.Entitlement.CheckOwnerSubscriptionOnly(r.Context(), rec.OwnerUID)
		if !ownerDec.Allowed {
			writeJSONError(w, http.StatusPaymentRequired, ownerDec.Reason)
			return registry.RouterRecord{}, "", false
		}
		return rec, "SUPPORT_PASS", true
	}

	// 3. Permanent Authorized Engineer Email (requires email_verified == true; skips owner's device binding)
	if registry.IsAuthorizedEngineer(rec, user.Email, user.EmailVerified) {
		ownerDec := s.deps.Entitlement.CheckOwnerSubscriptionOnly(r.Context(), rec.OwnerUID)
		if !ownerDec.Allowed {
			writeJSONError(w, http.StatusPaymentRequired, ownerDec.Reason)
			return registry.RouterRecord{}, "", false
		}
		return rec, "ENGINEER_EMAIL", true
	}

	writeJSONError(w, http.StatusForbidden, "router access denied")
	return registry.RouterRecord{}, "", false
}

func (s *Server) isAdminUser(user auth.VerifiedUser) bool {
	if !user.EmailVerified {
		return false
	}
	cleanEmail := strings.ToLower(strings.TrimSpace(user.Email))
	if cleanEmail == "" {
		return false
	}
	for _, allowed := range s.deps.Config.AdminEmails {
		if strings.EqualFold(strings.TrimSpace(allowed), cleanEmail) {
			return true
		}
	}
	return false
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
		GenerateScriptKeys  bool   `json:"generateScriptKeys"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 64*1024)).Decode(&req); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}

	req.Protocol = strings.ToUpper(strings.TrimSpace(req.Protocol))
	if req.Protocol == "" {
		req.Protocol = registry.ProtocolWireGuard
	}
	if req.Protocol != registry.ProtocolWireGuard && req.Protocol != registry.ProtocolSSTP {
		writeJSONError(w, http.StatusBadRequest, fmt.Sprintf("unsupported protocol %q (use WIREGUARD or SSTP)", req.Protocol))
		return
	}

	clientPriv := ""
	wgPublicKey := strings.TrimSpace(req.WGPublicKey)
	if req.Protocol == registry.ProtocolWireGuard {
		pubKey := strings.TrimSpace(s.deps.Config.WGServerPublicKey)
		if pubKey == "" || pubKey == "REPLACE_WITH_WG_PUBLIC_KEY" {
			writeJSONError(w, http.StatusInternalServerError, "server WireGuard public key is not configured in .env")
			return
		}
		if wgPublicKey == "" && req.GenerateScriptKeys {
			genPriv, genPub, keyErr := s.deps.GenerateWGKeypair()
			if keyErr != nil {
				writeJSONError(w, http.StatusInternalServerError, "تعذر توليد مفتاح WireGuard المؤقت على الخادم.")
				return
			}
			// clientPriv stays strictly ephemeral in memory for script emission only.
			clientPriv = genPriv
			wgPublicKey = genPub
		}
	}

	routerID := strings.TrimSpace(req.RouterID)
	if routerID == "" {
		genID, idErr := GenerateRandomRouterID()
		if idErr != nil {
			writeJSONError(w, http.StatusInternalServerError, "failed to allocate router id")
			return
		}
		routerID = genID
	}

	socksPort := req.SocksPort
	if socksPort <= 0 {
		socksPort = s.deps.Config.DefaultSocksPort
	}

	rec, err := s.deps.Registry.PairRouter(r.Context(), registry.PairInput{
		RouterID:            routerID,
		OwnerUID:            user.UID,
		RouterName:          req.RouterName,
		Protocol:            req.Protocol,
		WGPublicKey:         wgPublicKey,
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
		"ownerUid":          rec.OwnerUID,
		"routerName":        rec.RouterName,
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
		"routerOsScript":    s.buildProvisioningScript(rec, clientPriv),
	})
}

func (s *Server) handleAdminPair(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, ok := s.authenticateUser(w, r)
	if !ok {
		return
	}
	if !s.isAdminUser(user) {
		writeJSONError(w, http.StatusForbidden, "غير مصرح: هذه العملية متاحة للسوبر أدمن بحساب بريد موثّق فقط.")
		return
	}

	var req struct {
		TargetUID           string `json:"targetUid"`
		TargetEmail         string `json:"targetEmail"`
		RouterName          string `json:"routerName"`
		Protocol            string `json:"protocol"`
		WGPublicKey         string `json:"wgPublicKey"`
		SocksPort           int    `json:"socksPort"`
		RouterTLSCertSHA256 string `json:"routerTlsCertSha256"`
		GenerateScriptKeys  bool   `json:"generateScriptKeys"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 64*1024)).Decode(&req); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}

	ownerUID := strings.TrimSpace(req.TargetUID)
	targetEmail := strings.ToLower(strings.TrimSpace(req.TargetEmail))
	if ownerUID == "" {
		if targetEmail == "" {
			writeJSONError(w, http.StatusBadRequest, "يرجى إدخال بريد العميل أو معرّف الحساب (UID).")
			return
		}
		if s.deps.UserLookup == nil {
			writeJSONError(w, http.StatusServiceUnavailable, "خدمة البحث عن حساب العميل في Firestore غير مهيأة على الخادم.")
			return
		}
		resolvedUID, lookupErr := s.deps.UserLookup.FindUserUIDByEmail(r.Context(), targetEmail)
		if lookupErr != nil || strings.TrimSpace(resolvedUID) == "" {
			if errors.Is(lookupErr, firestore.ErrNotFound) || strings.TrimSpace(resolvedUID) == "" {
				writeJSONError(w, http.StatusNotFound, "العميل غير مسجّل في السحابة بهذا البريد الإلكتروني (404).")
				return
			}
			writeJSONError(w, http.StatusBadGateway, "تعذر التحقق من حساب العميل في Firestore حالياً.")
			return
		}
		ownerUID = strings.TrimSpace(resolvedUID)
	}

	ownerDec := s.deps.Entitlement.CheckOwnerSubscriptionOnly(r.Context(), ownerUID)
	if !ownerDec.Allowed || !strings.EqualFold(strings.TrimSpace(ownerDec.Tier), "ENTERPRISE") {
		writeJSONError(w, http.StatusPaymentRequired, "اشتراك العميل المستهدف غير مفعّل على باقة Pro Max (402). يرجى تفعيل الباقة أولاً.")
		return
	}

	proto := strings.ToUpper(strings.TrimSpace(req.Protocol))
	if proto == "" {
		proto = registry.ProtocolSSTP
	}
	if proto != registry.ProtocolWireGuard && proto != registry.ProtocolSSTP {
		writeJSONError(w, http.StatusBadRequest, fmt.Sprintf("unsupported protocol %q (use WIREGUARD or SSTP)", proto))
		return
	}

	clientPriv := ""
	wgPublicKey := strings.TrimSpace(req.WGPublicKey)
	if proto == registry.ProtocolWireGuard {
		pubKey := strings.TrimSpace(s.deps.Config.WGServerPublicKey)
		if pubKey == "" || pubKey == "REPLACE_WITH_WG_PUBLIC_KEY" {
			writeJSONError(w, http.StatusInternalServerError, "server WireGuard public key is not configured in .env")
			return
		}
		if wgPublicKey == "" {
			genPriv, genPub, keyErr := s.deps.GenerateWGKeypair()
			if keyErr != nil {
				writeJSONError(w, http.StatusInternalServerError, "تعذر توليد مفتاح WireGuard المؤقت على الخادم.")
				return
			}
			clientPriv = genPriv
			wgPublicKey = genPub
		}
	}

	routerID, idErr := GenerateRandomRouterID()
	if idErr != nil {
		writeJSONError(w, http.StatusInternalServerError, "failed to allocate router id")
		return
	}

	socksPort := req.SocksPort
	if socksPort <= 0 {
		socksPort = s.deps.Config.DefaultSocksPort
	}

	rec, err := s.deps.Registry.PairRouter(r.Context(), registry.PairInput{
		RouterID:            routerID,
		OwnerUID:            ownerUID,
		RouterName:          strings.TrimSpace(req.RouterName),
		Protocol:            proto,
		WGPublicKey:         wgPublicKey,
		SocksPort:           socksPort,
		RouterTLSCertSHA256: req.RouterTLSCertSHA256,
	})
	if err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	if s.deps.Firestore != nil {
		if fsErr := s.deps.Firestore.UpsertCloudRouter(r.Context(), ownerUID, firestore.CloudRouterDoc{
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

	// Audit log strictly omits all secrets (no private key, no SSTP/SOCKS passwords).
	s.deps.Logger.Printf("admin_pair: admin=%s targetUid=%s routerId=%s protocol=%s",
		strings.ToLower(strings.TrimSpace(user.Email)), ownerUID, rec.RouterID, rec.Protocol)

	writeJSON(w, http.StatusOK, map[string]any{
		"routerId":       rec.RouterID,
		"ownerUid":       rec.OwnerUID,
		"routerName":     rec.RouterName,
		"protocol":       rec.Protocol,
		"tunnelIp":       rec.TunnelIP,
		"routerOsScript": s.buildProvisioningScript(rec, clientPriv),
	})
}

func (s *Server) handleAdminRouters(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, ok := s.authenticateUser(w, r)
	if !ok {
		return
	}
	if !s.isAdminUser(user) {
		writeJSONError(w, http.StatusForbidden, "غير مصرح: هذه القائمة متاحة للسوبر أدمن بحساب بريد موثّق فقط.")
		return
	}

	type adminRouterSummary struct {
		RouterID         string `json:"routerId"`
		OwnerUID         string `json:"ownerUid"`
		RouterName       string `json:"routerName"`
		Protocol         string `json:"protocol"`
		TunnelIP         string `json:"tunnelIp"`
		UpdatedAtEpochMs int64  `json:"updatedAtEpochMs"`
	}

	all := s.deps.Registry.ListAll()
	items := make([]adminRouterSummary, 0, len(all))
	for _, rec := range all {
		items = append(items, adminRouterSummary{
			RouterID:         rec.RouterID,
			OwnerUID:         rec.OwnerUID,
			RouterName:       rec.RouterName,
			Protocol:         rec.Protocol,
			TunnelIP:         rec.TunnelIP,
			UpdatedAtEpochMs: rec.UpdatedAtEpochMs,
		})
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"routers": items,
		"count":   len(items),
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
	if s.deps.Winbox != nil {
		s.deps.Winbox.CloseSession(routerID)
	}
	if s.deps.Watchdog != nil {
		_ = s.deps.Watchdog.Disable(routerID, user.UID)
	}
	s.closeWsSessionsMatching(func(m wsSessionMeta) bool {
		return m.routerID == routerID
	}, "router_unpaired")
	if s.deps.Firestore != nil {
		_ = s.deps.Firestore.DeleteCloudRouter(r.Context(), user.UID, routerID)
	}
	writeJSON(w, http.StatusOK, map[string]any{"removed": true, "routerId": routerID})
}

func (s *Server) handleWatchdogConfigure(w http.ResponseWriter, r *http.Request) {
	if s.deps.Watchdog == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "خدمة المراقبة السحابية 24/7 غير مفعّلة على هذه البوابة.")
		return
	}
	user, dec, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	if !strings.EqualFold(strings.TrimSpace(dec.Tier), "ENTERPRISE") {
		writeJSONError(w, http.StatusPaymentRequired, "المراقبة السحابية 24/7 حصرية لمشتركي الباقة الشاملة Pro Max فقط.")
		return
	}

	switch r.Method {
	case http.MethodDelete:
		routerID := strings.TrimSpace(r.URL.Query().Get("routerId"))
		if err := registry.ValidateRouterID(routerID); err != nil {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
		if _, err := s.deps.Registry.GetAuthorized(routerID, user.UID); err != nil {
			if errors.Is(err, registry.ErrRouterNotFound) {
				writeJSONError(w, http.StatusNotFound, "router not found")
			} else {
				writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
			}
			return
		}
		if err := s.deps.Watchdog.Disable(routerID, user.UID); err != nil {
			writeJSONError(w, http.StatusInternalServerError, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"routerId": routerID,
			"enabled":  false,
		})

	case http.MethodPost:
		var req struct {
			RouterID   string                 `json:"routerId"`
			Enabled    bool                   `json:"enabled"`
			ROUsername string                 `json:"roUsername"`
			ROPassword string                 `json:"roPassword"`
			APIPort    int                    `json:"apiPort"`
			Targets    []watchdog.WatchTarget `json:"targets"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 64*1024)).Decode(&req); err != nil {
			writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
			return
		}
		routerID := strings.TrimSpace(req.RouterID)
		if err := registry.ValidateRouterID(routerID); err != nil {
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
		if _, err := s.deps.Registry.GetAuthorized(routerID, user.UID); err != nil {
			if errors.Is(err, registry.ErrRouterNotFound) {
				writeJSONError(w, http.StatusNotFound, "router not found")
			} else {
				writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
			}
			return
		}
		cfg, err := s.deps.Watchdog.Configure(watchdog.ConfigureInput{
			RouterID:   routerID,
			OwnerUID:   user.UID,
			Enabled:    req.Enabled,
			ROUsername: req.ROUsername,
			ROPassword: req.ROPassword,
			APIPort:    req.APIPort,
			Targets:    req.Targets,
		})
		if err != nil {
			if errors.Is(err, watchdog.ErrMasterKeyMissing) {
				writeJSONError(w, http.StatusServiceUnavailable, "مفتاح تشفير المراقبة السحابية (WATCHDOG_MASTER_KEY_BASE64) غير مهيأ على الخادم.")
				return
			}
			if errors.Is(err, registry.ErrForbidden) {
				writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
				return
			}
			writeJSONError(w, http.StatusBadRequest, err.Error())
			return
		}
		writeJSON(w, http.StatusOK, map[string]any{
			"routerId":         cfg.RouterID,
			"enabled":          cfg.Enabled,
			"hasRoCredentials": cfg.EncryptedROPassword != "",
			"targetsCount":     len(cfg.Targets),
			"updatedAtEpochMs": cfg.UpdatedAtEpochMs,
		})

	default:
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
	}
}

func (s *Server) handleRouterRoutes(w http.ResponseWriter, r *http.Request) {
	trimmed := strings.TrimPrefix(r.URL.Path, "/v1/routers/")
	parts := strings.SplitN(trimmed, "/", 2)
	if len(parts) != 2 {
		writeJSONError(w, http.StatusNotFound, "not found")
		return
	}
	routerID := strings.TrimSpace(parts[0])
	subPath := strings.TrimSpace(parts[1])
	if err := registry.ValidateRouterID(routerID); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	switch subPath {
	case "status":
		s.handleRouterStatus(w, r, routerID)
	case "support-pass":
		switch r.Method {
		case http.MethodPost:
			s.handleCreateSupportPass(w, r, routerID)
		case http.MethodDelete:
			s.handleRevokeSupportPass(w, r, routerID)
		default:
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		}
	case "engineers":
		if r.Method != http.MethodPut {
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
			return
		}
		s.handleUpdateEngineers(w, r, routerID)
	case "winbox-session":
		switch r.Method {
		case http.MethodPost:
			s.handleCreateWinboxSession(w, r, routerID)
		case http.MethodDelete:
			s.handleCloseWinboxSession(w, r, routerID)
		default:
			writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		}
	default:
		writeJSONError(w, http.StatusNotFound, "not found")
	}
}

func (s *Server) handleCreateSupportPass(w http.ResponseWriter, r *http.Request, routerID string) {
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	var req struct {
		TTLHours int `json:"ttlHours"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4*1024)).Decode(&req); err != nil && !errors.Is(err, io.EOF) {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}
	if req.TTLHours == 0 {
		req.TTLHours = 1
	}
	code, pass, err := s.deps.Registry.SetSupportPass(routerID, user.UID, req.TTLHours)
	if err != nil {
		switch {
		case errors.Is(err, registry.ErrRouterNotFound):
			writeJSONError(w, http.StatusNotFound, "router not found")
		case errors.Is(err, registry.ErrForbidden):
			writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
		default:
			writeJSONError(w, http.StatusBadRequest, err.Error())
		}
		return
	}
	// Close any active sessions opened with a previous support pass immediately on rotation.
	s.closeWsSessionsMatching(func(m wsSessionMeta) bool {
		return m.routerID == routerID && m.accessRole == "SUPPORT_PASS"
	}, "support_pass_rotated")
	writeJSON(w, http.StatusOK, map[string]any{
		"routerId":         routerID,
		"code":             code,
		"ttlHours":         req.TTLHours,
		"expiresAtEpochMs": pass.ExpiresAtEpochMs,
	})
}

func (s *Server) handleRevokeSupportPass(w http.ResponseWriter, r *http.Request, routerID string) {
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	if err := s.deps.Registry.RevokeSupportPass(routerID, user.UID); err != nil {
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
	s.closeWsSessionsMatching(func(m wsSessionMeta) bool {
		return m.routerID == routerID && m.accessRole == "SUPPORT_PASS"
	}, "support_pass_revoked")
	writeJSON(w, http.StatusOK, map[string]any{"revoked": true, "routerId": routerID})
}

func (s *Server) handleUpdateEngineers(w http.ResponseWriter, r *http.Request, routerID string) {
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	var req struct {
		Emails []string `json:"emails"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 16*1024)).Decode(&req); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}
	updated, err := s.deps.Registry.SetAuthorizedEngineers(routerID, user.UID, req.Emails)
	if err != nil {
		switch {
		case errors.Is(err, registry.ErrRouterNotFound):
			writeJSONError(w, http.StatusNotFound, "router not found")
		case errors.Is(err, registry.ErrForbidden):
			writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
		default:
			writeJSONError(w, http.StatusBadRequest, err.Error())
		}
		return
	}
	allowedSet := make(map[string]struct{}, len(updated))
	for _, e := range updated {
		allowedSet[strings.ToLower(strings.TrimSpace(e))] = struct{}{}
	}
	s.closeWsSessionsMatching(func(m wsSessionMeta) bool {
		if m.routerID != routerID || m.accessRole != "ENGINEER_EMAIL" {
			return false
		}
		_, stillAllowed := allowedSet[strings.ToLower(strings.TrimSpace(m.email))]
		return !stillAllowed
	}, "engineer_removed")
	writeJSON(w, http.StatusOK, map[string]any{
		"routerId": routerID,
		"emails":   updated,
	})
}

func (s *Server) handleCreateWinboxSession(w http.ResponseWriter, r *http.Request, routerID string) {
	if s.deps.Winbox == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "WinBox bridge is not enabled on this relay server")
		return
	}
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	rec, err := s.deps.Registry.GetAuthorized(routerID, user.UID)
	if err != nil {
		if errors.Is(err, registry.ErrRouterNotFound) {
			writeJSONError(w, http.StatusNotFound, "router not found")
		} else {
			writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
		}
		return
	}
	var req struct {
		TTLMinutes int `json:"ttlMinutes"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4*1024)).Decode(&req); err != nil && !errors.Is(err, io.EOF) {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}
	if req.TTLMinutes == 0 {
		req.TTLMinutes = 60
	}
	sess, err := s.deps.Winbox.OpenSession(rec.RouterID, user.UID, rec.TunnelIP, req.TTLMinutes)
	if err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}
	writeJSON(w, http.StatusOK, sess)
}

func (s *Server) handleCloseWinboxSession(w http.ResponseWriter, r *http.Request, routerID string) {
	user, _, ok := s.authenticateAndCheckSubscription(w, r)
	if !ok {
		return
	}
	if _, err := s.deps.Registry.GetAuthorized(routerID, user.UID); err != nil {
		if errors.Is(err, registry.ErrRouterNotFound) {
			writeJSONError(w, http.StatusNotFound, "router not found")
		} else {
			writeJSONError(w, http.StatusForbidden, "router does not belong to caller")
		}
		return
	}
	closed := false
	if s.deps.Winbox != nil {
		closed = s.deps.Winbox.CloseSession(routerID)
	}
	writeJSON(w, http.StatusOK, map[string]any{"closed": closed, "routerId": routerID})
}

func (s *Server) handleRouterStatus(w http.ResponseWriter, r *http.Request, routerID string) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, ok := s.authenticateUser(w, r)
	if !ok {
		return
	}
	rec, accessRole, ok := s.authorizeRouterAccess(w, r, routerID, user)
	if !ok {
		return
	}

	probePort := 8728
	if p, err := strconv.Atoi(r.URL.Query().Get("port")); err == nil && p > 0 && p <= 65535 {
		probePort = p
	}

	start := time.Now()
	dialCtx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	conn, dialErr := s.deps.DialTarget(dialCtx, rec, tunnel.RouterSelfHost, probePort, false, "")
	if dialErr != nil {
		writeJSON(w, http.StatusOK, map[string]any{
			"routerId":   rec.RouterID,
			"tunnelIp":   rec.TunnelIP,
			"protocol":   rec.Protocol,
			"isOnline":   false,
			"accessRole": accessRole,
			"error":      dialErr.Error(),
		})
		return
	}
	_ = conn.Close()
	latencyMs := time.Since(start).Milliseconds()
	if latencyMs < 1 {
		latencyMs = 1
	}
	resp := map[string]any{
		"routerId":   rec.RouterID,
		"tunnelIp":   rec.TunnelIP,
		"protocol":   rec.Protocol,
		"isOnline":   true,
		"latencyMs":  latencyMs,
		"accessRole": accessRole,
	}
	if accessRole == "OWNER" {
		resp["authorizedEngineerEmails"] = rec.AuthorizedEngineerEmails
		if rec.ActiveSupportPass != nil && rec.ActiveSupportPass.ExpiresAtEpochMs > time.Now().UnixMilli() {
			resp["supportPassExpiresAtEpochMs"] = rec.ActiveSupportPass.ExpiresAtEpochMs
		}
		if s.deps.Winbox != nil {
			if wb, active := s.deps.Winbox.GetSession(rec.RouterID); active {
				resp["activeWinboxSession"] = wb
			}
		}
	}
	writeJSON(w, http.StatusOK, resp)
}

func (s *Server) handleTunnel(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	user, ok := s.authenticateUser(w, r)
	if !ok {
		return
	}

	routerID := strings.TrimSpace(strings.TrimPrefix(r.URL.Path, "/v1/tunnel/"))
	if err := registry.ValidateRouterID(routerID); err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}

	rec, accessRole, ok := s.authorizeRouterAccess(w, r, routerID, user)
	if !ok {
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

	supportPass := strings.TrimSpace(r.Header.Get("X-Sam-Support-Pass"))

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

	// Re-verify router/pass/engineer authorization after DialTarget to close the TOCTOU window.
	expiresAtMs, stillAuthorized := s.reverifyTunnelAuthorization(routerID, accessRole, user, supportPass)
	if !stillAuthorized {
		_ = targetConn.Close()
		writeJSONError(w, http.StatusForbidden, "انتهت صلاحية الوصول إلى الراوتر أو تم إلغاؤها.")
		return
	}

	wsConn, wsErr := ws.Upgrade(w, r)
	if wsErr != nil {
		_ = targetConn.Close()
		return
	}

	meta := wsSessionMeta{
		routerID:   rec.RouterID,
		actorUID:   user.UID,
		accessRole: accessRole,
		email:      user.Email,
	}
	s.trackWsConn(wsConn, meta, true)
	s.activeTunnels.Add(1)
	defer func() {
		s.activeTunnels.Add(-1)
		s.trackWsConn(wsConn, meta, false)
	}()

	// Re-check once after registering the WS session so concurrent revocations cannot slip through.
	if latestExp, okAfterTrack := s.reverifyTunnelAuthorization(routerID, accessRole, user, supportPass); !okAfterTrack {
		_ = wsConn.WriteCloseWithTimeout(1008, "access_revoked", 2*time.Second)
		_ = targetConn.Close()
		return
	} else if accessRole == "SUPPORT_PASS" && latestExp > 0 {
		expiresAtMs = latestExp
	}

	pipeCtx := r.Context()
	var pipeCancel context.CancelFunc
	if accessRole == "SUPPORT_PASS" && expiresAtMs > 0 {
		pipeCtx, pipeCancel = context.WithDeadline(r.Context(), time.UnixMilli(expiresAtMs))
		defer pipeCancel()
	}

	_ = tunnel.PipeBidirectional(
		pipeCtx,
		wsConn,
		targetConn,
		s.deps.Config.IdleTimeout,
		s.deps.Config.SessionMaxKbps,
	)
}

func (s *Server) reverifyTunnelAuthorization(
	routerID string,
	accessRole string,
	user auth.VerifiedUser,
	supportPass string,
) (int64, bool) {
	latestRec, err := s.deps.Registry.GetByID(routerID)
	if err != nil {
		return 0, false
	}
	switch accessRole {
	case "OWNER":
		return 0, latestRec.OwnerUID == user.UID
	case "SUPPORT_PASS":
		if !registry.VerifySupportPass(latestRec, supportPass, time.Now().UnixMilli()) {
			return 0, false
		}
		if latestRec.ActiveSupportPass == nil {
			return 0, false
		}
		return latestRec.ActiveSupportPass.ExpiresAtEpochMs, true
	case "ENGINEER_EMAIL":
		return 0, registry.IsAuthorizedEngineer(latestRec, user.Email, user.EmailVerified)
	default:
		return 0, false
	}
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

func (s *Server) trackWsConn(conn *ws.Conn, meta wsSessionMeta, add bool) {
	s.sessMu.Lock()
	if add {
		s.activeWsConns[conn] = meta
	} else {
		delete(s.activeWsConns, conn)
	}
	s.sessMu.Unlock()
}

func (s *Server) buildProvisioningScript(rec registry.RouterRecord, clientPriv string) string {
	srvIP := s.deps.Config.TunnelServerIP
	var b strings.Builder
	b.WriteString("# SamMikrotik Cloud Relay Auto-Provisioning\n")
	if rec.Protocol == registry.ProtocolWireGuard {
		cleanPriv := strings.TrimSpace(clientPriv)
		if cleanPriv != "" {
			b.WriteString(fmt.Sprintf("/interface wireguard add name=sam_cloud private-key=\"%s\" comment=\"SamMikrotik Cloud\"\n", cleanPriv))
		} else {
			b.WriteString("/interface wireguard add name=sam_cloud comment=\"SamMikrotik Cloud\"\n")
		}
		b.WriteString(fmt.Sprintf("/interface wireguard peers add interface=sam_cloud public-key=\"%s\" endpoint-address=%s endpoint-port=%d allowed-address=%s/32 persistent-keepalive=25s\n",
			s.deps.Config.WGServerPublicKey, s.deps.Config.PublicVPNHost, s.deps.Config.WGListenPort, srvIP))
		b.WriteString(fmt.Sprintf("/ip address add address=%s/16 interface=sam_cloud comment=\"SamMikrotik Cloud Tunnel\"\n", rec.TunnelIP))
	} else {
		b.WriteString(fmt.Sprintf("/interface sstp-client add name=sam_cloud connect-to=%s:443 user=\"%s\" password=\"%s\" tls-version=only-1.2 verify-server-certificate=no verify-server-address-from-certificate=no disabled=no comment=\"SamMikrotik Cloud\"\n",
			s.deps.Config.PublicVPNHost, rec.SSTPUsername, rec.SSTPSecret))
	}
	b.WriteString(fmt.Sprintf("/ip firewall filter add chain=input in-interface=sam_cloud src-address=%s/32 protocol=tcp dst-port=8728,8729,8291,%d action=accept place-before=0 comment=\"SamMikrotik Cloud Relay\"\n",
		srvIP, rec.SocksPort))
	b.WriteString("/ip firewall filter add chain=input in-interface=sam_cloud action=drop comment=\"SamMikrotik Cloud Block Unsolicited\"\n")
	b.WriteString("/ip service set api disabled=no port=8728\n")
	b.WriteString("/ip service set winbox disabled=no\n")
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

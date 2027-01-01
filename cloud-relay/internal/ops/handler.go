package ops

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log"
	"mime"
	"net/http"
	"path"
	"strings"
	"sync"
	"time"

	"sammikrotik/cloud-relay/internal/config"
	"sammikrotik/cloud-relay/internal/ops/web"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/winbox"
)

type Dependencies struct {
	Config            config.Config
	Registry          *registry.Store
	Winbox            *winbox.Manager
	HasActiveWS       func(routerID string) bool
	ActiveTunnelCount func() int64
	Logger            *log.Logger
	// Optional hooks for unit testing
	DialFn   DialFunc
	WGDumpFn WGDumpFunc
}

type OverviewSummary struct {
	TotalRouters int `json:"totalRouters"`
	WinboxOpen   int `json:"winboxOpen"`
	OfflineOrErr int `json:"offlineOrErr"`
	ActiveWinbox int `json:"activeWinbox"`
	WireGuardCnt int `json:"wireGuardCount"`
	SSTPCnt      int `json:"sstpCount"`
}

type OverviewResponse struct {
	Summary          OverviewSummary      `json:"summary"`
	Routers          []RouterLiveState    `json:"routers"`
	Health           SystemHealthSnapshot `json:"health"`
	ServerTimeEpoch  int64                `json:"serverTimeEpochMs"`
}

type Handler struct {
	deps          Dependencies
	sessions      *sessionManager
	limiter       *loginRateLimiter
	prober        *Prober
	serviceSpecs  []ServiceSpec
	externalLinks []ExternalLink
	probeInterval time.Duration
	mux           *http.ServeMux

	subsMu sync.Mutex
	subs   map[chan []byte]struct{}
}

func NewHandler(deps Dependencies) (*Handler, error) {
	if deps.Logger == nil {
		deps.Logger = log.Default()
	}
	if strings.TrimSpace(deps.Config.OpsAdminPasswordHash) == "" {
		return nil, errors.New("OPS_ADMIN_PASSWORD_HASH is required")
	}
	sm, err := newSessionManager(deps.Config.OpsSessionSecret, deps.Config.OpsSessionTTL, deps.Config.OpsSecureCookie)
	if err != nil {
		return nil, err
	}
	interval := deps.Config.OpsProbeInterval
	if interval < 10*time.Second {
		interval = 10 * time.Second
	}
	if strings.TrimSpace(deps.Config.OpsSessionSecret) == "" {
		deps.Logger.Println("ops: WARNING OPS_SESSION_SECRET not set; using ephemeral key (sessions reset on restart)")
	}

	h := &Handler{
		deps:          deps,
		sessions:      sm,
		limiter:       newLoginRateLimiter(),
		prober:        NewProber(deps.Config.WGInterface, deps.Config.EnableWGCLI, deps.DialFn, deps.WGDumpFn),
		serviceSpecs:  ParseServiceSpecs(deps.Config.OpsMonitorServices),
		externalLinks: ParseExternalLinks(deps.Config.OpsExternalLinks),
		probeInterval: interval,
		mux:           http.NewServeMux(),
		subs:          make(map[chan []byte]struct{}),
	}
	h.routes()
	return h, nil
}

func (h *Handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	setOpsSecurityHeaders(w)
	h.mux.ServeHTTP(w, r)
}

func (h *Handler) StartBackgroundLoop(ctx context.Context) {
	select {
	case <-ctx.Done():
		return
	case <-time.After(2 * time.Second):
	}

	h.refreshAndBroadcast(ctx)

	ticker := time.NewTicker(h.probeInterval)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			h.refreshAndBroadcast(ctx)
		}
	}
}

func (h *Handler) refreshAndBroadcast(ctx context.Context) {
	if h.deps.Registry == nil {
		return
	}
	routers := h.deps.Registry.ListAll()
	h.prober.ProbeAll(ctx, routers)
	if h.subscriberCount() > 0 {
		h.broadcastOverview(ctx)
	}
}

func (h *Handler) routes() {
	h.mux.HandleFunc("/ops", h.handleRootRedirect)
	h.mux.HandleFunc("/ops/", h.handleStatic)
	h.mux.HandleFunc("/ops/assets/", h.handleAsset)
	h.mux.HandleFunc("/ops/api/login", h.handleLogin)
	h.mux.HandleFunc("/ops/api/logout", h.handleLogout)
	h.mux.HandleFunc("/ops/api/me", h.handleMe)
	h.mux.HandleFunc("/ops/api/overview", h.handleOverview)
	h.mux.HandleFunc("/ops/api/services", h.handleServices)
	h.mux.HandleFunc("/ops/api/stream", h.handleStream)
	h.mux.HandleFunc("/ops/api/routers/probe-all", h.handleProbeAll)
	h.mux.HandleFunc("/ops/api/routers/", h.handleRouterSubroutes)
}

func (h *Handler) handleRootRedirect(w http.ResponseWriter, r *http.Request) {
	http.Redirect(w, r, "/ops/", http.StatusFound)
}

func (h *Handler) handleStatic(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if r.URL.Path != "/ops/" {
		http.NotFound(w, r)
		return
	}
	data, err := fs.ReadFile(web.FS, "index.html")
	if err != nil {
		http.Error(w, "dashboard asset missing", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	if r.Method == http.MethodGet {
		_, _ = w.Write(data)
	}
}

func (h *Handler) handleAsset(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	name := strings.TrimPrefix(r.URL.Path, "/ops/assets/")
	name = path.Clean("/" + name)
	name = strings.TrimPrefix(name, "/")
	if name != "app.css" && name != "app.js" {
		http.NotFound(w, r)
		return
	}
	data, err := fs.ReadFile(web.FS, name)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	ct := mime.TypeByExtension(path.Ext(name))
	if ct == "" {
		if strings.HasSuffix(name, ".js") {
			ct = "application/javascript; charset=utf-8"
		} else if strings.HasSuffix(name, ".css") {
			ct = "text/css; charset=utf-8"
		}
	}
	w.Header().Set("Content-Type", ct)
	w.Header().Set("Cache-Control", "no-cache")
	w.WriteHeader(http.StatusOK)
	if r.Method == http.MethodGet {
		_, _ = w.Write(data)
	}
}

func (h *Handler) handleLogin(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if !verifySameOriginIfPresent(r) {
		writeJSONError(w, http.StatusForbidden, "origin mismatch")
		return
	}

	clientIP := extractClientIP(r)
	if allowed, retrySec := h.limiter.checkAllowed(clientIP); !allowed {
		w.Header().Set("Retry-After", fmt.Sprintf("%d", retrySec))
		writeJSONError(w, http.StatusTooManyRequests, fmt.Sprintf("تم حظر المحاولات مؤقتاً. حاول بعد %d ثانية.", retrySec))
		return
	}

	var req struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 8*1024)).Decode(&req); err != nil {
		writeJSONError(w, http.StatusBadRequest, "بيانات الدخول غير صالحة.")
		return
	}

	expectedUser := strings.TrimSpace(h.deps.Config.OpsAdminUsername)
	userOK := constantTimeEquals(strings.TrimSpace(req.Username), expectedUser)
	passOK := VerifyPassword(req.Password, h.deps.Config.OpsAdminPasswordHash)

	if !userOK || !passOK {
		locked, retrySec := h.limiter.recordFailure(clientIP)
		h.deps.Logger.Printf("ops_audit: login_failed ip=%s user=%q locked=%v", clientIP, strings.TrimSpace(req.Username), locked)
		if locked {
			w.Header().Set("Retry-After", fmt.Sprintf("%d", retrySec))
			writeJSONError(w, http.StatusTooManyRequests, "تجاوزت عدد المحاولات المسموح. تم القفل مؤقتاً لمدة 15 دقيقة.")
			return
		}
		writeJSONError(w, http.StatusUnauthorized, "اسم المستخدم أو كلمة المرور غير صحيحة.")
		return
	}

	h.limiter.recordSuccess(clientIP)
	cookie, payload, err := h.sessions.createSession(expectedUser)
	if err != nil {
		writeJSONError(w, http.StatusInternalServerError, "تعذر إنشاء جلسة الدخول.")
		return
	}
	http.SetCookie(w, cookie)
	h.deps.Logger.Printf("ops_audit: login_ok ip=%s user=%s", clientIP, expectedUser)

	writeJSON(w, http.StatusOK, map[string]any{
		"authenticated":    true,
		"username":         payload.Username,
		"csrfToken":        payload.CSRF,
		"expiresAtEpochMs": payload.ExpiresAt,
	})
}

func (h *Handler) handleLogout(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if sess, ok := h.sessions.parseRequest(r); ok {
		if !verifyCSRF(r, sess) {
			writeJSONError(w, http.StatusForbidden, "invalid CSRF token")
			return
		}
		h.deps.Logger.Printf("ops_audit: logout ip=%s user=%s", extractClientIP(r), sess.Username)
	}
	http.SetCookie(w, h.sessions.clearCookie())
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (h *Handler) handleMe(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, false)
	if !ok {
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"authenticated":    true,
		"username":         sess.Username,
		"csrfToken":        sess.CSRF,
		"expiresAtEpochMs": sess.ExpiresAt,
	})
}

func (h *Handler) handleOverview(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if _, ok := h.requireSession(w, r, false); !ok {
		return
	}
	writeJSON(w, http.StatusOK, h.buildOverview(r.Context()))
}

func (h *Handler) handleServices(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if _, ok := h.requireSession(w, r, false); !ok {
		return
	}
	writeJSON(w, http.StatusOK, h.buildHealth(r.Context()))
}

func (h *Handler) handleStream(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	if _, ok := h.requireSession(w, r, false); !ok {
		return
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		writeJSONError(w, http.StatusInternalServerError, "streaming unsupported")
		return
	}

	w.Header().Set("Content-Type", "text/event-stream")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")

	ch := make(chan []byte, 4)
	h.addSubscriber(ch)
	defer h.removeSubscriber(ch)

	// Immediately send initial overview snapshot.
	initRaw, err := json.Marshal(h.buildOverview(r.Context()))
	if err == nil {
		_, _ = fmt.Fprintf(w, "event: overview\ndata: %s\n\n", initRaw)
		flusher.Flush()
	}

	keepAlive := time.NewTicker(20 * time.Second)
	defer keepAlive.Stop()

	for {
		select {
		case <-r.Context().Done():
			return
		case payload := <-ch:
			_, _ = fmt.Fprintf(w, "event: overview\ndata: %s\n\n", payload)
			flusher.Flush()
		case <-keepAlive.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}

func (h *Handler) handleProbeAll(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, true)
	if !ok {
		return
	}
	var routers []registry.RouterRecord
	if h.deps.Registry != nil {
		routers = h.deps.Registry.ListAll()
	}
	h.prober.ProbeAll(r.Context(), routers)
	overview := h.buildOverview(r.Context())
	h.broadcastPayload(overview)
	h.deps.Logger.Printf("ops_audit: probe_all user=%s routers=%d", sess.Username, len(routers))
	writeJSON(w, http.StatusOK, overview)
}

func (h *Handler) handleRouterSubroutes(w http.ResponseWriter, r *http.Request) {
	trimmed := strings.TrimPrefix(r.URL.Path, "/ops/api/routers/")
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
	case "probe":
		h.handleProbeSingle(w, r, routerID)
	case "winbox/open":
		h.handleWinboxOpen(w, r, routerID)
	case "winbox":
		h.handleWinboxClose(w, r, routerID)
	case "winbox/reset-lock":
		h.handleWinboxResetLock(w, r, routerID)
	case "winbox/toggle-lock":
		h.handleWinboxToggleLock(w, r, routerID)
	default:
		writeJSONError(w, http.StatusNotFound, "not found")
	}
}

func (h *Handler) handleProbeSingle(w http.ResponseWriter, r *http.Request, routerID string) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, true)
	if !ok {
		return
	}
	if h.deps.Registry == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "router registry unavailable")
		return
	}
	rec, err := h.deps.Registry.GetByID(routerID)
	if err != nil {
		writeJSONError(w, http.StatusNotFound, "الراوتر غير موجود.")
		return
	}
	h.prober.ProbeRouter(r.Context(), rec)
	snaps := h.prober.BuildSnapshot([]registry.RouterRecord{rec}, h.deps.Winbox, h.deps.HasActiveWS)
	h.broadcastOverview(r.Context())
	h.deps.Logger.Printf("ops_audit: probe_router user=%s routerId=%s status=%s", sess.Username, routerID, snaps[0].WinboxPort.Status)
	writeJSON(w, http.StatusOK, snaps[0])
}

func (h *Handler) handleWinboxOpen(w http.ResponseWriter, r *http.Request, routerID string) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, true)
	if !ok {
		return
	}
	if h.deps.Winbox == nil || h.deps.Registry == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "جسر WinBox غير مفعّل على الخادم.")
		return
	}
	rec, err := h.deps.Registry.GetByID(routerID)
	if err != nil {
		writeJSONError(w, http.StatusNotFound, "الراوتر غير موجود.")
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
	wb, err := h.deps.Winbox.OpenSession(rec.RouterID, rec.OwnerUID, rec.TunnelIP, req.TTLMinutes)
	if err != nil {
		writeJSONError(w, http.StatusBadRequest, err.Error())
		return
	}
	h.broadcastOverview(r.Context())
	h.deps.Logger.Printf("ops_audit: winbox_open user=%s routerId=%s port=%d ttlMin=%d", sess.Username, routerID, wb.Port, req.TTLMinutes)
	writeJSON(w, http.StatusOK, wb)
}

func (h *Handler) handleWinboxClose(w http.ResponseWriter, r *http.Request, routerID string) {
	if r.Method != http.MethodDelete {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, true)
	if !ok {
		return
	}
	if h.deps.Winbox == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "جسر WinBox غير مفعّل.")
		return
	}
	closed := h.deps.Winbox.CloseSession(routerID)
	h.broadcastOverview(r.Context())
	h.deps.Logger.Printf("ops_audit: winbox_close user=%s routerId=%s closed=%v", sess.Username, routerID, closed)
	writeJSON(w, http.StatusOK, map[string]any{
		"routerId": routerID,
		"closed":   closed,
	})
}

func (h *Handler) handleWinboxResetLock(w http.ResponseWriter, r *http.Request, routerID string) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, true)
	if !ok {
		return
	}
	if h.deps.Winbox == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "جسر WinBox غير مفعّل.")
		return
	}
	updated, exists := h.deps.Winbox.ResetLock(routerID)
	if !exists {
		writeJSONError(w, http.StatusNotFound, "لا يوجد جسر WinBox نشط لهذا الراوتر.")
		return
	}
	h.broadcastOverview(r.Context())
	h.deps.Logger.Printf("ops_audit: winbox_reset_lock user=%s routerId=%s port=%d", sess.Username, routerID, updated.Port)
	writeJSON(w, http.StatusOK, updated)
}

func (h *Handler) handleWinboxToggleLock(w http.ResponseWriter, r *http.Request, routerID string) {
	if r.Method != http.MethodPost {
		writeJSONError(w, http.StatusMethodNotAllowed, "method not allowed")
		return
	}
	sess, ok := h.requireSession(w, r, true)
	if !ok {
		return
	}
	if h.deps.Winbox == nil {
		writeJSONError(w, http.StatusServiceUnavailable, "جسر WinBox غير مفعّل.")
		return
	}
	var req struct {
		Enabled bool `json:"enabled"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4*1024)).Decode(&req); err != nil {
		writeJSONError(w, http.StatusBadRequest, "invalid JSON payload")
		return
	}
	updated, exists := h.deps.Winbox.SetLockEnabled(routerID, req.Enabled)
	if !exists {
		writeJSONError(w, http.StatusNotFound, "لا يوجد جسر WinBox نشط لهذا الراوتر.")
		return
	}
	h.broadcastOverview(r.Context())
	h.deps.Logger.Printf("ops_audit: winbox_toggle_lock user=%s routerId=%s port=%d enabled=%v", sess.Username, routerID, updated.Port, req.Enabled)
	writeJSON(w, http.StatusOK, updated)
}

func (h *Handler) requireSession(w http.ResponseWriter, r *http.Request, checkCSRF bool) (sessionPayload, bool) {
	sess, ok := h.sessions.parseRequest(r)
	if !ok {
		writeJSONError(w, http.StatusUnauthorized, "يرجى تسجيل الدخول للمتابعة.")
		return sessionPayload{}, false
	}
	if checkCSRF && !verifyCSRF(r, sess) {
		writeJSONError(w, http.StatusForbidden, "رمز الحماية (CSRF) غير صالح.")
		return sessionPayload{}, false
	}
	return sess, true
}

func (h *Handler) buildOverview(ctx context.Context) OverviewResponse {
	var routers []registry.RouterRecord
	if h.deps.Registry != nil {
		routers = h.deps.Registry.ListAll()
	}
	states := h.prober.BuildSnapshot(routers, h.deps.Winbox, h.deps.HasActiveWS)

	summary := OverviewSummary{
		TotalRouters: len(states),
	}
	for _, st := range states {
		if strings.EqualFold(st.Protocol, registry.ProtocolWireGuard) {
			summary.WireGuardCnt++
		} else if strings.EqualFold(st.Protocol, registry.ProtocolSSTP) {
			summary.SSTPCnt++
		}
		switch st.WinboxPort.Status {
		case PortStatusOpen:
			summary.WinboxOpen++
		case PortStatusTimeout, PortStatusRefused, PortStatusOffline:
			summary.OfflineOrErr++
		}
		if st.WinboxSession != nil {
			summary.ActiveWinbox++
		}
	}

	return OverviewResponse{
		Summary:         summary,
		Routers:         states,
		Health:          h.buildHealthWithCounts(ctx, summary.ActiveWinbox, summary.TotalRouters),
		ServerTimeEpoch: time.Now().UnixMilli(),
	}
}

func (h *Handler) buildHealth(ctx context.Context) SystemHealthSnapshot {
	activeWB := 0
	if h.deps.Winbox != nil {
		activeWB = len(h.deps.Winbox.ListSessions())
	}
	paired := 0
	if h.deps.Registry != nil {
		paired = h.deps.Registry.Count()
	}
	return h.buildHealthWithCounts(ctx, activeWB, paired)
}

func (h *Handler) buildHealthWithCounts(ctx context.Context, activeWinbox, pairedRouters int) SystemHealthSnapshot {
	activeTunnels := int64(0)
	if h.deps.ActiveTunnelCount != nil {
		activeTunnels = h.deps.ActiveTunnelCount()
	}
	return SystemHealthSnapshot{
		VPS:            ReadVPSMetrics(activeTunnels, activeWinbox, pairedRouters),
		Services:       CheckServices(ctx, h.serviceSpecs, h.deps.Config.EnableWGCLI),
		ExternalLinks:  h.externalLinks,
		CheckedAtEpoch: time.Now().UnixMilli(),
	}
}

func (h *Handler) addSubscriber(ch chan []byte) {
	h.subsMu.Lock()
	h.subs[ch] = struct{}{}
	h.subsMu.Unlock()
}

func (h *Handler) removeSubscriber(ch chan []byte) {
	h.subsMu.Lock()
	delete(h.subs, ch)
	h.subsMu.Unlock()
}

func (h *Handler) subscriberCount() int {
	h.subsMu.Lock()
	n := len(h.subs)
	h.subsMu.Unlock()
	return n
}

func (h *Handler) broadcastOverview(ctx context.Context) {
	if h.subscriberCount() == 0 {
		return
	}
	h.broadcastPayload(h.buildOverview(ctx))
}

func (h *Handler) broadcastPayload(overview OverviewResponse) {
	raw, err := json.Marshal(overview)
	if err != nil {
		return
	}
	h.subsMu.Lock()
	defer h.subsMu.Unlock()
	for ch := range h.subs {
		select {
		case ch <- raw:
		default:
			// Slow subscriber skips an older frame rather than blocking broadcasters.
		}
	}
}

func setOpsSecurityHeaders(w http.ResponseWriter) {
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Referrer-Policy", "same-origin")
	w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self'; img-src 'self' data:; connect-src 'self'")
}

func writeJSON(w http.ResponseWriter, code int, body any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(body)
}

func writeJSONError(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]any{
		"error": msg,
		"code":  code,
	})
}

package ops

import (
	"context"
	"errors"
	"fmt"
	"net"
	"os/exec"
	"strconv"
	"strings"
	"sync"
	"time"

	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/winbox"
)

const (
	winboxPortNumber  = 8291
	apiPortNumber     = 8728
	defaultProbeTO    = 3 * time.Second
	maxProbeWorkers   = 8
	PortStatusOpen    = "open"
	PortStatusTimeout = "timeout"
	PortStatusRefused = "refused"
	PortStatusOffline = "offline"
	PortStatusUnknown = "unknown"
)

type PortProbeResult struct {
	Status           string `json:"status"` // open, timeout, refused, offline, unknown
	LatencyMs        int64  `json:"latencyMs,omitempty"`
	Error            string `json:"error,omitempty"`
	CheckedAtEpochMs int64  `json:"checkedAtEpochMs,omitempty"`
}

type WGPeerStats struct {
	PublicKey          string
	Endpoint           string
	LatestHandshakeSec int64
	RxBytes            int64
	TxBytes            int64
}

type RouterLiveState struct {
	RouterID          string          `json:"routerId"`
	OwnerUID          string          `json:"ownerUid"`
	RouterName        string          `json:"routerName"`
	Protocol          string          `json:"protocol"`
	TunnelIP          string          `json:"tunnelIp"`
	SocksPort         int             `json:"socksPort"`
	UpdatedAtEpochMs  int64           `json:"updatedAtEpochMs"`
	WGHandshakeAgeSec int64           `json:"wgHandshakeAgeSec"` // -1 if N/A or never
	WGEndpoint        string          `json:"wgEndpoint,omitempty"`
	WGRxBytes         int64           `json:"wgRxBytes,omitempty"`
	WGTxBytes         int64           `json:"wgTxBytes,omitempty"`
	WinboxPort        PortProbeResult `json:"winboxPort"`
	APIPort           PortProbeResult `json:"apiPort"`
	HasActiveWS       bool            `json:"hasActiveWs"`
	WinboxSession     *winbox.Session `json:"winboxSession,omitempty"`
}

type cachedRouterProbe struct {
	winbox PortProbeResult
	api    PortProbeResult
}

type DialFunc func(ctx context.Context, addr string) (net.Conn, error)
type WGDumpFunc func(ctx context.Context, iface string) (map[string]WGPeerStats, error)

type Prober struct {
	wgInterface string
	enableWGCLI bool
	dialFn      DialFunc
	wgDumpFn    WGDumpFunc
	now         func() time.Time

	mu      sync.RWMutex
	cache   map[string]cachedRouterProbe
	wgCache map[string]WGPeerStats
}

func NewProber(wgInterface string, enableWGCLI bool, dialFn DialFunc, wgDumpFn WGDumpFunc) *Prober {
	if strings.TrimSpace(wgInterface) == "" {
		wgInterface = "wg0"
	}
	if dialFn == nil {
		d := &net.Dialer{Timeout: defaultProbeTO}
		dialFn = func(ctx context.Context, addr string) (net.Conn, error) {
			return d.DialContext(ctx, "tcp", addr)
		}
	}
	if wgDumpFn == nil {
		wgDumpFn = defaultWGDump
	}
	return &Prober{
		wgInterface: strings.TrimSpace(wgInterface),
		enableWGCLI: enableWGCLI,
		dialFn:      dialFn,
		wgDumpFn:    wgDumpFn,
		now:         time.Now,
		cache:       make(map[string]cachedRouterProbe),
		wgCache:     make(map[string]WGPeerStats),
	}
}

// ClassifyDialError categorizes TCP dial errors for MikroTik tunnel monitoring.
func ClassifyDialError(err error) string {
	if err == nil {
		return PortStatusOpen
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return PortStatusTimeout
	}
	var netErr net.Error
	if errors.As(err, &netErr) && netErr.Timeout() {
		return PortStatusTimeout
	}
	msg := strings.ToLower(err.Error())
	switch {
	case strings.Contains(msg, "connection refused"):
		return PortStatusRefused
	case strings.Contains(msg, "i/o timeout"), strings.Contains(msg, "timed out"), strings.Contains(msg, "timeout"):
		return PortStatusTimeout
	case strings.Contains(msg, "no route to host"),
		strings.Contains(msg, "network is unreachable"),
		strings.Contains(msg, "host is down"),
		strings.Contains(msg, "host is unreachable"):
		return PortStatusOffline
	default:
		return PortStatusOffline
	}
}

func (p *Prober) probePort(ctx context.Context, tunnelIP string, port int) PortProbeResult {
	cleanIP := strings.TrimSpace(tunnelIP)
	if net.ParseIP(cleanIP) == nil {
		return PortProbeResult{
			Status:           PortStatusOffline,
			Error:            "invalid tunnel IP",
			CheckedAtEpochMs: p.now().UnixMilli(),
		}
	}
	addr := net.JoinHostPort(cleanIP, strconv.Itoa(port))
	pCtx, cancel := context.WithTimeout(ctx, defaultProbeTO)
	defer cancel()

	start := p.now()
	conn, err := p.dialFn(pCtx, addr)
	checkedAt := p.now().UnixMilli()
	if err != nil {
		return PortProbeResult{
			Status:           ClassifyDialError(err),
			Error:            compactError(err),
			CheckedAtEpochMs: checkedAt,
		}
	}
	_ = conn.Close()
	latency := p.now().Sub(start).Milliseconds()
	if latency < 1 {
		latency = 1
	}
	return PortProbeResult{
		Status:           PortStatusOpen,
		LatencyMs:        latency,
		CheckedAtEpochMs: checkedAt,
	}
}

func (p *Prober) refreshWGDump(ctx context.Context) {
	if !p.enableWGCLI {
		return
	}
	wgCtx, cancel := context.WithTimeout(ctx, 2500*time.Millisecond)
	defer cancel()
	stats, err := p.wgDumpFn(wgCtx, p.wgInterface)
	if err != nil {
		return
	}
	p.mu.Lock()
	p.wgCache = stats
	p.mu.Unlock()
}

func (p *Prober) probeRouterInternal(ctx context.Context, rec registry.RouterRecord) cachedRouterProbe {
	var (
		wg  sync.WaitGroup
		res cachedRouterProbe
	)
	wg.Add(2)
	go func() {
		defer wg.Done()
		res.winbox = p.probePort(ctx, rec.TunnelIP, winboxPortNumber)
	}()
	go func() {
		defer wg.Done()
		res.api = p.probePort(ctx, rec.TunnelIP, apiPortNumber)
	}()
	wg.Wait()

	p.mu.Lock()
	p.cache[rec.RouterID] = res
	p.mu.Unlock()
	return res
}

func (p *Prober) ProbeRouter(ctx context.Context, rec registry.RouterRecord) {
	if strings.EqualFold(rec.Protocol, registry.ProtocolWireGuard) {
		p.refreshWGDump(ctx)
	}
	p.probeRouterInternal(ctx, rec)
}

func (p *Prober) ProbeAll(ctx context.Context, routers []registry.RouterRecord) {
	p.refreshWGDump(ctx)
	if len(routers) == 0 {
		return
	}

	sem := make(chan struct{}, maxProbeWorkers)
	var wg sync.WaitGroup
	for _, rec := range routers {
		if ctx.Err() != nil {
			break
		}
		recCopy := rec
		wg.Add(1)
		sem <- struct{}{}
		go func() {
			defer wg.Done()
			defer func() { <-sem }()
			p.probeRouterInternal(ctx, recCopy)
		}()
	}
	wg.Wait()

	// Prune stale cache entries for unpaired routers.
	activeIDs := make(map[string]struct{}, len(routers))
	for _, rec := range routers {
		activeIDs[rec.RouterID] = struct{}{}
	}
	p.mu.Lock()
	for id := range p.cache {
		if _, ok := activeIDs[id]; !ok {
			delete(p.cache, id)
		}
	}
	p.mu.Unlock()
}

func (p *Prober) BuildSnapshot(
	routers []registry.RouterRecord,
	winboxMgr *winbox.Manager,
	hasActiveWS func(string) bool,
) []RouterLiveState {
	winboxByRouter := make(map[string]winbox.Session)
	if winboxMgr != nil {
		for _, sess := range winboxMgr.ListSessions() {
			winboxByRouter[sess.RouterID] = sess
		}
	}

	nowSec := p.now().Unix()
	p.mu.RLock()
	defer p.mu.RUnlock()

	out := make([]RouterLiveState, 0, len(routers))
	for _, rec := range routers {
		cached, hasCache := p.cache[rec.RouterID]
		wbRes := PortProbeResult{Status: PortStatusUnknown}
		apiRes := PortProbeResult{Status: PortStatusUnknown}
		if hasCache {
			wbRes = cached.winbox
			apiRes = cached.api
		}

		state := RouterLiveState{
			RouterID:          rec.RouterID,
			OwnerUID:          rec.OwnerUID,
			RouterName:        rec.RouterName,
			Protocol:          rec.Protocol,
			TunnelIP:          rec.TunnelIP,
			SocksPort:         rec.SocksPort,
			UpdatedAtEpochMs:  rec.UpdatedAtEpochMs,
			WGHandshakeAgeSec: -1,
			WinboxPort:        wbRes,
			APIPort:           apiRes,
		}

		if strings.EqualFold(rec.Protocol, registry.ProtocolWireGuard) && rec.WGPublicKey != "" {
			if peer, ok := p.wgCache[strings.TrimSpace(rec.WGPublicKey)]; ok {
				state.WGEndpoint = peer.Endpoint
				state.WGRxBytes = peer.RxBytes
				state.WGTxBytes = peer.TxBytes
				if peer.LatestHandshakeSec > 0 && nowSec >= peer.LatestHandshakeSec {
					state.WGHandshakeAgeSec = nowSec - peer.LatestHandshakeSec
				}
			}
		}

		if hasActiveWS != nil {
			state.HasActiveWS = hasActiveWS(rec.RouterID)
		}
		if sess, ok := winboxByRouter[rec.RouterID]; ok {
			sessCopy := sess
			state.WinboxSession = &sessCopy
		}
		out = append(out, state)
	}
	return out
}

func defaultWGDump(ctx context.Context, iface string) (map[string]WGPeerStats, error) {
	cmd := exec.CommandContext(ctx, "wg", "show", iface, "dump")
	raw, err := cmd.Output()
	if err != nil {
		return nil, fmt.Errorf("wg dump failed: %w", err)
	}
	return parseWGDump(string(raw)), nil
}

// parseWGDump parses `wg show <iface> dump` output.
// First line is interface metadata (skipped). Each peer line has 8 tab-separated fields:
// public-key, preshared-key, endpoint, allowed-ips, latest-handshake, rx-bytes, tx-bytes, keepalive
func parseWGDump(output string) map[string]WGPeerStats {
	result := make(map[string]WGPeerStats)
	lines := strings.Split(strings.TrimSpace(output), "\n")
	for i, line := range lines {
		if i == 0 || strings.TrimSpace(line) == "" {
			continue
		}
		fields := strings.Split(line, "\t")
		if len(fields) < 7 {
			continue
		}
		pub := strings.TrimSpace(fields[0])
		if pub == "" {
			continue
		}
		endpoint := strings.TrimSpace(fields[2])
		if endpoint == "(none)" {
			endpoint = ""
		}
		handshake, _ := strconv.ParseInt(strings.TrimSpace(fields[4]), 10, 64)
		rxBytes, _ := strconv.ParseInt(strings.TrimSpace(fields[5]), 10, 64)
		txBytes, _ := strconv.ParseInt(strings.TrimSpace(fields[6]), 10, 64)
		result[pub] = WGPeerStats{
			PublicKey:          pub,
			Endpoint:           endpoint,
			LatestHandshakeSec: handshake,
			RxBytes:            rxBytes,
			TxBytes:            txBytes,
		}
	}
	return result
}

func compactError(err error) string {
	if err == nil {
		return ""
	}
	msg := strings.TrimSpace(err.Error())
	if len(msg) > 160 {
		return msg[:160] + "..."
	}
	return msg
}

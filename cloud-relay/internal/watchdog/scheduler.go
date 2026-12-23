package watchdog

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"math"
	"math/rand"
	"net"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"sammikrotik/cloud-relay/internal/entitlement"
	"sammikrotik/cloud-relay/internal/fcm"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/tunnel"
)

type DialTargetFunc func(
	ctx context.Context,
	router registry.RouterRecord,
	targetHost string,
	targetPort int,
	tlsUnwrapLan bool,
	certSha256 string,
) (net.Conn, error)

type EntitlementChecker interface {
	CheckOwnerSubscriptionOnly(ctx context.Context, ownerUID string) entitlement.Decision
}

type RouterLookup interface {
	GetByID(routerID string) (registry.RouterRecord, error)
}

type WatchTarget struct {
	DeviceID      string `json:"deviceId"`
	DeviceName    string `json:"deviceName"`
	DeviceIP      string `json:"deviceIp"`
	InterfaceName string `json:"interfaceName,omitempty"`
	ProbePort     int    `json:"probePort,omitempty"`
}

type RouterWatchConfig struct {
	RouterID            string        `json:"routerId"`
	OwnerUID            string        `json:"ownerUid"`
	Enabled             bool          `json:"enabled"`
	ROUsername          string        `json:"roUsername,omitempty"`
	EncryptedROPassword string        `json:"encryptedRoPassword,omitempty"`
	APIPort             int           `json:"apiPort"`
	Targets             []WatchTarget `json:"targets"`
	UpdatedAtEpochMs    int64         `json:"updatedAtEpochMs"`
}

type ConfigureInput struct {
	RouterID   string
	OwnerUID   string
	Enabled    bool
	ROUsername string
	ROPassword string
	APIPort    int
	Targets    []WatchTarget
}

type persistedState struct {
	Configs   map[string]RouterWatchConfig `json:"configs"`
	Baselines map[string]RollingBaseline   `json:"baselines"` // key: routerID + "|" + deviceID
}

type SchedulerDeps struct {
	StateFile        string
	Interval         time.Duration
	Cipher           *CredentialCipher
	Registry         RouterLookup
	Entitlement      EntitlementChecker
	WatchdogStore    firestore.WatchdogStore
	FCMPusher        fcm.Pusher
	DialTarget       DialTargetFunc
	HasActiveSession func(routerID string) bool
	Logger           *log.Logger
	Now              func() time.Time
}

// Scheduler runs the Pro Max 24/7 Cloud Watchdog loop across enabled paired routers.
// It guarantees:
// 1. Pro Max (ENTERPRISE) entitlement re-verification before probing.
// 2. Zero conflict with active owner WebSocket tunnels (skips router while owner is connected).
// 3. Strictly passive probing: Tier 1 TCP RTT/Jitter + optional Tier 2 read-only ROS API.
// 4. Encrypted-at-rest storage of `sam-watchdog-ro` credentials (AES-256-GCM).
type Scheduler struct {
	deps SchedulerDeps

	mu        sync.RWMutex
	configs   map[string]RouterWatchConfig
	baselines map[string]RollingBaseline
}

func NewScheduler(deps SchedulerDeps) (*Scheduler, error) {
	if deps.Interval <= 0 {
		deps.Interval = 3 * time.Minute
	}
	if deps.DialTarget == nil {
		deps.DialTarget = tunnel.DialTarget
	}
	if deps.Logger == nil {
		deps.Logger = log.Default()
	}
	if deps.Now == nil {
		deps.Now = time.Now
	}
	s := &Scheduler{
		deps:      deps,
		configs:   make(map[string]RouterWatchConfig),
		baselines: make(map[string]RollingBaseline),
	}
	if err := s.loadFromDisk(); err != nil {
		return nil, err
	}
	return s, nil
}

func (s *Scheduler) Configure(in ConfigureInput) (RouterWatchConfig, error) {
	cleanRouterID := strings.TrimSpace(in.RouterID)
	cleanOwner := strings.TrimSpace(in.OwnerUID)
	if cleanRouterID == "" || cleanOwner == "" {
		return RouterWatchConfig{}, errors.New("routerId and ownerUid are required")
	}
	if !in.Enabled {
		if err := s.Disable(cleanRouterID, cleanOwner); err != nil {
			return RouterWatchConfig{}, err
		}
		return RouterWatchConfig{RouterID: cleanRouterID, OwnerUID: cleanOwner, Enabled: false}, nil
	}

	roUser := strings.TrimSpace(in.ROUsername)
	roPass := in.ROPassword
	encryptedPass := ""

	if roUser != "" && roPass != "" {
		if s.deps.Cipher == nil {
			return RouterWatchConfig{}, ErrMasterKeyMissing
		}
		enc, err := s.deps.Cipher.Encrypt(roPass)
		if err != nil {
			return RouterWatchConfig{}, fmt.Errorf("encrypt read-only password: %w", err)
		}
		encryptedPass = enc
	}

	apiPort := in.APIPort
	if apiPort <= 0 || apiPort > 65535 {
		apiPort = 8728
	}

	cleanTargets := make([]WatchTarget, 0, len(in.Targets))
	seenIPs := make(map[string]struct{}, len(in.Targets))
	for _, t := range in.Targets {
		ip := strings.TrimSpace(t.DeviceIP)
		if ip == "" {
			continue
		}
		probePort := t.ProbePort
		if probePort < 0 || probePort > 65535 {
			probePort = 0
		}
		validatePort := probePort
		if validatePort == 0 {
			validatePort = 80
		}
		// Enforce RFC1918 LAN target safety via tunnel.ValidateTarget.
		if _, _, err := tunnel.ValidateTarget(ip, validatePort); err != nil {
			continue
		}
		if _, dup := seenIPs[ip]; dup {
			continue
		}
		seenIPs[ip] = struct{}{}
		devID := strings.TrimSpace(t.DeviceID)
		if devID == "" {
			devID = ip
		}
		cleanTargets = append(cleanTargets, WatchTarget{
			DeviceID:      devID,
			DeviceName:    strings.TrimSpace(t.DeviceName),
			DeviceIP:      ip,
			InterfaceName: strings.TrimSpace(t.InterfaceName),
			ProbePort:     probePort,
		})
		if len(cleanTargets) >= 32 {
			break
		}
	}

	s.mu.Lock()
	existing := s.configs[cleanRouterID]
	if existing.OwnerUID != "" && existing.OwnerUID != cleanOwner {
		s.mu.Unlock()
		return RouterWatchConfig{}, registry.ErrForbidden
	}
	// Preserve existing encrypted credentials if caller updated targets without rotating password.
	if encryptedPass == "" && existing.EncryptedROPassword != "" && (roUser == "" || roUser == existing.ROUsername) {
		encryptedPass = existing.EncryptedROPassword
		if roUser == "" {
			roUser = existing.ROUsername
		}
	}
	cfg := RouterWatchConfig{
		RouterID:            cleanRouterID,
		OwnerUID:            cleanOwner,
		Enabled:             true,
		ROUsername:          roUser,
		EncryptedROPassword: encryptedPass,
		APIPort:             apiPort,
		Targets:             cleanTargets,
		UpdatedAtEpochMs:    s.deps.Now().UnixMilli(),
	}
	s.configs[cleanRouterID] = cfg
	saveErr := s.saveToDiskLocked()
	s.mu.Unlock()
	if saveErr != nil {
		return RouterWatchConfig{}, saveErr
	}
	return cfg, nil
}

func (s *Scheduler) Disable(routerID, ownerUID string) error {
	cleanID := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	if cleanID == "" {
		return errors.New("routerId is required")
	}
	s.mu.Lock()
	if existing, ok := s.configs[cleanID]; ok {
		if cleanOwner != "" && existing.OwnerUID != cleanOwner {
			s.mu.Unlock()
			return registry.ErrForbidden
		}
		delete(s.configs, cleanID)
		prefix := cleanID + "|"
		for k := range s.baselines {
			if strings.HasPrefix(k, prefix) {
				delete(s.baselines, k)
			}
		}
		saveErr := s.saveToDiskLocked()
		s.mu.Unlock()
		return saveErr
	}
	s.mu.Unlock()
	return nil
}

func (s *Scheduler) GetConfig(routerID string) (RouterWatchConfig, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	cfg, ok := s.configs[strings.TrimSpace(routerID)]
	return cfg, ok
}

// Start runs the background periodic monitoring loop until ctx is canceled.
func (s *Scheduler) Start(ctx context.Context) {
	// Initial jittered delay (10..30s) so server boot stays light.
	initialWait := time.Duration(10+rand.Intn(20)) * time.Second
	select {
	case <-ctx.Done():
		return
	case <-time.After(initialWait):
	}

	for {
		s.RunOnce(ctx)
		// Add +/- 10% jitter around configured interval to spread load across routers.
		baseSec := int(s.deps.Interval.Seconds())
		if baseSec < 30 {
			baseSec = 30
		}
		jitterWindow := baseSec / 5
		if jitterWindow < 1 {
			jitterWindow = 1
		}
		nextWait := time.Duration(baseSec-(jitterWindow/2)+rand.Intn(jitterWindow)) * time.Second
		select {
		case <-ctx.Done():
			return
		case <-time.After(nextWait):
		}
	}
}

// RunOnce executes a single monitoring sweep across all enabled Pro Max routers.
func (s *Scheduler) RunOnce(ctx context.Context) {
	s.mu.RLock()
	snapshot := make([]RouterWatchConfig, 0, len(s.configs))
	for _, cfg := range s.configs {
		if cfg.Enabled {
			snapshot = append(snapshot, cfg)
		}
	}
	s.mu.RUnlock()

	sort.Slice(snapshot, func(i, j int) bool {
		return snapshot[i].RouterID < snapshot[j].RouterID
	})

	for _, cfg := range snapshot {
		if ctx.Err() != nil {
			return
		}
		s.checkRouter(ctx, cfg)
	}
}

func (s *Scheduler) checkRouter(ctx context.Context, cfg RouterWatchConfig) {
	// 1. Zero-conflict guard: skip router if owner/engineer currently has an active WebSocket tunnel.
	if s.deps.HasActiveSession != nil && s.deps.HasActiveSession(cfg.RouterID) {
		return
	}
	if s.deps.Registry == nil {
		return
	}
	rec, err := s.deps.Registry.GetByID(cfg.RouterID)
	if err != nil {
		return
	}

	// 2. Pro Max entitlement guard: re-verify owner's active ENTERPRISE subscription.
	if s.deps.Entitlement != nil {
		dec := s.deps.Entitlement.CheckOwnerSubscriptionOnly(ctx, rec.OwnerUID)
		if !dec.Allowed || !strings.EqualFold(strings.TrimSpace(dec.Tier), "ENTERPRISE") {
			return
		}
	}

	now := s.deps.Now()
	nowMs := now.UnixMilli()
	hourOfDay := now.UTC().Hour()
	routerCPUPercent := -1

	// 3. Tier 2 (Optional): Strictly read-only RouterOS API wireless telemetry.
	if cfg.ROUsername != "" && cfg.EncryptedROPassword != "" && s.deps.Cipher != nil {
		if roPass, decErr := s.deps.Cipher.Decrypt(cfg.EncryptedROPassword); decErr == nil && roPass != "" {
			dialCtx, cancel := context.WithTimeout(ctx, 6*time.Second)
			conn, dialErr := s.deps.DialTarget(dialCtx, rec, tunnel.RouterSelfHost, cfg.APIPort, false, "")
			cancel()
			if dialErr == nil {
				tele, rosErr := FetchPassiveRouterTelemetry(conn, cfg.ROUsername, roPass, 6*time.Second)
				_ = conn.Close()
				if rosErr == nil && tele != nil {
					routerCPUPercent = tele.RouterCPUPercent
					if routerCPUPercent > maxSafeRouterCPUPercent {
						return
					}
					for _, iface := range tele.Interfaces {
						clients := iface.ConnectedClients
						sample := TelemetrySample{
							DeviceID:         fmt.Sprintf("%s_%s", cfg.RouterID, iface.InterfaceName),
							DeviceName:       fmt.Sprintf("%s (%s)", rec.RouterName, iface.InterfaceName),
							DeviceIP:         rec.TunnelIP,
							NoiseFloorDbm:    iface.NoiseFloorDbm,
							CCQPercent:       iface.OverallCCQ,
							AvgClientSignal:  iface.AvgClientSignal,
							ConnectedClients: &clients,
							CapturedAtMs:     nowMs,
						}
						s.recordAndNotify(ctx, rec.OwnerUID, cfg.RouterID, sample, routerCPUPercent, hourOfDay)
					}
				}
			}
		}
	}

	// 4. Tier 1 (Always): Lightweight TCP Connect RTT & Jitter probing for registered wireless APs behind router.
	for _, target := range cfg.Targets {
		if ctx.Err() != nil {
			return
		}
		if s.deps.HasActiveSession != nil && s.deps.HasActiveSession(cfg.RouterID) {
			return
		}
		rtt, jitter, lossPct, ok := s.probeTargetTCP(ctx, rec, target.DeviceIP, target.ProbePort)
		if !ok {
			continue
		}
		sample := TelemetrySample{
			DeviceID:      target.DeviceID,
			DeviceName:    target.DeviceName,
			DeviceIP:      target.DeviceIP,
			RTTMs:         &rtt,
			JitterMs:      &jitter,
			PacketLossPct: &lossPct,
			CapturedAtMs:  nowMs,
		}
		s.recordAndNotify(ctx, rec.OwnerUID, cfg.RouterID, sample, routerCPUPercent, hourOfDay)
	}
}

func (s *Scheduler) probeTargetTCP(ctx context.Context, rec registry.RouterRecord, targetIP string, configuredPort int) (int, int, int, bool) {
	if configuredPort > 0 && configuredPort <= 65535 {
		return s.probeSinglePortTCP(ctx, rec, targetIP, configuredPort)
	}
	// Default fallback order when ProbePort is omitted: HTTP (80), then HTTPS (443).
	if rtt, jitter, lossPct, ok := s.probeSinglePortTCP(ctx, rec, targetIP, 80); ok {
		return rtt, jitter, lossPct, true
	}
	return s.probeSinglePortTCP(ctx, rec, targetIP, 443)
}

func (s *Scheduler) probeSinglePortTCP(ctx context.Context, rec registry.RouterRecord, targetIP string, probePort int) (int, int, int, bool) {
	const attempts = 4
	var samples []float64
	var failures int

	for i := 0; i < attempts; i++ {
		if ctx.Err() != nil {
			return 0, 0, 0, false
		}
		start := time.Now()
		dialCtx, cancel := context.WithTimeout(ctx, 2500*time.Millisecond)
		conn, err := s.deps.DialTarget(dialCtx, rec, targetIP, probePort, false, "")
		cancel()
		if err != nil {
			failures++
			continue
		}
		elapsed := float64(time.Since(start).Milliseconds())
		if elapsed < 1 {
			elapsed = 1
		}
		_ = conn.Close()
		samples = append(samples, elapsed)
	}

	if len(samples) == 0 {
		// All probes failed -> 100% loss (device offline is handled by outage watchdog; skip RF jitter noise).
		return 0, 0, 100, false
	}

	var sum float64
	for _, v := range samples {
		sum += v
	}
	mean := sum / float64(len(samples))

	var jitterSum float64
	for i := 1; i < len(samples); i++ {
		jitterSum += math.Abs(samples[i] - samples[i-1])
	}
	jitter := 0
	if len(samples) > 1 {
		jitter = int(math.Round(jitterSum / float64(len(samples)-1)))
	}
	lossPct := (failures * 100) / attempts
	return int(math.Round(mean)), jitter, lossPct, true
}

func (s *Scheduler) recordAndNotify(
	ctx context.Context,
	ownerUID string,
	routerID string,
	sample TelemetrySample,
	routerCPUPercent int,
	hourOfDay int,
) {
	bKey := routerID + "|" + sample.DeviceID

	s.mu.Lock()
	var existingPtr *RollingBaseline
	if ex, ok := s.baselines[bKey]; ok {
		copyEx := ex
		existingPtr = &copyEx
	}
	outcome := EvaluateSample(sample, existingPtr, routerCPUPercent, hourOfDay)
	if !outcome.SkippedGuard {
		s.baselines[bKey] = outcome.UpdatedBaseline
		_ = s.saveToDiskLocked()
	}
	s.mu.Unlock()

	if outcome.Transition == TransitionNone {
		return
	}

	notifType := "DEVICE_RF_DEGRADATION"
	if outcome.Transition == TransitionRecovered {
		notifType = "DEVICE_RF_RECOVERED"
	}
	notifID := fmt.Sprintf("cloud_rf_%s_%d", sanitizeNotifPart(sample.DeviceID), sample.CapturedAtMs)

	// 1. Persist notification in Firestore `users/{ownerUID}/notifications/{notifID}`
	if s.deps.WatchdogStore != nil {
		if err := s.deps.WatchdogStore.WriteUserNotification(ctx, ownerUID, firestore.NotificationDoc{
			ID:               notifID,
			RecipientUID:     ownerUID,
			SenderUID:        "cloud_watchdog",
			NetworkID:        ownerUID,
			Title:            outcome.NotificationTitle,
			Body:             outcome.NotificationBody,
			Type:             notifType,
			DeepLinkTarget:   fcm.DeepLinkSpectrumDevice,
			ReferenceID:      sample.DeviceID,
			IsRead:           false,
			CreatedAtEpochMs: sample.CapturedAtMs,
		}); err != nil {
			s.deps.Logger.Printf("warn: watchdog WriteUserNotification(%s): %v", ownerUID, err)
		}
	}

	// 2. Dispatch high-priority FCM HTTP v1 push to owner's registered Android tokens
	if s.deps.WatchdogStore != nil && s.deps.FCMPusher != nil {
		tokens, err := s.deps.WatchdogStore.ListUserFCMTokens(ctx, ownerUID)
		if err != nil {
			s.deps.Logger.Printf("warn: watchdog ListUserFCMTokens(%s): %v", ownerUID, err)
			return
		}
		for _, tok := range tokens {
			if pushErr := s.deps.FCMPusher.Send(ctx, fcm.PushMessage{
				NotificationID: notifID,
				Token:          tok,
				Type:           notifType,
				Title:          outcome.NotificationTitle,
				Body:           outcome.NotificationBody,
				DeepLinkTarget: fcm.DeepLinkSpectrumDevice,
				ReferenceID:    sample.DeviceID,
				ChannelID:      fcm.ChannelNetworkOutages,
			}); pushErr != nil {
				s.deps.Logger.Printf("warn: watchdog FCM push(%s): %v", ownerUID, pushErr)
				if fcm.IsUnregisteredTokenError(pushErr) {
					if delErr := s.deps.WatchdogStore.DeleteUserFCMToken(ctx, ownerUID, tok); delErr != nil {
						s.deps.Logger.Printf("warn: watchdog DeleteUserFCMToken(%s): %v", ownerUID, delErr)
					}
				}
			}
		}
	}
}

func (s *Scheduler) loadFromDisk() error {
	path := strings.TrimSpace(s.deps.StateFile)
	if path == "" {
		return nil
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return err
	}
	if len(strings.TrimSpace(string(raw))) == 0 {
		return nil
	}
	var st persistedState
	if err := json.Unmarshal(raw, &st); err != nil {
		return fmt.Errorf("parse watchdog state file: %w", err)
	}
	if st.Configs != nil {
		s.configs = st.Configs
	}
	if st.Baselines != nil {
		s.baselines = st.Baselines
	}
	return nil
}

func (s *Scheduler) saveToDiskLocked() error {
	path := strings.TrimSpace(s.deps.StateFile)
	if path == "" {
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o750); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(persistedState{
		Configs:   s.configs,
		Baselines: s.baselines,
	}, "", "  ")
	if err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func sanitizeNotifPart(raw string) string {
	var b strings.Builder
	for _, r := range raw {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') || r == '_' || r == '-' {
			b.WriteRune(r)
		}
		if b.Len() >= 32 {
			break
		}
	}
	if b.Len() == 0 {
		return "dev"
	}
	return b.String()
}

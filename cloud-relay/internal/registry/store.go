package registry

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"math/big"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	ProtocolWireGuard = "WIREGUARD"
	ProtocolSSTP      = "SSTP"
)

var (
	ErrRouterNotFound = errors.New("router not found")
	ErrForbidden      = errors.New("router does not belong to authenticated user")
	ErrInvalidRouter  = errors.New("invalid routerId (must match [A-Za-z0-9_-]{3,64})")
	validRouterIDRe   = regexp.MustCompile(`^[A-Za-z0-9_-]{3,64}$`)
)

func ValidateRouterID(routerID string) error {
	clean := strings.TrimSpace(routerID)
	if !validRouterIDRe.MatchString(clean) {
		return ErrInvalidRouter
	}
	return nil
}

const (
	MaxAuthorizedEngineers = 3
	supportPassAlphabet    = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
)

type SupportPass struct {
	HashSHA256       string `json:"hashSha256"`
	ExpiresAtEpochMs int64  `json:"expiresAtEpochMs"`
	CreatedAtEpochMs int64  `json:"createdAtEpochMs"`
	CreatedByUID     string `json:"createdByUid"`
}

type RouterRecord struct {
	RouterID                 string       `json:"routerId"`
	OwnerUID                 string       `json:"ownerUid"`
	RouterName               string       `json:"routerName"`
	Protocol                 string       `json:"protocol"`
	TunnelIP                 string       `json:"tunnelIp"`
	WGPublicKey              string       `json:"wgPublicKey,omitempty"`
	SSTPUsername             string       `json:"sstpUsername,omitempty"`
	SSTPSecret               string       `json:"sstpSecret,omitempty"`
	SocksPort                int          `json:"socksPort"`
	SocksUsername            string       `json:"socksUsername,omitempty"`
	SocksPassword            string       `json:"socksPassword,omitempty"`
	RouterTLSCertSHA256      string       `json:"routerTlsCertSha256,omitempty"`
	AuthorizedEngineerEmails []string     `json:"authorizedEngineerEmails,omitempty"`
	ActiveSupportPass        *SupportPass `json:"activeSupportPass,omitempty"`
	CreatedAtEpochMs         int64        `json:"createdAtEpochMs"`
	UpdatedAtEpochMs         int64        `json:"updatedAtEpochMs"`
}

type PairInput struct {
	RouterID            string
	OwnerUID            string
	RouterName          string
	Protocol            string
	WGPublicKey         string
	SocksPort           int
	RouterTLSCertSHA256 string
}

type PeerProvisioner interface {
	ApplyPeer(ctx context.Context, record RouterRecord) error
	RemovePeer(ctx context.Context, record RouterRecord) error
	SyncAll(ctx context.Context, records []RouterRecord) error
}

// LinuxPeerProvisioner configures live Linux WireGuard peers (`wg set`) and
// accel-ppp SSTP CHAP secrets for RouterOS v7 and v6 routers.
type LinuxPeerProvisioner struct {
	WGInterface         string
	EnableWGCLI         bool
	SSTPChapSecretsFile string
	mu                  sync.Mutex
}

func (p *LinuxPeerProvisioner) ApplyPeer(ctx context.Context, record RouterRecord) error {
	switch strings.ToUpper(record.Protocol) {
	case ProtocolWireGuard:
		if !p.EnableWGCLI || strings.TrimSpace(record.WGPublicKey) == "" {
			return nil
		}
		cmd := exec.CommandContext(
			ctx,
			"wg",
			"set", p.WGInterface,
			"peer", strings.TrimSpace(record.WGPublicKey),
			"allowed-ips", record.TunnelIP+"/32",
		)
		out, err := cmd.CombinedOutput()
		if err != nil {
			return fmt.Errorf("wg set peer failed: %w (%s)", err, strings.TrimSpace(string(out)))
		}
		return nil
	case ProtocolSSTP:
		// SSTP secrets file is rewritten atomically by SyncAll after Store persists.
		return nil
	default:
		return fmt.Errorf("unsupported tunnel protocol %q", record.Protocol)
	}
}

func (p *LinuxPeerProvisioner) RemovePeer(ctx context.Context, record RouterRecord) error {
	if strings.EqualFold(record.Protocol, ProtocolWireGuard) && p.EnableWGCLI && strings.TrimSpace(record.WGPublicKey) != "" {
		cmd := exec.CommandContext(
			ctx,
			"wg",
			"set", p.WGInterface,
			"peer", strings.TrimSpace(record.WGPublicKey),
			"remove",
		)
		out, err := cmd.CombinedOutput()
		if err != nil {
			return fmt.Errorf("wg remove peer failed: %w (%s)", err, strings.TrimSpace(string(out)))
		}
	}
	return nil
}

func (p *LinuxPeerProvisioner) SyncAll(ctx context.Context, records []RouterRecord) error {
	if p.EnableWGCLI {
		for _, r := range records {
			if strings.EqualFold(r.Protocol, ProtocolWireGuard) && strings.TrimSpace(r.WGPublicKey) != "" {
				if err := p.ApplyPeer(ctx, r); err != nil {
					return err
				}
			}
		}
	}
	if strings.TrimSpace(p.SSTPChapSecretsFile) != "" {
		if err := p.writeChapSecretsAtomic(records); err != nil {
			return err
		}
	}
	return nil
}

func (p *LinuxPeerProvisioner) writeChapSecretsAtomic(records []RouterRecord) error {
	p.mu.Lock()
	defer p.mu.Unlock()

	var sb strings.Builder
	sb.WriteString("# SamMikrotik accel-ppp SSTP chap-secrets (auto-managed)\n")
	sb.WriteString("# client\tserver\tsecret\tIP addresses\n")
	for _, r := range records {
		if !strings.EqualFold(r.Protocol, ProtocolSSTP) {
			continue
		}
		if r.SSTPUsername == "" || r.SSTPSecret == "" || r.TunnelIP == "" {
			continue
		}
		sb.WriteString(fmt.Sprintf("%s\t*\t%s\t%s\n", r.SSTPUsername, r.SSTPSecret, r.TunnelIP))
	}

	dir := filepath.Dir(p.SSTPChapSecretsFile)
	if err := os.MkdirAll(dir, 0o750); err != nil {
		return err
	}
	tmp := p.SSTPChapSecretsFile + ".tmp"
	if err := os.WriteFile(tmp, []byte(sb.String()), 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, p.SSTPChapSecretsFile)
}

type NoopProvisioner struct{}

func (NoopProvisioner) ApplyPeer(context.Context, RouterRecord) error  { return nil }
func (NoopProvisioner) RemovePeer(context.Context, RouterRecord) error { return nil }
func (NoopProvisioner) SyncAll(context.Context, []RouterRecord) error  { return nil }

// Store manages paired routers, deterministic tunnel IP allocation (100.96.x.y), and atomic disk persistence.
type Store struct {
	stateFile    string
	subnetPrefix string
	serverIP     string
	provisioner  PeerProvisioner

	mu         sync.RWMutex
	sstpSyncMu sync.Mutex
	inFlight   map[string]bool
	routers    map[string]RouterRecord
	usedIPs    map[string]string // tunnelIP -> routerID
}

func NewStore(stateFile, subnetPrefix, serverIP string, provisioner PeerProvisioner) (*Store, error) {
	if provisioner == nil {
		provisioner = NoopProvisioner{}
	}
	s := &Store{
		stateFile:    strings.TrimSpace(stateFile),
		subnetPrefix: strings.Trim(strings.TrimSpace(subnetPrefix), "."),
		serverIP:     strings.TrimSpace(serverIP),
		provisioner:  provisioner,
		inFlight:     make(map[string]bool),
		routers:      make(map[string]RouterRecord),
		usedIPs:      make(map[string]string),
	}
	if s.subnetPrefix == "" {
		s.subnetPrefix = "100.96"
	}
	if s.serverIP == "" {
		s.serverIP = s.subnetPrefix + ".0.1"
	}
	if s.stateFile != "" {
		if err := s.loadFromDisk(); err != nil {
			return nil, err
		}
	}
	return s, nil
}

func (s *Store) loadFromDisk() error {
	data, err := os.ReadFile(s.stateFile)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		return err
	}
	var list []RouterRecord
	if err := json.Unmarshal(data, &list); err != nil {
		return fmt.Errorf("parse state file %s: %w", s.stateFile, err)
	}
	for _, r := range list {
		s.routers[r.RouterID] = r
		if r.TunnelIP != "" {
			s.usedIPs[r.TunnelIP] = r.RouterID
		}
	}
	return nil
}

func (s *Store) saveToDiskLocked() error {
	if s.stateFile == "" {
		return nil
	}
	list := make([]RouterRecord, 0, len(s.routers))
	for _, r := range s.routers {
		list = append(list, r)
	}
	sort.Slice(list, func(i, j int) bool {
		return list[i].RouterID < list[j].RouterID
	})
	raw, err := json.MarshalIndent(list, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(s.stateFile), 0o750); err != nil {
		return err
	}
	tmp := s.stateFile + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.stateFile)
}

func (s *Store) SyncProvisioner(ctx context.Context) error {
	s.mu.RLock()
	list := make([]RouterRecord, 0, len(s.routers))
	for _, r := range s.routers {
		list = append(list, r)
	}
	s.mu.RUnlock()
	return s.provisioner.SyncAll(ctx, list)
}

func (s *Store) GetByID(routerID string) (RouterRecord, error) {
	s.mu.RLock()
	rec, ok := s.routers[strings.TrimSpace(routerID)]
	s.mu.RUnlock()
	if !ok {
		return RouterRecord{}, ErrRouterNotFound
	}
	return rec, nil
}

func (s *Store) GetAuthorized(routerID, ownerUID string) (RouterRecord, error) {
	rec, err := s.GetByID(routerID)
	if err != nil {
		return RouterRecord{}, err
	}
	if rec.OwnerUID != strings.TrimSpace(ownerUID) {
		return RouterRecord{}, ErrForbidden
	}
	return rec, nil
}

func (s *Store) SetAuthorizedEngineers(routerID, ownerUID string, rawEmails []string) ([]string, error) {
	cleanID := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	if err := ValidateRouterID(cleanID); err != nil {
		return nil, err
	}

	seen := make(map[string]struct{}, MaxAuthorizedEngineers)
	cleaned := make([]string, 0, len(rawEmails))
	for _, raw := range rawEmails {
		e := strings.ToLower(strings.TrimSpace(raw))
		if e == "" {
			continue
		}
		if !strings.Contains(e, "@") || strings.ContainsAny(e, " \t\r\n") || len(e) > 120 {
			return nil, fmt.Errorf("invalid engineer email: %q", raw)
		}
		if _, dup := seen[e]; dup {
			continue
		}
		seen[e] = struct{}{}
		cleaned = append(cleaned, e)
	}
	if len(cleaned) > MaxAuthorizedEngineers {
		return nil, fmt.Errorf("maximum %d authorized engineers allowed per router", MaxAuthorizedEngineers)
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	rec, ok := s.routers[cleanID]
	if !ok {
		return nil, ErrRouterNotFound
	}
	if rec.OwnerUID != cleanOwner {
		return nil, ErrForbidden
	}
	rec.AuthorizedEngineerEmails = cleaned
	rec.UpdatedAtEpochMs = time.Now().UnixMilli()
	s.routers[cleanID] = rec
	if err := s.saveToDiskLocked(); err != nil {
		return nil, err
	}
	return cleaned, nil
}

func (s *Store) SetSupportPass(routerID, ownerUID string, ttlHours int) (string, SupportPass, error) {
	if ttlHours != 1 && ttlHours != 6 && ttlHours != 24 {
		return "", SupportPass{}, errors.New("ttlHours must be 1, 6, or 24")
	}
	return s.SetSupportPassWithTTL(routerID, ownerUID, time.Duration(ttlHours)*time.Hour)
}

func (s *Store) SetSupportPassWithTTL(routerID, ownerUID string, ttl time.Duration) (string, SupportPass, error) {
	cleanID := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	if err := ValidateRouterID(cleanID); err != nil {
		return "", SupportPass{}, err
	}
	if ttl <= 0 {
		return "", SupportPass{}, errors.New("ttl must be positive")
	}

	code, err := GenerateSupportPassCode()
	if err != nil {
		return "", SupportPass{}, err
	}
	nowMs := time.Now().UnixMilli()
	pass := SupportPass{
		HashSHA256:       hashSupportPass(code),
		ExpiresAtEpochMs: nowMs + ttl.Milliseconds(),
		CreatedAtEpochMs: nowMs,
		CreatedByUID:     cleanOwner,
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	rec, ok := s.routers[cleanID]
	if !ok {
		return "", SupportPass{}, ErrRouterNotFound
	}
	if rec.OwnerUID != cleanOwner {
		return "", SupportPass{}, ErrForbidden
	}
	rec.ActiveSupportPass = &pass
	rec.UpdatedAtEpochMs = nowMs
	s.routers[cleanID] = rec
	if err := s.saveToDiskLocked(); err != nil {
		return "", SupportPass{}, err
	}
	return code, pass, nil
}

func (s *Store) RevokeSupportPass(routerID, ownerUID string) error {
	cleanID := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	if err := ValidateRouterID(cleanID); err != nil {
		return err
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	rec, ok := s.routers[cleanID]
	if !ok {
		return ErrRouterNotFound
	}
	if rec.OwnerUID != cleanOwner {
		return ErrForbidden
	}
	rec.ActiveSupportPass = nil
	rec.UpdatedAtEpochMs = time.Now().UnixMilli()
	s.routers[cleanID] = rec
	return s.saveToDiskLocked()
}

func VerifySupportPass(rec RouterRecord, candidateCode string, nowMs int64) bool {
	if rec.ActiveSupportPass == nil || rec.ActiveSupportPass.HashSHA256 == "" {
		return false
	}
	if rec.ActiveSupportPass.ExpiresAtEpochMs <= 0 || nowMs > rec.ActiveSupportPass.ExpiresAtEpochMs {
		return false
	}
	clean := normalizeSupportPass(candidateCode)
	if clean == "" {
		return false
	}
	candHash := hashSupportPass(clean)
	return subtle.ConstantTimeCompare([]byte(candHash), []byte(rec.ActiveSupportPass.HashSHA256)) == 1
}

func IsAuthorizedEngineer(rec RouterRecord, email string, emailVerified bool) bool {
	if !emailVerified {
		return false
	}
	clean := strings.ToLower(strings.TrimSpace(email))
	if clean == "" {
		return false
	}
	for _, allowed := range rec.AuthorizedEngineerEmails {
		if strings.EqualFold(strings.TrimSpace(allowed), clean) {
			return true
		}
	}
	return false
}

func GenerateSupportPassCode() (string, error) {
	alphaLen := big.NewInt(int64(len(supportPassAlphabet)))
	chars := make([]byte, 8)
	for i := range chars {
		n, err := rand.Int(rand.Reader, alphaLen)
		if err != nil {
			return "", fmt.Errorf("generate cryptographic support pass: %w", err)
		}
		chars[i] = supportPassAlphabet[n.Int64()]
	}
	return fmt.Sprintf("ENG-%s-%s", string(chars[:4]), string(chars[4:])), nil
}

func normalizeSupportPass(raw string) string {
	return strings.ToUpper(strings.TrimSpace(raw))
}

func hashSupportPass(code string) string {
	sum := sha256.Sum256([]byte(normalizeSupportPass(code)))
	return hex.EncodeToString(sum[:])
}

func (s *Store) PairRouter(ctx context.Context, input PairInput) (RouterRecord, error) {
	owner := strings.TrimSpace(input.OwnerUID)
	if owner == "" {
		return RouterRecord{}, errors.New("ownerUid is required")
	}
	proto := strings.ToUpper(strings.TrimSpace(input.Protocol))
	if proto == "" {
		proto = ProtocolWireGuard
	}
	if proto != ProtocolWireGuard && proto != ProtocolSSTP {
		return RouterRecord{}, fmt.Errorf("unsupported protocol %q (use WIREGUARD or SSTP)", proto)
	}
	if proto == ProtocolWireGuard && strings.TrimSpace(input.WGPublicKey) == "" {
		return RouterRecord{}, errors.New("wgPublicKey is required for WIREGUARD protocol")
	}

	routerID := strings.TrimSpace(input.RouterID)
	if routerID == "" {
		routerID = "rtr_" + randomHex(8)
	} else if err := ValidateRouterID(routerID); err != nil {
		return RouterRecord{}, err
	}

	nowMs := time.Now().UnixMilli()

	s.mu.Lock()
	if s.inFlight[routerID] {
		s.mu.Unlock()
		return RouterRecord{}, errors.New("router pairing already in progress")
	}
	existing, exists := s.routers[routerID]
	if exists && existing.OwnerUID != owner {
		s.mu.Unlock()
		return RouterRecord{}, ErrForbidden
	}
	s.inFlight[routerID] = true
	defer func() {
		s.mu.Lock()
		delete(s.inFlight, routerID)
		s.mu.Unlock()
	}()

	tunnelIP := existing.TunnelIP
	allocatedNewIP := false
	if tunnelIP == "" {
		allocated, err := s.allocateTunnelIPLocked(routerID)
		if err != nil {
			s.mu.Unlock()
			return RouterRecord{}, err
		}
		tunnelIP = allocated
		allocatedNewIP = true
	}

	socksPort := input.SocksPort
	if socksPort <= 0 || socksPort > 65535 {
		socksPort = 1080
	}
	socksUser := existing.SocksUsername
	if socksUser == "" {
		socksUser = "sam_" + randomHex(4)
	}
	socksPass := existing.SocksPassword
	if socksPass == "" {
		socksPass = randomHex(12)
	}

	sstpUser := ""
	sstpSecret := ""
	if proto == ProtocolSSTP {
		sstpUser = existing.SSTPUsername
		sstpSecret = existing.SSTPSecret
		if sstpUser == "" {
			sstpUser = "sam_" + sanitizeIdent(routerID)
		}
		if sstpSecret == "" {
			sstpSecret = randomHex(16)
		}
	}

	createdAt := existing.CreatedAtEpochMs
	if createdAt == 0 {
		createdAt = nowMs
	}

	rec := RouterRecord{
		RouterID:                 routerID,
		OwnerUID:                 owner,
		RouterName:               strings.TrimSpace(input.RouterName),
		Protocol:                 proto,
		TunnelIP:                 tunnelIP,
		WGPublicKey:              strings.TrimSpace(input.WGPublicKey),
		SSTPUsername:             sstpUser,
		SSTPSecret:               sstpSecret,
		SocksPort:                socksPort,
		SocksUsername:            socksUser,
		SocksPassword:            socksPass,
		RouterTLSCertSHA256:      strings.TrimSpace(input.RouterTLSCertSHA256),
		AuthorizedEngineerEmails: append([]string(nil), existing.AuthorizedEngineerEmails...),
		ActiveSupportPass:        existing.ActiveSupportPass,
		CreatedAtEpochMs:         createdAt,
		UpdatedAtEpochMs:         nowMs,
	}
	s.mu.Unlock()

	provCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()

	if err := s.provisioner.ApplyPeer(provCtx, rec); err != nil {
		if allocatedNewIP {
			s.mu.Lock()
			if s.usedIPs[tunnelIP] == routerID {
				delete(s.usedIPs, tunnelIP)
			}
			s.mu.Unlock()
		}
		return RouterRecord{}, err
	}
	if exists && existing.Protocol == ProtocolWireGuard && existing.WGPublicKey != "" &&
		(rec.Protocol != ProtocolWireGuard || rec.WGPublicKey != existing.WGPublicKey) {
		_ = s.provisioner.RemovePeer(provCtx, existing)
	}

	s.mu.Lock()
	if cur, already := s.routers[routerID]; already {
		if cur.OwnerUID != owner {
			if allocatedNewIP && s.usedIPs[tunnelIP] == routerID {
				delete(s.usedIPs, tunnelIP)
			}
			s.mu.Unlock()
			_ = s.provisioner.RemovePeer(provCtx, rec)
			return RouterRecord{}, ErrForbidden
		}
		// Re-read latest engineer allowlist and active support pass under lock
		// so concurrent revocations/updates are never overwritten by re-pairing.
		rec.AuthorizedEngineerEmails = append([]string(nil), cur.AuthorizedEngineerEmails...)
		rec.ActiveSupportPass = cur.ActiveSupportPass
	}
	s.routers[routerID] = rec
	s.usedIPs[tunnelIP] = routerID
	saveErr := s.saveToDiskLocked()
	s.mu.Unlock()

	if saveErr != nil {
		return RouterRecord{}, saveErr
	}
	if proto == ProtocolSSTP || (exists && existing.Protocol == ProtocolSSTP && rec.Protocol != ProtocolSSTP) {
		if err := s.syncSSTPChapSecretsSerialized(provCtx); err != nil {
			return RouterRecord{}, err
		}
	}
	return rec, nil
}

func (s *Store) syncSSTPChapSecretsSerialized(ctx context.Context) error {
	s.sstpSyncMu.Lock()
	defer s.sstpSyncMu.Unlock()

	s.mu.RLock()
	snapshot := make([]RouterRecord, 0, len(s.routers))
	for _, item := range s.routers {
		snapshot = append(snapshot, item)
	}
	s.mu.RUnlock()

	return s.provisioner.SyncAll(ctx, snapshot)
}

func (s *Store) UnpairRouter(ctx context.Context, routerID, ownerUID string) error {
	cleanID := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	if err := ValidateRouterID(cleanID); err != nil {
		return err
	}

	s.mu.Lock()
	if s.inFlight[cleanID] {
		s.mu.Unlock()
		return errors.New("router operation already in progress")
	}
	rec, ok := s.routers[cleanID]
	if !ok {
		s.mu.Unlock()
		return ErrRouterNotFound
	}
	if rec.OwnerUID != cleanOwner {
		s.mu.Unlock()
		return ErrForbidden
	}
	s.inFlight[cleanID] = true
	s.mu.Unlock()

	defer func() {
		s.mu.Lock()
		delete(s.inFlight, cleanID)
		s.mu.Unlock()
	}()

	provCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()

	if err := s.provisioner.RemovePeer(provCtx, rec); err != nil {
		return err
	}

	s.mu.Lock()
	cur, stillExists := s.routers[cleanID]
	if !stillExists {
		s.mu.Unlock()
		return ErrRouterNotFound
	}
	if cur.OwnerUID != cleanOwner {
		s.mu.Unlock()
		return ErrForbidden
	}
	delete(s.routers, cleanID)
	delete(s.usedIPs, cur.TunnelIP)
	saveErr := s.saveToDiskLocked()
	s.mu.Unlock()

	if saveErr != nil {
		return saveErr
	}
	if cur.Protocol == ProtocolSSTP {
		_ = s.syncSSTPChapSecretsSerialized(provCtx)
	}
	return nil
}

func (s *Store) allocateTunnelIPLocked(routerID string) (string, error) {
	for third := 0; third <= 255; third++ {
		startFourth := 2
		if third == 0 {
			startFourth = 10 // reserve .0.1 - .0.9 for gateway/infra
		}
		for fourth := startFourth; fourth <= 254; fourth++ {
			candidate := fmt.Sprintf("%s.%d.%d", s.subnetPrefix, third, fourth)
			if candidate == s.serverIP || net.ParseIP(candidate) == nil {
				continue
			}
			if _, taken := s.usedIPs[candidate]; !taken {
				s.usedIPs[candidate] = routerID
				return candidate, nil
			}
		}
	}
	return "", errors.New("tunnel IP pool exhausted")
}

func (s *Store) Count() int {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return len(s.routers)
}

func (s *Store) ListAll() []RouterRecord {
	s.mu.RLock()
	list := make([]RouterRecord, 0, len(s.routers))
	for _, r := range s.routers {
		list = append(list, r)
	}
	s.mu.RUnlock()
	sort.Slice(list, func(i, j int) bool {
		return list[i].RouterID < list[j].RouterID
	})
	return list
}

func randomHex(numBytes int) string {
	b := make([]byte, numBytes)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func sanitizeIdent(raw string) string {
	var b strings.Builder
	for _, r := range raw {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') {
			b.WriteRune(r)
		}
		if b.Len() >= 16 {
			break
		}
	}
	if b.Len() == 0 {
		return "router"
	}
	return b.String()
}

package winbox

import (
	"context"
	"crypto/rand"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"sort"
	"strings"
	"sync"
	"time"
)

const (
	WinboxTargetPort = 8291
	MaxConcurrentTCP = 3
	DefaultIdleTime  = 15 * time.Minute
)

var (
	ErrNoPortAvailable = errors.New("no winbox bridge port available")
	ErrInvalidTarget   = errors.New("invalid tunnel ip for winbox bridge")
	ErrInvalidTTL      = errors.New("winbox session ttlMinutes must be between 15 and 180")
)

// DialFunc dials the router's WinBox port (always targetIP:8291).
type DialFunc func(ctx context.Context, addr string) (net.Conn, error)

// Session describes an active temporary laptop WinBox bridge session.
type Session struct {
	RouterID            string `json:"routerId"`
	OwnerUID            string `json:"ownerUid"`
	PublicHost          string `json:"publicHost"`
	Port                int    `json:"port"`
	WinboxAddress       string `json:"winboxAddress"`
	TargetIP            string `json:"targetIp"`
	LockedClientIP      string `json:"lockedClientIp,omitempty"`
	FirstIPLockEnabled  bool   `json:"firstIpLockEnabled"`
	ActiveClientConns   int    `json:"activeClientConns"`
	MaxConcurrentConns  int    `json:"maxConcurrentConns"`
	LastActivityEpochMs int64  `json:"lastActivityEpochMs"`
	ExpiresAtEpochMs    int64  `json:"expiresAtEpochMs"`
}

type activeSession struct {
	mu           sync.Mutex
	info         Session
	listener     net.Listener
	timer        *time.Timer
	cancel       context.CancelFunc
	clientConns  map[net.Conn]struct{}
	targetConns  map[net.Conn]struct{}
	closed       bool
	lastActivity time.Time
}

// Manager owns temporary, TTL-bounded, First-IP-locked TCP listeners forwarding strictly to tunnelIP:8291.
type Manager struct {
	publicHost  string
	portMin     int
	portMax     int
	idleTimeout time.Duration
	dial        DialFunc
	now         func() time.Time

	mu       sync.Mutex
	sessions map[string]*activeSession
	usedPort map[int]string
}

func NewManager(publicHost string, portMin, portMax int, dial DialFunc) *Manager {
	if strings.TrimSpace(publicHost) == "" {
		publicHost = "winbox.samtecai.com"
	}
	if portMin <= 0 {
		portMin = 30000
	}
	if portMax < portMin {
		portMax = 39999
	}
	if dial == nil {
		d := &net.Dialer{Timeout: 8 * time.Second}
		dial = func(ctx context.Context, addr string) (net.Conn, error) {
			return d.DialContext(ctx, "tcp", addr)
		}
	}
	return &Manager{
		publicHost:  strings.TrimSpace(publicHost),
		portMin:     portMin,
		portMax:     portMax,
		idleTimeout: DefaultIdleTime,
		dial:        dial,
		now:         time.Now,
		sessions:    make(map[string]*activeSession),
		usedPort:    make(map[int]string),
	}
}

func (m *Manager) OpenSession(routerID, ownerUID, tunnelIP string, ttlMinutes int) (Session, error) {
	if ttlMinutes < 15 || ttlMinutes > 180 {
		return Session{}, ErrInvalidTTL
	}
	return m.openSessionWithDuration(routerID, ownerUID, tunnelIP, time.Duration(ttlMinutes)*time.Minute)
}

func (m *Manager) openSessionWithDuration(routerID, ownerUID, tunnelIP string, ttl time.Duration) (Session, error) {
	cleanRouter := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	cleanIP := strings.TrimSpace(tunnelIP)
	if cleanRouter == "" || net.ParseIP(cleanIP) == nil {
		return Session{}, ErrInvalidTarget
	}
	if ttl <= 0 {
		return Session{}, ErrInvalidTTL
	}

	m.mu.Lock()
	prev := m.sessions[cleanRouter]

	var ln net.Listener
	chosenPort := 0
	portRange := m.portMax - m.portMin + 1
	startOffset := 0
	if portRange > 1 {
		if n, err := rand.Int(rand.Reader, big.NewInt(int64(portRange))); err == nil {
			startOffset = int(n.Int64())
		}
	}
	for i := 0; i < portRange; i++ {
		p := m.portMin + ((startOffset + i) % portRange)
		if _, taken := m.usedPort[p]; taken {
			continue
		}
		l, err := net.Listen("tcp", fmt.Sprintf("0.0.0.0:%d", p))
		if err != nil {
			continue
		}
		ln = l
		chosenPort = p
		m.usedPort[p] = cleanRouter
		break
	}
	if ln == nil {
		m.mu.Unlock()
		return Session{}, ErrNoPortAvailable
	}

	now := m.now()
	expiresAt := now.Add(ttl)
	ctx, cancel := context.WithCancel(context.Background())
	sess := &activeSession{
		info: Session{
			RouterID:            cleanRouter,
			OwnerUID:            cleanOwner,
			PublicHost:          m.publicHost,
			Port:                chosenPort,
			WinboxAddress:       fmt.Sprintf("%s:%d", m.publicHost, chosenPort),
			TargetIP:            cleanIP,
			FirstIPLockEnabled:  true,
			MaxConcurrentConns:  MaxConcurrentTCP,
			LastActivityEpochMs: now.UnixMilli(),
			ExpiresAtEpochMs:    expiresAt.UnixMilli(),
		},
		listener:     ln,
		cancel:       cancel,
		clientConns:  make(map[net.Conn]struct{}),
		targetConns:  make(map[net.Conn]struct{}),
		lastActivity: now,
	}
	sess.timer = time.AfterFunc(ttl, func() {
		m.closeSessionIfMatch(cleanRouter, sess)
	})
	if prev != nil {
		delete(m.usedPort, prev.info.Port)
	}
	m.sessions[cleanRouter] = sess
	// Copy info before starting acceptLoop so LockedClientIP mutation cannot race with return.
	retInfo := sess.info
	m.mu.Unlock()

	if prev != nil {
		prev.closeAll()
	}

	go m.acceptLoop(ctx, sess)
	go m.idleWatchLoop(ctx, sess, cleanRouter)

	return retInfo, nil
}

func (s *activeSession) snapshotLocked() Session {
	info := s.info
	info.ActiveClientConns = len(s.clientConns)
	info.MaxConcurrentConns = MaxConcurrentTCP
	info.LastActivityEpochMs = s.lastActivity.UnixMilli()
	return info
}

func (m *Manager) GetSession(routerID string) (Session, bool) {
	m.mu.Lock()
	sess, ok := m.sessions[strings.TrimSpace(routerID)]
	m.mu.Unlock()
	if !ok {
		return Session{}, false
	}
	sess.mu.Lock()
	defer sess.mu.Unlock()
	if sess.closed {
		return Session{}, false
	}
	return sess.snapshotLocked(), true
}

func (m *Manager) ListSessions() []Session {
	m.mu.Lock()
	list := make([]*activeSession, 0, len(m.sessions))
	for _, sess := range m.sessions {
		list = append(list, sess)
	}
	m.mu.Unlock()

	out := make([]Session, 0, len(list))
	for _, sess := range list {
		sess.mu.Lock()
		if !sess.closed {
			out = append(out, sess.snapshotLocked())
		}
		sess.mu.Unlock()
	}
	sort.Slice(out, func(i, j int) bool {
		return out[i].RouterID < out[j].RouterID
	})
	return out
}

// ResetLock clears the bound First-IP Lock, re-enables lock enforcement, and drops
// existing client/target TCP connections while keeping the listener open on the same port.
func (m *Manager) ResetLock(routerID string) (Session, bool) {
	m.mu.Lock()
	sess, ok := m.sessions[strings.TrimSpace(routerID)]
	m.mu.Unlock()
	if !ok {
		return Session{}, false
	}

	sess.mu.Lock()
	if sess.closed {
		sess.mu.Unlock()
		return Session{}, false
	}
	sess.info.LockedClientIP = ""
	sess.info.FirstIPLockEnabled = true
	sess.lastActivity = m.now()

	conns := make([]net.Conn, 0, len(sess.clientConns)+len(sess.targetConns))
	for c := range sess.clientConns {
		conns = append(conns, c)
	}
	for c := range sess.targetConns {
		conns = append(conns, c)
	}
	sess.clientConns = make(map[net.Conn]struct{})
	sess.targetConns = make(map[net.Conn]struct{})
	snap := sess.snapshotLocked()
	sess.mu.Unlock()

	for _, c := range conns {
		_ = c.Close()
	}
	return snap, true
}

// SetLockEnabled toggles First-IP Lock enforcement on an active bridge session.
// Disabling the lock clears any currently locked IP; re-enabling arms it for the next connection.
func (m *Manager) SetLockEnabled(routerID string, enabled bool) (Session, bool) {
	m.mu.Lock()
	sess, ok := m.sessions[strings.TrimSpace(routerID)]
	m.mu.Unlock()
	if !ok {
		return Session{}, false
	}

	sess.mu.Lock()
	defer sess.mu.Unlock()
	if sess.closed {
		return Session{}, false
	}
	sess.info.FirstIPLockEnabled = enabled
	if !enabled {
		sess.info.LockedClientIP = ""
	}
	sess.lastActivity = m.now()
	return sess.snapshotLocked(), true
}

func (m *Manager) CloseSession(routerID string) bool {
	clean := strings.TrimSpace(routerID)
	m.mu.Lock()
	sess, ok := m.sessions[clean]
	if ok {
		delete(m.sessions, clean)
		delete(m.usedPort, sess.info.Port)
	}
	m.mu.Unlock()
	if !ok {
		return false
	}
	sess.closeAll()
	return true
}

func (m *Manager) closeSessionIfMatch(routerID string, target *activeSession) bool {
	clean := strings.TrimSpace(routerID)
	m.mu.Lock()
	sess, ok := m.sessions[clean]
	if !ok || sess != target {
		m.mu.Unlock()
		return false
	}
	delete(m.sessions, clean)
	delete(m.usedPort, sess.info.Port)
	m.mu.Unlock()
	sess.closeAll()
	return true
}

func (m *Manager) CloseAll() {
	m.mu.Lock()
	list := make([]*activeSession, 0, len(m.sessions))
	for id, sess := range m.sessions {
		list = append(list, sess)
		delete(m.sessions, id)
		delete(m.usedPort, sess.info.Port)
	}
	m.mu.Unlock()

	for _, sess := range list {
		sess.closeAll()
	}
}

func (s *activeSession) closeAll() {
	s.mu.Lock()
	if s.closed {
		s.mu.Unlock()
		return
	}
	s.closed = true
	if s.timer != nil {
		s.timer.Stop()
	}
	s.cancel()
	ln := s.listener
	conns := make([]net.Conn, 0, len(s.clientConns)+len(s.targetConns))
	for c := range s.clientConns {
		conns = append(conns, c)
	}
	for c := range s.targetConns {
		conns = append(conns, c)
	}
	s.clientConns = make(map[net.Conn]struct{})
	s.targetConns = make(map[net.Conn]struct{})
	s.mu.Unlock()

	if ln != nil {
		_ = ln.Close()
	}
	for _, c := range conns {
		_ = c.Close()
	}
}

func (m *Manager) idleWatchLoop(ctx context.Context, sess *activeSession, routerID string) {
	interval := m.idleTimeout / 4
	if interval <= 0 {
		interval = time.Second
	}
	if interval > 30*time.Second {
		interval = 30 * time.Second
	}
	ticker := time.NewTicker(interval)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			sess.mu.Lock()
			closed := sess.closed
			idle := len(sess.clientConns) == 0 && m.now().Sub(sess.lastActivity) >= m.idleTimeout
			sess.mu.Unlock()
			if closed {
				return
			}
			if idle {
				m.closeSessionIfMatch(routerID, sess)
				return
			}
		}
	}
}

func (m *Manager) acceptLoop(ctx context.Context, sess *activeSession) {
	for {
		clientConn, err := sess.listener.Accept()
		if err != nil {
			if ctx.Err() != nil {
				return
			}
			sess.mu.Lock()
			isClosed := sess.closed
			sess.mu.Unlock()
			if isClosed {
				return
			}
			continue
		}

		clientIP := extractIP(clientConn.RemoteAddr())
		sess.mu.Lock()
		if sess.closed {
			sess.mu.Unlock()
			_ = clientConn.Close()
			return
		}
		// First-IP Lock: bind session strictly to the first source IP that connects when enabled.
		if sess.info.FirstIPLockEnabled {
			if sess.info.LockedClientIP == "" {
				sess.info.LockedClientIP = clientIP
			} else if clientIP != sess.info.LockedClientIP {
				sess.mu.Unlock()
				_ = clientConn.Close()
				continue
			}
		}
		if len(sess.clientConns) >= MaxConcurrentTCP {
			sess.mu.Unlock()
			_ = clientConn.Close()
			continue
		}
		sess.clientConns[clientConn] = struct{}{}
		sess.lastActivity = m.now()
		sess.mu.Unlock()

		go m.handleClientConn(ctx, sess, clientConn)
	}
}

func (m *Manager) handleClientConn(ctx context.Context, sess *activeSession, clientConn net.Conn) {
	targetAddr := net.JoinHostPort(sess.info.TargetIP, fmt.Sprintf("%d", WinboxTargetPort))
	dialCtx, cancel := context.WithTimeout(ctx, 8*time.Second)
	targetConn, err := m.dial(dialCtx, targetAddr)
	cancel()
	if err != nil {
		sess.mu.Lock()
		delete(sess.clientConns, clientConn)
		sess.lastActivity = m.now()
		sess.mu.Unlock()
		_ = clientConn.Close()
		return
	}

	sess.mu.Lock()
	if sess.closed {
		delete(sess.clientConns, clientConn)
		sess.mu.Unlock()
		_ = clientConn.Close()
		_ = targetConn.Close()
		return
	}
	sess.targetConns[targetConn] = struct{}{}
	sess.lastActivity = m.now()
	sess.mu.Unlock()

	defer func() {
		sess.mu.Lock()
		delete(sess.clientConns, clientConn)
		delete(sess.targetConns, targetConn)
		sess.lastActivity = m.now()
		sess.mu.Unlock()
		_ = clientConn.Close()
		_ = targetConn.Close()
	}()

	done := make(chan struct{}, 2)
	go func() {
		m.copyWithIdleDeadline(targetConn, clientConn, sess)
		done <- struct{}{}
	}()
	go func() {
		m.copyWithIdleDeadline(clientConn, targetConn, sess)
		done <- struct{}{}
	}()

	select {
	case <-done:
	case <-ctx.Done():
	}
}

func (m *Manager) copyWithIdleDeadline(dst, src net.Conn, sess *activeSession) {
	buf := make([]byte, 32*1024)
	for {
		if m.idleTimeout > 0 {
			_ = src.SetReadDeadline(m.now().Add(m.idleTimeout))
		}
		n, readErr := src.Read(buf)
		if n > 0 {
			if m.idleTimeout > 0 {
				_ = dst.SetWriteDeadline(m.now().Add(m.idleTimeout))
			}
			if _, writeErr := dst.Write(buf[:n]); writeErr != nil {
				return
			}
			sess.mu.Lock()
			sess.lastActivity = m.now()
			sess.mu.Unlock()
		}
		if readErr != nil {
			if errors.Is(readErr, io.EOF) {
				return
			}
			return
		}
	}
}

func extractIP(addr net.Addr) string {
	if addr == nil {
		return ""
	}
	if tcp, ok := addr.(*net.TCPAddr); ok && tcp.IP != nil {
		return tcp.IP.String()
	}
	host, _, err := net.SplitHostPort(addr.String())
	if err == nil {
		return host
	}
	return addr.String()
}

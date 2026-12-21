package winbox

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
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
	RouterID         string `json:"routerId"`
	OwnerUID         string `json:"ownerUid"`
	PublicHost       string `json:"publicHost"`
	Port             int    `json:"port"`
	WinboxAddress    string `json:"winboxAddress"`
	TargetIP         string `json:"targetIp"`
	LockedClientIP   string `json:"lockedClientIp,omitempty"`
	ExpiresAtEpochMs int64  `json:"expiresAtEpochMs"`
}

type activeSession struct {
	mu           sync.Mutex
	info         Session
	listener     net.Listener
	timer        *time.Timer
	cancel       context.CancelFunc
	conns        map[net.Conn]struct{}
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
		dial = d.DialContext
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
	cleanRouter := strings.TrimSpace(routerID)
	cleanOwner := strings.TrimSpace(ownerUID)
	cleanIP := strings.TrimSpace(tunnelIP)
	if cleanRouter == "" || net.ParseIP(cleanIP) == nil {
		return Session{}, ErrInvalidTarget
	}
	if ttlMinutes < 15 || ttlMinutes > 180 {
		return Session{}, ErrInvalidTTL
	}

	// Only one active WinBox session per router at a time.
	m.CloseSession(cleanRouter)

	m.mu.Lock()
	var ln net.Listener
	chosenPort := 0
	for p := m.portMin; p <= m.portMax; p++ {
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
	expiresAt := now.Add(time.Duration(ttlMinutes) * time.Minute)
	ctx, cancel := context.WithCancel(context.Background())
	sess := &activeSession{
		info: Session{
			RouterID:         cleanRouter,
			OwnerUID:         cleanOwner,
			PublicHost:       m.publicHost,
			Port:             chosenPort,
			WinboxAddress:    fmt.Sprintf("%s:%d", m.publicHost, chosenPort),
			TargetIP:         cleanIP,
			ExpiresAtEpochMs: expiresAt.UnixMilli(),
		},
		listener:     ln,
		cancel:       cancel,
		conns:        make(map[net.Conn]struct{}),
		lastActivity: now,
	}
	sess.timer = time.AfterFunc(time.Duration(ttlMinutes)*time.Minute, func() {
		m.CloseSession(cleanRouter)
	})
	m.sessions[cleanRouter] = sess
	m.mu.Unlock()

	go m.acceptLoop(ctx, sess)
	go m.idleWatchLoop(ctx, sess, cleanRouter)

	return sess.info, nil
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
	return sess.info, true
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
	conns := make([]net.Conn, 0, len(s.conns))
	for c := range s.conns {
		conns = append(conns, c)
	}
	s.conns = make(map[net.Conn]struct{})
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
			idle := len(sess.conns) == 0 && m.now().Sub(sess.lastActivity) >= m.idleTimeout
			sess.mu.Unlock()
			if closed {
				return
			}
			if idle {
				m.CloseSession(routerID)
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
		// First-IP Lock: bind session strictly to the first source IP that connects.
		if sess.info.LockedClientIP == "" {
			sess.info.LockedClientIP = clientIP
		} else if clientIP != sess.info.LockedClientIP {
			sess.mu.Unlock()
			_ = clientConn.Close()
			continue
		}
		if len(sess.conns) >= MaxConcurrentTCP {
			sess.mu.Unlock()
			_ = clientConn.Close()
			continue
		}
		sess.conns[clientConn] = struct{}{}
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
		delete(sess.conns, clientConn)
		sess.lastActivity = m.now()
		sess.mu.Unlock()
		_ = clientConn.Close()
		return
	}

	sess.mu.Lock()
	if sess.closed {
		delete(sess.conns, clientConn)
		sess.mu.Unlock()
		_ = clientConn.Close()
		_ = targetConn.Close()
		return
	}
	sess.conns[targetConn] = struct{}{}
	sess.lastActivity = m.now()
	sess.mu.Unlock()

	defer func() {
		sess.mu.Lock()
		delete(sess.conns, clientConn)
		delete(sess.conns, targetConn)
		sess.lastActivity = m.now()
		sess.mu.Unlock()
		_ = clientConn.Close()
		_ = targetConn.Close()
	}()

	done := make(chan struct{}, 2)
	go func() {
		_, _ = io.Copy(targetConn, clientConn)
		done <- struct{}{}
	}()
	go func() {
		_, _ = io.Copy(clientConn, targetConn)
		done <- struct{}{}
	}()

	select {
	case <-done:
	case <-ctx.Done():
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

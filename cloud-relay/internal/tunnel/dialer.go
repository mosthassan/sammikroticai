package tunnel

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"

	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/ws"
)

const (
	socksVersion4    = 0x04
	socksVersion5    = 0x05
	socksAuthNone    = 0x00
	socksAuthUserPwd = 0x02
	socksCmdConnect  = 0x01
	socksAtypIPv4    = 0x01
)

// DialTarget opens a connection through the paired router's VPN tunnel to either the
// router itself (ROUTER_SELF) or any RFC1918 LAN target behind it via MikroTik's
// tunnel-locked /ip/socks (SOCKS5) server.
//
// When tlsUnwrapLan is true or certSha256 is non-empty, performs the TLS handshake
// inside the tunnel (pinning SHA-256 when certSha256 is supplied, or unwrapping
// self-signed LAN AP HTTPS ports such as Ubiquiti airOS 8 :443).
func DialTarget(
	ctx context.Context,
	router registry.RouterRecord,
	targetHost string,
	targetPort int,
	tlsUnwrapLan bool,
	certSha256 string,
) (net.Conn, error) {
	normHost, isSelf, err := ValidateTarget(targetHost, targetPort)
	if err != nil {
		return nil, err
	}

	dialer := &net.Dialer{Timeout: 8 * time.Second}
	var conn net.Conn

	if isSelf {
		addr := net.JoinHostPort(router.TunnelIP, strconv.Itoa(targetPort))
		conn, err = dialer.DialContext(ctx, "tcp", addr)
		if err != nil {
			return nil, fmt.Errorf("dial router %s: %w", addr, err)
		}
	} else {
		socksPort := router.SocksPort
		if socksPort <= 0 {
			socksPort = 1080
		}
		socksAddr := net.JoinHostPort(router.TunnelIP, strconv.Itoa(socksPort))
		conn, err = DialSOCKS5(ctx, socksAddr, normHost, targetPort, router.SocksUsername, router.SocksPassword)
		if err != nil {
			// RouterOS v6 `/ip/socks` only implements SOCKS4; fall back when SOCKS5 negotiation fails.
			s4Conn, s4Err := DialSOCKS4(ctx, socksAddr, normHost, targetPort, router.SocksUsername)
			if s4Err == nil {
				conn = s4Conn
				err = nil
			} else {
				return nil, fmt.Errorf("dial behind-router target %s:%d via socks %s: socks5=%w; socks4=%v", normHost, targetPort, socksAddr, err, s4Err)
			}
		}
	}

	effectivePin := ""
	if isSelf && targetPort == 8729 {
		effectivePin = strings.TrimSpace(certSha256)
		if effectivePin == "" {
			effectivePin = strings.TrimSpace(router.RouterTLSCertSHA256)
		}
	}

	if tlsUnwrapLan || effectivePin != "" {
		tlsConn, tlsErr := wrapLANConnectionWithTLS(ctx, conn, normHost, effectivePin)
		if tlsErr != nil {
			_ = conn.Close()
			return nil, tlsErr
		}
		return tlsConn, nil
	}

	return conn, nil
}

// DialSOCKS5 performs an RFC 1928 SOCKS5 CONNECT handshake to reach an RFC1918 IPv4
// host through MikroTik `/ip/socks` without requiring host routing table entries per customer LAN.
func DialSOCKS5(
	ctx context.Context,
	proxyAddr string,
	targetIPv4 string,
	targetPort int,
	username string,
	password string,
) (net.Conn, error) {
	ip := net.ParseIP(strings.TrimSpace(targetIPv4)).To4()
	if ip == nil {
		return nil, errors.New("SOCKS5 target must be IPv4")
	}

	d := &net.Dialer{Timeout: 8 * time.Second}
	conn, err := d.DialContext(ctx, "tcp", proxyAddr)
	if err != nil {
		return nil, err
	}

	success := false
	defer func() {
		if !success {
			_ = conn.Close()
		}
	}()

	_ = conn.SetDeadline(time.Now().Add(10 * time.Second))

	hasCreds := username != "" || password != ""
	var methods []byte
	if hasCreds {
		methods = []byte{socksVersion5, 2, socksAuthNone, socksAuthUserPwd}
	} else {
		methods = []byte{socksVersion5, 1, socksAuthNone}
	}
	if _, err := conn.Write(methods); err != nil {
		return nil, err
	}

	var methodResp [2]byte
	if _, err := io.ReadFull(conn, methodResp[:]); err != nil {
		return nil, err
	}
	if methodResp[0] != socksVersion5 {
		return nil, fmt.Errorf("unexpected SOCKS version %d", methodResp[0])
	}

	switch methodResp[1] {
	case socksAuthNone:
		// OK
	case socksAuthUserPwd:
		if len(username) > 255 || len(password) > 255 {
			return nil, errors.New("SOCKS5 credentials exceed 255 bytes")
		}
		authReq := make([]byte, 0, 3+len(username)+len(password))
		authReq = append(authReq, 0x01, byte(len(username)))
		authReq = append(authReq, username...)
		authReq = append(authReq, byte(len(password)))
		authReq = append(authReq, password...)
		if _, err := conn.Write(authReq); err != nil {
			return nil, err
		}
		var authResp [2]byte
		if _, err := io.ReadFull(conn, authResp[:]); err != nil {
			return nil, err
		}
		if authResp[1] != 0x00 {
			return nil, errors.New("SOCKS5 username/password rejected by router")
		}
	default:
		return nil, fmt.Errorf("SOCKS5 unsupported auth method 0x%02x", methodResp[1])
	}

	// CONNECT request: VER(1) CMD(1) RSV(1) ATYP(1) DST.ADDR(4) DST.PORT(2)
	req := make([]byte, 10)
	req[0] = socksVersion5
	req[1] = socksCmdConnect
	req[2] = 0x00
	req[3] = socksAtypIPv4
	copy(req[4:8], ip)
	binary.BigEndian.PutUint16(req[8:10], uint16(targetPort))
	if _, err := conn.Write(req); err != nil {
		return nil, err
	}

	var replyHdr [4]byte
	if _, err := io.ReadFull(conn, replyHdr[:]); err != nil {
		return nil, err
	}
	if replyHdr[0] != socksVersion5 {
		return nil, fmt.Errorf("invalid SOCKS5 reply version %d", replyHdr[0])
	}
	if replyHdr[1] != 0x00 {
		return nil, fmt.Errorf("SOCKS5 connect failed with reply code 0x%02x", replyHdr[1])
	}

	var addrBytesLen int
	switch replyHdr[3] {
	case 0x01:
		addrBytesLen = 4
	case 0x04:
		addrBytesLen = 16
	case 0x03:
		var lenByte [1]byte
		if _, err := io.ReadFull(conn, lenByte[:]); err != nil {
			return nil, err
		}
		addrBytesLen = int(lenByte[0])
	default:
		return nil, fmt.Errorf("unexpected SOCKS5 address type 0x%02x", replyHdr[3])
	}
	discard := make([]byte, addrBytesLen+2)
	if _, err := io.ReadFull(conn, discard); err != nil {
		return nil, err
	}

	_ = conn.SetDeadline(time.Time{})
	success = true
	return conn, nil
}

// DialSOCKS4 performs a SOCKS4 CONNECT handshake for legacy RouterOS v6 `/ip/socks` compatibility.
func DialSOCKS4(
	ctx context.Context,
	proxyAddr string,
	targetIPv4 string,
	targetPort int,
	userID string,
) (net.Conn, error) {
	ip := net.ParseIP(strings.TrimSpace(targetIPv4)).To4()
	if ip == nil {
		return nil, errors.New("SOCKS4 target must be IPv4")
	}

	d := &net.Dialer{Timeout: 8 * time.Second}
	conn, err := d.DialContext(ctx, "tcp", proxyAddr)
	if err != nil {
		return nil, err
	}

	success := false
	defer func() {
		if !success {
			_ = conn.Close()
		}
	}()

	_ = conn.SetDeadline(time.Now().Add(10 * time.Second))

	// SOCKS4 request: VN(1)=0x04 | CD(1)=0x01 | DSTPORT(2) | DSTIP(4) | USERID(N) | 0x00
	req := make([]byte, 0, 9+len(userID))
	req = append(req, socksVersion4, socksCmdConnect)
	var portBuf [2]byte
	binary.BigEndian.PutUint16(portBuf[:], uint16(targetPort))
	req = append(req, portBuf[:]...)
	req = append(req, ip...)
	req = append(req, userID...)
	req = append(req, 0x00)

	if _, err := conn.Write(req); err != nil {
		return nil, err
	}

	var resp [8]byte
	if _, err := io.ReadFull(conn, resp[:]); err != nil {
		return nil, err
	}
	if resp[0] != 0x00 {
		return nil, fmt.Errorf("invalid SOCKS4 reply version 0x%02x", resp[0])
	}
	if resp[1] != 0x5A {
		return nil, fmt.Errorf("SOCKS4 connect rejected with status 0x%02x", resp[1])
	}

	_ = conn.SetDeadline(time.Time{})
	success = true
	return conn, nil
}

func wrapLANConnectionWithTLS(ctx context.Context, rawConn net.Conn, serverName string, certSha256 string) (*tls.Conn, error) {
	normalizedPin := normalizeFingerprint(certSha256)
	tlsCfg := &tls.Config{
		// Verification is performed explicitly in VerifyPeerCertificate against the pinned
		// router certificate fingerprint or restricted strictly to already-tunnelled RFC1918 LAN endpoints.
		InsecureSkipVerify: true,
		MinVersion:         tls.VersionTLS12,
	}
	if serverName != "" && serverName != RouterSelfHost {
		tlsCfg.ServerName = serverName
	}
	if normalizedPin != "" {
		tlsCfg.VerifyPeerCertificate = func(rawCerts [][]byte, _ [][]*x509.Certificate) error {
			if len(rawCerts) == 0 {
				return errors.New("router presented no TLS certificate")
			}
			sum := sha256.Sum256(rawCerts[0])
			actual := fmt.Sprintf("%x", sum[:])
			if actual != normalizedPin {
				return errors.New("router TLS certificate fingerprint mismatch")
			}
			return nil
		}
	}

	tlsConn := tls.Client(rawConn, tlsCfg)
	handshakeCtx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	if err := tlsConn.HandshakeContext(handshakeCtx); err != nil {
		return nil, fmt.Errorf("LAN TLS handshake failed: %w", err)
	}
	return tlsConn, nil
}

func normalizeFingerprint(raw string) string {
	var b strings.Builder
	for _, r := range strings.ToLower(strings.TrimSpace(raw)) {
		if (r >= '0' && r <= '9') || (r >= 'a' && r <= 'f') {
			b.WriteRune(r)
		}
	}
	return b.String()
}

// TokenBucket caps per-session bandwidth (e.g. 2 Mbps) to prevent relay bandwidth abuse.
type TokenBucket struct {
	mu         sync.Mutex
	rateBytes  float64
	burstBytes float64
	tokens     float64
	lastRefill time.Time
}

func NewTokenBucket(kbps int) *TokenBucket {
	if kbps <= 0 {
		return nil
	}
	bytesPerSec := float64(kbps*1000) / 8.0
	burst := bytesPerSec * 0.5
	if burst < 64*1024 {
		burst = 64 * 1024
	}
	return &TokenBucket{
		rateBytes:  bytesPerSec,
		burstBytes: burst,
		tokens:     burst,
		lastRefill: time.Now(),
	}
}

func (tb *TokenBucket) Consume(ctx context.Context, n int) error {
	if tb == nil || n <= 0 {
		return nil
	}
	remaining := float64(n)
	for remaining > 0 {
		tb.mu.Lock()
		now := time.Now()
		elapsed := now.Sub(tb.lastRefill).Seconds()
		if elapsed > 0 {
			tb.tokens += elapsed * tb.rateBytes
			if tb.tokens > tb.burstBytes {
				tb.tokens = tb.burstBytes
			}
			tb.lastRefill = now
		}

		if tb.tokens >= remaining {
			tb.tokens -= remaining
			tb.mu.Unlock()
			return nil
		}

		if tb.tokens > 0 {
			remaining -= tb.tokens
			tb.tokens = 0
		}
		needSec := remaining / tb.rateBytes
		tb.mu.Unlock()

		waitDur := time.Duration(needSec * float64(time.Second))
		if waitDur < 5*time.Millisecond {
			waitDur = 5 * time.Millisecond
		}
		if waitDur > 100*time.Millisecond {
			waitDur = 100 * time.Millisecond
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(waitDur):
		}
	}
	return nil
}

// PipeBidirectional bridges WebSocket binary frames <-> target net.Conn with idle timeout,
// 15s WebSocket heartbeat pings, and per-session bandwidth rate limiting.
func PipeBidirectional(
	ctx context.Context,
	wsConn *ws.Conn,
	target net.Conn,
	idleTimeout time.Duration,
	maxKbps int,
) error {
	if idleTimeout <= 0 {
		idleTimeout = 5 * time.Minute
	}
	limiter := NewTokenBucket(maxKbps)

	pipeCtx, cancel := context.WithCancel(ctx)
	defer cancel()

	errCh := make(chan error, 2)

	// Heartbeat pinger keeps NAT / cellular carrier mappings alive
	go func() {
		ticker := time.NewTicker(15 * time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-pipeCtx.Done():
				return
			case <-ticker.C:
				if err := wsConn.WritePing([]byte("hb")); err != nil {
					cancel()
					return
				}
			}
		}
	}()

	// WebSocket -> Target TCP
	go func() {
		for {
			_, payload, err := wsConn.ReadMessage(idleTimeout)
			if err != nil {
				errCh <- err
				cancel()
				return
			}
			if len(payload) == 0 {
				continue
			}
			if err := limiter.Consume(pipeCtx, len(payload)); err != nil {
				errCh <- err
				cancel()
				return
			}
			_ = target.SetWriteDeadline(time.Now().Add(15 * time.Second))
			if _, err := target.Write(payload); err != nil {
				errCh <- err
				cancel()
				return
			}
		}
	}()

	// Target TCP -> WebSocket
	go func() {
		buf := make([]byte, 16*1024)
		for {
			_ = target.SetReadDeadline(time.Now().Add(idleTimeout))
			n, err := target.Read(buf)
			if n > 0 {
				if limErr := limiter.Consume(pipeCtx, n); limErr != nil {
					errCh <- limErr
					cancel()
					return
				}
				if wErr := wsConn.WriteBinary(buf[:n]); wErr != nil {
					errCh <- wErr
					cancel()
					return
				}
			}
			if err != nil {
				errCh <- err
				cancel()
				return
			}
		}
	}()

	<-pipeCtx.Done()
	_ = target.Close()
	_ = wsConn.Close()

	select {
	case err := <-errCh:
		if errors.Is(err, io.EOF) || errors.Is(err, ws.ErrClosed) || errors.Is(err, context.Canceled) {
			return nil
		}
		return err
	default:
		return nil
	}
}

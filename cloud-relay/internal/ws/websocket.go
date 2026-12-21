package ws

import (
	"bufio"
	"crypto/sha1"
	"encoding/base64"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

const (
	wsGUID       = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
	maxFrameSize = 2 * 1024 * 1024 // 2 MB cap per WebSocket message

	OpContinuation = 0x0
	OpText         = 0x1
	OpBinary       = 0x2
	OpClose        = 0x8
	OpPing         = 0x9
	OpPong         = 0xA
)

var ErrClosed = errors.New("websocket closed")

// Conn is a thread-safe RFC 6455 server-side WebSocket connection.
type Conn struct {
	raw     net.Conn
	br      *bufio.Reader
	writeMu sync.Mutex
	closed  atomic.Bool
}

// Upgrade performs an RFC 6455 HTTP/1.1 WebSocket handshake using http.Hijacker.
func Upgrade(w http.ResponseWriter, r *http.Request) (*Conn, error) {
	if !headerContainsToken(r.Header, "Connection", "upgrade") ||
		!strings.EqualFold(strings.TrimSpace(r.Header.Get("Upgrade")), "websocket") {
		http.Error(w, "websocket upgrade required", http.StatusUpgradeRequired)
		return nil, errors.New("missing websocket upgrade headers")
	}
	if strings.TrimSpace(r.Header.Get("Sec-WebSocket-Version")) != "13" {
		http.Error(w, "unsupported websocket version", http.StatusBadRequest)
		return nil, errors.New("unsupported Sec-WebSocket-Version")
	}
	key := strings.TrimSpace(r.Header.Get("Sec-WebSocket-Key"))
	if key == "" {
		http.Error(w, "missing Sec-WebSocket-Key", http.StatusBadRequest)
		return nil, errors.New("missing Sec-WebSocket-Key")
	}

	hj, ok := w.(http.Hijacker)
	if !ok {
		http.Error(w, "hijacking unsupported", http.StatusInternalServerError)
		return nil, errors.New("ResponseWriter does not support Hijacker")
	}

	conn, rw, err := hj.Hijack()
	if err != nil {
		return nil, fmt.Errorf("hijack connection: %w", err)
	}

	accept := computeAcceptKey(key)
	resp := "HTTP/1.1 101 Switching Protocols\r\n" +
		"Upgrade: websocket\r\n" +
		"Connection: Upgrade\r\n" +
		"Sec-WebSocket-Accept: " + accept + "\r\n\r\n"

	if _, err := rw.WriteString(resp); err != nil {
		_ = conn.Close()
		return nil, err
	}
	if err := rw.Flush(); err != nil {
		_ = conn.Close()
		return nil, err
	}

	return &Conn{
		raw: conn,
		br:  rw.Reader,
	}, nil
}

// ReadMessage reads the next complete binary or text WebSocket message, handling
// control frames (Ping -> Pong, Pong -> ignore, Close -> ErrClosed) and fragmented frames.
func (c *Conn) ReadMessage(readTimeout time.Duration) (opcode byte, payload []byte, err error) {
	var msgOpcode byte
	var assembled []byte

	for {
		if c.closed.Load() {
			return 0, nil, ErrClosed
		}
		if readTimeout > 0 {
			_ = c.raw.SetReadDeadline(time.Now().Add(readTimeout))
		} else {
			_ = c.raw.SetReadDeadline(time.Time{})
		}

		fin, op, frameData, err := c.readFrame()
		if err != nil {
			return 0, nil, err
		}

		switch op {
		case OpPing:
			if writeErr := c.writeFrame(OpPong, frameData); writeErr != nil {
				return 0, nil, writeErr
			}
			continue
		case OpPong:
			continue
		case OpClose:
			_ = c.WriteClose(1000, "peer_close")
			return 0, nil, io.EOF
		case OpBinary, OpText:
			if fin && len(assembled) == 0 {
				return op, frameData, nil
			}
			msgOpcode = op
			assembled = append(assembled, frameData...)
			if len(assembled) > maxFrameSize {
				return 0, nil, errors.New("websocket message exceeds max size")
			}
			if fin {
				return msgOpcode, assembled, nil
			}
		case OpContinuation:
			if msgOpcode == 0 {
				return 0, nil, errors.New("unexpected continuation frame")
			}
			assembled = append(assembled, frameData...)
			if len(assembled) > maxFrameSize {
				return 0, nil, errors.New("websocket message exceeds max size")
			}
			if fin {
				return msgOpcode, assembled, nil
			}
		default:
			return 0, nil, fmt.Errorf("unsupported websocket opcode %d", op)
		}
	}
}

func (c *Conn) readFrame() (fin bool, opcode byte, payload []byte, err error) {
	var hdr [2]byte
	if _, err := io.ReadFull(c.br, hdr[:]); err != nil {
		return false, 0, nil, err
	}

	fin = (hdr[0] & 0x80) != 0
	opcode = hdr[0] & 0x0F
	masked := (hdr[1] & 0x80) != 0
	length := uint64(hdr[1] & 0x7F)

	// RFC 6455 Section 5.1: All frames sent from client to server MUST be masked.
	if !masked {
		_ = c.WriteClose(1002, "unmasked_client_frame")
		return false, 0, nil, errors.New("protocol error: client websocket frame must be masked")
	}

	// RFC 6455 Section 5.5: Control frames (opcode >= 0x8) MUST NOT be fragmented and payload MUST be <= 125 bytes.
	if opcode >= 0x08 && (!fin || length > 125) {
		_ = c.WriteClose(1002, "invalid_control_frame")
		return false, 0, nil, errors.New("protocol error: invalid websocket control frame")
	}

	if length == 126 {
		var ext [2]byte
		if _, err := io.ReadFull(c.br, ext[:]); err != nil {
			return false, 0, nil, err
		}
		length = uint64(binary.BigEndian.Uint16(ext[:]))
	} else if length == 127 {
		var ext [8]byte
		if _, err := io.ReadFull(c.br, ext[:]); err != nil {
			return false, 0, nil, err
		}
		length = binary.BigEndian.Uint64(ext[:])
	}

	if length > maxFrameSize {
		return false, 0, nil, fmt.Errorf("websocket frame too large: %d", length)
	}

	var maskKey [4]byte
	if masked {
		if _, err := io.ReadFull(c.br, maskKey[:]); err != nil {
			return false, 0, nil, err
		}
	}

	if length > 0 {
		payload = make([]byte, int(length))
		if _, err := io.ReadFull(c.br, payload); err != nil {
			return false, 0, nil, err
		}
		if masked {
			for i := range payload {
				payload[i] ^= maskKey[i%4]
			}
		}
	}
	return fin, opcode, payload, nil
}

func (c *Conn) WriteBinary(data []byte) error {
	return c.writeFrame(OpBinary, data)
}

func (c *Conn) WritePing(data []byte) error {
	return c.writeFrame(OpPing, data)
}

func (c *Conn) WriteClose(code uint16, reason string) error {
	return c.WriteCloseWithTimeout(code, reason, 15*time.Second)
}

func (c *Conn) WriteCloseWithTimeout(code uint16, reason string, timeout time.Duration) error {
	if c.closed.Swap(true) {
		return nil
	}
	if timeout <= 0 {
		timeout = 2 * time.Second
	}
	reasonBytes := []byte(reason)
	if len(reasonBytes) > 120 {
		reasonBytes = reasonBytes[:120]
	}
	buf := make([]byte, 2+len(reasonBytes))
	binary.BigEndian.PutUint16(buf[:2], code)
	copy(buf[2:], reasonBytes)
	err := c.writeFrameRawWithTimeout(OpClose, buf, timeout)
	_ = c.raw.Close()
	return err
}

func (c *Conn) Close() error {
	return c.WriteClose(1000, "closed")
}

func (c *Conn) writeFrame(opcode byte, data []byte) error {
	if c.closed.Load() {
		return ErrClosed
	}
	return c.writeFrameRaw(opcode, data)
}

func (c *Conn) writeFrameRaw(opcode byte, data []byte) error {
	return c.writeFrameRawWithTimeout(opcode, data, 15*time.Second)
}

func (c *Conn) writeFrameRawWithTimeout(opcode byte, data []byte, timeout time.Duration) error {
	c.writeMu.Lock()
	defer c.writeMu.Unlock()

	if timeout <= 0 {
		timeout = 15 * time.Second
	}
	_ = c.raw.SetWriteDeadline(time.Now().Add(timeout))

	n := len(data)
	var header [10]byte
	header[0] = 0x80 | (opcode & 0x0F)
	var headerLen int
	switch {
	case n <= 125:
		header[1] = byte(n)
		headerLen = 2
	case n <= 65535:
		header[1] = 126
		binary.BigEndian.PutUint16(header[2:4], uint16(n))
		headerLen = 4
	default:
		header[1] = 127
		binary.BigEndian.PutUint64(header[2:10], uint64(n))
		headerLen = 10
	}

	if _, err := c.raw.Write(header[:headerLen]); err != nil {
		return err
	}
	if n > 0 {
		if _, err := c.raw.Write(data); err != nil {
			return err
		}
	}
	return nil
}

func computeAcceptKey(clientKey string) string {
	h := sha1.New()
	_, _ = h.Write([]byte(clientKey + wsGUID))
	return base64.StdEncoding.EncodeToString(h.Sum(nil))
}

func headerContainsToken(h http.Header, name, token string) bool {
	for _, v := range h.Values(name) {
		for _, part := range strings.Split(v, ",") {
			if strings.EqualFold(strings.TrimSpace(part), token) {
				return true
			}
		}
	}
	return false
}

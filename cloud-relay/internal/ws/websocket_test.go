package ws

import (
	"bufio"
	"crypto/rand"
	"encoding/binary"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestUpgradeAndMaskedBinaryEcho(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := Upgrade(w, r)
		if err != nil {
			return
		}
		defer conn.Close()

		op, payload, err := conn.ReadMessage(3 * time.Second)
		if err != nil {
			t.Errorf("ReadMessage: %v", err)
			return
		}
		if op != OpBinary {
			t.Errorf("expected OpBinary, got %d", op)
		}
		if err := conn.WriteBinary(append([]byte("ECHO:"), payload...)); err != nil {
			t.Errorf("WriteBinary: %v", err)
		}
	}))
	defer srv.Close()

	addr := strings.TrimPrefix(srv.URL, "http://")
	rawConn, err := net.DialTimeout("tcp", addr, 3*time.Second)
	if err != nil {
		t.Fatalf("dial test server: %v", err)
	}
	defer rawConn.Close()

	clientKey := "dGhlIHNhbXBsZSBub25jZQ=="
	req := "GET / HTTP/1.1\r\n" +
		"Host: " + addr + "\r\n" +
		"Upgrade: websocket\r\n" +
		"Connection: Upgrade\r\n" +
		"Sec-WebSocket-Key: " + clientKey + "\r\n" +
		"Sec-WebSocket-Version: 13\r\n\r\n"
	if _, err := rawConn.Write([]byte(req)); err != nil {
		t.Fatalf("write handshake: %v", err)
	}

	br := bufio.NewReader(rawConn)
	resp, err := http.ReadResponse(br, nil)
	if err != nil {
		t.Fatalf("read handshake: %v", err)
	}
	if resp.StatusCode != http.StatusSwitchingProtocols {
		t.Fatalf("expected 101, got %d", resp.StatusCode)
	}
	if resp.Header.Get("Sec-WebSocket-Accept") != computeAcceptKey(clientKey) {
		t.Fatalf("unexpected Sec-WebSocket-Accept")
	}

	// Send masked binary frame
	msg := []byte("MikroTik-API-Frame")
	var mask [4]byte
	_, _ = rand.Read(mask[:])
	frame := make([]byte, 2+4+len(msg))
	frame[0] = 0x80 | OpBinary
	frame[1] = 0x80 | byte(len(msg))
	copy(frame[2:6], mask[:])
	for i := range msg {
		frame[6+i] = msg[i] ^ mask[i%4]
	}
	if _, err := rawConn.Write(frame); err != nil {
		t.Fatalf("write frame: %v", err)
	}

	// Read unmasked server frame back
	var hdr [2]byte
	if _, err := io.ReadFull(br, hdr[:]); err != nil {
		t.Fatalf("read response hdr: %v", err)
	}
	respLen := int(hdr[1] & 0x7F)
	if respLen == 126 {
		var ext [2]byte
		_, _ = io.ReadFull(br, ext[:])
		respLen = int(binary.BigEndian.Uint16(ext[:]))
	}
	got := make([]byte, respLen)
	if _, err := io.ReadFull(br, got); err != nil {
		t.Fatalf("read response payload: %v", err)
	}
	if string(got) != "ECHO:MikroTik-API-Frame" {
		t.Fatalf("unexpected echo payload %q", string(got))
	}
}

func TestReadMessage_RejectsUnmaskedClientFrame(t *testing.T) {
	readErrCh := make(chan error, 1)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		conn, err := Upgrade(w, r)
		if err != nil {
			return
		}
		defer conn.Close()
		_, _, err = conn.ReadMessage(2 * time.Second)
		readErrCh <- err
	}))
	defer srv.Close()

	addr := strings.TrimPrefix(srv.URL, "http://")
	rawConn, err := net.DialTimeout("tcp", addr, 2*time.Second)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	defer rawConn.Close()

	req := "GET / HTTP/1.1\r\nHost: " + addr + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
	_, _ = rawConn.Write([]byte(req))
	br := bufio.NewReader(rawConn)
	if _, err := http.ReadResponse(br, nil); err != nil {
		t.Fatalf("handshake: %v", err)
	}

	// Send unmasked client binary frame (bit 7 of byte 1 is 0)
	unmasked := []byte{0x80 | OpBinary, 0x04, 't', 'e', 's', 't'}
	_, _ = rawConn.Write(unmasked)

	err = <-readErrCh
	if err == nil || !strings.Contains(err.Error(), "masked") {
		t.Fatalf("expected unmasked client frame error, got %v", err)
	}
}

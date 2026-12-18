package tunnel

import (
	"context"
	"encoding/binary"
	"io"
	"net"
	"testing"
)

func TestDialSOCKS5_UserPassAuthAndRelay(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()

	done := make(chan error, 1)
	go func() {
		conn, err := ln.Accept()
		if err != nil {
			done <- err
			return
		}
		defer conn.Close()

		// 1. Greeting
		var greet [4]byte
		if _, err := io.ReadFull(conn, greet[:]); err != nil {
			done <- err
			return
		}
		// Require user/pass method 0x02
		if _, err := conn.Write([]byte{0x05, 0x02}); err != nil {
			done <- err
			return
		}

		// 2. Auth sub-negotiation
		var hdr [2]byte
		if _, err := io.ReadFull(conn, hdr[:]); err != nil {
			done <- err
			return
		}
		userBuf := make([]byte, int(hdr[1]))
		if _, err := io.ReadFull(conn, userBuf); err != nil {
			done <- err
			return
		}
		var pLen [1]byte
		if _, err := io.ReadFull(conn, pLen[:]); err != nil {
			done <- err
			return
		}
		passBuf := make([]byte, int(pLen[0]))
		if _, err := io.ReadFull(conn, passBuf); err != nil {
			done <- err
			return
		}
		if string(userBuf) != "sam_u" || string(passBuf) != "sam_p" {
			_, _ = conn.Write([]byte{0x01, 0x01})
			done <- io.ErrUnexpectedEOF
			return
		}
		_, _ = conn.Write([]byte{0x01, 0x00})

		// 3. CONNECT request (10 bytes for IPv4)
		var req [10]byte
		if _, err := io.ReadFull(conn, req[:]); err != nil {
			done <- err
			return
		}
		gotIP := net.IPv4(req[4], req[5], req[6], req[7]).String()
		gotPort := int(binary.BigEndian.Uint16(req[8:10]))
		if gotIP != "192.168.88.25" || gotPort != 80 {
			_, _ = conn.Write([]byte{0x05, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0})
			done <- io.ErrUnexpectedEOF
			return
		}
		_, _ = conn.Write([]byte{0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80})

		// 4. Echo back
		buf := make([]byte, 5)
		if _, err := io.ReadFull(conn, buf); err != nil {
			done <- err
			return
		}
		_, err = conn.Write([]byte("PONG:" + string(buf)))
		done <- err
	}()

	sockConn, err := DialSOCKS5(context.Background(), ln.Addr().String(), "192.168.88.25", 80, "sam_u", "sam_p")
	if err != nil {
		t.Fatalf("DialSOCKS5: %v", err)
	}
	defer sockConn.Close()

	if _, err := sockConn.Write([]byte("HELLO")); err != nil {
		t.Fatalf("write: %v", err)
	}
	resp := make([]byte, 10)
	if _, err := io.ReadFull(sockConn, resp); err != nil {
		t.Fatalf("read: %v", err)
	}
	if string(resp) != "PONG:HELLO" {
		t.Fatalf("unexpected SOCKS5 response %q", string(resp))
	}

	if err := <-done; err != nil {
		t.Fatalf("server err: %v", err)
	}
}

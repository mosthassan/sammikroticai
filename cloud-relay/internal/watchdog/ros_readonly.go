package watchdog

import (
	"crypto/md5"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net"
	"strconv"
	"strings"
	"time"
)

// PassiveRouterTelemetry holds strictly read-only RF & CPU readings gathered from a MikroTik router.
type PassiveRouterTelemetry struct {
	RouterCPUPercent int
	Interfaces       []PassiveInterfaceReading
}

type PassiveInterfaceReading struct {
	InterfaceName    string
	NoiseFloorDbm    *int
	OverallCCQ       *int
	TxCCQ            *int
	RxCCQ            *int
	AvgClientSignal  *int
	ConnectedClients int
}

// rosConn implements a minimal, strictly read-only MikroTik RouterOS binary API client.
// It intentionally contains ZERO write, set, add, remove, or disruptive scan commands.
type rosConn struct {
	conn    net.Conn
	timeout time.Duration
}

func newROSConn(conn net.Conn, timeout time.Duration) *rosConn {
	if timeout <= 0 {
		timeout = 6 * time.Second
	}
	return &rosConn{conn: conn, timeout: timeout}
}

func (c *rosConn) login(username, password string) error {
	if err := c.writeSentence([]string{"/login", "=name=" + username, "=password=" + password}); err != nil {
		return err
	}
	sentences, err := c.readUntilDone()
	if err != nil {
		return err
	}
	// Legacy RouterOS (< 6.43) challenge-response fallback if `ret` is returned.
	for _, s := range sentences {
		if s.kind == "!done" {
			if retHex, ok := s.attrs["ret"]; ok && retHex != "" {
				challenge, hexErr := hex.DecodeString(strings.TrimSpace(retHex))
				if hexErr != nil {
					return fmt.Errorf("invalid legacy challenge hex: %w", hexErr)
				}
				h := md5.New()
				_, _ = h.Write([]byte{0})
				_, _ = h.Write([]byte(password))
				_, _ = h.Write(challenge)
				resp := "00" + hex.EncodeToString(h.Sum(nil))
				if err := c.writeSentence([]string{"/login", "=name=" + username, "=response=" + resp}); err != nil {
					return err
				}
				if _, err := c.readUntilDone(); err != nil {
					return err
				}
			}
			return nil
		}
	}
	return nil
}

func (c *rosConn) runReadOnly(words []string) ([]map[string]string, error) {
	if len(words) == 0 {
		return nil, errors.New("empty command")
	}
	// Strict allowlist enforcement: only passive read commands are permitted.
	if !isAllowedReadOnlyCommand(words[0]) {
		return nil, fmt.Errorf("command %q blocked by read-only watchdog policy", words[0])
	}
	if err := c.writeSentence(words); err != nil {
		return nil, err
	}
	sentences, err := c.readUntilDone()
	if err != nil {
		return nil, err
	}
	rows := make([]map[string]string, 0, len(sentences))
	for _, s := range sentences {
		if s.kind == "!re" {
			rows = append(rows, s.attrs)
		}
	}
	return rows, nil
}

func isAllowedReadOnlyCommand(cmd string) bool {
	switch strings.TrimSpace(cmd) {
	case "/system/resource/print",
		"/interface/wireless/print",
		"/interface/wireless/monitor",
		"/interface/wireless/registration-table/print",
		"/interface/wifi/print",
		"/interface/wifi/monitor",
		"/interface/wifi/registration-table/print",
		"/interface/wifiwave2/print",
		"/interface/wifiwave2/monitor",
		"/interface/wifiwave2/registration-table/print":
		return true
	default:
		return false
	}
}

// FetchPassiveRouterTelemetry logs in with the read-only account (`sam-watchdog-ro`) and
// collects CPU load + passive wireless quality counters without interrupting any subscriber.
func FetchPassiveRouterTelemetry(conn net.Conn, username, password string, timeout time.Duration) (*PassiveRouterTelemetry, error) {
	client := newROSConn(conn, timeout)
	if err := client.login(username, password); err != nil {
		return nil, fmt.Errorf("routeros ro login: %w", err)
	}

	out := &PassiveRouterTelemetry{RouterCPUPercent: -1}
	if resRows, err := client.runReadOnly([]string{"/system/resource/print"}); err == nil && len(resRows) > 0 {
		if cpu, ok := parseFirstInt(resRows[0]["cpu-load"]); ok {
			out.RouterCPUPercent = cpu
		}
	}
	// Abort wireless queries early if router CPU is overloaded (> 85%).
	if out.RouterCPUPercent > 85 {
		return out, nil
	}

	// Detect wireless stack: RouterOS v6/v7 legacy wireless -> v7 wifi -> v7 wifiwave2
	type stackSpec struct {
		base string
	}
	stacks := []stackSpec{
		{base: "/interface/wireless"},
		{base: "/interface/wifi"},
		{base: "/interface/wifiwave2"},
	}

	for _, st := range stacks {
		ifaces, err := client.runReadOnly([]string{st.base + "/print"})
		if err != nil || len(ifaces) == 0 {
			continue
		}
		regRows, _ := client.runReadOnly([]string{st.base + "/registration-table/print"})

		for _, iface := range ifaces {
			if strings.EqualFold(iface["disabled"], "true") || strings.EqualFold(iface["disabled"], "yes") {
				continue
			}
			name := strings.TrimSpace(iface["name"])
			if name == "" {
				continue
			}
			monRows, _ := client.runReadOnly([]string{st.base + "/monitor", "=numbers=" + name, "=once="})
			mon := map[string]string{}
			if len(monRows) > 0 {
				mon = monRows[0]
			}

			reading := PassiveInterfaceReading{
				InterfaceName: name,
				NoiseFloorDbm: parseIntPtr(mon["noise-floor"]),
				OverallCCQ:    parseIntPtr(mon["overall-tx-ccq"]),
				TxCCQ:         parseIntPtr(mon["tx-ccq"]),
				RxCCQ:         parseIntPtr(mon["rx-ccq"]),
			}
			if reading.OverallCCQ == nil {
				reading.OverallCCQ = reading.TxCCQ
			}

			var sigSum, sigCount, clientCount int
			for _, reg := range regRows {
				if !strings.EqualFold(strings.TrimSpace(reg["interface"]), name) {
					continue
				}
				clientCount++
				sigStr := reg["signal-strength"]
				if sigStr == "" {
					sigStr = reg["signal"]
				}
				if sig, ok := parseFirstInt(sigStr); ok && sig < 0 {
					sigSum += sig
					sigCount++
				}
			}
			reading.ConnectedClients = clientCount
			if sigCount > 0 {
				avg := sigSum / sigCount
				reading.AvgClientSignal = &avg
			}
			out.Interfaces = append(out.Interfaces, reading)
		}
		if len(out.Interfaces) > 0 {
			break
		}
	}

	return out, nil
}

type rosSentence struct {
	kind  string
	attrs map[string]string
}

func (c *rosConn) writeSentence(words []string) error {
	_ = c.conn.SetWriteDeadline(time.Now().Add(c.timeout))
	for _, w := range words {
		if err := writeWord(c.conn, []byte(w)); err != nil {
			return err
		}
	}
	_, err := c.conn.Write([]byte{0x00})
	return err
}

func (c *rosConn) readUntilDone() ([]rosSentence, error) {
	_ = c.conn.SetReadDeadline(time.Now().Add(c.timeout))
	var out []rosSentence
	var trapMsg string
	for {
		words, err := readSentence(c.conn)
		if err != nil {
			return nil, err
		}
		if len(words) == 0 {
			continue
		}
		s := rosSentence{
			kind:  words[0],
			attrs: make(map[string]string, len(words)),
		}
		for _, w := range words[1:] {
			if strings.HasPrefix(w, "=") {
				body := w[1:]
				if idx := strings.IndexByte(body, '='); idx > 0 {
					s.attrs[body[:idx]] = body[idx+1:]
				}
			}
		}
		out = append(out, s)
		if s.kind == "!trap" || s.kind == "!fatal" {
			trapMsg = s.attrs["message"]
			if trapMsg == "" {
				trapMsg = s.kind
			}
		}
		if s.kind == "!done" || s.kind == "!fatal" {
			if trapMsg != "" {
				return out, errors.New(trapMsg)
			}
			return out, nil
		}
	}
}

func encodeWordLength(n int) []byte {
	switch {
	case n < 0x80:
		return []byte{byte(n)}
	case n < 0x4000:
		v := n | 0x8000
		return []byte{byte((v >> 8) & 0xFF), byte(v & 0xFF)}
	case n < 0x200000:
		v := n | 0xC00000
		return []byte{byte((v >> 16) & 0xFF), byte((v >> 8) & 0xFF), byte(v & 0xFF)}
	case n < 0x10000000:
		v := n | 0xE0000000
		return []byte{byte((v >> 24) & 0xFF), byte((v >> 16) & 0xFF), byte((v >> 8) & 0xFF), byte(v & 0xFF)}
	default:
		return []byte{0xF0, byte((n >> 24) & 0xFF), byte((n >> 16) & 0xFF), byte((n >> 8) & 0xFF), byte(n & 0xFF)}
	}
}

func writeWord(w io.Writer, data []byte) error {
	hdr := encodeWordLength(len(data))
	if _, err := w.Write(hdr); err != nil {
		return err
	}
	if len(data) > 0 {
		if _, err := w.Write(data); err != nil {
			return err
		}
	}
	return nil
}

func readWordLength(r io.Reader) (int, error) {
	var b0 [1]byte
	if _, err := io.ReadFull(r, b0[:]); err != nil {
		return 0, err
	}
	c := int(b0[0])
	switch {
	case (c & 0x80) == 0x00:
		return c, nil
	case (c & 0xC0) == 0x80:
		var b1 [1]byte
		if _, err := io.ReadFull(r, b1[:]); err != nil {
			return 0, err
		}
		return ((c &^ 0xC0) << 8) | int(b1[0]), nil
	case (c & 0xE0) == 0xC0:
		var b [2]byte
		if _, err := io.ReadFull(r, b[:]); err != nil {
			return 0, err
		}
		return ((c &^ 0xE0) << 16) | (int(b[0]) << 8) | int(b[1]), nil
	case (c & 0xF0) == 0xE0:
		var b [3]byte
		if _, err := io.ReadFull(r, b[:]); err != nil {
			return 0, err
		}
		return ((c &^ 0xF0) << 24) | (int(b[0]) << 16) | (int(b[1]) << 8) | int(b[2]), nil
	case c == 0xF0:
		var b [4]byte
		if _, err := io.ReadFull(r, b[:]); err != nil {
			return 0, err
		}
		return (int(b[0]) << 24) | (int(b[1]) << 16) | (int(b[2]) << 8) | int(b[3]), nil
	default:
		return 0, fmt.Errorf("invalid RouterOS word length prefix 0x%02x", c)
	}
}

func readSentence(r io.Reader) ([]string, error) {
	var words []string
	for {
		n, err := readWordLength(r)
		if err != nil {
			return nil, err
		}
		if n == 0 {
			return words, nil
		}
		if n > 2*1024*1024 {
			return nil, fmt.Errorf("RouterOS word too large: %d", n)
		}
		buf := make([]byte, n)
		if _, err := io.ReadFull(r, buf); err != nil {
			return nil, err
		}
		words = append(words, string(buf))
	}
}

func parseIntPtr(raw string) *int {
	if v, ok := parseFirstInt(raw); ok {
		return &v
	}
	return nil
}

func parseFirstInt(raw string) (int, bool) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return 0, false
	}
	start := -1
	end := -1
	for i := 0; i < len(s); i++ {
		ch := s[i]
		if start == -1 {
			if (ch >= '0' && ch <= '9') || (ch == '-' && i+1 < len(s) && s[i+1] >= '0' && s[i+1] <= '9') {
				start = i
				end = i + 1
			}
		} else {
			if ch >= '0' && ch <= '9' {
				end = i + 1
			} else {
				break
			}
		}
	}
	if start == -1 {
		return 0, false
	}
	v, err := strconv.Atoi(s[start:end])
	if err != nil {
		return 0, false
	}
	return v, true
}

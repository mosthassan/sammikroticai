package ops

import (
	"context"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"
)

type VPSMetrics struct {
	Hostname      string  `json:"hostname"`
	UptimeSec     int64   `json:"uptimeSec"`
	Load1         float64 `json:"load1"`
	Load5         float64 `json:"load5"`
	Load15        float64 `json:"load15"`
	MemTotalMB    int64   `json:"memTotalMb"`
	MemUsedMB     int64   `json:"memUsedMb"`
	MemUsedPct    int     `json:"memUsedPct"`
	Goroutines    int     `json:"goroutines"`
	ActiveTunnels int64   `json:"activeTunnels"`
	ActiveWinbox  int     `json:"activeWinbox"`
	PairedRouters int     `json:"pairedRouters"`
}

type ServiceSpec struct {
	ID     string `json:"id"`
	Type   string `json:"type"` // self, http, tcp, wg, udp-port
	Target string `json:"target"`
	Label  string `json:"label"`
}

type ServiceStatus struct {
	ID        string `json:"id"`
	Label     string `json:"label"`
	Type      string `json:"type"`
	Target    string `json:"target"`
	Status    string `json:"status"` // up, down, unknown
	LatencyMs int64  `json:"latencyMs,omitempty"`
	Detail    string `json:"detail,omitempty"`
}

type ExternalLink struct {
	Label string `json:"label"`
	URL   string `json:"url"`
}

type SystemHealthSnapshot struct {
	VPS             VPSMetrics      `json:"vps"`
	Services        []ServiceStatus `json:"services"`
	ExternalLinks   []ExternalLink  `json:"externalLinks"`
	CheckedAtEpoch  int64           `json:"checkedAtEpochMs"`
}

// ParseServiceSpecs parses "id|type|target|label;..." configuration entries.
func ParseServiceSpecs(raw string) []ServiceSpec {
	items := strings.Split(raw, ";")
	out := make([]ServiceSpec, 0, len(items))
	for _, item := range items {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		parts := strings.Split(item, "|")
		if len(parts) < 3 {
			continue
		}
		id := strings.TrimSpace(parts[0])
		svcType := strings.ToLower(strings.TrimSpace(parts[1]))
		target := strings.TrimSpace(parts[2])
		label := id
		if len(parts) >= 4 && strings.TrimSpace(parts[3]) != "" {
			label = strings.TrimSpace(parts[3])
		}
		if id == "" || svcType == "" || target == "" {
			continue
		}
		out = append(out, ServiceSpec{
			ID:     id,
			Type:   svcType,
			Target: target,
			Label:  label,
		})
	}
	return out
}

// ParseExternalLinks parses "label|https://url;..." configuration entries.
// Allows only http:// or https:// URLs to prevent javascript:/data: injection.
func ParseExternalLinks(raw string) []ExternalLink {
	items := strings.Split(raw, ";")
	out := make([]ExternalLink, 0, len(items))
	for _, item := range items {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		parts := strings.SplitN(item, "|", 2)
		if len(parts) != 2 {
			continue
		}
		label := strings.TrimSpace(parts[0])
		href := strings.TrimSpace(parts[1])
		lower := strings.ToLower(href)
		if label == "" || (!strings.HasPrefix(lower, "https://") && !strings.HasPrefix(lower, "http://")) {
			continue
		}
		out = append(out, ExternalLink{Label: label, URL: href})
	}
	return out
}

// ReadVPSMetrics reads lightweight Linux /proc vitals gracefully (safe on non-Linux hosts).
func ReadVPSMetrics(activeTunnels int64, activeWinbox int, pairedRouters int) VPSMetrics {
	hostname, _ := os.Hostname()
	metrics := VPSMetrics{
		Hostname:      hostname,
		Goroutines:    runtime.NumGoroutine(),
		ActiveTunnels: activeTunnels,
		ActiveWinbox:  activeWinbox,
		PairedRouters: pairedRouters,
	}

	if data, err := os.ReadFile("/proc/uptime"); err == nil {
		fields := strings.Fields(string(data))
		if len(fields) > 0 {
			if secF, pErr := strconv.ParseFloat(fields[0], 64); pErr == nil && secF >= 0 {
				metrics.UptimeSec = int64(secF)
			}
		}
	}

	if data, err := os.ReadFile("/proc/loadavg"); err == nil {
		fields := strings.Fields(string(data))
		if len(fields) >= 3 {
			metrics.Load1, _ = strconv.ParseFloat(fields[0], 64)
			metrics.Load5, _ = strconv.ParseFloat(fields[1], 64)
			metrics.Load15, _ = strconv.ParseFloat(fields[2], 64)
		}
	}

	if data, err := os.ReadFile("/proc/meminfo"); err == nil {
		var memTotalKB, memAvailKB, memFreeKB, buffersKB, cachedKB int64
		hasAvail := false
		for _, line := range strings.Split(string(data), "\n") {
			fields := strings.Fields(line)
			if len(fields) < 2 {
				continue
			}
			val, err := strconv.ParseInt(fields[1], 10, 64)
			if err != nil {
				continue
			}
			switch fields[0] {
			case "MemTotal:":
				memTotalKB = val
			case "MemAvailable:":
				memAvailKB = val
				hasAvail = true
			case "MemFree:":
				memFreeKB = val
			case "Buffers:":
				buffersKB = val
			case "Cached:":
				cachedKB = val
			}
		}
		if memTotalKB > 0 {
			if !hasAvail {
				memAvailKB = memFreeKB + buffersKB + cachedKB
			}
			usedKB := memTotalKB - memAvailKB
			if usedKB < 0 {
				usedKB = 0
			}
			metrics.MemTotalMB = memTotalKB / 1024
			metrics.MemUsedMB = usedKB / 1024
			metrics.MemUsedPct = int((usedKB * 100) / memTotalKB)
		}
	}
	return metrics
}

// CheckServices probes all configured local/co-hosted services concurrently.
func CheckServices(ctx context.Context, specs []ServiceSpec, enableWGCLI bool) []ServiceStatus {
	out := make([]ServiceStatus, len(specs))
	if len(specs) == 0 {
		return out
	}

	client := &http.Client{
		Timeout: 2500 * time.Millisecond,
		CheckRedirect: func(_ *http.Request, _ []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}

	var wg sync.WaitGroup
	for i, spec := range specs {
		i, spec := i, spec
		wg.Add(1)
		go func() {
			defer wg.Done()
			out[i] = checkSingleService(ctx, client, spec, enableWGCLI)
		}()
	}
	wg.Wait()
	return out
}

func checkSingleService(ctx context.Context, client *http.Client, spec ServiceSpec, enableWGCLI bool) ServiceStatus {
	res := ServiceStatus{
		ID:     spec.ID,
		Label:  spec.Label,
		Type:   spec.Type,
		Target: spec.Target,
		Status: "unknown",
	}

	switch spec.Type {
	case "self":
		res.Status = "up"
		res.LatencyMs = 0
		res.Detail = "Active"
		return res

	case "http":
		hCtx, cancel := context.WithTimeout(ctx, 2500*time.Millisecond)
		defer cancel()
		req, err := http.NewRequestWithContext(hCtx, http.MethodGet, spec.Target, nil)
		if err != nil {
			res.Status = "down"
			res.Detail = compactError(err)
			return res
		}
		start := time.Now()
		resp, err := client.Do(req)
		if err != nil {
			res.Status = "down"
			res.Detail = compactError(err)
			return res
		}
		_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
		_ = resp.Body.Close()
		lat := time.Since(start).Milliseconds()
		if lat < 1 {
			lat = 1
		}
		res.LatencyMs = lat
		if resp.StatusCode >= 200 && resp.StatusCode < 500 {
			res.Status = "up"
			res.Detail = fmt.Sprintf("HTTP %d", resp.StatusCode)
		} else {
			res.Status = "down"
			res.Detail = fmt.Sprintf("HTTP %d", resp.StatusCode)
		}
		return res

	case "tcp":
		d := net.Dialer{Timeout: 2 * time.Second}
		tCtx, cancel := context.WithTimeout(ctx, 2*time.Second)
		defer cancel()
		start := time.Now()
		conn, err := d.DialContext(tCtx, "tcp", spec.Target)
		if err != nil {
			res.Status = "down"
			res.Detail = compactError(err)
			return res
		}
		_ = conn.Close()
		lat := time.Since(start).Milliseconds()
		if lat < 1 {
			lat = 1
		}
		res.Status = "up"
		res.LatencyMs = lat
		res.Detail = "TCP OK"
		return res

	case "wg":
		if !enableWGCLI {
			res.Status = "unknown"
			res.Detail = "WG CLI disabled"
			return res
		}
		if _, err := exec.LookPath("wg"); err != nil {
			res.Status = "unknown"
			res.Detail = "wg unavailable"
			return res
		}
		wCtx, cancel := context.WithTimeout(ctx, 2*time.Second)
		defer cancel()
		start := time.Now()
		cmd := exec.CommandContext(wCtx, "wg", "show", spec.Target, "public-key")
		out, err := cmd.CombinedOutput()
		if err != nil {
			res.Status = "down"
			msg := strings.TrimSpace(string(out))
			if msg == "" {
				msg = compactError(err)
			}
			res.Detail = msg
			return res
		}
		lat := time.Since(start).Milliseconds()
		if lat < 1 {
			lat = 1
		}
		res.Status = "up"
		res.LatencyMs = lat
		res.Detail = "Interface Up"
		return res

	case "udp-port":
		port, err := strconv.Atoi(strings.TrimSpace(spec.Target))
		if err != nil || port <= 0 || port > 65535 {
			res.Status = "unknown"
			res.Detail = "invalid port"
			return res
		}
		status, detail := checkLinuxUDPPort(port)
		res.Status = status
		res.Detail = detail
		return res

	default:
		res.Status = "unknown"
		res.Detail = "unsupported type"
		return res
	}
}

func checkLinuxUDPPort(port int) (status string, detail string) {
	hexPort := fmt.Sprintf("%04X", port)
	files := []string{"/proc/net/udp", "/proc/net/udp6"}
	readAny := false

	for _, path := range files {
		data, err := os.ReadFile(path)
		if err != nil {
			continue
		}
		readAny = true
		lines := strings.Split(string(data), "\n")
		for i, line := range lines {
			if i == 0 {
				continue
			}
			fields := strings.Fields(line)
			if len(fields) < 4 {
				continue
			}
			localAddr := fields[1]
			colon := strings.LastIndexByte(localAddr, ':')
			if colon < 0 || colon >= len(localAddr)-1 {
				continue
			}
			if strings.EqualFold(localAddr[colon+1:], hexPort) {
				return "up", fmt.Sprintf("UDP :%d", port)
			}
		}
	}
	if !readAny {
		return "unknown", "proc unavailable"
	}
	return "down", fmt.Sprintf("UDP :%d not bound", port)
}

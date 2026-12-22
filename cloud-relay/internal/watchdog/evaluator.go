package watchdog

import (
	"fmt"
	"math"
	"strings"
)

const (
	ewmaAlpha                = 0.08
	warmupMinSamples         = 6
	baselineFreezeHealthMin  = 75
	degradedHealthThreshold  = 55
	criticalHealthThreshold  = 35
	recoveryHealthThreshold  = 75
	degradedDebounceChecks   = 3
	criticalDebounceChecks   = 2
	recoveryDebounceChecks   = 2
	maxSafeRouterCPUPercent  = 85
	alertCooldownMs          = int64(30 * 60 * 1000)
	maxHourlyCount           = 99
)

type RootCause string

const (
	RootCauseNone          RootCause = "NONE"
	RootCauseInterference  RootCause = "RF_INTERFERENCE"
	RootCauseWeakSignal    RootCause = "WEAK_SIGNAL_OR_ALIGNMENT"
	RootCauseCongestion    RootCause = "CONGESTION_OR_OVERLOAD"
	RootCauseHardwareNoise RootCause = "HARDWARE_OR_CABLE_ISSUE"
)

func (r RootCause) LabelArabic() string {
	switch r {
	case RootCauseInterference:
		return "تشويش ترددي (RF Interference)"
	case RootCauseWeakSignal:
		return "ضعف إشارة أو انحراف توجيه"
	case RootCauseCongestion:
		return "ازدحام مشتركين أو ضغط على القطاع"
	case RootCauseHardwareNoise:
		return "مشكلة عتاد أو كابل/أرتفاع زمن الاستجابة"
	default:
		return "مستقر"
	}
}

type Transition string

const (
	TransitionNone          Transition = "NONE"
	TransitionAlertDegraded Transition = "ALERT_DEGRADED"
	TransitionRecovered     Transition = "RECOVERED"
)

type TelemetrySample struct {
	DeviceID         string
	DeviceName       string
	DeviceIP         string
	NoiseFloorDbm    *int
	CCQPercent       *int
	AvgClientSignal  *int
	ConnectedClients *int
	RTTMs            *int
	JitterMs         *int
	PacketLossPct    *int
	CapturedAtMs     int64
}

type RollingBaseline struct {
	DeviceID                 string  `json:"deviceId"`
	DeviceName               string  `json:"deviceName"`
	DeviceIP                 string  `json:"deviceIp"`
	SampleCount              int     `json:"sampleCount"`
	EwmaNoiseFloorDbm        float64 `json:"ewmaNoiseFloorDbm"`
	HasNoiseBaseline         bool    `json:"hasNoiseBaseline"`
	EwmaCCQPercent           float64 `json:"ewmaCcqPercent"`
	HasCCQBaseline           bool    `json:"hasCcqBaseline"`
	EwmaRTTMs                float64 `json:"ewmaRttMs"`
	HasRTTBaseline           bool    `json:"hasRttBaseline"`
	EwmaClients              float64 `json:"ewmaClients"`
	HasClientsBaseline       bool    `json:"hasClientsBaseline"`
	ConsecutiveDegraded      int     `json:"consecutiveDegraded"`
	ConsecutiveCritical      int     `json:"consecutiveCritical"`
	ConsecutiveHealthy       int     `json:"consecutiveHealthy"`
	IsAlertActive            bool    `json:"isAlertActive"`
	LastAlertAtMs            int64   `json:"lastAlertAtMs"`
	LastRootCause            string  `json:"lastRootCause"`
	LastHealthScore          int     `json:"lastHealthScore"`
	LastUpdatedAtMs          int64   `json:"lastUpdatedAtMs"`
	HourlyDegradationCounts  [24]int `json:"hourlyDegradationCounts"`
}

type EvalOutcome struct {
	HealthScore       int
	RootCause         RootCause
	Transition        Transition
	SkippedGuard      bool
	UpdatedBaseline   RollingBaseline
	NotificationTitle string
	NotificationBody  string
}

func EvaluateSample(
	sample TelemetrySample,
	existing *RollingBaseline,
	routerCPUPercent int,
	hourOfDay int,
) EvalOutcome {
	base := RollingBaseline{
		DeviceID:        sample.DeviceID,
		DeviceName:      sample.DeviceName,
		DeviceIP:        sample.DeviceIP,
		LastHealthScore: 100,
	}
	if existing != nil {
		base = *existing
		if strings.TrimSpace(sample.DeviceName) != "" {
			base.DeviceName = sample.DeviceName
		}
		if strings.TrimSpace(sample.DeviceIP) != "" {
			base.DeviceIP = sample.DeviceIP
		}
	}

	// Guard 1: Router CPU overload (>85%)
	if routerCPUPercent > maxSafeRouterCPUPercent {
		return EvalOutcome{
			HealthScore:     base.LastHealthScore,
			RootCause:       RootCauseNone,
			Transition:      TransitionNone,
			SkippedGuard:    true,
			UpdatedBaseline: base,
		}
	}

	hasBaseline := base.SampleCount >= warmupMinSamples
	healthScore, penalties := computeHealthScore(sample, base, hasBaseline)
	rootCause := classifyRootCause(sample, base, hasBaseline, healthScore, penalties)

	// Guard 2: Zero connected clients -> only allow absolute Noise Floor interference alert
	zeroClients := sample.ConnectedClients != nil && *sample.ConnectedClients == 0
	if zeroClients && rootCause != RootCauseInterference {
		healthScore = maxInt(healthScore, recoveryHealthThreshold)
		rootCause = RootCauseNone
	}

	// Guard 3: Client surge >= +40% -> treat as congestion, not RF interference
	if hasBaseline && base.HasClientsBaseline && base.EwmaClients >= 5 && sample.ConnectedClients != nil {
		surgeRatio := float64(*sample.ConnectedClients) / base.EwmaClients
		if surgeRatio >= 1.40 && rootCause == RootCauseInterference && (sample.NoiseFloorDbm == nil || *sample.NoiseFloorDbm < -86) {
			rootCause = RootCauseCongestion
		}
	}

	// Update EWMA rolling baseline ONLY while healthy (Baseline Freeze Guard prevents poisoning).
	updated := base
	updated.LastHealthScore = healthScore
	updated.LastUpdatedAtMs = sample.CapturedAtMs
	shouldUpdateBaseline := !hasBaseline || healthScore >= baselineFreezeHealthMin
	if shouldUpdateBaseline {
		updated.SampleCount++
		if sample.NoiseFloorDbm != nil {
			v := float64(*sample.NoiseFloorDbm)
			if !updated.HasNoiseBaseline {
				updated.EwmaNoiseFloorDbm = v
				updated.HasNoiseBaseline = true
			} else {
				updated.EwmaNoiseFloorDbm = ewma(updated.EwmaNoiseFloorDbm, v)
			}
		}
		if sample.CCQPercent != nil {
			v := float64(*sample.CCQPercent)
			if !updated.HasCCQBaseline {
				updated.EwmaCCQPercent = v
				updated.HasCCQBaseline = true
			} else {
				updated.EwmaCCQPercent = ewma(updated.EwmaCCQPercent, v)
			}
		}
		if sample.RTTMs != nil {
			v := float64(*sample.RTTMs)
			if !updated.HasRTTBaseline {
				updated.EwmaRTTMs = v
				updated.HasRTTBaseline = true
			} else {
				updated.EwmaRTTMs = ewma(updated.EwmaRTTMs, v)
			}
		}
		if sample.ConnectedClients != nil {
			v := float64(*sample.ConnectedClients)
			if !updated.HasClientsBaseline {
				updated.EwmaClients = v
				updated.HasClientsBaseline = true
			} else {
				updated.EwmaClients = ewma(updated.EwmaClients, v)
			}
		}
	}

	// Debounce & Hysteresis State Machine
	transition := TransitionNone
	if healthScore < degradedHealthThreshold {
		updated.ConsecutiveDegraded++
		updated.ConsecutiveHealthy = 0
		if healthScore < criticalHealthThreshold {
			updated.ConsecutiveCritical++
		} else {
			updated.ConsecutiveCritical = 0
		}
		if hourOfDay >= 0 && hourOfDay < 24 && updated.HourlyDegradationCounts[hourOfDay] < maxHourlyCount {
			updated.HourlyDegradationCounts[hourOfDay]++
		}
		thresholdMet := updated.ConsecutiveDegraded >= degradedDebounceChecks || updated.ConsecutiveCritical >= criticalDebounceChecks
		cooldownElapsed := !updated.IsAlertActive || (sample.CapturedAtMs-updated.LastAlertAtMs >= alertCooldownMs)
		if thresholdMet && !updated.IsAlertActive && cooldownElapsed {
			updated.IsAlertActive = true
			updated.LastAlertAtMs = sample.CapturedAtMs
			updated.LastRootCause = string(rootCause)
			transition = TransitionAlertDegraded
		}
	} else if healthScore >= recoveryHealthThreshold {
		updated.ConsecutiveDegraded = 0
		updated.ConsecutiveCritical = 0
		updated.ConsecutiveHealthy++
		if updated.IsAlertActive && updated.ConsecutiveHealthy >= recoveryDebounceChecks {
			updated.IsAlertActive = false
			updated.LastRootCause = string(RootCauseNone)
			transition = TransitionRecovered
		}
	} else {
		// Deadband [55..74]: hold existing state to prevent oscillation.
		updated.ConsecutiveCritical = 0
		updated.ConsecutiveHealthy = 0
	}

	title, body := formatNotification(sample, updated, healthScore, rootCause, transition)
	return EvalOutcome{
		HealthScore:       healthScore,
		RootCause:         rootCause,
		Transition:        transition,
		SkippedGuard:      false,
		UpdatedBaseline:   updated,
		NotificationTitle: title,
		NotificationBody:  body,
	}
}

type scorePenalties struct {
	noise int
	ccq   int
	rtt   int
	loss  int
}

func computeHealthScore(sample TelemetrySample, base RollingBaseline, hasBaseline bool) (int, scorePenalties) {
	score := 100
	var p scorePenalties

	if sample.NoiseFloorDbm != nil {
		nf := *sample.NoiseFloorDbm
		switch {
		case nf >= -80:
			p.noise = 40
		case nf >= -84:
			p.noise = 28
		case nf >= -88:
			p.noise = 16
		}
		if hasBaseline && base.HasNoiseBaseline {
			delta := float64(nf) - base.EwmaNoiseFloorDbm
			if delta >= 8.0 {
				p.noise = maxInt(p.noise, 34)
			} else if delta >= 5.0 {
				p.noise = maxInt(p.noise, 20)
			}
		}
		score -= p.noise
	}

	if sample.CCQPercent != nil {
		ccq := *sample.CCQPercent
		switch {
		case ccq < 45:
			p.ccq = 42
		case ccq < 65:
			p.ccq = 28
		case ccq < 80:
			p.ccq = 14
		}
		if hasBaseline && base.HasCCQBaseline {
			drop := base.EwmaCCQPercent - float64(ccq)
			if drop >= 25.0 {
				p.ccq = maxInt(p.ccq, 34)
			} else if drop >= 15.0 {
				p.ccq = maxInt(p.ccq, 20)
			}
		}
		score -= p.ccq
	}

	if sample.RTTMs != nil {
		rtt := *sample.RTTMs
		switch {
		case rtt >= 150:
			p.rtt = 35
		case rtt >= 80:
			p.rtt = 22
		case rtt >= 45:
			p.rtt = 10
		}
		if hasBaseline && base.HasRTTBaseline && base.EwmaRTTMs > 1 {
			ratio := float64(rtt) / base.EwmaRTTMs
			if ratio >= 3.0 && rtt >= 35 {
				p.rtt = maxInt(p.rtt, 28)
			}
		}
		if sample.JitterMs != nil && *sample.JitterMs >= 30 {
			p.rtt = maxInt(p.rtt, 24)
		}
		score -= p.rtt
	}

	if sample.PacketLossPct != nil {
		loss := *sample.PacketLossPct
		switch {
		case loss >= 50:
			p.loss = 45
		case loss >= 25:
			p.loss = 30
		case loss >= 10:
			p.loss = 15
		}
		score -= p.loss
	}

	if score < 0 {
		score = 0
	}
	if score > 100 {
		score = 100
	}
	return score, p
}

func classifyRootCause(
	sample TelemetrySample,
	base RollingBaseline,
	hasBaseline bool,
	healthScore int,
	p scorePenalties,
) RootCause {
	if healthScore >= recoveryHealthThreshold {
		return RootCauseNone
	}
	if p.noise >= 20 {
		return RootCauseInterference
	}
	if sample.AvgClientSignal != nil && *sample.AvgClientSignal <= -78 && p.noise < 16 {
		return RootCauseWeakSignal
	}
	if hasBaseline && base.HasClientsBaseline && base.EwmaClients >= 5 && sample.ConnectedClients != nil {
		if float64(*sample.ConnectedClients) >= base.EwmaClients*1.40 {
			return RootCauseCongestion
		}
	}
	if p.ccq >= 20 && p.noise == 0 && p.rtt < 20 {
		return RootCauseInterference
	}
	if p.rtt >= 22 || p.loss >= 25 {
		return RootCauseHardwareNoise
	}
	return RootCauseInterference
}

func formatNotification(
	sample TelemetrySample,
	base RollingBaseline,
	healthScore int,
	cause RootCause,
	transition Transition,
) (string, string) {
	label := strings.TrimSpace(sample.DeviceName)
	if label == "" {
		label = sample.DeviceIP
	}
	switch transition {
	case TransitionAlertDegraded:
		title := fmt.Sprintf("تشويش وتدهور جودة %s (سحابي 24/7)", label)
		var parts []string
		parts = append(parts, fmt.Sprintf("صحة الرابط: %d/100 • %s", healthScore, cause.LabelArabic()))
		if sample.NoiseFloorDbm != nil {
			parts = append(parts, fmt.Sprintf("الضجيج: %ddBm", *sample.NoiseFloorDbm))
		}
		if sample.CCQPercent != nil {
			parts = append(parts, fmt.Sprintf("CCQ: %d%%", *sample.CCQPercent))
		}
		if sample.RTTMs != nil {
			parts = append(parts, fmt.Sprintf("زمن الاستجابة: %dms", *sample.RTTMs))
		}
		parts = append(parts, "اضغط لفتح تحليل الطيف لهذا الجهاز.")
		return title, strings.Join(parts, " • ")

	case TransitionRecovered:
		title := fmt.Sprintf("استقرّ رابط %s وعادت الجودة للطبيعي", label)
		body := fmt.Sprintf("صحة الرابط ارتفعت إلى %d/100 على %s (%s).", healthScore, label, sample.DeviceIP)
		return title, body

	default:
		return "", ""
	}
}

func ewma(prev, current float64) float64 {
	return math.Round(((1.0-ewmaAlpha)*prev+ewmaAlpha*current)*100) / 100
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}

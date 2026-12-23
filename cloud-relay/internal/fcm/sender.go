package fcm

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"time"
)

const (
	ChannelNetworkOutages  = "network_outages"
	DeepLinkSpectrumDevice = "spectrum_device"
	defaultFCMBaseURL      = "https://fcm.googleapis.com/v1"
)

type AccessTokenProvider interface {
	AccessToken(ctx context.Context) (string, error)
	ProjectID() string
}

type PushMessage struct {
	NotificationID string
	Token          string
	Type           string // DEVICE_RF_DEGRADATION | DEVICE_RF_RECOVERED
	Title          string
	Body           string
	DeepLinkTarget string
	ReferenceID    string
	ChannelID      string
}

type SendError struct {
	StatusCode int
	Body       string
}

func (e *SendError) Error() string {
	return fmt.Sprintf("fcm send status %d: %s", e.StatusCode, strings.TrimSpace(e.Body))
}

// IsUnregisteredTokenError reports whether an FCM HTTP v1 error indicates a dead/unregistered
// device registration token that should be deleted from Firestore.
func IsUnregisteredTokenError(err error) bool {
	if err == nil {
		return false
	}
	var se *SendError
	if errors.As(err, &se) {
		if se.StatusCode == http.StatusNotFound {
			return true
		}
		upper := strings.ToUpper(se.Body)
		if strings.Contains(upper, "UNREGISTERED") {
			return true
		}
		if se.StatusCode == http.StatusBadRequest && strings.Contains(upper, "INVALID_ARGUMENT") && strings.Contains(upper, "REGISTRATION TOKEN") {
			return true
		}
	}
	upperErr := strings.ToUpper(err.Error())
	return strings.Contains(upperErr, "STATUS 404") || strings.Contains(upperErr, "UNREGISTERED")
}

type Pusher interface {
	Send(ctx context.Context, msg PushMessage) error
}

// Sender sends Firebase Cloud Messaging HTTP v1 notifications using Go stdlib net/http
// and the existing GoogleServiceAccountAuth OAuth2 bearer token.
type Sender struct {
	auth       AccessTokenProvider
	projectID  string
	baseURL    string
	httpClient *http.Client
}

func NewSender(authProvider AccessTokenProvider) *Sender {
	projectID := ""
	if authProvider != nil {
		projectID = strings.TrimSpace(authProvider.ProjectID())
	}
	return &Sender{
		auth:       authProvider,
		projectID:  projectID,
		baseURL:    defaultFCMBaseURL,
		httpClient: &http.Client{Timeout: 8 * time.Second},
	}
}

func (s *Sender) Send(ctx context.Context, msg PushMessage) error {
	if s == nil || s.auth == nil {
		return errors.New("fcm sender not configured")
	}
	cleanToken := strings.TrimSpace(msg.Token)
	if cleanToken == "" {
		return errors.New("fcm token is required")
	}
	projectID := strings.TrimSpace(s.projectID)
	if projectID == "" {
		projectID = strings.TrimSpace(s.auth.ProjectID())
	}
	if projectID == "" {
		return errors.New("firebase project ID is required for FCM")
	}

	accessToken, err := s.auth.AccessToken(ctx)
	if err != nil {
		return fmt.Errorf("fcm access token: %w", err)
	}

	channelID := strings.TrimSpace(msg.ChannelID)
	if channelID == "" {
		channelID = ChannelNetworkOutages
	}
	deepLink := strings.TrimSpace(msg.DeepLinkTarget)
	if deepLink == "" {
		deepLink = DeepLinkSpectrumDevice
	}
	notifType := strings.TrimSpace(msg.Type)
	if notifType == "" {
		notifType = "DEVICE_RF_DEGRADATION"
	}

	// Send both `data` (parsed by SamMikrotikMessagingService in foreground & background)
	// and `android.notification` (guaranteed system tray delivery with exact channel_id
	// even if the Android app process is killed).
	dataPayload := map[string]string{
		"type":           notifType,
		"title":          msg.Title,
		"body":           msg.Body,
		"deepLinkTarget": deepLink,
		"referenceId":    msg.ReferenceID,
		"channelId":      channelID,
	}
	if notifID := strings.TrimSpace(msg.NotificationID); notifID != "" {
		dataPayload["notificationId"] = notifID
	}

	payload := map[string]any{
		"message": map[string]any{
			"token": cleanToken,
			"data":  dataPayload,
			"android": map[string]any{
				"priority": "HIGH",
				"notification": map[string]any{
					"title":      msg.Title,
					"body":       msg.Body,
					"channel_id": channelID,
				},
			},
		},
	}

	raw, err := json.Marshal(payload)
	if err != nil {
		return err
	}

	endpoint := fmt.Sprintf("%s/projects/%s/messages:send", strings.TrimRight(s.baseURL, "/"), url.PathEscape(projectID))
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(raw))
	if err != nil {
		return err
	}
	req.Header.Set("Authorization", "Bearer "+accessToken)
	req.Header.Set("Content-Type", "application/json; charset=utf-8")

	resp, err := s.httpClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	respBody, _ := io.ReadAll(io.LimitReader(resp.Body, 64*1024))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return &SendError{
			StatusCode: resp.StatusCode,
			Body:       strings.TrimSpace(string(respBody)),
		}
	}
	return nil
}

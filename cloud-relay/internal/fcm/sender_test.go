package fcm

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

type stubTokenProvider struct {
	token     string
	projectID string
}

func (s stubTokenProvider) AccessToken(context.Context) (string, error) { return s.token, nil }
func (s stubTokenProvider) ProjectID() string                           { return s.projectID }

func TestSender_SendsNetworkOutagesChannelAndSpectrumDeepLink(t *testing.T) {
	var gotAuth string
	var gotPath string
	var gotPayload map[string]any

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotAuth = r.Header.Get("Authorization")
		gotPath = r.URL.Path
		if err := json.NewDecoder(r.Body).Decode(&gotPayload); err != nil {
			t.Errorf("decode payload: %v", err)
		}
		w.WriteHeader(http.StatusOK)
		_, _ = w.Write([]byte(`{"name":"projects/sam-proj/messages/123"}`))
	}))
	defer srv.Close()

	sender := NewSender(stubTokenProvider{token: "ya29.test-token", projectID: "sam-proj"})
	sender.baseURL = srv.URL

	err := sender.Send(context.Background(), PushMessage{
		NotificationID: "cloud_rf_dev_ap_north_1700000000000",
		Token:          "fcm-device-token-1",
		Type:           "DEVICE_RF_DEGRADATION",
		Title:          "تشويش حاد على Sector North",
		Body:           "الضجيج ارتفع إلى -80dBm",
		DeepLinkTarget: DeepLinkSpectrumDevice,
		ReferenceID:    "dev_ap_north",
		ChannelID:      ChannelNetworkOutages,
	})
	if err != nil {
		t.Fatalf("Send returned error: %v", err)
	}

	if gotAuth != "Bearer ya29.test-token" {
		t.Fatalf("unexpected Authorization header: %q", gotAuth)
	}
	if !strings.HasSuffix(gotPath, "/projects/sam-proj/messages:send") {
		t.Fatalf("unexpected FCM path: %q", gotPath)
	}

	msgMap, ok := gotPayload["message"].(map[string]any)
	if !ok {
		t.Fatalf("missing message envelope: %#v", gotPayload)
	}
	dataMap, ok := msgMap["data"].(map[string]any)
	if !ok {
		t.Fatalf("missing data payload: %#v", msgMap)
	}
	if dataMap["notificationId"] != "cloud_rf_dev_ap_north_1700000000000" {
		t.Fatalf("expected notificationId to match, got %v", dataMap["notificationId"])
	}
	if dataMap["channelId"] != ChannelNetworkOutages {
		t.Fatalf("expected channelId=%s, got %v", ChannelNetworkOutages, dataMap["channelId"])
	}
	if dataMap["deepLinkTarget"] != DeepLinkSpectrumDevice {
		t.Fatalf("expected deepLinkTarget=%s, got %v", DeepLinkSpectrumDevice, dataMap["deepLinkTarget"])
	}
	if dataMap["referenceId"] != "dev_ap_north" {
		t.Fatalf("expected referenceId=dev_ap_north, got %v", dataMap["referenceId"])
	}

	androidMap := msgMap["android"].(map[string]any)
	notifMap := androidMap["notification"].(map[string]any)
	if notifMap["channel_id"] != ChannelNetworkOutages {
		t.Fatalf("expected android.notification.channel_id=%s, got %v", ChannelNetworkOutages, notifMap["channel_id"])
	}
}

func TestIsUnregisteredTokenError(t *testing.T) {
	if !IsUnregisteredTokenError(&SendError{StatusCode: http.StatusNotFound, Body: `{"error":{"status":"NOT_FOUND","details":[{"errorCode":"UNREGISTERED"}]}}`}) {
		t.Fatal("expected 404 UNREGISTERED to be detected as unregistered token error")
	}
	if !IsUnregisteredTokenError(&SendError{StatusCode: http.StatusBadRequest, Body: `{"error":{"status":"INVALID_ARGUMENT","message":"The registration token is not a valid FCM registration token"}}`}) {
		t.Fatal("expected invalid registration token error to be detected")
	}
	if IsUnregisteredTokenError(&SendError{StatusCode: http.StatusInternalServerError, Body: `{"error":{"status":"INTERNAL"}}`}) {
		t.Fatal("expected 500 internal error NOT to delete token")
	}
	if IsUnregisteredTokenError(nil) {
		t.Fatal("expected nil error to return false")
	}
}


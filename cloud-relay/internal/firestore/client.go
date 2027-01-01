package firestore

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"sammikrotik/cloud-relay/internal/auth"
)

var ErrNotFound = errors.New("firestore document not found")

type SubscriptionDoc struct {
	Tier              string
	ExpirationEpochMs int64
	IsActive          bool
	IsTrial           bool
	Source            string
}

type VoucherDoc struct {
	Tier           string
	Status         string
	DurationMonths int
	UsedByUID      string
	UsedAtEpochMs  int64
}

type CloudRouterDoc struct {
	RouterID            string `json:"routerId"`
	OwnerUID            string `json:"ownerUid"`
	RouterName          string `json:"routerName"`
	Protocol            string `json:"protocol"`
	TunnelIP            string `json:"tunnelIp"`
	WGPublicKey         string `json:"wgPublicKey"`
	SSTPUsername        string `json:"sstpUsername"`
	SocksPort           int    `json:"socksPort"`
	RouterTLSCertSHA256 string `json:"routerTlsCertSha256"`
	UpdatedAtEpochMs    int64  `json:"updatedAtEpochMs"`
}

type DeviceBindingDoc struct {
	BoundDeviceIDs []string
	MaxDevices     int
}

type Store interface {
	GetUserSubscription(ctx context.Context, uid string) (*SubscriptionDoc, error)
	GetDeviceBinding(ctx context.Context, uid string) (*DeviceBindingDoc, error)
	ListUsedVouchersByUID(ctx context.Context, uid string) ([]VoucherDoc, error)
	UpsertCloudRouter(ctx context.Context, ownerUID string, doc CloudRouterDoc) error
	DeleteCloudRouter(ctx context.Context, ownerUID string, routerID string) error
}

// UserLookup resolves customer email addresses to authoritative Firebase Auth UIDs
// for Super Admin remote-pairing endpoints.
type UserLookup interface {
	FindUserUIDByEmail(ctx context.Context, email string) (string, error)
}

// Client is a pure-Go Firestore REST v1 client backed by GoogleServiceAccountAuth.
type Client struct {
	projectID  string
	auth       *auth.GoogleServiceAccountAuth
	httpClient *http.Client
	baseURL    string
}

func NewClient(serviceAuth *auth.GoogleServiceAccountAuth) *Client {
	projectID := serviceAuth.ProjectID()
	return &Client{
		projectID:  projectID,
		auth:       serviceAuth,
		httpClient: &http.Client{Timeout: 8 * time.Second},
		baseURL:    "https://firestore.googleapis.com/v1",
	}
}

func (c *Client) docURL(relPath string) string {
	cleaned := strings.TrimLeft(relPath, "/")
	return fmt.Sprintf("%s/projects/%s/databases/(default)/documents/%s", c.baseURL, url.PathEscape(c.projectID), cleaned)
}

func (c *Client) doAuthedRequest(ctx context.Context, method, targetURL string, payload any) (int, []byte, error) {
	tok, err := c.auth.AccessToken(ctx)
	if err != nil {
		return 0, nil, err
	}
	var bodyReader io.Reader
	if payload != nil {
		raw, err := json.Marshal(payload)
		if err != nil {
			return 0, nil, err
		}
		bodyReader = bytes.NewReader(raw)
	}
	req, err := http.NewRequestWithContext(ctx, method, targetURL, bodyReader)
	if err != nil {
		return 0, nil, err
	}
	req.Header.Set("Authorization", "Bearer "+tok)
	if payload != nil {
		req.Header.Set("Content-Type", "application/json")
	}

	resp, err := c.httpClient.Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()

	respBytes, err := io.ReadAll(io.LimitReader(resp.Body, 1024*1024))
	if err != nil {
		return resp.StatusCode, nil, err
	}
	return resp.StatusCode, respBytes, nil
}

func (c *Client) GetUserSubscription(ctx context.Context, uid string) (*SubscriptionDoc, error) {
	cleanUID := strings.TrimSpace(uid)
	if cleanUID == "" {
		return nil, ErrNotFound
	}
	target := c.docURL("users/" + url.PathEscape(cleanUID) + "/subscription/status")
	status, body, err := c.doAuthedRequest(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, err
	}
	if status == http.StatusNotFound {
		return nil, ErrNotFound
	}
	if status < 200 || status >= 300 {
		return nil, fmt.Errorf("firestore GetUserSubscription status %d: %s", status, string(body))
	}

	var doc struct {
		Fields map[string]fsValue `json:"fields"`
	}
	if err := json.Unmarshal(body, &doc); err != nil {
		return nil, err
	}

	isActive := true
	if val, ok := doc.Fields["isActive"]; ok && val.BooleanValue != nil {
		isActive = *val.BooleanValue
	}
	isTrial := false
	if val, ok := doc.Fields["isTrial"]; ok && val.BooleanValue != nil {
		isTrial = *val.BooleanValue
	}

	return &SubscriptionDoc{
		Tier:              strings.ToUpper(strings.TrimSpace(readString(doc.Fields["tier"]))),
		ExpirationEpochMs: readInt64(doc.Fields["expirationEpochMs"]),
		IsActive:          isActive,
		IsTrial:           isTrial,
		Source:            strings.TrimSpace(readString(doc.Fields["source"])),
	}, nil
}

func (c *Client) GetDeviceBinding(ctx context.Context, uid string) (*DeviceBindingDoc, error) {
	cleanUID := strings.TrimSpace(uid)
	if cleanUID == "" {
		return nil, ErrNotFound
	}
	target := c.docURL("users/" + url.PathEscape(cleanUID) + "/subscription/device_binding")
	status, body, err := c.doAuthedRequest(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, err
	}
	if status == http.StatusNotFound {
		return nil, ErrNotFound
	}
	if status < 200 || status >= 300 {
		return nil, fmt.Errorf("firestore GetDeviceBinding status %d: %s", status, string(body))
	}

	var doc struct {
		Fields map[string]fsValue `json:"fields"`
	}
	if err := json.Unmarshal(body, &doc); err != nil {
		return nil, err
	}

	maxDev := int(readInt64(doc.Fields["maxDevices"]))
	if maxDev < 1 {
		maxDev = 1
	}
	return &DeviceBindingDoc{
		BoundDeviceIDs: readStringSlice(doc.Fields["boundDeviceIds"]),
		MaxDevices:     maxDev,
	}, nil
}

func (c *Client) ListUsedVouchersByUID(ctx context.Context, uid string) ([]VoucherDoc, error) {
	cleanUID := strings.TrimSpace(uid)
	if cleanUID == "" {
		return nil, nil
	}
	queryURL := fmt.Sprintf("%s/projects/%s/databases/(default)/documents:runQuery", c.baseURL, url.PathEscape(c.projectID))
	queryBody := map[string]any{
		"structuredQuery": map[string]any{
			"from": []map[string]any{
				{"collectionId": "activation_vouchers"},
			},
			"where": map[string]any{
				"compositeFilter": map[string]any{
					"op": "AND",
					"filters": []map[string]any{
						{
							"fieldFilter": map[string]any{
								"field": map[string]string{"fieldPath": "usedByUid"},
								"op":    "EQUAL",
								"value": map[string]string{"stringValue": cleanUID},
							},
						},
						{
							"fieldFilter": map[string]any{
								"field": map[string]string{"fieldPath": "status"},
								"op":    "EQUAL",
								"value": map[string]string{"stringValue": "USED"},
							},
						},
					},
				},
			},
			"limit": 20,
		},
	}

	status, body, err := c.doAuthedRequest(ctx, http.MethodPost, queryURL, queryBody)
	if err != nil {
		return nil, err
	}
	if status < 200 || status >= 300 {
		return nil, fmt.Errorf("firestore ListUsedVouchersByUID status %d: %s", status, string(body))
	}

	var rows []struct {
		Document *struct {
			Fields map[string]fsValue `json:"fields"`
		} `json:"document"`
	}
	if err := json.Unmarshal(body, &rows); err != nil {
		return nil, err
	}

	out := make([]VoucherDoc, 0, len(rows))
	for _, r := range rows {
		if r.Document == nil {
			continue
		}
		f := r.Document.Fields
		months := int(readInt64(f["durationMonths"]))
		if months <= 0 {
			months = 1
		}
		out = append(out, VoucherDoc{
			Tier:           strings.ToUpper(strings.TrimSpace(readString(f["tier"]))),
			Status:         strings.ToUpper(strings.TrimSpace(readString(f["status"]))),
			DurationMonths: months,
			UsedByUID:      strings.TrimSpace(readString(f["usedByUid"])),
			UsedAtEpochMs:  readInt64(f["usedAtEpochMs"]),
		})
	}
	return out, nil
}

func (c *Client) UpsertCloudRouter(ctx context.Context, ownerUID string, doc CloudRouterDoc) error {
	cleanUID := strings.TrimSpace(ownerUID)
	cleanRouterID := strings.TrimSpace(doc.RouterID)
	if cleanUID == "" || cleanRouterID == "" {
		return errors.New("ownerUID and routerId are required")
	}
	target := c.docURL("users/" + url.PathEscape(cleanUID) + "/cloud_routers/" + url.PathEscape(cleanRouterID))
	payload := map[string]any{
		"fields": map[string]any{
			"routerId":            map[string]string{"stringValue": doc.RouterID},
			"ownerUid":            map[string]string{"stringValue": doc.OwnerUID},
			"routerName":          map[string]string{"stringValue": doc.RouterName},
			"protocol":            map[string]string{"stringValue": doc.Protocol},
			"tunnelIp":            map[string]string{"stringValue": doc.TunnelIP},
			"wgPublicKey":         map[string]string{"stringValue": doc.WGPublicKey},
			"sstpUsername":        map[string]string{"stringValue": doc.SSTPUsername},
			"socksPort":           map[string]string{"integerValue": strconv.Itoa(doc.SocksPort)},
			"routerTlsCertSha256": map[string]string{"stringValue": doc.RouterTLSCertSHA256},
			"updatedAtEpochMs":    map[string]string{"integerValue": strconv.FormatInt(doc.UpdatedAtEpochMs, 10)},
		},
	}

	status, body, err := c.doAuthedRequest(ctx, http.MethodPatch, target, payload)
	if err != nil {
		return err
	}
	if status < 200 || status >= 300 {
		return fmt.Errorf("firestore UpsertCloudRouter status %d: %s", status, string(body))
	}
	return nil
}

func (c *Client) DeleteCloudRouter(ctx context.Context, ownerUID string, routerID string) error {
	cleanUID := strings.TrimSpace(ownerUID)
	cleanRouterID := strings.TrimSpace(routerID)
	if cleanUID == "" || cleanRouterID == "" {
		return nil
	}
	target := c.docURL("users/" + url.PathEscape(cleanUID) + "/cloud_routers/" + url.PathEscape(cleanRouterID))
	status, body, err := c.doAuthedRequest(ctx, http.MethodDelete, target, nil)
	if err != nil {
		return err
	}
	if status == http.StatusNotFound || (status >= 200 && status < 300) {
		return nil
	}
	return fmt.Errorf("firestore DeleteCloudRouter status %d: %s", status, string(body))
}

func (c *Client) FindUserUIDByEmail(ctx context.Context, email string) (string, error) {
	cleanEmail := strings.ToLower(strings.TrimSpace(email))
	if cleanEmail == "" || !strings.Contains(cleanEmail, "@") {
		return "", ErrNotFound
	}

	// 1. Primary lookup: structured query on `users` where `email == cleanEmail`.
	queryURL := fmt.Sprintf("%s/projects/%s/databases/(default)/documents:runQuery", c.baseURL, url.PathEscape(c.projectID))
	queryBody := map[string]any{
		"structuredQuery": map[string]any{
			"from": []map[string]any{
				{"collectionId": "users"},
			},
			"where": map[string]any{
				"fieldFilter": map[string]any{
					"field": map[string]string{"fieldPath": "email"},
					"op":    "EQUAL",
					"value": map[string]string{"stringValue": cleanEmail},
				},
			},
			"limit": 5,
		},
	}

	status, body, err := c.doAuthedRequest(ctx, http.MethodPost, queryURL, queryBody)
	if err != nil {
		return "", err
	}
	if status >= 200 && status < 300 {
		var rows []struct {
			Document *struct {
				Name   string             `json:"name"`
				Fields map[string]fsValue `json:"fields"`
			} `json:"document"`
		}
		if jsonErr := json.Unmarshal(body, &rows); jsonErr == nil {
			for _, r := range rows {
				if r.Document == nil {
					continue
				}
				if uidField := strings.TrimSpace(readString(r.Document.Fields["uid"])); isValidFirebaseUID(uidField) {
					return uidField, nil
				}
				if docID := lastPathSegment(r.Document.Name); isValidFirebaseUID(docID) {
					return docID, nil
				}
			}
		}
	}

	// 2. Secondary lookup: canonical `users_by_email/{sanitizedEmail}`.
	sanitizedKey := sanitizeEmailKey(cleanEmail)
	if sanitizedKey != "" {
		uid, lookupErr := c.readUIDFromDoc(ctx, "users_by_email/"+url.PathEscape(sanitizedKey))
		if lookupErr == nil && isValidFirebaseUID(uid) {
			return uid, nil
		}
	}

	// 3. Tertiary lookup: `global_role_directory/{emailLower}`.
	if uid, lookupErr := c.readUIDFromDoc(ctx, "global_role_directory/"+url.PathEscape(cleanEmail)); lookupErr == nil && isValidFirebaseUID(uid) {
		return uid, nil
	}

	return "", ErrNotFound
}

func (c *Client) readUIDFromDoc(ctx context.Context, relPath string) (string, error) {
	status, body, err := c.doAuthedRequest(ctx, http.MethodGet, c.docURL(relPath), nil)
	if err != nil {
		return "", err
	}
	if status == http.StatusNotFound {
		return "", ErrNotFound
	}
	if status < 200 || status >= 300 {
		return "", fmt.Errorf("firestore get %s status %d", relPath, status)
	}
	var doc struct {
		Fields map[string]fsValue `json:"fields"`
	}
	if err := json.Unmarshal(body, &doc); err != nil {
		return "", err
	}
	uid := strings.TrimSpace(readString(doc.Fields["uid"]))
	if !isValidFirebaseUID(uid) {
		return "", ErrNotFound
	}
	return uid, nil
}

func sanitizeEmailKey(email string) string {
	lower := strings.ToLower(strings.TrimSpace(email))
	lower = strings.ReplaceAll(lower, "@", "_at_")
	lower = strings.ReplaceAll(lower, ".", "_")
	var b strings.Builder
	for _, r := range lower {
		if (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') || r == '_' || r == '-' {
			b.WriteRune(r)
		} else {
			b.WriteByte('_')
		}
	}
	return strings.Trim(b.String(), "_")
}

func lastPathSegment(docName string) string {
	trimmed := strings.TrimRight(strings.TrimSpace(docName), "/")
	if idx := strings.LastIndex(trimmed, "/"); idx >= 0 && idx+1 < len(trimmed) {
		return strings.TrimSpace(trimmed[idx+1:])
	}
	return trimmed
}

func isValidFirebaseUID(candidate string) bool {
	c := strings.TrimSpace(candidate)
	if len(c) < 6 || len(c) > 128 {
		return false
	}
	lower := strings.ToLower(c)
	if strings.Contains(lower, "@") || strings.Contains(lower, "_at_") || strings.HasPrefix(lower, "local_") {
		return false
	}
	return true
}

type NotificationDoc struct {
	ID               string
	RecipientUID     string
	SenderUID        string
	NetworkID        string
	Title            string
	Body             string
	Type             string
	DeepLinkTarget   string
	ReferenceID      string
	IsRead           bool
	CreatedAtEpochMs int64
}

// WatchdogStore is a dedicated Firestore interface for Cloud Watchdog notifications and FCM token
// lookups, kept separate from Store so existing gateway/entitlement test mocks remain unchanged.
type WatchdogStore interface {
	ListUserFCMTokens(ctx context.Context, uid string) ([]string, error)
	DeleteUserFCMToken(ctx context.Context, uid, token string) error
	WriteUserNotification(ctx context.Context, uid string, doc NotificationDoc) error
}

func (c *Client) ListUserFCMTokens(ctx context.Context, uid string) ([]string, error) {
	cleanUID := strings.TrimSpace(uid)
	if cleanUID == "" {
		return nil, nil
	}
	target := c.docURL("users/"+url.PathEscape(cleanUID)+"/fcmTokens") + "?pageSize=20"
	status, body, err := c.doAuthedRequest(ctx, http.MethodGet, target, nil)
	if err != nil {
		return nil, err
	}
	if status == http.StatusNotFound {
		return nil, nil
	}
	if status < 200 || status >= 300 {
		return nil, fmt.Errorf("firestore ListUserFCMTokens status %d: %s", status, string(body))
	}

	var parsed struct {
		Documents []struct {
			Fields map[string]fsValue `json:"fields"`
		} `json:"documents"`
	}
	if err := json.Unmarshal(body, &parsed); err != nil {
		return nil, err
	}

	seen := make(map[string]struct{}, len(parsed.Documents))
	tokens := make([]string, 0, len(parsed.Documents))
	for _, doc := range parsed.Documents {
		tok := strings.TrimSpace(readString(doc.Fields["token"]))
		if tok == "" {
			continue
		}
		if _, dup := seen[tok]; dup {
			continue
		}
		seen[tok] = struct{}{}
		tokens = append(tokens, tok)
	}
	return tokens, nil
}

func (c *Client) DeleteUserFCMToken(ctx context.Context, uid, token string) error {
	cleanUID := strings.TrimSpace(uid)
	cleanToken := strings.TrimSpace(token)
	if cleanUID == "" || cleanToken == "" {
		return nil
	}
	listURL := c.docURL("users/"+url.PathEscape(cleanUID)+"/fcmTokens") + "?pageSize=50"
	status, body, err := c.doAuthedRequest(ctx, http.MethodGet, listURL, nil)
	if err != nil {
		return err
	}
	if status == http.StatusNotFound {
		return nil
	}
	if status < 200 || status >= 300 {
		return fmt.Errorf("firestore DeleteUserFCMToken list status %d: %s", status, string(body))
	}

	var parsed struct {
		Documents []struct {
			Name   string             `json:"name"`
			Fields map[string]fsValue `json:"fields"`
		} `json:"documents"`
	}
	if err := json.Unmarshal(body, &parsed); err != nil {
		return err
	}

	var firstErr error
	for _, doc := range parsed.Documents {
		if strings.TrimSpace(readString(doc.Fields["token"])) != cleanToken {
			continue
		}
		slash := strings.LastIndex(doc.Name, "/")
		if slash < 0 || slash+1 >= len(doc.Name) {
			continue
		}
		docID := doc.Name[slash+1:]
		delURL := c.docURL("users/" + url.PathEscape(cleanUID) + "/fcmTokens/" + url.PathEscape(docID))
		delStatus, delBody, delErr := c.doAuthedRequest(ctx, http.MethodDelete, delURL, nil)
		if delErr != nil {
			if firstErr == nil {
				firstErr = delErr
			}
			continue
		}
		if delStatus != http.StatusNotFound && (delStatus < 200 || delStatus >= 300) {
			if firstErr == nil {
				firstErr = fmt.Errorf("firestore DeleteUserFCMToken status %d: %s", delStatus, string(delBody))
			}
		}
	}
	return firstErr
}

func (c *Client) WriteUserNotification(ctx context.Context, uid string, doc NotificationDoc) error {
	cleanUID := strings.TrimSpace(uid)
	cleanID := strings.TrimSpace(doc.ID)
	if cleanUID == "" || cleanID == "" {
		return errors.New("uid and notification id are required")
	}
	createdMs := doc.CreatedAtEpochMs
	if createdMs <= 0 {
		createdMs = time.Now().UnixMilli()
	}
	sender := strings.TrimSpace(doc.SenderUID)
	if sender == "" {
		sender = "cloud_watchdog"
	}
	networkID := strings.TrimSpace(doc.NetworkID)
	if networkID == "" {
		networkID = cleanUID
	}
	target := c.docURL("users/" + url.PathEscape(cleanUID) + "/notifications/" + url.PathEscape(cleanID))
	payload := map[string]any{
		"fields": map[string]any{
			"recipientUid":     map[string]string{"stringValue": cleanUID},
			"senderUid":        map[string]string{"stringValue": sender},
			"networkId":        map[string]string{"stringValue": networkID},
			"title":            map[string]string{"stringValue": doc.Title},
			"body":             map[string]string{"stringValue": doc.Body},
			"type":             map[string]string{"stringValue": doc.Type},
			"deepLinkTarget":   map[string]string{"stringValue": doc.DeepLinkTarget},
			"referenceId":      map[string]string{"stringValue": doc.ReferenceID},
			"isRead":           map[string]bool{"booleanValue": doc.IsRead},
			"createdAtEpochMs": map[string]string{"integerValue": strconv.FormatInt(createdMs, 10)},
		},
	}

	status, body, err := c.doAuthedRequest(ctx, http.MethodPatch, target, payload)
	if err != nil {
		return err
	}
	if status < 200 || status >= 300 {
		return fmt.Errorf("firestore WriteUserNotification status %d: %s", status, string(body))
	}
	return nil
}

type fsArrayValue struct {
	Values []fsValue `json:"values"`
}

type fsValue struct {
	StringValue  *string       `json:"stringValue"`
	IntegerValue *string       `json:"integerValue"`
	DoubleValue  *float64      `json:"doubleValue"`
	BooleanValue *bool         `json:"booleanValue"`
	ArrayValue   *fsArrayValue `json:"arrayValue"`
}

func readString(v fsValue) string {
	if v.StringValue != nil {
		return *v.StringValue
	}
	return ""
}

func readStringSlice(v fsValue) []string {
	if v.ArrayValue == nil || len(v.ArrayValue.Values) == 0 {
		return nil
	}
	out := make([]string, 0, len(v.ArrayValue.Values))
	for _, item := range v.ArrayValue.Values {
		s := strings.TrimSpace(readString(item))
		if s != "" {
			out = append(out, s)
		}
	}
	return out
}

func readInt64(v fsValue) int64 {
	if v.IntegerValue != nil {
		parsed, err := strconv.ParseInt(*v.IntegerValue, 10, 64)
		if err == nil {
			return parsed
		}
	}
	if v.DoubleValue != nil {
		return int64(*v.DoubleValue)
	}
	return 0
}

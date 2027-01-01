package entitlement

import (
	"context"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"sync"
	"time"

	"sammikrotik/cloud-relay/internal/firestore"
)

const (
	dayMs                  = int64(24 * time.Hour / time.Millisecond)
	offlineGraceDays       = int64(7)
	negativeCacheTTL       = 30 * time.Second
	transientErrorCacheTTL = 10 * time.Second
	maxCacheEntries        = 4096
)

// adminEmailSHA256 matches AdminAuthPolicy.ADMIN_EMAIL_SHA256 in the Android app.
var adminEmailSHA256 = map[string]struct{}{
	"77006d1ffef18199f012aeb21479a5c588fa79ccfb4f28581a3b91f421c4a409": {},
	"6714cd36e499ce4fd6b58fa598deb10ab87427929773bd27e1c7c8592e336310": {},
}

type Decision struct {
	Allowed   bool
	Tier      string
	Source    string
	Reason    string
	CheckedAt time.Time
}

type rsaLicensePayload struct {
	DeviceID          string `json:"deviceId"`
	Tier              string `json:"tier"`
	ExpirationEpochMs *int64 `json:"expirationEpochMs"`
	IssuedAtEpochMs   int64  `json:"issuedAtEpochMs"`
	CustomerName      string `json:"customerName"`
	Issuer            string `json:"issuer"`
}

type cacheEntry struct {
	decision  Decision
	expiresAt time.Time
}

// Checker enforces server-side الباقة الشاملة Pro Max (ENTERPRISE) subscription validation across:
// 1. System Admin SHA-256 allowlist
// 2. Cryptographically signed RSA-2048 offline license token (X-Sam-License-Token)
// 3. Firestore users/{uid}/subscription/status
// 4. Firestore activation_vouchers (usedByUid == uid)
// Results are cached in memory for cacheTTL (default 5 minutes).
type Checker struct {
	store     firestore.Store
	rsaPubKey *rsa.PublicKey
	cacheTTL  time.Duration
	now       func() time.Time

	mu    sync.RWMutex
	cache map[string]cacheEntry
}

func NewChecker(store firestore.Store, rsaPublicKeyBase64 string, cacheTTL time.Duration) (*Checker, error) {
	var pubKey *rsa.PublicKey
	cleanKey := strings.TrimSpace(rsaPublicKeyBase64)
	if cleanKey != "" {
		parsed, err := parseRSAPublicKey(cleanKey)
		if err != nil {
			return nil, fmt.Errorf("parse RSA public key: %w", err)
		}
		pubKey = parsed
	}
	if cacheTTL <= 0 {
		cacheTTL = 5 * time.Minute
	}
	return &Checker{
		store:     store,
		rsaPubKey: pubKey,
		cacheTTL:  cacheTTL,
		now:       time.Now,
		cache:     make(map[string]cacheEntry),
	}, nil
}

func boundCacheKey(uid, deviceID string) string {
	return "bound|" + strings.TrimSpace(uid) + "|" + strings.ToUpper(strings.TrimSpace(deviceID))
}

func ownerOnlyCacheKey(uid string) string {
	return "owner_only|" + strings.TrimSpace(uid)
}

func (c *Checker) Invalidate(uid string) {
	clean := strings.TrimSpace(uid)
	boundPrefix := "bound|" + clean + "|"
	ownerKey := ownerOnlyCacheKey(clean)
	c.mu.Lock()
	for k := range c.cache {
		if strings.HasPrefix(k, boundPrefix) || k == ownerKey {
			delete(c.cache, k)
		}
	}
	c.mu.Unlock()
}

// CheckOwnerSubscriptionOnly checks whether the router owner holds an active Pro Max
// subscription without applying the owner's device binding lock (used for authorized
// remote engineers and temporary support passes).
func (c *Checker) CheckOwnerSubscriptionOnly(ctx context.Context, ownerUID string) Decision {
	return c.checkInternal(ctx, ownerUID, "", false, "", "", false)
}

func (c *Checker) CheckAccess(
	ctx context.Context,
	uid string,
	email string,
	emailVerified bool,
	rsaLicenseToken string,
	deviceID string,
) Decision {
	return c.checkInternal(ctx, uid, email, emailVerified, rsaLicenseToken, deviceID, true)
}

func (c *Checker) checkInternal(
	ctx context.Context,
	uid string,
	email string,
	emailVerified bool,
	rsaLicenseToken string,
	deviceID string,
	enforceDeviceBinding bool,
) Decision {
	cleanUID := strings.TrimSpace(uid)
	cleanEmail := strings.ToLower(strings.TrimSpace(email))
	cleanDeviceID := strings.ToUpper(strings.TrimSpace(deviceID))
	nowTime := c.now()
	nowMs := nowTime.UnixMilli()

	// 1. Super Admin allowlist (matches AdminAuthPolicy, requires verified email claim)
	if emailVerified && isAdminEmail(cleanEmail) {
		return Decision{
			Allowed:   true,
			Tier:      "ENTERPRISE",
			Source:    "ADMIN_POLICY",
			CheckedAt: nowTime,
		}
	}

	// 2. Cryptographic RSA-2048 token passed in header (zero Firestore round-trip).
	// Do NOT cache under cleanUID so a device-bound token never authorizes a different device.
	cleanToken := strings.TrimSpace(rsaLicenseToken)
	if cleanToken != "" && c.rsaPubKey != nil {
		if dec, ok := c.verifyRSALicense(cleanToken, deviceID, nowMs, nowTime); ok {
			return dec
		}
	}

	// 3. Check 5-minute positive / 30s negative in-memory cache with disjoint prefixes
	// so X-Sam-Device-Id can never collide with CheckOwnerSubscriptionOnly entries.
	cKey := ""
	if cleanUID != "" {
		if enforceDeviceBinding {
			cKey = boundCacheKey(cleanUID, cleanDeviceID)
		} else {
			cKey = ownerOnlyCacheKey(cleanUID)
		}
		c.mu.RLock()
		entry, ok := c.cache[cKey]
		c.mu.RUnlock()
		if ok && nowTime.Before(entry.expiresAt) {
			return entry.decision
		}
	}

	if c.store == nil || cleanUID == "" {
		return Decision{
			Allowed:   false,
			Tier:      "FREE",
			Source:    "NO_STORE",
			Reason:    "ميزة ربط الراوتر والدخول عن بُعد حصرية لمشتركي الباقة الشاملة Pro Max فقط.",
			CheckedAt: nowTime,
		}
	}

	// 4. Firestore users/{uid}/subscription/status
	sub, err := c.store.GetUserSubscription(ctx, cleanUID)
	if err == nil && sub != nil && sub.IsActive && isEnterpriseTier(sub.Tier) {
		isTrial := sub.IsTrial || strings.EqualFold(strings.TrimSpace(sub.Source), "ADMIN_TRIAL_7D")
		graceLimitMs := int64(0)
		if sub.ExpirationEpochMs > 0 {
			if isTrial {
				// Strict 7-day Admin Trial rule: zero extra grace period after expirationEpochMs.
				graceLimitMs = sub.ExpirationEpochMs
			} else {
				graceLimitMs = sub.ExpirationEpochMs + (offlineGraceDays * dayMs)
			}
		}
		if sub.ExpirationEpochMs <= 0 || nowMs <= graceLimitMs {
			if enforceDeviceBinding {
				if devDec, ttl, blocked := c.checkDeviceBinding(ctx, cleanUID, cleanDeviceID, nowTime); blocked {
					c.putCache(cKey, devDec, ttl, nowTime)
					return devDec
				}
			}
			sourceTag := "FIRESTORE_SUBSCRIPTION"
			if isTrial {
				sourceTag = "ADMIN_TRIAL_7D"
			}
			dec := Decision{
				Allowed:   true,
				Tier:      sub.Tier,
				Source:    sourceTag,
				CheckedAt: nowTime,
			}
			c.putCache(cKey, dec, c.cacheTTL, nowTime)
			return dec
		}
	}

	// 5. Firestore redeemed activation_vouchers
	vouchers, vErr := c.store.ListUsedVouchersByUID(ctx, cleanUID)
	if vErr == nil {
		for _, v := range vouchers {
			if v.Status != "USED" || !isEnterpriseTier(v.Tier) || v.UsedAtEpochMs <= 0 {
				continue
			}
			months := int64(v.DurationMonths)
			if months <= 0 {
				months = 1
			}
			expiryMs := v.UsedAtEpochMs + (months * 30 * dayMs) + (offlineGraceDays * dayMs)
			if nowMs <= expiryMs {
				if enforceDeviceBinding {
					if devDec, ttl, blocked := c.checkDeviceBinding(ctx, cleanUID, cleanDeviceID, nowTime); blocked {
						c.putCache(cKey, devDec, ttl, nowTime)
						return devDec
					}
				}
				dec := Decision{
					Allowed:   true,
					Tier:      v.Tier,
					Source:    "RESELLER_VOUCHER",
					CheckedAt: nowTime,
				}
				c.putCache(cKey, dec, c.cacheTTL, nowTime)
				return dec
			}
		}
	}

	// Cache denied result briefly (30s) so newly activated users don't get stuck for 5 minutes
	denied := Decision{
		Allowed:   false,
		Tier:      "FREE",
		Source:    "EXPIRED_OR_FREE",
		Reason:    "ميزة ربط الراوتر والدخول عن بُعد حصرية لمشتركي الباقة الشاملة Pro Max فقط. يرجى الترقية للمتابعة.",
		CheckedAt: nowTime,
	}
	if err != nil && !errors.Is(err, firestore.ErrNotFound) {
		denied.Reason = "تعذر التحقق من حالة الاشتراك حالياً؛ حاول مرة أخرى."
		c.putCache(cKey, denied, 10*time.Second, nowTime)
	} else {
		c.putCache(cKey, denied, negativeCacheTTL, nowTime)
	}
	return denied
}

func (c *Checker) checkDeviceBinding(ctx context.Context, cleanUID, cleanUpperDeviceID string, nowTime time.Time) (Decision, time.Duration, bool) {
	if c.store == nil {
		return Decision{}, 0, false
	}
	binding, err := c.store.GetDeviceBinding(ctx, cleanUID)
	if err != nil {
		if errors.Is(err, firestore.ErrNotFound) {
			// Backward-compatible grace: users without a device_binding doc yet remain allowed.
			return Decision{}, 0, false
		}
		// Fail closed on transient/infrastructure Firestore errors with a short negative cache.
		return Decision{
			Allowed:   false,
			Tier:      "FREE",
			Source:    "DEVICE_BINDING_ERROR",
			Reason:    "تعذر التحقق من قفل الجهاز حالياً؛ حاول مرة أخرى بعد لحظات.",
			CheckedAt: nowTime,
		}, transientErrorCacheTTL, true
	}
	if binding == nil || len(binding.BoundDeviceIDs) == 0 {
		return Decision{}, 0, false
	}
	if cleanUpperDeviceID == "" {
		return Decision{
			Allowed:   false,
			Tier:      "FREE",
			Source:    "DEVICE_MISMATCH",
			Reason:    "معرّف الجهاز مفقود؛ هذا الاشتراك مرتبط بجهاز آخر.",
			CheckedAt: nowTime,
		}, negativeCacheTTL, true
	}
	for _, bound := range binding.BoundDeviceIDs {
		if strings.EqualFold(strings.TrimSpace(bound), cleanUpperDeviceID) {
			return Decision{}, 0, false
		}
	}
	return Decision{
		Allowed:   false,
		Tier:      "FREE",
		Source:    "DEVICE_MISMATCH",
		Reason:    "هذا الاشتراك مرتبط بجهاز آخر. افتح شاشة الاشتراك لنقل الاشتراك إلى هذا الجهاز.",
		CheckedAt: nowTime,
	}, negativeCacheTTL, true
}

func (c *Checker) putCache(key string, dec Decision, ttl time.Duration, now time.Time) {
	if key == "" {
		return
	}
	c.mu.Lock()
	if len(c.cache) >= maxCacheEntries {
		for k, entry := range c.cache {
			if !now.Before(entry.expiresAt) {
				delete(c.cache, k)
			}
		}
		if len(c.cache) >= maxCacheEntries {
			toDelete := len(c.cache) - (maxCacheEntries / 2)
			for k := range c.cache {
				delete(c.cache, k)
				toDelete--
				if toDelete <= 0 {
					break
				}
			}
		}
	}
	c.cache[key] = cacheEntry{
		decision:  dec,
		expiresAt: now.Add(ttl),
	}
	c.mu.Unlock()
}

func (c *Checker) verifyRSALicense(rawToken, deviceID string, nowMs int64, nowTime time.Time) (Decision, bool) {
	parts := strings.Split(rawToken, ".")
	if len(parts) != 2 {
		return Decision{}, false
	}
	payloadBytes, err := decodeBase64Flexible(parts[0])
	if err != nil {
		return Decision{}, false
	}
	sigBytes, err := decodeBase64Flexible(parts[1])
	if err != nil {
		return Decision{}, false
	}

	sum := sha256.Sum256(payloadBytes)
	if err := rsa.VerifyPKCS1v15(c.rsaPubKey, crypto.SHA256, sum[:], sigBytes); err != nil {
		return Decision{}, false
	}

	var payload rsaLicensePayload
	if err := json.Unmarshal(payloadBytes, &payload); err != nil {
		return Decision{}, false
	}
	tier := strings.ToUpper(strings.TrimSpace(payload.Tier))
	if !isEnterpriseTier(tier) {
		return Decision{}, false
	}

	tokenDev := strings.TrimSpace(payload.DeviceID)
	reqDev := strings.TrimSpace(deviceID)
	isWildcard := tokenDev == "*" || strings.EqualFold(tokenDev, "ALL")
	if !isWildcard {
		if reqDev == "" || !strings.EqualFold(tokenDev, reqDev) {
			return Decision{}, false
		}
	}

	if payload.ExpirationEpochMs != nil && *payload.ExpirationEpochMs > 0 {
		graceEnd := *payload.ExpirationEpochMs + (offlineGraceDays * dayMs)
		if nowMs > graceEnd {
			return Decision{}, false
		}
	}

	return Decision{
		Allowed:   true,
		Tier:      tier,
		Source:    "RSA_OFFLINE_TOKEN",
		CheckedAt: nowTime,
	}, true
}

func isAdminEmail(cleanLowerEmail string) bool {
	if cleanLowerEmail == "" {
		return false
	}
	sum := sha256.Sum256([]byte(cleanLowerEmail))
	hexSum := hex.EncodeToString(sum[:])
	_, ok := adminEmailSHA256[hexSum]
	return ok
}

func isEnterpriseTier(tier string) bool {
	return strings.ToUpper(strings.TrimSpace(tier)) == "ENTERPRISE"
}

func parseRSAPublicKey(b64 string) (*rsa.PublicKey, error) {
	der, err := decodeBase64Flexible(b64)
	if err != nil {
		return nil, err
	}
	pub, err := x509.ParsePKIXPublicKey(der)
	if err != nil {
		return nil, err
	}
	rsaPub, ok := pub.(*rsa.PublicKey)
	if !ok {
		return nil, errors.New("not an RSA public key")
	}
	return rsaPub, nil
}

func decodeBase64Flexible(s string) ([]byte, error) {
	cleaned := strings.NewReplacer("\n", "", "\r", "", " ", "").Replace(strings.TrimSpace(s))
	if out, err := base64.StdEncoding.DecodeString(cleaned); err == nil {
		return out, nil
	}
	if out, err := base64.RawStdEncoding.DecodeString(cleaned); err == nil {
		return out, nil
	}
	if out, err := base64.URLEncoding.DecodeString(cleaned); err == nil {
		return out, nil
	}
	return base64.RawURLEncoding.DecodeString(cleaned)
}

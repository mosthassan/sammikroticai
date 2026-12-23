# خطة تنفيذ: التوليد اليدوي للسكربت (خطوة واحدة لـ v6 و v7) + بطاقة تفعيل الوصول عن بُعد للسوبر أدمن — SamMikrotik

- **تاريخ الخطة:** `2026-12-23`
- **نقطة البداية (Baseline):** `fb4b60a` (`origin/main`)
- **الإصدار المستهدف:** `versionCode = 21`, `versionName = "9.2"` *(أو إبقاء `20 / 9.1` إذا لم يُرفع بعد)*
- **القرار المعتمد من المالك:**
  - **الخيار (1) لـ RouterOS v7 (`WireGuard`):** توليد زوج مفاتيح WireGuard مؤقتاً في الذاكرة وتضمين `private-key` داخل السكربت الجاهز ليصبح التفعيل **خطوة واحدة بلصقة واحدة في WinBox Terminal تماماً مثل v6** (مع عدم حفظ أو تسجيل `private-key` على السيرفر إطلاقاً).
  - **واجهتان متكاملتان:** زر للمالك البعيد داخل `RemoteAccessSettingsCard` + بطاقة مخصصة للسوبر أدمن داخل `AdminDashboardScreen`.

---

## 0) قيود إلزامية (Must Preserve)
1. **ممنوع تعديل** النواة المحاسبية المحمية (`LedgerWriter`, `PostingRules`, `LedgerInvariants`, `AccountConstants`, `ExchangeRateResolver`) أو مخطط **Room v6** (`app/schemas`) أو قواعد **`firestore.rules`**.
2. **الحفاظ على ثوابت البوابة السحابية:** `wss://relay.samtecai.com`، المنفذ الافتراضي `8728`، منفذ WinBox `8291` داخل `sam_cloud` فقط، و`WG_SERVER_PUBLIC_KEY` من `.env`.
3. **أمان المفاتيح والـ R8:** عدم حفظ أو طباعة أي `private-key` للراوتر في السجلات أو `routers.json` أو Firestore، والحفاظ على `@Keep` و`@Config(sdk = [34])`.
4. **مزامنة إصلاحين مطبّقين فعلياً على خادم Vultr** (القسم 1 أدناه) وحذف ملف الخطة المضاف بالخطأ داخل المستودع `public/assets/aistudio/PHASE33_FFFB8B0_CRITICAL_FIXES_PLAN_53ddcae0.md`.

---

## 1) مزامنة إصلاحات السيرفر الحيّة + تحسين استقرار المهلات (`cloud-relay/`)

1. **`cloud-relay/internal/winbox/bridge.go:81`:**
   - استبدال `dial = d.DialContext` بـ:
     ```go
     dial = func(ctx context.Context, addr string) (net.Conn, error) {
         return d.DialContext(ctx, "tcp", addr)
     }
     ```
2. **`cloud-relay/deploy/accel-ppp.conf`:**
   - وضع **`chap-secrets` قبل `ippool`** في قسم `[modules]` حتى يحصل كل راوتر RouterOS v6 (SSTP) على عنوانه الثابت `100.96.0.x` المسجل في `routers.json` بدلاً من عناوين `100.96.1.x` الديناميكية.
3. **تحسين المهلات لتناسب Starlink وشبكات الجوال (`cloud-relay/internal/gateway/server.go` و`cloud-relay/internal/config/config.go`):**
   - رفع مهلة فحص الحالة `/status` (`dialCtx`) من `3 * time.Second` إلى **`8 * time.Second`**.
   - تغيير القيمة الافتراضية لـ `IDLE_TIMEOUT_SEC` في `config.go` من `300` (5 دقائق) إلى **`900` (15 دقيقة)** لتجنّب قطع الجلسة عند تنقّل المستخدم بين التطبيقات.

---

## 2) التوليد اليدوي بنقرة واحدة (v6 SSTP + v7 WireGuard بمفتاح مؤقت)

### أ. مساعد توليد مفاتيح WireGuard (`cloud-relay/internal/gateway/wgkeys.go` أو داخل `server.go`)
- الصورة النهائية لـ `sam-relay` (`alpine:3.20`) تحتوي أصلاً على حزمة **`wireguard-tools`** (`wg`).
- إضافة دالة قابلة للحقن للاختبار `GenerateWGKeypair func() (privateKey, publicKey string, err error)` ضمن `Dependencies`:
  - الافتراضي يشغّل: `wg genkey` ثم يمرّر الناتج إلى `wg pubkey` عبر `stdin`.
  - تُرجع `(privKey, pubKey)` في الذاكرة فقط وتُمسح/لا تُخزّن ولا تُطبع في `Logger` أبداً.

### ب. تحديث `handlePair` و`buildProvisioningScript` (`cloud-relay/internal/gateway/server.go`)
1. إضافة حقل اختياري في طلب `POST /v1/pair`:
   - `GenerateScriptKeys bool` (`json:"generateScriptKeys"`).
2. إذا كان `req.Protocol == "WIREGUARD"` و`strings.TrimSpace(req.WGPublicKey) == ""` و`req.GenerateScriptKeys == true`:
   - توليد `(clientPriv, clientPub)` عبر `s.deps.GenerateWGKeypair()`.
   - تمرير **`clientPub` فقط** إلى `s.deps.Registry.PairRouter(...)` و`UpsertCloudRouter(...)`.
   - تمرير `clientPriv` إلى `buildProvisioningScript(rec, clientPriv)` لإضافة **`private-key="<clientPriv>"`** في أمر إنشاء واجهة `sam_cloud`:
     ```routeros
     /interface wireguard add name=sam_cloud private-key="<CLIENT_PRIV_KEY>" comment="SamMikrotik Cloud"
     ```
     *(وإذا كان `clientPriv == ""` يبقى الأمر كما هو بدون `private-key` للربط التلقائي المحلي الحالي.)*
3. إرجاع `routerOsScript` + `routerId` + `tunnelIp` + `protocol` في استجابة JSON كما هي (مع **عدم** إرسال `clientPriv` كحقل مخزّن في أي سجل أو قاعدة بيانات).
4. توليد `routerId` عشوائي بصيغة `rtr_<16hex>` في الخادم تلقائياً إذا أرسله المستدعي فارغاً.

---

## 3) نقاط السوبر أدمن الجديدة في `cloud-relay` (`server.go` + `config.go`)

1. **`cloud-relay/internal/config/config.go`:**
   - إضافة `AdminEmails []string` تُقرأ من متغير البيئة `ADMIN_EMAILS` (الافتراضي: `mosthassan.ye@gmail.com,mosthassan.ye4@gmail.com`).
2. **دالة تحقق `isAdminUser(user auth.VerifiedUser) bool`:**
   - تشترط **`user.EmailVerified == true`** وأن يكون `strings.ToLower(strings.TrimSpace(user.Email))` ضمن `AdminEmails`.
3. **نقطة `POST /v1/admin/pair` (سوبر أدمن فقط — `403` لغيره):**
   - Body:
     ```json
     {
       "targetUid": "optional-firebase-uid",
       "targetEmail": "customer@gmail.com",
       "routerName": "اسم الشبكة",
       "protocol": "SSTP",
       "wgPublicKey": "",
       "generateScriptKeys": true
     }
     ```
   - الخطوات:
     1. التحقق من Firebase ID Token + `isAdminUser(user)` (وإلا `403`).
     2. تحديد `ownerUid`: إذا كان `targetUid` فارغاً، جلب `UID` الحقيقي عبر Firebase Auth/Firestore (`users` query على `email == targetEmail`). *(ملاحظة: إضافة دالة `FindUserUIDByEmail(ctx, email)` في `internal/firestore/client.go`.)*
     3. التحقق من اشتراك `ownerUid` عبر `CheckOwnerSubscriptionOnly` (يجب أن يكون `Pro Max` — أو إرجاع `402` مع رسالة عربية واضحة).
     4. توليد `routerId = "rtr_" + 16hex`، وإذا كان `WIREGUARD` و`wgPublicKey == ""` توليد `(clientPriv, clientPub)`.
     5. استدعاء `s.deps.Registry.PairRouter(...)` لتسجيل الراوتر في `routers.json` وتحديث `wg0` أو `chap-secrets` فوراً.
     6. مزامنة `users/{ownerUid}/cloud_routers/{routerId}` في Firestore عبر `UpsertCloudRouter`.
     7. تسجيل سطر log مختصر **بدون أي أسرار** (admin email + targetUid + routerId + protocol).
     8. إرجاع:
        ```json
        {
          "routerId": "rtr_...",
          "ownerUid": "...",
          "routerName": "...",
          "protocol": "SSTP",
          "tunnelIp": "100.96.0.x",
          "routerOsScript": "..."
        }
        ```
4. **نقطة `GET /v1/admin/routers` (سوبر أدمن فقط):**
   - تُرجع قائمة الراوترات المربوطة بدون أي أسرار (`routerId`, `ownerUid`, `routerName`, `protocol`, `tunnelIp`, `updatedAtEpochMs`) لتسهيل المتابعة من لوحة المسؤول.

---

## 4) واجهات تطبيق الأندرويد (`app/`)

### أ. دوال الاتصال الجديدة في `RemoteAccessProvisioner.kt`
1. إضافة `@Keep data class ManualProvisioningScriptResult(val routerId: String, val ownerUid: String, val routerName: String, val protocol: CloudTunnelProtocol, val tunnelIp: String, val routerOsScript: String)`.
2. إضافة **`generateManualScriptForOwner(relayWsEndpoint, routerName, protocol): Result<ManualProvisioningScriptResult>`** تستدعي `POST /v1/pair` مع `generateScriptKeys = true` و`routerId = ""`.
3. إضافة **`adminPairRouterForCustomer(relayWsEndpoint, targetEmail, targetUid, routerName, protocol): Result<ManualProvisioningScriptResult>`** تستدعي `POST /v1/admin/pair` مع `generateScriptKeys = true`.

### ب. خيار المالك في `RemoteAccessSettingsCard.kt`
- بجانب زر التفعيل التلقائي المحلي، إضافة زر واضح:
  - **«بعيد عن الشبكة؟ توليد سكربت يدوي (WinBox)»**
  - يفتح `ModalBottomSheet` / `AlertDialog` لاختيار:
    - **`RouterOS v6 (SSTP)`** أو **`RouterOS v7 (WireGuard)`** + اسم الراوتر.
  - بعد التوليد يعرض:
    - **`routerId` (`rtr_...`)** مع زر نسخ.
    - مربع `Monospace` يعرض **السكربت النهائي الجاهز للصق في Terminal داخل WinBox**.
    - زر **«نسخ السكربت»** + زر **«مشاركة عبر واتساب»** (`WhatsAppDispatcher`).

### ج. بطاقة السوبر أدمن الجديدة في `AdminDashboardScreen.kt` (مكوّن منفصل `AdminRemotePairingCard.kt`)
- تُعرض داخل تبويب **«المشتركون وحالة الحسابات»** (أو قسم واضح في لوحة المسؤول):
  - **عنوان البطاقة:** *«تفعيل وصول عن بُعد لعميل (RouterOS v6 / v7)»*
  - الحقول:
    - بريد العميل (`targetEmail`) — مع تعبئة سريعة عند الضغط من بطاقة مشترك!
    - اسم الشبكة / الراوتر (`routerName`).
    - شريحتا اختيار: **`RouterOS v6 (SSTP)`** / **`RouterOS v7 (WireGuard)`**.
  - زر **«توليد وتفعيل الحساب على السيرفر»**.
  - بعد النجاح يعرض `routerId` + `tunnelIp` + السكربت الجاهز مع زر **«نسخ السكربت»** وزر **«إرسال للعميل عبر واتساب»** (`WhatsAppDispatcher`).
  - إظهار رسائل الخطأ القادمة من السيرفر بوضوح (`402` اشتراك غير مفعّل، `403` غير مصرح، `404` العميل غير مسجل).

---

## 5) الاختبارات والتحقق والنشر

1. **اختبارات Go (`cloud-relay/internal/gateway/server_test.go`):**
   - `POST /v1/pair` مع `protocol: "WIREGUARD"`, `wgPublicKey: ""`, `generateScriptKeys: true` يدرج `private-key=` في السكربت ويسجّل **`publicKey` فقط** في `Registry`.
   - `POST /v1/admin/pair` يرفض غير الأدمن (`403`)، ويرفض إيميل أدمن غير موثّق (`EmailVerified == false`)، وينشئ الراوتر للعميل المستهدف `Pro Max` بنجاح، ويرجع `402` إذا كان العميل مجانياً.
   - `GET /v1/admin/routers` يرجع القائمة بدون أي أسرار (`sstpSecret`, `socksPassword`).
2. **اختبارات Android (`@Config(sdk = [34])`):**
   - تحليل استجابة `ManualProvisioningScriptResult` وإرسال الحقول الصحيحة.
   - بقاء `versionCode` وجميع ثوابت `wss://relay.samtecai.com` والمنفذ `8728` وRoom v6 والنظام المحاسبي دون تغيير.
3. **أوامر البناء والرفع:**
   - `gradle :app:testDebugUnitTest` + `gradle :app:bundleRelease`
   - بعد الرفع إلى GitHub: مراجعتنا ثم سحب التحديث على Vultr + `go test ./...` + إعادة بناء `sam-relay` (`--no-deps`) + إعادة تشغيل `sam-accel-ppp` فقط إذا تغيّر `accel-ppp.conf`.

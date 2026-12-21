# الخطة الموحّدة الشاملة (v2): الإصلاحات العاجلة + دخول الفنيين عن بُعد + WinBox للابتوب + قفل الجهاز + لوحة المسؤول — SamMikrotik

- **تاريخ التحديث:** `2026-12-21`
- **الإصدار الحالي المنشور على Google Play:** `versionCode = 19`, `versionName = "9.0"`
- **الإصدار المستهدف بعد تنفيذ هذه الخطة:** `versionCode = 20`, `versionName = "9.1"`
- **نقطة البداية في الكود (Baseline):** `V19` / `origin/main` (بعد `0128afc`)
- **النطاق الكامل لهذه الوثيقة (5 محاور موحّدة في تحديث واحد):**
  1. **إصلاحان عاجلان P0 من الإنتاج الحي:** منع تصادم `default-router-1` + تمرير `8291` داخل النفق فقط، وإصلاح خلل `*_at_*` في مطابقة البريد إلى Firebase UID (حالة العميل محمد الجبري).
  2. **دخول الفنيين عن بُعد (Remote Engineer Access) + رابط WinBox مؤقت للابتوب (`winbox.samtecai.com:<port>`).**
  3. **قفل الجهاز المعتمد للاشتراك (`Device-Bound Subscription`):** الحد الافتراضي **جهاز واحد (`1`) لكلا الباقتين `Pro` و`Pro Max`** + نقل ذاتي كل 30 يوماً بوقت سيرفر Google + تحكم كامل للسوبر أدمن (`Reset` و`1↔2`).
  4. **إصلاح لوحة المسؤول الحيّة (صورة `v19/9.0`) + الرتوش الثلاثة الصغيرة المتبقية من `0128afc`.**
  5. **خطة الاختبارات (`Android` + `Go`) وخطوات النشر الكاملة (Firebase + Vultr + DNS + Play Store).**

> [!IMPORTANT]
> **ملاحظة للوكيل المنفّذ في Google Studio:**
> هذه الوثيقة **تلغي وتستبدل** النسخة السابقة من `DEVICE_BOUND_SUBSCRIPTION_AND_ADMIN_UI_PLAN.md` وتدمج كل المطلوب في خطة واحدة متكاملة. لا تتجاوز أي قيد في القسم **(0)**.

---

## 0) القيود الإلزامية الثابتة (Must Preserve)

1. **ممنوع تعديل** النواة المحاسبية المحمية (`LedgerWriter`, `PostingRules`, `LedgerInvariants`, `AccountConstants`, `ExchangeRateResolver`) أو مخطط قاعدة البيانات **Room v6** (`app/schemas`).
2. **الحفاظ على ثوابت بوابة الوصول عن بُعد الإنتاجية (`cloud-relay`):**
   - رابط البوابة: `wss://relay.samtecai.com`
   - المنفذ الافتراضي لـ RouterOS API: `8728` (بدون تغليف TLS على `8728` لأن النفق مشفّر بـ WireGuard/SSTP + WSS).
   - قراءة `WG_SERVER_PUBLIC_KEY` من متغيرات البيئة (`.env`) دائماً بدون أي قيمة ثابتة خاطئة.
   - الحفاظ على `build.network: host` في إعدادات Docker.
   - **لا تُعيد** أبداً `sammikrotik.com` أو `8729` كقيمة افتراضية.
3. **أمان R8 Full Mode والاختبارات:**
   - إبقاء `@Keep` و`@JsonClass(generateAdapter = true)` على جميع نماذج JSON/Firestore/DTO الجديدة والمعدّلة.
   - إبقاء `@Config(sdk = [34])` على جميع اختبارات Robolectric الجديدة والمعدّلة.
4. **رقم الإصدار:** رفع `app/build.gradle.kts` إلى **`versionCode = 20`** و**`versionName = "9.1"`** (لا تُعده إلى `18` أو `12`).
5. **أمان مفاتيح التشغيل:** لا تُضِف أي `.env` أو `firebase-sa.json` أو مفاتيح خاصة إلى Git.

---

## 1) المحور الأول — إصلاحان عاجلان P0 من الإنتاج الحي

### 1.1 إصلاح تصادم `default-router-1` + تجهيز منفذ WinBox (`8291`) داخل النفق فقط

- **الخلل المرصود في صورة العميل:** ظهور الخطأ `فشل الاتصال بالراوتر (default-router-1:8728) ... رفضت البوابة السحابية المصادقة (403)`.
- **السبب الجذري:**
  - الملف `app/src/main/java/com/example/data/network/remote/RemoteAccessProvisioner.kt` (الأسطر `210-212`) يستخدم:
    ```kotlin
    val routerId = sanitizeRouterId(
        profile.cloudRouterId.ifBlank { profile.id }.ifBlank { UUID.randomUUID().toString() }
    )
    ```
  - وبما أن البروفايل المحلي الافتراضي يحمل `profile.id = "default-router-1"`، يتم إرسال `"default-router-1"` إلى `cloud-relay` عند أول إقران، فيحصل تصادم عالمي بين أكثر من شبكة/مستخدم على نفس المعرّف!
- **الإصلاح المطلوب:**
  1. **في `RemoteAccessProvisioner.kt` (الأسطر `210-212`):**
     - إذا كان `profile.cloudRouterId` فارغاً (أول إقران سحابي)، **لا تستخدم `profile.id` أبداً**! ولّد معرّفاً فريداً عالمياً دائماً:
       ```kotlin
       val rawRouterId = profile.cloudRouterId.trim().takeIf {
           it.isNotBlank() && !it.equals("default-router-1", ignoreCase = true)
       } ?: ("rtr_" + UUID.randomUUID().toString().replace("-", "").take(16))
       val routerId = sanitizeRouterId(rawRouterId)
       ```
     - إذا كان البروفايل مربوطاً مسبقاً بـ `cloudRouterId` صالح ومختلف عن `default-router-1`، أبقِه كما هو عند إعادة الإقران.
     - تحقق أيضاً من أن قاعدة الجدار الناري التي يولّدها التطبيق في `RemoteAccessProvisioner.kt` تتضمن منفذ `8291` (`dst-port=8728,8729,8291,<socksPort>`) من `in-interface=sam_cloud src-address=100.96.0.1/32` فقط (comment: `sam_cloud_winbox_allow` أو ضمن نفس قاعدة `SamMikrotik Cloud Relay`) وتُفعّل خدمة `/ip/service/set winbox disabled=no`.
  2. **في `cloud-relay/internal/gateway/server.go` (`buildProvisioningScript`, الأسطر `462-465`):**
     - تعديل السطر `462` لإضافة `8291`:
       ```go
       b.WriteString(fmt.Sprintf("/ip firewall filter add chain=input in-interface=sam_cloud src-address=%s/32 protocol=tcp dst-port=8728,8729,8291,%d action=accept place-before=0 comment=\"SamMikrotik Cloud Relay\"\n",
           srvIP, rec.SocksPort))
       ```
     - إضافة السطر التالي مباشرة بعد تفعيل خدمة `api`:
       ```go
       b.WriteString("/ip service set winbox disabled=no\n")
       ```
     - *(ضمان أمني: يظل منفذ `8291` مغلقاً تماماً عن الإنترنت العام `WAN` ولا يقبل الاتصال إلا عبر نفق `sam_cloud` من `100.96.0.1/32` فقط.)*

### 1.2 إصلاح خلل مطابقة البريد `*_at_*` إلى Firebase UID (حالة محمد الجبري)

- **الخلل المرصود في صورة لوحة المسؤول:** العميل `محمد الجبري (m780914129@gmail.com)` ظهر لديه `الهاتف: لم يتزامن بعد` وظلت شاشة العميل تعرض `حصري Pro Max` لأن التفعيل ذهب إلى وثيقة بمعرّف إيميل مُعقّم (`m780914129_at_gmail_com`) بدلاً من Firebase Auth UID الحقيقي.
- **السبب الجذري المؤكد في الكود:**
  1. `app/src/main/java/com/example/data/reseller/ResellerEmailUidResolver.kt` (الأسطر `48-54`): دالة `isValidFirebaseAuthUid` ترفض `@` و`/` والمسافات، لكنها **تقبل** `m780914129_at_gmail_com`!
  2. `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt` (الأسطر `653-699`): يبحث في `users_by_email` **قبل** `users` و`subscription_requests`.
- **الإصلاح المطلوب:**
  1. **في `ResellerEmailUidResolver.kt` (الأسطر `38-54`):**
     - إضافة فحص المعرّف المُعقّم القديم داخل `isLocalPlaceholderUid` أو دالة مساعدة `isLegacySanitizedEmailId(clean: String)`:
       ```kotlin
       private fun isLegacySanitizedEmailId(clean: String): Boolean {
           val lower = clean.lowercase(Locale.US)
           return lower.contains("_at_") && (lower.contains("_dot_") || lower.contains("."))
       }
       ```
       وإرجاع `false` من `isValidFirebaseAuthUid(candidate)` إذا كان `isLegacySanitizedEmailId(clean)` صحيحاً، والتعامل معه كـ `UidCandidate.LocalPlaceholderOnly` في `extractUidFromUsersByEmailDoc` حتى لا يُعتمد كـ UID سحابي أبداً!
  2. **في `FirestoreSyncManager.kt` (`resolveUserUidByEmailOrUid`, الأسطر `653-699`):**
     - إعادة ترتيب أولوية البحث لتصبح:
       1. `users` باستعلام `email == emailLower` (أولوية قصوى لأنه يحمل Firebase Auth UID الحقيقي مباشرة كـ `docId`).
       2. `subscription_requests` باستعلام `userEmail == emailLower`.
       3. `app_resellers` باستعلام `email == emailLower`.
       4. `users_by_email/{sanitizedKey}` (مع رفض `*_at_*` تلقائياً عبر التعديل أعلاه).
       5. `global_role_directory/{emailLower}`.
       6. `users_by_email/{emailLower}` (Legacy).
       7. المسح الكامل الاحتياطي على `users` (للتعامل مع اختلاف حالة الأحرف أو حقل `userEmail`).

---

## 2) المحور الثاني — دخول الفنيين عن بُعد + رابط WinBox مؤقت للابتوب

### 2.1 دخول الفني عن بُعد (Remote Engineer Access)

> **المشكلة التجارية:** مالك الشبكة يفعّل اشتراك `Pro Max` ويربط راوتره عن بُعد، ثم يحتاج فني صيانة للدخول من هاتفه (بحساب Google مختلف غير حساب المالك) لإصلاح مشكلة في الشبكة، **دون** أن يُسلّم المالك حسابه الشخصي في Google أو باسورد بريده للفني.

**الحل المعتمد (مساران آمنان ومتكاملان):**
1. **تصريح دعم مؤقت (`ENG-XXXX-XXXX`):** يولّده المالك بضغطة زر لمدة (`1` / `6` / `24` ساعة)، يشاركه عبر واتساب مع الفني مع **معرّف الراوتر (`routerId`)**، ويدخل الفني بحسابه في Google + اسم مستخدم/كلمة مرور الراوتر + كود التصريح، ويمكن للمالك **سحبه فوراً** بضغطة زر (تُغلق جلسات الفني النشطة لحظياً).
2. **فنيون دائمون بالإيميل (حتى 3 إيميلات):** يضيف المالك إيميلات Google الموثّقة لفنيّيه المعتمدين، فيدخلون مباشرة بدون كود مؤقت طالما اشتراك **المالك** `Pro Max` فعّال.

#### أ. تعديلات `cloud-relay` (Go)

1. **`cloud-relay/internal/registry/store.go`:**
   - إضافة بنية `SupportPass` وحقول التفويض إلى `RouterRecord` (مع `omitempty` للتوافق الكامل مع `routers.json` الحالي):
     ```go
     type SupportPass struct {
         CodeHash         string `json:"codeHash"`         // SHA-256 للكود (لا يُخزَّن النص الصريح على القرص!)
         Label            string `json:"label,omitempty"`  // مثل: "مهندس صيانة"
         CreatedAtEpochMs int64  `json:"createdAtEpochMs"`
         ExpiresAtEpochMs int64  `json:"expiresAtEpochMs"`
     }
     ```
     وإضافة الحقلين التاليين إلى `RouterRecord`:
     ```go
     AuthorizedEngineerEmails []string     `json:"authorizedEngineerEmails,omitempty"` // بحد أقصى 3 إيميلات lowercase
     ActiveSupportPass        *SupportPass `json:"activeSupportPass,omitempty"`        // تصريح واحد نشط كحد أقصى لكل راوتر
     ```
   - إضافة الدوال التالية على `*Store`:
     - `SetAuthorizedEngineers(ctx context.Context, routerID, ownerUID string, emails []string) (RouterRecord, error)` (ينظف، يزيل التكرار، يحول إلى lowercase، ويتحقق من `len <= 3` وصحة صيغة البريد).
     - `SetSupportPass(ctx context.Context, routerID, ownerUID, codeHash, label string, expiresAtEpochMs int64) (RouterRecord, error)` (تصريح واحد نشط لكل راوتر).
     - `RevokeSupportPass(ctx context.Context, routerID, ownerUID string) (RouterRecord, error)`.
     - `GetByID(routerID string) (RouterRecord, error)` (قراءة داخلية للتحقق متعدد الأدوار في البوابة).
     - `VerifySupportPass(rec RouterRecord, rawCode string, nowMs int64) bool` (مقارنة SHA-256 بزمن ثابت `subtle.ConstantTimeCompare` + فحص `nowMs <= rec.ActiveSupportPass.ExpiresAtEpochMs`).
   - توليد كود التصريح عبر `crypto/rand` بصيغة `ENG-XXXX-XXXX` من الأبجدية الآمنة غير الملتبسة **`23456789ABCDEFGHJKMNPQRSTUVWXYZ`**.

2. **`cloud-relay/internal/gateway/server.go`:**
   - **تعديل تتبع الجلسات:** ربط كل `ws.Conn` نشط بـ `(routerID, actorUID, accessRole)` حيث `accessRole` ∈ `{OWNER, SUPPORT_PASS, ENGINEER_EMAIL}` حتى يتم إغلاق جلسات `SUPPORT_PASS` فوراً عند استدعاء `DELETE /v1/routers/{routerId}/support-pass` (أو إغلاق جلسات الفني عند إزالة إيميله)!
   - **نقاط API الجديدة للمالك فقط (تتحقق من Firebase ID Token + App Check + `OwnerUID == user.UID` + اشتراك `Pro Max` + قفل جهاز المالك):**
     - `POST /v1/routers/{routerId}/support-pass`:
       - Body: `{"ttlHours": 1|6|24, "label": "..."}`
       - Response: `{"routerId": "...", "code": "ENG-XXXX-XXXX", "expiresAtEpochMs": 123..., "ttlHours": 6}`
     - `DELETE /v1/routers/{routerId}/support-pass`:
       - يُلغي التصريح + يغلق جميع اتصالات `WebSocket` المفتوحة بهذا التصريح فوراً، ويعيد `{"revoked": true, "closedSessions": N}`.
     - `PUT /v1/routers/{routerId}/engineers`:
       - Body: `{"emails": ["eng1@gmail.com", ...]}` (حد أقصى 3، lowercase، إزالة التكرار).
       - Response: `{"routerId": "...", "emails": [...]}`.
   - **إعادة هيكلة التحقق في `handleRouterStatus` (الأسطر `265-293`) و`handleTunnel` (الأسطر `328+`):**
     1. التحقق من **Firebase ID Token** (+ App Check) **أولاً** بدون فرض اشتراك المتصل أو قفل جهازه مسبقاً.
     2. استخراج `routerID` وجلب السجل عبر `s.deps.Registry.GetByID(routerID)` (إن لم يوجد → `404`).
     3. تحديد دور المتصل بالترتيب:
        - **الحالة (1) `OWNER`:** إذا كان `user.UID == rec.OwnerUID` → تحقق من اشتراك `Pro Max` **وقفل الجهاز** للمالك (`checkAccess(ctx, user.UID, ...)`).
        - **الحالة (2) `SUPPORT_PASS`:** إذا أرسل المتصل `X-Sam-Support-Pass` (أو query param `supportPass` عند تعذّر الهيدر) وكان الكود صالحاً وغير منتهٍ لهذا الراوتر → تحقق من **اشتراك `Pro Max` الخاص بالمالك (`rec.OwnerUID`) بدون فحص device_binding الخاص بالمالك** وبدون اشتراط اشتراك مدفوع على حساب الفني!
        - **الحالة (3) `ENGINEER_EMAIL`:** إذا كان `user.EmailVerified == true` وبريده (lowercase) موجوداً في `rec.AuthorizedEngineerEmails` → تحقق من **اشتراك `Pro Max` الخاص بالمالك (`rec.OwnerUID`) بدون فحص device_binding الخاص بالمالك**.
        - **خلاف ذلك:** إرجاع HTTP `403 Forbidden` برسالة عربية واضحة: *"ليس لديك صلاحية للوصول إلى هذا الراوتر. اطلب من مالك الشبكة كود تصريح فني (ENG-...) أو إضافة بريدك ضمن الفنيين المصرح لهم."*
     - **ملاحظة أمنية:** إذا فشل تحقق `OWNER` بسبب `DEVICE_MISMATCH`، يُرجَع `403` برسالة عدم تطابق الجهاز؛ وإذا كان اشتراك المالك منتهياً/مجانياً، يُرجَع `402 Payment Required`.

   - **تحديث `cloud-relay/internal/auth/`:** التأكد من استخراج حقل `email_verified` (`EmailVerified bool`) من Firebase ID Token في `VerifiedUser` (مهم جداً لمنع انتحال بريد غير موثّق في الحالة 3!).

#### ب. تعديلات تطبيق الأندرويد (دخول الفني)

1. **`RouterProfileModels.kt`:**
   - إضافة `@Keep` لحقول إعداد الفني (إن استُخدمت في بروفايل الفني): `val cloudSupportPass: String = ""` (مشفّر أو يُخزَّن في الذاكرة فقط حسب اختيار «تذكر»، **ويُفضّل عدم حفظ كود الدعم المؤقت بشكل دائم أو مسحه عند انتهاء صلاحيته**).
2. **`WebSocketTunnelSocket.kt`:**
   - دعم تمرير الهيدر الاختياري `X-Sam-Support-Pass` عند فتح اتصال WSS (وكذلك في `status` probe داخل `RemoteAccessProvisioner`).
   - عرض رسالة خطأ السيرفر القادمة مع HTTP `403` أو `402` بوضوح للمستخدم (بدلاً من رسالة عامة مبهمة).
3. **`RemoteAccessProvisioner.kt`:**
   - إضافة دوال المالك:
     - `createSupportPass(relayWsEndpoint, routerId, ttlHours, label): Result<SupportPassInfo>`
     - `revokeSupportPass(relayWsEndpoint, routerId): Result<Int>`
     - `updateAuthorizedEngineers(relayWsEndpoint, routerId, emails: List<String>): Result<List<String>>`
4. **`RemoteAccessSettingsCard.kt`:**
   - قسم جديد واضح عند تفعيل الربط السحابي (للمالك فقط):
     - **«منح صلاحية دخول لفني (كود مؤقت)»**: شرائح اختيار المدة (`ساعة` / `6 ساعات` / `24 ساعة`)، زر إنشاء الكود، عرض **`ENG-XXXX-XXXX`** + **`معرّف الراوتر (routerId)`** + عدّاد تنازلي للانتهاء، زر **«نسخ ومشاركة عبر واتساب»**، وزر **«إلغاء التصريح فوراً»**.
     - قسم قابل للطي **«فنيون دائمون بالإيميل (حتى 3)»**: إدخال حتى 3 إيميلات Google + زر حفظ.
5. **`RouterLoginScreen.kt` (تبويب `CLOUD`):**
   - إضافة حقل اختياري **«كود تصريح فني (اختياري)»** (يُعرض للعملاء أو الفنيين الذين يدخلون على راوتر مملوك لحساب آخر، مع تلميح `ENG-XXXX-XXXX`).
   - تمرير القيمة إلى فحص `status` واتصال `WebSocketTunnelSocket`.

---

### 2.2 رابط WinBox مؤقت للابتوب (`winbox.samtecai.com:<port>`)

> **الفكرة المعتمدة:** عند ضغط المالك على **«فتح رابط WinBox للابتوب»**، يفتح `cloud-relay` منفذاً عشوائياً مؤقتاً من النطاق **`30000..39999`** موجّهاً حصراً إلى `TunnelIP:8291` الخاص براوتر المالك، مع **قفل أول عنوان IP يتصل به (First-IP Lock)** وإغلاق تلقائي عند انتهاء المؤقّت أو إلغاء المالك.

#### أ. تعديلات `cloud-relay` (Go)

1. **`cloud-relay/internal/config/config.go`:**
   - إضافة الحقول ومتغيرات البيئة التالية إلى `Config` و`LoadFromEnv()`:
     ```go
     WinboxPublicHost string // WINBOX_PUBLIC_HOST (default: "winbox.samtecai.com")
     WinboxPortMin    int    // WINBOX_PORT_MIN (default: 30000)
     WinboxPortMax    int    // WINBOX_PORT_MAX (default: 39999)
     ```
2. **حزمة جديدة: `cloud-relay/internal/winbox/bridge.go` (+ `bridge_test.go`):**
   - كلاس/بنية `Manager`:
     - يدير **جلسة واحدة كحد أقصى لكل `routerId`** (عند إنشاء جلسة جديدة تُغلق السابقة تلقائياً).
     - يختار منفذاً متاحاً عشوائياً (بـ `crypto/rand` / محاولات ربط TCP) ضمن `[WinboxPortMin, WinboxPortMax]`.
     - **قفل أول عنوان IP (`First-IP Lock`):** أول اتصال TCP ناجح يُسجّل عنوان IP الخاص باللابتوب؛ أي اتصال لاحق من IP مختلف يُرفض ويُغلق فوراً.
     - **حد الاتصالات المتزامنة:** بحد أقصى **`3` اتصالات TCP متزامنة** لكل جلسة (يكفي لـ WinBox + فتح نوافذ إضافية من نفس الجهاز).
     - **مهلة الخمول:** `15 دقيقة` لكل اتصال TCP (`idleTimeout`).
     - **المؤقت الصارم (`Hard TTL`):** `time.AfterFunc` يغلق المستمع `net.Listener` وجميع الاتصالات المفتوحة تلقائياً فور انتهاء المدة (`1`/`6`/`24` ساعة).
     - التمرير الصارم: يتصل **فقط** بـ `rec.TunnelIP + ":8291"` (لا يسمح بأي هدف آخر أبداً).
     - **دالة `CloseAll()`:** لإغلاق كل المنافذ المفتوحة بنظافة عند إيقاف الخادم (graceful shutdown).
     - **قابلية الاختبار:** حقن `DialFunc func(ctx context.Context, addr string) (net.Conn, error)` حتى تُختبر الوحدة محلياً بدون نفق WireGuard حقيقي.
3. **`cloud-relay/internal/gateway/server.go`:**
   - حقن `Winbox *winbox.Manager` في `Dependencies`.
   - إضافة نقطتي API (للمالك فقط + اشتراك `Pro Max` + فحص `device_binding`):
     - `POST /v1/routers/{routerId}/winbox-session`:
       - Body: `{"ttlHours": 1|6|24}`
       - Response:
         ```json
         {
           "routerId": "rtr_...",
           "host": "winbox.samtecai.com",
           "port": 34218,
           "address": "winbox.samtecai.com:34218",
           "expiresAtEpochMs": 1766320000000,
           "firstIpLock": true
         }
         ```
     - `DELETE /v1/routers/{routerId}/winbox-session`:
       - يغلق المنفذ وجميع اتصالاته فوراً ويعيد `{"closed": true, "routerId": "..."}`.
   - *(مهم: عند إلغاء ربط راوتر `DELETE /v1/pair/{routerId}`، أغلق أي جلسة WinBox نشطة لنفس الراوتر تلقائياً.)*

#### ب. تعديلات تطبيق الأندرويد (`RemoteAccessSettingsCard.kt` + `RemoteAccessProvisioner.kt`)

1. إضافة `openWinboxSession(relayWsEndpoint, routerId, ttlHours)` و`closeWinboxSession(relayWsEndpoint, routerId)`.
2. داخل `RemoteAccessSettingsCard.kt`: قسم **«فتح رابط WinBox للابتوب (مؤقت)»**:
   - اختيار المدة (`ساعة` / `6 ساعات` / `24 ساعة`) وزر التفعيل.
   - عرض العنوان الجاهز للنسخ **`winbox.samtecai.com:<port>`** مع تنبيه واضح: *«يتقفل الرابط تلقائياً على أول جهاز لابتوب يتصل به، ويُغلق بعد انتهاء المدة.»*
   - أزرار: **«نسخ العنوان»**، **«مشاركة عبر واتساب»**، **«إغلاق الرابط الآن»**.

---

## 3) المحور الثالث — قفل الجهاز المعتمد للاشتراك (`Device-Bound Subscription`)

- **السياسة المعتمدة من المالك:**
  - الحد الافتراضي: **جهاز واحد (`1`) لكلا الباقتين `Pro` و`Pro Max`**.
  - نقل ذاتي آمن للعميل الشرعي: مرة واحدة كل **30 يوماً بوقت سيرفر Google** (`request.time.toMillis()`) يطرد الجهاز القديم لحظياً.
  - تحكم كامل للسوبر أدمن: عرض الجهاز المرتبط، زر **«فك ارتباط الجهاز (Reset)»**، وخيار **«السماح بجهازين (2) / إرجاع لجهاز واحد (1)»** لعميل محدد من لوحة المسؤول.

### 3.1 نموذج البيانات السحابي (`@Keep`)
المسار السحابي المحمي في Firestore: **`users/{uid}/subscription/device_binding`**

| الحقل | النوع | الوصف |
| :--- | :--- | :--- |
| `boundDeviceIds` | `List<String>` | بصمات الأجهزة المسموحة بصيغة `SAM-XXXX-XXXX-XXXX` (مرتبطة بـ `ANDROID_ID`). |
| `boundDeviceModels` | `Map<String, String>` | اسم/موديل كل جهاز للعرض (مثال: `{"SAM-...": "Samsung SM-S918B"}`). |
| `maxDevices` | `Int` | الافتراضي **`1`**. يرفعه السوبر أدمن فقط (`1`..`5`). |
| `boundAtEpochMs` | `Long` | وقت أول ربط (بالميلي ثانية). |
| `lastTransferAtEpochMs` | `Long` | وقت آخر نقل ذاتي للجهاز (`0` عند أول ربط). |
| `transferCount` | `Int` | عدد مرات النقل الذاتي (`0` عند أول ربط). |
| `updatedAtEpochMs` | `Long` | وقت آخر تحديث. |

**إضافات نماذج الكوتلن (`AdminSubscriptionModels.kt` / `SubscriptionModels.kt`):**
1. `@Keep data class SubscriptionDeviceBinding` + `@Keep data class DeviceLockConflictState(val boundDeviceModels: List<String>, val maxDevices: Int, val canSelfTransferNow: Boolean, val remainingCooldownDays: Int)`.
2. إضافة الحقول التالية إلى **`AdminSubscriberRecord`** و**`AdminCustomerInspectionResult`**:
   - `val boundDeviceIds: List<String> = emptyList()`
   - `val boundDeviceModels: Map<String, String> = emptyMap()`
   - `val maxDevices: Int = 1`
   - `val lastTransferAtEpochMs: Long = 0L`

### 3.2 قواعد الأمان الصارمة (`firestore.rules:98-102`)
استبدال قاعدة `match /users/{userId}/subscription/{docId}` الحالية (الأسطر `98-102`) بالقواعد المنفصلة التالية:

```js
    // 1a. Private User Subscription Status (Read by Owner or Admin, Written by Admin only)
    match /users/{userId}/subscription/status {
      allow read: if signedIn() && (request.auth.uid == userId || isSystemAdmin());
      allow write: if isSystemAdmin();
    }

    // 1a-2. Subscription Device Binding (Anti-Account-Sharing Lock)
    // Default maxDevices = 1. Client cannot delete, cannot raise maxDevices,
    // and can only replace/transfer a bound device once every 30 days by SERVER time.
    match /users/{userId}/subscription/device_binding {
      allow get: if signedIn() && (request.auth.uid == userId || isSystemAdmin());
      allow list, delete: if isSystemAdmin();

      allow create: if isSystemAdmin()
        || (
          signedIn()
          && request.auth.uid == userId
          && request.resource.data.keys().hasOnly([
            'boundDeviceIds', 'boundDeviceModels', 'maxDevices',
            'boundAtEpochMs', 'lastTransferAtEpochMs', 'transferCount', 'updatedAtEpochMs'
          ])
          && request.resource.data.maxDevices == 1
          && request.resource.data.boundDeviceIds is list
          && request.resource.data.boundDeviceIds.size() == 1
          && request.resource.data.boundDeviceIds[0] is string
          && request.resource.data.boundDeviceIds[0].size() >= 6
          && request.resource.data.boundDeviceIds[0].size() <= 40
          && request.resource.data.boundDeviceModels is map
          && request.resource.data.lastTransferAtEpochMs == 0
          && request.resource.data.transferCount == 0
          && request.resource.data.boundAtEpochMs is int
          && request.resource.data.boundAtEpochMs >= request.time.toMillis() - 300000
          && request.resource.data.boundAtEpochMs <= request.time.toMillis() + 300000
        );

      allow update: if isSystemAdmin()
        || (
          signedIn()
          && request.auth.uid == userId
          && request.resource.data.diff(resource.data).affectedKeys().hasOnly([
            'boundDeviceIds', 'boundDeviceModels', 'lastTransferAtEpochMs', 'transferCount', 'updatedAtEpochMs'
          ])
          && request.resource.data.maxDevices == resource.data.maxDevices
          && request.resource.data.boundAtEpochMs == resource.data.boundAtEpochMs
          && request.resource.data.boundDeviceIds is list
          && request.resource.data.boundDeviceIds.size() >= 1
          && request.resource.data.boundDeviceIds.size() <= resource.data.maxDevices
          && request.resource.data.boundDeviceModels is map
          && (
            // الحالة أ: إضافة جهاز جديد ضمن مقعد فارغ سمح به الأدمن (مثلاً maxDevices = 2)
            (
              resource.data.boundDeviceIds.size() < resource.data.maxDevices
              && request.resource.data.boundDeviceIds.hasAll(resource.data.boundDeviceIds)
              && request.resource.data.lastTransferAtEpochMs == resource.data.lastTransferAtEpochMs
              && request.resource.data.transferCount == resource.data.transferCount
            )
            // الحالة ب: نقل/استبدال جهاز بعد مرور 30 يوماً بوقت سيرفر Google (2,592,000,000 ms)
            || (
              request.time.toMillis() >= resource.data.boundAtEpochMs + 2592000000
              && request.time.toMillis() >= resource.data.lastTransferAtEpochMs + 2592000000
              && request.resource.data.lastTransferAtEpochMs is int
              && request.resource.data.lastTransferAtEpochMs >= request.time.toMillis() - 300000
              && request.resource.data.lastTransferAtEpochMs <= request.time.toMillis() + 300000
              && request.resource.data.transferCount == resource.data.transferCount + 1
            )
          )
        );
    }

    // Read-only fallback for collectionGroup admin queries on `subscription`
    match /{path=**}/subscription/{docId} {
      allow read: if isSystemAdmin();
    }
```

### 3.3 تعديلات تطبيق الأندرويد (قفل الجهاز)
1. **`FirestoreSyncManager.kt`:**
   - `getSubscriptionDeviceBinding(uid: String): SubscriptionDeviceBinding?`
   - `registerOrVerifyDeviceBinding(uid: String, deviceId: String, deviceModel: String): Result<DeviceBindingVerificationOutcome>` (داخل `fs.runTransaction` لمنع سباق جهازين في نفس اللحظة: إنشاء بـ `1/1`، قبول إذا موجود case-insensitive، إضافة إذا `< maxDevices`، أو إرجاع `Blocked(DeviceLockConflictState)` مع حساب الأيام المتبقية من `max(boundAtEpochMs, lastTransferAtEpochMs) + 30 يوم`).
   - `transferSubscriptionToThisDevice(uid: String, deviceId: String, deviceModel: String): Result<Unit>` (داخل `fs.runTransaction` لاستبدال القائمة وزيادة `transferCount` مع رسالة عربية واضحة إن لم تمر 30 يوماً).
   - `adminResetDeviceBinding(targetUid: String): Result<Unit>` (حذف `device_binding` + إرسال إشعار للعميل).
   - `adminSetMaxDevicesForUser(targetUid: String, maxDevices: Int): Result<Unit>` (ضبط `1` أو `2` بـ `merge`).
   - تحديث `fetchActiveCloudSubscriptions()` و`inspectCustomerSubscription()` لقراءة `device_binding` بالتوازي وتعبئة الحقول الجديدة.
2. **`CloudAuthSessionViewModel.kt`:**
   - إضافة `deviceBindingListenerRegistration: ListenerRegistration?` و`deviceLockConflict: StateFlow<DeviceLockConflictState?>`.
   - **استثناء السوبر أدمن** (`AdminAuthPolicy.isAdmin` + `isVerifiedCloudSession`) حتى لا يقفل الأدمن على نفسه.
   - في `startSubscriptionRealtimeListener(uid)` و`syncSubscriptionFromCloud()`: عند وجود اشتراك مدفوع نشط (`tier.isPaidTier`)، التحقق من `registerOrVerifyDeviceBinding(...)` قبل `licenseManager.applyCloudSubscription(...)`.
   - إذا عاد `Blocked(conflict)`: استدعاء **`licenseManager.deactivateLicense()` فوراً** (يعود الجهاز لـ `FREE`) وضبط `deviceLockConflict.value = conflict`.
   - ربط `SnapshotListener` لحظي على `users/{uid}/subscription/device_binding` لطرد الجهاز القديم فوراً عند نقل الاشتراك أو `Reset`.
   - إيقاف المستمع وتصفير `_deviceLockConflict.value = null` عند تسجيل الخروج.
   - تمرير دوال النقل الذاتي ودوّال الأدمن عبر `AppViewModel`.
3. **`SubscriptionScreen.kt`:**
   - عند `deviceLockConflict != null`: بطاقة تحذيرية واضحة (*«هذا الاشتراك مرتبط حالياً بجهاز آخر: [موديل الجهاز]»*) + زر **«نقل الاشتراك إلى هذا الجهاز»** (أو *«متاح بعد X يوم»*) + زر **«تواصل مع الدعم عبر واتساب لفك الارتباط»**.
4. **`AdminSubscribersTabSection.kt`:**
   - عرض الجهاز المرتبط (`الجهاز: Samsung SM-S918B (1/1)` أو `2/2`) وبصمة `SAM-...` في بطاقة الفحص.
   - زرّان مع `AlertDialog` تأكيدي: **«فك ارتباط الجهاز»** و**«السماح بجهازين (2) / إرجاع لجهاز واحد (1)»**.

### 3.4 التحقق الخادمي لقفل الجهاز في `cloud-relay` (Go)
1. **`cloud-relay/internal/firestore/client.go`:**
   - إضافة `DeviceBindingDoc { BoundDeviceIDs []string; MaxDevices int }` و`GetDeviceBinding(ctx context.Context, uid string) (*DeviceBindingDoc, error)` إلى واجهة `Store` و`*Client` لقراءة `users/{uid}/subscription/device_binding` (وإرجاع `ErrNotFound` عند 404).
   - *(إضافة حقل `ArrayValue *struct { Values []fsValue } "json:\"arrayValue\""` في `fsValue` لفك مصفوفة Firestore.)*
2. **`cloud-relay/internal/entitlement/checker.go`:**
   - تعديل مفتاح الكاش في `CheckAccess` إلى:
     ```go
     cacheKey := cleanUID + "|" + strings.ToUpper(strings.TrimSpace(deviceID))
     ```
     لمنع جهاز غير مصرّح به من المرور عبر كاش جهاز آخر!
   - إضافة `checkDeviceBinding(ctx, cleanUID, deviceID) (Decision, bool)`:
     - إذا رجع `ErrNotFound`: سماح توافقي مؤقت للعملاء القدامى قبل التحديث حتى تُنشأ الوثيقة مع أول فتح.
     - إذا وُجدت الوثيقة و`len(binding.BoundDeviceIDs) > 0` ولم يوجد `deviceID` ضمنها (`strings.EqualFold`): كاش سالب قصير (`30s`) وإرجاع `Decision{Allowed: false, Tier: "FREE", Source: "DEVICE_MISMATCH", Reason: "هذا الاشتراك مرتبط بجهاز آخر. يرجى نقل الاشتراك أو التواصل مع الدعم لفك الارتباط."}`.
   - استدعاؤها بعد نجاح مسارَي `FIRESTORE_SUBSCRIPTION` (السطر `158`) و`RESELLER_VOUCHER` (السطر `181`).
3. **`cloud-relay/internal/gateway/server.go`:**
   - عند `!dec.Allowed && dec.Source == "DEVICE_MISMATCH"` (في مسار `OWNER` فقط، لأن الفني لا يُفحص على `device_binding` المالك)، إرجاع HTTP **`403 Forbidden`** مع نص `dec.Reason`.

---

## 4) المحور الرابع — إصلاح لوحة المسؤول الحيّة (صورة `v19/9.0`) + رتوش `0128afc`

### 4.1 إصلاح دائرة التحميل الصفراء العالقة التي تخفي الـ 9 مشتركين
- **الأسباب الجذرية المؤكدة في الكود:**
  1. استدعاء مزدوج لـ `loadAdminActiveSubscribers()` من `AdminDashboardScreen.kt:291` **و** `AdminSubscribersTabSection.kt:116`.
  2. غياب `try / finally` وغياب حارس منع التداخل في `CloudAuthSessionViewModel.kt:1883-1898`.
  3. حلقة جلب **متسلسلة بدون مهلة** لوثائق `users/$uid/subscription/status` (`Source.SERVER`) في `FirestoreSyncManager.kt:1219-1260`.
  4. السطر `AdminSubscribersTabSection.kt:342` (`} else if (isLoadingSubscribers) {`) يُخفي البطاقات المحمّلة أصلاً ويعرض الدائرة الصفراء بدلاً منها!
- **الإصلاح المطلوب:**
  1. `AdminDashboardScreen.kt:291`: إزالة الاستدعاء المكرر (أو الاعتماد على `in-flight` guard).
  2. `CloudAuthSessionViewModel.kt:1883-1898`: منع التداخل (`if (_isLoadingActiveSubscribers.value) return`) وتغليف الجسم بـ `try { ... } finally { _isLoadingActiveSubscribers.value = false }`.
  3. `FirestoreSyncManager.kt:1219-1260`: تنفيذ جلب `status` و`device_binding` **بالتوازي** (`coroutineScope { map { async { withTimeoutOrNull(6_000L) { ... } } }.awaitAll() }`) بمهلة 6 ثوانٍ لكل وثيقة.
  4. `AdminSubscribersTabSection.kt:342`: تعديل الشرط إلى **`} else if (isLoadingSubscribers && activeSubscribers.isEmpty()) {`**، مع إظهار `CircularProgressIndicator` صغير داخل زر **«تحديث»** أثناء إعادة الجلب والبطاقات ظاهرة.

### 4.2 إصلاح قصّ عنوان الشريط العلوي (`AdminDashboardScreen.kt:185-240`)
- إضافة `maxLines = 1, overflow = TextOverflow.Ellipsis` لعنوان الشريط العلوي (اختصاره إلى `"لوحة المسؤول"`).
- نقل زر **«إدارة الوكلاء والأكواد»** من `actions` إلى شريط إجراءات أنيق أو صف داخل المحتوى لتفادي تزاحمه مع شارة `SUPER ADMIN`.

### 4.3 الرتوش الثلاثة الصغيرة المتبقية من مراجعة `0128afc`
1. **`RouterLoginScreen.kt:992-998` (`isRememberPassword = false`):** تمرير `savedProfile.copy(password = profile.password)` إلى `verifyAndConnectRouter(...)` عند تعديل راوتر محفوظ مع إطفاء «تذكر كلمة المرور»، حتى لا يفشل الدخول بكلمة مرور فارغة (مع إبقاء القرص بدون كلمة مرور).
2. **`AdminSubscribersTabSection.kt:493-495`:** منع تكرار بادئة `"شبكة "` إذا كان `result.networkName.trim()` يبدأ أصلاً بـ `"شبكة"`.
3. **`CloudAuthSessionViewModel.kt:806-809` + `AppSettingsScreen.kt:235-257` + `NetworkHubScreen.kt:260-280`:**
   - عدم إرسال `"الشبكة الرئيسية"` كاسم افتراضي في `recordUserHeartbeat` للحسابات الجديدة قبل إعداد هوية الشبكة.
   - قراءة `networkRepository.config.value.ownerName` كأولوية قبل `currentUser.value?.displayName` حتى لا تطمس النبضات اللاحقة الاسم المخصّص.
   - استدعاء `recordActiveUserHeartbeat()` بعد حفظ تعديلات هوية الشبكة من `AppSettingsScreen` و`NetworkHubScreen`.

---

## 5) المحور الخامس — خطة التحقق والاختبارات والنشر

### 5.1 اختبارات الوحدة الجديدة المطلوبة

**أ. Android (`@Config(sdk = [34])`):**
1. **Hotfix `default-router-1`:** اختبار أن `RemoteAccessProvisioner` لا يرسل `default-router-1` أبداً ويولّد `rtr_<16hex>` فريد عند أول إقران، وأن قاعدة الجدار الناري تتضمن `8291` وتفعّل `winbox`.
2. **Hotfix `*_at_*`:** اختبار `ResellerEmailUidResolver.isValidFirebaseAuthUid("m780914129_at_gmail_com") == false` وإرجاع `LocalPlaceholderOnly`، وأولوية `users` قبل `users_by_email`.
3. **Device Binding:** أول ربط `1/1`، رفض جهاز ثانٍ، منع التبديل قبل 30 يوماً، سماح التبديل بعد 30 يوماً، سماح جهاز ثانٍ عند `maxDevices = 2`، استثناء السوبر أدمن.
4. **Admin Subscribers UI / VM:** بقاء البطاقات ظاهرة أثناء التحديث (`isLoadingSubscribers = true && activeSubscribers.isNotEmpty()`)، وعدم علوق الـ spinner بعد فشل أو انتهاء المهلة.
5. **RouterLoginScreen:** تعديل راوتر مع `isRememberPassword = false` يُمرّر كلمة المرور للاتصال دون حفظها.

**ب. Go (`cloud-relay/`):**
1. **`internal/entitlement/checker_test.go`:**
   - تحديث `mockStore` بإضافة `GetDeviceBinding`.
   - اختبار سماح الجهاز المرتبط، رفض جهاز ثانٍ بـ `Source == "DEVICE_MISMATCH"` دون تسميم كاش الجهاز الأول، والسماح التوافقي عند `ErrNotFound`.
2. **`internal/gateway/server_test.go`:**
   - اختبار إنشاء/إلغاء `support-pass` وإغلاق جلسة الفني فوراً عند الإلغاء.
   - اختبار `PUT /engineers` (حد أقصى 3 إيميلات + رفض إيميل غير موثّق `EmailVerified == false`).
   - اختبار أن `SUPPORT_PASS` و`ENGINEER_EMAIL` يتحققان من اشتراك المالك دون فحص `device_binding` المالك، وإرجاع `403` لغير المصرح له و`402` عند انتهاء اشتراك المالك.
   - اختبار `POST/DELETE /winbox-session` (مالك فقط + `Pro Max` + `address` بصيغة `winbox.samtecai.com:<port>`).
3. **`internal/winbox/bridge_test.go`:**
   - اختبار تمرير TCP للهدف `:8291` فقط.
   - اختبار **قفل أول عنوان IP (`First-IP Lock`)**: رفض اتصال ثانٍ من IP مختلف.
   - اختبار حد `3` اتصالات متزامنة وإغلاق المنفذ تلقائياً بعد انتهاء الـ TTL أو عند `Close`.

### 5.2 أوامر البناء والنشر بالترتيب

1. **التحقق المحلي (في بيئة Google Studio):**
   - `gradle :app:testDebugUnitTest`
   - `gradle :app:bundleRelease` (بـ **`versionCode = 20`**, **`versionName = "9.1"`**)
   - رفع التعديلات إلى GitHub (`git push`) ثم إبلاغنا للمراجعة.
2. **بعد مراجعتنا واعتماد الكوميت:**
   - **Firebase Rules & Indexes:**
     ```bash
     firebase deploy --only firestore:rules,firestore:indexes
     ```
   - **DNS (لوحة تحكم النطاق `samtecai.com`):**
     - إضافة سجل **`A` Record**:
       `winbox.samtecai.com` → **`95.179.248.226`** *(بدون بروكسي/CDN مثل Cloudflare البرتقالي لأن WinBox TCP خام)*.
   - **Vultr VPS (`ssh sam-vultr`):**
     - `git pull` ثم تشغيل `go test -v ./...` داخل حاوية `golang:1.22-alpine`.
     - إعادة بناء حاوية `sam-relay` فقط (`--no-deps`) مع الحفاظ على `.env` و`docker-compose.override.yml` و`certs/` و`secrets/`.
     - إضافة/التحقق من متغيرات `.env` الجديدة:
       - `WINBOX_PUBLIC_HOST=winbox.samtecai.com`
       - `WINBOX_PORT_MIN=30000`
       - `WINBOX_PORT_MAX=39999`
     - فتح النطاق **`30000-39999/tcp`** على **الواجهة الخارجية للـ VPS فقط** في `nftables`/`ufw` *(وليس على `wg0` أو `ppp+`)* للحفاظ على عزل الأنفاق.
   - **Google Play Console:**
     - رفع ملف `.aab` الجديد (`versionCode = 20`, `versionName = "9.1"`).

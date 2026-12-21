# خطة إصلاح أخطاء الكوميت `fffb8b0` (قبل النشر إلى Google Play وخادم Vultr) — SamMikrotik

- **تاريخ التقرير:** `2026-12-21`
- **الكوميت المفحوص (Baseline):** `fffb8b0` (`feat(remote): add support pass and update app version to 9.1`)
- **الإصدار المستهدف:** الإبقاء على **`versionCode = 20`**, **`versionName = "9.1"`** (لا تُغيّر رقم الإصدار).
- **الهدف:** إغلاق جميع الأخطاء الحرجة والعالية والمتوسطة المكتشفة في `app/` و`firestore.rules` و`cloud-relay/` في **كوميت واحد نظيف** على `origin/main` قبل تحديث خادم Vultr ورفع النسخة إلى Google Play.

---

## 0) قيود إلزامية للوكيل المنفّذ في Google Studio (Must Preserve)

1. **ممنوع تعديل** النواة المحاسبية المحمية (`LedgerWriter`, `PostingRules`, `LedgerInvariants`, `AccountConstants`, `ExchangeRateResolver`) أو مخطط قاعدة البيانات **Room v6** (`app/schemas`).
2. **الحفاظ على ثوابت البوابة السحابية:** `wss://relay.samtecai.com`، المنفذ الافتراضي `8728`، قراءة `WG_SERVER_PUBLIC_KEY` من `.env`، و`build.network: host`.
3. **أمان R8 والاختبارات:** الحفاظ على `@Keep` / `@JsonClass(generateAdapter = true)` و**`@Config(sdk = [34])`** في اختبارات Robolectric.
4. **تنظيف المستودع:** حذف ملف الخطة المضاف بالخطأ داخل المستودع:
   `public/assets/aistudio/DEVICE_BOUND_SUBSCRIPTION_AND_ADMIN_UI_PLAN_879dfa9f.md`
5. **أمان الأسرار:** عدم إضافة أي ملف `.env` أو `firebase-sa.json` أو مفاتيح خاصة إلى Git.

---

## 1) القسم الأول — الإصلاحات الحرجة والعالية في الأندرويد (`app/`) و`firestore.rules`

### 1.1 `[حرج]` منع مسح `cloudSupportPass` وكلمة المرور المؤقتة من الذاكرة بعد تسجيل الدخول
- **الملفات:**
  - `app/src/main/java/com/example/data/network/RouterProfileModels.kt` (الأسطر `350-385`)
  - `app/src/main/java/com/example/ui/viewmodel/RouterMonitoringViewModel.kt` (الأسطر `238-248`)
- **المشكلة:**
  - عند تسجيل دخول فني بكود مؤقت (`cloudSupportPass`) أو مستخدم عطّل «تذكر كلمة المرور» (`isRememberPassword == false`)، ينجح `quickVerifyLogin()` لأن الاتصال الأول يستخدم `connectProfile`.
  - مباشرة بعد النجاح يستدعي `RouterMonitoringViewModel` دالة `saveAndMergeProfile(updatedProfile)` ثم `setActiveProfile(saved.id)`.
  - دالة `RouterProfileDeduplicator.mergeProfiles` **تُسقط `cloudSupportPass`** وتُفرّغ `password` عندما `!incoming.isRememberPassword` → فتفشل **كل العمليات اللاحقة داخل التطبيق** (بخطأ `403` أو فشل مصادقة).
- **الإصلاح المطلوب:**
  1. الإبقاء على `saveProfilesInternal` (`790-825`) و`exportEncryptedBackup` (`717-740`) كما هما **دون حفظ** `cloudSupportPass` أو كلمات المرور غير المتذكّرة على القرص إطلاقاً.
  2. في الذاكرة فقط (`RouterProfilesRepository` / `RouterMonitoringViewModel.kt:238-248`): بعد استدعاء `saveAndMergeProfile(updatedProfile)` و`setActiveProfile(saved.id)`، الاحتفاظ بقيمة `cloudSupportPass` المؤقتة وكلمة مرور الجلسة غير المحفوظة داخل `_activeProfile` في الذاكرة (أو خريطة جلسة مؤقتة داخل الذاكرة `ephemeralSessionCreds[profileId]`) بحيث تستمر جميع استدعاءات `buildClient(activeRouterProfile.value)` بالعمل طوال الجلسة دون كتابة أي سر على القرص.
  3. مسح هذه القيم المؤقتة من الذاكرة عند تسجيل الخروج أو فصل الاتصال أو تبديل الراوتر.

---

### 1.2 `[حرج]` إصلاح تعطل ربط الجهاز الثاني (`PERMISSION_DENIED`) + منع النقل الفوري في اليوم الأول (`Day 0`) + تشديد `firestore.rules`
- **الملفات:**
  - `firestore.rules` (الأسطر `100-138`)
  - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt` (الأسطر `1400-1565`)
  - `app/src/main/java/com/example/domain/subscription/AdminSubscriptionModels.kt` (الأسطر `197-200`)
- **الأسباب الجذرية:**
  1. دالة `transferSubscriptionToThisDevice` (`1545-1546`) تكتب `lastTransferAt = FieldValue.serverTimestamp()` (وقت السيرفر) **مع** `lastTransferAtEpochMs = System.currentTimeMillis()` (وقت الهاتف — يختلفان بضع ميلي ثوانٍ/ثوانٍ). لاحقاً عند ربط الجهاز الثاني يقرأ `parseSubscriptionDeviceBinding` (`1414-1418`) وقت السيرفر ثم يكتبه داخل `lastTransferAtEpochMs` (`1498`) فتُرفض العملية في `firestore.rules:122` بـ **`PERMISSION_DENIED`**.
  2. غياب حقل `boundAt` في الوثيقة والقواعد يسمح بنقل الاشتراك فوراً في اليوم الأول (`Day 0`) بمجرد أول ربط!
  3. غياب قيود `hasOnly(...)` و`transferCount` في `firestore.rules`.
- **الإصلاح المطلوب (الاعتماد الحصري على `FieldValue.serverTimestamp()`):**
  1. **تحديث `SubscriptionDeviceBinding` و`DeviceBindingPolicy` (`AdminSubscriptionModels.kt`):**
     - إضافة الحقلين: `val boundAtEpochMs: Long = 0L` و`val transferCount: Int = 0`.
     - حساب مهلة النقل الذاتي (30 يوماً = `2_592_000_000L` ms) من **`max(boundAtEpochMs, lastTransferAtEpochMs) + 30 days`** حتى لا يُسمح بالنقل في اليوم الأول.
  2. **تحديث `FirestoreSyncManager.kt`:**
     - **عند أول ربط (`create`):** كتابة:
       ```kotlin
       mapOf(
           "boundDeviceIds" to listOf(cleanDeviceId),
           "boundDeviceModels" to mapOf(cleanDeviceId to cleanModel),
           "maxDevices" to 1,
           "boundAt" to FieldValue.serverTimestamp(),
           "transferCount" to 0,
           "updatedAtEpochMs" to System.currentTimeMillis()
       )
       ```
       *(بدون `lastTransferAt` وبدون `lastTransferAtEpochMs` نهائياً.)*
     - **عند ملء مقعد فارغ (`NeedsInitialOrSlotBind` مثلاً `maxDevices = 2` أو بعد `Reset` من الأدمن):** استخدام **`tx.update(...)`** بدل `tx.set(...)` لحقول فقط:
       ```kotlin
       val updateMap = hashMapOf<String, Any>(
           "boundDeviceIds" to updatedIds,
           "boundDeviceModels" to updatedModels,
           "updatedAtEpochMs" to System.currentTimeMillis()
       )
       // إذا كانت الوثيقة مفرّغة بعد Admin Reset ولا يوجد boundAt، أضِف boundAt بوقت السيرفر:
       if (snap.get("boundAt") == null) {
           updateMap["boundAt"] = FieldValue.serverTimestamp()
       }
       tx.update(ref, updateMap)
       ```
       *(بهذا تظل `boundAt` و`lastTransferAt` و`transferCount` و`maxDevices` دون أي تعارض في التوقيت.)*
     - **عند النقل الذاتي (`transferSubscriptionToThisDevice`):** استخدام **`tx.update(...)`**:
       ```kotlin
       val currentTransferCount = (snap.getLong("transferCount") ?: 0L).toInt()
       tx.update(ref, mapOf(
           "boundDeviceIds" to listOf(cleanDeviceId),
           "boundDeviceModels" to mapOf(cleanDeviceId to cleanModel),
           "lastTransferAt" to FieldValue.serverTimestamp(),
           "transferCount" to (currentTransferCount + 1),
           "updatedAtEpochMs" to System.currentTimeMillis()
       ))
       ```
     - **تحديث `adminResetDeviceBinding`:** عند مسح `boundDeviceIds` إلى `emptyList()`، مسح `boundAt` أيضاً (`FieldValue.delete()`) أو تعيينه إلى `null` حتى يُعاد ضبطه عند أول ربط لاحق للمشترك.
  3. **استبدال قاعدة `match /users/{userId}/subscription/device_binding` في `firestore.rules` بالنص التالي:**
     ```js
     match /users/{userId}/subscription/device_binding {
       allow read: if signedIn() && (request.auth.uid == userId || isSystemAdmin());
       allow delete: if isSystemAdmin();

       allow create: if isSystemAdmin() || (
         signedIn()
         && request.auth.uid == userId
         && request.resource.data.keys().hasOnly([
           'boundDeviceIds', 'boundDeviceModels', 'maxDevices',
           'boundAt', 'transferCount', 'updatedAtEpochMs'
         ])
         && request.resource.data.maxDevices == 1
         && request.resource.data.boundDeviceIds is list
         && request.resource.data.boundDeviceIds.size() == 1
         && request.resource.data.boundDeviceIds[0] is string
         && request.resource.data.boundDeviceIds[0].size() >= 6
         && request.resource.data.boundDeviceIds[0].size() <= 40
         && request.resource.data.boundDeviceModels is map
         && request.resource.data.boundAt == request.time
         && request.resource.data.transferCount == 0
       );

       allow update: if isSystemAdmin() || (
         signedIn()
         && request.auth.uid == userId
         && request.resource.data.maxDevices == resource.data.maxDevices
         && request.resource.data.boundDeviceIds is list
         && request.resource.data.boundDeviceIds.size() >= 1
         && request.resource.data.boundDeviceIds.size() <= resource.data.maxDevices
         && request.resource.data.boundDeviceModels is map
         && (
           // الحالة أ: ملء مقعد فارغ (بعد Reset من الأدمن أو عند maxDevices = 2)
           (
             resource.data.boundDeviceIds.size() < resource.data.maxDevices
             && request.resource.data.boundDeviceIds.hasAll(resource.data.boundDeviceIds)
             && (
               request.resource.data.diff(resource.data).affectedKeys().hasOnly([
                 'boundDeviceIds', 'boundDeviceModels', 'updatedAtEpochMs'
               ])
               || (
                 resource.data.get('boundAt', null) == null
                 && request.resource.data.diff(resource.data).affectedKeys().hasOnly([
                   'boundDeviceIds', 'boundDeviceModels', 'boundAt', 'updatedAtEpochMs'
                 ])
                 && request.resource.data.boundAt == request.time
               )
             )
           )
           // الحالة ب: نقل ذاتي بعد مرور 30 يوماً بوقت سيرفر Google من أول ربط AND من آخر نقل
           || (
             request.resource.data.diff(resource.data).affectedKeys().hasOnly([
               'boundDeviceIds', 'boundDeviceModels', 'lastTransferAt', 'transferCount', 'updatedAtEpochMs'
             ])
             && resource.data.get('boundAt', null) != null
             && resource.data.boundAt.toMillis() + 2592000000 <= request.time.toMillis()
             && (
               resource.data.get('lastTransferAt', null) == null
               || resource.data.lastTransferAt.toMillis() + 2592000000 <= request.time.toMillis()
             )
             && request.resource.data.lastTransferAt == request.time
             && request.resource.data.transferCount == resource.data.get('transferCount', 0) + 1
           )
         )
       );
     }
     ```
     *(ملاحظة توافقية: إذا وُجدت وثائق قديمة أُنشئت قبل هذا التعديل دون `boundAt`، يمكن للأدمن الضغط على `Reset` أو يُضاف شرط قراءة `resource.data.get('boundAt', null)` لترحيلها بأمان.)*

---

### 1.3 `[عالٍ]` استبدال `"default-router-1"` المحفوظ مسبقاً في `RemoteAccessProvisioner.kt`
- **الملف:** `app/src/main/java/com/example/data/network/remote/RemoteAccessProvisioner.kt` (الأسطر `234-236`)
- **المشكلة:** الكود الحالي يمنع استخدام `profile.id` عند الفراغ فقط، لكنه **يُبقي على `"default-router-1"`** إذا كان محفوظاً بالفعل في `profile.cloudRouterId` من إصدار `v19`.
- **الإصلاح:**
  ```kotlin
  val routerId = sanitizeRouterId(
      profile.cloudRouterId.trim().takeIf {
          it.isNotBlank() && !it.equals("default-router-1", ignoreCase = true)
      } ?: generateFreshCloudRouterId()
  )
  ```

---

### 1.4 `[عالٍ]` إغلاق ثغرات قفل الجهاز المتبقية في الأندرويد
1. **إيقاف `Fail-Open` (`FirestoreSyncManager.kt:1508-1511`):**
   - حالياً عند حدوث أي استثناء (`PERMISSION_DENIED` أو timeout أو انقطاع شبكة) داخل `registerOrVerifyDeviceBinding` تُرجع الدالة **`DeviceBindingDecision.Allowed`**.
   - **الإصلاح:** إضافة حالة جديدة `DeviceBindingDecision.VerificationError(val message: String)` (أو `Result`) بدلاً من `Allowed`. لا تُفعّل اشتراكاً جديداً عند فشل التحقق؛ وفقط في حالة انقطاع الشبكة المؤقت لجهاز كان **موثّقاً ومربوطاً مسبقاً محلياً لنفس `(uid, deviceId)`** يمكن إبقاء حالة التحقق المحلية السابقة ضمن مهلة الأوفلاين.
2. **مسار أكواد الوكلاء (`CloudAuthSessionViewModel.kt:825-845` و`1872-1892`):**
   - استدعاء `registerOrVerifyDeviceBinding(...)` **قبل** `licenseManager.activateFromResellerVoucher(...)` في كل من `redeemResellerActivationVoucher` ومسار استعادة الكود الاحتياطي في `syncSubscriptionFromCloud`.
   - إذا كانت النتيجة `Blocked`، نفّذ `licenseManager.deactivateLicense()` واضبط `_deviceLockConflict.value`.
3. **تشديد استثناء السوبر أدمن (`CloudAuthSessionViewModel.kt:412, 453, 1836`):**
   - تغيير شرط الاستثناء إلى **`isVerifiedCloudSession(...) && AdminAuthPolicy.isAdmin(email)`** بدل `AdminAuthPolicy.isAdmin(email)` وحده.
4. **معالجة `Admin Reset` وحذف الوثيقة في المستمع اللحظي (`CloudAuthSessionViewModel.kt:449-475`):**
   - حالياً المستمع يتجاهل `!snapshot.exists()` وحالة `NeedsInitialOrSlotBind`.
   - **الإصلاح:** عند حذف الوثيقة أو عودة `NeedsInitialOrSlotBind`، استدعِ `syncSubscriptionFromCloud()` تلقائياً حتى يُفك قفل الجهاز المعلّق ويُعاد تقييم الأجهزة المرتبطة فوراً بعد ضغط الأدمن على «فك ارتباط الجهاز».

---

### 1.5 `[عالٍ]` فتح الباب أمام الفنيين الدائمين بالإيميل (`ENGINEER_EMAIL`) في `RouterLoginScreen.kt`
- **الملف:** `app/src/main/java/com/example/ui/screens/RouterLoginScreen.kt` (الأسطر `585-590`, `640`, `839-842`)
- **المشكلة:** `onTestConnection` و`onQuickConnect` (`CLOUD_ONLY`) و`onRefreshAll` تحظر محلياً أي حساب مجاني لا يُدخل `cloudSupportPass` بنافذة ترقية `Pro Max 402` قبل الاتصال بالخادم — مما يمنع **الفني الدائم المضاف بإيميله** (`ENGINEER_EMAIL`) من الدخول على راوتر مملوك لمشترك `Pro Max`!
- **الإصلاح:**
  - إزالة بوابة الدفع المحلية `hasRemoteRouterAccess()` من محاولات الاتصال/الفحص لـ **`cloudRouterId` موجود مسبقاً** في تبويب `CLOUD`.
  - دع خادم `cloud-relay` يحسم الصلاحية (`OWNER` / `SUPPORT_PASS` / `ENGINEER_EMAIL`)؛ واعرض نافذة الترقية إلى `Pro Max` **فقط** إذا عاد الخادم فعلاً بـ HTTP **`402`**.
  - أبقِ فحص `Pro Max` المحلي **فقط** في شاشة **الإقران/الربط الأول للراوتر** (`RemoteAccessSettingsCard`).

---

### 1.6 `[عالٍ]` إظهار رسائل الخطأ الحقيقية القادمة من السيرفر عند HTTP `403`
- **الملف:** `app/src/main/java/com/example/data/network/remote/RemoteAccessProvisioner.kt` (الأسطر `1326-1327`)
- **المشكلة:** `formatCloudTunnelErrorArabic` تتجاهل `cleanRaw` عند `httpCode == 401 || httpCode == 403` وتعيد رسالة عامة ثابتة، فتُخفي رسائل السيرفر المهمة مثل `DEVICE_MISMATCH` وانتهاء تصريح الفني أو عدم وجود البريد في قائمة الفنيين.
- **الإصلاح:** في `httpCode == 401 || httpCode == 403`، اعرض `cleanRaw` (إن لم يكن فارغاً) بعد تنقيته، واستخدم النص الافتراضي كبديل فقط عند فراغ رد السيرفر.

---

### 1.7 `[متوسط]` تمرير `supportPass` عند فتح واجهات الأكسسات (`airOS` / `LuCI`) عن بُعد
- **الملفات:**
  - `app/src/main/java/com/example/data/network/remote/TunneledLanHttpTransport.kt` (السطر `71`)
  - `app/src/main/java/com/example/ui/screens/RemoteDeviceWebScreen.kt` (السطر `317`)
- **الإصلاح:** تمرير `supportPass = profile.cloudSupportPass.trim()` عند بناء `CloudTunnelTarget` حتى يتمكن الفني الذي دخل بكود مؤقت من فتح الأكسسات الداخلية خلف الراوتر بنفس الصلاحية.

---

## 2) القسم الثاني — الإصلاحات الأمنية والتزامنية في خادم `cloud-relay/` (Go)

### 2.1 `[عالٍ — ثغرة أمنية]` منع تجاوز قفل الجهاز عبر تصادم مفتاح الكاش
- **الملف:** `cloud-relay/internal/entitlement/checker.go` (الأسطر `93-95`, `163-167`)
- **المشكلة:** `CheckOwnerSubscriptionOnly` تخزن النتيجة في الكاش تحت `uid|__OWNER_SUB_ONLY__`، بينما `CheckAccess` تقرأ من `uid|UPPER(X-Sam-Device-Id)`. يمكن لجهاز غير مصرح به إرسال الهيدر **`X-Sam-Device-Id: __OWNER_SUB_ONLY__`** وتجاوز قفل الجهاز لمدة 5 دقائق!
- **الإصلاح:**
  1. فصل بادئات مفاتيح الكاش بالكامل حسب نوع الفحص:
     - فحص المالك المقيّد بالجهاز: `"bound|" + cleanUID + "|" + strings.ToUpper(strings.TrimSpace(deviceID))`
     - فحص اشتراك المالك فقط (للفنيين): `"owner_only|" + cleanUID`
  2. تحديث `Invalidate(uid)` لمسح كلا النمطين (`strings.HasPrefix(k, "bound|"+cleanUID+"|")` و`k == "owner_only|"+cleanUID`).
  3. إضافة تنظيف دوري/حد أعلى لحجم `c.cache` حتى لا يؤدي إرسال قيم `X-Sam-Device-Id` عشوائية لتضخيم الذاكرة.

---

### 2.2 `[عالٍ — سباق بيانات وتسرب منافذ]` إصلاح `cloud-relay/internal/winbox/bridge.go`
1. **Data Race (`151-154, 285`):** خذ نسخة `info := sess.info` **قبل** إطلاق `go m.acceptLoop(ctx, sess)` وأرجِع `info` بدلاً من قراءة `sess.info` دون قفل بعد تشغيل الـ goroutine.
2. **تسرب Listener ومنفذ عند التزامن (`104-106`):** نفّذ إغلاق الجلسة السابقة واستبدالها **داخل `m.mu.Lock()`** (أو عبر قفل لكل `routerID`) حتى لا يسرّب استدعاءان متزامنان لـ `OpenSession` منفذاً ومستمع TCP دائماً.
3. **إغلاق جلسة جديدة بسبب مؤقت جلسة قديمة (`146, 253`):** أضف `closeSessionIfMatch(routerID string, target *session)` بحيث لا يُغلق/يُحذف `m.sessions[routerID]` إلا إذا كان يساوي `target` تماماً.
4. **إصلاح سقف `MaxConcurrentTCP = 3` (`291-296, 326`):** حالياً يتم إدراج `clientConn` و`targetConn` في نفس الخريطة `sess.conns` ثم فحص `len(sess.conns) >= 3` → يرفض الاتصال الثالث (يقبل اتصالين فقط!). افصل عدّاد/خريطة اتصالات العملاء (`activeClients` أو `clientConns` منفصلة عن `targetConns`) ليقبل **3 اتصالات متزامنة فعلاً** ويرفض الرابع.
5. **تفعيل مهلة الخمول `15m` للاتصالات المفتوحة (`247, 340-354`):** حالياً `idleWatchLoop` لا يغلق الجلسة إلا إذا كان `len(sess.conns) == 0`. استبدل `io.Copy` الخام بدالة نسخ تجدّد `SetDeadline(now + idleTimeout)` على كل حزمة بيانات، فتُغلق الاتصالات الخاملة أو نصف المفتوحة تلقائياً بعد `15` دقيقة.
6. **توزيع عشوائي للمنفذ (`109`):** ابدأ مسح المنافذ من نقطة بداية عشوائية (`crypto/rand`) ضمن `[portMin, portMax]` بدلاً من المسح الخطي الثابت بدءاً من `30000`.

---

### 2.3 `[متوسط — أمان ودورة حياة الجلسات]` إصلاحات `checker.go` و`gateway/server.go` و`registry/store.go`
1. **`checker.go:263-267` (إلغاء `Fail-Open`):** منح السماح التوافقي المؤقت **فقط** عند `errors.Is(err, firestore.ErrNotFound)`. أي خطأ Firestore آخر (timeout / 5xx / OAuth) يجب أن يرفض مؤقتاً بكاش سالب قصير (`10s`) وليس السماح وكيشه `5` دقائق!
2. **`gateway/server.go:415-448` (`POST /support-pass` rotation):** عند توليد كود تصريح جديد فوق كود سابق، استدعِ `closeWsSessionsMatching` لإغلاق جميع جلسات `SUPPORT_PASS` القديمة فوراً.
3. **`gateway/server.go:694-714` (إنهاء جلسة الفني عند انتهاء TTL):** عندما يكون `accessRole == SUPPORT_PASS`، أنشئ `ctx, cancel := context.WithDeadline(r.Context(), time.UnixMilli(expiresAtMs))` ومرّره لـ `PipeBidirectional` حتى تُغلق الجلسة النشطة لحظة انتهاء الصلاحية تلقائياً.
4. **`gateway/server.go:646-700` (سباق TOCTOU وإغلاق غير معطِّل):**
   - أعد التحقق من بقاء صلاحية الراوتر/التصريح/الفني بعد انتهاء `DialTarget` مباشرة قبل `trackWsConn` والبدء بـ `PipeBidirectional` (لمنع بقاء جلسة حيّة أُنشئت أثناء إلغاء التصريح).
   - نفّذ `WriteClose` في `closeWsSessionsMatching` / `CloseAllTunnels` بشكل غير حاجز وبمهلة قصيرة (`~2s`) حتى لا تُعلّق المقابس الميتة طلبات HTTP أو إيقاف الخادم.
5. **`gateway/server.go:211`:** إزالة قراءة `?supportPass=` من الـ query string والاعتماد حصرياً على هيدر **`X-Sam-Support-Pass`** منعاً لتسريب الكود في سجلات الـ reverse proxy.
6. **`gateway/server.go:263` (`handlePair`):** تطبيع `strings.ToUpper(strings.TrimSpace(req.Protocol))` (وافتراض `WIREGUARD` عند الفراغ) **قبل** فحص `WGServerPublicKey`.
7. **`registry/store.go:453-454`:** إرجاع خطأ حقيقي عند فشل `crypto/rand` في `GenerateSupportPassCode` بدلاً من الرجوع إلى الكود الثابت `"ENG-2345-6789"`.
8. **`registry/store.go:569-603`:** إعادة قراءة أحدث `AuthorizedEngineerEmails` و`ActiveSupportPass` تحت `s.mu` مباشرة قبل حفظ `s.routers[routerID] = rec` في `PairRouter` حتى لا يطمس إعادة الإقران المتزامنة عملية إلغاء تصريح أو إزالة فني.

---

## 3) القسم الثالث — الاختبارات والتحقق والنشر

### 3.1 اختبارات الوحدة الجديدة المطلوب إضافتها وتمريرها

**أ. Android (`@Config(sdk = [34])`):**
1. بقاء `cloudSupportPass` وكلمة المرور غير المتذكّرة في الذاكرة بعد نجاح الدخول (`RouterProfileDeduplicator` / `RouterMonitoringViewModel`) مع التحقق من عدم حفظ أي منهما على القرص.
2. استبدال `cloudRouterId = "default-router-1"` المحفوظ مسبقاً بمعرّف `rtr_<16hex>` جديد وإظهار رسالة `403` القادمة من السيرفر في `formatCloudTunnelErrorArabic`.
3. `DeviceBindingPolicy`: منع النقل في اليوم الأول (`boundAt + 30d`)، نجاح ربط الجهاز الثاني عند `maxDevices = 2` بعد نقل ذاتي سابق، وتطبيق قفل الجهاز على مسار أكواد الوكلاء.
4. `AdminSubscribers`: بقاء البطاقات ظاهرة أثناء التحديث وعدم علوق `CircularProgressIndicator` بعد خطأ أو timeout.

**ب. Go (`go test -race -v ./...`):**
1. **`checker_test.go`:**
   - إرسال `X-Sam-Device-Id: __OWNER_SUB_ONLY__` بعد `CheckOwnerSubscriptionOnly` **لا** يتجاوز قفل الجهاز.
   - خطأ Firestore المؤقت يفشل مغلقاً (`Allowed == false`)، و`ErrNotFound` فقط يسمح توافقياً.
2. **`bridge_test.go`:**
   - `First-IP Lock` يرفض اتصالاً من IP ثانٍ.
   - يسمح بـ **3 اتصالات متزامنة** من نفس الـ IP ويرفض الرابع.
   - انتهاء TTL يُغلق المستمع، و`OpenSession` المتزامن لا يسرّب منفذاً ولا يُظهر أي Data Race تحت `-race`.
3. **`server_test.go`:**
   - `POST /support-pass` يغلق جلسة الكود القديم فوراً.
   - جلسة `SUPPORT_PASS` النشطة تنغلق تلقائياً عند بلوغ `ExpiresAtEpochMs`.
   - `handlePair` يرفض `WGServerPublicKey` الفارغ حتى عند إرسال `"protocol":""` أو `"wireguard"`.

### 3.2 أوامر البناء والرفع
1. `gradle :app:testDebugUnitTest`
2. `gradle :app:bundleRelease` (بإبقاء **`versionCode = 20`**, **`versionName = "9.1"`**)
3. حذف `public/assets/aistudio/DEVICE_BOUND_SUBSCRIPTION_AND_ADMIN_UI_PLAN_879dfa9f.md`
4. رفع كوميت الإصلاح إلى `origin/main`، ثم إبلاغنا للمراجعة وإكمال خطوات النشر:
   - `firebase deploy --only firestore:rules,firestore:indexes`
   - على Vultr (`ssh sam-vultr`): `git pull` + `go test -race -v ./...` + فتح `30000-39999/tcp` على الواجهة الخارجية فقط + إضافة سجل DNS `A` لـ `winbox.samtecai.com -> 95.179.248.226` + إعادة بناء `sam-relay` (`--no-deps`).
   - رفع ملف `.aab` (`versionCode = 20`, `versionName = "9.1"`) إلى Google Play.

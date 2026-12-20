# تقرير الرتوش النهائية المتبقية للوكيل في Google Studio — SamMikrotik

- **تاريخ التقرير:** `2026-12-21`
- **الكوميت الذي تمت مراجعته:** `1c86a42` (`feat(auth,card): improve tenant isolation and auth UID hints`) على الفرع `V19` / `origin/main`

## ملخص الحالة الحالية (ما تم إنجازه على السيرفر بالفعل)
1. **نجاح مراجعة `1c86a42` بنسبة ~90%:** معظم إصلاحات `P0` و`P1` نُفّذت بشكل سليم تماماً، وقواعد `firestore.rules` + `firestore.indexes.json` سليمة نحوياً ومتوافقة مع Static Query Planner وجاهزة للنشر الفوري (`firebase deploy --only firestore:rules,firestore:indexes`).
2. **خادم Vultr (`sam-vultr`) محدّث ويعمل الآن على `1c86a42`:**
   - تم سحب `origin/main` (`1c86a42`) على `/opt/sammikroticai` مع الحفاظ على كافة ملفات الإنتاج (`cloud-relay/.env`، `docker-compose.override.yml`، `Dockerfile.accel`، `certs/`، `secrets/`).
   - اجتاز كود Go جميع الاختبارات داخل `golang:1.22-alpine`: **`go test -v ./...` → 9/9 PASS** (`entitlement`، `gateway`، `tunnel` بما فيها SOCKS5 وSOCKS4، `ws` بما فيها رفض الإطارات غير المموَّهة).
   - تم إبقاء **`REQUIRE_APP_CHECK=false`** مؤقتاً في `.env` على السيرفر لحين شحن إصلاح كاش App Check رقم `3` أدناه وتأكيد وصول توكنات App Check من كل الأجهزة.
   - تمت إعادة بناء وتشغيل حاوية `sam-relay` فقط دون المساس بـ `sam-accel-ppp` أو `sam-nginx-sni` أو `sam-caddy`.

---

## 0) قيود إلزامية للوكيل المنفّذ (Must Preserve)
- **ممنوع تعديل** ملفات النواة المحاسبية المحمية: `LedgerWriter`، `PostingRules`، `LedgerInvariants`، `AccountConstants`، `ExchangeRateResolver`، ومخطط `Room v6` (`app/schemas`).
- **الحفاظ على ثوابت البوابة السحابية:** `wss://relay.samtecai.com`، المنفذ `8728`، قراءة `WG_SERVER_PUBLIC_KEY` من `.env`، و`build.network: host`.
- **الحفاظ على `versionCode = 18` (`versionName = "8.0"`)** في `app/build.gradle.kts` (لا تُعده إلى `12`).
- **الحفاظ على `@Keep` و`@JsonClass(generateAdapter = true)`** لسلامة R8 Full Mode، وعلى **`@Config(sdk = [34])`** في اختبارات Robolectric.

---

## 1) الرتوش المتبقية المطلوب تنفيذها (مرتبة بالأولوية)

### 1. [HIGH] إصلاح تراجع إغلاق المستمعات عند تسجيل الخروج في `CloudAuthSessionViewModel.kt:311`
- **الموقع:** `app/src/main/java/com/example/ui/viewmodel/CloudAuthSessionViewModel.kt:311`
- **السبب الجذري:**
  السطر الحالي:
  ```kotlin
  val uid = resolveAuthenticatedFirebaseUid().ifBlank { session?.uid?.trim().orEmpty() }
  ```
  لا يتحقق من `session != null`. في `performProtectedLogout` (`الأسطر 1385-1386, 1404`) يُستدعى `authManager.signOut()` **قبل** `googleAuthManager.signOut()`؛ وعندما يصبح `session == null` بينما `FirebaseAuth.currentUser` ما زال موجوداً، يبقى `uid` غير فارغ فيُتخطّى فرع الإغلاق (`else` الأسطر `324-336`) وتُعاد تشغيل مستمعات الإشعارات والاشتراك والـ Heartbeat والوكيل لمستخدم خارج من الحساب!
- **الإصلاح المطلوب (سطر واحد):**
  ```kotlin
  val uid = if (session == null) "" else resolveAuthenticatedFirebaseUid().ifBlank { session.uid.trim() }
  ```

### 2. [HIGH] إكمال ترحيل `networkId` القديم في `syncAccessCodeToCloud` للملاك القدامى
- **الموقع:** `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:2411-2420`
- **السبب الجذري:** الدالة تعيد كتابة `rawNetId == "DEFAULT_ORG"` فقط إلى `callerAuthUid` (سطر `2415`) وتنسى حالة `networkId` القديم المعتمد على الإيميل المعقّم (مثل `user_at_gmail_com`)، بخلاف `bindUserEmailIdentityToCloud` (`سطر 3128`).
- **الأثر:** أي مالك قديم ينشئ كود وكيل أو POS قبل تسجيل خروج/دخول جديد سيواجه `PERMISSION_DENIED` من قواعد `firestore.rules:220, 267, 346`.
- **الإصلاح المطلوب:** للمالك (غير الوكيل)، إذا كان `rawNetId.isBlank() || rawNetId == "DEFAULT_ORG" || rawNetId.contains("_at_", ignoreCase = true)` يتم تعيين `networkId = callerAuthUid` (تماماً مثل `bindUserEmailIdentityToCloud`).

### 3. [MEDIUM] منع تسميم كاش توكن App Check لـ 60 ثانية في `WebSocketTunnelSocket.kt:152-158`
- **الموقع:** `app/src/main/java/com/example/data/network/remote/WebSocketTunnelSocket.kt:152-158` (`FirebaseCloudTunnelAuthProvider`)
- **السبب الجذري:** يتم تخزين `fresh` في الكاش لمدة `TOKEN_CACHE_TTL_MS = 60_000L` طالما `idToken.isNotBlank()` حتى لو كان `appCheckToken` فارغاً `""` (مثل عند انتهاء مهلة 2 ثانية على شبكة جوال ضعيفة!). وعند تفعيل `REQUIRE_APP_CHECK=true` مستقبلاً على السيرفر، فإن خطأ عابراً واحداً يعطّل النفق بـ `403` لمدة دقيقة كاملة.
- **الإصلاح المطلوب:** عدم التخزين في الكاش إلا عند `idToken.isNotBlank() && appCheckToken.isNotBlank()`.

### 4. [MEDIUM] إغلاق سباق `UnpairRouter` وتنظيف `chap-secrets` عند تغيير البروتوكول في `cloud-relay`
- **الموقع:** `cloud-relay/internal/registry/store.go:427, 449-495`
- **الأخطاء:**
  1. `UnpairRouter` لا يتحقق من أو يضبط `s.inFlight[cleanID]`؛ فحدوث `PairRouter(r1)` و`UnpairRouter(r1)` بالتزامن يسمح بـ **إعادة إحياء راوتر محذوف** وترك WireGuard peer نشطاً له.
  2. `PairRouter` (`سطر 427`) تستدعي `syncSSTPChapSecretsSerialized` فقط إذا كان البروتوكول الجديد `ProtocolSSTP`؛ فإعادة ربط راوتر من `SSTP` إلى `WIREGUARD` تترك سره القديم نشطاً في `/etc/accel-ppp/chap-secrets`.
- **الإصلاح المطلوب:**
  1. حجز `s.inFlight[cleanID] = true` (مع `defer delete`) داخل `UnpairRouter` تماماً مثل `PairRouter`.
  2. استدعاء `syncSSTPChapSecretsSerialized(provCtx)` أيضاً عندما `exists && existing.Protocol == ProtocolSSTP && rec.Protocol != ProtocolSSTP`.
  3. إضافة اختبار وحدة في `cloud-relay/internal/registry/` يغطي السباق المتزامن وتبديل `SSTP -> WIREGUARD`.

### 5. [MEDIUM] إصلاح `finally { document.close() }` وإضافة الترقيم في مولّدات PDF
- **المواقع:**
  - `app/src/main/java/com/example/util/PdfDocumentGenerator.kt:114-868` (الدوال الخمس)
  - `app/src/main/java/com/example/util/ReportsPdfGenerator.kt:93-707` (الدوال الأربع)
- **الأخطاء:**
  1. استدعاء `document.close()` في `finally` **دون إنهاء الصفحة المفتوحة (`activePage`)**: في AOSP، `PdfDocument.close()` ترمي `IllegalStateException("Current page not finished!")` وتخفي الخطأ الأصلي وتسرّب الذاكرة الأصلية عند وقوع أي استثناء منتصف الصفحة.
  2. **غياب الترقيم لعدة صفحات** في: `generateSalesInvoicePdf` (`PdfDocumentGenerator.kt:269-355`)، `generateChangesInEquityPdf` (`ReportsPdfGenerator.kt:373-425`)، و`generateCashFlowStatementPdf` (`ReportsPdfGenerator.kt:492-555`).
- **الإصلاح المطلوب:**
  - تتبع `var activePage: PdfDocument.Page? = null` وتنفيذ التالي في `finally`:
    ```kotlin
    activePage?.let { runCatching { document.finishPage(it) } }
    runCatching { document.close() }
    ```
  - إضافة فحص `maxY` وإكمال إنشاء صفحات جديدة في الدوال الثلاث أعلاه.

### 6. [MEDIUM] تعطيل أو تأمين `BackupRestoreUseCase.restoreBackup(payload: AppBackupData)`
- **المواقع:**
  - `app/src/main/java/com/example/domain/usecase/BackupRestoreUseCase.kt:1034-1039`
  - `app/src/main/java/com/example/util/DataJsonHelper.kt:447-575`
- **السبب الجذري:** `exportBackupDataToJson`/`parseBackupDataFromJson` لا يسلسلان الـ 14 جدولاً محاسبياً؛ وبالتالي استدعاء `restoreBackup(AppBackupData)` يمسح المحاسبة بالكامل ويعيدها فارغة (لا يوجد مستدعون نشطون حالياً، لكنه فخ خطير مستقبلاً).
- **الإصلاح المطلوب:** تعطيل الدالة برمي `UnsupportedOperationException` واضحة (أو `@Deprecated(level = DeprecationLevel.ERROR)`) ما لم يتم إكمال تسلسل كل الجداول المحاسبية فيها.

### 7. [LOW] تحسينات ونظافة مستودع واختبارات
- **أندرويد 12+ `FileProvider`:** إضافة `clipData = ClipData.newRawUri(...)` على `ACTION_SEND` في `WhatsAppDispatcher.dispatchDocumentToTarget` (`WhatsAppDispatcher.kt:594-636`).
- **أداء حقن الكروت (`CardStudioRepository.kt:705-720`):** تجميع استدعاءات `fd.sync()` في `markBatchCardsInjected` (كل 10–25 كرتاً + الكرت الأخير بدلاً من كل كرت منفرد).
- **نظافة المستودع:** حذف الملف المكرر الذي دخل بالخطأ في الكوميت `1c86a42`: `F27043D_REVIEW_AND_REMAINING_FIXES_REPORT_d773583d.md`.
- **توحيد `app/build.gradle.kts`:** الحفاظ على `versionCode = 18` و`versionName = "8.0"`.
- **اختبارات وحدة إضافية مطلوبة:**
  1. اختبار `CloudAuthSessionViewModel` يثبت إيقاف المستمعات عندما يكون `session == null` و`FirebaseAuth.currentUser != null`.
  2. اختبار `WebSocketTunnelSocket` / `FirebaseCloudTunnelAuthProvider` يثبت عدم كاش توكن `appCheckToken` فارغ.
  3. اختبار `CardStudioViewModel` لقفل تسليم المحفظة الرقمية (`handedOffToPostInjectionCallback`).
  4. اختبار `BackupRestoreUseCase` لتراجع `invariants.verifyAll()` وعدم المساس بملفات القرص (ومسح كل الجداول الـ 6).

---

## 2) التحقق المطلوب بعد الانتهاء
1. تشغيل: `gradle :app:testDebugUnitTest` (والتأكد من نجاح جميع الاختبارات).
2. تشغيل: `gradle :app:assembleRelease` (للتأكد من سلامة R8 Full Mode و`versionCode = 18`).
3. بعد رفع الكوميت إلى GitHub:
   - نراجع التعديلات الجديدة، ثم نحدّث `cloud-relay` على Vultr VPS لإدراج إصلاح `store.go` رقم `4` (وإعادة تشغيل `go test -v ./...`).
   - نفعّل `REQUIRE_APP_CHECK=true` على السيرفر فقط بعد التأكد من شحن التطبيق الجديد للعملاء.

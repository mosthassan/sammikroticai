# تقرير مراجعة الكوميت `f27043d` والإصلاحات المتبقية قبل النشر — SamMikrotik

- **تاريخ التقرير:** `2026-12-20`
- **الكوميت الذي تمت مراجعته:** `f27043d` (`feat(security): enhance security rules and tenant isolation`) على الفرع `V19` / `origin/main`
- **حالة الإنتاج الحالية (مهم وعاجل):**
  > ⚠️ **تنبيه إنتاجي عاجل:** تم بالفعل **نشر `firestore.rules` الجديدة من `f27043d` على بيئة الإنتاج**. لذلك يجب على الوكيل المنفّذ البدء فوراً ببنود **الأولوية القصوى (`P0-1` و`P0-2`)** لتفادي فشل تسجيل الملاك الجدد واستعلامات `list` للعملاء والوكلاء، ثم **إعادة نشر `firestore.rules` و`firestore.indexes.json` مباشرة** بعد الإصلاح.

---

## 0) قيود إلزامية للوكيل المنفّذ (Must Preserve)

1. **عدم المساس بالمحظورات المحاسبية العشر (IFRS):** ممنوع `OnConflictStrategy.REPLACE` على الجداول المالية/القيود، ممنوع `fallbackToDestructiveMigration`، ممنوع `Double`/`Float` للمبالغ أو أسعار الصرف، ممنوع توليد أرقام المستندات بـ `System.currentTimeMillis()` أو العشوائية، ممنوع الحذف الفيزيائي، ممنوع مطابقة الحسابات بالنصوص (`.contains`)، ممنوع تخزين الأرصدة المشتقة كمصدر حقيقة، ممنوع تجاوز `LedgerWriter`، ممنوع ابتلاع الاستثناءات داخل المعاملات المالية، وممنوع نسب COGS تقديرية.
2. **الحفاظ على مخطط Room v6 (`app/schemas`)** وثبات اختبارات الترحيل.
3. **الحفاظ على ثوابت `cloud-relay` الإنتاجية:** `wss://relay.samtecai.com`، المنفذ الافتراضي `8728`، قراءة `WG_SERVER_PUBLIC_KEY` من `.env`، إبقاء `build.network: host` في `docker-compose.yml`، ورسائل تشخيص `no route to host`.
4. **الحفاظ على توافق R8 Full Mode** (`@Keep` و`@JsonClass(generateAdapter = true)`).
5. **اختبارات Robolectric:** الالتزام بـ `@Config(sdk = [34])`.
6. **إصدار التطبيق في `app/build.gradle.kts`:** **لا تُعد `versionCode` إلى `12`** — يجب الحفاظ على `versionCode >= 18` (أو الرقم الإنتاجي الأحدث في النسخة المحلية: `versionCode = 18`, `versionName = "8.0"`).

---

## 1) ملخص ما تم التحقق من نجاحه في `f27043d` (لا تُعد كتابته أو تكسره)

- **قاعدة البيانات والمحاسبة:**
  - `AppDatabase.kt` (`MIGRATION_3_4`): تم تصحيح `nextVal` ← `nextValue` وإصلاح إزالة تكرار `entryNumber` عبر Cursor loop نظيف. *(ملاحظة بسيطة: السطر 171 ما زال يستخدم `INSERT OR REPLACE` على `number_sequences` — يمكن تحويله لـ `INSERT OR IGNORE` + `UPDATE`.)*
  - `FirestoreSyncManager.kt:2165-2211` (`pullExchangeRates`): تم التحويل إلى `INSERT OR IGNORE` داخل `db.withTransaction` دون إسقاط Triggers ودون القيمة الثابتة `535_000_000L`.
  - `Daos.kt:731-741, 1253-1254` & `PeriodicRevaluationUseCase.kt:83-111`: تمرير `functionalCurrency` ديناميكياً وإضافة `getAllTreasuriesIncludingInactiveSync()`.
  - `AccountingViewModel.kt:442-464`: إصلاح التحويل بين خزينتين بنفس العملة الأجنبية عبر `exchangeRateResolver`.
  - `PosWalletViewModel.kt:1471-1554, 1549-1651`: إظهار أخطاء `LedgerWriter` للمستخدم بدلاً من ابتلاعها.
  - `DataJsonHelper.kt:134-136, 345-404, 572-597`: استبدال حسابات `Double * 100.0` بـ `BigDecimal`.
- **الاشتراكات والسندات والوكلاء:**
  - `ReceiptImageCodec.kt` + `SubscriptionScreen.kt`: قراءة واحدة للـ URI + `cacheDir/receipt_staging/` + `ImageDecoder` + ضغط `<= 150 KB` + `rememberSaveable` + حظر تكرار الطلبات المعلقة + تبريد 30 يوماً للتفعيل المؤقت.
  - `AdminDashboardScreen.kt` (Tab 1 وTab 8 `AdminSubscribersTabSection`) + تمرير `targetUserId` في إشعار الرفض.
  - تعطيل ميزة «التفعيل المباشر لجهاز» في `ResellerPortalScreen.kt` و`AppResellerRepository.kt:539-543` و`firestore.rules:729`.
  - تعبئة `firestore.indexes.json` بـ 9 فهارس مركّبة صالحة.
- **الميكروتك وسام الذكي وR8 والاختبارات:**
  - تنظيف `/ip/socks/users` وتعطيل `/ip/socks` عند إلغاء الربط (`RemoteAccessProvisioner.kt:921-933`).
  - عكس ترتيب تصدير `.rsc` الآمن على RouterOS v6 (`MikrotikApiClient.kt:3382-3398`).
  - حذف `.ifEmpty { existing }` في `RouterOSCopilotExecutor.executeUnblockMac` (`سطر 712`).
  - تصحيح `=.proplist=.id` في `LiveRouterContextCollector.kt:112, 115, 137, 141`.
  - إصلاح `NotificationRepository.markAllAsRead` لتخطي التنبيهات المحلية والتعامل مع `NOT_FOUND`.
  - توسيع `AiPiiSanitizer.kt:15-20, 42` لتغطية `<EMAIL>` ومفاتيح RouterOS ذات الواصلة.
  - إضافة `@JsonClass(generateAdapter = true)` على جميع موديلات `CardModels.kt`.
  - إضافة `BackHandler` و`clearAllOverlays()` في `MainActivity.kt` وحارس `isAdmin`.
  - توحيد جميع اختبارات Robolectric الـ 29 على `@Config(sdk = [34])`.
- **كود Go في `cloud-relay/` (فحص ثابت):**
  - صفر أخطاء نحو/استيراد/أنواع في الملفات الـ 11 المعدّلة.
  - `CheckAccess` محدّث بـ `emailVerified` في كل المواقع والاختبارات.
  - `VerifyAppCheck` يفحص `aud` دائماً + Cooldown 30 ثانية لتحديث مفاتيح JWKS.
  - فرض RFC 6455 masking + حد 125B لإطارات التحكم في `websocket.go`.
  - إضافة fallback لـ SOCKS4 لراوترات RouterOS v6 في `dialer.go` مع اختبار وحدة.

---

## 2) أولوية قصوى (P0) — أعطال وتراجعات حقيقية في `f27043d` يجب إصلاحها فوراً

### P0-1 [كارثي]: عدم تطابق `session.uid`/`networkId` (الإيميل المعقّم) مع `FirebaseAuth.currentUser.uid`
- **المواقع:**
  - `app/src/main/java/com/example/data/auth/AuthManager.kt:679-696, 1319-1323, 1374`
  - `app/src/main/java/com/example/ui/viewmodel/CloudAuthSessionViewModel.kt:193-211, 279-280, 330-346, 1148, 2181`
  - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:2389, 2402, 3125, 3150`
  - `firestore.rules:100, 215, 220, 265, 303, 343`
- **السبب الجذري:** مسارات الدخول عبر Google تستدعي `AuthManager.recoverOrBindSessionByEmail` التي تستدعي `signInDirectly(cleanEmail, displayName)` (سطر 1374) وتُهمل `authUidHint`؛ فتُسند إلى `session.uid` و`session.networkId` قيمة الإيميل المعقّم (`mosthassan_ye_at_gmail_com`) بدلاً من Firebase Auth UID الحقيقي!
- **الأعطال الثلاثة المتسلسلة الناتجة عن هذا التناقض في الإنتاج:**
  1. **قفل لوحة السوبر أدمن في نسخة Release:** الدالة الجديدة `isVerifiedCloudSession(session)` (`CloudAuthSessionViewModel.kt:193-211`) تفحص `fbUser.uid == uid` في Release (بينما أخفتها `if (BuildConfig.DEBUG) return true` في Debug والاختبارات!). ولأن `fbUser.uid` هو UID حقيقي بينما `session.uid` إيميل معقّم، تعيد `false` وتقفل `AdminDashboardScreen` و`startAdminPendingRequestsListener()` وتجعل `licenseManager.currentUserEmail = null`.
  2. **فشل مستمع الاشتراكات اللحظي (`PERMISSION_DENIED`):** `startSubscriptionRealtimeListener(uid)` (`الأسطر 279-280, 330-346`) تستمع إلى `users/user_at_gmail_com/subscription/status` بدلاً من `users/<firebaseAuthUid>/subscription/status` فيرفضها `firestore.rules:100`.
  3. **فشل تسجيل الملاك الجدد وأكواد الدعوة بعد نشر القواعد الحالية:** `firestore.rules:215, 220, 265, 303, 343` تشترط الآن `networkId == request.auth.uid` بينما `AuthManager` و`FirestoreSyncManager` (`bindUserEmailIdentityToCloud`, `syncAccessCodeToCloud`) ما زالت تكتب `networkId = "user_at_gmail_com"`.
- **الإصلاح المطلوب:**
  1. تعديل `AuthManager.signInDirectly` و`recoverOrBindSessionByEmail` لتقبل وتعتمد `authUidHint` (`FirebaseAuth.currentUser?.uid`) كـ `uid` و`networkId` للملاك الجدد والقدامى عند توفره.
  2. في `CloudAuthSessionViewModel.isVerifiedCloudSession(session)`: التحقق من `fbUser != null && fbUser.isEmailVerified && fbUser.email.equals(session.email, ignoreCase = true) && (fbUser.uid == session.uid || session.uid == sanitizeEmailKey(fbUser.email))` لدعم الجلسات القديمة المخزّنة على هواتف المستخدمين دون إغلاق لوحة الأدمن.
  3. في `startSubscriptionRealtimeListener(uid)`: استخدام `FirebaseAuth.getInstance().currentUser?.uid?.takeIf { it.isNotBlank() } ?: uid` دائماً.
  4. في `FirestoreSyncManager.bindUserEmailIdentityToCloud` و`syncAccessCodeToCloud`: كتابة `request.auth.uid` الحقيقي كـ `ownerUid` و`networkId` (للمالك).
  5. **مهم:** إضافة اختبار وحدة يحاكي سلوك Release (`isVerifiedCloudSession` بدون اعتماد `BuildConfig.DEBUG`) لحالة `session.uid == sanitizedEmail` وحالة `session.uid == firebaseUid`.

### P0-2 [حرج — القواعد المنشورة حالياً على الإنتاج]: إصلاح `allow list` و`networkId` و`usedAtEpochMs`
- **المواقع:**
  - `firestore.rules:622-625` (`subscription_requests`)
  - `firestore.rules:714-718` (`activation_vouchers`)
  - `firestore.rules:764-767` (`reseller_sales_ledger`)
  - `firestore.rules:756-757` (`activation_vouchers` `allow update` — `usedAtEpochMs`)
  - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:3457, 3472, 3488`
- **الأعطال المؤكدة:**
  1. **فشل استعلامات `list` لغير الأدمن (`PERMISSION_DENIED`):** قواعد `allow list` على `subscription_requests` و`activation_vouchers` و`reseller_sales_ledger` تستخدم `resource.data.get('field', '')`؛ ما يمنع Static Query Planner في Firestore من إثبات قيد `whereEqualTo` ويرفض استعلامات العملاء والوكلاء!
  2. **فشل استعلامات الوكيل على `voucher_transfers`:** `FirestoreSyncManager.kt:3457` (`toHolderId`) و`3472` (`fromHolderId`) و`3488` (`issuedByUid`) ما زالت لا تتضمن `.whereEqualTo("networkId", safeNetId)` فتتصادم مع `firestore.rules:585-593`.
  3. **ثغرة تزوير تاريخ انتهاء الكود (سنة 2100) ما زالت مفتوحة:** `firestore.rules:756-757` يفحص فقط `usedAtEpochMs is int && usedAtEpochMs > 0` دون تقييده بوقت السيرفر `request.time.toMillis()`.
  4. **ملاحظة إضافية على المديونية:** `app_resellers` (`firestore.rules:738-739`) ما زال يستخدم `>=` على `unsettledBalanceDue` ويقبل `salePriceSar > 0` (مثل `1` ريال).
- **الإصلاح المطلوب:**
  1. في `firestore.rules`: استبدال `resource.data.get(...)` بالوصول المباشر داخل `allow list`:
     - `subscription_requests`: `resource.data.userId == request.auth.uid || isSystemAdmin()`
     - `activation_vouchers`: `isSystemAdmin() || resource.data.issuedByResellerUid == request.auth.uid || resource.data.usedByUid == request.auth.uid`
     - `reseller_sales_ledger`: `isSystemAdmin() || resource.data.resellerUid == request.auth.uid`
  2. في `FirestoreSyncManager.kt:3457, 3472, 3488`: إضافة `.whereEqualTo("networkId", safeNetId)` لكل استعلامات الوكيل على `voucher_transfers`.
  3. في `firestore.rules:756-757`: تقييد `usedAtEpochMs`:
     `request.resource.data.usedAtEpochMs >= request.time.toMillis() - 86400000 && request.resource.data.usedAtEpochMs <= request.time.toMillis() + 300000`
  4. *(يفضّل لاحقاً)* نقل إصدار أكواد الوكلاء واحتساب المديونية لـ Cloud Function.

### P0-3 [عالي]: إصلاح الأعطال المتبقية في الميزات الجديدة والتراجعات داخل `f27043d`

| # | العطل | الموقع الدقيق | السبب الجذري | الإصلاح المطلوب |
| :-: | :--- | :--- | :--- | :--- |
| **1** | **فحص أكواد العميل يقرأ أكواد الأدمن خطأً** | `FirestoreSyncManager.kt:1038-1044` (`fetchRedeemedVouchersForUser`) | السطر 1042 يستبدل `uid` العميل بـ `adapter.currentAuthUid()` (الذي هو UID الأدمن أثناء الفحص في Tab 8 `AdminSubscribersTabSection.kt:493`)! | استخدام `uid.trim()` مباشرة عند تمريره، وعدم اللجوء إلى `currentAuthUid()` إلا إذا كان `uid` فارغاً. |
| **2** | **اختفاء طلبات الاشتراك الجديدة بعد أول 50 طلباً** | `FirestoreSyncManager.kt:267-284` (`listSubscriptionRequestsResult`) | تطبق `.limit(limit)` بدون `.orderBy("createdAtEpochMs", DESCENDING)` وترتّب في الذاكرة فقط. | إضافة `.orderBy("createdAtEpochMs", Query.Direction.DESCENDING)` قبل `.limit(limit)` (الفهرس موجود في `firestore.indexes.json:4-10`). |
| **3** | **سباق قد يقفل زر التوليد نهائياً في `CardStudioViewModel`** | `CardStudioViewModel.kt:1623-1658` | `finally` يحسب `stillHoldingAsyncLock` وقد يعيد كتابة `isSubmissionLocked = true` بعد انتهاء `postInjectionCallback` وتحرير القفل! | استخدام متغير محلي `handedOffToPostInjectionCallback = true` قبل `return@launch` وتخطي تعديل `isSubmissionLocked` داخل `finally` عند التسليم. |
| **4** | **راوترات الكلاود فقط (`host == ""`) ما زالت مرفوضة في وحدتين** | `RouterOSCopilotExecutor.kt:26`<br>`VlanTelemetryService.kt:60, 106` | ما زالت تفحص `host.isNotBlank()` بدلاً من `isConnectable`. | استبدال الشرط بـ `profile.isConnectable` (`host.isNotBlank() || hasCloudRelayConfig`). |
| **5** | **نقص متبقٍ في `BackupRestoreUseCase` و`AppBackupData`** | `BackupRestoreUseCase.kt:501-512, 518, 540, 590, 778, 794, 856-970`<br>`DataJsonHelper.kt:442-570` | لا يمسح 6 جداول (`treasury_accounts`, `fiscal_periods`, `number_sequences`, `idempotency_keys`, `audit_log`, `ai_training_examples`)، يحتفظ بـ 5 استعلامات `INSERT OR REPLACE`، لا يزامن `CurrencyCode.FUNCTIONAL`/`RateZone.DEFAULT` بعد الاستعادة، و`restoreBackup(AppBackupData)` لا يسلسل الـ 14 جدولاً محاسبياً. | مسح كافة الجداول قبل الاستعادة، استخدام `INSERT` بدلاً من `REPLACE`، مزامنة العملة/المنطقة من `organizations` المستعاد، وإكمال أو تعطيل `restoreBackup(AppBackupData)`. |
| **6** | **نقص متبقٍ في عزل المستأجرين (`TenantIsolationManager` / `AppViewModel`)** | `TenantIsolationManager.kt:218-316`<br>`AppViewModel.kt:296-321` | لم يُستدعَ `posWalletViewModel.release()` (حتى 5 مستمعات Firestore تبقى حية)، ولم يُصفَّر `VlanTelemetryService.invalidateCache()` ولا `DeviceOutageWatchdog.resetForTenantSwitch()` (مع إلغاء `WorkManager`) ولا `CurrencyCode.FUNCTIONAL`/`RateZone.DEFAULT`/`AppClock`؛ كما ينشئ `LicenseManager(appCtx)` جديداً بدلاً من تصفير النسخة الحية؛ ويمسح `sam_ai_encrypted_prefs` بـ `edit().clear()` بدلاً من `deleteSharedPreferences`. | إتمام كافة الاستدعاءات والتصفيرات على النسخ الحية واستخدام `deleteSharedPreferences("sam_ai_encrypted_prefs")`. |
| **7** | **خطر الالتزام الجزئي في `distributeWalletVouchersInCloud` (>240 كرت)** | `FirestoreSyncManager.kt:4167-4205` | يجزئ الدفعات >240 لمعاملات منفصلة ويكتب `voucher_transfers` في آخر دفعة فقط؛ إن فشلت دفعة ثانية تبقى الدفعة الأولى محوّلة بلا سجل وبلا فاتورة! | فرض سقف دفعة ذرية واحدة (`<= 240`) أو تسجيل سجل تحويل/فاتورة مطابقة لكل دفعة ملتزم بها فعلياً. |
| **8** | **عد مزدوج وابتلاع `CancellationException` في Ping Sweep + `Watchdog`** | `MikrotikApiClient.kt:1644-1678`<br>`DeviceOutageWatchdog.kt:433-448` | `runCatching` يلتقط `CancellationException`؛ والفشل بعد تقدم جزئي يضاعف عداد `completed`؛ و`Watchdog` ما زال يفتح جلسة TCP + `/login` لكل جهاز بـ `Semaphore(5)`. | إعادة رمي `CancellationException`، حساب المتبقي الفعلي فقط لـ `completed`، وتجميع اتصالات `Watchdog` (سقف `<= 2` على `CLOUD_RELAY`). |
| **9** | **نقص حماية `LocalLoopbackDeviceProxy` و`429` storms** | `LocalLoopbackDeviceProxy.kt:86, 203, 260, 323, 331-332, 372-383` | `MAX_WORKER_THREADS = 8` مع `Connection: close` يتصادم مع `MAX_SESSIONS_PER_USER = 5` في السيرفر؛ لا يوجد كاش لتوكن Firebase/AppCheck؛ `soTimeout` ما زال `120_000ms` للترقية؛ `bootstrapToken` قابل لإعادة الاستخدام؛ ولا يفحص هيدر `Host` أو `//evil.com` أو تعارض `Content-Length`/`chunked`. | إضافة `Semaphore(3)` للأنفاق الصادرة، كاش قصير لتوكن Firebase/AppCheck، `soTimeout = 0` لترقيات WS، استهلاك `bootstrapToken` لمرة واحدة، فحص `Host == 127.0.0.1:$localPort`، رفض `cleanLocation.startsWith("//")`، وحذف `Content-Length` عند `chunked`. |
| **10** | **سباق تزامن TOCTOU و`chap-secrets` في `cloud-relay/internal/registry/store.go`** | `cloud-relay/internal/registry/store.go:313-418, 458-472`<br>`cloud-relay/internal/config/config.go:57` | `PairRouter` يفك القفل ثم لا يعيد فحص `s.routers[routerID]` بعد استعادته؛ واستدعاء `SyncAll` خارج القفل يسمح بكتابة `chap-secrets` خارج الترتيب؛ واختلاف Regex لـ `routerId` (`[A-Za-z0-9_-]{3,64}` مقابل `.` و`:` على أندرويد)؛ و`REQUIRE_APP_CHECK` ما زال `false` افتراضياً في `config.go`. | إضافة قفل مستقل `sstpSyncMu` لتسلسل كتابات `chap-secrets`، إعادة فحص `s.routers[routerID]` داخل `s.mu` بعد استعادته (أو حجز المفتاح أثناء التنفيذ) مع تحرير IP عند التضارب، ومواءمة `routerId` regex بين السيرفر وأندرويد (مع إبقاء `server.go:466` متوافقاً مع v6). |
| **11** | **ثغرات `isEmailVerified` و`signInDirectWithEmail` الصغرى** | `AIAssistantViewModel.kt:674-678`<br>`CloudAuthSessionViewModel.kt:1667-1670` | `isCurrentUserSuperAdmin()` لا تفحص `isEmailVerified` وتسقط إلى `authManager`؛ و`signInDirectWithEmail` تعدّل حالة `googleAuthManager` قبل حارس `BuildConfig.DEBUG`. | اشتراط `fbUser.isEmailVerified` فقط دون fallback غير موثّق، وتقديم حارس `if (!BuildConfig.DEBUG) return` في أول الدالة. |

---

## 3) أولوية عالية (P1) — إصلاحات متبقية من التقرير الشامل لم يغطّها `f27043d`

### أ. النواة المحاسبية (IFRS)
1. **فروق عملة سداد الموردين المتعدد/الجزئي (`H1`):** `LedgerWriter.kt:915-975` & `PostingRules.kt:431-623` — تصفية كل فاتورة بسعرها التاريخي وتقييد الفائض غير المخصّص كـ DR `2101` بسعر السداد بدلاً من خسارة فروق عملة (`5901`).
2. **ذرية العمليات متعددة المستندات (`H3`):** `AccountingViewModel.kt:280-305, 807-833` & `PeriodicRevaluationUseCase.kt:51-123` — تغليف `postSalesInvoiceWithSettlement`، و`postPurchaseInvoiceWithSettlement`، و`executePeriodicRevaluationRun` داخل `db.withTransaction` واحدة.
3. **استيراد المشتريات (`H4`):** `AccountingViewModel.kt:1382-1407` — إزالة تثبيت `CurrencyCode.YER`، وحل `exchangeRateMicros == 0L` عبر `exchangeRateResolver`، وتخزين الموردين المُنشئين في `Map` خلال الدفعة.
4. **إصلاح `voidDocument` ومجمع الإهلاك (`H5`):** `LedgerWriter.kt:1326, 1524-1592, 2049` & `Daos.kt:1390-1391` — اشتقاق مجمع الإهلاك من `depreciation_runs` غير الملغاة، إغلاق الأصول المرتبطة بالمساهمات العينية الملغاة (`RECEIPT_VOUCHER`)، واستدعاء `voidAllocationsForDoc(paymentDoc.id)` (أو منع الإلغاء التلقائي لسند صرف متعدد الفواتير).
5. **جرد الصندوق بتاريخ المقارنة (`H6`):** `LedgerWriter.kt:2104` — تمرير `dateEpochDay` إلى `getNetOrigBalanceForTreasury(treasuryId, dateEpochDay)`.
6. **ملاحظات محاسبية أخرى:** إزالة مطابقة النصوص `.contains()` لاختيار `1501`/`5101` في `DataJsonHelper.kt:364-377, 405-407`؛ فرض تطابق `treasury.currency == currency.name` و`sourceTreasuryId != destTreasuryId` في `LedgerWriter.kt:274, 851, 1089, 2042`؛ توحيد `FiscalCalendar(org.fiscalYearStartMonth)`؛ حذف 3 دوال `DELETE` الميتة في `Daos.kt:1163-1164, 1363-1367`؛ وفلترة `amountMinor == 0L` في `PartnerEquityUseCase.kt:330-352`.

### ب. الأمان وسام الذكي (AI) وWebView
1. **تطبيق تنقية PII فعلياً قبل الإرسال إلى Gemini Cloud AI (`H27`):** `f27043d` وسّع `AiPiiSanitizer` فقط ولم يعدّل `FirebaseErpAssistant.kt:104-192`، أو `AiToolExecutor.kt:172, 292, 297, 307`، أو `FirebaseNetworkAgent.kt:165`. يجب حجب `phone` و`ipAddress` و`notes` وتنقية النص النشط وسجل المحادثات.
2. **توصيل التشفير السحابي `DCV2` (`H11`):** ربط `DeviceCloudPasswordCrypto.registerAccountDek` وإيقاف توليد مفاتيح `DCV1` ومفاتيح النسخ التلقائي/`.rsc` الحتمية المشتقة من `uid`/`email`.
3. **حماية `RemoteDeviceWebScreen.kt`:** إضافة `shouldInterceptRequest` لمنع أي URI خارج `http://127.0.0.1:$expectedPort`، تمرير `useHttps` صراحةً (لا تفترض `port == 443` فقط)، وعدم مسح كوكيز العملية كاملة في `onDispose`.
4. **تقوية `RouterOsTerminalEngine.kt:404-506`:** تصنيف `/system/backup/load` و`/disk/format-drive` و`/import` و`/system/script/run` و`/ip/service/set` (على `api`/`api-ssl`) و`/user/set` كـ `CommandRiskLevel.DESTRUCTIVE`.
5. **تحقق `HTTPS` وpinning على LAN `api-ssl` 8729:** `MikrotikApiClient.kt:74-80` & `MikrotikClientFactory.kt:53-64`.
6. **توحيد `H12`:** إطالة أكواد الوكلاء `AGT-XXXX`، الترقية لـ PBKDF2-HMAC-SHA256 للـ PIN، وربط تفعيل كود `POS-XXXXXX` بالإيميل المدعو أو موافقة المالك، وتقييد `affectedKeys()` وحدود `size()` في `pos_orders`/`pos_tickets`/`verifications`.

### ج. الخدمات التشغيلية وPDF والبطاقات
1. **إصلاحات `PdfDocumentGenerator.kt` و`ReportsPdfGenerator.kt`:** تعقيم `/` و`\` في أسماء الملفات (لمنع كراش `FileNotFoundException`)، إضافة الترقيم لعدة صفحات، إعادة `paint.style = Paint.Style.FILL` وتمرير `resolvedOrgName` في صفحات المتابعة، وتغليف `PdfDocument`/`PdfRenderer`/`PFD` بـ `try/finally` لمنع OOM وتسريب الواصف.
2. **صلابة `CardStudioRepository.kt`:** فحص `card_batches.json.bak` عند التحميل، عزل `try/catch` لكل ملف حتى لا تُمسح القوالب، إضافة `templateMutex`، وتجميع `fd.sync()` (كل 10–25 كرتاً بدلاً من كل كرت منفرد).
3. **المحفظة والواتساب:** `PendingWalletVoucherDispatch.kt:194` (مسح الحجز إذا نُقل الكرت في السحابة)، `WhatsAppDispatcher.kt:361, 422` (استدعاء `onCancelled()` عند استبدال الطلب)، وإضافة `ClipData.newRawUri` على مشاركات `FileProvider` القديمة.
4. **إلغاء مهمات سام ERP وإعادة التفعيل المتكررة:** ربط `sendErpMessage` بـ `activeErpQueryJob` وإلغاؤه عند `clearChat()` (`AIAssistantViewModel.kt:457`)؛ إلغاء `serviceScope` في `SamMikrotikMessagingService.onDestroy()`؛ وإلغاء المسح الكامل غير المحدود في `AppResellerRepository.resolveUserUidByEmail` وجعل استرداد الكود idempotent لنفس `(uid, deviceId)`.

---

## 4) أولوية ثانوية (P2 — بعد استقرار الإصدار)
- ترقيع `sam-support-bot/` (مفتاح Gemini في هيدر `x-goog-api-key` بدلاً من `?key=`، `usesCleartextTraffic="false"`، حذف `Log` في ProGuard، وتشفير سجل محادثات واتساب).
- إضافة بصمة Google Play App Signing SHA-256 في `AppIntegrityGuard.kt:41`.
- نقل `firebase-appcheck-debug` إلى `debugImplementation` وإزالة التبعيات الأربع غير المستخدمة (`navigation-compose`, `retrofit`, `converter-moshi`, `logging-interceptor`) وتوحيد أرقام الإصدار في `gradle.properties`.
- نقل قراءات JSON وKeystore عند الإقلاع البارد إلى `Dispatchers.IO`، واستخدام `rememberSaveable` في `QuickCardGeneratorScreen`/`CardStudioScreen`/`SalesInvoicesScreen`/`VouchersScreen`.
- تقوية تشغيل `cloud-relay/deploy/` (`Dockerfile.accel-ppp` مبني مسبقاً، إزالة `flush ruleset` الكلي وتقييد SSH على الواجهة الخارجية في `nftables.conf`، إخلاء دوري لـ `Checker.cache`، إزالة العدادات من `/healthz` غير المصادقة، وإضافة Rate Limiting).

---

## 5) خطة التحقق والنشر المطلوبة بعد الإصلاح

### أ. اختبارات جديدة يجب إضافتها وتشغيلها
1. **اختبار Release-mode لـ `isVerifiedCloudSession`:** التحقق من قبول جلسة السوبر أدمن عندما يكون `fbUser.isEmailVerified == true` سواء كان `session.uid == fbUser.uid` أو `session.uid == sanitizedEmail`.
2. **اختبار `fetchRedeemedVouchersForUser`:** التحقق من أنه يستعلم بـ `uid` العميل الممرَّر وليس `currentAuthUid()` (UID الأدمن).
3. **اختبار `BackupRestoreUseCase` لفشل `verifyAll()`:** التحقق من عدم مسح/استبدال ملفات القرص عند تراجع معاملة SQLite، والتحقق من مسح الجداول الـ 6 القديمة.
4. **اختبار `CardStudioViewModel` لقفل المحفظة الرقمية:** التحقق من عدم إعادة `isSubmissionLocked = true` في `finally` بعد انتهاء callback التسليم.
5. **اختبار استعلامات `voucher_transfers` للوكيل:** وجود `.whereEqualTo("networkId", safeNetId)`.

### ب. أوامر التحقق قبل الرفع
- اختبارات Android:
  `gradle :app:testDebugUnitTest`
- بناء النسخة الإصدارية مع R8 Full Mode (مهم للتأكد من `@Keep` و`@JsonClass` و`versionCode >= 18`):
  `gradle :app:assembleRelease`

### ج. خطوات النشر الخادمي (بعد رفع التحديث ومراجعته)
1. **إعادة نشر قواعد وفهارس Firestore المحدّثة (بعد إصلاح `P0-2`):**
   `firebase deploy --only firestore:rules,firestore:indexes`
2. **اختبار وإعادة بناء `cloud-relay` على Vultr VPS (`ssh sam-vultr`):**
   - تشغيل `go test -v ./...` للتحقق من جميع اختبارات Go (بما فيها إصلاح `store.go`).
   - إعادة بناء حاوية `sam-relay` والتأكد من `GET /healthz` واختبار ربط `WireGuard` (`v7`) و`SSTP` (`v6`).

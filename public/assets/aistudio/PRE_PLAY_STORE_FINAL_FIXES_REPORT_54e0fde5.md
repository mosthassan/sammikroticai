# التقرير النهائي للإصلاحات الإلزامية قبل الرفع إلى Google Play — SamMikrotik

- **تاريخ التقرير:** `2026-12-21`
- **الكوميتات التي تمت مراجعتها:** `de77148`، `58980ab`، `6ebf0c4` (على `origin/main` / `V19`)
- **الإصدار المستهدف للمتجر:** `com.samtecai.sammikrotic` | `versionCode = 18` | `versionName = "8.0"` | `targetSdk = 36`

## ملخص الحالة الحالية
1. **إصلاحات `de77148` نجحت 100%:** تم التحقق من جميع البنود الـ 7 الوظيفية (إغلاق المستمعات عند الخروج، ترحيل `_at_`، كاش App Check، إصلاح `store.go` + اختبارات Go الجديدة، إغلاق صفحات PDF والترقيم لـ 10/10 مولّدات، تعطيل `restoreBackup(AppBackupData)`، `ClipData.newRawUri`، وتجميع `fd.sync()`).
2. **أساس التحديث الإجباري في `6ebf0c4` سليم (Fail-Open):** لا يقفل التطبيق أبداً عند انقطاع الإنترنت أو غياب الوثيقة، وقاعدة `app_config/version_control` في `firestore.rules` سليمة.
3. **خادم Vultr (`sam-vultr`)**: جارٍ تحديثه وتشغيل `go test -v ./...` وإعادة بناء `sam-relay` على `origin/main` (`de77148` / `6ebf0c4`).
4. **المطلوب الآن في Google Studio:** تنفيذ الـ **6 بنود العالية الإلزامية** + **لمسة أسماء الشبكات والأشخاص وفلترة الخطط في تبويب المشتركين** + **الرتوش المتوسطة** قبل بناء ملف `.aab` النهائي للمتجر.

---

## 0) قيود إلزامية للوكيل المنفّذ (Must Preserve)
- **ممنوع تعديل** النواة المحاسبية المحمية (`LedgerWriter`, `PostingRules`, `LedgerInvariants`, `AccountConstants`, `ExchangeRateResolver`) أو مخطط **Room v6** (`app/schemas`).
- **الحفاظ على ثوابت `cloud-relay` الإنتاجية:** `wss://relay.samtecai.com`، المنفذ الافتراضي `8728`، بدون TLS على `8728`، قراءة `WG_SERVER_PUBLIC_KEY` من `.env`، و`build.network: host`.
- **الحفاظ على** `versionCode = 18`، `versionName = "8.0"`، `@Keep` / `@JsonClass(generateAdapter = true)` لـ R8 Full Mode، و`@Config(sdk = [34])` في اختبارات Robolectric.

---

## 1) الـ 6 بنود العالية الإلزامية قبل الرفع إلى Google Play (HIGH Blockers)

### H1. منع الحذف الصامت لراوترات الأبراج المتشابهة عند الترقية (`RouterProfileModels.kt:152-190`)
- **الموقع:** `app/src/main/java/com/example/data/network/RouterProfileModels.kt:152-190, 550-561`
- **السبب الجذري:** `RouterProfileDeduplicator.areSameRouter` يعتبر أي راوترين لهما نفس `effectiveLanHost + apiPort + username` (مثل `192.168.88.1:8728` أو `10.0.0.1:8728` مع `admin`) **نفس الراوتر** حتى لو اختلف `routerMac` أو الاسم أو كلمة المرور أو كان أحدهما مربوطاً سحابياً والآخر برجاً محلياً منفصلاً! وبما أن `loadProfiles()` تدمج وتحفظ تلقائياً عند الإقلاع، فستُحذف راوترات الأبراج الثانوية للمستخدمين عند الترقية.
- **الإصلاح المطلوب:**
  - إذا كان لكلا البروفايلين `routerMac` غير فارغ ومختلفين: **يُعتبران راوترين مختلفين دائماً**.
  - إذا كان أحدهما فقط يملك `cloudRouterId` (والآخر محلي فقط `cloudRouterId == ""`): لا يُدمجان تلقائياً إلا إذا تطابق `routerMac` (غير فارغ) أو تطابق الاسم المخصّص وكلمة المرور معاً (وإلا أبقِهما منفصلين حمايةً لبيانات الأبراج).
  - عدم الكتابة فوق النص المشفّر `ENC:v1:` إذا فشل فك التشفير مؤقتاً (رجوع `""` من `AndroidKeyStore`) أثناء الدمج.

### H2. حفظ وضع المسار اليدوي للجلسة النشطة (`LOCAL_ONLY` / `CLOUD_ONLY` / `AUTO_PREFER_LAN`)
- **المواقع:**
  - `app/src/main/java/com/example/ui/screens/RouterLoginScreen.kt:288-300, 579, 674-677, 945-950`
  - `app/src/main/java/com/example/ui/viewmodel/RouterMonitoringViewModel.kt:110-166, 314, 340`
  - `app/src/main/java/com/example/data/network/remote/MikrotikClientFactory.kt`
  - `app/src/main/java/com/example/data/network/remote/SmartAutoRouteResolver.kt:219-230, 247`
- **السبب الجذري:** `connectMode` يُمرَّر إلى `verifyAndConnectRouter(...)` فقط ولا يُحفظ للجلسة النشطة؛ وبالتالي كل الشاشات داخل التطبيق (`HotspotUsers`, `VLAN`, `Terminal`, `Logs`, `Backups`, `Sam AI`) تستدعي `MikrotikClientFactory.createForProfile(active)` بالافتراضي `AUTO` الذي يتخطى LAN لراوترات `DUAL` (ذات `connectionType == CLOUD`).
- **الإصلاح المطلوب:**
  - حفظ خريطة ذاكرية `activeSessionConnectModeByRouterId` (داخل `MikrotikClientFactory` أو `SmartAutoRouteResolver`) تُضبط عند نجاح الدخول اليدوي وتُمسح عند تغيير الراوتر أو تسجيل الخروج.
  - عند استدعاء `createForProfile(profile, connectMode = RouterConnectMode.AUTO)` بدون تحديد وضع صريح، يُطبَّق الوضع المحفوظ للجلسة النشطة لهذا الراوتر تلقائياً.
  - تمرير `LOCAL_ONLY` أو `AUTO_PREFER_LAN` من `connectDiscoveredRouter` (`RouterLoginScreen.kt:288-300`) عند الاتصال براوتر مكتشف محلياً عبر MNDP.

### H3. منع تلف `host` أو `cloudRouterId` عند تبديل نوع الاتصال (`IP ↔ CLOUD`) أثناء تعديل راوتر `DUAL`
- **الموقع:** `app/src/main/java/com/example/ui/screens/RouterLoginScreen.kt:230-255, 717-720, 847-937`
- **السبب الجذري:** `hostInput` مشترك بين `cloudRouterId` وLAN IP؛ وعند الضغط على شريحة نوع الاتصال (`onConnectionTypeChange`) لا يتم تبديل محتوى `hostInput` مع `editingProfile.cloudRouterId` / `cloudLanFallbackInput`، فيُكتب الـ UUID مكان IP المحلي أو `10.0.0.1` مكان `cloudRouterId` عند الحفظ.
- **الإصلاح المطلوب:**
  - عند التبديل إلى `CLOUD` أثناء التعديل: حفظ قيمة `hostInput` الحالية (إن كانت IP/Domain صالحة) في `cloudLanFallbackInput` وتحميل `editingProfile.cloudRouterId` في `hostInput`.
  - عند التبديل إلى `IP` أو `DOMAIN`: تحميل `cloudLanFallbackInput` (أو `editingProfile.effectiveLanHost`) في `hostInput` دون مسح `cloudRouterId` المحفوظ في `editingProfile`.

### H4. إغلاق ثغرة Open Redirect في `AppVersionControlConfig.isAllowedStoreUrl`
- **الموقع:** `app/src/main/java/com/example/domain/update/AppVersionControl.kt:98-103`
- **السبب الجذري:** السطر `102` يحتوي على `|| lower.startsWith("https://")` مما يسمح بأي رابط خارجي عشوائي (تصيّد أو APK خبيث) إذا تغيّر حقل `playStoreUrl` في Firestore!
- **الإصلاح المطلوب:**
  - حذف `|| lower.startsWith("https://")` بالكامل.
  - التحقق بواسطة `Uri.parse(raw)` من السماح حصراً بـ:
    - `scheme == "market"`, `host == "details"`, `getQueryParameter("id") == "com.samtecai.sammikrotic"`
    - أو `scheme == "https"`, `host == "play.google.com"`, `path == "/store/apps/details"`, `getQueryParameter("id") == "com.samtecai.sammikrotic"`

### H5. منع النسخ الاحتياطي التلقائي ونقل الجهاز لـ Android 12+ (`data_extraction_rules.xml`)
- **المواقع:**
  - `app/src/main/AndroidManifest.xml:33-35`
  - `app/src/main/res/xml/data_extraction_rules.xml:6-19`
  - `app/src/main/res/xml/backup_rules.xml`
- **السبب الجذري:** على Android 12+ (API 31+)، وجود `data_extraction_rules.xml` فارغ (`<cloud-backup>` فارغ و`<device-transfer>` معلَّق) يتجاوز `android:allowBackup="false"` ويسمح بنقل قواعد Room و`EncryptedSharedPreferences` لجهاز آخر (ما يكسر عزل المستأجرين ويسبب انهيار `AEADBadTagException` لأن مفاتيح `AndroidKeyStore` لا تنتقل).
- **الإصلاح المطلوب:**
  - استبعاد جميع النطاقات صراحة داخل كلٍّ من `<cloud-backup>` و`<device-transfer>` في `data_extraction_rules.xml` (وكذلك داخل `<full-backup-content>` في `backup_rules.xml`):
    ```xml
    <exclude domain="root" path="."/>
    <exclude domain="file" path="."/>
    <exclude domain="database" path="."/>
    <exclude domain="sharedpref" path="."/>
    <exclude domain="external" path="."/>
    ```

### H6. فصل `firebase-appcheck-debug` إلى `debugImplementation` وحذف `logging-interceptor` غير المستخدمة
- **المواقع:**
  - `app/build.gradle.kts:161, 164`
  - `app/src/main/java/com/example/core/firebase/AppCheckInit.kt:9, 80`
- **السبب الجذري:** `firebase-appcheck-debug` مضافة عبر `implementation` مع `dependenciesInfo { includeInBundle = true }`، فتُشحن داخل ملف `.aab` الإنتاجي وتظهر في بيانات تبعيات Google Play! كما أن `logging-interceptor` غير مستخدمة إطلاقاً.
- **الإصلاح المطلوب:**
  - تقسيم دالة تهيئة مزوّد App Check إلى:
    - `app/src/debug/java/com/example/core/firebase/AppCheckProviderInstaller.kt` (يستدعي `DebugAppCheckProviderFactory`).
    - `app/src/release/java/com/example/core/firebase/AppCheckProviderInstaller.kt` (يستدعي `PlayIntegrityAppCheckProviderFactory` أو `RecaptchaAppCheckProviderFactory`).
  - تغيير `implementation(libs.firebase.appcheck.debug)` إلى `debugImplementation(libs.firebase.appcheck.debug)` وإزالة `implementation(libs.logging.interceptor)`.

---

## 2) إضافة لمسة «أسماء الشبكات والأشخاص وفلترة الخطط» في تبويب المشتركين

المطلوب أن يرى مالك التطبيق (Super Admin) داخل تبويب **«المشتركون وحالة الحسابات»** كلاً من **اسم الشبكة**، و**اسم صاحب الحساب**، و**البريد الإلكتروني** تلقائياً حتى للعملاء المفعّلين مباشرة أو عبر **كود وكيل** (وليس من طلبات التحويل فقط)، مع فلترة سريعة حسب الخطة.

### التعديلات المطلوبة
1. **إضافة `networkName` و`ownerDisplayName` إلى نبضة المستخدم (`recordUserHeartbeat`):**
   - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:1305-1335`: إضافة معاملين اختياريين `networkName: String? = null` و`ownerDisplayName: String? = null` وكتابتهما في `users/{uid}` عندما تكون قيمتهما غير فارغة.
   - `app/src/main/java/com/example/ui/viewmodel/CloudAuthSessionViewModel.kt:522-540`: تمرير `resolveCurrentNetworkName()` و`currentUser.value?.displayName` تلقائياً في `recordActiveUserHeartbeat(...)`، واستدعاء `recordActiveUserHeartbeat()` أيضاً عند حفظ/تحديث هوية الشبكة (`saveInitialNetworkIdentity`).
2. **إثراء نماذج المشتركين (`AdminSubscriptionModels.kt` و`FirestoreSyncManager.kt:1163-1299`):**
   - إضافة `val networkName: String = ""` و`val ownerDisplayName: String = ""` إلى `@Keep data class AdminSubscriberRecord` و`@Keep data class AdminCustomerInspectionResult`.
   - في `fetchActiveCloudSubscriptions()` و`inspectCustomerSubscription()`: تعبئة `networkName` و`ownerDisplayName` من `admin_active_subscriptions` أو من نبضة `users/{uid}` (مع fallback ذكي إلى `customerName` إن وُجد).
3. **تحديث واجهة `AdminSubscribersTabSection.kt`:**
   - عرض **اسم الشبكة**، **اسم الشخص (صاحب الحساب)**، و**الإيميل** بشكل واضح ومنفصل داخل `AdminSubscriberListCard` و`InspectedCustomerDetailCard`.
   - إضافة شريط **شرائح فلترة سريعة** أعلى قائمة المشتركين يعرض العدد لكل خطة:
     `الكل (N)` • `Pro Max (N)` • `Pro (N)` • `متوقف/منتهي (N)`
   - إضافة حقل **بحث وتصفية فورية** داخل القائمة بالاسم أو اسم الشبكة أو البريد الإلكتروني.

---

## 3) إصلاحات متوسطة ونظافة نهائية (`MEDIUM / LOW`)

1. **شاشة التحديث الإجباري (`ForceUpdateBlockingScreen.kt:107-121` & `MainActivity.kt:520-536`):**
   - إضافة `.verticalScroll(rememberScrollState())` داخل `Column` حتى لا تختفي أزرار «التحديث الآن» و«إعادة التحقق» على الشاشات الصغيرة أو عند تكبير خط النظام.
   - استخدام `rememberUpdatedState(isForceUpdateBlocked)` بدلاً من وضعها كمفتاح لـ `DisposableEffect`، وإضافة حارس `AtomicBoolean`/in-flight في `AppVersionControlManager.refreshFromCloud()`.
2. **إصلاح اختبار ProGuard القديم (`Stage3ReleaseAndCrashSafetyTest.kt:81-82`):**
   - تحديث نصوص الفحص في الاختبار لتطابق `@androidx.annotation.Keep` و`@com.squareup.moshi.JsonClass` الموجودة فعلياً في `app/proguard-rules.pro`.
3. **عيوب طرفية في إدارة الراوترات (`58980ab`):**
   - `RouterProfileModels.kt:281, 319-323`: السماح بإلغاء `isRememberPassword = false` أو مسح كلمة المرور صراحةً عند تعديل راوتر محفوظ (`preferIncomingFields = true`).
   - `RouterProfileModels.kt:269-278`: الحفاظ على `DOMAIN` عند دمج `DOMAIN + CLOUD`.
   - `RouterLoginScreen.kt:230, 612-677`: تصفير `isPasswordVisible = false` عند تحميل/إعادة تعيين نموذج الراوتر؛ تحديث `selectedProfileId` عند تغيير شريحة الفلتر حتى لا يتصل زر «تسجيل الدخول» براوتر مخفي؛ وإضافة حارس in-flight على `onRefreshAll`.
   - `MikrotikClientFactory.kt:121-131`: منع `AUTO_PREFER_LAN` من السقوط إلى HTTP Basic Auth محلياً بعد فشل Cloud Relay (حماية بيانات الدخول على شبكات Wi-Fi العامة).
4. **ذرية `CardStudioRepository.kt:718-731`:**
   - حساب `shouldSync` قبل الكتابة، وتنفيذ `knownIds.addAll(newIds)` وتحديث `pendingJournalSyncCount` **بعد** نجاح `FileOutputStream.use { ... }` فقط.
5. **نظافة المستودع:**
   - حذف الملفات المهملة المتبقية في `public/assets/aistudio/`: `FINAL_REMAINING_FIXES_FOR_GOOGLE_STUDIO_751bdfd8.md`، `image_d3532e16.png`، و`image_eadd3e1c.png`.
   - إزالة الـ 4 imports غير المستخدمة في `AuditRemediationVerificationTest.kt:15, 17, 18, 47`.

---

## 4) خطة التحقق وبناء نسخة Google Play النهائية
1. **اختبارات الوحدة:** إضافة اختبارات تغطي `isAllowedStoreUrl`، `areSameRouter` مع اختلاف `routerMac`، ثبات `activeSessionConnectModeByRouterId`، و`networkName`/`ownerDisplayName` في `AdminSubscriberRecord`، ثم تشغيل:
   `gradle :app:testDebugUnitTest`
2. **بناء الحزمة الموقّعة للمتجر:**
   `gradle :app:bundleRelease` (بمفتاح الإنتاج، والتحقق من `versionCode = 18` و`versionName = "8.0"` وخلوها من `firebase-appcheck-debug`).
3. **خطوات Firebase Console قبل الإطلاق:**
   - تنفيذ `firebase deploy --only firestore:rules,firestore:indexes` (لتفعيل `app_config/version_control`).
   - إنشاء وثيقة `app_config/version_control` بالقيم المبدئية: `forceUpdateEnabled: false`، `minRequiredVersionCode: 18`، `latestVersionCode: 18`، `playStoreUrl: "market://details?id=com.samtecai.sammikrotic"`.

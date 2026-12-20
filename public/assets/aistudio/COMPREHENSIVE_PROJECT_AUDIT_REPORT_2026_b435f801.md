# التقرير الشامل للمراجعة التقنية والخدمية والأمنية — مشروع SamMikrotik

- **تاريخ التقرير:** `2026-12-20`
- **المستودع:** `sammikroticai` (`app/`, `cloud-relay/`, `firestore.rules`, `firestore.indexes.json`, `sam-support-bot/`, إعدادات Gradle/R8/Tests)
- **نوع المراجعة:** تدقيق ثابت شامل للقراءة فقط (Read-Only Deep Audit) عبر 5 مسارات متوازية:
  1. النواة المحاسبية (IFRS) وقاعدة البيانات (`Room`) والنسخ الاحتياطي وعزل المستأجرين.
  2. الأمان والمصادقة والتشفير والصلاحيات (RBAC) وقواعد `firestore.rules` والخدمات المساندة.
  3. طبقة الشبكة (MikroTik / Ubiquiti / OpenWrt) والوصول عن بُعد وخادم `cloud-relay/` (Go + Docker).
  4. الخدمات التشغيلية (الكروت، المحفظة السحابية POS، الوكلاء، الإشعارات، PDF) وسام الذكي (AI).
  5. المعمارية العامة وواجهات Compose وR8 Full Mode وفهارس `Firestore` وجودة البناء والاختبارات.

> **ملاحظة نطاق التقرير (مستثنيات مقصودة):**
> بناءً على طلب مالك المشروع، تم **تخطي واستبعاد أعطال التفعيل والاشتراكات اليدوية** (المزامنة التلقائية لاشتراك العميل، نموذج التفعيل السحابي المباشر وحل الإيميل وإشعار التفعيل، إشعار الرفض، ضغط/رفع صورة سند التحويل `ReceiptImageCodec`، مستمع الطلبات المعلقة للمسؤول، تبويب فحص المشتركين النشطين، ثغرة التفعيل المؤقت 24 ساعة، زر `Reset License`، ونص خطأ `402`) لأنها مُسلَّمة لوكيل آخر ويتم إصلاحها حالياً.
> *(تبقى في هذا التقرير الثغرات الأمنية والبنيوية العامة مثل قواعد `firestore.rules` لأكواد الوكلاء، و`signInDirectly`، وميزة «التفعيل المباشر لجهاز» للوكلاء التي تخصم الرصيد ولا تفعّل الجهاز، والفهارس المركّبة في `firestore.indexes.json`.)*

---

## 0) قيود إلزامية للوكيل المنفّذ (Must Preserve)

قبل تنفيذ أي إصلاح من هذا التقرير، التزم تماماً بالتالي:
1. **عدم مخالفة القواعد المحاسبية العشر (IFRS Prohibitions):** ممنوع `OnConflictStrategy.REPLACE` على الجداول المالية/القيود، ممنوع `fallbackToDestructiveMigration`، ممنوع `Double`/`Float` للمبالغ أو أسعار الصرف، ممنوع توليد أرقام المستندات بـ `System.currentTimeMillis()` أو العشوائية، ممنوع الحذف الفيزيائي (`DELETE`) للمستندات والقيود، ممنوع مطابقة أنواع الحسابات بالنصوص (`.contains`)، ممنوع تخزين الأرصدة المشتقة كمصدر حقيقة، ممنوع تجاوز `LedgerWriter`، ممنوع ابتلاع الاستثناءات داخل المعاملات المالية، وممنوع نسب تكلفة مبيعات (COGS) تقديرية.
2. **الحفاظ على سلامة مخطط Room v6 والترقيات (`app/schemas`)** وإضافة اختبارات هجرة (`MigrationTestHelper`) عند تعديل `MIGRATION_3_4`.
3. **الحفاظ على ثوابت خادم الوصول عن بُعد الإنتاجية (`cloud-relay`):** الدومين `wss://relay.samtecai.com`، المنفذ الافتراضي `8728`، قراءة `WG_SERVER_PUBLIC_KEY` من `.env`، إبقاء `build.network: host` في `docker-compose.yml`، ورسائل تشخيص `no route to host`.
4. **الحفاظ على توافق R8 Full Mode:** تغليف `-repackageclasses 'o'` يتطلب `@Keep` أو `@JsonClass(generateAdapter = true)` على جميع نماذج JSON/DTO/Firestore.
5. **بيئة اختبارات Robolectric:** الالتزام بـ `@Config(sdk = [34])` في اختبارات Robolectric للعمل في حاويات البناء غير المتصلة بالإنترنت.

---

## 1) التقييم التنفيذي ونقاط القوة المؤكدة

### أ. بطاقة التقييم (Executive Scorecard)

| المحور | التقييم | الخلاصة التنفيذية |
| :--- | :---: | :--- |
| **النواة المحاسبية (IFRS) وقاعدة البيانات** | **7.5 / 10** | نواة القيد المزدوج والـ Triggers ممتازة، لكن توجد أعطال حرجة في `MIGRATION_3_4`، و`pullExchangeRates`، و`BackupRestoreUseCase`، وبعض معالجات فروق العملة والأصول. |
| **الأمان والمصادقة وقواعد `Firestore`** | **4.5 / 10** | تشفير Keystore المحلي وحماية SSRF قويان، لكن توجد ثغرات حرجة في `firestore.rules` (تزوير أكواد الوكلاء وتمديد الصلاحية، الاستيلاء على الشبكات) وفي `signInDirectly` وفي `cloud-relay`. |
| **الشبكة والميكروتك والوصول عن بُعد (`cloud-relay`)** | **7.0 / 10** | عزل RFC1918 و`nftables` وWebSocket Backpressure قوية، لكن توجد أعطال عالية في SOCKS4 لـ RouterOS v6، إبقاء `/ip/socks` مفتوحاً بعد إلغاء الربط، تسريب أسرار `.rsc` على v6، وعواصف `429` في البروكسي المحلي. |
| **الخدمات التشغيلية (الكروت، POS، الوكلاء، PDF، AI)** | **6.5 / 10** | التوليد التشفيري للبطاقات وسياسة نماذج `gemini-3.8-flash` ممتازتان، لكن «التفعيل المباشر لجهاز» يخصم الرصيد دون تفعيل، وتوزيع الكروت السحابي غير ذري، وقراءات سام الذكي الحية تعود `0`، وهناك أعطال PDF وتسريب PII إلى AI. |
| **المعمارية وR8 والبناء والاختبارات** | **6.5 / 10** | R8 Full Mode و121 ملف اختبار نقاط قوة كبيرة، لكن `firestore.indexes.json` فارغ، وMoshi يعمل بالانعكاس تحت R8 بدون `@JsonClass`، وهناك غياب `BackHandler` وأعلام متسرّبة في `MainActivity` و29 اختبار Robolectric على `sdk = [36]`. |

### ب. جدول الالتزام بالمحظورات المحاسبية العشر (IFRS 10 Prohibitions)

| # | المحظور | الحالة | الملاحظات المؤكدة في الكود |
| :-: | :--- | :---: | :--- |
| 1 | منع `OnConflictStrategy.REPLACE` على الجداول المالية/القيود | **مخالفة** | `FirestoreSyncManager.kt:1592` (`INSERT OR REPLACE INTO currency_rates`)، `BackupRestoreUseCase.kt:590,735,758,778,794,812,834`، `AppDatabase.kt:164`. (كافة Room DAOs تستخدم `ABORT` أو `IGNORE`.) |
| 2 | منع `fallbackToDestructiveMigration` | **مطابق** | غير موجود في `AppDatabase.kt:210-231` أو أي ملف آخر. |
| 3 | منع `Double`/`Float` للمبالغ وأسعار الصرف | **مخالفة جزئية** | `DataJsonHelper.kt:134,345-359,392-403` يستخدم `Double` (`optDouble`/`getDouble` * `100.0`). النواة الأساسية (`Money`, `ExchangeRate`, `PostingRules`, `LedgerWriter`, `PartnerEquityUseCase`) تعتمد `Long`/`BigInteger` بدقة. |
| 4 | منع توليد أرقام المستندات بـ `currentTimeMillis` أو العشوائية | **مطابق** | جميع أرقام المستندات والقيود تأتي من `LedgerWriter.allocateNextDocNumber` (`LedgerWriter.kt:2473-2484`). |
| 5 | منع الحذف الفيزيائي للمستندات والقيود المالية | **مطابق (مع خطر كامن)** | SQLite Triggers تمنع `DELETE`/`UPDATE` على `journal_entries` و`journal_lines` و`currency_rates` (`AppDatabase.kt:233-284`). توجد 3 دوال `DELETE` غير مستخدمة في `Daos.kt:1163,1363,1366`. |
| 6 | منع مطابقة أنواع الحسابات بالنصوص | **مخالفة جزئية** | النواة تستخدم ثوابت `AccountConstants` وEnums. المخالفة في `DataJsonHelper.kt:365-377` (`.contains(...)` لتصنيف `1501` مقابل `5101`). |
| 7 | منع تخزين الأرصدة المشتقة كمصدر حقيقة | **مخالفة جزئية** | جميع أرصدة الخزائن والأطراف تُشتق من `journal_lines`، باستثناء `assets.accumulatedDepreciationMinor` (`Entities.kt:214`, `Daos.kt:1390`, `LedgerWriter.kt:1274-1283,1326,2049`) الذي ينحرف عند إلغاء قيد إهلاك. |
| 8 | منع تجاوز `LedgerWriter` | **مطابق** | `AppDatabase.journalDao()` داخلي (`internal`)؛ كل الكتابات تتم عبر `LedgerWriter.persistJournalDraft` (`LedgerWriter.kt:2486-2527`) ما عدا الاستعادة الجماعية. |
| 9 | منع ابتلاع الاستثناءات داخل المعاملات المالية | **مخالفة في `PosWalletViewModel`** | داخل `LedgerWriter` لا يوجد ابتلاع، لكن `PosWalletViewModel.kt:1474-1484,1542-1610` يلتقط أخطاء `LedgerWriter` بـ `runCatching` ويظهر رسالة نجاح. |
| 10 | منع تقديرات نسبية عشوائية لتكلفة المبيعات (COGS) | **مطابق** | تكلفة الخدمة (`5101`) تُغذّى فقط من فواتير ومشتريات مزودي الإنترنت المباشرة؛ الكروت تُتتبّع بالكمية فقط (`stock_movements`). |

### ج. أبرز نقاط القوة المؤكدة
- **نواة محاسبية متوازنة ومحصّنة:** `JournalDraft` (`app/src/main/java/com/example/core/ledger/JournalDraft.kt:17-53`) يفرض عدم السالبية وتفرّد المدين/الدائن وإلزامية `partyId` و`assertBalanced()`. `PartnerEquityUseCase` (`app/src/main/java/com/example/domain/usecase/PartnerEquityUseCase.kt:200-311`) يطبق توزيع Hare-Niemeyer بالأعداد الصحيحة (`BigInteger`).
- **Triggers غير قابلة للتعديل والتحقق الفوري:** `AppDatabase.installTriggers` (`app/src/main/java/com/example/data/local/AppDatabase.kt:233-284`) يثبّت 6 `BEFORE UPDATE`/`BEFORE DELETE` Triggers. `LedgerWriter` يشغّل `invariants.verifyEntry(entryId)` عند كل ترحيل (`LedgerWriter.kt:2525`) و`invariants.verifyAll()` (`data/ledger/LedgerInvariants.kt:29-223`).
- **حماية SSRF وعزل نفق الـ VPS:** `PrivateIpGuard` (`app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumSecurity.kt:27-121`) و`tunnel.ValidateTarget` (`cloud-relay/internal/tunnel/validator.go:22-81`) يقتصران على IPv4 RFC1918 الحرفية، و`nftables.conf:31-35` يمنع التوجيه (`forward drop`) بين العملاء.
- **حماية Android Manifest وTLS وWebView:** `allowBackup="false"`، `usesCleartextTraffic="false"`، `FileProvider` و`SamMikrotikMessagingService` غير مصدَّرَين (`exported="false"`)، `RemoteDeviceWebScreen.kt:603-610` يلغي أخطاء SSL (`handler?.cancel()`) ويمنع `file://` و`mixed content`، و`PrivateLanHttpClient` يفرض `endpointIdentificationAlgorithm = "HTTPS"`.
- **تشفير Keystore المحلي:** كلمات مرور الراوترات والأجهزة في `RouterCredentialsCryptoHelper.kt:35-97` و`BackupPassphraseStorage.kt:29-87` مشفّرة بـ AES-256-GCM وتفشل بأمان (`fail-closed`) على الأجهزة الحقيقية.
- **التوليد التشفيري للبطاقات:** `CryptographicCardCodeEngine` يستخدم `SecureRandom` فقط مع أبجدية آمنة (`23456789ABCDEFGHJKMNPQRSTUVWXYZ`) وفلترة الأنماط المتوقعة ومنع التكرار عبر جميع الدفعات التاريخية، و`CardPdfDocumentGenerator` يقسم المهام >20 صفحة ويغلق كل `PdfDocument` في `finally`.
- **البيع الذري في المحفظة السحابية (POS):** `popAndSellVoucherAtomically()` و`popAndSellSpecificVoucherAtomically()` (`FirestoreSyncManager.kt:3617-3867`) يتحققان من `AVAILABLE` والملكية داخل Firestore Transactions (`Source.SERVER`).
- **الالتزام الكامل بسياسة Gemini الحديثة:** جميع عملاء السحابة يستخدمون `Firebase.ai(backend = GenerativeBackend.googleAI())` عبر `FirebaseAiModelPolicy` (`gemini-3.8-flash` ← `gemini-3.5-flash-lite`) بدون أي نماذج متقاعدة، مع `AiPiiSanitizer` وallowlist صارم لـ `RouterOSCopilotEngine`.
- **تنظيم البناء و`AppViewModel`:** `AppViewModel.kt` (1,110 أسطر) يعمل كـ Facade فوق 5 ViewModels متخصصة؛ R8 Full Mode و`Log` stripping مفعّلان في Release؛ و`allowMainThreadQueries()` محصور في `AppDatabase.createInMemory()` للاختبارات.

---

## 2) الأعطال والثغرات الحرجة (CRITICAL / P0)

### C1. تزوير أكواد الوكلاء وتصفير المديونية وتمديد الصلاحية لعام 2100 في `firestore.rules`
- **الموقع:**
  - `firestore.rules:630-667`, `firestore.rules:680-708`
  - `cloud-relay/internal/entitlement/checker.go:170-192`
- **السبب الجذري:**
  1. قاعدة `activation_vouchers/{voucherCode}` (`allow create` الأسطر 680–694) تتحقق من `quotaKey in ['PRO_3M', 'PRO_6M', 'PRO_1Y', 'ENTERPRISE_1Y']` ومن خصم الحصة بمقدار 1، لكنها **لا تتحقق أبداً من تطابق `tier` أو `durationMonths` مع `quotaKey`** (ولا تضع حداً أعلى لـ `durationMonths`).
  2. قاعدة `app_resellers/{resellerUid}` (`allow update` الأسطر 640–642) تستخدم `>=` لحقول `totalSoldAmount` و`totalCommissionEarned` و`unsettledBalanceDue`، مما يسمح بزيادة مقدارها `0` لكل كود يصدره الوكيل.
  3. قاعدة `activation_vouchers/{voucherCode}` (`allow update` الأسطر 695–708) **لا تتحقق من `usedAtEpochMs` مقابل `request.time`** ولا تقيّد `affectedKeys()`.
- **الأثر والاستغلال:**
  - يمكن لوكيل خبيث أو حساب وكيل مخترق استهلاك حصة `PRO_3M` واحدة لإصدار كود `tier = "ENTERPRISE"` لمدة `durationMonths = 1200` (100 عام) وبمديونية `0` ريال!
  - يمكن لأي مستخدم مسجّل يمتلك كوداً صالحاً أن يكتب `usedAtEpochMs` في المستقبل (مثل عام 2100)، وخادم `cloud-relay/internal/entitlement/checker.go:180` يحسب `expiryMs := v.UsedAtEpochMs + (months * 30 * dayMs) + ...` فيحصل على وصول Pro Max أبدي!
- **الإصلاح المطلوب:**
  - فرض مطابقة صريحة بين `quotaKey` و`(tier, durationMonths)` عند `create` (مثال: `PRO_3M => tier == 'PRO' && durationMonths == 3`، `ENTERPRISE_1Y => tier == 'ENTERPRISE' && durationMonths == 12`).
  - عند `update`: فرض `request.resource.data.diff(resource.data).affectedKeys().hasOnly(['status', 'usedByUid', 'usedByDeviceId', 'usedAtEpochMs'])` واشتراط أن يكون `usedAtEpochMs` ضمن هامش دقائق من `request.time.toMillis()` (أو استخدام Server Timestamp).
  - نقل إصدار أكواد الوكلاء واحتساب العمولات والمديونية إلى Cloud Function موثوقة بدلاً من كتابة العميل المباشرة.

### C2. الاستيلاء على شبكات الآخرين وحجز إيميلاتهم عبر `global_role_directory` و`!exists(/users/{networkId})`
- **الموقع:** `firestore.rules:92, 190-252, 327-334`
- **السبب الجذري:**
  1. قواعد `global_role_directory/{emailKey}` (`allow create` الأسطر 199–204)، و`access_codes_index/{code}` (الأسطر 249–250)، و`networks/{networkId}/access_codes/{code}` (الأسطر 331–332) تسمح بالإنشاء إذا كان `!exists(/databases/$(database)/documents/users/$(networkId)) || networkId == request.auth.uid`. ولأن `/users/{uid}` لا تُنشأ إلا مع الـ Heartbeat ويمكن للمستخدم حذفها (سطر 92)، يمكن أن يصبح `!exists(...)` صحيحاً لشبكة ضحية آخر!
  2. يمكن لأي مستخدم غير تابع إنشاء `global_role_directory/{victimEmail}` مسبقاً لأي إيميل غير مسجّل بدور `DISTRIBUTOR_AGENT` أو `POS_MERCHANT` تحت شبكته.
- **الأثر والاستغلال:**
  - إذا لم يكن لدى الضحية وثيقة `/users/{victimNetworkId}`، يمكن للمهاجم تسجيل إيميل ثانٍ كـ `DISTRIBUTOR_AGENT` في شبكة الضحية وتجاوز `isAuthorizedAgentOfNetwork` للوصول إلى `parties` و`portal_snapshot` و`verifications` و`packages` و`pos_orders` و`pos_tickets` و**جميع `wallet_vouchers`** (بيانات كروت الهوتسبوت كنص صريح).
  - حجز إيميل ضحية مسبقاً يجعله `isCallerSubordinateRole() == true` فيُحرم دائماً من التسجيل كـ `NETWORK_OWNER`.
- **الإصلاح المطلوب:**
  - حذف الشرط `!exists(/databases/$(database)/documents/users/$(networkId))` من جميع القواعد واشتراط `request.resource.data.get('networkId', '') == request.auth.uid` حصراً (و`networkId == request.auth.uid` تحت `networks/{networkId}`).
  - استبدال الإنشاء المباشر لسجلات إيميلات الغير في `global_role_directory` بنظام دعوات أو Cloud Function.

### C3. تجاوز الترخيص المحلي وفتح واجهة المسؤول عبر الإدخال اليدوي للإيميل (`signInDirectly`)
- **الموقع:**
  - `app/src/main/java/com/example/ui/screens/CloudSyncSheet.kt:1312-1353`
  - `app/src/main/java/com/example/ui/viewmodel/CloudAuthSessionViewModel.kt:157-159, 225, 966-977`
  - `app/src/main/java/com/example/data/auth/AuthManager.kt:679-704`
  - `app/src/main/java/com/example/util/LicenseManager.kt:207-222, 646, 657, 695`
  - `app/src/main/java/com/example/MainActivity.kt:568`
  - `app/src/main/java/com/example/ui/ai/AIAssistantViewModel.kt:677`
- **السبب الجذري:** يسمح `CloudSyncSheet.kt:1338` بكتابة أي إيميل يدوياً واستدعاء `signInDirectly(customEmailInput)`، مما ينشئ `UserSession` بدون أي مصادقة Firebase Auth، ثم يمرَّر الإيميل غير الموثّق إلى `licenseManager.currentUserEmail` و`isAdmin` (بينما إيميلات المسؤولين موجودة كنص صريح في `firestore.rules:73`).
- **الأثر والاستغلال:** كتابة أحد إيميلي المسؤول يفتح محلياً `SubscriptionTier.ENTERPRISE` بلا حدود (فواتير، أجهزة، وكلاء، طيف Wi-Fi، إزالة العلامة المائية)، ويفتح `AdminDashboardScreen` (لأن `MainActivity.kt:568` يفحص `canAccessRouterOsSettings(activeRole)` فقط)، ويفعّل تشخيصات Super Admin لسام الذكي. *(تبقى عمليات Firestore الإدارية و`cloud-relay` محمية بالتوكن الحقيقي.)*
- **الإصلاح المطلوب:**
  - إزالة الإدخال اليدوي غير الموثّق للإيميل (`signInDirectly`) من نسخ الإنتاج.
  - قراءة `AdminAuthPolicy.isAdmin(...)` و`LicenseManager.currentUserEmail` حصراً من `FirebaseAuth.getInstance().currentUser` بشرط `isEmailVerified == true`.
  - فرض حارس `isAdmin` مباشرة في `MainActivity.kt:568` وداخل `AdminDashboardScreen`.

### C4. ثغرات حرجة لتجاوز الصلاحيات وApp Check وDoS في خادم `cloud-relay`
- **الموقع:**
  - `cloud-relay/internal/entitlement/checker.go:111-128, 223-273`
  - `cloud-relay/internal/gateway/server.go:132-135`
  - `cloud-relay/internal/auth/firebase.go:196-236, 287-347`
  - `cloud-relay/.env.example:21`
- **الأسباب الجذرية والأثر:**
  1. **تجاوز الاشتراك وتسميم الكاش عبر `X-Sam-Device-Id`:** `verifyRSALicense` يطابق `payload.DeviceID` مع الهيدر القادم من المهاجم `X-Sam-Device-Id`، ومفتاح RSA لا يحتوي على ربط بـ `uid`/`email`. يمكن لأي شخص يملك توكن RSA واحداً قراءة `deviceId` منه وتمريره لفتح `ENTERPRISE` لأي `uid` وتسميم `c.cache[cleanUID]` لـ 5 دقائق.
  2. **تجاهل `email_verified` في `isAdminEmail`:** `server.go:134` لا يمرر `user.EmailVerified` إلى `CheckAccess`.
  3. **تخطي فحص `aud` في `VerifyAppCheck`:** عندما يكون `FIREBASE_PROJECT_NUMBER` فارغاً (القيمة الافتراضية في `.env.example`)، لا يفحص الخادم `claims.Aud`؛ فيقبل App Check tokens صادرة لأي مشروع Firebase آخر حتى لو كان `REQUIRE_APP_CHECK=true`.
  4. **هجوم تضخيم DoS غير مصادق عبر `kid` عشوائي:** أي JWT يحمل `kid` غير موجود في الكاش يُطلق فوراً طلب HTTP متزامن إلى خوادم Google Certs/JWKS دون `singleflight` أو Cooldown، مما يستنزف الـ Goroutines ويؤدي لحظر عنوان VPS من Google.
- **الإصلاح المطلوب:**
  - ربط مفاتيح RSA بـ `uid` (أو التحقق الخادمي في Firestore وعدم كاش نتيجة الهيدر لكل UID بدون ربط).
  - تمرير `user.EmailVerified` واشتراطه قبل قبول `isAdminEmail`.
  - إلزام فحص `claims.Aud` دائماً مقابل `projects/<projectNumber>` / `projects/<projectID>` وإفشال إقلاع الخادم إذا كان `REQUIRE_APP_CHECK=true` و`FIREBASE_PROJECT_NUMBER` فارغاً.
  - تغليف تحديث JWKS/Certs بـ `singleflight` ومهلة تحديث دنيا (مثل 30 ثانية) مع رفض فوري لأي `kid` مجهول أثناء المهلة.

### C5. انهيار مضمون في `MIGRATION_3_4` عند ترقية قواعد بيانات v1–v3
- **الموقع:** `app/src/main/java/com/example/data/local/AppDatabase.kt:135-166` (الأسطر 144–154 و164) مقابل `Entities.kt:259-263` و`app/schemas/.../{1..6}.json`
- **السبب الجذري:**
  1. السطر `164` ينفّذ `INSERT OR REPLACE INTO number_sequences (docType, fiscalYear, nextVal) ...` بينما اسم العمود الصحيح في كافة الإصدارات 1–6 هو **`nextValue`**.
  2. الأسطر `144-154` تعيد ترقيم الصفوف المكررة فقط (`WHERE entryNumber IN (...)`) عبر `COUNT(*)`، ما قد يولّد رقماً يتصادم مع صف غير مكرر (مثل `[1, 1, 2]` تصبح `[1, 2, 2]`) فيفشل إنشاء الفهرس الفريد `index_journal_entries_entryNumber`.
- **الأثر:** `SQLiteException: table number_sequences has no column named nextVal` (انهيار دائم عند الإقلاع) لأي مستخدم يحدّث من إصدار DB رقم 1 أو 2 أو 3.
- **الإصلاح المطلوب:** تصحيح `nextVal` إلى `nextValue` (باستخدام `INSERT OR IGNORE` + `UPDATE`)، وإعادة ترقيم نظيفة لجميع صفوف `journal_entries` (أو إسناد `MAX(entryNumber) + rank`) عند وجود تكرارات، مع إضافة اختبار `MigrationTestHelper` يغطي `1 -> 6` و`3 -> 4`.

### C6. إسقاط Triggers أسعار الصرف واستخدام `INSERT OR REPLACE` في `pullExchangeRates`
- **الموقع:** `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:1588-1610`
- **السبب الجذري:** يسقط الـ Triggers (`prevent_currency_rates_update` و`prevent_currency_rates_delete`) خارج `db.withTransaction` وبدون `try/finally`، ثم ينفّذ `INSERT OR REPLACE INTO currency_rates` مع سعر احتياطي ثابت `535_000_000L` (السطر 1601) عند نقص الحقل.
- **الأثر:** مخالفة صريحة للمحظور #1 (تعديل الأسعار التاريخية وتخريب سجل المراجعة)، ولو فشل أي صف في `executeInsert()` فلن يُنفَّذ السطر 1609 وتبقى `currency_rates` بلا حماية حتى إعادة فتح القاعدة.
- **الإصلاح المطلوب:** تغليف العملية داخل `db.withTransaction` باستخدام `INSERT OR IGNORE` (append-only) بدون إسقاط الـ Triggers، وتخطي/رفض أي سجل بسعر غير موجب أو ناقص بدلاً من القيمة الثابتة `535_000_000L`.

### C7. أعطال فساد البيانات في النسخ الاحتياطي والاستعادة (`BackupRestoreUseCase`)
- **الموقع:**
  - `app/src/main/java/com/example/domain/usecase/BackupRestoreUseCase.kt:142, 501-512, 852-968, 983-995`
  - `app/src/main/java/com/example/util/DataJsonHelper.kt:441-569`
- **الأسباب الجذرية:**
  1. لا يمسح 6 جداول قبل الاستعادة (`treasury_accounts`, `fiscal_periods`, `number_sequences`, `idempotency_keys`, `audit_log`, `ai_training_examples`)، فتتسرّب بيانات قديمة إلى الدفتر المستعاد.
  2. التصدير يستخدم `getAllTreasuriesSync()` (`Daos.kt:1246`) الذي يرشّح `WHERE isActive = 1` فقط، فتسقط الخزائن المؤرشفة المرتبطة بقيود تاريخية، وبعد الاستعادة يعيد `INNER JOIN treasury_accounts` رصيد `0`.
  3. تُكتب ملفات JSON وSharedPreferences (`network_devices.json`، `network_config.json`، القوالب، الدفعات، الراوترات) داخل `db.withTransaction` **قبل** `invariants.verifyAll(failFast = true)` (سطر 967)؛ فإذا فشل التحقق المحاسبي يتراجع SQLite بينما تبقى ملفات القرص مستبدَلة (Split-Brain).
  4. `DataJsonHelper.parseBackupDataFromJson`/`exportBackupDataToJson` يتجاهلان جميع الجداول المحاسبية الـ 14؛ فاستدعاء `restoreBackup(AppBackupData)` يمسح المحاسبة بالكامل ويعيدها فارغة!
- **الإصلاح المطلوب:** إضافة `getAllTreasuriesIncludingInactiveSync()` للتصدير؛ مسح جميع الجداول نظيفاً وإدراجها بـ `INSERT` وليس `REPLACE`؛ إتمام `db.withTransaction` و`verifyAll(failFast = true)` قبل الكتابة على القرص ثم مزامنة `CurrencyCode.FUNCTIONAL`/`RateZone.DEFAULT` من جدول `organizations` المستعاد؛ وإكمال تسلسل الجداول المحاسبية في `AppBackupData` أو إزالة الدالة غير المكتملة.

### C8. نقص في عزل المستأجرين عند تسجيل الخروج أو تبديل الحساب
- **الموقع:**
  - `app/src/main/java/com/example/data/auth/TenantIsolationManager.kt:45-81, 204-306`
  - `app/src/main/java/com/example/ui/viewmodel/AppViewModel.kt:296-321`
  - `app/src/main/java/com/example/domain/network/DeviceOutageWatchdog.kt:35-68`
  - `app/src/main/java/com/example/domain/network/VlanTelemetryService.kt:36-45`
  - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:2964-2968`
  - `app/src/main/java/com/example/data/ai/AiTrainingRepository.kt:597`
- **الأسباب الجذرية:**
  1. **ملفات `filesDir` منسية:** `pending_wallet_vouchers_queue.json` و`pending_voucher_transfers_queue.json` (تحتوي على كروت/أكواد غير متزامنة).
  2. **مجلدات `cacheDir` منسية:** السطر 283 يمسح فقط `docs`, `exports`, `cards_pdf` ويتجاهل `backups` (نسخ احتياطية وcrash dumps)، `scripts` (ملفات `.rsc`)، و`mikrotik_scripts`.
  3. **تفضيلات غير ممسوحة أو ممسوحة خطأً:** `sam_ai_knowledge_cache` غير ممسوحة؛ `sam_ai_encrypted_prefs` تُمسح بـ `getSharedPreferences(...).edit().clear()` بدلاً من `deleteSharedPreferences(...)`؛ و`LicenseManager` (`sammikrotik_secure_license_prefs`) لا تُصفَّر حالته للمستأجر السابق.
  4. **متغيرات ذاكرة ومستمعات Firestore غير متوقفة:** `CurrencyCode.FUNCTIONAL` و`RateZone.DEFAULT` و`AppClock` لا يُعاد ضبطها؛ لا يُستدعى `VlanTelemetryService.invalidateCache()` ولا `DeviceOutageWatchdog.resetForTenantSwitch()` (مع إلغاء مهمة `WorkManager`)؛ ولا يُستدعى `posWalletViewModel.release()` في `onWipeLocalTenantWorkspace` أو `onEnsureWorkspaceBoundToTenant` فتبقى حتى **5 مستمعات Firestore** (`wallet_vouchers` و`voucher_transfers` و`portal_snapshot`) نشطة مع بيانات المستأجر السابق!
- **الإصلاح المطلوب:** استكمال قائمة الملفات والمجلدات والتفضيلات الممسوحة، استخدام `deleteSharedPreferences` لملفات Tink المشفّرة، تصفير الثوابت الذاكرية وحالة الترخيص (مع حفظ مفاتيح مكافحة التلاعب الخاصة بالجهاز فقط)، وإضافة استدعاء `posWalletViewModel.release()` و`VlanTelemetryService.invalidateCache()` و`DeviceOutageWatchdog.resetForTenantSwitch(appCtx)`.

### C9. ميزة «تفعيل مباشر لجهاز» للوكلاء تخصم الرصيد وتراكم المديونية دون تفعيل جهاز العميل!
- **الموقع:**
  - `app/src/main/java/com/example/data/reseller/AppResellerRepository.kt:56-90, 529-578`
  - `app/src/main/java/com/example/ui/screens/ResellerPortalScreen.kt:388-472, 510-578`
  - `app/src/main/java/com/example/ui/viewmodel/CloudAuthSessionViewModel.kt:470-490`
- **السبب الجذري:** عند اختيار «تفعيل مباشر لجهاز» (`isDirectDeviceMode = true`)، تخصم `issueVoucherOrDirectActivate()` حصة مدفوعة وتزيد `unsettledBalanceDue` وتسجّل قيداً في `reseller_sales_ledger` وتنشئ كوداً في `activation_vouchers` بحالة **`USED`** مسبقاً مع `usedByUid = "DIRECT:$cleanDirectDevice"`. لكن **لا يوجد أي كود في التطبيق أو في `cloud-relay` يستعلم عن `activation_vouchers` بواسطة `usedByDeviceId`**! وحتى لو أرسل الوكيل الكود الظاهر للعميل فسيرفضه `redeemActivationVoucher()` لأنه مستخدَم.
- **الإصلاح المطلوب:** كتابة وثيقة ترخيص معتمدة (مثل `device_licenses/{hardwareDeviceId}`) داخل نفس الـ Transaction تُقرأ عند بدء تشغيل جهاز العميل، أو تعطيل خيار التفعيل المباشر للجهاز في الواجهة حتى اكتمال الربط.

### C10. توزيع كروت المحفظة السحابية غير ذري (توزيع مزدوج، بيع كرت مُباع، تسرّب `partyId`)
- **الموقع:**
  - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:3514-3590, 3835-3838`
  - `app/src/main/java/com/example/ui/viewmodel/PosWalletViewModel.kt:1495-1642`
- **السبب الجذري:**
  1. `distributeWalletVouchersInCloud()` تختار `availablePool.take(quantity)` من الذاكرة (`_walletVouchersFlow`) وتكتب `batch.update()` أعمى بدون Transaction؛ فعمليتا تحويل متزامنتان تختاران نفس الكروت وتُفوتران المستلمين معاً! كما قد تُحوّل كرتاً سبق بيعه.
  2. للكميات >400 كرت (`chunked(400)`)، يُكتب سجل `voucher_transfers` في الدفعة الأولى؛ فإن فشلت الدفعة الثانية بقيت الفاتورة والسجل بالكمية الكاملة.
  3. الأسطر `3580-3582` تحدّث `partyId` فقط إذا كانت `!= null` ولا تمسحها عند التحويل من POS إلى غير POS؛ فيظل المتجر القديم قادراً على بيع الكرت عبر شرط `parsed.partyId == cleanSellerId` (`سطر 3836`).
- **الإصلاح المطلوب:** تنفيذ التوزيع داخل Firestore Transactions تتحقق من `status == AVAILABLE && holderId == cleanSenderId` لكل كرت، تعيين `"partyId" to effectivePartyId` دائماً (مسحها إلى `null` لغير POS)، ومطابقة الفاتورة بالكمية الملتزم بها فعلياً فقط.

### C11. ملف `firestore.indexes.json` فارغ رغم وجود استعلامات مركّبة في الإنتاج
- **الموقع:**
  - `firestore.indexes.json:1-4`
  - `app/src/main/java/com/example/data/reseller/AppResellerRepository.kt:624-642`
  - `app/src/main/java/com/example/data/sync/FirestoreSyncManager.kt:3662-3695`
- **السبب الجذري:** يحتوي `firestore.indexes.json` على `"indexes": []`، بينما `fetchResellerVouchers()` ينفّذ `whereEqualTo("issuedByResellerUid", ...).orderBy("createdAtEpochMs", DESC).limit(50)` مما يفشل دائماً بـ `FAILED_PRECONDITION` ويسقط إلى مسار احتياطي بلا `.limit(50)` يجلب **كل** أكواد الوكيل. واستعلامات `wallet_vouchers` الثلاثية تعتمد على zig-zag merge البطيء.
- **الإصلاح المطلوب:** إضافة الفهارس المركّبة إلى `firestore.indexes.json` ونشرها عبر `firebase deploy --only firestore:indexes`:
  - `activation_vouchers`: `(issuedByResellerUid ASC, createdAtEpochMs DESC)`
  - `wallet_vouchers`: `(networkId ASC, partyId ASC, status ASC)` و`(networkId ASC, holderId ASC, status ASC)`

---

## 3) الأعطال والثغرات عالية الأهمية (HIGH / P1)

### أ. النواة المحاسبية (IFRS)

| # | العطل | الموقع | السبب والأثر | الإصلاح المطلوب |
| :-: | :--- | :--- | :--- | :--- |
| **H1** | **خطأ فروق العملة في سداد الموردين المتعدد/الجزئي** | `LedgerWriter.kt:915-975`<br>`PostingRules.kt:431-623` | `PARTNER_PERSONAL` و`VENDOR_SETTLEMENT` يقرآن سعر **أول فاتورة فقط**، وعند وجود مبلغ فائض غير مخصّص (`amountOrigMinor > totalRelievedOrig`) يُقيّد الفائض كـ **خسارة فروق عملة (`5901`)** بدلاً من مدين المورد (`2101`). | محاكاة `createCustomerReceiptWithMultiAllocFxDraft`: تصفية كل فاتورة بسعرها التاريخي وتقييد غير المخصّص كـ DR `2101` بسعر السداد وحساب الفرق على الجزء المخصّص فقط. |
| **H2** | **انهيار التحويل بين خزينتين بنفس العملة الأجنبية** | `AccountingViewModel.kt:442-460`<br>`LedgerWriter.kt:1077, 2460-2471` | السطر 443 يبني `ExchangeRate.parity(USD)` (معامل `1_000_000L` إلى `USD`) فيرفضه `validateExchangeRateGuardrail` 100% من الوقت. | جلب سعر الصرف الفعّال مقابل `CurrencyCode.FUNCTIONAL` عبر `exchangeRateResolver.resolve(...)` عندما `currency != FUNCTIONAL`. |
| **H3** | **ترحيل غير ذري لعمليات متعددة المستندات** | `AccountingViewModel.kt:280-305, 807-833`<br>`PeriodicRevaluationUseCase.kt:51-123` | `postSalesInvoiceWithSettlement` و`postPurchaseInvoiceWithSettlement` وإعادة التقييم الدورية تنفّذ معاملات منفصلة؛ فإذا فشل السداد (`InsufficientTreasuryFundsException`) تبقى الفاتورة مسجّلة كدَين غير مسدد. | نقل الدوال إلى `LedgerWriter` داخل `db.withTransaction` واحدة وتغليف `executePeriodicRevaluationRun` بـ `db.withTransaction`. |
| **H4** | **تثبيت `'YER'` في إعادة التقييم + أخطاء استيراد المشتريات** | `Daos.kt:730-737`<br>`PeriodicRevaluationUseCase.kt:83-120`<br>`AccountingViewModel.kt:1387` | الاستعلام يثبّت `jl.currency != 'YER'`، فيعطّل إعادة التقييم لعملاء `SAR`/`USD`. واستيراد المشتريات يثبّت `YER` ويمرّر `exchangeRateMicros = 0L` فيتحطم `ExchangeRate.init` ويكرر الموردين الجدد داخل نفس الدفعة. | تمرير `functionalCurrency` كمعامل للاستعلام، حل سعر الصرف المفقود عبر `exchangeRateResolver`، وتخزين الموردين المُنشئين في `Map` خلال الاستيراد. |
| **H5** | **تلف حالة الأصول ومجمع الإهلاك والتخصيصات عند `voidDocument`** | `LedgerWriter.kt:1326, 1524-1592, 2049`<br>`Daos.kt:1390-1391` | إلغاء `DEPRECIATION_RUN` يعكس GL `1599`/`5203` لكن لا يعدّل `assets.accumulatedDepreciationMinor`؛ وإلغاء مساهمة عينية (`RECEIPT_VOUCHER`) يترك أصولاً شبحية؛ وإلغاء فاتورة شراء مرتبطة بسند صرف متعدد لا يلغي تخصيصات الفواتير الأخرى. | اشتقاق مجمع الإهلاك من `depreciation_runs` غير الملغاة، إغلاق الأصول المرتبطة بـ `docId` بغض النظر عن النوع، واستدعاء `voidAllocationsForDoc(paymentDoc.id)` (أو منع الإلغاء التلقائي لسند متعدد). |
| **H6** | **خطأ تاريخ المقارنة في جرد الصندوق (`reconcileTreasuryCash`)** | `LedgerWriter.kt:2104`<br>`AccountingViewModel.kt:1188-1202` | يستدعي `getNetOrigBalanceForTreasury(treasuryId)` دون تمرير `asOfEpochDay = dateEpochDay`، فيقارن جرد 31 ديسمبر برصيد يناير الجديد! | تمرير `dateEpochDay` إلى `getNetOrigBalanceForTreasury(treasuryId, dateEpochDay)`. |
| **H7** | **ابتلاع أخطاء `LedgerWriter` بعد تحويل كروت المحفظة** | `PosWalletViewModel.kt:1474-1484, 1542-1610` | `postSalesInvoice` و`postCustomerReceipt` و`receiveCardStock` داخل `runCatching { ... }.onFailure { Log.w(...) }` فتظهر رسالة نجاح رغم عدم ترحيل الفاتورة! (مخالفة للقاعدة #9). | إظهار خطأ الترحيل للمستخدم صراحةً مع خيار إعادة المحاولة باستخدام `idempotencyKey` الموجود. |

### ب. الأمان وقواعد Firestore والتشفير

| # | العطل | الموقع | السبب والأثر | الإصلاح المطلوب |
| :-: | :--- | :--- | :--- | :--- |
| **H8** | **غياب `email_verified == true` في `firestore.rules`** | `firestore.rules:10-14, 20-22, 72-74` | `tokenEmailLower()` و`isSystemAdmin()` لا تتحققان من توثيق البريد؛ إذا فُعّل موفر بريد/كلمة سر يمكن تسجيل حساب غير موثّق بإيميل الأدمن أو الوكيل. | اشتراط `request.auth.token.email_verified == true` داخل `tokenEmailLower()` و`isSystemAdmin()`. |
| **H9** | **صلاحيات مفرطة للوكلاء على `wallet_vouchers` وتحديث POS غير مقيّد** | `firestore.rules:525-556` | أي وكيل في الشبكة يقرأ ويعدّل **جميع** كروت الشبكة (حتى كروت المالك أو وكلاء آخرين)، ولا يقيّد POS الحقول عبر `diff().affectedKeys()`. | تقييد الوكلاء بـ `holderId == callerAgentId(networkId)` وحماية `networkId`/`username`/`password` من التعديل، وتقييد POS بـ `hasOnly(['status', 'soldAt', 'soldByUid', 'updatedAt'])`. |
| **H10** | **حقن إشعارات عابر للمستأجرين** | `firestore.rules:110-129` | الشرط `request.auth.uid == request.resource.data.get('networkId', '')` لا يتحقق أن المستهدف `userId` ينتمي فعلاً لتلك الشبكة؛ فأي مستخدم يستطيع إرسال إشعارات تصيّد لأي مستخدم آخر. | حذف التجاوز المعتمد على `networkId` المرسل من العميل أو التحقق من عضوية `userId` الفعلية مع وضع حدود لطول `title` و`body`. |
| **H11** | **مفاتيح تشفير سحابية حتمية مشتقة من `uid`/`email`** | `DeviceCloudPasswordCrypto.kt:131, 347-368, 463-477`<br>`FirestoreSyncManager.kt:886-902, 4275-4281` | `registerAccountDek` (`DCV2`) غير موصولة في أي مكان، فتسقط كلمات سر الأجهزة إلى `DCV1` المشتقة من نص ثابت + `uid`، والنسخ التلقائي و`.rsc` السحابية تشتق مفاتيحها من `uid` + `email`. | توصيل `DCV2` (DEK عشوائي مغلَّف بـ Keystore/كلمة مرور استرداد) في تسجيل الدخول والمزامنة وإلغاء `DCV1` للكتابات الجديدة، وطلب عبارة مرور/مفتاح استرداد للنسخ السحابية. |
| **H12** | **قراءة عامة بدون مصادقة + كود وكيل ضعيف (20-bit) + اختطاف ربط `POS-XXXXXX`** | `firestore.rules:151-176, 183-280, 321-322`<br>`UserSession.kt:288-360, 394-404` | `allow get: if true` يسرب الهواتف والإيميلات و`agentPinHash` دون تسجيل دخول؛ `AGT-XXXX` له 32^4 ≈ 1.04M احتمال فقط؛ وأي مستخدم يحصل على كود `POS-XXXXXX` يستطيع ربط حسابه بمتجر POS وسرقة كروته وتقاريره. | اشتراط `signedIn()`، إطالة كود الوكيل إلى >= 8–12 خانة واستخدام PBKDF2-HMAC-SHA256 للـ PIN، وربط تفعيل كود POS بالبريد المدعو أو موافقة المالك. |
| **H13** | **تعارض استعلامات الوكلاء مع `firestore.rules`** | `FirestoreSyncManager.kt:2861-2906, 3258-3274`<br>`firestore.rules:505-512, 568-576, 605-608, 676-679, 714-717` | استعلامات `voucher_transfers` للوكيل لا تتضمن `whereEqualTo("networkId", safeNetId)` فتفشل مع مخطط قواعد Firestore؛ وبعض قواعد `allow list` تستخدم `resource.data.get(...)` بدلاً من الحقل المباشر. | إضافة `whereEqualTo("networkId", safeNetId)` لكل استعلامات الوكيل، واستبدال `.get(...)` بالحقل المباشر `resource.data.<field>` في `allow list`. |

### ج. الشبكة والميكروتك والوصول عن بُعد و`cloud-relay`

| # | العطل | الموقع | السبب والأثر | الإصلاح المطلوب |
| :-: | :--- | :--- | :--- | :--- |
| **H14** | **تجاوز محدد السرعة في WebSocket عبر `OpPing` كبير** | `cloud-relay/internal/ws/websocket.go:111-121, 151-199` | لا يتحقق من Masking ولا من حد 125 بايت لإطارات التحكم، ويرسل `OpPong` فوراً قبل العودة إلى `TokenBucket`؛ فيمكن إرسال `OpPing` بحجم 2MB لتضخيم استهلاك الباندويث والذاكرة. | رفض الإطارات غير المموَّهة (`!masked`)، ورفض إطارات التحكم المجزّأة أو الأكبر من 125 بايت وفق RFC 6455 §5.5. |
| **H15** | **تعطّل فتح الأكسسات خلف راوترات RouterOS v6 (SOCKS4 مقابل SOCKS5)** | `cloud-relay/internal/tunnel/dialer.go:60-212`<br>`cloud-relay/internal/gateway/server.go:466-467`<br>`RemoteAccessProvisioner.kt:832-853` | RouterOS v6 يدعم SOCKS4 فقط بينما `dialer.go` يستخدم SOCKS5 حصراً، و`server.go` يولّد أوامر v7 للـ SSTP. | إضافة fallback لـ SOCKS4 CONNECT في `dialer.go` لراوترات `ProtocolSSTP` (أو عند فشل SOCKS5)، وتصحيح سكربت `server.go` لإصدار قواعد `/ip/socks/access` متوافقة مع v6. |
| **H16** | **إلغاء الربط السحابي يترك `/ip/socks` مفتوحاً بدون حظر** | `RemoteAccessProvisioner.kt:915-938` | `cleanupRouterTunnelConfiguration()` تحذف قواعد `allow` و`deny` من `/ip/socks/access` لكن لا تعطّل `/ip/socks` ولا تحذف مستخدم SOCKS؛ فيبقى المنفذ `1080` بروكسي مفتوحاً (وبلا مصادقة على v6!). | تعطيل `/ip/socks/set =enabled=no` وحذف حساب `sam_*` من `/ip/socks/users` قبل إزالة القواعد. |
| **H17** | **تصدير `.rsc` على RouterOS v6 يسرب كلمات السر حتى مع `showSensitive = false`** | `MikrotikApiClient.kt:3360-3375` | يجرّب `/export file=...` أولاً؛ وعلى v6 ينجح الأمر وتُكتب كافة كلمات السر كنص صريح دون الوصول أبداً للبديل `=hide-sensitive=`. | عكس الترتيب عند `showSensitive == false`: تجربة `/export =file=<name> =hide-sensitive=` أولاً ثم السقوط إلى `/export =file=<name>` على v7 (الذي يخفي الأسرار افتراضياً). |
| **H18** | **قفل عام `s.mu.Lock()` أثناء تشغيل `wg` + بطء O(N) + عدم التحقق من `routerId`** | `cloud-relay/internal/registry/store.go:115-131, 293-420`<br>`server.go:142-230` | عند كل ربط/إلغاء SSTP يتم تشغيل `wg set` لجميع راوترات WireGuard تحت قفل الكتابة العام مما يجمّد جميع المستأجرين؛ لا يوجد حد لعدد الراوترات لكل مستخدم؛ و`routerId` لا يُفحص بـ Regex (فـ `/` يجعله غير قابل للإلغاء). | تحديث `chap-secrets` فقط لتعديلات SSTP، التحقق من `RouterID` ضد `^[a-zA-Z0-9._:-]{1,128}$`، وضع سقف لكل مستخدم (مثل 25 راوتراً)، وتشغيل `wg` خارج القفل أو عمل rollback عند فشل حفظ القرص. |
| **H19** | **عواصف `429` وDeadlock وقطع كل 20 ثانية في `LocalLoopbackDeviceProxy`** | `LocalLoopbackDeviceProxy.kt:86, 203, 260, 323, 364-375`<br>`WebSocketTunnelSocket.kt:93-108` | يجبر `Connection: close` ويفتح حتى 8 أنفاق WSS متوازية لكل CSS/JS مع `Tasks.await` لـ Firebase في كل أصل، متصادماً مع حد `MAX_SESSIONS_PER_USER = 5`؛ ويشترك `reverseTask` في نفس `workerPool` مع `soTimeout = 20s` فتُقطع جلسات WebSocket كل 20 ثانية. | تحديد سقف التوازي (`Semaphore(3)`) أو keep-alive pooling، كاش مؤقت لتوكنات Firebase/AppCheck، جعل `soTimeout = 0` لاتصالات WebSocket المرقّاة، واستخدام executor منفصل لخيط الترقية العكسي. |
| **H20** | **رفض ملفات الراوتر السحابية (`host == ""`) في 6 وحدات تشغيلية** | `VlanTelemetryService.kt:60,106`, `DeviceOutageWatchdog.kt:209`, `RouterBackupManagerViewModel.kt:71,128,196,236`, `RouterLogsViewModel.kt:135`, `RouterTerminalViewModel.kt:368`, `RouterOSCopilotExecutor.kt:26` | جميعها تتحقق من `profile.host.isBlank()` دون `!profile.hasCloudRelayConfig`، ما يمنع مستخدم الهاتف الثاني من تشغيل VLAN/المراقب/النسخ/السجلات/التيرمينال/سام AI عبر الكلاود. | استبدال الشرط بـ `!profile.isConnectable` (`host.isNotBlank() || hasCloudRelayConfig`). |
| **H21** | **استنزاف جلسات `cloud-relay` والراوتر في Ping Sweep وOutage Watchdog** | `MikrotikApiClient.kt:1603-1668`<br>`DeviceOutageWatchdog.kt:433-448` | يفتحان جلسة TCP + `/login` جديدة لكل IP/جهاز (254 تسجيلاً بـ `Semaphore(6)` > حد 5 جلسات في السيرفر!). | إعادة استخدام 1–2 اتصال API ثابتين (متسلسل أو `.tag=`) مع تقليص التوازي إلى `<= 2` على مسار `CLOUD_RELAY`. |
| **H22** | **تعطيل تحقق شهادة SSTP + خوارزميات تشفير قديمة** | `RemoteAccessProvisioner.kt:744-745`, `server.go:459`, `accel-ppp.conf:5,30` | `verify-server-certificate=no verify-server-address-from-certificate=no` يعرّض نفق SSTP لهجمات MITM؛ و`accel-ppp.conf` يفعّل `auth_chap_md5` ومشفرات CBC غير ذات PFS (`@SECLEVEL=1`). | استيراد شهادة ISRG Root X1 إن أمكن وتفعيل التحقق حيث يدعم RouterOS، تعطيل `auth_chap_md5` (الإبقاء على `mschap_v2`)، وحذف مشفرات SHA1 غير الـ ECDHE. |

### د. الخدمات التشغيلية وسام الذكي والمعمارية وR8 والاختبارات

| # | العطل | الموقع | السبب والأثر | الإصلاح المطلوب |
| :-: | :--- | :--- | :--- | :--- |
| **H23** | **حذف قواعد `bypassed` (الأكسسات/VIP) خطأً عند فك حظر MAC** | `RouterOSCopilotExecutor.kt:706-725` | السطر 712 يحتوي على `.ifEmpty { existing }`؛ وبما أن `UNBLOCK_MAC_ADDRESS` لا يتطلب بوابة `"أوافق"`، فقد يحذف قاعدة `type=bypassed` إذا لم توجد قاعدة `blocked` ويقطع الإنترنت عن أكسس/VIP! | حذف `.ifEmpty { existing }` تماماً بحيث لا يُحذف إلا `type == "blocked"`. |
| **H24** | **تحرير قفل `CardSubmissionGuard` مبكراً في وضع المحفظة الرقمية** | `CardStudioViewModel.kt:1578-1630`<br>`QuickCardGeneratorScreen.kt:1800-1822` | كتلة `finally` تحرّر القفل فور استدعاء `postInjectionCallback` قبل اكتمال الرفع السحابي والترحيل المحاسبي، ما يسمح بحقن دفعة مكررة عند الضغط السريع. | إبقاء `isSubmissionLocked = true` وعدم تحرير `submissionGuard` إلا عند استدعاء `showDigitalWalletSummary()` أو callback الفشل الصريح. |
| **H25** | **قراءات التليميتري الحية في سام الذكي تعود `0` دائماً** | `LiveRouterContextCollector.kt:112, 115, 137, 141` | يرسل `".proplist=.id"` بدون بادئة `=` المطلوبة في RouterOS binary API (`"=.proplist=.id"`)، فيبتلع `!trap` ويعيد `0` للنشطين وإجمالي المستخدمين والمحظورين وWalled Garden. | استبدال `".proplist=.id"` بـ `"=.proplist=.id"` في الأسطر الأربعة. |
| **H26** | **فشل `markAllAsRead()` في Firestore عند وجود أي تنبيه محلي** | `NotificationRepository.kt:361-389, 429-452` | يدخل الإشعارات المحلية (مثل انقطاع الأجهزة `targetUid = ""`) ضمن WriteBatch الخاص بـ Firestore؛ فتحديث وثيقة غير موجودة يُفشل الدفعة كلها (`NOT_FOUND`). | استبعاد الإشعارات المحلية (`recipientUid.isBlank()`) من دفعة Firestore وتجزئة الدفعة إلى `<= 450` عملية. |
| **H27** | **تسريب PII وبيانات حساسة إلى Gemini Cloud AI وفجوات `AiPiiSanitizer`** | `FirebaseErpAssistant.kt:104-192`, `AiToolExecutor.kt:172,292,297,307`, `FirebaseNetworkAgent.kt:165`, `AiPiiSanitizer.kt:14-27` | ERP AI يرسل `phone` و`ipAddress` و`notes` وسجل الدردشة خاماً؛ Network AI يرسل النص النشط خاماً؛ و`AiPiiSanitizer` لا يحجب الإيميلات ولا مفاتيح RouterOS ذات الواصلة (`preshared-key=`, `wpa2-pre-shared-key=`, `private-key=`). | إزالة/حجب الهواتف وIP والملاحظات من مخرجات الأدوات المرسلة للسحابة، تنقية النص النشط وسجل المحادثات، وتوسيع Regexes في `AiPiiSanitizer`. |
| **H28** | **هشاشة R8 Full Mode مع Moshi Reflection** | `CardStudioRepository.kt:45`, `CardTemplateCloudSyncManager.kt:163`, `proguard-rules.pro:6,41-44,137-146` | `ksp(moshi.kotlin.codegen)` مفعّل لكن صفر كلاسات تستخدم `@JsonClass(generateAdapter = true)`، وقواعد `@Keep` تحفظ `<fields>` و`<init>` فقط دون `<methods>` التي يستدعيها `KotlinJsonAdapterFactory`. | إضافة `@JsonClass(generateAdapter = true)` لجميع موديلات `CardModels.kt` وإزالة `KotlinJsonAdapterFactory()` (أو إضافة `<methods>;` لقواعد Keep). |
| **H29** | **غياب `BackHandler` في 4 شاشات + تسرّب 12 علم واجهة عند تبديل الحساب والـ Deep Links** | `MainActivity.kt:308-364, 425-443, 478-485, 542-702`<br>`CardStudioScreen.kt:150-156` | `AdminDashboardScreen` و`SubscriptionScreen` و`QuickCardGeneratorScreen` و`CardStudioScreen` (الجذر) بدون `BackHandler`؛ و`triggerAccountSwitchToSplash` يصفّر 9 أعلام فقط من 21؛ و`handleNotificationDeepLink` لا يغلق الأغطية المفتوحة. | إضافة `BackHandler` للشاشات الأربع ودالة `clearAllOverlays()` موحّدة تُستدعى عند تبديل الحساب والـ Deep Links (أو استبدال الـ 21 Boolean بـ `OverlayRoute?`). |
| **H30** | **29 اختبار Robolectric لا تزال تستخدم `@Config(sdk = [36])`** | 29 ملفاً في `app/src/test/` (منها `AccountingCoreFixesTest.kt:35`, `SecurityAuditHardeningTest.kt:41`, `Stage1HardeningTest.kt:31`, إلخ) | حاويات البناء غير المتصلة تخزّن `sdk=[33]`/`[34]` فقط، فيفشل تشغيل الاختبارات أوفلاين. | تغييرها جميعاً إلى `@Config(sdk = [34])` أو ضبط `app/src/test/resources/robolectric.properties` على `sdk=34`. |

---

## 4) الأعطال والملاحظات المتوسطة والمنخفضة (MEDIUM & LOW / P2–P3)

### أ. النواة المحاسبية والاستيراد
- **[MEDIUM] مخالفة القاعدتين #3 و#6 في `DataJsonHelper.kt:134,345-406`:** استخدام `optDouble`/`getDouble * 100.0` ومطابقة نصوص `.contains(...)` لاختيار `1501` مقابل `5101` (يحوّل المصاريف العامة غير المصنّفة إلى تكلفة مبيعات!). الحل: `BigDecimal`/`Money.parseFromUserInput` ومراجعة صريحة للحساب.
- **[MEDIUM] غياب تحقق تطابق عملة الخزينة (`LedgerWriter.kt:274,851,1089,2042`):** لا يتحقق `treasury.currency == currency.name` ولا `sourceTreasuryId != destTreasuryId`؛ كما أن `disposeAsset` يثبّت `CurrencyCode.FUNCTIONAL`.
- **[MEDIUM] عدم اتساق `fiscalYearStartMonth != 1` (`LedgerWriter.kt:2043,2293,2450-2457`, `LedgerInvariants.kt:216`, `AccountingViewModel.kt:198-718`):** استخدام السنة/الشهر الميلادي بدلاً من `FiscalCalendar(org.fiscalYearStartMonth)`.
- **[LOW] 3 دوال `DELETE` ميتة في `Daos.kt:1163-1164, 1363-1367`** (`deleteItemsForDoc`, `deleteAsset`, `deleteAssetsByDocId`): يجب حذفها.
- **[LOW] انهيار `executeProfitDistribution` لشريك برأس مال `0` (`PartnerEquityUseCase.kt:330-352`):** فلترة `amountMinor == 0L` قبل استدعاء `distributeDividends`.
- **[LOW] حالات طرفية في التحليل والحساب:** `Money.parseFromUserInput` (`Money.kt:115-131`) يتجاهل الحروف غير الرقمية بصمت؛ `ExchangeRate.convert` (`ExchangeRate.kt:28-29`) و`createCurrencyExchangeDraft` (`PostingRules.kt:854,860`) يحتاجان وسائط `BigInteger`.

### ب. الأمان والإعدادات و`sam-support-bot`
- **[MEDIUM] قائمة `TRUSTED_RELEASE_CERT_SHA256` فارغة في `AppIntegrityGuard.kt:41,158-167`:** إضافة بصمة SHA-256 لـ Google Play App Signing.
- **[MEDIUM] غياب تحقق اسم المضيف (`HTTPS`) على منفذ `api-ssl` 8729 المحلي (`MikrotikApiClient.kt:74-80`, `MikrotikClientFactory.kt:53-59`):** ضبط `endpointIdentificationAlgorithm = "HTTPS"` مع دعم Pinning لـ `routerTlsCertSha256`.
- **[MEDIUM] رجوع صامت لـ SharedPreferences غير مشفّرة عند خطأ KeyStore:** في `EncryptedAiPreferencesStore.kt:17-36`, `LicenseManager.kt:122-142`, `AppLockManager.kt:112-116`, و`BotSettingsRepository.kt:239-254`، إضافة إلى تخزين `PendingWalletVoucherDispatch.kt:43` لكلمات سر الكروت المعلّقة غير مشفّرة.
- **[MEDIUM] غياب حدود الحجم و`affectedKeys()` في `firestore.rules:377-501, 733-746`:** POS يمكنه تعديل حقول `pos_orders`/`pos_tickets` (`status = 'FULFILLED'`, `adminReply`, `items`, `unitPrice`) وحذف سجلات `verifications`؛ ويجب وضع حدود `size() <= N` على جميع السلاسل والمصفوفات.
- **[MEDIUM] ثغرات تطبيق `sam-support-bot`:**
  - `GeminiSupportClient.kt:100-101`: تمرير مفتاح Gemini في رابط URL (`?key=`) بدلاً من هيدر `x-goog-api-key` وعدم فحص `modelName` بـ Regex.
  - `sam-support-bot/app/src/main/AndroidManifest.xml:9-15`: غياب `android:usesCleartextTraffic="false"`.
  - `sam-support-bot/app/proguard-rules.pro:1-4`: عدم تجريد `android.util.Log`.
  - `BotSettingsRepository.kt:20-21,217-237`: تخزين آخر 120 رسالة واتساب وأرقام هواتف العملاء غير مشفّرة.
- **[LOW] `firebase-appcheck-debug` مضاف عبر `implementation` (`app/build.gradle.kts:161`):** فصله إلى `debugImplementation` عبر source-sets `src/debug` و`src/release`.
- **[LOW] قيم احتياطية ثابتة لمفتاح Firebase Web API (`FirebaseInitializer.kt:95-101`) وإيميلات الأدمن الصريحة في `firestore.rules:73`:** الاعتماد على `google-services.json` وCustom Claims (`admin == true`).

### ج. الشبكة وWebView و`cloud-relay`
- **[MEDIUM] `RemoteDeviceWebScreen.kt:146-147, 221-228, 352-356, 586-611`:** لا يقيّد طلبات الموارد الفرعية عبر `shouldInterceptRequest` (يُفترض منع أي URI غير `http://127.0.0.1:$expectedPort`)، ويمسح كوكيز العملية كاملة في `onDispose`، ويفترض HTTPS فقط على المنفذ `443`.
- **[MEDIUM] `LocalLoopbackDeviceProxy.kt:173-192, 222-270`:** `bootstrapToken` قابل لإعادة الاستخدام بعد أول 302، ولا يتحقق من هيدر `Host == 127.0.0.1:$localPort`، ولا يرفض `//evil.com` في `Location`، ولا يزيل `Content-Length` عند وجود `Transfer-Encoding: chunked`.
- **[MEDIUM] أداء وصلابة `MikrotikApiClient.kt:305-333, 498-540, 2210-2223, 3476, 3498-3500`:** تعقيد `O(N²)` لحذف الكروت المنتهية (إعادة جلب الجدول كاملاً مرتين لكل كرت)، `/log/print` بدون حد صفوف، عدم استدعاء `conn.disconnect()` في `httpGetJson`، عدم هروب `\$` في `escapeRsc`، وغياب `invokeOnCompletion { socket?.close() }` في `pollInterfaceTraffic`.
- **[MEDIUM] بوابة تأكيد `RouterOsTerminalEngine.kt:404-506`:** إضافة `/system/backup/load` و`/disk/format-drive` و`/import` و`/system/script/run` و`/ip/service/set` (disabled=yes على api/api-ssl) و`/user/set` إلى `CommandRiskLevel.DESTRUCTIVE`.
- **[MEDIUM] صلابة تشغيل `cloud-relay`:**
  - `docker-compose.yml:42-48`: تشغيل `apt-get update && install` داخل `accel-ppp` عند كل إعادة تشغيل (الانتقال إلى `Dockerfile.accel-ppp` مبني مسبقاً).
  - `deploy/nftables.conf:8,19-28`: حذف `flush ruleset` الكلي وتقييد SSH/HTTP/HTTPS على الواجهة الخارجية فقط (منع الوصول لها من `wg0`/`ppp+`).
  - `checker.go:68,211-221`: إضافة إخلاء دوري لكاش `Checker.cache`.
  - `server.go:98-108`: إزالة عدادات `pairedRouters`/`activeTunnels` من `/healthz` غير المصادقة وإضافة Rate Limiting لكل IP.
- **[MEDIUM] عدم تماثل TLS على LAN مقارنة بالكلاود (`MikrotikClientFactory.kt:53-64`, `UbiquitiAirOsSpectrumAdapter.kt:355,404`):** دعم pinning على LAN لـ `api-ssl` 8729 وتفعيل fallback `/api/auth` على airOS 8 عند 401/403/404 أو فشل JSON.
- **[LOW]** تفضيل `router.RouterTLSCertSHA256` الخادمي في `dialer.go:71-78`؛ رفع مهلة توقيع شهادة RSA على راوترات MIPSBE الضعيفة في `RemoteAccessProvisioner.kt:654-671` إلى 45s؛ وتوحيد معالجة امتلاء البافر في `WebSocketTunnelSocket.onMessage(text)` (`سطر 473-485`).

### د. الخدمات التشغيلية وPDF والبطاقات وسام الذكي
- **[MEDIUM] `CardStudioRepository.kt:300-352, 434-521, 659-674`:** لا يتحقق من `card_batches.json.bak` عند الاسترداد؛ `try/catch` واحد يمسح القوالب إذا فشل تحليل ملف الدفعات؛ غياب `templateMutex`؛ ونداء `fd.sync()` لكل كرت منفرد (حتى 5,000 fsync للدفعة!).
- **[MEDIUM] المحفظة والواتساب (`PendingWalletVoucherDispatch.kt:194`, `WhatsAppDispatcher.kt:361,422,597-628`):** `reconcilePendingWithCloud()` لا تمسح الحجز إذا نُقل الكرت في السحابة؛ استبدال طلب واتساب لا يستدعي `onCancelled()` للطلب السابق؛ وبعض مشاركات `FileProvider` في `WhatsAppDispatcher` و`PdfDocumentGenerator` و`MikroTikCardProvisioner` تنقصها `clipData = ClipData.newRawUri(...)` (مطلوب لـ Android 12+).
- **[MEDIUM] أعطال `PdfDocumentGenerator.kt:101-102, 237-350, 2526-2546` و`ReportsPdfGenerator.kt:369-690`:** كراش `FileNotFoundException` إذا احتوى اسم العميل على `/` أو `\`؛ غياب الترقيم لعدة صفحات في فاتورة البيع وتدفق النقد وحقوق الملكية؛ ترويسة فارغة في صفحات المتابعة وأمر `paint.style = STROKE` لا يُعاد إلى `FILL` فيرسم الصفوف والترويسات مفرَّغة؛ تسريب `PdfRenderer`/`PFD`/`PdfDocument` وخطر OOM في `renderPdfPages`.
- **[MEDIUM] `AppResellerRepository.kt:131-146, 327-356`:** مسح كامل غير محدود لـ `users` و`subscription_requests` عند أي خطأ إملائي في الإيميل، وعدم idempotency عند إعادة تفعيل كود `USED` لنفس `(uid, deviceId)` إذا فشل التفعيل المحلي لاحقاً.
- **[MEDIUM] `AIAssistantViewModel.kt:207-219, 446-504` و`FirebaseErpAssistant.kt:131-218`:** `sendErpMessage` لا يرتبط بـ `Job` ليُلغى عند `clearChat()`؛ وعدم عرض ملخص محلي لنتائج الأدوات المحسوبة إذا فشل التلخيص السحابي.
- **[LOW] `SamMikrotikMessagingService.kt:21-73` و`NotificationRepository.kt:106,152-157`:** عدم إلغاء `serviceScope` في `onDestroy()`، وتسجيل مستمع تفضيلات غير مفرَّغ في `onNewToken`، واستخدام `HashSet.takeLast(200)` غير المرتب لقص معرفات التنبيهات.

### هـ. البناء والأداء وجودة الكود
- **[MEDIUM] ضياع حالات الواجهة والتصدير في `remember` (`QuickCardGeneratorScreen.kt:186-213`, `CardStudioScreen.kt:140-148`, `AdminDashboardScreen.kt:127-147`, `SalesInvoicesScreen.kt:227-240`, `VouchersScreen.kt:177-190`):** استخدام `rememberSaveable` لمعرّفات الدفعات المنتظرة للحفظ (`pendingSaveBatchId`) والمدخلات الأساسية.
- **[MEDIUM] نظافة التبعيات والإصدارات (`app/build.gradle.kts:27-28,141-167`, `gradle.properties:28-30`, `libs.versions.toml`):** 4 مكتبات `implementation` غير مستخدمة (`navigation-compose`, `retrofit`, `converter-moshi`, `logging-interceptor`)، انحراف رقم الإصدار بين `gradle.properties` (`1 / 1.0.0`) و`app/build.gradle.kts` (`18 / 8.0`)، و`composeBom` أقدم من AGP 9.1 / Kotlin 2.2، ومكتبات `security-crypto`/`biometric-ktx` على نسخ `alpha`.
- **[MEDIUM] قراءة JSON وKeystore المتزامنة على الـ Main Thread عند الإقلاع البارد:** في `AppLockManager`, `LicenseManager`, `NetworkRepository`, `AuthManager`, و`CardStudioRepository.init`. يجب نقلها إلى `Dispatchers.IO`.
- **[MEDIUM] تضخم الملفات وفجوات الاختبارات:** `FirestoreSyncManager.kt` (4,551 سطراً)، `MikrotikApiClient.kt` (3,753 سطراً)، `PosMerchantPortalScreen.kt` (3,176 سطراً)، `RouterLoginScreen.kt` (2,821 سطراً)، واختبار Compose UI واحد فقط مقابل 57 شاشة؛ وحذف `PartAReportsTest.kt` الفارغ وقوالب `Example*Test.kt`.
- **[LOW] عدم اتساق `@Keep` على DTOs (`UserSession.kt`, `SyncModels.kt`, `SmartVoucherWalletModels.kt`) ووجود imports ميتة لـ `com.squareup.moshi.Json` في `DataJsonHelper.kt` و`BackupRestoreUseCase.kt`.**

---

## 5) خارطة الطريق المقترحة للإصلاح وخطة التحقق

### المرحلة 1 — الأمان الحرج و`Firestore` و`cloud-relay` (P0)
1. ترقيع `firestore.rules` (`C1`, `C2`, `H8`, `H9`, `H10`, `H12`, `H13`) ونشر `firestore.indexes.json` (`C11`).
2. حذف `signInDirectly` في الإنتاج وحصر `isAdmin` بـ Firebase Auth Verified (`C3`).
3. إصلاح أو تعطيل ميزة «التفعيل المباشر لجهاز» للوكلاء (`C9`).
4. ترقيع `cloud-relay` (`C4`, `H14`, `H15`, `H18`) ونشر التحديث على VPS (`ssh sam-vultr`).

### المرحلة 2 — سلامة الأموال والمحاسبة وعزل المستأجرين (P0/P1)
1. إصلاح `MIGRATION_3_4` (`C5`)، و`pullExchangeRates` (`C6`)، و`BackupRestoreUseCase` (`C7`)، وعزل المستأجرين الكامل (`C8`).
2. تحويل `distributeWalletVouchersInCloud` إلى Transaction ذرية (`C10`) ومنع ابتلاع أخطاء `LedgerWriter` (`H7`).
3. إصلاح `H1`–`H6` ومخالفات `DataJsonHelper.kt` المتوسطة.

### المرحلة 3 — صلابة الميكروتك والوصول عن بُعد والخدمات وسام الذكي (P1)
1. إصلاح إغلاق `/ip/socks` عند إلغاء الربط (`H16`)، وتصدير `.rsc` على v6 (`H17`)، و`LocalLoopbackDeviceProxy` (`H19`)، ودعم البروفايلات السحابية في الوحدات الست (`H20`)، وتجميع جلسات Ping/Watchdog (`H21`).
2. إصلاح `executeUnblockMac` (`H23`)، وقفل `CardSubmissionGuard` (`H24`)، و`=.proplist=.id` (`H25`)، و`markAllAsRead` (`H26`)، وتنقية PII في AI (`H27`).
3. تقوية التشفير السحابي (`H11`) ومعالجة ملاحظات `RemoteDeviceWebScreen` و`sam-support-bot`.

### المرحلة 4 — R8 وCompose وPDF والأداء والاختبارات (P1/P2)
1. إضافة `@JsonClass(generateAdapter = true)` لموديلات `CardModels.kt` (`H28`)، وإصلاح `BackHandler` وأعلام `MainActivity` (`H29`).
2. تصحيح 29 اختبار Robolectric إلى `@Config(sdk = [34])` (`H30`).
3. إصلاح أعطال وترقيم `PdfDocumentGenerator`/`ReportsPdfGenerator`، وأعطال `CardStudioRepository`، ونقل I/O الإقلاع البارد إلى `Dispatchers.IO`، وتنظيف تبعيات Gradle غير المستخدمة.

### قائمة التحقق النهائية (Verification Commands)
- اختبارات Android والوحدة (بعد نقل الاختبارات إلى `sdk = [34]`):
  - `gradle :app:testDebugUnitTest`
- اختبارات خادم Go:
  - `cd cloud-relay && go test ./...`
- بناء النسخة الإصدارية والتحقق من R8 Full Mode:
  - `gradle :app:assembleRelease`
- التحقق من نشر فهارس وقواعد Firestore بعد المراجعة:
  - `firebase deploy --only firestore:rules,firestore:indexes`

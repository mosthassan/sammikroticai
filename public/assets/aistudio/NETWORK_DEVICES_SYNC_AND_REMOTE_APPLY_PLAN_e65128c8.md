# مواصفة هندسية: مزامنة الأجهزة السحابية، تطبيق التردد عن بُعد، وتوحيد التبويبات

**المشروع:** SamMikrotik (Android / Kotlin / Compose) — **النوع:** مواصفة مكتفية ذاتياً جاهزة للتنفيذ.
**الحالة:** تدقيق للقراءة فقط (لم يُعدَّل أي كود). أرقام الأسطر من شجرة العمل بتاريخ 2026-12-20.

> **ملاحظة أمانة هندسية:** البنود المعلّمة **[مؤكد]** ثبتت بقراءة الكود مباشرةً. البنود المعلّمة **[فرضية تحتاج إعادة إنتاج]** استنتاج منطقي لم أستطع تشغيله (لا يوجد جهاز/Firebase في بيئة التدقيق)؛ تحقق منها بسجلات Logcat قبل اعتمادها.

---

## 1. الملخص التنفيذي والأسباب الجذرية

> **اكتشاف مهم يغيّر التشخيص:** بنية المزامنة السحابية للأجهزة **موجودة بالفعل** في الكود (حفظ ذري محلي، `devices_data` في Firestore، تشفير كلمات المرور `DeviceCloudPasswordCrypto`، tombstones للحذف، `flushPendingCloudSyncBeforeSignOut`، ودمج عند الدخول). لذلك المشكلة **ليست غياب المزامنة** بل **ثغرات داخل خط المزامنة الحالي** تُنتج فقداناً صامتاً. لا تُعِد بناء المزامنة من الصفر؛ أصلح الثغرات أدناه وانقل التخزين إلى نموذج لكل جهاز.

### المشكلة A — ضياع الأجهزة عند الخروج/الدخول

| # | السبب الجذري | الحالة | الموضع |
|---|---|---|---|
| A1 | **قصّ قائمة الأجهزة إلى 3 عند الدمج السحابي للحساب غير Pro، ثم رفع القائمة المقصوصة فوق السحابة.** `mergeDevicesFromCloud` و`importDevicesFromJsonWithReport` يطبّقان `take(FREE_MAX_DEVICES)`. بعدها `syncDevicesToCloudNow` يرفع `_devices.value` المقصوص بـ `docRef.set(payload, merge)`، و`merge` لا يدمج المصفوفات بل **يستبدل `devices` كاملةً** ⇒ **ضياع دائم للأجهزة الزائدة في السحابة نفسها.** | [مؤكد] الكود؛ [فرضية تحتاج إعادة إنتاج] أن `isPro()` يكون `false` لحظة الدخول قبل تحميل الاشتراك | `NetworkModels.kt` L682-686 و L719-724 و L1055-1068؛ `SubscriptionModels.kt` L118 (`FREE_MAX_DEVICES = 3`) |
| A2 | **المستند الواحد `devices_data` + كتابة بنمط "آخر كاتب يفوز".** القراءة ثم الدمج ثم الكتابة ليست معاملة (Transaction)؛ جهازان/جلستان يكتبان بالتزامن فتضيع إحدى الكتابتين. وحدّ Firestore للمستند 1 MiB يهدد القوائم الكبيرة. | [مؤكد] | `NetworkModels.kt` L1038-1068 |
| A3 | **أي جهاز IP غير صالح (أو فارغ) يُسقَط عند القراءة ثم يُحذف من السحابة عند أول رفع.** `parseCloudDeviceMap` يرجع `null` إذا فشل `isValidIpv4`، فلا يدخل في الدمج، والرفع التالي يستبدل المصفوفة بالقائمة المحلية. | [مؤكد] | `NetworkModels.kt` L1690-1691؛ `DeviceBackupMerger.kt` L274-277 |
| A4 | **فشل سحب الأجهزة عند الدخول يُبتلع بصمت.** `runCatching { syncManager.pullNetworkDevices(...) }` يلتقط الاستثناءات فقط، أما `pullNetworkDevices` فيعيد `Result.failure` (لا يرمي) ⇒ لا رسالة ولا إعادة محاولة. وإذا فشل (بدون إنترنت لحظة الدخول) تبقى القائمة فارغة حتى يضغط المستخدم يدوياً. كذلك السحب مشروط بـ `user.role == NETWORK_OWNER` وبعد سحب النسخة الكاملة فقط. | [مؤكد] | `CloudAuthSessionViewModel.kt` L636-643 |
| A5 | **المسح عند تبديل الحساب قبل ضمان نجاح السحب.** `ensureWorkspaceBoundToTenant` يمسح الملفات والتفضيلات المحلية فوراً عند اختلاف UID، ثم يُعتمد على سحب لاحق غير مضمون (A4). الرفع قبل الخروج مشروط بـ `hasPendingCloudSync()` فقط. | [مؤكد] | `TenantIsolationManager.kt` L121-133؛ `NetworkModels.kt` L997-999 |
| A6 | **قراءة محلية تبتلع الأخطاء وتُرجع قائمة فارغة.** أي عنصر تالف (`getString("name")` أو `getString("ipAddress")` يرمي) يجعل `loadDevices()` كلها فارغة، والحفظ التالي يكتب `[]` فوق الملف. | [مؤكد] | `NetworkModels.kt` L447-516 (`catch → emptyList()`) |
| A7 | **تحديثات لا تضع علم "بانتظار المزامنة".** `overwriteAllDevices` و`insertAll` تغيّران `_devices` بلا `setPendingCloudSyncLocked(true)`؛ (ping/watchdog حالة حية ومقبول ألا ترفع). | [مؤكد] | `NetworkModels.kt` L616-668 |
| A8 | **عدم وجود مطابقة بالـ MAC.** `smartMerge` يطابق بـ `id` ثم `ipAddress` فقط. جهاز تغيّر IP-ه (DHCP/إعادة استيراد من الجيران) يظهر كنسخة جديدة وتضيع اسمه/موقعه/كلمة مروره. `importFromNeighbor` يولّد `id = UUID.randomUUID()` جديداً دائماً. | [مؤكد] | `DeviceBackupMerger.kt` L241-280؛ `NetworkModels.kt` L1521 |
| A9 | **كلمات المرور:** التشفير السحابي مشتق من `uid` فقط بسر ثابت داخل التطبيق (`"SamMikrotik:DeviceVault:Key:v1:$uid"`) — أي من يملك الـ APK وقراءة المستند يستطيع الفك. ليس سبب الضياع، لكنه ضعف أمني تُعالجه المرحلة 1. | [مؤكد] | `DeviceCloudPasswordCrypto.kt` L114-127 |

### المشكلة B — نافذة «اختر السيكتور» تظهر مجدداً

**السبب الجذري [مؤكد]:** نقطتا الدخول لتطبيق القناة تفتحان القائمة دائماً دون النظر إلى وضع الفحص أو الجهاز الممسوح:

```kotlin
// WifiSpectrumScreen.kt L220-224 (البطاقة الرئيسية) و L729-733 (تبويب التقييم)
onQuickApplyRecommended = { ch, freqMhz ->
    pendingApplyChannel = ch to freqMhz
    viewModel.refreshSectors()
    showSectorPickerDialog = true          // <- دائماً، حتى في وضع REMOTE_DEVICE
}
```
- القائمة تُملأ من `buildEligibleSectors()` (`WifiSpectrumViewModel.kt` L255-261): **كل** الأجهزة من نوع AP/Router/Station/Antenna، **بلا أي فلترة نطاق** ولا ربط بالجهاز المفحوص.
- النافذة تعرض "التردد الحالي: ${sector.frequency}" نصاً حراً (`WifiSpectrumScreen.kt` L1357) ولا تمنع اختيار جهاز 5 GHz لتردد 2442 MHz. المنع الوحيد جزئي داخل `applyWirelessChannelPlan` (`MikrotikApiClient.kt` L2366) للميكروتك؛ لم أتحقق من وجود فحص نطاق لـ OpenWrt/Ubiquiti/Generic قبل الإرسال في `ChannelApplierService.kt` — اعتبره غير موجود حتى تثبت العكس.
- حالة `selectedRemoteTarget` (الجهاز الذي فُحص للتو) موجودة في `WifiSpectrumUiState` لكن زر التطبيق لا يقرؤها.

### المشكلة C — رفض `ether9,bridge-LAN` («اسم الواجهة اللاسلكية غير صالح أمنياً»)

**سلسلة الخلل [مؤكد]:**
1. `RouterNeighborDevice.interfaceName` يأتي من `/ip/neighbor` بصيغة `ether9,bridge-LAN` (أو `ether7-Trunk-Sec1-Ext2,bridge-LAN` كما بالصورة).
2. `importFromNeighbor` يحفظه كما هو في `NetworkDevice.interfaceName` (`NetworkModels.kt` L1529)، ومثله `DeepDeviceDiscoveryEngine.kt` L199/L226/L381 (والقيمة الاحتياطية `"bridge-LAN"`). هذا حقل **منفذ سلكي على الراوتر الرئيسي** وليس واجهة لاسلكية داخل الجهاز.
3. `RemoteScanTarget.fromNetworkDevice` ينسخه إلى `preferredInterface` (`RemoteSpectrumModels.kt` L131).
4. `selectRemoteTarget` يضعه مباشرةً في **القوائم المسموحة** ثم يختاره:
   ```kotlin
   // WifiSpectrumViewModel.kt L463-466
   availableRemoteInterfaces = listOfNotNull(target.preferredInterface.takeIf { it.isNotBlank() }),
   selectedRemoteInterface   = target.preferredInterface,
   ```
5. `performRemoteScan` يمرّره لأنه "ضمن المتاحة" (L564-565)، ثم `RemoteSpectrumProvider` L57-58 يستدعي `PrivateIpGuard.requireSafeInterfaceName` الذي يرفض الفاصلة ⇒ الرسالة.
6. المسار نفسه في التطبيق: `applyChannelToSector` L1168-1174 يرجع إلى `device.interfaceName`، و`ChannelApplierService.kt` L124-142 يستثني فقط ما **يبدأ بـ** `bridge` فيمر `ether9,bridge-LAN` ثم يُرفض.
- **ملاحظة:** المدقق الأمني (`SAFE_INTERFACE_NAME_REGEX`) سليم ويجب إبقاؤه. الخطأ في **مصدر القيمة** لا في المدقق.

**اختلاف النطاق على زر الفحص [مؤكد]:** `selectRemoteTarget` لا يشتق النطاق من الجهاز؛ `selectedBand` حالة عامة تبقى `2.4 GHz` ولو اخترت PowerBeam M5 (5 GHz فقط).

### المشكلة D — تكرار الشاشات
المصدر المخزَّن واحد فعلاً (`NetworkRepository.devices`) لكن **كل شاشة تبني نسختها**: `WifiSpectrumViewModel` يخزّن `remoteTargets`/`selectedRemoteTarget` (يحمل نسخة `sourceDevice` قديمة بكلمة مرور/IP قديمين) ولا يحدّثها إلا `refreshSectors()` (L308-330). `NetworkDevicesScreen` (L129-132) و`MikrotikNetworkSubTabs` (L84-86) و`NetworkHubScreen` (L157، L377) كلٌّ منها يجمع `devices`/`neighbors`/`deepDiscoverySnapshot` ويضع أزرار فحص/ping/إضافة مكررة.

---

## 2. خريطة الملفات ومصادر التخزين الحالية

| المخزن | المحتوى | الملف/المسار |
|---|---|---|
| ملف JSON ذري محلي | الأجهزة الكاملة؛ `credentials`/`password` مشفّرة بـ `RouterCredentialsCryptoHelper` | `filesDir/network_devices.json` (+`.bak`) — `NetworkModels.kt` L763-807 |
| SharedPreferences `sammikrotik_network_prefs` | tombstones (`deleted_device_tombstones_json`)، علم `pending_devices_cloud_sync`، `devices_last_cloud_sync_ok` | `NetworkModels.kt` L825-883، L1656-1658 |
| Firestore | `users/{uid}/network_devices/devices_data` (مستند واحد: مصفوفة `devices` + `deletedDeviceTombstones` + `passwordEnc`) | `NetworkModels.kt` L916-963 و L1038-1068 |
| Firestore (نسخة كاملة) | نسخة احتياطية مشفرة تتضمن `network_devices` | `FirestoreSyncManager.kt` L989-1003، `BackupRestoreUseCase.kt` L361-378 |
| Room | **لا** يخزن الأجهزة (`DeviceDao` واجهة فقط يطبّقها `NetworkRepository`) | `data/local/dao/DeviceDao.kt` |
| قواعد Firestore | `users/{uid}/{subcollection}/{doc}` للمالك فقط (يغطي `network_devices`) — **لا حاجة لتعديل القواعد** | `firestore.rules` L144-148 |
| مسح المستأجر | يمسح الملفات والتفضيلات أعلاه | `TenantIsolationManager.kt` L37-51 و L147-260، `NetworkModels.kt` L1613-1636 |
| الاستدعاءات | رفع قبل الخروج: `CloudAuthSessionViewModel.kt` L852-909؛ سحب عند الدخول: L567-648؛ جدولة تلقائية: `NetworkModels.kt` L977-984 |

**الحقول:** `NetworkDevice` (`NetworkModels.kt` L175-199) — الاسم، IP، MAC، `towerLocation`، `model`، `credentials`، `password`، `deviceType`، `vendor`، `managementPort`، `webManagementPort`، `interfaceName`. `isArpDiscovered` و`pingLatencyMs` و`lastCheckedTime` لا تُرفع للسحابة (حالة حيّة، مقبول).

ملفات الواجهات: `ui/screens/NetworkHubScreen.kt`، `NetworkDevicesScreen.kt`، `MikrotikNetworkSubTabs.kt`، `DeepDiscoveryTabSection.kt`، `ui/components/AddEditDeviceDialog.kt`، `ui/wifi/WifiSpectrumScreen.kt`، `RemoteSpectrumComponents.kt`، `WifiSpectrumViewModel.kt`.

---

## 3. القيود الصارمة

1. **ممنوع** لمس: `LedgerWriter`، `PostingRules`، `LedgerInvariants`، جداول/ترحيلات Room (`AppDatabase`، الترحيلات 1→6، محفزات SQLite)، `firestore.rules`، App Check/Play Integrity، منطق عزل المستأجرين في `TenantIsolationManager` (إلا إضافة شرط "لا مسح قبل نجاح الرفع" الموثّق في المرحلة 0).
2. **لا مكتبات جديدة** في `build.gradle.kts`.
3. كل DTO/نموذج جديد يُسلسَل: `@Keep`. أي اختبار Robolectric: `@Config(sdk = [34])`. تشغيل الاختبارات: `gradle :app:testDebugUnitTest` (لا `./gradlew`).
4. الحفاظ على: `PrivateIpGuard` (RFC1918 + `SAFE_INTERFACE_NAME_REGEX`)، `RoleAccessPolicy.canAccessRemoteSpectrum` (مالك الشبكة فقط)، `RemoteSecretSanitizer`، وعدم طباعة كلمات المرور في السجلات.
5. **تعديل قواعد Firestore غير مطلوب** (القاعدة العامة L144-148 تغطي أي مجموعة فرعية جديدة تحت `users/{uid}`). إن ظهرت حاجة فعلية فيُوثَّق السبب أولاً.

---

## 4. خطة الإصلاح على مراحل

### المرحلة 0 — إيقاف النزيف (تعديلات صغيرة، أولاً)

| الملف | التعديل الدقيق |
|---|---|
| `NetworkModels.kt` | (أ) في `mergeDevicesFromCloud` و`importDevicesFromJsonWithReport`: **إزالة `take(FREE_MAX_DEVICES)`** من مسار **الاستعادة**. حدّ الاشتراك يُطبَّق فقط عند **إنشاء** جهاز جديد (`addOrUpdateDevice` L556-560). (ب) في `syncDevicesToCloudNow` لا يُرفع أبداً ما يُنقص السحابة: احسب اتحاد (`remote ∪ local`) بالمعرّف قبل `set`. (ج) `loadDevices()`: قراءة متسامحة لكل عنصر (`runCatching` لكل عنصر، تخطّي التالف وتسجيله) وعدم إرجاع `emptyList()` لعنصر واحد تالف؛ وعند فشل التحليل الكلي انسخ الملف إلى `.corrupt-<ts>` قبل أي كتابة. (د) `overwriteAllDevices` و`insertAll`: `setPendingCloudSyncLocked(true)` عند تغيير فعلي. |
| `NetworkModels.kt` L1686-1691 | `parseCloudDeviceMap`: لا تُسقِط الجهاز عند IP فارغ/غير صالح؛ أرجعه كما هو ليُحفظ ولا يُحذف من السحابة. (وعدّل `smartMerge` L274-277 كي لا يُحتسب "invalid" فيُحذف.) |
| `CloudAuthSessionViewModel.kt` L636-643 | `pullNetworkDevices(...).onFailure { سجل + رسالة + إعادة محاولة بتراجع 5/15/60 ثانية وعند عودة الاتصال }`، وإزالة اعتماد السحب على `user.role` قبل تثبيته. |
| `TenantIsolationManager.kt` / `CloudAuthSessionViewModel.kt` | في **تبديل الحساب** (وليس الخروج فقط): لا مسح إذا كان `pending` ولم ينجح الرفع (حوار `pendingLogoutUnsyncedPrompt` موجود للخروج؛ أضف مكافئه للتبديل). |

**معايير القبول:** حساب غير Pro بـ 10 أجهزة سحابية يستعيد 10 دون أن تُنقص السحابة؛ ملف JSON فيه عنصر تالف يحتفظ بباقي العناصر؛ فشل السحب يظهر رسالة ويُعاد.
**الاختبارات:** `NetworkRepositoryRestoreTest`، `LoadDevicesCorruptEntryTest`، `ParseCloudDeviceMapKeepsInvalidIpTest`، `SyncNeverShrinksCloudTest`.

### المرحلة 1 — مزامنة مشفرة لكل جهاز + دمج ذكي (MAC ثم IP)

**1.1 تخزين لكل جهاز:** `users/{uid}/network_devices/{deviceStableKey}` حيث المفتاح = MAC مُطبَّع (أحرف صغيرة بلا فواصل) وإلا `id`. يلغي A2 وحدّ 1 MiB. الحقول: كل حقول `NetworkDevice` المسلسلة + `passwordEnc` + `updatedAtEpochMs` + `deletedAtEpochMs` (بديل خريطة tombstones). كتابة `set(merge)` للجهاز المتغيّر فقط، مع مقارنة `updatedAtEpochMs` داخل Transaction. `addSnapshotListener` لتحديث الجلسات الأخرى فوراً. **ترحيل:** عند أول تشغيل اقرأ `devices_data` القديم وارفعه كوثائق منفردة وأبقِه 90 يوماً قراءةً فقط (لا حذف تلقائي).

**1.2 تشفير كلمات المرور:** أبقِ `DCV1:` للقراءة، وأضف `DCV2:` بمفتاح بيانات عشوائي 256 بت لكل حساب مُغلَّف بمفتاح مشتق من عبارة مرور المستخدم (منطق `BackupCryptoEngine` الموجود) أو Android Keystore مع نسخة استرداد؛ **لا أسرار ثابتة داخل APK**. لا نص صريح في السحابة ولا في السجلات.

**1.3 الدمج الذكي:** ملف جديد `DeviceIdentityResolver` والمطابقة بالترتيب: (1) MAC مُطبَّع عبر `OuiVendorLookup.normalizeMac` (موجودة)، (2) IP عند غياب MAC، (3) `id` للتوافق الرجعي. قواعد الدمج عند الاستيراد من الراوتر/الجيران: **يُحدَّث** فقط الحقول الحيّة (`status`, `pingLatencyMs`, `lastCheckedTime`, `ipAddress` الجديد عند تغيّره، `isArpDiscovered`, `arpStatusText`) و**لا يُستبدل** ما عدّله المستخدم (`name`, `towerLocation`, `notes`, `model` غير الفارغ، `credentials`, `password`, `vendor`, `deviceType`, `managementPort`, `webManagementPort`). أضف `userEditedFields: Set<String>` يُضبط عند الحفظ من الواجهة. `importFromNeighbor` (L1489): ابحث بالـ MAC أولاً؛ إن وُجد ⇒ حدّث الحالة وأعد `Success(existing)` بدل `IpConflict`/UUID جديد.

**1.4 الراوتر غير متاح:** الواجهات تقرأ `NetworkRepository.devices` المحلي فوراً ولا تنتظر الاستعلام الحي؛ تُعرض آخر حالة محفوظة مع وسم «آخر فحص» وشارة «الراوتر غير متاح»، وتبقى البطاقات جاهزة. الاستعلام الحي يعمل في الخلفية ويُحدّث الحقول الحيّة فقط.

**1.5 الدخول/الخروج:** الدخول: اقرأ المحلي، اسحب السحابي في الخلفية (`SERVER` ثم `DEFAULT`)، ادمج، أظهر حالة (جارٍ/تم/فشل+إعادة). **لا ترفع قائمة محلية فارغة قبل نجاح أول سحب** (قفل `initialPullCompleted`). الخروج/التبديل: ارفع كل الوثائق `dirty` وانتظر النجاح **ثم** امسح؛ عند الفشل لا مسح.

**الملفات:** `NetworkModels.kt`، `NetworkDevice` (حقول جديدة بـ `@Keep`)، `DeviceBackupMerger.kt`، `DeviceCloudPasswordCrypto.kt`، `FirestoreSyncManager.kt` (L1356-1446)، `CloudAuthSessionViewModel.kt`، `DeviceIdentityResolver.kt` (جديد).
**معايير القبول:** تعديل اسم جهاز على هاتف يظهر على هاتف ثانٍ خلال ثوانٍ؛ خروج ودخول يعيدان كل الأجهزة بالأسماء والمواقع وكلمات المرور؛ إعادة استيراد الجيران لا تغيّر أي اسم/موقع/كلمة مرور؛ تغيّر IP يحدّث السجل نفسه؛ فتح الشاشة بلا راوتر يعرض كل الأجهزة فوراً.
**الاختبارات:** `DeviceIdentityResolverTest` (تنسيقات `AA:BB`/`aa-bb`)، `SmartMergePreservesUserEditsTest`، `ImportNeighborUpdatesStatusOnlyTest`، `PerDeviceSyncConflictTest`، `PasswordCryptoV1ToV2MigrationTest`، `LogoutLoginRoundTripTest` (باستخدام `FirestoreAdapter` وهمي).

### المرحلة 2 — فصل المنفذ السلكي عن الواجهة اللاسلكية

1. **النموذج:** أضف `NetworkDevice.uplinkPort` (منفذ الراوتر، للعرض) و`wirelessInterface` (داخل الجهاز). هاجِر `interfaceName` القديم عند التحميل: إن لم يطابق `isValidWirelessInterfaceName` (فاصلة/مسافة) ⇒ انقله إلى `uplinkPort` وصفّر `wirelessInterface`.
2. **الاستيراد:** `importFromNeighbor` (L1529) و`DeepDeviceDiscoveryEngine.kt` (L199، L226، L256، L281، L381) يكتبان `uplinkPort` فقط (أول عنصر قبل الفاصلة للعرض)؛ احذف القيمة الاحتياطية `"bridge-LAN"`.
3. **تحويل الهدف:** `RemoteScanTarget.fromNetworkDevice` (`RemoteSpectrumModels.kt` L131): `preferredInterface = device.wirelessInterface` فقط.
4. **الاكتشاف الفعلي:** `selectRemoteTarget` (`WifiSpectrumViewModel.kt` L451-470): لا تضع `preferredInterface` غير المتحقق منه في `availableRemoteInterfaces`؛ اترك الاكتشاف يُرجع `detectedInterfaces` من الفحص الآمن (`print` / `iwinfo.devices` / `status.cgi`). الاحتياطيات: Ubiquiti `ath0`، MikroTik `wlan1` (v6) / `wifi1` (v7)، OpenWrt `radio0`/`wlan0`.
5. **حارس واحد:** `WirelessInterfaceSanitizer.pick(raw): String?` يُرجع `null` لأي قيمة بها `,` أو مسافة أو لا تطابق `SAFE_INTERFACE_NAME_REGEX`، ويُستعمل في: `selectRemoteTarget`، `performRemoteScan` (L564)، `applyChannelToSector` (L1168-1174)، `ChannelApplierService.kt` (L124-142؛ احذف شرط `startsWith("bridge")` الهش)، `RemoteSpectrumProvider.kt` (L57-58). عند `null` استخدم الاكتشاف التلقائي بدل خطأ للمستخدم. **أبقِ `requireSafeInterfaceName` كخط دفاع أخير بلا تعديل.**
6. **`AddEditDeviceDialog`:** افصل «منفذ الراوتر (للعرض)» عن «الواجهة اللاسلكية (اختياري)» مع التحقق بالحارس نفسه.
7. **النطاق على زر الفحص:** عند اختيار جهاز حدّد `selectedBand` من (أ) آخر نتيجة فحص محفوظة، (ب) `device.frequency` عبر `WifiFrequencyHelper.parseChannelAndFrequency`، (ج) الموديل (`M5`/`5AC`/`NanoStation 5` ⇒ 5 GHz؛ `M2` ⇒ 2.4)؛ وأظهر نص الزر بالنطاق الفعلي وعطّل النطاق غير المدعوم.

**الملفات:** `NetworkModels.kt`، `DeepDeviceDiscoveryEngine.kt`، `RemoteSpectrumModels.kt`، `WifiSpectrumViewModel.kt`، `ChannelApplierService.kt`، `RemoteSpectrumProvider.kt`، `AddEditDeviceDialog.kt`، `WirelessInterfaceSanitizer.kt` (جديد)، `DeviceBackupMerger.kt`/`DataJsonHelper` (تصدير v2 متوافق مع v1).
**معايير القبول:** جار بـ `ether9,bridge-LAN` يُفحص عن بُعد بلا رسالة الخطأ؛ الفحص يستخدم `ath0` لـ PowerBeam؛ لا يمكن لقيمة بها فاصلة بلوغ `requireSafeInterfaceName` من أي مسار؛ زر جهاز M5 يعرض 5 GHz.
**الاختبارات:** `WirelessInterfaceSanitizerTest` (`ether9,bridge-LAN`، `a b`، `ath0`، `wlan1`، `radio0`، فارغ)، `ImportNeighborSplitsUplinkTest`، `LegacyInterfaceNameMigrationTest`، `RemoteTargetNeverUsesUplinkPortTest`، `BandAutoSelectForPowerBeamM5Test`.

### المرحلة 3 — تطبيق التردد مباشرةً على الجهاز الممسوح + حظر عدم تطابق النطاق

1. **`WifiSpectrumScreen.kt` L220-224 و L729-733:** استبدل المعالج الموحد بـ `viewModel.requestApplyChannel(ch, freqMhz)`:
   - وضع `REMOTE_DEVICE` ومعه `selectedRemoteTarget` بـ `sourceDevice` ⇒ `applyConfirm = (device, ch, freq)` وافتح **حوار التأكيد المختصر فقط** (L1384-1478 موجود يُعاد استخدامه).
   - الهدف الراوتر الرئيسي (`isMainRouterProfile`) ⇒ المسار نفسه ببيانات `sourceRouterProfile`.
   - وضع `LOCAL_PHONE` فقط ⇒ يبقى `showSectorPickerDialog`.
2. **محتوى التأكيد:** اسم الجهاز، IP، «من X MHz ⟵ إلى Y MHz»، الواجهة اللاسلكية المكتشفة، تحذير «سيُعاد تشغيل الراديو ~5 ثوانٍ وقد ينقطع المشتركون»، وتحذير DFS/المجال التنظيمي (`RegulatoryDomainPolicy.buildApplyWarningArabic` موجودة).
3. **حظر النطاق (طبقتان):** (أ) الواجهة: `SectorBandCompat.supports(device, band)` تُستعمل في تصفية/تعطيل صفوف المنتقي وفي زر التطبيق. (ب) المنطق: في `applyChannelToSector` (L1136) و`ChannelApplierService.applyChannel` (L95-200) ارفض مبكراً `ChannelApplyResult.Error("نطاق التردد الجديد (2.4) لا يطابق نطاق الجهاز (5)")` لكل المورّدين قبل أي اتصال، اعتماداً على نطاق الواجهة المكتشفة، ثم `device.frequency`، ثم الموديل. عند الجهل بالنطاق اطلب اكتشافاً آمناً (`SAFE_PASSIVE`) أولاً.
4. **التردد الحالي:** استبدل نص `sector.frequency` بـ `remoteNoiseFloor.currentFrequencyMhz` للجهاز الممسوح؛ `updateDeviceFrequency` موجودة (L1190).
5. أبقِ التراجع (`ChannelChangeHistoryStore`) كما هو.

**الملفات:** `WifiSpectrumScreen.kt`، `WifiSpectrumViewModel.kt`، `ChannelApplierService.kt`، `SectorBandCompat.kt` (جديد).
**معايير القبول:** بعد فحص جهاز عن بُعد يفتح «تطبيق» حوار تأكيد مباشرة بنفس الجهاز بلا قائمة اختيار؛ لا يظهر ولا يُطبَّق جهاز 5 GHz لتردد 2442؛ طلب غير متوافق يُرفض برسالة دون أي اتصال؛ وضع الهاتف المحلي كما هو.
**الاختبارات:** `ApplyChannelRoutingTest`، `BandMismatchRejectedForAllVendorsTest`، `SectorPickerFiltersByBandTest`.

### المرحلة 4 — توحيد التبويبات ومصدر الحقيقة الواحد

`NetworkRepository` (بعد المرحلة 1) هو **المصدر الوحيد للأجهزة**. أضف طبقة قراءة `NetworkDeviceCatalog` بلا تخزين خاص: `devices`، `neighborsAnnotated` (كل جار مع `registeredDevice?` بمطابقة MAC ثم IP)، `remoteScanTargets` (مشتق reactive)، `sectorsFor(band)`. في `WifiSpectrumViewModel` احذف `remoteTargets` المخزَّنة و`selectedRemoteTarget` ككائن؛ خزّن **`selectedTargetId` فقط** واشتق الهدف عبر `combine` فيتحدّث فوراً أي تعديل من أي شاشة (يعالج D). `refreshSectors()` و`buildEligibleSectors/buildRemoteTargets` تصبح مشتقات `Flow`.

| التبويب | المسؤولية الوحيدة | يُزال/يُنقل |
|---|---|---|
| الشبكة والأجهزة (`NetworkDevicesScreen`/`MikrotikNetworkSubTabs`) | **الإدارة:** إضافة/تعديل/حذف/استيراد/تصدير، حالة المزامنة | أزرار «فحص طيف» تصبح اختصاراً يفتح الطيف على هذا الجهاز |
| مراقبة الأجهزة والجيران (`NetworkHubScreen`) | **الاكتشاف والحالة الحية:** جيران، ARP، اكتشاف عميق، ping، تنبيهات | «إضافة» تستدعي الدمج الذكي؛ شارة «مسجَّل» ولا نموذج إضافة مكرر |
| الطيف والحماية (`WifiSpectrumScreen`) | **التحليل:** فحص/تقييم/تطبيق التردد للجهاز المحدد | لا قائمة أجهزة خاصة؛ المنتقي يقرأ من `Catalog` |

تنقّل بالمعرّف فقط (`openSpectrum(deviceId)`، `openEditor(deviceId)`، `openMonitor(deviceId)`)؛ شريط حالة مزامنة موحّد (`DeviceCloudSyncState`) في الشاشات الثلاث؛ كل حفظ عبر `addOrUpdateDevice` حصراً.
**الملفات:** `NetworkHubScreen.kt`، `NetworkDevicesScreen.kt`، `MikrotikNetworkSubTabs.kt`، `DeepDiscoveryTabSection.kt`، `WifiSpectrumScreen.kt`، `RemoteSpectrumComponents.kt`، `WifiSpectrumViewModel.kt`، `NetworkDeviceViewModel.kt`، `NetworkDeviceCatalog.kt` (جديد).
**معايير القبول:** تعديل اسم/IP/كلمة مرور جهاز في أي شاشة ينعكس فوراً في الأخريين دون إعادة فتح؛ لا زر إضافة/فحص مكرر بنفس الوظيفة؛ الجار المسجَّل بشارة ولا يُنشئ نسخة.
**الاختبارات:** `CatalogReactiveEditPropagationTest`، `NeighborRegisteredBadgeByMacTest`، `SpectrumTargetFollowsDeviceEditTest`.

### المرحلة 5 — التحقق الشامل
- `gradle :app:testDebugUnitTest`، مع بقاء الاختبارات الحالية ناجحة: `PrivateIpGuardAndSecurityTest`، `RemoteSpectrumRbacAndIsolationTest`، `SpectrumUpgradeAndRollbackTest`، `DeviceSyncAndReactiveSpectrumTest`، `RemoteSpectrumParsersTest`.
- سيناريو ميداني: (1) 5 أجهزة بكلمات مرور وأسماء مخصصة، (2) خروج ودخول، (3) فصل الراوتر وفتح الشاشات، (4) استيراد الجيران، (5) فحص PowerBeam M5 عن بُعد ثم تطبيق، (6) حساب غير Pro بـ 6 أجهزة.
- `git diff --stat` يجب أن يظهر تعديلات في `data/network/**`، `data/wifi/**`، `data/sync/**` (دوال الأجهزة فقط)، `domain/network/**`، `ui/screens/Network*`، `ui/wifi/**`، `ui/components/AddEditDeviceDialog.kt`، `ui/viewmodel/CloudAuthSessionViewModel.kt` (المقاطع الموثقة)، والاختبارات. **لا** ملفات محاسبة/Room/rules.

---

## 5. ترتيب التنفيذ والمخاطر

| الترتيب | المرحلة | الخطورة إن تأخرت |
|---|---|---|
| 1 | 0 (قصّ 3 أجهزة، قراءة JSON، ابتلاع الفشل) | فقدان بيانات حقيقي |
| 2 | 2 + 3 (واجهة لاسلكية + تطبيق مباشر + حظر النطاق) | خطأ تشغيلي ميداني |
| 3 | 1 (لكل جهاز + MAC + تشفير V2) | يزيل الأسباب البنيوية للضياع |
| 4 | 4 (توحيد الشاشات) | جودة التجربة |

**مخاطر الترحيل:** احتفظ بالقراءة من `devices_data` القديم 90 يوماً؛ لا تحذف من السحابة تلقائياً؛ احتفظ بنسخة `.corrupt-<ts>` قبل أي تحويل لملف محلي؛ كل تغيير في مخطط JSON يقبل الملفات القديمة (`optString`/القيم الافتراضية) ويصدّر v2 متوافقاً مع v1.

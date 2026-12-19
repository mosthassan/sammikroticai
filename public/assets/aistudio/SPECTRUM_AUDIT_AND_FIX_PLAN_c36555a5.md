# مواصفة التدقيق الهندسي وخطة الإصلاح الشاملة: ميزة «تحليل الطيف والترددات»

**المشروع:** SamMikrotik (Android / Kotlin / Jetpack Compose / RouterOS API / Cloud Relay)  
**نوع المستند:** مواصفة هندسية مكتفية ذاتياً (Self-Contained Engineering Specification) جاهزة للتسليم والتنفيذ المباشر  
**الحالة:** تدقيق مكتمل (Read-Only Deep Audit) — لم يُعدَّل أي كود برمجي بعد  
**تاريخ التقرير:** 2026-12-19

> **تعليمات للوكيل المنفّذ (Implementation Agent Instructions):**  
> يحتوي هذا المستند على خريطة المعمارية الكاملة، جميع الأخطاء المكتشفة بأرقام الأسطر الدقيقة، المعادلات الفيزيائية والمعايير الهندسية المعتمدة (IEEE 802.11 / FCC / ETSI / MikroTik)، والقرارات الملزمة من مالك المنتج، بالإضافة إلى خطة تنفيذ مرحلية (من المرحلة 0 إلى المرحلة 6). نفّذ المراحل بالتسلسل، ولا تتجاوز أي قيد من القيود الصارمة في القسم 2، وتحقق بعد كل مرحلة عبر `gradle :app:testDebugUnitTest`.

---

## 1. الملخص التنفيذي والقرارات الهندسية المعتمدة

### 1.1 حقيقة الوضع الحالي (Executive Summary)
الميزة المسماة حالياً داخل الواجهة **«مخطط طيف الترددات (RF Spectrum Graph)»** (`WifiSpectrumScreen.kt:737`) **لا تُجري أي تحليل طيف راديوي فعلي (FFT / PSD)**. الواقع الفني الحالي هو:

- **في الوضع المحلي (الهاتف):** تقرأ قوة الإطارات المنارية (`Beacon RSSI`) لشبكات Wi-Fi المجاورة فقط via `WifiManager.scanResults`، دون أي قياس لأرضية الضوضاء (`Noise Floor`) أو نسبة استخدام القناة (`Channel Utilization`).
- **في وضع MikroTik عن بُعد:** تشغّل `frequency-usage` (في v6) أو `frequency-monitor` (في v7 — أمر غير موثق!)، ثم تحوّل نسبة الإشغال المئوية (`%`) إلى «نقاط وصول وهمية» بقيم `dBm` مختلقة عبر المعادلة الخطية `-92 + usage * 0.45`، وتحقنها في الرسم البياني ومحرك التوصية ومستشار Gemini AI.
- **في وضع OpenWrt / Ubiquiti عن بُعد:** تجمع قائمة جيران حقيقية عبر `iwinfo.scan` / `survey.json.cgi`، لكنها تضع قيمة افتراضية مختلقة `-85 dBm` عند غياب الإشارة.
- **أخطر ما في الوضع الحالي:** وجود 5 ثغرات حرجة (`C1–C5`) قد تؤدي إلى **فصل المشتركين دون أي تحذير**، أو **إعطاء تقييم 10/10 «طيف نظيف» عند غياب البيانات أو فشل الأمر**، أو **قراءة عرض القناة `20 MHz` على أنه `80 MHz`**، ثم تطبيق التوصية مباشرةً على السيكتور.

### 1.2 القرارات الثلاثة الملزمة المعتمدة من مالك المنتج

هذه القرارات نهائية وملزمة للتنفيذ في جميع المراحل:

1. **قرار 1 — توافق إصدارات RouterOS ومعالجة أخطاء `!trap` (البندان `C2` و`C3`):**
   - **RouterOS v6 (`6.48.x` / `6.49.x` — البيئة الميدانية الأساسية):** تثبيت ودعم مسار `/interface/wireless` (`legacy`) كمسار أساسي أولي موثوق. يُمنع منعاً باتاً ابتلاع أخطاء `!trap` أو `!fatal`؛ يجب التقاط قيمة `=message=` وعرضها للمستخدم كخطأ صريح.
   - **RouterOS v7:** قراءة إصدار النظام من `/system/resource/print` وفحص الواجهات المتوفرة لدعم المسارين الموثقين:
     - `/interface/wifiwave2` للإصدارات `7.1` حتى `7.12`
     - `/interface/wifi` للإصدارات `7.13+`
     - **استبدال الأمر غير الموثق `/interface/wifi/frequency-monitor` بالأمر الموثق `frequency-scan`** (مع دعم `scan` عند طلب مسح الجيران).
     - قراءة حقل `load` في v7 إلى جانب `usage` / `use` / `busy`.
     - دعم الأجهزة الهجينة (التي تجمع واجهات legacy `/interface/wireless` مع واجهات `/interface/wifi` أو `/interface/wifiwave2`).
     - عند إرجاع `!trap` (مثل عدم دعم الشريحة لأمر `frequency-scan` أو `spectral-scan`)، تُعرض رسالة خطأ عربية صريحة للمستخدم ولا يُفسَّر الفراغ كـ «طيف نظيف».

2. **قرار 2 — المجال التنظيمي الافتراضي (`Regulatory Domain / Country`):**
   - **المرجع الأساسي الأول:** قراءة إعداد `country` مباشرةً من واجهة الراوتر المتصل (`interfaceConfigRow["country"]` في legacy، أو `interfaceConfigRow["configuration.country"]` في v7، أو مكافئه في OpenWrt/airOS) وتطبيقه كمرجع تنظيمي للقنوات المسموحة وقواعد `DFS` وحدود القدرة.
   - **البديل الافتراضي (`Fallback` وعند المسح المحلي من الهاتف):** اعتماد `united states` (**FCC**) كخيار افتراضي عند غياب الإعداد من الراوتر أو أثناء المسح المحلي، مع إظهار **تحذير DFS واضح** للقنوات الخاضعة للرادار (`52..144`).
   - **قابلية الاختيار في الإعدادات:** إتاحة منتقٍ واضح للمجال التنظيمي في إعدادات شاشة الطيف يشمل:
     - `AUTO_FROM_ROUTER` (افتراضي: يقرأ من الراوتر، وإلا يعود إلى `FCC_US`)
     - `FCC_US` (`united states`)
     - `ETSI` (`etsi` — يتضمن CAC لمدة **10 دقائق** لقنوات رادار الطقس `120–128`)
     - `SUPERCHANNEL` (`no_country_set` / `superchannel` — لفتح ترددات مزودي الخدمة `2312–2732` و`4920–6100 MHz` مع شارة تنبيه توافق العملاء والأنظمة)
     - بلدان المنطقة الشائعة (مثل `yemen`، `saudi arabia`، `egypt`، وغيرها).

3. **قرار 3 — حوكمة الأوامر القاطعة للخدمة مقابل القراءة الآمنة:**
   - **وضع القراءة السلبية الآمنة (`SAFE_PASSIVE` — يعمل تلقائياً دون قطع اتصال المشتركين):**
     - MikroTik: `print`، `monitor =once=`، و`registration-table/print` فقط.
     - OpenWrt: `iwinfo.info` فقط.
     - Ubiquiti: `status.cgi` / `mca-status` فقط.
     - *الوظيفة:* يعرض القناة الحالية وعرضها، وأرضية الضوضاء الحالية (`noise-floor`)، و`overall-tx-ccq`، وعدد وجودة إشارات المشتركين المتصلين. **لا يُصدر توصية بتغيير القناة** لأن بقية الترددات لم تُمسح بعد (`PASSIVE_SINGLE_CHANNEL_ONLY`).
   - **وضع المسح العميق القاطع للخدمة (`DEEP_DISRUPTIVE` — خلف بوابة تأكيد صريحة `"أوافق"`):**
     - يشمل: `frequency-usage` (v6)، و`frequency-scan` (v7)، و`scan` (v6/v7)، و`spectral-scan` / `spectral-history` (إن توفرت الشريحة)، ومسح `survey.json.cgi` / `iwlist scan` / `iwinfo.scan` عندما يكون الهدف نقطة وصول (`AP / Sector`) تخدم مشتركين.
     - **شرط الإلزام:** قبل إرسال الأمر، يجب عرض مربع حوار تحذيري يتطلب تأكيد المستخدم بكتابة **`أوافق`** ويوضح نصياً:
       > «تنبيه تشغيلي: هذا الفحص سيحوّل راديو الواجهة (`<iface>`) مؤقتاً لمسح الترددات لمدة ~4 ثوانٍ، مما سيقطع اتصال المشتركين المتصلين بهذه الواجهة مؤقتاً (وقد يفصل جلستك إذا كنت متصلاً عبر نفس الواجهة اللاسلكية).»

---

## 2. القيود المعمارية الصارمة (Non-Negotiable Guardrails)

وفقاً لقواعد المشروع في `AGENTS.md`، يجب الالتزام الصارم بما يلي عند التنفيذ:

1. **نطاق التعديل محصور في طبقة Wi-Fi/RF فقط:**
   - **يُمنع منعاً باتاً** تعديل نظام المحاسبة المزدوجة IFRS: `LedgerWriter`، `PostingRules`، `LedgerInvariants`، الخزائن، السندات، قيود اليومية، أو أي معادلات مالية.
   - **يُمنع منعاً باتاً** تعديل مخطط قاعدة البيانات `Room` (`AppDatabase`، الهجرات `1..6`، أو محفزات SQLite الستة).
   - **يُمنع منعاً باتاً** تعديل `firestore.rules` أو إضعاف `AppCheck` / `PlayIntegrity` أو التشفير.
   - **يُمنع** تغيير منطق عزل المستأجرين في `TenantIsolationManager` (يُسمح فقط بإضافة استدعاء مسح لكاش طيف في الذاكرة إن استُحدث كاش جديد).
2. **صفر مكتبات خارجية جديدة (Zero New External Dependencies):** لا تُضف أي حزم إلى `build.gradle.kts`. اعتمد حصراً على Kotlin القياسي، وAndroid SDK، وJetpack Compose `Canvas`، وبروتوكول `MikrotikApiClient` الثنائي الموجود.
3. **أمان R8 Full Mode:** الملف `proguard-rules.pro` يفعّل `-repackageclasses 'o'`. ضع وسم `@Keep` (`androidx.annotation.Keep`) على أي كلاس DTO/JSON/Config جديد.
4. **قيد Robolectric Offline Container:** أي اختبار Robolectric جديد **يجب** وسمه بـ `@Config(sdk = [34])` (يُمنع استخدام `sdk = [36]`). أمر تشغيل الاختبارات:
   ```powershell
   gradle :app:testDebugUnitTest
   ```
5. **أمان الشبكة والأسرار وRBAC:**
   - الإبقاء على `PrivateIpGuard.requirePrivateIpv4` (RFC1918 فقط: `10/8`, `172.16/12`, `192.168/16`).
   - الإبقاء على `RoleAccessPolicy.canAccessRemoteSpectrum(role)` (حصري لـ `AppUserRole.NETWORK_OWNER`).
   - الإبقاء على `RemoteSecretSanitizer` لتطهير كلمات المرور، التوكنات، الكوكيز، وعناوين IP من أي رسالة خطأ أو سجل أو استعلام Gemini AI.
   - الإبقاء على `FirebaseAiModelPolicy` (`gemini-3.8-flash` -> fallback انتقائي `gemini-3.5-flash-lite`).
   - عدم استخدام `Double`/`Float` للعملات (غير منطبق على RF — استخدام `Double` طبيعي جداً ومطلوب لرياضيات `dBm`/`mW` الراديوية).

---

## 3. خريطة المعمارية الحالية ومسار تدفق البيانات

### 3.1 جرد الملفات والمسؤوليات

| الطبقة | المسار الكامل النسبي للمشروع | عدد الأسطر | الكلاسات/الدوال الأساسية ودورها |
|---|---|---:|---|
| النماذج | `app/src/main/java/com/example/data/wifi/WifiModels.kt` | 152 | `WifiBand` (يدعم 2.4 و5 فقط)، `WifiSecurityType`، `WifiAccessPoint` (`signalPercent` خطي)، `ChannelRating`، `WifiBandWidthOption` (20/40/80 فقط)، `ChannelScore`، `ChannelRecommendation`، `CurrentWifiConnection`. |
| حالة المسح | `app/src/main/java/com/example/data/wifi/ScanState.kt` | 9 | `ScanState` (`Ready`, `Empty`, `NoPermission`, `WifiDisabled`, `Error`). |
| رياضيات RF | `app/src/main/java/com/example/data/wifi/WifiFrequencyHelper.kt` | 208 | `frequencyToChannel`، `frequencyToBand`، `channelToFrequency`، `getChannelWidthMhz`، `BONDED_40_MHZ_BLOCKS_5G`، `BONDED_80_MHZ_BLOCKS_5G`، `DFS_5_GHZ_CHANNELS`، `getSpanned5GhzChannels`، `isMikrotikOccupancyMarker`، `parseChannelAndFrequency`. |
| المسح المحلي | `app/src/main/java/com/example/data/wifi/WifiScannerManager.kt` | 270 | `hasRequiredPermissions`، `isWifiEnabled`، `isScanThrottleEnabledCompat`، `scan`، `resolveWithStickyCache`، `getCurrentConnectionInfo` (FSPL distance)، `triggerHardwareScan`، `observeScanState` (كود غير مستخدم!)، `mapScanResults`. |
| محرك التوصية | `app/src/main/java/com/example/data/wifi/ChannelRecommendationEngine.kt` | 370 | `evaluateBand`، `normalizedRssiFactor`، `computeRemoteNoisePenalty`، `computeHealthLabel`، `evaluate24Ghz`، `evaluate5Ghz`. |
| سجل التغييرات | `app/src/main/java/com/example/data/wifi/ChannelChangeHistoryStore.kt` | 238 | `ChannelChangeRecord`، حفظ ذري (`AtomicFile`) في `channel_change_history.json`، منطق التراجع (`canRollback`، `markRolledBack`)، ومسح المستأجر (`clearAllForTenant`). |
| نماذج البعيد | `app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumModels.kt` | 177 | `SpectrumScanSource`، `RemoteScanTransportPath`، `NoiseFloorQuality`، `RemoteScanTarget`، `RemoteNoiseFloorSnapshot`، `RemoteSpectrumResult`، `RemoteSpectrumSessionCache`. |
| الموزّع عن بُعد | `app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumProvider.kt` | 100 | بوابة RBAC، حارس `PrivateIpGuard`، اختيار نقل السحابة `MikrotikClientFactory.resolveLanHttpTransport`، توجيه إلى المحوّلات حسب `DeviceVendorProtocol`. |
| الأمان عن بُعد | `app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumSecurity.kt` | 471 | `PrivateIpGuard`، `RemoteSecretSanitizer`، `PrivateLanHttpClient`. |
| محوّل MikroTik | `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt` | 326 | `RawMikrotikSpectrumPayload`، `MikrotikSpectrumParser` (`selectInterfaceForBand`, `parsePayload`, `mapUsageAndNoiseToEquivalentRssi`, `parseFrequencyMhz`, `parseChannelWidthMhz`, `parseSignedDbm`, `parsePercentDouble`)، `MikrotikRemoteSpectrumAdapter.scan`. |
| محوّل OpenWrt | `app/src/main/java/com/example/data/wifi/remote/OpenWrtUbusSpectrumAdapter.kt` | 564 | `OpenWrtUbusParser` (`parseIwinfoInfo`, `parseIwinfoScan`, `parseIwinfoCliScanText`)، `OpenWrtUbusSpectrumAdapter` (`/ubus` مباشر + بديل SSH عبر الميكروتك). |
| محوّل Ubiquiti | `app/src/main/java/com/example/data/wifi/remote/UbiquitiAirOsSpectrumAdapter.kt` | 540 | `UbiquitiAirOsParser` (`parseStatusCgiJson`, `parseSurveyJson`, `parseMcaStatusOutput`, `parseIwlistScanText`)، `UbiquitiAirOsSpectrumAdapter` (airOS 6/8 HTTP + بديل SSH عبر الميكروتك). |
| عميل RouterOS | `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` (L2095–2325) | 3361 (المقطع: 230) | `setWirelessFrequency` (L2099–2160)، `fetchWirelessSpectrumTelemetry` (L2173–2324). |
| النقل السحابي | `app/src/main/java/com/example/data/network/remote/MikrotikClientFactory.kt`، `WebSocketTunnelSocket.kt`، `LocalLoopbackDeviceProxy.kt`، `TunneledLanHttpTransport.kt`، `CloudMonitoringThrottlePolicy.kt` | — | توجيه تلقائي بين الشبكة المحلية (`DIRECT_LAN`) ونفق السحابة (`CLOUD_RELAY`). |
| ViewModel | `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt` | 1422 | إدارة الحالة، المسح المحلي/البعيد، حلقة التحديث التلقائي (`startAutoRefreshLoop`)، تطبيق القناة والتراجع، مستشار Gemini AI (`analyzeSpectrumWithAi`, `buildSanitizedAiRfPrompt`). |
| الرسم البياني | `app/src/main/java/com/example/ui/wifi/WifiSpectrumGraph.kt` | 588 | رسم Compose `Canvas` بمنحنيات بيزيه على محور ترتيب القنوات. |
| الواجهات | `app/src/main/java/com/example/ui/wifi/WifiSpectrumScreen.kt` (1846)، `RemoteSpectrumComponents.kt` (2104)، `WifiChannelRatingView.kt` (801)، `WifiLiveSignalMeter.kt` (353) | 5104 | الشاشة الرئيسية، بطاقات الفحص البعيد والتشويش، بطاقات النجوم، عدّاد الإشارة الحي، ومربعات حوار التطبيق والتراجع. |
| الاختبارات الحالية | `app/src/test/java/com/example/WifiSpectrumUnitTest.kt`، `app/src/test/java/com/example/wifi/RemoteSpectrumParsersTest.kt`، `PrivateIpGuardAndSecurityTest.kt`، `RemoteSpectrumRbacAndIsolationTest.kt`، `SpectrumUpgradeAndRollbackTest.kt`، `app/src/test/java/com/example/domain/network/DeviceSyncAndReactiveSpectrumTest.kt` | — | اختبارات وحدة حالية لمحلّلات البيانات والأمان وRBAC والتراجع. |

### 3.2 مخطط تدفق البيانات الحالي (Current Data Flow)

```mermaid
flowchart TD
  subgraph LOCAL["الوضع المحلي (الهاتف)"]
    A["triggerHardwareScan() — يتجاهل القيمة المرجعة"] --> B["delay(300ms)"]
    B --> C["wm.scanResults (غالباً قديمة بسبب Android Throttle)"]
    C --> D["mapScanResults: timestamp = now"]
    D --> E["Sticky Cache بلا علامة تقادم"]
  end
  subgraph REMOTE["الوضع البعيد (LAN / Cloud Relay)"]
    R1["RemoteSpectrumProvider"] --> R2{"المورّد"}
    R2 -->|MikroTik| M1["API: print + monitor once + frequency-usage / frequency-monitor (3.5s) — يقطع المشتركين ويبتلع !trap"]
    M1 --> M2["Parser: usage% + NF → RSSI مكافئ وهمي (dBm)"]
    R2 -->|OpenWrt| O1["iwinfo.scan (قد يضع -85 dBm افتراضياً)"]
    R2 -->|Ubiquiti| U1["survey.json.cgi (قد يضع -85 dBm افتراضياً)"]
  end
  E --> ENG["ChannelRecommendationEngine (عقوبات خطية بلا mW)"]
  M2 --> ENG
  O1 --> ENG
  U1 --> ENG
  ENG --> UI["WifiSpectrumGraph (جرس بيزيه على محور ترتيب) + نجوم 10/10 عند الفراغ + Gemini AI"]
  ENG --> APPLY["setWirelessFrequency (تردد فقط — يرجع لأول واجهة عند عدم التطابق)"]
```

### 3.3 مخطط تدفق البيانات المستهدف (Target Upgraded Data Flow)

```mermaid
flowchart TD
  subgraph REG["سياسة التنظيم والبلد"]
    POL["RegulatoryDomainPolicy (قراءة country من الراوتر → fallback FCC_US → إعداد المستخدم)"]
  end
  subgraph ACQ["طبقة اكتساب البيانات"]
    L["Android BroadcastReceiver (EXTRA_RESULTS_UPDATED + ScanResult.timestamp + centerFreq0/1 + IEs/BSS Load)"]
    MP["MikroTik SAFE_PASSIVE (print + monitor once + registration-table) — لا يقطع الخدمة"]
    MD["MikroTik DEEP_DISRUPTIVE (بوابة تأكيد 'أوافق': v6 frequency-usage / v7 wifiwave2|wifi frequency-scan + load / اختياري scan & spectral-scan)"]
    OU["OpenWrt/Ubiquiti (status/iwinfo.info آمن، وscan/survey خلف بوابة 'أوافق' عند AP نشط، بلا -85 dBm وهمي)"]
  end
  POL --> ENG["ChannelRecommendationEngine v2 (جمع قدرة mW + عتبات CCA -82/-62 + mask ACI + استخدام % منفصل + EvaluationReadiness)"]
  L --> ENG
  MP --> ENG
  MD --> ENG
  OU --> ENG
  ENG --> G1["الطبقة A: خريطة القنوات (OFDM Mask dBm vs MHz خطي)"]
  ENG --> G2["الطبقة B: إشغال الترددات % وNoise Floor dBm vs MHz"]
  ENG --> G3["الطبقة C: طيف RF الحقيقي (PSD/Waterfall — فقط مع spectral-scan)"]
  ENG --> AI["Gemini RF Advisor (بيانات حقيقية + حالة الجاهزية فقط)"]
  ENG --> SAFE["applyWirelessChannelPlan (تردد + عرض + امتداد + تطابق صارم + فحص بلد/DFS + تراجع كامل)"]
```

---

## 4. الكتالوج التفصيلي الكامل للأخطاء والثغرات (31 بنداً)

### 🔴 أخطاء حرجة (Critical: C1–C5)

#### C1 — تحليل خاطئ لعرض القناة في `MikrotikSpectrumParser.parseChannelWidthMhz`
- **الملف والأسطر:** `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt` — الأسطر `92–96` و`245–257`.
- **الكود الخاطئ الحالي:**
  ```kotlin
  // Lines 92-96
  val channelWidthMhz = parseChannelWidthMhz(
      monitor["channel"]
          ?: config["channel-width"]
          ?: config["channel.width"]
  )
  // Lines 245-257
  internal fun parseChannelWidthMhz(raw: String?): Int? {
      val text = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
      if (text.isEmpty()) return null
      return when {
          text.contains("160") -> 160
          text.contains("80") -> 80
          text.contains("40") -> 40
          text.contains("20") -> 20
          text.contains("10") -> 10
          text.contains("5mhz") -> 5
          else -> null
      }
  }
  ```
- **السبب العلمي/الهندسي والأثر:** سلسلة `monitor["channel"]` في RouterOS تأتي بصيغة `"5180/20-Ceee/ac"` أو `"5280/20/ac"` أو `"2440/20-Ce/n"` أو `"5805/20/ac"`. البحث النصي `contains("80")` أو `contains("40")` يطابق **رقم التردد نفسه**، فيُقرأ عرض `20 MHz` على التردد `5180` كـ **`80 MHz`** وعلى التردد `2440` كـ **`40 MHz`**، مما يشوّه رسم التداخل وتقييم القنوات بالكامل.
- **التصحيح الدقيق المطلوب:** استبدال الدالة بمحلّل مهيكل (`parseRouterOsChannelDescriptor`) يفصل الجزء بعد `/` ويحسب العرض الفعلي ومركز القناة من تخطيط `Ce` / `eC` / `Ceee` / `Ceeeeeee` (انظر القسم `5.2`)، مع أولوية تحليل `monitor["channel"]` ثم `config["channel-width"]` / `config["channel.width"]`.

#### C2 — ادعاء «مسح سلبي آمن بدون فصل المشتركين» أثناء تشغيل أمر يقطع الخدمة
- **الملف والأسطر:** `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` — الأسطر `2164–2172` و`2236–2256`، و`MikrotikRemoteSpectrumAdapter.kt` — الأسطر `183–186`.
- **الكود/السلوك الخاطئ الحالي:**
  ```kotlin
  // MikrotikApiClient.kt:2165
  // * - Never runs `/interface/wireless/scan` (which disconnects connected stations/clients).
  // * - Legacy `/interface/wireless`: executes `print`, `monitor =once=`, and `frequency-usage`
  // MikrotikRemoteSpectrumAdapter.kt:185
  append(" • مسح سلبي آمن بدون فصل المشتركين")
  ```
- **السبب العلمي/الهندسي والأثر:** وفق توثيق MikroTik، يُخرج أمر `/interface/wireless/frequency-usage` (تماماً مثل `scan`) الراديو من وضع التشغيل العادي للتبديل بين الترددات لمدة `3–4` ثوانٍ، ما **يقطع اتصال جميع المشتركين** المتصلين بالواجهة، وقد يسقط جلسة الفني بالـ API إذا كانت تمر عبر نفس الواجهة اللاسلكية.
- **التصحيح الدقيق المطلوب:** تقسيم المسح إلى وضعين صريحين:
  1. `SAFE_PASSIVE`: يقتصر على `print` + `monitor =once=` + `registration-table/print` (تلقائي وآمن 100%).
  2. `DEEP_DISRUPTIVE`: يشغّل `frequency-usage` / `frequency-scan` / `scan` / `spectral-scan`، ولا يُستدعى إلا بعد اجتياز بوابة تأكيد صريحة تتطلب كتابة **`أوافق`** مع توضيح مدة الانقطاع واسم الواجهة.

#### C3 — أمر غير موثق في RouterOS v7 (`frequency-monitor`) + غياب مسار `wifiwave2` + تجاهل `load` + ابتلاع `!trap`
- **الملف والأسطر:** `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` — الأسطر `2204–2213`، `2238–2242`، `2283–2286`، و`MikrotikRemoteSpectrumAdapter.kt` — السطر `113`.
- **الكود الخاطئ الحالي:**
  ```kotlin
  // MikrotikApiClient.kt:2238-2242
  val usagePath = if (isWifiWave2) {
      "/interface/wifi/frequency-monitor"
  } else {
      "/interface/wireless/frequency-usage"
  }
  // MikrotikApiClient.kt:2283-2286
  "!trap", "!fatal" -> {
      activeStreamTag = null
      break
  }
  // MikrotikRemoteSpectrumAdapter.kt:113
  val usage = parsePercentDouble(row["usage"] ?: row["use"] ?: row["busy"]) ?: 0.0
  ```
- **السبب العلمي/الهندسي والأثر:**
  - الأمر الموثق في حزمة `wifi` لـ RouterOS v7 هو **`frequency-scan`** (وليس `frequency-monitor`).
  - الإصدارات `7.1` حتى `7.12` تستخدم المسار **`/interface/wifiwave2/...`** وليس `/interface/wifi/...` (الذي بدأ في `7.13+`).
  - اسم حقل الإشغال في مخرجات v7 هو **`load`** (وليس `usage`/`use`/`busy`).
  - عند رجوع `!trap` أو `!fatal` يخرج الكود من الحلقة بصمت دون تسجيل `=message=`، فتعود `usageRows` فارغة.
- **التصحيح الدقيق المطلوب:**
  1. قراءة `/system/resource/print` لاستخراج `version` (`major.minor`).
  2. دعم ثلاثة مسارات: `/interface/wireless` (v6 & v7 legacy)، `/interface/wifiwave2` (7.1–7.12)، `/interface/wifi` (7.13+).
  3. استخدام `/interface/wireless/frequency-usage` لمسار legacy، و`.../frequency-scan` لمساري `wifiwave2`/`wifi`.
  4. قراءة `row["load"] ?: row["usage"] ?: row["use"] ?: row["busy"]`.
  5. حفظ رسالة `!trap` (`map["message"]`) وإعادتها داخل `RawMikrotikSpectrumPayload.streamTrapError` ثم إظهارها صراحةً للمستخدم في واجهة النتائج.

#### C4 — تفسير غياب البيانات على أنه «طيف نظيف 10/10»
- **الملف والأسطر:** `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt` — الأسطر `149–153` و`183–189`، و`ChannelRecommendationEngine.kt` — الأسطر `33–55`.
- **الكود/السلوك الخاطئ الحالي:**
  ```kotlin
  // MikrotikRemoteSpectrumAdapter.kt:186-188
  if (buckets.isEmpty()) {
      append(" • تم جلب قراءة التشويش الحقيقي مباشرة")
  }
  ```
  وعندما تكون `accessPoints` فارغة (بسبب فشل الأمر أو ابتلاع `!trap` أو وضع القراءة الآمنة)، يمنح `ChannelRecommendationEngine` جميع القنوات `congestionPercent = 0` و`starRating = 10/10` و`overallHealthLabel = "طيف نظيف"`.
- **السبب العلمي/الهندسي والأثر:** «عدم وجود قياس» ≠ «انعدام التداخل». قد يرى الفني «قناة ممتازة 10/10» ويطبقها فعلياً على السيكتور بينما الأمر فشل أو لم يُشغَّل أصلاً.
- **التصحيح الدقيق المطلوب:** إضافة `enum class EvaluationReadiness { READY_FULL_SCAN, PASSIVE_SINGLE_CHANNEL_ONLY, INSUFFICIENT_DATA, ERROR }` إلى `ChannelRecommendation` و`RemoteSpectrumResult`. عندما تكون الحالة غير `READY_FULL_SCAN`: لا تُمنح القنوات غير المفحوصة 10/10، ولا يُعرض شريط «طيف نظيف»، بل تُعرض حالة واضحة: «بيانات غير كافية لإصدار توصية قناة — شغّل المسح العميق أو تحقق من خطأ الراوتر».

#### C5 — جمع عقوبات خطية بدلاً من جمع القدرة اللوغاريتمي (`mW`) وعتبات `CCA`
- **الملف والأسطر:** `app/src/main/java/com/example/data/wifi/ChannelRecommendationEngine.kt` — الأسطر `60–62`، `108–128`، و`251–262`.
- **الكود الخاطئ الحالي:**
  ```kotlin
  // Lines 60-62
  private fun normalizedRssiFactor(rssiDbm: Int): Double =
      ((rssiDbm.coerceIn(-95, -30) + 95.0) / 65.0).coerceIn(0.0, 1.0)
  // Lines 113-115 (2.4 GHz)
  coChannelCount++
  totalPenalty += 10.0 + (rssiWeight * 26.0)
  // Lines 255-257 (5 GHz)
  coChannelCount++
  totalPenalty += 12.0 + (rssiWeight * 24.0)
  ```
- **السبب العلمي/الهندسي والأثر:**
  - إضافة ثابت `10.0` أو `12.0` لكل شبكة يجعل **3 شبكات ضعيفة جداً بقوة `-92 dBm`** (تحت عتبة اكتشاف الإطار `CCA-PD = -82 dBm`، أي لا تكاد تؤثر على الإرسال!) تحصل على عقوبة **`≈ 36 نقطة`**، وهو **أسوأ** من **شبكة واحدة قوية بقوة `-40 dBm`** تحصل على **`≈ 32 نقطة`**!
  - هذا يناقض الفيزياء الراديوية حيث تُجمع القوى بالمللي واط: $P_{\text{total, dBm}} = 10 \log_{10}(\sum 10^{P_i / 10})$.
  - مثال فيزيائي: $3 \times (-92\text{ dBm}) = -87.2\text{ dBm}$ بينما شبكة واحدة $-40\text{ dBm}$ أقوى منها بأكثر من **52,000 ضعف**!
- **التصحيح الدقيق المطلوب:** إعادة بناء المحرك ليجمع `I_CCI` و`I_ACI` و`N_floor` بالمللي واط (`mW`)، مع تطبيق عتبات `CCA-PD` (`-82 dBm`) و`CCA-ED` (`-62 dBm`) ودمج `utilization %` بشكل منفصل (المعادلات الكاملة في القسم `5.3` و`5.4`).

---

### 🟠 أخطاء عالية الخطورة (High: H1–H9)

#### H1 — معادلة 6 GHz خاطئة بفرق `+2` وتصنيف شبكات 6E كـ 5 GHz
- **الملف والأسطر:** `app/src/main/java/com/example/data/wifi/WifiFrequencyHelper.kt` — الأسطر `22–24` و`32–38`.
- **الكود الخاطئ:**
  ```kotlin
  // Line 23
  frequencyMhz in 5925..7125 -> (frequencyMhz - 5940) / 5
  // Lines 32-38
  fun frequencyToBand(frequencyMhz: Int): WifiBand =
      if (frequencyMhz in 2400..2500) WifiBand.BAND_2_4_GHZ else WifiBand.BAND_5_GHZ
  ```
- **السبب والأثر:** وفق معيار IEEE 802.11ax Annex E، معادلة 6 GHz هي $f = 5950 + 5n$ (مع استثناء وحيد $5935\text{ MHz} \to \text{CH } 2$). الكود يطرح `5940` فيُخرج القناة `1` (`5955 MHz`) كقناة `3`، والتردد `5925` كـ `-3`. كما تُصنّف كل شبكات 6E كأنها `BAND_5_GHZ` وتظهر في قائمة 5 GHz كقنوات مشوّهة.
- **التصحيح:** إضافة `WifiBand.BAND_6_GHZ` (و`SUPERCHANNEL_2G` / `SUPERCHANNEL_5G`) وتصحيح المعادلة إلى `(frequencyMhz - 5950) / 5` مع `5935 -> 2`.

#### H2 — إسقاط ترددات Superchannel وU-NII-4 الخاصة بمزودي الخدمة (ISPs)
- **الملفات والأسطر:**
  - `WifiFrequencyHelper.kt` L12–27 وL196
  - `MikrotikRemoteSpectrumAdapter.kt` L112 وL241
  - `OpenWrtUbusSpectrumAdapter.kt` L129 وL172
  - `UbiquitiAirOsSpectrumAdapter.kt` L40–41، L110–111، L165، L204
- **الكود الخاطئ:** التعبير `Regex("""\b(24\d{2}|5\d{3})\b""")` والفحص `in 2400..5900`.
- **السبب والأثر:** تُسقط كلياً ترددات `2312–2399 MHz`، و`2485–2732 MHz`، و`4920–5169 MHz`، و`5866–6100 MHz` (روابط PtP الشائعة على MikroTik وUbiquiti في شبكات الموزعين).
- **التصحيح:** توسيع التعبير والتحليل ليقبل `2300..2750` و`4900..6150` و`5925..7125` عبر `RfMath` الموحد دون إسقاط أي تردد غير قياسي، مع تمييزه بشارة `Superchannel` / `U-NII-4`.

#### H3 — تجاهل `centerFreq0` / `centerFreq1` واتجاه الربط `HT40±` وإسقاط `80+80` و`320 MHz`
- **الملفات والأسطر:** `WifiFrequencyHelper.kt` L60–72، `WifiScannerManager.kt` L250–264، `WifiSpectrumGraph.kt` L305 وL486، `ChannelRecommendationEngine.kt` L109–127.
- **الكود الخاطئ:** يستخدم `result.frequency` (القناة الأساسية 20 MHz فقط)؛ يحوّل `CHANNEL_WIDTH_80MHZ_PLUS_MHZ` إلى `80` بدل `160 (80+80)`؛ ولا يتعامل مع `CHANNEL_WIDTH_320MHZ` (API 33+) فيقع في `else -> 20`.
- **السبب والأثر:** في القنوات المدمجة `40/80/160 MHz` يختلف التردد المركزي الفعلي عن القناة الأساسية (مثلاً: القناة الأساسية `36` بعرض `80 MHz` مركزها الحقيقي `5210 MHz` = CH `42`، وليس `5180 MHz`). تجاهل `centerFreq0/centerFreq1` يزيح الرسم ويُفسد حساب التداخل.
- **التصحيح:** إضافة حقول `centerFreq0Mhz: Int = frequencyMhz` و`centerFreq1Mhz: Int? = null` إلى `WifiAccessPoint` وقراءتهما من `ScanResult` (API 23+، مع حماية `API >= 33` لـ `320 MHz`).

#### H4 — احتساب تداخل كتل `40/80 MHz` على 5 GHz كتداخل مجاور (`ACI`) بخصم 45%
- **الملفات والأسطر:** `ChannelRecommendationEngine.kt` L255–261، و`WifiSpectrumViewModel.kt` L1353–1356.
- **الكود الخاطئ:**
  ```kotlin
  } else if (apSpan.any { it in candidateSpan } || (ap.channelWidthMhz >= 40 && abs(ap.channel - channel) == 4)) {
      adjacentChannelCount++
      totalPenalty += (6.0 + (rssiWeight * 12.0)) * 0.55
  }
  ```
- **السبب والأثر:** إذا تداخلت أي قناة فرعية `20 MHz` من شبكة `40/80 MHz` مع نطاق القناة المرشحة، فهذا **تداخل مشترك (CCI / OBSS)** يتقاسم نفس وقت البث (`airtime`) وليس تداخلاً مجاوراً مخففاً بنسبة 45%.
- **التصحيح:** أي تداخل بين النطاقين الفعالين `[center - W/2, center + W/2]` يُصنَّف **CCI / OBSS** (وزن `1.0` عند تطابق الأساسية، و`0.85` عند تداخل قناة فرعية).

#### H5 — تجاهل `startScan()`، وقراءة النتائج بعد `300ms`، والاصطدام بحد Android 9+ (4 مسحات / دقيقتين)
- **الملفات والأسطر:** `WifiSpectrumViewModel.kt` L827–832 وL1267–1282، `WifiScannerManager.kt` L179–215.
- **الكود الخاطئ:** استدعاء `scannerManager.triggerHardwareScan()` دون فحص نتيجته البوليانية، ثم `delay(300)` فقط ثم قراءة `wm.scanResults`، مع مؤقت تلقائي افتراضي `SECONDS_5`. الدالة `observeScanState()` موجودة في `WifiScannerManager:191` لكنها غير مستدعاة في أي مكان!
- **السبب والأثر:** المسح الفيزيائي الفعلي يستغرق `2–4` ثوانٍ (وأطول مع DFS السلبي). في Android 9+ يسمح النظام بـ **4 عمليات `startScan()` كل 120 ثانية** للتطبيق الأمامي؛ أي أن ~83% من الطلبات عند فترة `5s` تُرفض، وتُعاد نفس النتائج القديمة، وتُضاف نقاط مكررة إلى `signalHistory` وكأنها قياسات حية جديدة.
- **التصحيح:** التحول إلى مسح مدفوع بالأحداث (`BroadcastReceiver` يستقبل `WifiManager.SCAN_RESULTS_AVAILABLE_ACTION` ويفحص `intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)`)، وعرض حالة الحد (`throttled` + العدّاد التنازلي) بصدق، وتحديث `signalHistory` فقط عند وصول مسح جديد فعلاً.

#### H6 — ختم النتائج بـ `System.currentTimeMillis()` وكاش ثابت بلا انتهاء صلاحية أو علامة تقادم
- **الملفات والأسطر:** `WifiScannerManager.kt` L36–44 وL266، `WifiSpectrumViewModel.kt` L844–847 وL908.
- **الكود الخاطئ:** `timestamp = System.currentTimeMillis()` في `mapScanResults`؛ و`resolveWithStickyCache` يعيد النتائج القديمة للأبد عند الفراغ دون أي تنبيه عمر البيانات.
- **السبب والأثر:** الزمن الحقيقي لآخر رؤية لكل شبكة موجود في `ScanResult.timestamp` (بوحدة الميكروثانية منذ الإقلاع). استخدام الوقت الحالي يخدع الفني بأن شبكات انطفأت منذ دقائق لا تزال موجودة ونشطة.
- **التصحيح:** تحويل `ScanResult.timestamp`:
  ```kotlin
  val ageMs = ((SystemClock.elapsedRealtimeNanos() / 1_000L) - result.timestamp) / 1_000L
  val seenAtEpochMs = (System.currentTimeMillis() - ageMs.coerceAtLeast(0L))
  ```
  مع وسم الشبكات الأقدم من `60s` كـ «بيانات قديمة» واستبعاد ما تجاوز `120s` من معادلة التوصية.

#### H7 — خلط الوحدات الفيزيائية: تحويل الإشغال `%` إلى `dBm` وهمية
- **الملفات والأسطر:** `MikrotikRemoteSpectrumAdapter.kt` L155–180 وL222–236، `WifiSpectrumScreen.kt` L1762.
- **الكود الخاطئ:**
  ```kotlin
  val usageRssi = (-92.0 + (clampedUsage * 0.45)).roundToInt() // 10% -> -88, 50% -> -70, 90% -> -52
  ```
  ثم إنشاء `WifiAccessPoint` وهمي وعرضه في البطاقة كنص `"${ap.rssiDbm} dBm"`.
- **السبب والأثر:** لا توجد علاقة فيزيائية عامة بين نسبة شغل وقت البث (`airtime duty cycle %`) وبين قدرة الإشارة المستقبلة (`dBm`). إشارة واحدة `−45 dBm` خاملة قد تسجل `2%`، بينما 30 مشتركاً بـ `−75 dBm` قد يسجلون `85%`. عرض `%` كـ `dBm` يضلل الفني ويمنعه من التمييز بين قوة التداخل وحمل القناة.
- **التصحيح:** إزالة `mapUsageAndNoiseToEquivalentRssi` من مسار الحسابات والرسم، وإنشاء نموذج مستقل `FrequencyOccupancySample(freqMhz, usagePercent, noiseFloorDbm?)` يُعرض على محور ثانوي (`%`) وتتعامل معه خوارزمية التوصية كمقياس إشغال هوائي منفصل.

#### H8 — تطبيق القناة (`setWirelessFrequency`) يغيّر التردد فقط وقد يطبّق على الواجهة الخطأ
- **الملف والأسطر:** `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` — الأسطر `2099–2160`.
- **الكود الخاطئ:**
  ```kotlin
  val target = legacyInterfaces.firstOrNull { iface ->
      !preferredInterface.isNullOrBlank() &&
          iface["name"].equals(preferredInterface.trim(), ignoreCase = true)
  } ?: legacyInterfaces.first() // خطير: يغيّر أول واجهة إن لم يجد المطلوبة!
  // ... ويضبط =frequency=$frequencyMhz فقط بدون channel-width أو امتداد
  ```
- **السبب والأثر:** عند تغيّر اسم الواجهة أو تمرير اسم خاطئ، يعدّل الكود **أول واجهة لاسلكية على الراوتر** (وقد يطبق تردد 5 GHz على راديو 2.4 GHz!). كما يترك `channel-width` كما هو دون تحقق من `country` أو `DFS`.
- **التصحيح:** ترقية الدالة إلى `applyWirelessChannelPlan(interfaceName, band, primaryFreqMhz, widthMhz, extensionLayout)` مع **مطابقة صارمة بالاسم والنطاق** (دون الرجوع إلى `.first()` أبداً)، وفحص `country`/`DFS` المسبق، وحفظ الإعداد الكامل `(freq, width, extension)` في `ChannelChangeHistoryStore` لإتاحة التراجع الدقيق.

#### H9 — التمييز الخاطئ بين RouterOS v6 وv7 (الأجهزة الهجينة + `wifiwave2`)
- **الملف والأسطر:** `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` — الأسطر `2200–2213` و`2105–2135`.
- **الكود الخاطئ:** `val isWifiWave2 = legacyInterfaces.isEmpty() && wifiV7Interfaces.isNotEmpty()`.
- **السبب والأثر:** أي جهاز RouterOS v7 يحتوي على واجهات مختلطة (`legacy` على 2.4G + `wifi-qcom-ac` على 5G) يتجاهل فيه الكود واجهات `wifi` كلياً. وإصدارات `7.1–7.12` التي تستخدم `/interface/wifiwave2` غير مدعومة أصلاً، ولا يُقرأ رقم الإصدار من `/system/resource/print`.
- **التصحيح:** قراءة `/system/resource/print` لاستخراج الإصدار، واستعلام المسارات الثلاثة المتوفرة (`wireless`، `wifiwave2`، `wifi`) ودمج جميع الواجهات المكتشفة في قائمة واحدة تحمل نوع الحزمة لكل واجهة (`enum class RouterOsWirelessStack { LEGACY_WIRELESS, WIFI_WAVE2, WIFI_V7 }`).

---

### 🟡 أخطاء متوسطة الخطورة (Medium: M1–M11)

| # | الملف والأسطر | السلوك الخاطئ الحالي | السبب العلمي والأثر | التصحيح الدقيق المطلوب |
|---|---|---|---|---|
| **M1** | `MikrotikRemoteSpectrumAdapter.kt:134` | `usageNoiseValues.average().roundToInt()` | متوسط حسابي لقيم لوغاريتمية (`dBm`) يعطي قيمة مضللة (متوسط `-100` و`-70` حسابياً هو `-85`، بينما في القدرة الفعلية هو `-73 dBm`). | استخدام **الوسيط (`median`)** لقراءات `noise-floor` أو `mwToDbm(values.map(::dbmToMw).average())`. |
| **M2** | `ChannelRecommendationEngine.kt:64–82` | تعميم `noiseFloorDbm` للقناة الحالية على كل القنوات (`bandFloorPenalty * 0.5`) | قياس ضوضاء قناة واحدة لا يمثل ضوضاء النطاق كله، بينما يتجاهل الكود `noise-floor` الخاص بكل تردد في `frequency-usage`/`frequency-scan`. | تمرير `Map<Int, FrequencyOccupancySample>` للمحرك واستخدام `noiseFloorDbm` الخاص بكل تردد على حدة (مع العودة للأرضية الحرارية عند غيابه للقنوات الأخرى). |
| **M3** | `WifiModels.kt:62–66`, `WifiSpectrumViewModel.kt:620–629`, `ChannelRecommendationEngine.kt:42, 47–51` | اقتصار العرض على `{20, 40}` في 2.4G و`{20, 40, 80}` في 5G | روابط PtP في شبكات ISP تستخدم غالباً `5 MHz` و`10 MHz` لتفادي التشويش، وروابط Wi-Fi 6 تستخدم `160 MHz`. | دعم `5, 10, 20, 40, 80, 160` MHz (و`320 MHz` للقراءة في 6 GHz) في النماذج والمحرك والواجهة. |
| **M4** | `ChannelRecommendationEngine.kt:333–335, 350–352`, `WifiFrequencyHelper.kt:124–127` | نص ثابت `"CAC 60 ثانية"` لكل قنوات DFS (`52..144`) | معيار **ETSI EN 301 893** يفرض **CAC مدته 10 دقائق (600 ثانية)** على قنوات رادار الطقس `120, 124, 128` (`5600–5650 MHz`) وفترة حظر `NOP` لمدة 30 دقيقة. كما يُهمَل إعداد `country`. | ربط تنبيهات DFS ومدة CAC بسياسة `RegulatoryDomainPolicy` (قراءة `country` من الراوتر أولاً، ثم الافتراضي `FCC_US`، مع دعم `ETSI` بـ 600s لـ `120–128`). |
| **M5** | `WifiScannerManager.kt:49–65` + `AndroidManifest.xml:13–14` | على API ≤ 32 تكون `nearbyGranted = true`، فيصبح `fineLocationGranted \|\| nearbyGranted` دائماً `true`! ولا يُفحص تفعيل GPS/الموقع. | تظهر الصلاحية كأنها ممنوحة حتى عند رفض الموقع على Android 12 وأقل. وعلى Android 13+، استخدام `NEARBY_WIFI_DEVICES` مع `neverForLocation` لا يغني عن `ACCESS_FINE_LOCATION` وتفعيل خدمة الموقع (`isLocationEnabled`) لجلب `scanResults`. | إصلاح المنطق إلى: التحقق من `ACCESS_FINE_LOCATION` على API 23..32، وعلى API 33+ فحص `ACCESS_FINE_LOCATION` (للـ `scanResults` الكاملة) بالإضافة لفحص `LocationManagerCompat.isLocationEnabled(context)` وإرجاع حالة `ScanState.LocationServicesDisabled` واضحة عند الإيقاف. |
| **M6** | `WifiSpectrumGraph.kt:94–99, 215–218, 360–375, 486–493` | محور X مبني على ترتيب الخانات (`slot index`) وليس `MHz` | تُضغط الفجوة `5320 → 5500 MHz` (`180 MHz`) في خانة واحدة تساوي `20 MHz`، والقناة `14` (`2484`) تُرسم على بعد `5 MHz` بدل `12 MHz`، وتُرسم كتل `40/80/160` بعرض تقريبي غير دقيق (`1.15/2.0/3.4/5.0`) حول القناة الأساسية. | اعتماد محور X خطي بوحدة **`MHz`** (مع رسم فاصل واضح مرئي وموسوم `"فجوة 180 MHz"` بين `5320` و`5500 MHz`) وتمركز الأشكال حول `centerFreq0Mhz`. |
| **M7** | `WifiSpectrumGraph.kt:313–326, 499–512` | رسم منحنيات بيزيه مدببة الشكل («جرس») | القناع الطيفي الحقيقي لـ **IEEE 802.11 OFDM** مسطح القمة (`0 dBr` داخل `±0.45W`) مع حواف `-20/-28/-40 dBr`. الجرس يقلل الطاقة الظاهرة عند الحواف ويخفي التداخل المجاور الحقيقي. | رسم شبه منحرف/مضلع متوافق مع قناع IEEE 802.11 OFDM الطيفي (انظر القسم `5.4`). |
| **M8** | `OpenWrtUbusSpectrumAdapter.kt:187, 231`, `UbiquitiAirOsSpectrumAdapter.kt:127–131, 211–212` | قيمة افتراضية مختلقة `-85 dBm` عند غياب حقل `signal` / `signal_level` | إدخال قوة إشارة غير مقاسة في محرك التوصية يشوّه التقييم. | استبعاد العنصر الذي يفتقر لقيمة إشارة حقيقية أو تمريره بـ `rssiDbm: Int? = null` مع عدم إدخاله في حساب `mW` ووسمه «إشارة غير متوفرة». |
| **M9** | `UbiquitiAirOsSpectrumAdapter.kt:241–244`, `OpenWrtUbusSpectrumAdapter.kt:58–64` | تشغيل `survey.json.cgi` / `iwlist scan` / `iwinfo.scan` تلقائياً دون تحذير | على أجهزة `AP / Sector` نشطة، قد يسبب المسح خارج القناة انقطاعاً لحظياً للعملاء المتصلين. | إخضاع مسح الجيران على أهداف `AP/ROUTER` في OpenWrt وUbiquiti لنفس بوابة التأكيد `"أوافق"`، مع إبقاء `status.cgi` / `mca-status` / `iwinfo.info` في الوضع الآمن التلقائي. |
| **M10** | `WifiScannerManager.kt:156–158` | تقدير المسافة بمعادلة FSPL تفترض `EIRP = 0 dBm` | مع قدرة إرسال فعلية `20–30 dBm` (هاتف/برج)، تقل المسافة المحسوبة عن الحقيقة بـ `10×` إلى `30×`. | حذف تقدير المسافة الوهمي أو وسمه بوضوح «تقدير تقريبي نسبي (لا يعكس EIRP الفعلي)» وعدم عرضه كقياس هندسي موثوق. |
| **M11** | `WifiSpectrumViewModel.kt:1184–1210, 1366–1419` | `buildSanitizedAiRfPrompt` ترسل البيانات الوهمية والأخطاء (`C1`, `C4`, `H7`) إلى Gemini | النموذج اللغوي يبني نصائح واثقة على مدخلات مشوهة (نقاط وصول وهمية وعرض 80 MHz خاطئ وتقييم 10/10 لفحص فارغ). | إرسال مقاييس فيزيائية صريحة (`EvaluationReadiness`، نوع القياس، البلد/DFS، `I+N dBm`، `Noise Floor dBm`، `Utilization %` منفصلة)، ومنع استدعاء المستشار أو تنبيهه صراحةً عند عدم اكتمال المسح. |

---

### 🟢 أخطاء منخفضة الخطورة (Low: L1–L6)

| # | الملف والأسطر | المشكلة | التصحيح المطلوب |
|---|---|---|---|
| **L1** | `WifiFrequencyHelper.kt:43–55` | `channelToFrequency` تُرجع `2412` أو `5180` بصمت عند تمرير رقم قناة غير صالح. | إرجاع `Int?` (`null` عند عدم الصلاحية) ومنع القيم الافتراضية الصامتة. |
| **L2** | `WifiSpectrumViewModel.kt:467–471` | إلغاء `remoteScanJob` وفتح جلسة API جديدة فوراً قد يتزامن مع إغلاق `/cancel` في الجلسة السابقة. | إضافة `Mutex` لكل `targetId` في `RemoteSpectrumProvider` لضمان انتهاء `finally`/`/cancel` قبل بدء الاتصال الجديد. |
| **L3** | `WifiSpectrumViewModel.kt:827–841` | خصم حصة الفحص المجاني (`consumeFreeSpectrumScan`) حتى لو رفض Android المسح بسبب الـ throttling وأعاد بيانات قديمة. | عدم خصم الحصة إلا عند وصول مسح حديث فعلي (`EXTRA_RESULTS_UPDATED == true`). |
| **L4** | `WifiSpectrumViewModel.kt:643–655`, `RemoteSpectrumModels.kt:158–177` | `RemoteSpectrumSessionCache` يعيد بيانات النطاق المخزنة عند التبديل دون TTL أو عرض عمر البيانات. | عرض شارة «بيانات مخزنة منذ X ثانية/دقيقة» مع زر تحديث وتحديد TTL (مثلاً 5 دقائق) للوسم بالتقادم. |
| **L5** | `ChannelRecommendationEngine.kt:132` | معامل التفضيل `0.90 / 1.08` للقنوات `1/6/11` غير موثّق في الواجهة أو الشرح. | توثيق ميزة القنوات غير المتداخلة (`1, 6, 11`) بوضوح في `rationale` وشارات القناة. |
| **L6** | `WifiModels.kt:45–49` | `signalPercent` تحويل خطي من `-100..-40 dBm` يُعرض كـ «% جودة» في `WifiSpectrumScreen:1768`. | إعادة التسمية إلى «مؤشر قوة الإشارة» وتخصيص مصطلح «الجودة» لـ `SNR` / `CCQ` عند توفرهما. |

---

## 5. المعادلات والمعايير الهندسية المعتمدة (Implementation Reference)

### 5.1 تحويلات القناة والتردد (IEEE 802.11-2020 / 802.11ax Annex E + Superchannel)

| النطاق (`RfBand`) | نطاق التردد (MHz) | معادلة التردد $f(n)$ | معادلة القناة $n(f)$ | ملاحظات |
|---|---|---|---|---|
| `BAND_2_4_GHZ` | `2412..2472` | $f = 2407 + 5n$ ($n=1..13$) | $n = (f - 2407)/5$ | القناة `14` حالة خاصة: $f = 2484\text{ MHz}$ |
| `BAND_5_GHZ` (U-NII-1/2A/2C/3/4) | `5160..5885` | $f = 5000 + 5n$ ($n=32..177$) | $n = (f - 5000)/5$ | U-NII-4 يشمل القنوات `169, 173, 177` (`5845..5885 MHz`) |
| `BAND_6_GHZ` (U-NII-5..8) | `5935..7115` | $f = 5950 + 5n$ ($n=1..233$) | $n = (f - 5950)/5$ | **حالة خاصة:** $f = 5935\text{ MHz} \iff n = 2$ |
| `SUPERCHANNEL_2G` | `2312..2411`, `2485..2732` | لا يُقسر إلى رقم قناة قياسي | `standardChannel = null` | يُمثَّل بالتردد الفعلي (`MHz`) بدقة |
| `SUPERCHANNEL_5G` | `4920..5159`, `5886..6100` | لا يُقسر إلى رقم قناة قياسي | `standardChannel = null` | روابط PtP الخاصة بمزودي الخدمة |

> **التعبير القياسي المقترح لالتقاط الترددات في RouterOS / airOS:**
> ```kotlin
> val FREQ_MHZ_REGEX = Regex("""\b(2[3-7]\d{2}|49\d{2}|5\d{3}|6\d{3}|7[01]\d{2})\b""")
> fun isSupportedRfFrequency(freqMhz: Int): Boolean =
>     freqMhz in 2300..2750 || freqMhz in 4900..7150
> ```

### 5.2 محلّل صيغة القناة وعرضها في RouterOS (`C1` Fix)

تأتي قيمة `monitor["channel"]` في RouterOS legacy وv7 بصيغة مثل:
- `"5180/20-Ceee/ac"` ← التردد الأساسي `5180`، عرض الشريحة `20`، التخطيط `Ceee` (4 شرائح × 20 = **`80 MHz`**)، موضع `C` في الفهرس `0` ← مركز القناة = `5180 + (4/2 - 0 - 0.5) * 20 = 5210 MHz` (CH `42`).
- `"5240/20-eeeC/ac"` ← الأساسي `5240`، العرض **`80 MHz`**، موضع `C` في الفهرس `3` ← المركز = `5240 + (2.0 - 3 - 0.5) * 20 = 5210 MHz`.
- `"2440/20-Ce/n"` ← الأساسي `2440`، العرض **`40 MHz`**، المركز = `2450 MHz` (**وليس 40 بسبب الرقم 40 في 2440!**).
- `"5805/20/ac"` ← الأساسي `5805`، العرض **`20 MHz`** (**وليس 80 بسبب الرقم 80 في 5805!**).
- `"5180/10/a"` ← الأساسي `5180`، العرض **`10 MHz`**.

```kotlin
// Exact structured parser specification for RouterOS monitor["channel"]
private val ROS_CHANNEL_REGEX = Regex("""^\s*(\d{4})\s*/\s*(\d{1,3})(?:\s*-\s*([Ce]+))?(?:/.*)?$""")

data class ParsedChannelDescriptor(
    val primaryFreqMhz: Int,
    val centerFreq0Mhz: Int,
    val widthMhz: Int,
    val extensionLayout: String? = null
)

fun parseRouterOsChannelDescriptor(raw: String?): ParsedChannelDescriptor? {
    val text = raw?.trim().orEmpty()
    val match = ROS_CHANNEL_REGEX.find(text) ?: return null
    val primary = match.groupValues[1].toIntOrNull()?.takeIf { isSupportedRfFrequency(it) } ?: return null
    val baseSlice = match.groupValues[2].toIntOrNull()?.takeIf { it in listOf(5, 10, 20, 40, 80, 160, 320) } ?: return null
    val layout = match.groupValues.getOrNull(3)?.takeIf { it.isNotEmpty() }
    return if (layout != null && layout.contains('C')) {
        val sliceCount = layout.length
        val totalWidth = (baseSlice * sliceCount).coerceAtMost(320)
        val cIndex = layout.indexOf('C')
        // Center offset relative to primary slice center
        val centerOffsetMhz = ((sliceCount - 1) / 2.0 - cIndex) * baseSlice
        ParsedChannelDescriptor(
            primaryFreqMhz = primary,
            centerFreq0Mhz = (primary + centerOffsetMhz).toInt(),
            widthMhz = totalWidth,
            extensionLayout = layout
        )
    } else {
        ParsedChannelDescriptor(
            primaryFreqMhz = primary,
            centerFreq0Mhz = primary,
            widthMhz = baseSlice,
            extensionLayout = null
        )
    }
}
```

### 5.3 جمع القدرة بالـ `mW` وأرضية الضوضاء الحرارية (`C5` & `M1` Fix)

```kotlin
fun dbmToMw(dbm: Double): Double = Math.pow(10.0, dbm / 10.0)
fun mwToDbm(mw: Double): Double = 10.0 * kotlin.math.log10(mw.coerceAtLeast(1e-12))

fun sumPowersDbm(powersDbm: Collection<Double>): Double {
    if (powersDbm.isEmpty()) return -120.0
    return mwToDbm(powersDbm.sumOf { dbmToMw(it) })
}

fun medianDbm(values: List<Int>): Int? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid]
    else ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToInt()
}

// Thermal noise floor reference when hardware noise-floor is unavailable:
// N_thermal = -174 dBm/Hz + 10*log10(BW_Hz) + NF_rx(~6 dB)
fun defaultThermalNoiseFloorDbm(widthMhz: Int): Double {
    val bwHz = (widthMhz.coerceAtLeast(5)) * 1_000_000.0
    return -174.0 + 10.0 * kotlin.math.log10(bwHz) + 6.0
    // 5MHz≈-101, 10MHz≈-98, 20MHz≈-95, 40MHz≈-92, 80MHz≈-89, 160MHz≈-86 dBm
}
```

### 5.4 القناع الطيفي لـ IEEE 802.11 OFDM وحساب `CCI / ACI / CINR`

#### القناع الطيفي (Transmit Spectral Mask $M(\Delta f, W)$)
لكل إشارة بعرض $W\text{ MHz}$ ومركز $f_c$، الإزاحة $\Delta f = |f - f_c|$:

| المنطقة | الشرط على $|\Delta f|$ | التوهين النسبي (`dBr`) |
|---|---|---|
| النطاق المسطح (Flat Passband) | $|\Delta f| \le 0.45 W$ | `0 dBr` |
| الكتف الانتقالي (Shoulder) | $0.45 W < |\Delta f| \le 0.55 W$ | خطي من `0` إلى `-20 dBr` |
| الفص الجانبي الأول (1st Sidelobe) | $0.55 W < |\Delta f| \le 1.00 W$ | خطي من `-20` إلى `-28 dBr` |
| الذيل البعيد (Far Skirt) | $1.00 W < |\Delta f| \le 1.50 W$ | خطي من `-28` إلى `-40 dBr` |
| خارج القناع | $|\Delta f| > 1.50 W$ | `<= -45 dBr` |

*تطبيق عملي لقناة `20 MHz`:* مسطّحة داخل `±9 MHz`، تنحدر إلى `-20 dBr` عند `±11 MHz`، `-28 dBr` عند `±20 MHz`، و`-40 dBr` عند `±30 MHz`. يُستخدم هذا القناع **نفسه** في:
1. رسم `WifiSpectrumGraph` (القسم 6 — المرحلة 4).
2. حساب اقتران التداخل المجاور `ACI` بين القنوات غير المتداخلة.

#### حساب التداخل والازدحام لكل قناة مرشّحة $(f_{\text{cand}}, W_{\text{cand}})$
1. **التداخل المشترك (`CCI / OBSS`):** كل نقطة وصول يتقاطع نطاقها `[apCenter - apW/2, apCenter + apW/2]` مع `[candCenter - candW/2, candCenter + candW/2]`.
   - تُضاف قدرتها مباشرةً بالـ `mW` إلى $P_{\text{CCI, mW}}$.
   - **وزن التنافس حسب عتبات IEEE 802.11 CCA** (تُعدّل بـ $+3\text{ dB}$ عند مضاعفة العرض):
     - $P < -85\text{ dBm}$: وزن تنافس `0.05` (تساهم فقط في أرضية الضوضاء).
     - $-82 \le P < -62\text{ dBm}$ (نطاق `CCA-PD`): تنافس طبيعي على وقت البث (CSMA/CA).
     - $P \ge -62\text{ dBm}$ (نطاق `CCA-ED`): ازدحام حاد وإضعاف حساسية المستقبل.
   - إذا تداخلت قناة فرعية مع قناة رئيسية (`40/80 MHz`): وزن `0.85×` (ويظل **CCI** وليس ACI).
2. **التداخل المجاور (`ACI`):** نقاط وصول لا يتقاطع نطاقها المسطح لكن تتداخل أكتاف قناعها الطيفي (حرج جداً في `2.4 GHz` بفواصل `5/10/15 MHz`، وعند `±W` في `5 GHz`):
   - يُحسب اقتران القدرة بالتكامل العددي (أو متوسط نقاط عيّنة عبر عرض القناة المرشحة) باستخدام القناع $M(\Delta f, W_{\text{AP}})$، ويُجمع بالـ `mW` في $P_{\text{ACI, mW}}$.
   - لأن `ACI` يسبب تصادمات بلا تأجيل نظيف (CSMA/CA deferral)، يُضاعَف أثره على معامل الازدحام مقارنةً بـ `CCI` المكافئ بالقدرة (مثلاً `1.35×` على حساب العقوبة النوعية فقط، مع بقاء $I+N_{\text{dBm}}$ فيزيائياً دقيقاً).
3. **الضوضاء والتداخل الكلي و`CINR`:**
   $$I + N_{\text{dBm}} = 10 \log_{10}\left(N_{\text{floor, mW}} + P_{\text{CCI, mW}} + P_{\text{ACI, mW}}\right)$$
   $$\text{CINR}_{\text{est}} = S_{\text{ref}} - (I + N_{\text{dBm}}) \quad (\text{مثلاً } S_{\text{ref}} = -65\text{ dBm})$$
4. **إشغال الهواء (`Utilization %` — منفصل تماماً عن `dBm`):**
   - يُؤخذ مباشرةً من `frequency-usage`/`frequency-scan` (`load`/`usage` لكل تردد) أو من عنصر **BSS Load IE (Element ID 11)** في `ScanResult.informationElements` (Android 11+).
   - يُدمج في درجة الجودة الكلية (`0..100`) دون أي تحويل زائف إلى `dBm`.

### 5.5 المجالات التنظيمية وقواعد DFS

| الملف التنظيمي | سلاسل مطابقة RouterOS `country` | قنوات 2.4 GHz | قنوات 5 GHz المسموحة | قواعد DFS وCAC |
|---|---|---|---|---|
| **`FCC_US`** *(الافتراضي عند غياب الإعداد أو محلياً)* | `united states`, `united states3`, `fcc`, `usa` | `1..11` | U-NII-1 (`36–48`)، U-NII-2A (`52–64`)، U-NII-2C (`100–144`)، U-NII-3 (`149–165`) | DFS على `52–144`: CAC `60s`، NOP `30 min`؛ تحذير رادار خاص على TDWR `120–128` (`5600–5650 MHz`). |
| **`ETSI`** | `etsi`, `europe`, `germany`, `france`, `uk`, `spain`, `italy`, `turkey`, `yemen`* | `1..13` | `36–48` (داخلي/TPC)، `52–64`، `100–140` (`149–165` طاقة منخفضة SRD) | `52–64, 100–116, 132–140`: CAC `60s`. **قنوات رادار الطقس `120, 124, 128` (`5600–5650 MHz`): CAC = `600s` (10 دقائق) إلزامياً + NOP `30 min`!** |
| **`SUPERCHANNEL`** | `no_country_set`, `superchannel`, `debug`, `all` | `1..14` + `2312–2732` | `4920–6100 MHz` | تحذير تنظيمي + تحذير عدم توافق الهواتف العادية مع القنوات غير القياسية (مناسب لروابط PtP/CPE فقط). |

*\*ملاحظة: عند قراءة قيمة بلد من الراوتر غير معروفة في الجدول، تُحفظ وتُعرض باسمها الأصلي مع تطبيق قواعد تحذير DFS الاحتياطية (توحيد مع `FCC_US` + تنبيه 600s محتمل لـ `120–128`).*

---

## 6. خطة التنفيذ المرحلية (Phases 0 to 6)

### المرحلة 0 — السلامة التشغيلية الفورية وإصلاح الكوارث الصامتة (`C1, C2, C3, C4, L2`)
- **الهدف:** منع فصل المشتركين غير المعلن، إصلاح قراءة عرض القناة الخاطئ، دعم RouterOS v6 وv7 (`wifiwave2`/`wifi` و`frequency-scan` و`load`)، وإلغاء نتيجة «طيف نظيف 10/10» عند غياب البيانات.
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt`
  - `app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumModels.kt`
  - `app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumProvider.kt`
  - `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` (المقطع `2163–2325`)
  - `app/src/main/java/com/example/data/wifi/ChannelRecommendationEngine.kt` (إضافة `EvaluationReadiness`)
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt`
  - `app/src/main/java/com/example/ui/wifi/RemoteSpectrumComponents.kt` (بوابة التأكيد `"أوافق"`)
- **التغييرات الدقيقة:**
  1. تطبيق `parseRouterOsChannelDescriptor` لإصلاح `C1`.
  2. إضافة `enum class RemoteScanIntensity { SAFE_PASSIVE, DEEP_DISRUPTIVE }` وتغيير الافتراضي إلى `SAFE_PASSIVE` (يشغّل `print` + `monitor =once=` + `registration-table/print` فقط).
  3. إنشاء `DisruptiveSpectrumScanConfirmDialog` يتطلب كتابة **`أوافق`** قبل تشغيل `DEEP_DISRUPTIVE`.
  4. في `MikrotikApiClient.fetchWirelessSpectrumTelemetry`: قراءة `/system/resource/print` لاستخراج `routerOsVersion`، ودعم الحزم الثلاث (`LEGACY_WIRELESS` لـ v6/v7، `WIFI_WAVE2` لـ `7.1–7.12` عبر `/interface/wifiwave2/frequency-scan`، `WIFI_V7` لـ `7.13+` عبر `/interface/wifi/frequency-scan`)، وجمع جميع الواجهات من الأجهزة الهجينة، وقراءة `load` بالإضافة إلى `usage`/`use`/`busy`، والتقاط `=message=` من `!trap`/`!fatal` داخل `streamTrapError`.
  5. إضافة `enum class EvaluationReadiness { READY_FULL_SCAN, PASSIVE_SINGLE_CHANNEL_ONLY, INSUFFICIENT_DATA, ERROR }` في `ChannelRecommendation` و`RemoteSpectrumResult` ومنع منح `10/10` عند غياب المسح الكامل.
  6. إضافة `ConcurrentHashMap<String, Mutex>` في `RemoteSpectrumProvider` لتسلسل الطلبات على نفس `targetId`.
- **معايير القبول:**
  - تحليل `"5180/20-Ceee/ac"` يعيد `widthMhz=80, centerFreq0Mhz=5210`، وتحليل `"5805/20/ac"` يعيد `widthMhz=20`.
  - الوضع الافتراضي لا يرسل أبداً `frequency-usage` ولا `frequency-scan`.
  - `!trap =message=not supported` يظهر رسالة خطأ عربية واضحة ولا يُنتج «طيف نظيف 10/10».
- **الاختبارات المطلوبة:** تحديث `RemoteSpectrumParsersTest.kt` بحالات `5180`, `5805`, `2440`, `Ceee`, `eeeC`, `load`, `streamTrapError`, و`INSUFFICIENT_DATA`.

---

### المرحلة 1 — النواة الرياضية الموحدة للترددات والمجالات التنظيمية (`H1, H2, H3, M3, M4, L1`)
- **الهدف:** بناء مرجع رياضي وتنظيمي واحد نظيف ومختبر لجميع نطاقات Wi-Fi وISP.
- **الملفات المُنشأة / المُعدَّلة:**
  - *(جديد)* `app/src/main/java/com/example/data/wifi/RfMath.kt`
  - *(جديد)* `app/src/main/java/com/example/data/wifi/RegulatoryDomainPolicy.kt` (`@Keep`)
  - *(تعديل)* `app/src/main/java/com/example/data/wifi/WifiModels.kt` (إضافة `BAND_6_GHZ`، `SUPERCHANNEL_2G`، `SUPERCHANNEL_5G`، `centerFreq0Mhz`، `centerFreq1Mhz`، وعروض `5/10/160/320`)
  - *(تعديل)* `app/src/main/java/com/example/data/wifi/WifiFrequencyHelper.kt` (تفويض التحويلات إلى `RfMath`، إصلاح معادلة 6 GHz و`channelToFrequency -> Int?`)
  - *(تعديل)* `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt` (استخراج `country` من `interfaceConfigRow` وتمرير `RegulatoryProfile`)
- **معايير القبول:**
  - تطابق كامل مع جداول IEEE 802.11 Annex E (`5935 -> CH 2`, `5955 -> CH 1`, `6115 -> CH 33`, `7115 -> CH 233`).
  - قبول ترددات `2312`, `4920`, `5920`, `6040 MHz` دون إسقاطها.
  - قراءة `country` من الراوتر أولاً؛ عند الغياب أو المسح المحلي يُطبَّق `FCC_US` مع تحذير DFS؛ وتفعيل `ETSI` يفرض `600s` لقنوات `120, 124, 128`.
- **الاختبارات المطلوبة:** إنشاء `app/src/test/java/com/example/wifi/RfMathAndRegulatoryTest.kt` (`@Config(sdk = [34])`) يغطي 2.4/5/6 GHz وSuperchannel وتحويلات `dBm↔mW` وقواعد `FCC`/`ETSI`/`SUPERCHANNEL`.

---

### المرحلة 2 — إعادة بناء محرك التوصية الفيزيائي وفصل الوحدات (`C5, H4, H7, M1, M2, M8, L5`)
- **الهدف:** استبدال العقوبات الخطية والنقاط الوهمية بنموذج فيزيائي دقيق بوحدة `mW` مع فصل تام بين `dBm` و`%`.
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/data/wifi/ChannelRecommendationEngine.kt`
  - `app/src/main/java/com/example/data/wifi/remote/RemoteSpectrumModels.kt` (إضافة `FrequencyOccupancySample(freqMhz, usagePercent, noiseFloorDbm?)`)
  - `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt` (إيقاف حقن نقاط وصول وهمية من `%` في الحسابات)
  - `app/src/main/java/com/example/data/wifi/remote/OpenWrtUbusSpectrumAdapter.kt` (إزالة `-85 dBm` الافتراضي)
  - `app/src/main/java/com/example/data/wifi/remote/UbiquitiAirOsSpectrumAdapter.kt` (إزالة `-85 dBm` الافتراضي)
- **التغييرات الدقيقة:**
  1. حساب `I_CCI_mW` و`I_ACI_mW` و`N_floor_mW` (لكل تردد على حدة إن توفرت، وإلا الأرضية الحرارية) و`totalNoisePlusInterferenceDbm` و`estimatedCinrDb`.
  2. تصنيف أي تداخل بين نطاقات `40/80/160 MHz` كـ `CCI/OBSS` حقيقي.
  3. استبدال `average()` على قيم `noise-floor` بـ `medianDbm`.
  4. قبول `occupancySamples: List<FrequencyOccupancySample>` مباشرةً في المحرك دون تحويلها إلى `dBm`.
  5. إزالة القيم الافتراضية `-85 dBm` من OpenWrt وUbiquiti (`rssiDbm: Int?` أو تخطي غير المقاس).
- **معايير القبول:**
  - **اختبار الانحدار `C5`:** قناة فيها 3 شبكات بقوة `-92 dBm` تحصل على **تقييم أعلى بكثير** من قناة فيها شبكة واحدة بقوة `-40 dBm`.
  - **اختبار الانحدار `H4`:** شبكة `80 MHz` على القناة `42` تُحتسب `coChannelCount >= 1` للقناة `44` وليس `adjacentChannelCount`.
  - عدم وجود أي `WifiAccessPoint` يحمل `capabilities = "MIKROTIK_FREQ_USAGE"` داخل مدخلات حساب `dBm`.
- **الاختبارات المطلوبة:** تحديث `WifiSpectrumUnitTest.kt` و`RemoteSpectrumParsersTest.kt` لاختبارات `C5` و`H4` و`M1` و`M2` و`M8`.

---

### المرحلة 3 — ترقية طبقة اكتساب البيانات محلياً وعن بُعد وعبر Cloud Relay (`H5, H6, M5, M9, M10, L3, L4`)
- **الهدف:** بيانات حقيقية محدثة بختم زمني دقيق مع احترام قيود Android وأمان Cloud Relay.
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/data/wifi/WifiScannerManager.kt`
  - `app/src/main/java/com/example/data/wifi/ScanState.kt` (إضافة `LocationServicesDisabled` و`Throttled`)
  - `app/src/main/java/com/example/data/wifi/remote/OpenWrtUbusSpectrumAdapter.kt` (فصل `iwinfo.info` الآمن عن `iwinfo.scan`)
  - `app/src/main/java/com/example/data/wifi/remote/UbiquitiAirOsSpectrumAdapter.kt` (فصل `status.cgi`/`mca-status` عن `survey.json.cgi`/`iwlist`)
  - `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` (دعم اختياري خلف `"أوافق"` لـ `scan` و`spectral-scan`/`spectral-history` مع حارس CPU ≤ 80%)
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt`
- **التغييرات الدقيقة:**
  1. **Android:** تفعيل جمع `observeScanState()`، فحص `EXTRA_RESULTS_UPDATED`، حساب العمر الحقيقي من `ScanResult.timestamp`، استخلاص `centerFreq0`/`centerFreq1` و`informationElements` (API 30+: Element ID `11` لـ BSS Load utilization %)، إصلاح `hasRequiredPermissions()` + فحص `LocationManagerCompat.isLocationEnabled`، وعدم خصم حصة المسح المجاني عند الـ throttling.
  2. **MikroTik / Cloud Relay:** تمديد نافذة الالتقاط ديناميكياً عند `transportPath == CLOUD_RELAY_TUNNEL` لتعويض `RTT`، وحارس CPU ≤ 80% قبل `DEEP_DISRUPTIVE`، وإضافة خيارين اختياريين خلف بوابة `"أوافق"`: `scan` (جيران حقيقيون بـ `dBm`) و`spectral-scan`/`spectral-history` (إن دعمته شريحة Atheros 802.11n).
  3. **Cache TTL:** وسم `RemoteSpectrumSessionCache` بعمر البيانات وعدم عرض كاش منتهي بصمت.
  4. **المسافة `M10`:** إزالة تقدير المسافة بـ `0 dBm` أو وسمه بوضوح كـ «نسبي غير معاير».
- **معايير القبول:**
  - رفض `ACCESS_FINE_LOCATION` على API 31 يعيد `ScanState.NoPermission` (وليس `true`).
  - إيقاف خدمة الموقع يعيد `ScanState.LocationServicesDisabled`.
  - عند حدوث throttling في Android 9+ لا تُضاف نقاط مكررة إلى `signalHistory` ولا تُخصم حصة مجانية.
- **الاختبارات المطلوبة:** اختبارات Robolectric (`@Config(sdk = [34])`) لمصفوفة الصلاحيات والموقع، واختبار حساب عمر `ScanResult.timestamp` وتحليل `BSS Load IE`.

---

### المرحلة 4 — صدق ودقة العرض البصري وتجربة المستخدم (`M6, M7, L6 + UX Honesty`)
- **الهدف:** رسم هندسي صادق يعكس التردد الحقيقي بالـ `MHz` والقناع الطيفي، ويفصل بصرياً بين نوع القياس ومصدره.
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumGraph.kt`
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumScreen.kt`
  - `app/src/main/java/com/example/ui/wifi/RemoteSpectrumComponents.kt`
  - `app/src/main/java/com/example/ui/wifi/WifiChannelRatingView.kt`
- **التغييرات الدقيقة:**
  1. تحويل المحور السيني في `WifiSpectrumGraph` إلى مقياس **خطي بوحدة `MHz`** مع فاصل مرئي واضح `"فجوة 180 MHz (5320–5500)"` في نطاق `5 GHz`، ورسم الأشكال حول `centerFreq0Mhz` (و`centerFreq1Mhz` لـ `80+80`).
  2. استبدال منحنيات بيزيه المدببة برسم **القناع الطيفي لـ IEEE 802.11 OFDM** (قمة مسطّحة مع أكتاف `-20/-28 dBr`).
  3. فصل أوضاع العرض الثلاثة بصراحة تامة:
     - **الوضع A:** «خريطة القنوات (Wi-Fi Scan — dBm vs MHz)» — لمسح نقاط الوصول الحقيقية.
     - **الوضع B:** «إشغال الترددات والضوضاء (`%` و`dBm` vs MHz)» — مخطط أعمدة مزدوج المحور لنتائج `frequency-usage` / `frequency-scan`.
     - **الوضع C:** «تحليل الطيف الراديوي الحقيقي (RF PSD / Waterfall)» — يظهر فقط عند توفر قراءات `spectral-scan` فعلية.
  4. شريط تعريف مصدر القياس (Provenance Banner): المصدر (هاتف/MikroTik v6/v7/OpenWrt/airOS)، نوع القياس، البلد التنظيمي وقواعد DFS، مسار النقل (`LAN` / `Cloud Relay`)، عمر البيانات (`منذ X ثانية`)، ومستوى الثقة.
  5. إضافة إعداد اختيار المجال التنظيمي (`AUTO_FROM_ROUTER` / `FCC_US` / `ETSI` / `SUPERCHANNEL`).
  6. إعادة تسمية `"% جودة"` المستنتجة من RSSI إلى `"مؤشر إشارة"` (`L6`).
- **معايير القبول:**
  - لا يظهر عنوان `"RF Spectrum Graph"` أبداً عندما يكون المصدر مسح Wi-Fi أو إشغال تردد.
  - القناة `14` (`2484 MHz`) تظهر على بُعد `12 MHz` عن القناة `13` (`2472 MHz`).
  - إشغال `75%` يظهر كعمود نسبة مئوية وليس منحنى `dBm`.

---

### المرحلة 5 — التطبيق الآمن لخطة القناة والتراجع ومستشار الذكاء الاصطناعي (`H8, M11`)
- **الهدف:** ضمان سلامة تطبيق التغييرات على السيكتور وجودة توصيات Gemini AI.
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` (ترقية `setWirelessFrequency` إلى `applyWirelessChannelPlan`)
  - `app/src/main/java/com/example/data/wifi/ChannelChangeHistoryStore.kt` (حفظ `previousExtensionLayout` و`newExtensionLayout`)
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt` (`buildSanitizedAiRfPrompt` ومنطق التطبيق والتراجع)
- **التغييرات الدقيقة:**
  1. إلغاء `.first()` الاحتياطي في `MikrotikApiClient`؛ في حال عدم تطابق `interfaceName` أو عدم توافق النطاق يُرجَع خطأ صريح دون لمس أي واجهة.
  2. إرسال التردد + العرض + الامتداد معاً (`=frequency=` + `=channel-width=` في legacy، و`=channel.frequency=` + `=channel.width=` في v7) مع معاينة قبل التطبيق وتوضيح `DFS CAC` (`60s` أو `600s` وفق البلد).
  3. تحديث `ChannelChangeRecord` لاستعادة التردد والعرض والامتداد بالكامل عند التراجع (`Rollback`).
  4. تحديث `buildSanitizedAiRfPrompt` لإرسال المقاييس الفيزيائية الجديدة فقط مع الحفاظ على `RemoteSecretSanitizer`، ومنع استدعاء المستشار عند `readiness != READY_FULL_SCAN` مع عرض سبب واضح للمستخدم.
- **معايير القبول:**
  - عدم إمكانية تطبيق قناة `5 GHz` على واجهة `2.4 GHz` أو على واجهة غير مطابقة بالاسم.
  - التراجع يعيد التردد والعرض وتخطيط الامتداد كما كانت تماماً.
  - مستشار Gemini لا يستقبل أي IP أو كلمة مرور أو نقاط وصول وهمية أو تقييم 10/10 لبيانات فارغة.

---

### المرحلة 6 — التحقق الشامل والانحدار (Verification & Regression Suite)
- **الملفات المُستهدفة:**
  - `app/src/test/java/com/example/wifi/RfMathAndRegulatoryTest.kt` *(جديد، `@Config(sdk = [34])`)*
  - `app/src/test/java/com/example/wifi/RemoteSpectrumParsersTest.kt` *(توسيع بعيّنات حقيقية من ROS v6.49 وv7.12 `wifiwave2` وv7.16 `wifi`)*
  - `app/src/test/java/com/example/WifiSpectrumUnitTest.kt` *(توسيع باختبارات `C5`, `H4`, `M1`, `M2`, `M5`, `H6`)*
  - تشغيل كافة الاختبارات الحالية لضمان عدم كسر أي ميزة أمان أو عزل: `PrivateIpGuardAndSecurityTest`, `RemoteSpectrumRbacAndIsolationTest`, `SpectrumUpgradeAndRollbackTest`, `DeviceSyncAndReactiveSpectrumTest`.
- **أمر التحقق النهائي:**
  ```powershell
  gradle :app:testDebugUnitTest
  ```
- **التحقق الميداني بعد الإصدار:**
  1. اختبار على **RouterOS v6.48.x / v6.49.x** في الوضع الآمن (`SAFE_PASSIVE`) والتأكد من صفر انقطاع للمشتركين.
  2. اختبار على نفس الراوتر في الوضع العميق (`DEEP_DISRUPTIVE`) بعد كتابة **`أوافق`** والتأكد من إرجاع `/cancel` نظيفاً وعدم تعليق أمر `frequency-usage`.
  3. مقارنة التوصية الناتجة مع نتائج `frequency-usage` وتطبيق مرجعي (مثل WiFi Analyzer أو airView) على موقع فعلي.

---

## 7. ملخص سريع للتحقق من عدم المساس بباقي المشروع

عند انتهاء جميع المراحل، يجب أن يُظهر `git diff --stat` تعديلات **حصراً** داخل المسارات التالية (دون لمس أي ملف محاسبة أو Room أو `firestore.rules` أو App Check أو Gradle):
- `app/src/main/java/com/example/data/wifi/**`
- `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` *(مقاطع اللاسلكي والطيف فقط)*
- `app/src/main/java/com/example/ui/wifi/**`
- `app/src/test/java/com/example/wifi/**` و`app/src/test/java/com/example/WifiSpectrumUnitTest.kt`

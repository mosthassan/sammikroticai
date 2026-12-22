# الخطة الهندسية الموحدة الشاملة: إصلاح مصداقية توصيات الطيف ومنع التأرجح + نظام حارس التشويش والتنبيهات الاستباقي (`CHANNEL_NETWORK_OUTAGES`)

**المشروع:** SamMikrotik (Android Kotlin/Compose + Go 1.22 `cloud-relay`)  
**نوع المستند:** مواصفة هندسية موحدة ومكتفية ذاتياً (Self-Contained Master Engineering Spec) جاهزة للتسليم المباشر إلى وكيل Google AI Studio  
**الحالة:** تدقيق عميق للكود المحدث (Read-Only) — لم يُعدَّل أي ملف برمجي بعد  
**تاريخ الإعداد:** 2026-12-22

> **تعليمات حاسمة للوكيل المنفّذ (Instructions for Google AI Studio Agent):**  
> يدمج هذا المستند في خطة واحدة متماسكة كلاً من:
> 1. **الإصلاح الجذري لمصداقية تحليل الطيف عن بُعد ومحلياً** — القضاء التام على ظاهرة تأرجح التوصيات (`CH 1 ⇄ CH 11`)، وإصلاح إحضار وعدّ الشبكات المشتركة في نفس التردد (`Co-Channel`) مقابل المتداخلة جزئياً (`Adjacent`)، واستثناء إشارة الجهاز نفسه وترافيك مشتركيه، وإضافة قفل الاستقرار (`Switching Hysteresis`).
> 2. **نظام الحارس الذكي الاستباقي لكشف التشويش وتدهور الروابط والتنبيهات** عبر قناة `NotificationChannels.CHANNEL_NETWORK_OUTAGES` — يعمل **محلياً للجميع** بدون تكلفة خادم، و**سحابياً 24/7 عبر `cloud-relay`** لمشتركي `Pro Max` مع تحقق تلقائي بعد تغيير القناة.
>
> نفّذ المراحل بالتسلسل (`Phase 1` حتى `Phase 6`)، والتزم التزاماً مطلقاً بالقيود الصارمة في القسم 2، وشغّل اختبارات الوحدة بعد كل مرحلة عبر `gradle :app:testDebugUnitTest`.

---

## 1. الملخص التنفيذي والتشخيص الجذري لفقدان المصداقية الحالي

### 1.1 الظاهرة الميدانية المرصودة
عند فحص جهاز يعمل على **القناة `1`**، يقترح التطبيق الانتقال إلى **القناة `11`** باعتبارها أفضل. وبعد تنفيذ التغيير والانتقال فعلياً إلى **`11`** ثم إعادة الفحص مباشرةً، ينقلب القرار ويقترح العودة إلى **القناة `1`**! كما لا تظهر الشبكات المجاورة الموجودة على نفس التردد بشكل صحيح في الفحص عن بُعد.

### 1.2 الأسباب الجذرية الستة المؤكدة من الكود الحالي (بأرقام الأسطر)

| الرمز | الملف وأرقام الأسطر في الكود الحالي | ما يفعله الكود خطأً الآن | كيف يصنع تأرجح `1 ⇄ 11` ويفسد المصداقية |
|---|---|---|---|
| **`CRED-1`** | `ChannelRecommendationEngine.kt` الأسطر `464–472` و`548–564` | عندما يتوفر `noiseFloorDbm` للقناة الحالية فقط (وهو السلوك الدائم في Ubiquiti `status.cgi` وOpenWrt `iwinfo.info`، وعند غياب `nf` لكل تردد)، يطبق الكود الضوضاء الحقيقية (مثلاً `-82 dBm`) ونسبة الإشغال `currentChannelUtilPercent` **على القناة الحالية فقط (`currentChannel == channel`)**، بينما يمنح بقية القنوات **الضوضاء الحرارية النظرية المثالية `-95 dBm` (`0%` ضوضاء و`0%` إشغال)**! | على القناة `1`: تُعاقَب بـ `+13 dB` فوق `-95 dBm` (`≈ 22%` ازدحام إضافي) بينما تحصل `11` على `0%` فتفوز `11`. فور الانتقال إلى `11` تنتقل معها قراءة `-82 dBm` وتعود `1` إلى `-95 dBm` النظرية، فيوصي بالعودة إلى `1` إلى ما لا نهاية! |
| **`CRED-2`** | `ChannelRecommendationEngine.kt` الأسطر `30–46`، و`WifiSpectrumViewModel.kt` الأسطر `766–777`, `904–915`, `1165–1175` | **حُذف معامل `excludedBssid`** أثناء التحديث الأخير! لا يُستثنى `currentConnection.bssid` محلياً، ولا `macAddress` الخاص بالسيكتور أو واجهاته الافتراضية (`Virtual APs`) عن بُعد، ولا يُخصم إشغال المشتركين المتصلين بالسيكتور نفسه في `frequency-usage`. | إشارة جهازك القوية (`-40 dBm`) أو ترافيك مشتركيك المتصلين بك (`25%`) يُحتسب كـ «تداخل عدو» على القناة `1`. وعندما تغيّر تردد جهازك إلى `11`، تنتقل إشارة جهازك ومشتركوك معك إلى `11`، فتبدو `1` فارغة فجأة! |
| **`CRED-3`** | `RfMath.kt` الأسطر `209–215`، و`ChannelRecommendationEngine.kt` الأسطر `497–514` | الدالة `hasPassbandOverlap` تعتبر أي تقاطع طيفي `> 0.5 MHz` تداخلاً مشتركاً كاملاً (`CCI`) بوزن شبه كامل (`obssWeight = 0.85`) وتزيد عداد `coChannelCount`. في نطاق `2.4 GHz` (عرض `20 MHz` والفاصل `5 MHz`) تتقاطع القناة `1` مع القنوات `2` و`3` و**حتى `4`** (`5 MHz` تقاطع حافة). | شبكات موجودة فعلياً على **القناة `4`** تُحتسب داخل `coChannelCount` («شبكات على نفس القناة 1») وبنفس وزن الشبكة على القناة `2` (`0.85`)! هذا يزيّف عداد الشبكات على نفس التردد ويشوّه المفاضلة بين `1` و`6` و`11`. |
| **`CRED-4`** | `WifiSpectrumViewModel.kt` السطر `142` (`includeNeighborScan = false`)، و`MikrotikApiClient.kt` الأسطر `2533–2541`, `2690–2704` | 1) مسح الجيران `/interface/wireless/scan` معطّل افتراضياً في المسح العميق، فتكون `accessPoints` فارغة (`coChannelCount = 0` دائماً!).<br>2) نافذة `frequency-usage` مدتها `3.5s` فقط، فلا تكفي لمرور الراوتر على كل الترددات؛ وأي قناة في آخر القائمة (مثل `11` أو قنوات `5 GHz` العليا) لم تلحق عينة قياس تحصل تلقائياً على `-95 dBm` و`0%` إشغال (`L465–470`)! | تظهر القنوات خالية من الشبكات المجاورة رغم ازدحامها، وتفوز القنوات التي لم يلحق المؤقت مسحها بلقب «أنظف قناة» زوراً! |
| **`CRED-5`** | `ChannelRecommendationEngine.kt` الأسطر `248–251` و`377–384` | يختار المحرك القناة الفائزة بـ `minByOrNull` **بلا أي هامش استقرار (`Zero Switching Hysteresis`)** ولا يملك قرار «ابقَ على قناتك الحالية». | مجرد تذبذب طبيعي في الجو بـ `1%` أو `1 dB` بين فحصين متتاليين يجعل المحرك يأمر الفني بإعادة تشغيل راديو السيكتور وفصل المشتركين بلا أي جدوى حقيقية. |
| **`CRED-6`** | `WifiChannelRatingView.kt` الأسطر `145–148`، و`WifiSpectrumScreen.kt` السطر `726` | يعرض `CurrentConnectionBanner` (بيانات واي فاي الهاتف المحلي!) أعلى بطاقة تقييم القنوات حتى عندما يكون المستخدم في وضع **الفحص عن بُعد (`REMOTE_DEVICE`)**. | يرى الفني قناة هاتفه المحلي (مثلاً `CH 161`) فوق تقييم سيكتور `2.4 GHz` بعيد، مما يسبب التباساً وفقدان ثقة في دقة القراءة. |

---

## 2. القيود المعمارية والأمنية الصارمة (Non-Negotiable Guardrails)

وفقاً لقواعد `AGENTS.md` في المستودع، يُحظر تجاوز أي قيد من القيود التالية:

1. **صفر مساس بالمحاسبة أو Room أو قواعد Firestore أو App Check:**
   - **ممنوع منعاً باتاً** تعديل أي كود محاسبي (`LedgerWriter`, `PostingRules`, `LedgerInvariants`, الخزائن، السندات، القيود، التقارير).
   - **ممنوع منعاً باتاً** تعديل `AppDatabase.kt` أو مخططات `app/schemas/**` أو الهجرات `1..6` أو محفزات SQLite الستة.
   - **ممنوع** تعديل `firestore.rules` أو إضعاف `AppCheck` / `PlayIntegrity` أو `PrivateIpGuard` أو `RemoteSecretSanitizer`.
2. **صفر مكتبات خارجية جديدة:**
   - ممنوع إضافة أي تبعية في `app/build.gradle.kts` أو في `cloud-relay/go.mod` (المكتبة القياسية لـ Go 1.22 فقط).
3. **قواعد البناء والاختبار وR8:**
   - كل كلاس DTO/JSON/State/Enum جديد يُحفظ أو يُمرر عبر الحدود يُوسم بـ `@Keep` (`androidx.annotation.Keep`).
   - كل اختبار Robolectric جديد يُوسم حصراً بـ `@Config(sdk = [34])` (يُمنع `sdk = [36]`).
   - تشغيل اختبارات الأندرويد عبر: `gradle :app:testDebugUnitTest` (استخدم `gradle` وليس `./gradlew` في بيئة البناء السحابية).
   - تشغيل اختبارات الخادم عبر: `cd cloud-relay && go test -v ./...`.
4. **سياسة صفر كلمات مرور إدارة على الـ VPS:**
   - لا تُرسل ولا تُخزَّن كلمة مرور المدير (`admin` بصلاحية `write/full`) للراوتر على خادم `cloud-relay` إطلاقاً. حساب المراقبة الاختياري للمستوى الثاني يجب أن يكون للقراءة فقط (`policy=read,api,test`) ومقيداً بـ `address=100.96.0.1/32` ومشفراً بـ `AES-256-GCM`.
5. **عزل المستأجرين (`TenantIsolationManager`):**
   - أي ملف JSON محلي جديد (`rf_link_baselines.json`) أو ملف `SharedPreferences` جديد (`sammikrotik_rf_watchdog_prefs`) يجب تسجيله في `TenantIsolationManager.kt` لمسحه ذرياً عند تسجيل الخروج أو تبديل الحساب.

---

## 3. المواصفة التفصيلية للجزء الأول: إصلاح مصداقية الطيف ومنع التأرجح

### 3.1 توحيد مرجع الضوضاء العادل عبر النطاق (`CRED-1` Fix)
في `ChannelRecommendationEngine.kt` داخل `computePhysicalChannelScore`:
- احسب قبل تقييم القنوات قيمة **`ambientBandFloorDbm: Double`**:
  1. إذا توفرت عيّنات `occupancyByFreq` تحتوي على `noiseFloorDbm` لثلاثة ترددات أو أكثر، استخدم لكل قناة `freqSample.noiseFloorDbm` الخاص بها، وللقنوات التي لم تُقَس ضوضاؤها استخدم **وسيط الضوضاء المقاس عبر النطاق (`RfMath.medianDbm`)** وليس `-95 dBm` النظرية.
  2. إذا لم تتوفر سوى قراءة ضوضاء القناة الحالية (`currentChannelNoiseFloorDbm` كما في Ubiquiti `status.cgi` وOpenWrt `iwinfo.info`)، اعتمد `ambientBandFloorDbm = currentChannelNoiseFloorDbm.toDouble().coerceIn(-96.0, -78.0)` **كخط أساس متساوٍ لجميع القنوات في النطاق** عند المفاضلة النسبية! (أما إذا كانت `currentChannelNoiseFloorDbm > -78 dBm`، فما زاد عن `-82 dBm` فقط يُسجَّل كضوضاء غير-Wi-Fi مؤكدة على القناة الحالية).
  3. **حظر العقوبة المنفردة للإشغال:** لا تدمج `currentChannelUtilPercent` في `finalCongestion` للقناة الحالية **إلا إذا** توفرت قراءات إشغال (`occupancyByFreq` أو `bssLoadUtilizationPercent`) لبقية القنوات المقارنة؛ وإلا اعرضها كمعلومة تشخيصية في البطاقة دون إفساد عدالة المقارنة مع القنوات غير المقاس إشغالها!

### 3.2 استعادة وتوسيع استثناء الإشارات الصديقة وترافيك المشتركين (`CRED-2` Fix)
1. أضف إلى `ChannelRecommendationEngine.evaluateBand`:
   ```kotlin
   excludedBssids: Set<String> = emptySet(),
   excludedSsidsOnCurrentChannel: Set<String> = emptySet(),
   ownConnectedClientsCount: Int = 0
   ```
2. تطبيع عناوين MAC/BSSID بصيغة موحدة (`XX:XX:XX:XX:XX:XX` بأحرف كبيرة، مع مطابقة أول 5 بايتات `OUI + NIC prefix` على نفس القناة لاستبعاد الـ Virtual APs المشتقة على نفس الراديو عندما تشترك في نفس التردد الأساسي!).
3. **من أين تُجمع `excludedBssids` في `WifiSpectrumViewModel.kt`؟**
   - **الوضع المحلي (`LOCAL_PHONE`):** `setOfNotNull(currentConn.bssid.takeIf { it.isNotBlank() })`.
   - **الوضع البعيد (`REMOTE_DEVICE`):**
     - `selectedTarget.macAddress` + `selectedTarget.sourceDevice?.macAddress`
     - جميع عناوين `mac-address` المستخرجة من `queryAllWirelessInterfaces` في `MikrotikApiClient` (أضف حقل `ownInterfaceMacs: Set<String>` في `RawMikrotikSpectrumPayload` وفي محوّلَي OpenWrt/Ubiquiti من `status.cgi` / `iwinfo.info`).
4. **تعويض ترافيك المشتركين الشرعي في `frequency-usage` (`Own-BSS Airtime Discount`):**
   - في `MikrotikApiClient.fetchWirelessSpectrumTelemetry`، اقرأ `tx-byte,rx-byte` أو عدد المتصلين `connectedStationCount` على القناة الحالية قبل المسح العميق.
   - في `computePhysicalChannelScore`، إذا كان `channel == currentChannel && ownConnectedClientsCount > 0 && freqSample != null`:
     - لا يجوز اعتبار إشغال مشتركيك المتصلين بك تشويشاً خارجياً يدفعك للهروب من قناتك! اطرح هامش إشغال المشتركين المقدر `(ownConnectedClientsCount * 2.5).coerceAtMost(25.0)` من `freqSample.usagePercent` عند المقارنة مع القنوات الفارغة من مشتركيك، مع توضيح ذلك نصياً في `rationale`.

### 3.3 فصل `Co-Channel (CCI)` عن `Partial-Overlap Adjacent (ACI)` في `2.4 GHz` (`CRED-3` Fix)
في `ChannelRecommendationEngine.kt` (`L496–540`):
- **شرط التداخل المشترك الحقيقي (`isTrueCoChannel`):**
  - في `2.4 GHz` (`BAND_2_4_GHZ` / `SUPERCHANNEL_2G`): يعتبر AP على **نفس القناة (`coChannelCount++`)** **فقط إذا كان** `abs(ap.frequencyMhz - primaryFreqMhz) <= 2` (أي نفس القناة تماماً)!
  - أما إذا كان `abs(ap.frequencyMhz - primaryFreqMhz) in 3..22` (مثل القنوات `2, 3, 4` بالنسبة للقناة `1`، أو `4, 5, 7, 8` بالنسبة للقناة `6`): **يُمنع منعاً باتاً** وضعه في `coChannelCount`؛ بل يذهب حصراً إلى مسار **`adjacentChannelCount` (`Partial-Overlap ACI`)** ويُحسب اقتران قدرته الفعلي بتكامل القناع الطيفي `RfMath.computeSpectralMaskCouplingFactor` (حيث يعطي تلقائياً `~68%` عند فرق قناة واحدة `5 MHz`، و`~36%` عند فرق قناتين `10 MHz`، و`~11%` عند فرق 3 قنوات `15 MHz`، وأقل من `1%` عند فرق 4 قنوات `20 MHz` مثل `1` و`6`!) مع معامل تصادم `1.35x` لغياب تنسيق `CSMA/CA` بين القنوات المتزحزحة!
  - في `5 GHz` و`6 GHz`: يبقى تقاطع أي قناة فرعية `20 MHz` ضمن كتل الربط `40/80/160 MHz` مصنفاً كـ `CCI / OBSS` (`obssWeight = 1.0` للأساسية و`0.85` للفرعية).

### 3.4 المسح المزدوج المتكامل عن بُعد وحارس القنوات غير الممسوحة (`CRED-4` Fix)
1. في `WifiSpectrumUiState` (`WifiSpectrumViewModel.kt:142`): اجعل **`val includeNeighborScan: Boolean = true`** افتراضياً عند فتح حوار المسح العميق (`DEEP_DISRUPTIVE`) حتى يجلب الميكروتك دائماً **كلاً من**:
   - الشبكات المجاورة الحقيقية على كل قناة (`SSID`, `BSSID`, `RSSI dBm`, `Width`) عبر `scan`.
   - وإشغال الترددات والضوضاء (`usage/load %` + `noise-floor`) عبر `frequency-usage` / `frequency-scan`.
2. **ضبط زمن نافذة المسح ليكفي جميع القنوات بعدالة (`MikrotikApiClient.kt:2533–2705`):**
   - `frequency-usage` / `frequency-scan`: **`5_000L` ميلي ثانية** لنطاق `2.4 GHz`، و**`6_500L` ميلي ثانية** لنطاق `5 GHz` (تُزاد `+1_500L` تلقائياً عند `isCloudRelay == true`).
   - `scan` لجلب الجيران: **`3_000L` ميلي ثانية** (`4_000L` عبر السحابة).
   - تحديث النص التوضيحي في حوار التأكيد `"أوافق"` ليذكر المدة الفعلية بصدق (`~5–8 ثوانٍ`).
3. **حارس القنوات غير الممسوحة (`Unsampled-Channel Disqualification Guard`):**
   - في `ChannelRecommendationEngine`: إذا كانت خريطة `occupancyByFreq` غير فارغة (أي جرى مسح ترددي)، فأي قناة مرشحة لا تملك عيّنة في `occupancyByFreq` (`freqSample == null`) تُوسم بـ `isUnsampled = true` و**تُستبعد من الفوز بـ `bestChannelRecommendation`** حتى لا تفوز قناة لم يصل إليها المؤقت باعتبارها `0%` ازدحام!

### 3.5 قفل الاستقرار ومنع التأرجح (`Switching Hysteresis & STAY_ON_CURRENT` — `CRED-5` Fix)
أضف إلى `WifiModels.kt`:
```kotlin
@Keep
enum class RecommendationAction(val labelAr: String) {
    STAY_ON_CURRENT("البقاء على القناة الحالية (مستقرة)"),
    SWITCH_RECOMMENDED("يُنصح بالانتقال إلى قناة أنظف"),
    INSUFFICIENT_DATA("بيانات غير كافية للتوصية")
}
```
وأضف الحقول التالية إلى `ChannelRecommendation`:
```kotlin
val action: RecommendationAction = RecommendationAction.SWITCH_RECOMMENDED,
val currentChannelScore: ChannelScore? = null,
val improvementPercent: Int = 0,
val improvementDb: Double = 0.0
```

**قاعدة القرار الهندسية الملزمة (تُطبَّق في `2.4 GHz` و`5/6 GHz`):**
عندما تكون `currentChannel` معروفة وموجودة ضمن `rawScores`:
1. استخرج `currentScore` وأفضل قناة بديلة `bestAlternative` (`channel != currentChannel` وغير `isUnsampled`).
2. احسب فرق التحسن:
   - `congestionGain = currentScore.congestionPercent - bestAlternative.congestionPercent`
   - `sinrGainDb = (currentScore.noisePlusInterferenceDbm ?: -95.0) - (bestAlternative.noisePlusInterferenceDbm ?: -95.0)`
3. يكون القرار **`RecommendationAction.STAY_ON_CURRENT`** (وتكون `recommendedChannel = currentChannel`) في أيٍّ من الحالتين:
   - **الحالة أ (القناة الحالية نظيفة أصلاً):** `currentScore.congestionPercent <= 22 && currentScore.starRating >= 8` (لا يُعقل فصل المشتركين لتغيير قناة تقييمها 8 أو 9 أو 10 نجوم!).
   - **الحالة ب (هامش التفوق ضئيل يدخل في نطاق التذبذب الطبيعي):** `congestionGain < 15 && sinrGainDb < 5.5` (أي أن البديل لا يتفوق بـ 15 نقطة ازدحام على الأقل ولا بـ `5.5 dB` في `I+N`).
4. في الواجهة (`RemoteSpectrumComponents.kt:278–326` و`WifiChannelRatingView.kt`):
   - عندما يكون `recommendation.action == RecommendationAction.STAY_ON_CURRENT`:
     - يُعرض في خانة التوصية شارة خضراء: **«ابقَ على CH X (مستقرة ✓)»**.
     - يُخفى زر «تطبيق الأفضل» التلقائي من البطاقة العلوية (مع إبقاء إمكانية اختيار أي قناة أخرى يدوياً من القائمة إذا أراد المهندس التغيير عمداً).
   - إخفاء `CurrentConnectionBanner` الخاص بالهاتف في `WifiChannelRatingView` عندما يكون `isRemoteMode == true` (`CRED-6`).

---

## 4. المواصفة التفصيلية للجزء الثاني: حارس التشويش والتنبيهات الاستباقي (`CHANNEL_NETWORK_OUTAGES`)

### 4.1 الوضع المزدوج (يعمل للجميع محلياً + 24/7 سحابياً لمشتركي `Pro Max`)
- **الوضع المحلي (`LOCAL_LAN` — لجميع الباقات، صفر تكلفة خادم):** يعمل داخل نفس دورة `DeviceOutageScheduler` (`1–2 دقيقة` أثناء فتح التطبيق، و`15 دقيقة` عبر `WorkManager` بالخلفية عند اتصال الهاتف بواي فاي الشبكة) على الأجهزة المتصلة (`ONLINE`) فقط، باستخدام أوامر قراءة سلبية آمنة **لا تفصل أي مشترك إطلاقاً**.
- **الوضع السحابي (`CLOUD_RELAY_24_7` — لمشتركي الباقة الشاملة `Pro Max`):** يعمل من خادم `cloud-relay` (`Go 1.22`) كل `3 دقائق` موزعة (`Jittered`) عندما يكون التطبيق مغلقاً أو المالك خارج الشبكة، ويرسل الإشعار عبر **FCM HTTP v1** + كتابة في `users/{uid}/notifications`.

### 4.2 التكامل الدقيق مع `NotificationChannels.CHANNEL_NETWORK_OUTAGES` والرابط العميق
1. في `app/src/main/java/com/example/data/notifications/AppNotification.kt`:
   - إضافة ثابتين في `NotificationChannels`:
     ```kotlin
     const val EXTRA_REFERENCE_ID = "extra_reference_id"
     const val DEEP_LINK_SPECTRUM_DEVICE = "spectrum_device"
     ```
   - تحديث وصف قناة `CHANNEL_NETWORK_OUTAGES` في `LocalNotificationDispatcher.kt:55–62` إلى: `"انقطاع وتشويش أجهزة الشبكة"`.
   - إضافة نوعَين جديدين في `enum class NotificationType`:
     ```kotlin
     DEVICE_RF_DEGRADATION(
         channelId = NotificationChannels.CHANNEL_NETWORK_OUTAGES,
         labelAr = "تشويش وتدهور رابط لاسلكي",
         defaultDeepLink = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE
     ),
     DEVICE_RF_RECOVERED(
         channelId = NotificationChannels.CHANNEL_NETWORK_OUTAGES,
         labelAr = "استقرار رابط لاسلكي",
         defaultDeepLink = NotificationChannels.DEEP_LINK_SPECTRUM_DEVICE
     )
     ```
2. في `LocalNotificationDispatcher.kt:80–86`: تمرير `putExtra(NotificationChannels.EXTRA_REFERENCE_ID, notification.referenceId)` في الـ `Intent`.
3. في `MainActivity.kt` (`L213–221` و`L368–414`):
   - قراءة `pendingDeepLinkReferenceId` من الـ `Intent` وعند النقر داخل `NotificationCenterScreen`.
   - عند استقبال `DEEP_LINK_SPECTRUM_DEVICE`: الانتقال إلى تبويب الميكروتك ← تبويب «الطيف والحماية» واستدعاء `wifiSpectrumViewModel.focusRemoteTargetByIdOrIp(referenceId)` لتحديد الجهاز المتأثر في وضع الفحص عن بُعد فوراً.

### 4.3 عيّنة القياس السلبية، خط الأساس التكيفي، ومصنّف السبب الجذري

#### أ) عيّنة القراءة السلبية الآمنة (`SafeLinkTelemetrySample` — صفر انقطاع)
- **MikroTik:** جلسة واحدة تقرأ `monitor =once=` (`noise-floor`, `overall-tx-ccq`, `channel`) + `registration-table/print` (`signal-strength`, `tx-ccq`, ونسبة إعادة الإرسال الحقيقية من `(hw-frames - frames) / hw-frames * 100`) + `ping count=4` (`rttAvgMs`, `rttJitterMs`, `packetLossPercent`).
- **Ubiquiti:** `status.cgi` / `mca-status` (`noisef`, `ccq`, `airmax.quality`, `airmax.capacity`, `count`) + `ping count=4`.
- **OpenWrt:** `iwinfo.info` (`noise`, `quality`) + `assoclist` (`signal`, `tx_retries`) + `ping count=4`.
- **يُمنع منعاً باتاً** استدعاء أي أمر مسح (`scan`, `frequency-usage`, `frequency-scan`, `spectral-scan`, `survey.json.cgi`) في الحارس!

#### ب) خط الأساس التكيفي لكل جهاز (`PerDeviceRollingBaseline` في `rf_link_baselines.json`)
- متوسط أسي موزون (`EWMA`, $\alpha = 0.08$) بعد `6` عيّنات تعلّم أولية.
- **حارس منع التسمم (`Baseline Freeze Guard`):** يتوقف تحديث خط الأساس تماماً أثناء كون `healthScore < 75` حتى لا يعتاد النظام على التشويش تدريجياً.
- **مصفوفة الأنماط الساعية (`24-Hour Pattern`):** تسجل تكرار التدهور لكل ساعة من اليوم `0..23` لإرفاق تنبيه ذكي عند رصد تشويش دوري (مثل ساعات الذروة المسائية).

#### ج) الحراس الإلزامية ومعادلة `LinkHealthScore (0..100)` وآلة الحالة
1. **الحراس الأربعة لمنع الإنذارات الكاذبة:**
   - فشل الوصول للراوتر الرئيسي أو `routerCpuLoad > 85%` ← تعليق الدورة بالكامل.
   - `packetLossPercent == 100%` ← الجهاز منقطع كلياً؛ يترك الأمر لـ `DeviceOutageWatchdog` دون إشعار مزدوج.
   - **السيكتور الخامل (`connectedClientsCount == 0`):** يُتجاهل `CCQ` تماماً ولا يُطلق إنذار إلا إذا قفزت الضوضاء وحدها بـ `>= +10 dB` ووصلت `>= -75 dBm`.
2. **حساب الدرجة (`0..100`):**
   - `noisePenalty (0..40)`: زيادة الضوضاء فوق خط أساس الجهاز ($\Delta \text{NF} > +4\text{ dB} \implies 3.5 \text{ pts/dB}$ + `+12` إذا تجاوزت `-75 dBm`).
   - `qualityPenalty (0..35)`: هبوط `CCQ` تحت `min(80, CCQ_base - 12)` + ارتفاع `hwRetries > 20%`.
   - `transportPenalty (0..30)`: قفزة `rttAvgMs` أو `rttJitterMs > 30ms` أو فقد جزئي `10..95%`.
   - `LinkHealthScore = (100 - noisePenalty - qualityPenalty - transportPenalty).coerceIn(0, 100)`.
3. **آلة منع التذبذب (`Debounce & Hysteresis`):**
   - تأكيد التنبيه (`DEGRADED_ACTIVE`): **3 فحوصات متتالية** بدرجة `< 60` (أو فحصان بدرجة حرجة `< 40`).
   - تأكيد التعافي (`HEALTHY`): **فحصان متتاليان** بدرجة **`>= 75`** (فجوة `+15` نقطة لمنع تكرار الإشعارات).
   - **اتساق القرار مع محرك الطيف:** إذا كانت درجة صحة القناة الحالية في الحارس `>= 75`، فإن محرك التوصية (`CRED-5`) سيوصي حتماً بـ `STAY_ON_CURRENT` ولن يناقض الحارس أبداً!

#### د) مصنّف السبب الجذري الحتمي (`DegradationRootCause`)
- **`RF_INTERFERENCE` (تشويش لاسلكي على التردد):** ارتفاع الضوضاء ($\Delta \text{NF} \ge +7\text{ dB}$ أو $\ge -76\text{ dBm}$) + تدهور `CCQ <= 72%` أو `hwRetries >= 22%` مع إشارة مشتركين مقبولة (`>= -73 dBm`).
- **`WEAK_SIGNAL_OR_ALIGNMENT` (ضعف إشارة / انحراف طبق):** ضوضاء نظيفة ($\Delta \text{NF} \le +3\text{ dB}$) + إشارة منخفضة (`<= -78 dBm`) + `CCQ <= 70%`.
- **`CAPACITY_CONGESTION` (تشبع سعة المشتركين):** ضوضاء نظيفة + إشارة جيدة + استنزاف سعة `airmax.capacity <= 25%` أو قفزة `RTT >= 60 ms` تحت ضغط المتصلين.
- **`LINK_LATENCY_JITTER_SPIKE` (اختناق استجابة TCP/Ping):** عند غياب مقاييس الراديو مع قفزة `RTT` و`Jitter >= 45 ms`.
- **`UNDETERMINED_DEGRADATION`:** عند عدم كفاية الأدلة للجزم (شفافية كاملة بلا تخمين).

**صيغة الإشعار الاحترافي المرسل على `CHANNEL_NETWORK_OUTAGES`:**
> **العنوان:** `تشويش لاسلكي مرتفع: PowerBeam M5 البرج الشرقي`  
> **النص:** `الجهاز (10.0.0.101 • CH 36) يعاني من ارتفاع الضوضاء إلى -72 dBm (المعتاد -90 dBm) وهبوط جودة البث CCQ إلى 58% • المشتركون المتأثرون: 21 • اضغط لفحص الترددات واقتراح بديل.`

### 4.4 المتحقق التلقائي بعد تغيير القناة (`PostChannelChangeVerifier`)
عند تطبيق قناة جديدة من `WifiSpectrumViewModel.applyChannelToSector`:
1. يحفظ النظام لقطة `BeforeSnapshot` (`noiseFloorDbm`, `txCcqPercent`, `rttAvgMs`, `healthScore`).
2. يجدول فحصَي قراءة سلبية تلقائيين بعد **`90 ثانية`** و**`5 دقائق`**.
3. إذا تحسنت الدرجة بـ `>= +12` نقطة يعرض تأكيد نجاح التحسين بالأرقام؛ وإذا هبطت أو بقيت سيئة (`< 55`) يعرض إشعاراً على `CHANNEL_NETWORK_OUTAGES` وبطاقة تحذير مع زر **«تراجع فوري للقناة السابقة»** مربوطاً بـ `ChannelChangeHistoryStore`.

### 4.5 المراقبة السحابية 24/7 في خادم `cloud-relay` (`Go 1.22` لمشتركي `Pro Max`)
- توسعة نطاق OAuth2 في `cloud-relay/internal/auth/firebase.go:30` ليشمل `https://www.googleapis.com/auth/firebase.messaging` إلى جانب `datastore`.
- إضافة عميل `FCM HTTP v1` نقي بالمكتبة القياسية لـ Go (`internal/fcm/sender.go`) يرسل الإشعار إلى توكنات `users/{uid}/fcmTokens` ويكتب الوثيقة في `users/{uid}/notifications/{notifId}` مع `channelId = "network_outages"` و`deepLinkTarget = "spectrum_device"` و`referenceId = deviceId`.
- **منع التضارب:** يتخطى الخادم فحص أي راوتر مفتوح عليه نفق WebSocket نشط حالياً من هاتف المالك.
- **مستويان أمنيان:**
  - *المستوى 1 (تلقائي بلا كلمات مرور راوتر):* قياس 4 عينات `TCP Connect RTT & Jitter` عبر `tunnel.DialTarget` (`SOCKS5` لـ v7 / `SOCKS4` لـ v6).
  - *المستوى 2 (اختياري بموافقة المالك لقراءة `Noise Floor` و`CCQ` 24/7):* ينشئ التطبيق مستخدماً مقيداً للقراءة فقط على الميكروتك (`sam-watchdog-ro` بصلاحية `read,api,test` وعنوان `100.96.0.1/32` فقط) ويرسله مشفراً إلى `POST /v1/watchdog/configure` ليُحفظ على الخادم بتشفير `AES-256-GCM` (`WATCHDOG_MASTER_KEY_BASE64`) مع التحقق من استحقاق `Pro Max` عبر `entitlement.Checker`.

---

## 5. خطة التنفيذ المرحلية المرتبة (Phases 1 → 6)

### المرحلة 1 — إصلاح رياضيات المحرك ومنع تأرجح القنوات (`CRED-1, CRED-2, CRED-3, CRED-5`)
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/data/wifi/WifiModels.kt` (إضافة `RecommendationAction`، وحقول `action`, `currentChannelScore`, `improvementPercent`, `improvementDb`, `isUnsampled` مع `@Keep`).
  - `app/src/main/java/com/example/data/wifi/ChannelRecommendationEngine.kt` (توحيد مرجع الضوضاء العادل `ambientBandFloorDbm`، إعادة وتوسيع `excludedBssids` وتعويض إشغال المشتركين المتصلين، فصل `2.4 GHz CCI` عن `Partial-Overlap ACI`، استبعاد `isUnsampled` من الفوز، وتطبيق قفل الاستقرار `STAY_ON_CURRENT` بهامش `15%` / `5.5 dB`).
- **معايير القبول والاختبارات (`WifiSpectrumUnitTest.kt`):**
  1. **اختبار منع التأرجح `1 ⇄ 11` (Ubiquiti/OpenWrt):** جهاز على `CH 1` بضوضاء راديو `-82 dBm` و`0` شبكات خارجية ← يوصي المحرك بـ **`STAY_ON_CURRENT (CH 1)`**؛ وإذا نُقل إلى `CH 11` بنفس الظروف يوصي بـ **`STAY_ON_CURRENT (CH 11)`** (صفر تأرجح!).
  2. **اختبار استثناء إشارة الجهاز نفسه:** وجود AP بقوة `-40 dBm` يحمل `BSSID` مطابقاً لـ `excludedBssids` (أو VAP مشتق على نفس الراديو) على `CH 1` لا يعاقب `CH 1` إطلاقاً.
  3. **اختبار فصل `2.4 GHz CCI/ACI`:** شبكة مجاورة على `CH 3` أو `CH 4` تزيد `adjacentChannelCount` فقط ويبقى `coChannelCount == 0` على `CH 1`، ويكون أثر `CH 2 > CH 3 > CH 4`.
  4. **اختبار التغيير الحقيقي:** وجود شبكة خارجية قوية (`-52 dBm`) على `CH 1` بينما `CH 11` خالية فعلاً يُنتج `SWITCH_RECOMMENDED` إلى `CH 11`؛ وبعد الانتقال إلى `CH 11` (حيث تبقى الشبكة الخارجية على `CH 1`!) يُنتج إعادة الفحص `STAY_ON_CURRENT` على `CH 11` بثبات تام!

---

### المرحلة 2 — إصلاح اكتمال المسح عن بُعد وجلب الشبكات ودقة الواجهة (`CRED-4, CRED-6`)
- **الملفات المُعدَّلة:**
  - `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` (استخراج `ownInterfaceMacs` من `queryAllWirelessInterfaces`، ضبط نافذة `frequency-usage`/`frequency-scan` إلى `5.0s` لـ 2.4G و`6.5s` لـ 5G + مهلة السحابة، وتشغيل `scan` لجلب الجيران الحقيقيين عند تفعيل `includeNeighborScan`).
  - `app/src/main/java/com/example/data/wifi/remote/MikrotikRemoteSpectrumAdapter.kt` و`OpenWrtUbusSpectrumAdapter.kt` و`UbiquitiAirOsSpectrumAdapter.kt` (تمرير `ownInterfaceMacs` عبر `RemoteNoiseFloorSnapshot`).
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt` (جعل `includeNeighborScan = true` افتراضياً في المسح العميق، وتمرير `excludedBssids` و`ownConnectedClientsCount` إلى `ChannelRecommendationEngine.evaluateBand` في المسارين المحلي والبعيد).
  - `app/src/main/java/com/example/ui/wifi/WifiChannelRatingView.kt` و`RemoteSpectrumComponents.kt` و`WifiSpectrumScreen.kt` (عرض حالة `STAY_ON_CURRENT` بوضوح، وإخفاء `CurrentConnectionBanner` الخاص بالهاتف عند `isRemoteMode == true`، وتحديث نص مدة المسح العميق في حوار `"أوافق"`).
- **معايير القبول والاختبارات (`RemoteSpectrumParsersTest.kt`):**
  - المسح العميق على MikroTik يعيد قائمة الجيران الحقيقية (`coChannelCount` حقيقي) + عينات الإشغال معاً.
  - أي قناة لم تصلها عينة في `occupancySamples` لا تفوز بتوصية `bestChannelRecommendation`.

---

### المرحلة 3 — نواة حارس التشويش وجامع القياسات السلبية الآمن (Android Pure Domain)
- **الملفات الجديدة / المُعدَّلة:**
  - *(جديد)* `app/src/main/java/com/example/domain/network/RfWatchdogModels.kt` (`@Keep`)
  - *(جديد)* `app/src/main/java/com/example/domain/network/RfLinkBaselineStore.kt` (`AtomicFile` في `filesDir/rf_link_baselines.json`)
  - *(جديد)* `app/src/main/java/com/example/domain/network/RfDegradationEvaluator.kt`
  - *(جديد)* `app/src/main/java/com/example/domain/network/SafeLinkTelemetryCollector.kt`
  - *(تعديل)* `app/src/main/java/com/example/data/network/MikrotikApiClient.kt` (دالة `fetchPassiveLinkQualitySample` تقرأ `monitor =once=` + ملخص `registration-table` لإعادة الإرسال `hw-frames/frames` دون أي أمر مسح قاطع).
- **معايير القبول والاختبارات (`RfDegradationEvaluatorTest.kt` + `SafeLinkTelemetryCollectorTest.kt`):**
  - صفر أوامر قاطعة للخدمة؛ دقة التمييز بين `RF_INTERFERENCE` و`WEAK_SIGNAL_OR_ALIGNMENT` و`CAPACITY_CONGESTION`؛ نجاح حارس السيكتور الخامل (`0 clients`) ومنع تسميم خط الأساس.

---

### المرحلة 4 — ربط الإشعارات على `NotificationChannels.CHANNEL_NETWORK_OUTAGES` والرابط العميق وعزل المستأجرين
- **الملفات المُعدَّلة / الجديدة:**
  - *(جديد)* `app/src/main/java/com/example/domain/network/RfDegradationWatchdog.kt`
  - *(تعديل)* `app/src/main/java/com/example/domain/network/DeviceOutageWatchdog.kt` (استدعاء `RfDegradationWatchdog` للأجهزة المتصلة `ONLINE` ضمن نفس الدورة).
  - *(تعديل)* `app/src/main/java/com/example/data/notifications/AppNotification.kt` (`EXTRA_REFERENCE_ID`, `DEEP_LINK_SPECTRUM_DEVICE`, `DEVICE_RF_DEGRADATION`, `DEVICE_RF_RECOVERED` على `NotificationChannels.CHANNEL_NETWORK_OUTAGES`).
  - *(تعديل)* `app/src/main/java/com/example/data/notifications/LocalNotificationDispatcher.kt` و`NotificationRepository.kt`.
  - *(تعديل)* `app/src/main/java/com/example/MainActivity.kt` و`NotificationCenterScreen.kt` و`WifiSpectrumViewModel.kt` (`focusRemoteTargetByIdOrIp(referenceId)`).
  - *(تعديل)* `app/src/main/java/com/example/data/auth/TenantIsolationManager.kt` (تسجيل `sammikrotik_rf_watchdog_prefs` و`rf_link_baselines.json` واستدعاء `RfDegradationWatchdog.resetForTenantSwitch`).
- **معايير القبول والاختبارات (`RfWatchdogNotificationAndIsolationTest.kt` — `@Config(sdk = [34])`):**
  - وصول الإشعار على `CHANNEL_NETWORK_OUTAGES` باسم الجهاز وIP والأرقام وعدد المشتركين المتأثرين، وفتح شاشة الطيف على نفس الجهاز عند الضغط عليه، ومسح كافة البيانات عند تبديل المستأجر.

---

### المرحلة 5 — المتحقق التلقائي بعد تغيير القناة (`PostChannelChangeVerifier`) وواجهة صحة الروابط
- **الملفات الجديدة / المُعدَّلة:**
  - *(جديد)* `app/src/main/java/com/example/domain/network/PostChannelChangeVerifier.kt`
  - *(تعديل)* `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt` (التقاط `BeforeSnapshot` وجدولة فحصَي `90s` و`5m` واقتراح التراجع السريع عبر `ChannelChangeHistoryStore` عند عدم التحسن).
  - *(تعديل)* `app/src/main/java/com/example/ui/screens/DeviceOutageWatchdogSection.kt` (عرض بطاقة صحة الروابط ودرجة الجودة `0..100` وشريط النمط الساعي `24h` وزر كتم لكل جهاز).
- **الاختبارات المطلوبة:** `app/src/test/java/com/example/wifi/PostChannelChangeVerifierTest.kt`.

---

### المرحلة 6 — الحارس السحابي 24/7 في `cloud-relay` (`Go 1.22` لمشتركي `Pro Max`) والتحقق الشامل
- **الملفات في `cloud-relay/` وAndroid:**
  - `cloud-relay/internal/auth/firebase.go`، `internal/firestore/client.go`، `internal/fcm/sender.go` *(جديد)*، `internal/watchdog/{crypto.go,ros_readonly.go,evaluator.go,scheduler.go}` *(جديد)*، `internal/gateway/server.go`، `cmd/relay/main.go`.
  - في Android: زر اختياري في `DeviceOutageWatchdogSection.kt` لمشتركي `Pro Max` لإنشاء مستخدم القراءة فقط `sam-watchdog-ro` (`policy=read,api,test`, `address=100.96.0.1/32`) ومزامنة إعداد المراقبة مع `/v1/watchdog/configure`.
- **أوامر التحقق الإلزامية قبل إعلان الاكتمال:**
  ```powershell
  gradle :app:testDebugUnitTest
  ```
  ```bash
  cd cloud-relay && go test -race -v ./...
  ```
  مع مراجعة `git diff --stat` للتأكد من **صفر تعديلات** على ملفات المحاسبة، `AppDatabase`، `firestore.rules`، `app/build.gradle.kts`، و`cloud-relay/go.mod`.

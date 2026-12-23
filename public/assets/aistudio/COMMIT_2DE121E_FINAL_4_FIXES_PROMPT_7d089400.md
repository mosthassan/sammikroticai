# برومبت التصحيح التكميلي النهائي (إغلاق الثغرات الأربع الدقيقة في الـ Commit `2de121e`)

> **طريقة الاستخدام:** انسخ النص الكامل داخل قسم «نص البرومبت الجاهز للإرسال للوكيل» أدناه (أو ارفع هذا الملف مباشرةً) إلى الوكيل في Google AI Studio ليطبّق التصحيحات الأربعة ويرفعها على `main` في GitHub، ثم اسحب كل شيء دفعة واحدة عبر `git pull origin main`.

---

## نص البرومبت الجاهز للإرسال للوكيل

ممتاز، تم تدقيق تنفيذك في الـ Commit رقم `2de121e`، والتنفيذ متين ومتوافق مع القيود المعمارية بنسبة ~92%. قبل الاعتماد النهائي وسحب الكود، كشف التدقيق السطري **4 ثغرات حافة حقيقية + ملف زائد** يجب إغلاقها بدقة الآن ورفعها على GitHub في Commit واحد نظيف دون المساس بأي كود محاسبي أو `AppDatabase` أو `firestore.rules` أو إضافة مكتبات خارجية:

### الإصلاح 1 — إغلاق ثغرة عودة التأرجح (`CH 1 ⇄ CH 11`) عند ضوضاء راديو مفردة `>= -76 dBm`
- **الملف:** `app/src/main/java/com/example/data/wifi/ChannelRecommendationEngine.kt`
- **المشكلة الحالية (الأسطر `209–217` و`732–737`):**
  عندما تتوفر قراءة ضوضاء للقناة الحالية فقط (`measuredNoiseFloors.size < 2` كما في Ubiquiti `status.cgi` وOpenWrt `iwinfo.info`) وتكون `currentChannelNoiseFloorDbm > -78` (مثلاً `-76 dBm`)، فإن `resolveAmbientBandFloorDbm` يثبّت القنوات الأخرى غير المقاسة عند `-82.0 dBm` بينما يعطي السطر `734` القناة الحالية `-76.0 dBm`!
  حسابياً: `sinrGainDb = (-76.0) - (-82.0) = +6.0 dB` وهو أكبر من عتبة الـ Hysteresis (`5.5 dB` في السطر `360`)، فيفترض المحرك بلا أي قياس أن القناة `11` أنظف بـ `6 dB` ويوصي بالانتقال إليها؛ فإذا كانت الضوضاء `-76 dBm` عامة في موقع البرج يعود التأرجح `1 ⇄ 11`!
- **التصحيح الدقيق المطلوب:**
  1. في `resolveAmbientBandFloorDbm` (عند `currentChannelNoiseFloorDbm != null && measuredNoiseFloors.size < 2`): اجعل القيمة المرجعية متساوية لجميع قنوات النطاق دون سقف `-82.0`:
     `currentChannelNoiseFloorDbm.toDouble().coerceIn(-98.0, -60.0)`
  2. في `computePhysicalChannelScore` (الأسطر `732–737`): احذف الشرط الاستثنائي `isCurrentChannel && currentChannelNoiseFloorDbm != null && currentChannelNoiseFloorDbm > -78` بحيث تأخذ جميع القنوات غير المقاسة ضوضاؤها فردياً نفس `ambientBandFloorDbm`، فلا ينشأ فرق وهمي في `sinrGainDb` بين قناة مقاسة وقناة غير مقاسة، مع بقاء تقييم النجوم الكلي منخفضاً بصدق عند ارتفاع الضوضاء.
  3. أضف اختبار وحدة في `WifiSpectrumUnitTest.kt` يتحقق من أنه عند `remoteNoiseFloorDbm = -74` (و`-70`) مع `0` شبكات خارجية يكون القرار `RecommendationAction.STAY_ON_CURRENT` على `CH 1` وكذلك عند الانتقال إلى `CH 11` (صفر تأرجح عند أي مستوى ضوضاء).

---

### الإصلاح 2 — دعم النفق السحابي و`airOS 8` وبديل SSH وحارس اسم الواجهة داخل `SafeLinkTelemetryCollector`
- **الملف:** `app/src/main/java/com/example/domain/network/SafeLinkTelemetryCollector.kt` (وتمرير `mainRouterProfile` من `RfDegradationWatchdog.kt` و`WifiSpectrumViewModel.kt`)
- **المشاكل الحالية:**
  1. في `collectMikrotikPassive` (السطر `148`): يتم إنشاء `MikrotikApiClient(host = ...)` مباشرةً بدلاً من `MikrotikClientFactory.createForLanDevice(..., mainRouterProfile = mainRouterProfile)`، مما يفشل عند فحص سيكتور MikroTik عبر نفق `cloud-relay`، ويمرر `device.interfaceName` الخام (الذي قد يحتوي على `"ether9,bridge-LAN"`).
  2. في `collectUbiquitiPassive` (الأسطر `181–234`): يستخدم `/login.cgi` الخاص بـ `airOS 6` فقط (مع استخراج أول هيدر `Set-Cookie` فقط والانحلال إلى `device.interfaceName`)، فيفشل مع أجهزة **`airOS 8` AC** التي تستخدم `/api/auth` + `/api/logout`، ويفشل مع الأكسسات في سبنت معزول خلف الميكروتك (لا يوجد بديل `mca-status` عبر `mainRouterClient.executeSshExecOnRouter`).
  3. في `collectOpenWrtPassive` (السطر `317`): يطابق `device.interfaceName` بدلاً من `WirelessInterfaceSanitizer.pick(device.wirelessInterface)`.
- **التصحيح الدقيق المطلوب:**
  1. أضف المعامل الاختياري `mainRouterProfile: RouterConnectionProfile? = null` إلى `SafeLinkTelemetryCollector.collectForDevice` ومرّره من `RfDegradationWatchdog.evaluateOnlineDevices` ومن `WifiSpectrumViewModel.schedulePostChannelChangeVerification`.
  2. في `collectMikrotikPassive`: استخدم `MikrotikClientFactory.createForLanDevice` عند توفر `mainRouterProfile`، ونظّف اسم الواجهة عبر `WirelessInterfaceSanitizer.pick(device.wirelessInterface).orEmpty()`.
  3. في `collectUbiquitiPassive`: طبّق نفس تسلسل الجلسة السلبية الموثوق الموجود في `UbiquitiAirOsSpectrumAdapter` (`GET /login.cgi` لجمع الكوكيز الأولية ← `POST /login.cgi` مع `extractCookies()` ← التراجع التلقائي إلى `POST /api/auth` لـ `airOS 8` عند `404` أو فراغ الكوكيز ← `GET /status.cgi` فقط **بدون `survey.json.cgi` إطلاقاً** ← إغلاق الجلسة عبر `/api/logout` أو `/logout.cgi` في `finally`)، وإذا فشل الاتصال المباشر وتوفر `mainRouterClient` استخدم بديل القراءة السلبية فقط `mca-status` عبر `executeSshExecOnRouter` (`UbiquitiAirOsParser.parseMcaStatusOutput` بدون `iwlist scan`).
  4. في `parseUbiquitiPassiveStatus` و`collectOpenWrtPassive`: استخدم دائماً `WirelessInterfaceSanitizer.pick(device.wirelessInterface)` وتجاهل `device.interfaceName` السلكي.
  5. أضف اختبارين في `SafeLinkTelemetryCollectorTest.kt`: اختبار نجاح مصادقة `airOS 8` (`/api/auth` -> `/status.cgi` -> `/api/logout`)، واختبار تجاهل `interfaceName = "ether9,bridge-LAN"`.

---

### الإصلاح 3 — المنفذ الديناميكي وتطابق `ReferenceID` وتنظيف توكنات FCM الميتة في `cloud-relay`
- **الملفات:**
  - `cloud-relay/internal/watchdog/scheduler.go`
  - `cloud-relay/internal/fcm/sender.go`
  - `app/src/main/java/com/example/data/network/remote/CloudWatchdogProvisioner.kt`
  - `app/src/main/java/com/example/ui/wifi/WifiSpectrumViewModel.kt`
- **المشاكل الحالية:**
  1. في `scheduler.go:399`: الفحص السحابي للمستوى الأول مثبت على `probePort := 80`! أي سيكتور يعمل على `443` (airOS 8 HTTPS) أو `8728` (MikroTik API) ومغلق المنفذ `80` يفشل فحصه بنسبة `100%` ولا يُراقَب.
  2. في `scheduler.go:356`: المستوى الثاني يرسل `ReferenceID` بصيغة `fmt.Sprintf("%s_%s", cfg.RouterID, iface.InterfaceName)` (مثلاً `rtr123_wlan1`)، وعند نقر المستخدم على الإشعار في الأندرويد لا يتعرف `WifiSpectrumViewModel.focusRemoteTargetByIdOrIp` على هذه الصيغة لتحديد الراوتر الرئيسي تلقائياً.
  3. في `scheduler.go:499–513` و`fcm/sender.go`: عند فشل إرسال FCM برمز `404` أو `UNREGISTERED` / `INVALID_ARGUMENT`، لا يتم استدعاء `s.deps.WatchdogStore.DeleteUserFCMToken(ctx, ownerUID, tok)` لتنظيف التوكن الميت.
- **التصحيح الدقيق المطلوب:**
  1. أضف الحقل `ProbePort int` (`json:"probePort,omitempty"`) إلى `WatchTarget` في `scheduler.go` وفي `CloudWatchdogTargetPayload` داخل `CloudWatchdogProvisioner.kt` (بحيث يُمرَّر لـ MikroTik منفذ `managementPort` الافتراضي `8728`، ولـ Ubiquiti/OpenWrt منفذ `webManagementPort` الافتراضي `80/443`، وفي `scheduler.go` إذا كان `ProbePort <= 0 || ProbePort > 65535` يرجع احتياطياً إلى `80` ثم يجرب `443` إن فشل).
  2. في `WifiSpectrumViewModel.focusRemoteTargetByIdOrIp`: أضف مطابقة للراوتر الرئيسي عندما يطابق `clean` معرّف `cloudRouterId` الخاص بـ `sourceRouterProfile` أو يبدأ بـ `"${sourceRouterProfile.cloudRouterId}_"` (واستخرج الجزء بعد `_` إن كان اسم واجهة لاسلكية صالحاً عبر `WirelessInterfaceSanitizer.pick` لتحديده تلقائياً في `selectRemoteInterface`!). وأضف أيضاً مطابقة `"dev_$clean"` إلى جانب `"device_$clean"`.
  3. في `fcm/sender.go`: عرّف دالة `IsUnregisteredTokenError(err error) bool` تكشف استجابة FCM HTTP v1 ذات الحالة `404` أو النص المحتوي `"UNREGISTERED"`، واستدعِ `DeleteUserFCMToken` في `scheduler.go` عند تحققها.

---

### الإصلاح 4 — منع ازدواجية إشعار السحابة عند كون التطبيق مفتوحاً + تنظيف الملف الزائد
- **الملفات:**
  - `cloud-relay/internal/fcm/sender.go` و`cloud-relay/internal/watchdog/scheduler.go`
  - `app/src/main/java/com/example/data/notifications/SamMikrotikMessagingService.kt`
  - حذف الملف الزائد: `public/assets/aistudio/UNIFIED_SPECTRUM_CREDIBILITY_AND_WATCHDOG_PLAN_11fa7702.md`
- **المشكلة الحالية:**
  في `scheduler.go:478` يُكتب الإشعار في Firestore بالمعرّف `notifID`، ثم يُرسل عبر `FCMPusher.Send` دون تمرير `NotificationID: notifID` داخل `PushMessage` ولا داخل خريطة `data["notificationId"]` في `fcm/sender.go:103`! النتيجة: عندما يكون التطبيق مفتوحاً، يولّد `SamMikrotikMessagingService` معرّفاً مختلفاً (`remoteMessage.messageId`) ويعرض الإشعار في شريط النظام، وفي نفس اللحظة يلتقط مستمع Firestore في `NotificationRepository` الوثيقة بالمعرّف `notifID` ويعرض إشعاراً ثانياً مكرراً!
- **التصحيح الدقيق المطلوب:**
  1. أضف الحقل `NotificationID string` إلى `fcm.PushMessage`، ومرّر `NotificationID: notifID` من `scheduler.go`، وأدرج `"notificationId": msg.NotificationID` داخل خريطة `data` في `fcm/sender.go`.
  2. في `SamMikrotikMessagingService.onMessageReceived`: مرّر الإشعار عبر `NotificationRepository(applicationContext).recordAndDispatchIncomingPush(appNotification)` (تستخدم نفس سجل `dispatchedNotificationIds` المانع لتكرار عرض نفس `notification.id` بين FCM ومستمع Firestore!).
  3. احذف الملف غير الضروري `public/assets/aistudio/UNIFIED_SPECTRUM_CREDIBILITY_AND_WATCHDOG_PLAN_11fa7702.md` من المستودع.

---

### التحقق الإلزامي قبل الرفع إلى GitHub
1. شغّل اختبارات الأندرويد وتأكد من نجاحها بالكامل:
   `gradle :app:testDebugUnitTest`
2. شغّل اختبارات خادم Go وتأكد من نجاحها بالكامل:
   `cd cloud-relay && go test -race -v ./...`
3. تأكد عبر `git status` و`git diff --stat` من عدم تعديل أي ملف محاسبة أو `AppDatabase` أو `firestore.rules` أو `build.gradle.kts` أو `go.mod`، ثم ارفع التحديث إلى الفرع `main` على GitHub.

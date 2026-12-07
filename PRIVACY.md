# سياسة الخصوصية — تطبيق سام ميكروتك (SamMikrotik)
**تاريخ السريان:** ديسمبر 2026
**المعرّف الحزمي:** `com.samtecai.sammikrotic`

تلتزم إدارة تطبيق **سام ميكروتك (SamMikrotik)** بحماية خصوصية المستخدمين وأمان بياناتهم المالية والتشغيلية بأعلى المعايير المهنية والتقنية. يوضح هذا المستند تفاصيل جمع البيانات واستخدامها وحمايتها.

---

### 1. مبدأ الحفظ المحلي أولاً والعزل التام للمستأجرين (Offline-First & Multi-Tenant Isolation)
- يتم تخزين كافة البيانات المحاسبية والمالية وسندات القبض والصرف، وفواتير المبيعات والمشتريات، وبيانات العملاء والموردين، وسجل تغييرات القنوات، ونتائج مسح قنوات الواي فاي، محلياً داخل قاعدة بيانات التطبيق المحمية (Room SQLite) ومخازن مشفرة على الجهاز (`EncryptedSharedPreferences` و AES-256-GCM لبيانات دخول أجهزة الشبكة والراوترات).
- عند تسجيل الخروج أو التبديل إلى حساب مختلف، يقوم النظام بعزل ومسح مساحة العمل المحلية الخاصة بالحساب السابق تلقائياً لمنع أي تداخل بيانات.
- يمكن للمستخدم حماية الدخول والعمليات الحساسة عبر القفل الحيوي (البصمة / قفل شاشة الجهاز) دون تخزين أي بيانات حيوية خارج النظام الرسمي لأندرويد (`BiometricPrompt`).

### 2. الوصول إلى جهات الاتصال (No `READ_CONTACTS` Permission)
- **لا يطلب التطبيق إذن قراءة جهات الاتصال العام (`READ_CONTACTS`) إطلاقاً.**
- عند رغبة المستخدم في تعبئة اسم أو رقم هاتف عميل أو مورد، يُستخدم منتقي النظام الرسمي لأندرويد (`Intent.ACTION_PICK` مع `CommonDataKinds.Phone.CONTENT_URI`) لمنح قراءة مؤقتة لجهة الاتصال المختارة يدوياً فقط.

### 3. النسخ الاحتياطي السحابي المشفر وبوابة الشفافية الرقمية
- **النسخ الاحتياطي السحابي الاختياري:** عبر Google Firebase Firestore، يتم تشفير النسخ الاحتياطي محلياً قبل الرفع باستخدام **AES-256-GCM** ومفتاح مشتق من عبارة مرور المستخدم عبر **PBKDF2WithHmacSHA256** (210,000 تكرار) مع تقسيم الحزم المشفرة (≤ 400KB).
- **بوابة الشفافية الرقمية والرسائل التشغيلية:** عند تفعيل مالك الشبكة لأكواد الوكلاء أو نقاط البيع، تتم مزامنة الكشوفات، طلبات الكروت، وتذاكر الدعم الخاصة بذلك المستأجر فقط وفق قواعد أمان Firebase Firestore الصارمة وعزل كل شبكة بمعرّفها الخاص.

### 4. مساعد سام الذكي وأمان App Check
- يعمل المساعد الذكي عبر **Firebase AI Logic (Gemini)** المحمي بواسطة **Firebase App Check / Play Integrity**.
- يتم تنقية الاستفسارات وسياقات الشبكة تلقائياً (`AiPiiSanitizer`) لإزالة بيانات الهوية والأسرار قبل أي معالجة سحابية أو إرسال مقترحات تدريب اختيارية (`ai_training_submissions`)، ولا تُستخدم أي استفسارات لعرض إعلانات.

### 5. الإشعارات، خلو تام من الإعلانات، والقياس المجهول الآمن
- يعتمد التطبيق على **Firebase Cloud Messaging (FCM)** و`WorkManager` لإرسال إشعارات الطلبات وتنبيهات انقطاع أجهزة البنية التحتية فقط.
- التطبيق خالٍ بنسبة 100% من حزم الإعلانات البرمجية (No Ad SDKs).
- يجمع التطبيق قياسات أداء واستخدام مجهولة عبر **Firebase Analytics** بالإضافة إلى بيانات النبض التقني الأساسية للحساب (`lastActiveAt`، `appVersion`، `deviceModel`، `currentPlan`) لتحسين الاستقرار — دون تسجيل أي مبالغ مالية أو فواتير أو كلمات مرور أو بيانات مشتركين.

### 6. حق الحذف والتحكم بالبيانات (Data Deletion Path)
- **محلياً:** يمكن مسح كافة البيانات فوراً عبر تسجيل الخروج أو خيارات الإعدادات أو مسح تخزين التطبيق من إعدادات نظام أندرويد.
- **سحابياً:** يمكن للمستخدم حذف نسخة السحابية الاحتياطية من داخل التطبيق أو طلب حذف بيانات حسابه عبر البريد الإلكتروني للدعم الفني.

---

## English Summary (Privacy Policy Overview)

**SamMikrotik (`com.samtecai.sammikrotic`)** is committed to strict data privacy, tenant isolation, and financial integrity:
1. **Offline-First Accounting & Encrypted Secrets:** All general ledger records, vouchers, and device configurations reside locally on-device with strict multi-tenant workspace wiping on sign-out or account switch. Device credentials and lock settings use Android Keystore (`EncryptedSharedPreferences` / AES-256-GCM).
2. **Zero `READ_CONTACTS` Permission:** Contact importing strictly uses Android's `Intent.ACTION_PICK` single-contact picker with transient read grants.
3. **Client-Side Encrypted Cloud Backup & Transparency Portal:** Optional cloud backups are encrypted client-side via AES-256-GCM + PBKDF2 (210,000 iterations) before Firestore upload. Agent/POS portal records are strictly isolated per network under authenticated Firestore Security Rules.
4. **Firebase AI Logic & App Check:** Smart assistant queries use Firebase AI Logic protected by Play Integrity / App Check with automatic PII/credential sanitization (`AiPiiSanitizer`).
5. **FCM Notifications & Zero Ads:** Contains zero ad SDKs. Push alerts (`FCM`) and privacy-safe operational analytics contain no financial amounts, ledger entries, router passwords, or subscriber PII.
6. **Data Deletion:** Users can permanently wipe local data and delete cloud backups directly from the app or via Android App Storage settings.

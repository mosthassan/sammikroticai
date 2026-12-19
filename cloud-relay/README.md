# SamMikrotik Cloud Relay (`cloud-relay/`)

بوابة النفق العكسي السحابية (Go 1.22 + WireGuard + accel-ppp SSTP + Caddy + Nginx SNI + nftables) التي تتيح لتطبيق **SamMikrotik** الاتصال براوترات MikroTik (`RouterOS v7` و`v6`) وأكسسات الشبكة خلفها (`Ubiquiti` / `OpenWrt`) حتى خلف **Starlink** و**CGNAT**.

---

## 1. المزايا المعمارية والأمنية

- **ثنائي Go خالص بدون مكتبات خارجية (`go.mod` Standard Library فقط):** حجم صغير، استهلاك ذاكرة منخفض، وبناء سريع في Docker.
- **دعم مزدوج لجميع إصدارات RouterOS:**
  - **RouterOS v7:** عبر **WireGuard** (`UDP 51820` + منفذ بديل `UDP 443` لتجاوز حجب مزودي الجوال).
  - **RouterOS v6 (أو الشبكات التي تحجب UDP):** عبر **SSTP** (`accel-ppp` على `TCP 443` عبر Nginx SNI).
- **حل تشابه عناوين الأكسسات بين العملاء (`192.168.1.x` / `10.0.0.x`):**
  - يحصل كل راوتر على IP نفق فريد (`100.96.x.y/32`).
  - للوصول لأي أكسس/نانو خلف الراوتر، تمرّر البوابة الاتصال عبر وكيل `/ip/socks` (SOCKS5) المدمج في الميكروتك والمقيّد بجدار الحماية على عنوان البوابة فقط (`100.96.0.1/32`)، مع دعم `tlsUnwrapLan=true` لأكسسات airOS 8 HTTPS (`443`) وتثبيت بصمة الشهادة `certSha256` لمنفذ `8729`.
- **حماية صارمة للاشتراكات والموارد:**
  - التحقق من `Firebase ID Token` (و`App Check` اختيارياً)، وملكية الراوتر (`ownerUid`).
  - التحقق الإلزامي من الاشتراك الحصري **الباقة الشاملة Pro Max** (`ENTERPRISE` / `ADMIN_POLICY` / `RSA-2048` / `activation_vouchers` عبر Firestore مع كاش بالذاكرة لمدة **5 دقائق**). الحسابات المجانية أو باقة `PRO` أو المنتهية تُرفض برمز `402 Payment Required`.
  - قواعد `nftables` تمنع تماماً توجيه إنترنت المشتركين عبر الخادم (`forward policy drop`) وتمنع رؤية الراوترات لبعضها، مع سقف سرعة `2 Mbps` للجلسة ومهلة خمول 5 دقائق.

---

## 2. متطلبات الخادم (VPS)

- **النظام:** `Ubuntu 24.04 LTS` (x64 أو ARM64).
- **المواصفات المقترحة للانطلاق (500–1,500 راوتر):** `2 vCPU`, `2 GB RAM`, `40 GB NVMe`, IPv4 عام ثابت.
- **الموقع المقترح:** فرانكفورت – ألمانيا (Hetzner / Vultr / DigitalOcean) لأفضل استقرار وزمن استجابة مع Starlink والشرق الأوسط.
- **سجلات DNS (مهم: بدون بروكسي Cloudflare البرتقالي — اختر `DNS Only`):**
  - `A` record: `relay.yourdomain.com` -> IP الخادم
  - `A` record: `vpn.yourdomain.com` -> IP الخادم

---

## 3. خطوات النشر على الـ VPS

1. استنساخ المستودع والدخول للمجلد:
   ```bash
   git clone <REPO_URL> sammikrotik && cd sammikrotik/cloud-relay
   ```
2. تشغيل سكربت التهيئة الأولي (يثبت WireGuard وDocker ويطبّق قواعد `nftables` ويولّد مفاتيح السيرفر):
   ```bash
   sudo bash deploy/install-ubuntu.sh
   ```
3. نسخ ملف البيئة وملئ القيم:
   ```bash
   cp .env.example .env
   nano .env
   ```
   ضع قيمة `WG_SERVER_PUBLIC_KEY` التي طُبعت في الخطوة السابقة، واسم مشروع Firebase والدومينين.
4. وضع ملف حساب الخدمة (`Firebase Service Account JSON`) المستخرج من Firebase Console:
   ```bash
   cp /path/to/serviceAccountKey.json ./secrets/firebase-sa.json
   chmod 600 ./secrets/firebase-sa.json
   ```
5. تشغيل الاختبارات وبناء وتشغيل الحاويات:
   ```bash
   docker compose up -d --build
   ```
   *(ملاحظة لخدمة `accel-ppp` SSTP: بعد تشغيل Caddy لأول مرة وإصدار شهادة `vpn.yourdomain.com`، انسخ `fullchain.pem` و`privkey.pem` من مجلد بيانات Caddy إلى `./certs/` أو اربط المسار لتفعيل SSTP على المنفذ `443`).*

---

## 4. التحقق وتشغيل الاختبارات

```bash
# تشغيل كافة اختبارات وحدة Go محلياً أو داخل Docker:
go test -v ./...

# فحص صحة البوابة بعد التشغيل:
curl https://relay.yourdomain.com/healthz
```

النتيجة المتوقعة:
```json
{"activeTunnels":0,"pairedRouters":0,"status":"ok"}
```

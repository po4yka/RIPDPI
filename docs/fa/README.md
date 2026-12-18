<div dir="rtl">

<h1 align="center"><img src="../../assets/readme/hero.svg" width="100%" alt="RIPDPI"></h1>

<p align="center">
  <strong>عیب‌یابی شبکه و مدیریت اتصال در اندروید</strong><br>
  زمان پاسخ را مقایسه کنید، علت باز نشدن سایت‌ها را بررسی کنید و ترافیک دستگاه را مدیریت کنید.
</p>

<p align="center">
  <a href="https://github.com/po4yka/RIPDPI/releases/latest/download/app-github-release-universal.apk"><strong>دریافت APK</strong></a> ·
  <a href="https://github.com/po4yka/RIPDPI/releases">همهٔ نسخه‌ها</a> ·
  <a href="../../docs/README.md">مستندات</a> ·
  <a href="https://github.com/po4yka/RIPDPI/issues">گزارش مشکل</a>
</p>

<p align="center"><span dir="ltr">Android 8.1+</span> · بدون نیاز به روت · <a href="../../LICENSING.md">مجوز AGPL-3.0 یا تجاری</a></p>

<div dir="ltr">

<p align="center"><a href="../../README.md">English</a> | <a href="../../README-ru.md">Русский</a> | <a href="../../README-es.md">Español</a> | <a href="../../README-de.md">Deutsch</a> | <a href="../../README-fr.md">Français</a> | <b>فارسی</b> | <a href="../../README-zh-CN.md">简体中文</a> | <a href="../../README-hi.md">हिन्दी</a> | <a href="../../README-pt-BR.md">Português (Brasil)</a></p>

</div>

## تصاویر برنامه

<p align="center" dir="ltr"><a href="../../assets/readme/raw/status.png"><img src="../../assets/readme/cards/01.png" width="164" alt="وضعیت اتصال — توقف موقت یا قطع اتصال"></a><a href="../../assets/readme/raw/latency.png"><img src="../../assets/readme/cards/02.png" width="164" alt="تحلیل شبکه — مقایسهٔ زمان پاسخ DNS، TCP و QUIC"></a><a href="../../assets/readme/raw/filtering.png"><img src="../../assets/readme/cards/03.png" width="164" alt="بررسی احتمال فیلتر شدن ترافیک توسط ارائه‌دهندهٔ اینترنت — دسترسی به سایت‌ها و سرعت دانلود"></a><a href="../../assets/readme/raw/dns.png"><img src="../../assets/readme/cards/04.png" width="164" alt="انتخاب سرویس DNS رمزگذاری‌شده"></a><br>
<a href="../../assets/readme/raw/adaptive.png"><img src="../../assets/readme/cards/05.png" width="164" alt="بازگشت تطبیقی — تلاش دوباره و ذخیرهٔ مسیر موفق"></a><a href="../../assets/readme/raw/server.png"><img src="../../assets/readme/cards/06.png" width="164" alt="افزودن سرور با پیوند، کد QR یا فایل پیکربندی"></a><a href="../../assets/readme/raw/protocols.png"><img src="../../assets/readme/cards/07.png" width="164" alt="تبادل کلید پساکوانتومی — X25519 + ML-KEM-768 روی سرورهای سازگار REALITY"></a><a href="../../assets/readme/raw/source.png"><img src="../../assets/readme/cards/08.png" width="164" alt="کد منبع باز در GitHub با مجوز AGPL-3.0-only"></a></p>

## شروع کار

1. فایل APK عمومی را از [صفحهٔ انتشار در GitHub](https://github.com/po4yka/RIPDPI/releases/latest) نصب کنید. برای نسخه‌های دیگر، [روش‌های توزیع](../../docs/distribution.md) را ببینید.
2. به **تشخیص ← داشبورد** بروید و روی **بررسی شبکه** بزنید. آزمایش مستقیم شبکه ممکن است اتصال فعال RIPDPI را موقتاً قطع کند.
3. نتایج را در **تشخیص ← پویش** ببینید. برای مقایسهٔ شبکه‌ها، آزمایش را با وای‌فای و دادهٔ همراه تکرار کنید و سپس **تاریخچه** را باز کنید.

> **نسخه‌های در حال توسعه** از شاخهٔ `main` ممکن است شامل تغییرات ناسازگار و انتقال داده‌ها به ساختار جدید باشند. برای استفادهٔ روزمره نسخهٔ منتشرشده را انتخاب کنید.

## چه چیزهایی را می‌توانید بررسی کنید؟

| پرسش | محل بررسی |
| --- | --- |
| چرا سایت به‌کندی باز می‌شود؟ | **تشخیص ← پویش** زمان پاسخ DNS، TCP، QUIC و هر سایت را نشان می‌دهد. |
| اتصال در چه شرایطی ناموفق است؟ | در **تشخیص ← ابزارها** دسترسی به سایت‌ها، حجم دانلود و روش‌های انتقال HTTPS را مقایسه کنید. |
| کدام تنظیمات در این شبکه کار می‌کنند؟ | **اتصال** نتایج آزمایش راهبردها را نشان می‌دهد. **بازگشت تطبیقی** می‌تواند اتصال به مقصد را دوباره امتحان کند و مسیر موفق را به خاطر بسپارد. |
| از آخرین بررسی چه چیزی تغییر کرده است؟ | **تاریخچه** فهرست اتصال‌ها، نشست‌های عیب‌یابی و رویدادها را نشان می‌دهد. |

علت شکست آزمایش ممکن است فیلتر شدن ترافیک، خطای سرور یا مشکل موقت شبکه باشد. از یک نتیجه نمی‌توان سیاست ارائه‌دهندهٔ اینترنت را تعیین کرد.

## حالت‌های اتصال

در بخش **اتصال** یک حالت را انتخاب کنید. هر دو حالت بدون سرور واسط کار می‌کنند.

| حالت | ترافیکی که RIPDPI پردازش می‌کند |
| --- | --- |
| **کل دستگاه** | اندروید ترافیک را از سرویس محلی VPN عبور می‌دهد. برای انتخاب برنامه‌ها از تونل‌سازی تفکیکی استفاده کنید. |
| **فقط پروکسی** | فقط ترافیک برنامه‌هایی که برای استفاده از پراکسی محلی SOCKS5 تنظیم کرده‌اید. |

در اتصال مستقیم، RIPDPI ترافیک را روی دستگاه پردازش می‌کند و نشانی IP عمومی شبکه تغییر نمی‌کند. برای استفاده از سرور واسط، **اتصال ← افزودن سرور** را باز کنید و پیوندی بچسبانید، کد QR را اسکن کنید یا فایل WireGuard یا AmneziaWG را وارد کنید.

- **DNS** از DoH، DoT، DNSCrypt و DoQ پشتیبانی می‌کند. [تنظیمات حل‌کنندهٔ نام](../../docs/specs/dns-resolver-settings.md) را ببینید.
- **پروفایل‌های سرور واسط** از نظر پشتیبانی از TCP و UDP متفاوت‌اند. [پروتکل‌های پشتیبانی‌شده](../../docs/native/README.md#relay-protocols) و [وارد کردن پروفایل](../../docs/specs/in-app-import-surfaces.md) را ببینید.
- **تبادل کلید پساکوانتومی** با سرورهای سازگار REALITY در دسترس است. کلاینت روش ترکیبی X25519 + ML-KEM-768 را پیشنهاد می‌دهد و در صورت نیاز می‌تواند به X25519 برگردد. [تبادل کلید TLS](../../docs/specs/tls-kem-audit-contracts.md) را ببینید.

## حریم خصوصی

RIPDPI تاریخچهٔ عیب‌یابی را روی دستگاه نگه می‌دارد. به‌طور پیش‌فرض محتوای بسته‌ها و اسرار TLS را ثبت نمی‌کند. آزمایش‌های شبکه با مقصدهای انتخاب‌شده تماس می‌گیرند. اگر از سرور واسط استفاده کنید، گردانندهٔ آن ترافیکی را که از آن می‌فرستید پردازش می‌کند.

- **ضبط بسته‌ها** به رضایت جداگانه و VPN فعال نیاز دارد. داده‌های خام در فایل‌های محلی PCAP می‌مانند. می‌توانید نسخه‌ای با اطلاعات حساس حذف‌شده را جدا از بایگانی عیب‌یابی صادر کنید.
- **گزارش‌های ناشناس** به‌طور پیش‌فرض خاموش‌اند. اگر آن‌ها را فعال کنید، گزارش‌ها از تونل فعال ارسال می‌شوند. هنگام استفاده از وای‌فای، برنامه می‌تواند برای دریافت اطلاعات شبکه مستقیماً با سرور گزارش اشتراک نیز تماس بگیرد. [ارسال گزارش](../../docs/specs/field-report-client.md) را ببینید.

برای گزارش مشکلات امنیتی، [راهنمای گزارش محرمانه](../../SECURITY.md) را دنبال کنید.

## ساخت از روی کد منبع

JDK 21، [Android SDK Platform 37.2 و NDK 30.0.16248370](../../gradle.properties)، CMake 4.1.2، Python 3، `just` و `lefthook` را نصب کنید. از [نسخهٔ تعیین‌شدهٔ ابزارهای Rust و هدف‌های اندروید](../../native/rust/rust-toolchain.toml) استفاده کنید.

<div dir="ltr">

```sh
git clone https://github.com/po4yka/RIPDPI.git
cd RIPDPI
just setup
just fetch-naive-upstream
just build
```

</div>

فایل APK اشکال‌زدایی GitHub در `app/build/outputs/apk/github/debug/` قرار می‌گیرد. ساخت محلی به‌طور پیش‌فرض از ABI رایانهٔ میزبان استفاده می‌کند.

<details>
<summary>وابستگی‌های بومی و آزمون‌ها</summary>

برای پروفایل‌های Xray، [فایل AAR اصلاح‌شدهٔ libXray](../../docs/native/libxray-packaging.md#build) را آماده کنید. این فایل برای ساخت نسخهٔ انتشار و CI الزامی است. در نبود آن، نسخهٔ اشکال‌زدایی محلی از یک جایگزین صوری استفاده می‌کند.

نسخه‌های اشکال‌زدایی برای Snowflake، obfs4، WebTunnel و ابزار انتشار Cloudflare نیز از اجراگرهای صوری استفاده می‌کنند. برای ساخت این اجزا، Go و Git را نصب کنید و دسترسی به [نسخه‌های مشخص کد منبع](../../native/pluggable-transports/sources.json) را فراهم کنید.

<div dir="ltr">

```sh
./gradlew :app:assembleGithubDebug \
  -Pripdpi.pluggableTransportAssetsMode=source \
  -Pripdpi.pluggableTransportAssetsStrictFailures=true
./gradlew testDebugUnitTest :app:testGithubDebugUnitTest
bash scripts/ci/run-rust-native-checks.sh
```

</div>

[کارایی ساخت](../../docs/contributor/build-performance.md)، [آزمون‌ها](../../docs/testing.md) و [آزمایشگاه شبکهٔ محلی](../../test-lab/README.md) را ببینید.

</details>

## مستندات و مشارکت

- [فهرست مستندات](../../docs/README.md) · [معماری](../../docs/architecture/ARCHITECTURE.md) · [حالت‌های اجرا](../../docs/architecture/RUNTIME_MODES.md)
- [ماژول‌های بومی](../../docs/native/README.md) · [راهبردهای پردازش بسته](../../docs/packet-strategy-runtime.md) · [قرارداد JNI](../../docs/architecture/JNI_CONTRACT.md)
- [نقشهٔ راه](../../ROADMAP.md) · [طراحی](../../DESIGN.md) · [یکپارچه‌سازی پیوسته](https://github.com/po4yka/RIPDPI/actions/workflows/ci.yml)

برای افزودن یا بهبود ترجمه، [راهنمای بومی‌سازی](../../docs/localization.md) را دنبال کنید. [سوابق ترجمه](../../docs/localization-provenance.md) نشان می‌دهد کدام زبان‌ها هنوز به بازبینی نیاز دارند.

## مجوز

RIPDPI با مجوز [AGPL-3.0-only](../../LICENSE) یا [مجوز تجاری](../../LICENSING.md) در دسترس است. برای مشارکت باید [توافق‌نامهٔ مجوز مشارکت‌کنندگان](../../CLA.md) را بپذیرید.

</div>

# IranUnlocked

کلاینت VPN اندروید بر پایه‌ی هسته‌ی **Xray** (AndroidLibXrayLite).

## امکانات نسخه‌ی ۱
- پروتکل‌ها: VLESS (Reality / TLS / Vision)، VMess، Trojan، Shadowsocks، Hysteria2
- ترنسپورت‌ها: TCP/RAW، WebSocket، gRPC، HTTPUpgrade، XHTTP
- وارد کردن کانفیگ از کلیپ‌بورد، اشتراک‌گذاری از تلگرام (Share)، اسکن QR با دوربین یا از عکس گالری
- ساب‌اسکریپشن (base64 یا متن ساده)، با به‌روزرسانی خودکار؛ اگر وصل باشید از داخل تونل دانلود می‌شود
- تست پینگ واقعی همه کانفیگ‌ها، مرتب‌سازی، «اتصال به سریع‌ترین»، حذف کانفیگ‌های خراب
- دور زدن سایت‌ها و IPهای ایرانی (geosite:category-ir، geoip:ir)، مسدودسازی QUIC و تبلیغات
- Per-App: فقط برنامه‌های انتخاب‌شده از VPN، یا برنامه‌های انتخاب‌شده بدون VPN
- کاشی تنظیمات سریع (Quick Settings Tile)، رابط فارسی و راست‌چین، تم تیره


## ساختار کد
- `core/LinkParser.kt` — خواندن لینک‌ها و ساب‌اسکریپشن
- `core/ConfigBuilder.kt` — ساخت کانفیگ JSON هسته‌ی Xray (ورودی tun + مسیریابی)
- `core/XrayCore.kt` — ارتباط با libv2ray
- `service/XrayVpnService.kt` — سرویس VPN اندروید
- `ui/` — صفحه‌ها

## فونت
فونت [Vazirmatn](https://github.com/rastikerdar/vazirmatn) با مجوز SIL Open Font License 1.1 استفاده شده است.

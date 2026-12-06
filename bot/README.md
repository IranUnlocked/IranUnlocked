# ربات فعال‌سازی IranUnlocked (Cloudflare Worker)

ربات چک می‌کند کاربر عضو کانال باشد و یک کد فعال‌سازی امضاشده (۳۰ روزه، مخصوص همان دستگاه) می‌دهد.
برنامه کد را **بدون اینترنت** با کلید عمومی داخل خودش بررسی می‌کند.

## راه‌اندازی (یک بار)

### ۱. توکن ربات
در تلگرام به @BotFather بروید: `/mybots` ← `@IranUnlocked_bot` ← **API Token** و توکن را کپی کنید.

### ۲. ربات را ادمین کانال کنید
کانال @IranUnlocked ← Administrators ← Add Admin ← `@IranUnlocked_bot`.
هیچ دسترسی خاصی لازم نیست (همه تیک‌ها را می‌توانید بردارید)؛ فقط باید ادمین باشد تا بتواند عضویت را چک کند.

### ۳. ساخت Worker در Cloudflare
1. وارد https://dash.cloudflare.com شوید (ثبت‌نام رایگان است).
2. **Workers & Pages** ← **Create** ← **Start with Hello World!** ← نام: `iranunlocked-bot` ← **Deploy**.
3. **Edit code** را بزنید، همه کد را پاک کنید و محتوای فایل `worker.js` را بچسبانید ← **Deploy**.

### ۴. متغیرها
در صفحه Worker: **Settings** ← **Variables and Secrets** ← **Add**:

| نام | نوع | مقدار |
|---|---|---|
| `BOT_TOKEN` | Secret | توکن مرحله ۱ |
| `PRIVATE_KEY` | Secret | کل محتوای فایل `private.jwk.json` |
| `WEBHOOK_SECRET` | Secret | مقدار داخل `webhook-secret.txt` |
| `CHANNEL` | Text | `@IranUnlocked` |
| `VALID_DAYS` | Text | `30` |

بعد **Deploy** را بزنید.

### ۵. وصل کردن ربات به Worker
این آدرس را در مرورگر باز کنید (`<subdomain>` همان است که Cloudflare برای حساب شما ساخته):
```
https://iranunlocked-bot.<subdomain>.workers.dev/setup?key=<WEBHOOK_SECRET>
```
اگر `"ok": true` دیدید، تمام است. در ربات `/start` بزنید تا پیام خوش‌آمد بیاید.

## نکته‌ها
- `PRIVATE_KEY` را به هیچ‌کس ندهید؛ هر کس آن را داشته باشد می‌تواند کد فعال‌سازی بسازد.
- کلید عمومی متناظر داخل `app/.../core/Activation.kt` است؛ اگر کلید را عوض کنید، باید برنامه را هم با کلید عمومی جدید منتشر کنید.
- آدرس workers.dev فقط باید برای سرورهای تلگرام در دسترس باشد؛ کاربران ایرانی مستقیم به آن وصل نمی‌شوند.

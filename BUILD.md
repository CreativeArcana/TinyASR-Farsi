# ساخت نسخهٔ آزمایشی

برای اجرای آماده، [راهنمای نصب](README.md) را ببینید. برای ساخت، ابتدا موتور و مدل‌های همان نسخه را از مخزن اصلی دریافت کنید.

```sh
git clone --filter=blob:none --no-checkout https://github.com/dkaraush/tinyasr.git upstream
git -C upstream sparse-checkout set --no-cone '/*' '!/models/*' '/models/fa.tzf.gz' '/models/silero_vad.onnx.gz' '/models/tinypar.tpar.gz'
git -C upstream checkout --detach c2e03f26442ab2e4b9e14c3919a85eede2f86d84
```

برای وب، با Node.js دستور `node persian/build.cjs` را اجرا کنید. فایل خروجی `TinyASR-Farsi.html` است. برای به‌روزرسانی سایت، آن را در `docs/index.html` کپی کنید.

برای اندروید، از PowerShell 7 روی ویندوز، Rust پایدار، JDK 17، Android SDK 36، Build Tools 36.0.0 و NDK r27c استفاده کنید. مسیرهای زیر را مطابق سیستم خودتان تغییر دهید. امضای آزمایشی از کلید پیش‌فرض اندروید در پوشهٔ کاربر استفاده می‌کند.

```powershell
rustup target add aarch64-linux-android
./android/build.ps1 -Sdk 'C:\Android\Sdk' -Ndk 'C:\Android\Sdk\ndk\27.2.12479018' -Jdk 'C:\Java\jdk-17'
```


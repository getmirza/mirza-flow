# کیبرد میرزا: تغییر از راه دور با سند امضاشده

منبع: طرح «تغییر محصول بدون نسخه‌ی تازه» (مالک، ۲۶ آذر ۱۴۰۵)، گام ۱ و بخش استیکرِ گام ۲.
کد: `fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/` در `MirzaRemoteDoc.kt` (امضا و سرآیند)،
`MirzaPacks.kt` (ذخیره، محافظ خرابی، فهرست خاموش)، `MirzaPackPolicy.kt` (نشانی‌ها و فهرست کلیدها)،
`MirzaStickerPacks.kt` (بسته‌ی استیکر) و `dictation/.../RemoteFlags.kt` (پرچم‌ها و متن‌ها).
آزمون‌ها: `MirzaRemoteDocTest`، `MirzaStickerPacksTest`، `MirzaRemoteSwitchTest`، `MirzaPacksTest`، `RemoteFlagsTest`.

هنوز چیزی روی سایت منتشر نشده است. انتشار فقط با «منتشر کن» مالک.

## ۱. چه چیزی بدون نسخه‌ی تازه عوض می‌شود

| چیز | کجا | کلید |
|---|---|---|
| خاموش و روشن کردن دیکته‌ی آنلاین | تنظیم یا فهرست خاموش | `dictation_online` |
| خاموش و روشن کردن کارهای ردیف «میرزا» (مرتب کن، لحن، ترجمه، فهرست) | تنظیم یا فهرست خاموش | `rewrite` |
| خاموش و روشن کردن تایپ لغزشی | تنظیم یا فهرست خاموش | `swipe` |
| خاموش و روشن کردن پایان خودکار دیکته با سکوت (کارت ۱۴۱) | تنظیم یا فهرست خاموش | `dictation_end_on_silence` |
| خاموش و روشن کردن استیکرها (استیکرهای داخلی، بسته‌های دانلودی و دانلود بسته) | تنظیم یا فهرست خاموش | `stickers` |
| خاموش و روشن کردن همه‌ی بسته‌های محتوا | تنظیم یا فهرست خاموش | `packs` |
| توقف بررسی خودکار نسخه (۷ روز) | تنظیم یا فهرست خاموش | `update_check` |
| خاموش و روشن کردن همگام‌سازی سنجاق‌ها (متن‌ها و ایموجی‌های سنجاق‌شده بین دستگاه‌های کاربر) | تنظیم یا فهرست خاموش | `clipboard_sync` |
| خاموش و روشن کردن نگه‌داری تنظیمات کیبورد روی حساب (پیشنهاد «استفاده از تنظیمات حسابم» و ذخیره‌ی تغییرها) | تنظیم یا فهرست خاموش | `settings_sync` |
| هشدار دقیقه‌ی مانده (پیش‌فرض ۱۰، بازه ۱ تا ۱۲۰) | تنظیم | `low_minutes` |
| هشدار روزهای آخر بسته (پیش‌فرض ۳، بازه ۱ تا ۳۰) | تنظیم | `plan_low_days` |
| فاصله‌ی بررسی تنظیم و بسته‌ها به ساعت (پیش‌فرض ۶، بازه ۱ تا ۱۶۸) | تنظیم | `check_hours` |
| متن شش پیام: تمام شدن زمان، «وارد نشده‌اید»، پیشنهاد دانلود مدل، خاموش بودن دیکته، خاموش بودن ردیف «میرزا»، خطای سرور | تنظیم، بخش `texts` | `no_credit`، `signed_out`، `suggest_download`، `dictation_off`، `rewrite_off`، `server_error` |
| بسته‌ی استیکر تازه، نسخه‌ی تازه‌ی یک بسته، پس گرفتن بسته | فهرست بسته‌ها | `stickers` |
| جدول‌های موجود (واژه‌نامه، نیم‌فاصله، واژه‌ی بعدی، متن‌های ایرانی، مدل واژه‌ی بعدی) | فهرست بسته‌ها، مثل قبل ولی امضاشده | — |
| اجرای تدریجی، آزمون دوگروهی، هدف‌گیری زبان و اشتراک و نسخه‌ی برنامه | سرآیند هر سند | — |

هر کلید یک پیش‌فرض داخلی دارد. کلید ناشناخته نادیده گرفته می‌شود. مقدار بد (نوع غلط یا بیرون از بازه) فقط همان
کلید را رد می‌کند: پیش‌فرض همان کلید به کار می‌رود و بقیه‌ی سند اعمال می‌شود.

کلیدی که نسخه‌ی فعلی برنامه نمی‌شناسد گم نمی‌شود. فهرست خاموش همه‌ی نام‌ها را نگه می‌دارد و نسخه‌ای که آن ویژگی
را دارد از اولین شروعش آن را خاموش می‌بیند. سند تنظیم را هم نسخه‌ی تازه‌ی برنامه در اولین بررسی بعد از
به‌روزرسانی دوباره می‌خواند، حتی با همان سریال.

## ۲. سه سند و نشانی‌شان

| سند | نشانی (پایدار) | نشانی (آزمایشی، فقط ساخت بتا و پیش از پایدار) |
|---|---|---|
| تنظیم | `https://getmirza.ir/app/keyboard-full/remote/settings.json` | `https://getmirza.ir/app/beta/keyboard-full/remote/settings.json` |
| فهرست بسته‌ها | `https://getmirza.ir/app/keyboard-full/remote/packs.json` | `https://getmirza.ir/app/beta/keyboard-full/remote/packs.json` |
| فهرست خاموش | `https://getmirza.ir/app/keyboard-full/remote/kill.json` | `https://getmirza.ir/app/beta/keyboard-full/remote/kill.json` |

روی دیسک: `mirza-web/downloads/keyboard-full/remote/` و `mirza-web/downloads/beta/keyboard-full/remote/`.
فایل‌های خود بسته‌ها مثل قبل در پوشه‌ی `packs/` می‌مانند.

نسخه‌های پیش از این کار فایل‌های بی‌امضای قدیمی را می‌خوانند (`packs/manifest.json`). آن فایل‌ها را پاک نکن و
دست نزن؛ این نسخه آن‌ها را نمی‌خواند و نسخه‌های قدیمی فایل‌های تازه را نمی‌خوانند.

**پیش‌نیاز یک‌باره روی سرور وب (هنوز انجام نشده):** `mirza-web/downloads.conf` فقط نام‌های مشخص را می‌دهد. این دو
قاعده باید اضافه و کانتینر `mirza-downloads` دوباره بارگذاری شود:

```nginx
location ~ ^/app/(beta/)?keyboard-full/remote/(settings|packs|kill)\.json$ {
    add_header Cache-Control "no-cache";
    add_header X-Content-Type-Options nosniff;
    try_files $uri =404;
}
location ~ "^/app/(beta/)?keyboard-full/packs/stickers-[a-z0-9_-]{1,40}-[0-9]+\.zip$" {
    add_header X-Content-Type-Options nosniff;
    add_header Cache-Control "public, max-age=31536000, immutable";
    try_files $uri =404;
}
```

## ۳. قالب فایل و امضا

```json
{"format": 2, "docs": [{"signed": "<متن JSON>", "sig": "<base64>"}]}
```

- `signed` یک متن JSON است که به شکل رشته حمل می‌شود. `sig` امضای ECDSA P-256 با SHA-256 (قالب DER، به base64)
  روی **همان بایت‌های UTF-8 رشته‌ی `signed`** است. هیچ طرف پیش از بررسی، JSON را دوباره نمی‌نویسد.
- متن امضاشده: `doc` (یکی از `settings`، `packs`، `kill`)، `serial`، `issued_at`، `expires_at`،
  `app {min_code, max_code}`، `rollout {percent, salt}`، `variants`، `when {lang, plan}` و `body`.
- `serial`: فقط عدد بالاتر پذیرفته می‌شود. ابزار امضا زمان فعلی (ثانیه) را می‌گذارد.
- `docs` می‌تواند چند سند داشته باشد (حداکثر ۸). گوشی **اولین** سندی را برمی‌دارد که برای خودش است (نسخه‌ی
  برنامه، زبان، اشتراک، سهم اجرای تدریجی، منقضی‌نشده). اجرای تدریجی همین است: سند تازه با درصد کم، و بعد از آن
  سند قبلی برای بقیه.
- فایل بی‌امضا، امضای بد، کلید دیگر، سند منقضی، سریال پایین‌تر، شکل غلط یا بزرگ‌تر از ۶۴ کیلوبایت: رد می‌شود و
  تنظیم سالم قبلی می‌ماند. رویداد: `full_settings_rejected` یا `full_remote_rejected` با علت.
- سند منقضی فقط هنگام **دریافت** رد می‌شود. تنظیمی که گوشی قبلاً پذیرفته با گذشتن تاریخ پاک نمی‌شود (گوشی
  بی‌اینترنت همان را نگه می‌دارد). ولی نصب تازه سند منقضی را نمی‌گیرد: بدون تنظیم، بدون فهرست خاموش و بدون بسته
  می‌ماند. پس **هر سه سند را پیش از انقضا دوباره امضا کن** (پیش‌فرض ۱۸۰ روز). بررسی دوره‌ای:
  `sign-remote.py verify <فایل> --doc <نام> --min-days-left 30` اگر کمتر از ۳۰ روز مانده باشد خطا می‌دهد.
- سهم هر نصب: `sha256(شناسه‌ی نصب + "\n" + salt)`، چهار بایت اول، باقی‌مانده بر ۱۰۰. اگر کمتر از `percent` بود سند
  برای آن نصب است. گروه آزمون دوگروهی همین است با نمک `salt + "/variant"`. شناسه‌ی نصب از گوشی بیرون نمی‌رود.

بدنه‌ی تنظیم:

```json
{"format": 1,
 "switches": {"rewrite": true, "swipe": true},
 "numbers": {"low_minutes": 10, "plan_low_days": 3},
 "texts": {"no_credit": {"fa": "…", "en": "…"}},
 "variants": {"b": {"numbers": {"low_minutes": 20}}}}
```

بدنه‌ی فهرست خاموش: `{"off": ["rewrite", "stickers"]}`. بدنه‌ی فهرست بسته‌ها همان `{"format": 1, "packs": [...]}`
قبلی است (`keyboard/UPDATES.md`، بخش ۷)؛ بسته‌ی استیکر `"name": "stickers"` و یک `"id"` هم دارد.

**کلیدها.** برنامه دو کلید عمومی را می‌پذیرد (`MirzaRemoteDoc.KEYS`): اصلی و یدک. کلیدهای خصوصی روی میزبان امضا
هستند، نه روی سرور وب و نه در گیت:
`~/.mirza/signing/remote-p256.pem` (اصلی) و `~/.mirza/signing/remote-p256-spare.pem` (یدک).
کلید یدک را به جای امن دیگری ببر و از این میزبان پاک کن. اگر کلید اصلی لو رفت یا گم شد، با کلید یدک امضا کن و در
نسخه‌ی بعدی برنامه کلید اصلی را عوض کن. اگر هر دو از دست بروند فقط نسخه‌ی تازه‌ی برنامه راه دارد.

## ۴. ابزار

```
fullkeyboard/scripts/sign-remote.py sign   --doc settings --body body.json --out settings.json
fullkeyboard/scripts/sign-remote.py verify settings.json --doc settings --install <شناسه‌ی نصب> --code 160
fullkeyboard/scripts/sign-remote.py pub
```

`sign` شکل بدنه را هم بررسی می‌کند و فایل خروجی را پیش از نوشتن دوباره می‌خواند. `verify` همان قاعده‌های برنامه را
اجرا می‌کند و می‌گوید هر نصب کدام سند و کدام گروه را می‌گیرد. نام کلیدها و بازه‌ی عددها را فقط برنامه می‌داند
(`MirzaPackPolicy.SETTINGS`، `RemoteFlags`)؛ پیش از انتشار با جدول بخش ۱ مقایسه کن.

## ۵. انتشار تنظیم

پوشه‌ی کار: `D = mirza-web/downloads/keyboard-full/remote` (برای ساخت آزمایشی: `beta/keyboard-full/remote`).

1. بدنه‌ی تازه را در `body.json` بنویس. نتیجه: فایلی با `"format": 1`.
2. فایل فعلی سایت را یک بار، پیش از شروع این تغییر، کنار بگذار: `cp $D/settings.json settings.base.json`.
   نتیجه: «فایل پایه» داری. (در اولین انتشار فایلی نیست؛ `--fallback` را نگذار. نصب‌های بیرون از سهم پیش‌فرض‌های داخلی را دارند.)
3. امضا کن برای ۱ درصد:
   `sign-remote.py sign --doc settings --body body.json --percent 1 --salt <نام-این-تغییر> --fallback settings.base.json --out settings.new.json`
   نتیجه: فایل دو سند دارد؛ سند تازه برای ۱ درصد و سند پایه برای بقیه.
4. بررسی کن: `sign-remote.py verify settings.new.json --doc settings`. نتیجه: خط آخر `OK` است.
5. جایگزین کن: `chmod 644 settings.new.json && mv settings.new.json $D/settings.json`. نتیجه: نشانی بخش ۲ فایل تازه را می‌دهد.
6. صبر کن و رویدادها را ببین (`full_typing_daily` با `remote_serial`، `remote_variant`، `remote_reverted`؛ و
   `full_settings_rolled_back`). گوشی‌ها هر `check_hours` ساعت (پیش‌فرض ۶) نگاه می‌کنند.
7. گام بعد: گام ۳ تا ۶ را با `--percent 10`، بعد `50`، بعد `100` تکرار کن؛ هر بار با **همان `--salt`** و همان
   `--fallback settings.base.json`. نتیجه: نصب‌های گام قبل در گام بعد هم هستند. در ۱۰۰ درصد `--fallback` لازم نیست.

## ۶. بازگشت

1. بدنه‌ی قبلی را با سریال تازه و ۱۰۰ درصد امضا کن:
   `sign-remote.py sign --doc settings --body old-body.json --out settings.new.json`
   (بدنه‌ی قبلی درون `settings.base.json` در رشته‌ی `signed`، زیر `body` است.)
2. گام ۴ و ۵ بخش ۵ را انجام بده. نتیجه: هر گوشی در نگاه بعدی به محتوای قبلی برمی‌گردد.

برگرداندن خود فایل پایه کافی نیست: سریالش پایین‌تر است و گوشی‌هایی که سند تازه را گرفته‌اند آن را رد می‌کنند.

**محافظ خرابی.** شروع فقط وقتی شمرده می‌شود که کیبرد برای اولین بار در آن اجرا روی صفحه بیاید (باز شدن صفحه‌ی
مدل‌ها یا کار پس‌زمینه شمرده نمی‌شود). اگر کیبرد ۵ ثانیه بعد هنوز زنده باشد، تنظیم تازه تأیید می‌شود. اگر بعد از
یک تنظیم تازه دو بار پشت‌هم کیبرد روی صفحه بیاید و پیش از ۵ ثانیه بمیرد، در شروع سوم
خود گوشی به تنظیم سالم قبلی برمی‌گردد (`full_settings_rolled_back`) و آن سریال را دیگر نمی‌گیرد. فهرست خاموش زیر
این محافظ نیست.

## ۷. خاموش کردن فوری یک ویژگی

1. بدنه را بنویس: `{"off": ["rewrite"]}` (نام‌ها از جدول بخش ۱).
2. `sign-remote.py sign --doc kill --body kill-body.json --out kill.new.json`
3. `sign-remote.py verify kill.new.json --doc kill`. نتیجه: `OK`.
4. `chmod 644 kill.new.json && mv kill.new.json $D/kill.json`.
5. نتیجه: هر گوشی با باز شدن کیبرد و حداکثر تا یک ساعت بعد آن ویژگی را خاموش می‌کند، هرچه تنظیم بگوید.
6. برای روشن کردن دوباره: همین گام‌ها با `{"off": []}`.

## ۸. بسته‌ی استیکر

پوشه‌ی بسته همان چیدمان بسته‌ی داخلی (`assets/stickers/<id>/`) را دارد:

```
stickers.json   {"id", "version", "title": {"fa", "en"}, "items": [{"id", "file", "fa", "en", "tags": [..]}]}
<file>          هر تصویر: webp یا png، حداکثر ۵۱۲×۵۱۲ و ۲۰۰ کیلوبایت
```

این قاعده‌ی تصویر یک جا در کد است (`MirzaStickerPacks.image`) و برای استیکر داخلی و دانلودی یکی است.
سقف‌ها: ۲۰۰ تصویر، ۸ مگابایت در کل. شناسه و نام فایل فقط حروف کوچک لاتین، رقم، `-` و `_`.

1. فایل فشرده بساز، بدون پوشه: `cd <پوشه‌ی بسته> && zip -j ../stickers-<id>-<version>.zip *`
2. فایل را در `mirza-web/downloads/keyboard-full/packs/` بگذار (نام تازه؛ فایل منتشرشده هرگز عوض نمی‌شود).
3. در بدنه‌ی فهرست بسته‌ها یک مدخل اضافه کن:
   `{"name": "stickers", "id": "<id>", "version": <version>, "url": "https://getmirza.ir/app/keyboard-full/packs/stickers-<id>-<version>.zip", "size_bytes": <stat -c %s>, "sha256": "<sha256sum>", "min_version_code": <کد اولین نسخه‌ای که استیکر دارد>}`
   همه‌ی مدخل‌های قبلی را نگه دار: هر بسته‌ای که از فهرست حذف شود از گوشی‌ها هم پاک می‌شود.
4. امضا، بررسی و جایگزینی: مثل بخش ۵ با `--doc packs` و فایل `packs.json`.
5. نتیجه: گوشی روی وای‌فای بسته را می‌گیرد، با چکیده‌ی فهرست امضاشده و قاعده‌های بالا می‌سنجد و در
   `files/packs/sticker/<id>/` می‌گذارد. صفحه‌ی استیکر آن را از `MirzaStickerPacks.installedDirs(context)` می‌گیرد.
6. پس گرفتن: مدخل را حذف کن یا نسخه‌ی پایین‌تر را فهرست کن و دوباره امضا کن.

## ۹. آزمون روی شبیه‌ساز (فقط ساخت دیباگ)

ساخت دیباگی که نشانی آزمون دارد کلید آزمون را هم می‌پذیرد (`mirza/src/test/resources/remote/TEST-ONLY-p256.pem`)؛
ساخت انتشار هرگز.

1. پوشه‌ای بساز با `remote/settings.json`، `remote/packs.json`، `remote/kill.json` و `packs/`. سندها را با
   `--key fullkeyboard/mirza/src/test/resources/remote/TEST-ONLY-p256.pem` امضا کن.
2. `python3 -m http.server 8765` در آن پوشه.
3. `adb shell run-as app.getmirza.keyboard.full sh -c 'echo http://10.0.2.2:8765/ > files/packs_test_url'` و بعد برنامه را ببند.
4. کیبرد را باز کن. نتیجه: فهرست خاموش و تنظیم خوانده می‌شود و ویژگی خاموش‌شده در ورودی بعدی کار نمی‌کند.
5. بعد از آزمون فایل `packs_test_url` را پاک کن.

این آزمون روی شبیه‌ساز هنوز اجرا نشده است.

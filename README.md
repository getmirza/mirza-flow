# Mirza Qalam (Android)

Persian dictation for any app. Speech streams to Mirza, comes back as clean
typed text, and is inserted into whatever field is focused.

Two modes:

- **Floating bubble (primary, Wispr Flow style).** The user keeps their own
  keyboard. `FlowAccessibilityService` sees when an editable field is focused
  and `FlowBubbleService` shows a draggable mic bubble over the app. Tap to
  start/stop, or hold to talk. Text goes in via `ACTION_SET_TEXT`; if the app
  rejects it, via clipboard + `ACTION_PASTE`; if that fails, it stays on the
  clipboard. Needs overlay ("draw over other apps") and accessibility
  permissions. Sideloaded APKs on Android 13+ must first allow "restricted
  settings" in App info before the accessibility switch can be turned on.
- **Mirza keyboard (alternative).** An IME with a Persian layout and a
  hold-to-talk key.

## How it works

1. Hold the mic key → 16 kHz mono PCM streams to
   `WS /api/ai/v1/transcribes/realtime` (Soniox, live partials shown).
2. Release → `{"type":"end"}`; final transcript arrives.
3. `POST /api/ai/v1/dictation/cleanup` turns it into typed text (personal
   vocabulary applied server-side) → `commitText` into the field.
4. If cleanup fails, the raw transcript is inserted so nothing is lost.

Auth: the user signs in with their own Mirza account on the real
`getmirza.ir/auth/sign-in` page inside a WebView (OTP, passkey, Google all
work). On landing at `/dashboard`, the USSO `usso-access-token` /
`usso-refresh-token` cookies are copied to app-private prefs (no backup) and
the WebView cookies are wiped. Requests use `Authorization: Bearer <access>`;
the ~10-minute access token is renewed with `POST sso.getmirza.ir/api/sso/v1/auth/refresh`
(`{"refresh_token"}`, non-browser User-Agent so tokens come back in the body).
Usage is billed to the signed-in account.

## Code

- `DictationController` — UI-free state machine (unit-tested).
- `FlowAccessibilityService` — tracks the focused editable field; inserts text.
- `FlowBubbleService` — overlay mic bubble; drives `DictationController`.
- `TextSplice` — where dictated text goes and its spacing (unit-tested).
- `FlowKeyboardService` — the IME: Persian layout, ZWNJ key, mic key.
- `MicRecorder` — AudioRecord → PCM frames.
- `MirzaApi` — OkHttp REST + WebSocket.
- `SetupActivity` — sign-in, mic, overlay and accessibility permissions,
  bubble toggle, optional keyboard setup, try it.

## Build

Builds run on `uln` (no local builds). Requires JDK 17+, Android SDK 36.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## Public release

On uln, from this repo: `scripts/publish-release.sh origin/main [min_version]`. It builds a release-signed APK
and writes it to `mirza-web/downloads/` (served at `https://getmirza.ir/app/` by the `downloads` service in
`mirza-web/compose.yml`): `mirza-qalam-<version>.apk`, `mirza-qalam.apk` (latest) and `latest.json`.
ai-toolkit `GET /api/ai/v1/dictation/config` reads `latest.json`, so the in-app update dialog picks the new
version up within a minute; no backend deploy is needed per release.

The top `CHANGELOG.md` section is shown to users in that dialog: write it in plain Persian from the user's
side, with no technical terms (rules at the top of `CHANGELOG.md`). To refresh only the notes of the
version already published, without rebuilding: `scripts/publish-release.sh --notes-only`.

## Store build of the keyboard app (Cafe Bazaar, Myket)

The stores update apps themselves and reject apps that install packages. The keyboard has one build type per store,
`bazaar` and `myket`, so each store's in-app payment is built and checked on its own (owner, 2026-11-14). Both have no
in-app updater, no `REQUEST_INSTALL_PACKAGES`, no update receiver, never the test channel, and `BuildConfig.STORE` set
to the store; same package name (`app.getmirza.keyboard`) and signing key as the site build. On uln:
`scripts/build-store-keyboard.sh <bazaar|myket> [git-ref]`. It runs the tests, builds, checks the finished APK
(permissions, receiver, store mark, package, version) and writes
`~/store-builds/keyboard/<store>/<version>/mirza-keyboard-<store>-<version>.apk` plus its `.sha256`. It publishes nothing.
The Myket build reads its public app key from `myketRsaKey` in `~/.gradle/gradle.properties` (or Gradle's `-P`/environment
property forms); the script stops before building when the key is absent or empty.
Store rules and owner tasks: `docs/STORE_RELEASE_PLAN_2026-11.md` in the hub.

## CI

`.github/workflows/build-apk.yml` runs on every push to `main` (and manually):
unit tests, lint, debug APK, then sends the APK to the admin chat through
mirza-bot `POST /api/bot/v1/releases/artifact`. Set the repository secret
`RELEASE_NOTIFY_API_KEY` to the same value as in `mirza-bot/.env`. Without
it, the APK is still kept as a workflow artifact for 14 days.

## Not yet

- Release signing and Bazaar/Myket listing.
- iOS (keyboard extensions cannot use the microphone).

## امضای نسخهٔ release

کلید و رمز امضا هرگز داخل مخزن نیستند. فایل `~/.mirza/signing/qalam.properties` (دسترسی `600`، پوشه `700`) شامل
`storeFile`، `storePassword`، `keyAlias` و `keyPassword` است؛ نمونه در `signing.properties.example`. مسیر دیگر را با
متغیر `MIRZA_SIGNING_PROPERTIES` می‌توان داد. اگر فایل نباشد، build release بدون امضا ساخته می‌شود و build نمی‌شکند.
CI فقط debug می‌سازد و کلید نمی‌خواهد.

**نسخهٔ پشتیبان کلید `mirza-release.jks` و رمزش را جدا از سرور نگه دارید.** با گم‌شدن کلید، نسخهٔ جدید روی نصب‌های فعلی
به‌روزرسانی نمی‌شود.

## ردیابی درخواست

هر درخواست به هاست‌های میرزا (`getmirza.ir`، `uln.me`) هدر `X-Trace-ID` (UUID7) می‌گیرد، همان قرارداد سرویس‌های
بک‌اند. هاست‌های بیرونی (مثل دانلود مدل) هرگز آن را نمی‌گیرند. کد: `Tracing.kt`.

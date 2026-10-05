# Mirza Flow (Android keyboard)

Persian keyboard with hold-to-talk dictation. Speech streams to Mirza, comes
back as clean typed text, and is inserted into whatever field is focused.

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
- `FlowKeyboardService` — the IME: Persian layout, ZWNJ key, mic key.
- `MicRecorder` — AudioRecord → PCM frames.
- `MirzaApi` — OkHttp REST + WebSocket.
- `SetupActivity` — API key, mic permission, enable/select keyboard, try it.

## Build

Builds run on `uln` (no local builds). Requires JDK 17+, Android SDK 36.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

## CI

`.github/workflows/build-apk.yml` runs on every push to `main` (and manually):
unit tests, lint, debug APK, then sends the APK to the admin chat through
mirza-bot `POST /api/bot/v1/releases/artifact`. Set the repository secret
`RELEASE_NOTIFY_API_KEY` to the same value as in `mirza-bot/.env`. Without
it, the APK is still kept as a workflow artifact for 14 days.

## Not yet

- Release signing and Bazaar/Myket listing.
- iOS (keyboard extensions cannot use the microphone).

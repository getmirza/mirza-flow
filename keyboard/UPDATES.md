# Updates of the Mirza keyboard (`app.getmirza.keyboard`; until 1.0.25 `app.getmirza.keyboard.full`)

**One app (owner, 27 Nov).** From versionCode 37 the full keyboard has the voice keyboard's id and installs over it.
Voice keyboard installs (0.3.x) read only `app/beta/keyboard/latest.json`; this app reads the `keyboard-full` lists
below. So while voice installs exist, a release goes to **both** lists: the `keyboard-full` list (section 6) and the
voice list `app/beta/keyboard/latest.json` (the same APK; the voice updater accepts any higher version of the same
package). Writing either list is a release step and needs the owner's «منتشر کن». The keyboard is declared under the voice
keyboard's class name (`app.getmirza.qalam.FlowKeyboardService`), so Android keeps it enabled and selected across
the update (MirzaKeepsVoiceKeyboardIdTest; emulator, 27 Nov). Keep that name: renaming it drops the keyboard for everyone.

Work packages U1 (spec rows ر۳–ر۷), U2 (ر۱, content packs: section 7) and U3 (ر۲, ر۴: sections 8, 9 and the store row below). Code: `fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/`
`MirzaUpdatePolicy.kt` (decisions, plain Kotlin), `MirzaUpdates.kt` (updater, install session, worker, receiver),
`MirzaUpdateBar.kt` (the top bar's chip), `MirzaUpdateActivity.kt` (permission, install start, «تازه‌ها»).
Tests: `MirzaUpdatePolicyTest`, `MirzaUpdatesTest`, `MirzaUpdateChipTest` (lines in `keyboard/SPEC_TESTS.md`).

The voice keyboard (`app.getmirza.keyboard`) and Qalam (`app.getmirza.qalam`) keep their own updater
(`dictation/.../AppUpdater.kt`) unchanged. Nothing in this file has been published yet.

## 1. Addresses

The full keyboard reads only its own lists, beside the voice keyboard's (`app/beta/keyboard/`) and Qalam's
(`app/`, `app/beta/`):

| Build | Reads | APK files next to the list |
|---|---|---|
| Site build (`updateChannel` stable, default) | `https://getmirza.ir/app/keyboard-full/latest.json` | `https://getmirza.ir/app/keyboard-full/mirza-keyboard-<versionName>.apk` |
| Test build (`-PupdateChannel=beta`) | the line above, then `https://getmirza.ir/app/beta/keyboard-full/latest.json`; the higher `version_code` wins, the public list on a tie | `https://getmirza.ir/app/beta/keyboard-full/mirza-keyboard-<versionName>.apk` |
| Site build of an account with the alpha switch (server: `DICTATION_ALPHA_USERS`, `GET /dictation/developer` → `alpha_updates`; owner, 28 Dec 2026) | the lines above, then `https://getmirza.ir/app/beta/keyboard-full/alpha.json` | `https://getmirza.ir/app/beta/keyboard-full/mirza-keyboard-<versionName>.apk` |
| Store build (`-Pstore=bazaar` or `-Pstore=myket`, U3) | the site list; the chip opens the store page; it never downloads or installs. The build adds `fullkeyboard/mirza/src/store/AndroidManifest.xml`: no `REQUEST_INSTALL_PACKAGES`, no `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, no installer receivers. Packs and remote settings (sections 7, 8) work as in the site build | — |
| Debug build with a test address (emulator test, section 5) | only that address | only from that address's own origin |

Only `https://getmirza.ir/app/keyboard-full/<file>.apk` and `https://getmirza.ir/app/beta/keyboard-full/<file>.apk`
are trusted: https, exactly that host, no port, user, query or fragment, a path in normal form (no `..`, `//` or
`%`-escapes). A kept offer is checked against these rules again on every use (wave 2b review, U-2). A release build ignores the test address
and refuses any other host (`MirzaUpdatePolicyTest.only getmirza ir apk addresses are trusted, a test address only in a debug build`).
On disk, the site's folder is `mirza-web/downloads/` (served at `/app/` by the `downloads` container), so the full
keyboard's files go to `mirza-web/downloads/keyboard-full/` and `mirza-web/downloads/beta/keyboard-full/`.

Wave 2b review (U-1, U-2), what else protects the install:

- No redirect is followed, for the list or the APK (`followRedirects(false)`): a 3xx answer is no list, and for the
  APK a refused download (`reason=redirect`).
- Caps: a list answer above 64 KB is not read; an APK above 150 MB is never offered; the download stops as soon as it
  passes the listed `size_bytes`. One list request may take 30 s in all, one APK request 15 min (a cut one resumes).
- The downloaded file is named by version and SHA-256 (`qalam-<code>-<sha256>.apk`), and it is "ready" only for the
  offer it was checked against: a list refresh during the download makes another offer, and the old bytes are never
  that offer's file.
- Before Android gets anything, Android's own reading of the APK (`getPackageArchiveInfo`) must name this app and
  exactly the listed `version_code`, above the running one (Android itself would accept an equal code). The bytes
  are hashed while they are written into the install session; a size or SHA-256 that is not the list's abandons the
  session. Right before the commit the offer must still be the same, and for a silent try the keyboard still away.
  Android's signature check stays the last word.
- Android's reading of the APK is also done right after the download. A build that fails it, or whose SHA-256 is
  wrong, or that came through a redirect, or longer than listed, is refused for good (`refused_key`): the chip does
  not offer it and the same list does not bring it back; another build (another digest) is news again. A file that
  came short can be tried again.
- Second review (R5–R7, R9): a session that can install without Android's own screen is committed only while the
  keyboard is not on screen, also after the person's tap; a tap that finds the keyboard back (Back pressed during the
  copy) is kept and applied at the next close. On the prompt route Android shows its own screen, so the tap goes
  ahead. A new offer's download replaces the old one's queued or running work; every state change and file deletion
  belongs to one build (version + SHA-256); up to 8 refused builds are remembered. The installer's session id is
  known before its commit, terminal answers end it, and answers are handled one at a time. Start-up cleanup, the
  readiness check when the keyboard closes and the installer's answers run on the update thread. The settings check
  and the permission page send no usage event in private mode. «میرزا به‌روز شد» counts as seen only from a frame
  drawn with it on screen.
- Notes and version names are cut (2000 and 40 characters) and lose control and formatting characters.
- Answers from Android's installer count only for the session they belong to.

## 2. The JSON contract (`latest.json`)

```json
{
  "latest_version": "1.0.18-alpha19",
  "version_code": 19,
  "update_url": "https://getmirza.ir/app/keyboard-full/mirza-keyboard-1.0.18-alpha19.apk",
  "size_bytes": 41234567,
  "sha256": "<64 lowercase hex characters of the APK's SHA-256>",
  "min_sdk": 26,
  "forced": false,
  "min_version_code": 0,
  "changelog": "• one short Persian line per change",
  "commit": "abc1234"
}
```

| Field | Required | Meaning |
|---|---|---|
| `latest_version` | yes | The version name the person sees. Never compared. |
| `version_code` | yes | Decides "newer": offered only when it is above the running `versionCode`. |
| `update_url` | yes | The APK. Must match `https://getmirza.ir/<path>.apk`, else the version is ignored. |
| `size_bytes` | yes | The APK's size; the download is refused when it differs. |
| `sha256` | yes | The APK's SHA-256; the download is refused when it differs. A version without size or SHA-256 is never offered. |
| `min_sdk` | no (0) | The lowest Android API level the version runs on; phones below it are not offered it. |
| `forced` | no (false) | Security problem or server incompatibility only (spec ر۵): the chip has no «بستن». Typing is never blocked. |
| `min_version_code` | no (0) | Versions below it treat this version as forced. |
| `changelog` | no | The notes for «تازه‌ها» and the settings dialog. Plain Persian, no markdown. |
| `commit`, `stable_url` | no | Ignored by the app (the voice keyboard's script writes them). |

`min_version` (a name, used by Qalam) is not read: version names like `1.0.16-alpha17` do not compare as numbers.

## 3. What the app does

1. **Check.** At keyboard open, in the background, at most every 4 hours (`MirzaUpdatePolicy.CHECK_EVERY_MS`), never
   before the first unlock after a restart, never on a key press. «بررسی به‌روزرسانی» in the settings page checks at
   once; when no list answered it says «بررسی نشد؛ اتصال اینترنت را ببینید و دوباره بزنید.», never "you have the latest".
2. **Download.** By itself only on an unmetered network (Wi-Fi); on any network after the person's tap or for a forced
   version. WorkManager (`MirzaUpdateWorker`): goes on after the keyboard closes or the process dies, resumes a cut
   download with HTTP Range (`UpdateFetcher`, shared with the voice keyboard), checks size and SHA-256.
3. **Install.** The session asks Android for no user action (`setRequireUserAction(USER_ACTION_NOT_REQUIRED)`).
   Without a tap the app commits it only on the silent route (below), only after the keyboard closed and stayed
   closed for 10 seconds, at most 3 tries per version. Otherwise the chip waits for the person's tap, and Android's
   own «نصب» screen opens.
4. **Top bar (ر۷).** When the keyboard opens and no key has been pressed: «نسخهٔ تازهٔ میرزا آماده است» with
   «به‌روزرسانی» (or the download's progress). Order in the bar: word suggestions while typing, then the clipboard's
   chip (a fresh copy is about what the person is doing now, and it lasts 2 minutes), then the update chip, then the
   buttons. «بستن» keeps that version's chip away until the next version (spec ر۷); a forced one has no «بستن». After a silent install: «میرزا به‌روز شد» with «تازه‌ها»,
   once. The chip lives in the keys' top bar; the voice screen has no top bar, so a person who stays in voice mode sees
   it only in the settings page.
5. **Events** (usage reporting, no text): `full_update_found`, `full_update_downloaded`, `full_update_install_started`
   (`route` silent or prompt), `full_update_installed` (`from`, `to`, `route`), `full_update_failed` (`stage`
   download or install, `reason`: `sha_mismatch`, `size_mismatch`, `network`, `session`, `needs_tap`, `cancelled`,
   `status_<n>`, `lost`), `full_update_permission_asked`, `full_update_check_manual`.

## 4. When the install needs no tap

From Android's documentation of `PackageInstaller.SessionParams.setRequireUserAction` (read 25 Nov 2026). All must hold:

1. Android 12 (API 31) or newer.
2. The session asks for it (`USER_ACTION_NOT_REQUIRED`; the app always does).
3. The app's target API level is recent enough for the phone: 29 on Android 12, 30 on 13, 31 on 14, 33 on 15, 34 on 16,
   35 on the next one. The full keyboard targets 36, so this holds on every Android version released so far.
4. The installer is updating itself. That holds for a first install from a browser or file manager (side-loaded): the
   app updates itself. It does not hold when another app owns the updates (Android 14+ "update owner", e.g. when it was
   installed from Google Play): then Android asks.
5. The person allowed «نصب از این برنامه» (`REQUEST_INSTALL_PACKAGES`). Android asks this once, at the first update,
   after a plain explanation in `MirzaUpdateActivity`. Nothing asks for it by itself.
6. The manifest declares `UPDATE_PACKAGES_WITHOUT_USER_ACTION` (a normal permission, granted at install).

So: the very first update needs the person: one tap on the chip, then Android's «اجازه» page once. From the second
update on, Android 12+ installs silently. On Android 8–11 every update needs one tap on Android's «نصب» screen.
If a phone asks anyway (a maker's rule, Play Protect), the app notices the request, never pops up a screen by itself,
and from then on waits for a tap (`full_update_failed reason=needs_tap`). Not verified on Samsung or Xiaomi phones or
with Play Protect.

## 5. Emulator test (debug builds only)

1. Build version N (debug), then version N+1 (debug, `versionCode` + 1) to a separate file.
2. Serve a test `latest.json` and the N+1 APK from the host, e.g. `python3 -m http.server 8765` in a folder holding
   `latest.json` (the contract above, `update_url` `http://10.0.2.2:8765/<file>.apk`) and the APK.
3. Install N; tell it the test address (debug builds only):
   `adb shell run-as app.getmirza.keyboard.full sh -c 'echo http://10.0.2.2:8765/latest.json > files/update_test_url'`,
   then `adb shell am force-stop app.getmirza.keyboard.full`.
4. Open a text field with Mirza's keys: the first check runs; the download needs Wi-Fi unless you tap the chip.
5. Remove the address after the test: `adb shell run-as app.getmirza.keyboard.full rm files/update_test_url`.

Seen on 25 Nov 2026 (`qalam-emu`, Android 15, debug builds 18 → 19 → 20, installed first with `adb install`, so no
installer of record):

- 18 → 19: the check and the Wi-Fi download ran at keyboard open; the chip «نسخهٔ تازهٔ میرزا آماده است» /
  «به‌روزرسانی» showed. One tap → the app's explanation → Android's «نصب برنامه‌های ناشناس» page, switch on, back →
  installed with no «نصب» screen; installer of record became the app itself. Next open: «میرزا به‌روز شد» with
  «تازه‌ها» (notes dialog), once.
- 19 → 20 (permission already on): found and downloaded at keyboard open (chip «در حال دریافت نسخهٔ تازه ۲۴٪»; typing
  went on during the download), keyboard closed at 15:48:02, installed at 15:48:11 with no screen at all: the silent
  path. Next open «میرزا به‌روز شد»; a key pressed at once hid it, and it did not come back.
- Settings «بررسی به‌روزرسانی» with the test server stopped: «بررسی نشد؛ اتصال اینترنت را ببینید و دوباره بزنید.»

Debug builds allow plain HTTP only to `10.0.2.2`, `127.0.0.1` and `localhost` (`src/debugUpdates`, added to the debug
variant only); release builds have no such setting.

## 6. Publishing (later, only after the owner's «منتشر کن»)

Not done in U1. Nothing was copied to getmirza.ir and the web server was not changed. Steps for the publish step:

1. On uln, from a clean checkout of the agreed ref: `cd fullkeyboard && ./gradlew :mirza:testDebugUnitTest :mirza:checkReleaseSpeed`
   (test builds add `-PupdateChannel=beta`). The release key is `~/.mirza/signing/qalam.properties`; check the signing
   certificate with `apksigner verify --print-certs` against the build people have installed (Android refuses an
   update signed with another key). Continue only after the speed gate passes. Use the APK whose SHA-256 the gate
   printed. See [SPEED.md](SPEED.md) for the emulator fixture and failure evidence.
   Known block (26 Nov): the gate fails while letters land out of place at 10 taps a second. It stays blocking
   (review of PR #100); the fix is on branch `fix/full-keyboard-fast-typing-order`. Publish only after that fix is
   merged and the gate passes.
2. Folder: `mirza-web/downloads/keyboard-full/` (test builds: `mirza-web/downloads/beta/keyboard-full/`); create it once.
3. Copy the APK there as `mirza-keyboard-<versionName>.apk` (write to a temporary name, then rename).
4. Back up the current `latest.json` to `latest.json.bak`, then write the new one with `jq` from the APK:
   `sha256sum`, `stat -c %s`, `versionName`/`versionCode` from `fullkeyboard/mirza/build.gradle`, the notes from the
   full keyboard's section at the end of `keyboard/CHANGELOG.md`; set `forced` only for a security or server reason.
5. `chmod 644` the APK and `latest.json`; check `https://getmirza.ir/app/keyboard-full/latest.json` answers with the
   new version and the APK's SHA-256 matches.
6. Roll back: restore `latest.json.bak` (versions already installed stay; a lower `version_code` is never offered).

**Alphas:** raise `versionCode` in `fullkeyboard/mirza/build.gradle` for every alpha (only that number decides "newer"; the
public release after the alphas needs a higher one than the last alpha), build with `-PversionSuffix=-alphaN`, then
`scripts/publish-keyboard-alpha.sh <apk> "<notes>"`. Roll back: `cp alpha.json.bak alpha.json` in the beta folder.

`scripts/publish-release.sh` does not know the full keyboard yet; adding `--app keyboard-full` there is a later task.

## 7. Content packs (U2, spec ر۱)

**Signed from the version after 1.2.0-alpha17.** The manifest, the settings and the new kill list are signed documents at new
addresses (`keyboard-full/remote/packs.json`, `settings.json`, `kill.json`); an unsigned file is refused. The format,
the keys, rollout, the crash guard, sticker packs and the publishing steps are in `keyboard/REMOTE_CONFIG.md`
(Persian). The manifest's body is the format below; versions up to alpha17 keep reading the unsigned
`packs/manifest.json`, so that file stays on the site as it is. Where sections 7 to 9 name `packs/manifest.json` or
`settings.json`, this version reads the signed file instead.

Code: `MirzaPackPolicy.kt` (kinds, manifest entry, decisions, plain Kotlin), `MirzaPacks.kt` (`MirzaPackStore` on disk,
and the settings in it, `MirzaPackSync` download, `MirzaPacks` hooks, `MirzaPackWorker`), `MirzaNextWords.Compact`.
Tests: `MirzaPackPolicyTest`, `MirzaPacksTest`.

Data the keyboard reads is updated apart from the app. The app always ships a built-in copy and works without any pack.

| Kind (`name`) | Replaces | Read by | Built-in version |
|---|---|---|---|
| `dictionary` | `assets/persian_words.tsv` | `MirzaTypoFix` (the typo fixer's word list) | 1 |
| `half_space` | `assets/persian_halfspace.tsv` | `MirzaHalfSpace` | 1 |
| `next_words` | `assets/persian_nextwords.tsv` | `MirzaNextWords` | 1 |
| `emoji` | `assets/emoji.tsv` | not yet (`MirzaEmojiPanel` still reads the asset) | 1 |
| `iranian_texts` | `assets/iranian_texts.tsv` | `MirzaIranianTexts` (occasions, verses, courtesy phrases: spec ه۳, ه۵; `keyboard/IRANIAN_CONTENT.md`) | 1 |
| `language_model`, `language_model_pieces` | none since 1.2.0 (owner, 15 Dec 2026: downloaded, not built in; 1.0.36 to 1.1.x built in `assets/nextword_lm.*`) | `MirzaNextWordLm` (next-word model, MIRZA_FORK.md): downloaded on Wi-Fi after Persian use; the speed gate drops the model, not the tables | 0 |
| `language_model_en`, `language_model_en_pieces` | none (21 Dec 2026: the English next-word model, never built in) | `MirzaNextWordLm.english` (MIRZA_FORK.md): downloaded only after the person asked (the top bar's offer or the models page; removable there); its own speed gate; strip words only | 0 |
| `stickers` | — | `MirzaStickerPacks`: many packs, each a zip with its own `id`, put in `files/packs/sticker/<id>/` (`keyboard/REMOTE_CONFIG.md`, section 8) | 0 |
| `letters`, `themes`, `voice_commands` | — | not yet (no table in the app today) | 0 |

Only `dictionary`, `half_space`, `next_words` and `iranian_texts` download anything (review 1, finding 1); the other kinds are skipped
until their reader exists. Limits per pack (`MirzaPackKind`), checked before and while a table is built:

| Kind | Bytes | Lines | Words in all | Different words | Parsed table (estimate) | Line rule |
|---|---|---|---|---|---|---|
| `dictionary` | 4 MiB | 240,000 | 240,000 | 240,000 | 8 MiB | `word<TAB>score` (0–255), sorted by the word without half-spaces |
| `half_space` | 1 MiB | 20,000 | 40,000 | 40,000 | 6 MiB | `typed<TAB>spelling`; the spelling is the typed word with only half-spaces or spaces added |
| `next_words` | 6 MiB | 150,000 | 700,000 | 200,000 | 12 MiB | `word<TAB>next next ...`, at most 16 next words |
| `iranian_texts` | 256 KiB | 4,000 | — | — | — | one record a line (`occasion`, `date`, `message`, `verse`, `phrase`; see the file's head); good as a whole (`MirzaIranianTexts.parse`) |

Every word is at most 48 letters. The next-word table is kept compact (`MirzaNextWords.Compact`: every different word
once in one char array, the lines as word numbers): today's built-in table takes about 3 MB instead of about 10 MB, and
its reader stops at the limits above, so a parsed table never takes more than 12 MiB (review 2, finding 6). With at
most 3 files a kind (a new one in use, the confirmed one before it, one waiting) the packs take at most 34 MiB on the
phone.

Each reader gets its text from `MirzaPacks.load(context, kind) { text -> ... }` at the line where it opened the asset
before; the suggestion engine itself is unchanged. AnySoftKeyboard's own binary dictionary (the add-on pack) is not a
pack yet.

A pack is one file in the table's own format (UTF-8 text, the same lines as the asset). **A pack is used only from the
next start of the keyboard: the tables are read once per process, when the keyboard service starts, and no pack is
switched in while the keyboard runs** (decision of 26 Nov after two reviews of PR #79: no live switch, so no stale
loads and no session bookkeeping). The one change in a running keyboard goes the safe way only: a pack that is
switched off or taken back is replaced by the built-in copy at once (step 6; review 3). A start of the app without
the keyboard (a background look, an update download, the settings page) reads no pack and counts no start.

1. **Look.** When an input view is shown, at most every `check_hours` (remote setting, default 6), never before the
   first unlock. Settings and manifests are read on any network; pack files only on an unmetered network (WorkManager
   `UNMETERED`); there is no "use mobile data" choice yet.
2. **Check.** The manifest must be good as a whole: `format` 1 and every entry an object with `name`, `version` (a whole
   number from 1), `url`, `size_bytes` (from 1), `sha256` (64 lowercase hex characters) and, when present,
   `min_version_code` (a whole number). One bad entry refuses the whole manifest: nothing is downloaded or taken back
   on its word (review 2, finding 3). An entry must then pass the APK's address rules (section 1) in a `packs/`
   folder, fit its kind's size, and be newer than what the phone has (the built-in copy, the one in use, the one
   waiting). A pack whose `min_version_code` is above the running app is skipped (`full_pack_skipped
   reason=needs_app`) and the app's own update look runs (a store build's chip then opens the store page). The
   download follows no redirect, stops one byte past the listed size and never waits for the answer's end. Then, on
   the download's own thread: size, SHA-256, strict UTF-8, the kind's limits and line rules, and the table's own
   reader builds a table from it that is thrown away. Any failure refuses the pack for good (`full_pack_failed
   reason=size_mismatch|sha_mismatch|corrupt`); a new version is news again. A good pack is written to its file, then
   named `pending` in the state.
3. **Start.** At the next start of the keyboard service (`MirzaPacks.installTables` in its `onCreate`), before any
   table is read (off the main thread; the readers wait for it), the
   pending pack becomes the one in use (`full_pack_switched`). A pack in use that no start has confirmed yet is a
   trial: this start is counted in the state before the pack is read.
4. **Confirm.** A trial is confirmed when its table finished loading in this process and an input view was shown, in
   either order. From then on it is the way back for later packs.
5. **Rollback.** A trial that was started 2 times and never confirmed is dropped at the next start, before it is read:
   back to the confirmed pack, or the built-in copy, and the dropped one is refused (`full_pack_rolled_back
   reason=unconfirmed`). So a pack that crashes the keyboard is read 2 times at most. Only starts of the keyboard
   service count. Android is not asked how the process ended (ApplicationExitInfo is not used): two keyboard starts
   in a row that end before any input view is shown, for example two restarts of the phone with no typing in between,
   also drop a healthy pack; the phone then stays on the confirmed pack until a newer version comes. A pack whose
   reader fails at a start (`reason=unreadable`) is dropped at once and the built-in copy is read in that same start.
   A pack file whose SHA-256 no longer matches on the phone (`reason=damaged`), or a phone that runs out of memory
   while it builds the table (`reason=memory`), drops the pack the same way but does not refuse it: it is downloaded
   again. An app update that ships a
   newer built-in copy wins over an older pack.
6. **Taken back.** When every manifest answered with a good document, a pack newer than the newest version it lists
   for its kind (or of a kind it no longer lists) leaves the state and is refused (`reason=revoked`, review 1,
   finding 4), also while packs are switched off (review 2, finding 3). The listed version is then downloaded again
   if the phone does not have it. A broken manifest, or one that did not answer, takes nothing back. **A running
   keyboard that read such a pack reads the built-in copy in its place at once** (the table's own lock, then the
   built-in file; review 3, finding 1). This goes one way: the listed pack, or the packs after the switch is on
   again, come at the next start of the keyboard.

State on the phone: the one file `files/packs/state.properties` (pack state and the last good settings) and
`files/packs/<kind>/<version>-<sha256>.pack`. Every change of the state (a start, a pack kept, a take-back, a
confirmation, settings) runs on the one packs thread, one at a time, as: copy the state, change the copy, write it
whole (temporary file, fsync, rename); only after that is a file the new state no longer names deleted. A change that
cannot be written changes nothing: a start that cannot be counted reads only confirmed packs, a download or a settings
document that cannot be kept is not used, and no file is deleted. Files no state names (a process killed between a
file and its state) are deleted at a start, but only from a state that was read; when the state file cannot be read,
the built-in copies are used and nothing is changed, downloaded or deleted until it can (review 2, finding 5). Events
carry the kind, version and a short reason, never content, and none in private mode.

Manifest (`packs/manifest.json`):

```json
{
  "format": 1,
  "packs": [
    {
      "name": "half_space",
      "version": 2,
      "url": "https://getmirza.ir/app/keyboard-full/packs/half_space-2.tsv",
      "size_bytes": 163634,
      "sha256": "<64 lowercase hex characters>",
      "min_version_code": 19
    }
  ]
}
```

A manifest with another `format` or with a bad entry is ignored as a whole; an entry with an unknown `name` (a kind of
a newer server) is left out. Test builds (`-PupdateChannel=beta`) read the beta manifest too; per kind the higher
version wins, the public one on a tie; packs are taken back only when both manifests answered.

Not done: a signature on the manifest (the plan says "signed"; today the trust is https to getmirza.ir with no redirect
plus the SHA-256, like the APK list; a signature needs a key the owner holds: owner decision). The emoji panel and the
kinds with no table have no reader.

## 8. Remote settings (U3, spec ر۲)

`settings.json` (test builds read the beta one first, then the public one):

```json
{ "format": 1, "switches": { "packs": true, "update_check": true }, "numbers": { "check_hours": 6 } }
```

| Key | Default | Meaning |
|---|---|---|
| `switches.packs` | true | false: no pack is downloaded, a running keyboard reads the built-in copies again at once, and every later start uses them (a kill switch for a bad pack). The manifest is still read, so packs can be taken back while it is off. Back to true: the packs the phone kept are read again from the next start of the keyboard, not before. |
| `switches.update_check` | true | false: the background app-update look (section 3) pauses for 7 days from the first document that said so (reading the same answer again does not move the end; a document that says true ends it, and a later false starts a new 7 days); a forced update is still looked for once a day, in every list, and a kept forced offer is dropped when every list answered and none forces a version any more; «بررسی به‌روزرسانی» still works (reviews 1 and 2). |
| `numbers.check_hours` | 6 (1–168) | Hours between background looks for packs and settings. |

More keys with the signed documents (feature switches, warning thresholds, server-worded texts): `keyboard/REMOTE_CONFIG.md`,
section 1; the list in code is `MirzaPackPolicy.SETTINGS` with `RemoteFlags.ALL`.

Settings are read on any network (they are small). A document with another `format`, or a `switches`, `numbers` or
`texts` that is not an object, is refused as a whole (`full_settings_rejected`): the last good one stays. A known key
of the wrong type or a number out of range is now refused by itself (`reason=key:<name>`): its default is
used and the other keys count. A test build goes on to the public document when the beta one is refused; before any
good one, the defaults above. The values of the last good document are kept in the packs
state file (`files/packs/state.properties`, section 7). Until that file was looked at after a start, the app's
background update look waits, so a pause is never missed. Unknown keys are ignored, so a newer server never breaks an
older app. A new key gets its default in `MirzaPackPolicy.SETTINGS` before any code reads it.
Tuning numbers for typing (for example the auto-correct threshold) are not read yet: the suggestion engine is owned by
work package Q until it merges.

## 9. Server tree for packs and settings (not published)

Nothing was copied to getmirza.ir. Served from `mirza-web/downloads/` at `/app/` (section 1):

```
mirza-web/downloads/keyboard-full/
  settings.json
  packs/
    manifest.json
    dictionary-<version>.tsv
    half_space-<version>.tsv
    next_words-<version>.tsv
mirza-web/downloads/beta/keyboard-full/
  settings.json
  packs/manifest.json, <name>-<version>.tsv
```

Publishing steps (only after the owner's «مستقر کن»):

1. Build the table with its own tool (`fullkeyboard/addons/languages/persian/pack/dictionary/tools/`). Check it with
   the unit tests that read the shipped tables (`MirzaFullKeyboardRegressionTest`).
2. Pick a version above the built-in one and above the version in the current manifest.
3. Copy the file to `packs/<name>-<version>.tsv` (write to a temporary name, then rename). Never change a published
   file: a new content is a new version.
4. Publish one kind at a time. Back up `manifest.json` to `manifest.json.bak`. Write the new manifest to a temporary
   file `manifest.json.new` with `jq` from the current one: change only this kind's entry (`sha256sum`,
   `stat -c %s`, and `min_version_code` = the lowest app `versionCode` whose reader understands the file).
5. Check `manifest.json.new` before it goes live. A kind that is missing from the manifest is taken back on every
   phone, and one bad entry makes phones ignore the whole manifest:
   1. `jq -e '.format == 1 and (.packs | type == "array")' manifest.json.new` prints `true`.
   2. `jq -r '.packs[].name' manifest.json.new | sort` lists every kind that `manifest.json` lists, each once.
   3. `jq -e '.packs | all(.version >= 1 and .size_bytes >= 1 and (.sha256 | test("^[0-9a-f]{64}$")) and (.url | type == "string"))' manifest.json.new`
      prints `true`.
   4. `diff <(jq -S . manifest.json) <(jq -S . manifest.json.new)` shows only this kind's entry.
   Then `chmod 644` the pack file and `manifest.json.new`, and `mv manifest.json.new manifest.json` (one step, so no
   phone reads a half-written file). Check that `https://getmirza.ir/app/keyboard-full/packs/manifest.json` answers
   with the new entry and the file's SHA-256 matches. Wait for this kind's result before the next kind.
6. Roll back a bad pack. A pack that stops the keyboard from coming up needs no step: each phone drops it by itself
   after 2 keyboard starts (section 7, step 5). For a pack that is wrong but does not crash:
   1. Restore `manifest.json.bak` with the same check and `mv` as in step 5 (or remove the bad entry's version by
      listing the version before it). Result: at its next look (any network, at most `check_hours` later) each
      phone drops every pack newer than the manifest lists, a running keyboard goes back to the built-in copy at
      once, and the listed pack is downloaded for the next start.
   2. Optional, to stop all packs meanwhile: set `switches.packs` to false in `settings.json`. Result: at its next
      look each running keyboard reads the built-in copies at once. Set it back to true after step 1. Phones read
      the manifest while it is false, and at each look before the settings, so a phone that sees true again has
      dropped the bad pack first (unless the manifest did not answer it at that look).
   A phone goes down to a lower version only this way. Never publish another content under a version that was
   listed before: a version taken back is refused on the phones that had it.
7. Settings: back up `settings.json`, write the new one, check it with `jq` and against section 8 before it goes live.

Emulator test (debug builds): serve a folder holding `packs/manifest.json`, the pack files and `settings.json` with
`python3 -m http.server 8765`, then
`adb shell run-as app.getmirza.keyboard.full sh -c 'echo http://10.0.2.2:8765/ > files/packs_test_url'` and force-stop
the app. Open the keyboard (the look), wait for the download on Wi-Fi, force-stop again: the pack is used from that
next start. Remove the file after the test.

## 10. Store release gate (U3, owner 9 Dec 2026)

Owner's order: every store release is tested and checked before it goes to Cafe Bazaar or Myket. The check is
`scripts/verify-store-apk.sh <apk> <bazaar|myket> [versionName versionCode]` (without the version it reads
`fullkeyboard/mirza/build.gradle`). It reads only the finished, signed APK (`dexdump`, `aapt2`, `apksigner`), prints
PASS or FAIL for every check and exits 1 when any check fails. It never prints a key.

| Check | The APK must have |
|---|---|
| a | `lib/arm64-v8a/libqalam_tinyasr.so` (the offline Persian engine) |
| b | `rizeh-v15` and `models/shenava-rizeh-v15` in `OfflineModels`, named twice (catalog entry and Persian default), the label «پیشنهادی», `ModelRuntime.TINYASR` |
| c | package `app.getmirza.keyboard`, the expected versionName and versionCode (badging and BuildConfig) |
| d | a valid signature by the one release certificate (SHA-256 `43293f45…3663f`) |
| e | BuildConfig `IN_APP_UPDATE=false`, `STORE` = the store, `UPDATE_CHANNEL="stable"`, `DEBUG=false`; Myket: `MYKET_RSA_KEY` set |
| f | no `REQUEST_INSTALL_PACKAGES` or `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, no update or install receiver of the app |
| g | the three plan SKUs; no «خرید سکه» string; the store's purchase screen never uses `CoinPacks`; only its own store's billing (Myket: `IabHelper`, its screen and permission; Bazaar: Poolakey and its screen) |
| h | no `getmirza.ir/dashboard/billing` link |
| i | `android.hardware.faketouch` is not a required feature (`aapt2 dump badging`; a required faketouch made Cafe Bazaar restrict 1.0.38 to faketouch devices). Every other required `uses-feature`, also one implied by a permission (microphone from `RECORD_AUDIO`), is printed as a `WARN (i)` line and does not fail the gate |

How it runs: a store build (`-Pstore=bazaar|myket :mirza:assembleRelease`) is finalized by `:mirza:checkStoreApk`, so
a failed check fails the build. The store build job copies an APK to `~/store-builds/keyboard-full/` only after the
gate passed. `OfflineModelChoiceTest` (`release gate - Rizeh 1_5 is the Persian default and first choice on arm64`)
fails before a build when Rizeh 1.5 stops being the Persian default on arm64.

What the gate cannot see: that Rizeh really transcribes on a phone, and what the store's reviewers accept.
`CoinPacks` itself stays in the code (the site build sells coin packs; old Myket coin purchases are still restored).

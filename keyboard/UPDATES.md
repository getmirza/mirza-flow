# Updates of the Mirza full keyboard (`app.getmirza.keyboard.full`)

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
| Site build (`updateChannel` stable, default) | `https://getmirza.ir/app/keyboard-full/latest.json` | `https://getmirza.ir/app/keyboard-full/mirza-keyboard-full-<versionName>.apk` |
| Test build (`-PupdateChannel=beta`) | the line above, then `https://getmirza.ir/app/beta/keyboard-full/latest.json`; the higher `version_code` wins, the public list on a tie | `https://getmirza.ir/app/beta/keyboard-full/mirza-keyboard-full-<versionName>.apk` |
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
  "update_url": "https://getmirza.ir/app/keyboard-full/mirza-keyboard-full-1.0.18-alpha19.apk",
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

1. On uln, from a clean checkout of the agreed ref: `cd fullkeyboard && ./gradlew :mirza:testDebugUnitTest :mirza:assembleRelease`
   (test builds add `-PupdateChannel=beta`). The release key is `~/.mirza/signing/qalam.properties`; check the signing
   certificate with `apksigner verify --print-certs` against the build people have installed (Android refuses an
   update signed with another key).
2. Folder: `mirza-web/downloads/keyboard-full/` (test builds: `mirza-web/downloads/beta/keyboard-full/`); create it once.
3. Copy the APK there as `mirza-keyboard-full-<versionName>.apk` (write to a temporary name, then rename).
4. Back up the current `latest.json` to `latest.json.bak`, then write the new one with `jq` from the APK:
   `sha256sum`, `stat -c %s`, `versionName`/`versionCode` from `fullkeyboard/mirza/build.gradle`, the notes from the
   full keyboard's section at the end of `keyboard/CHANGELOG.md`; set `forced` only for a security or server reason.
5. `chmod 644` the APK and `latest.json`; check `https://getmirza.ir/app/keyboard-full/latest.json` answers with the
   new version and the APK's SHA-256 matches.
6. Roll back: restore `latest.json.bak` (versions already installed stay; a lower `version_code` is never offered).

`scripts/publish-release.sh` does not know the full keyboard yet; adding `--app keyboard-full` there is a later task.

## 7. Content packs (U2, spec ر۱)

Code: `MirzaPackPolicy.kt` (kinds, manifest entry, decisions, plain Kotlin), `MirzaPacks.kt` (`MirzaPackStore` on disk,
`MirzaPackSync` download, `MirzaRemoteSettings`, `MirzaPacks` hooks, `MirzaPackWorker`). Tests: `MirzaPackPolicyTest`,
`MirzaPacksTest`.

Data the keyboard reads is updated apart from the app. The app always ships a built-in copy and works without any pack.

| Kind (`name`) | Replaces | Read by | Built-in version |
|---|---|---|---|
| `dictionary` | `assets/persian_words.tsv` | `MirzaTypoFix` (the typo fixer's word list) | 1 |
| `half_space` | `assets/persian_halfspace.tsv` | `MirzaHalfSpace` | 1 |
| `next_words` | `assets/persian_nextwords.tsv` | `MirzaNextWords` | 1 |
| `emoji` | `assets/emoji.tsv` | not yet (`MirzaEmojiPanel` still reads the asset) | 1 |
| `letters`, `stickers`, `themes`, `voice_commands` | — | not yet (no table in the app today) | 0 |

Only `dictionary`, `half_space` and `next_words` download anything (review 1, finding 1); the other kinds are skipped
until their reader exists. Limits per pack (about 3x today's built-in table; `MirzaPackKind`):

| Kind | Bytes | Lines | Words in all | Line rule |
|---|---|---|---|---|
| `dictionary` | 4 MiB | 240,000 | 240,000 | `word<TAB>score` (0–255), sorted by the word without half-spaces |
| `half_space` | 1 MiB | 20,000 | 40,000 | `typed<TAB>spelling`; the spelling is the typed word with only half-spaces or spaces added |
| `next_words` | 8 MiB | 200,000 | 900,000 | `word<TAB>next next ...`, at most 16 next words |

Every word is at most 48 letters. With at most 3 files a kind (in use, the confirmed one before it, one waiting) the
packs take at most 39 MiB on the phone.

The readers take the file from `MirzaPacks.open(context, kind)` at the line where they opened the asset before; the
suggestion engine itself is unchanged. AnySoftKeyboard's own binary dictionary (the add-on pack) is not a pack yet.

A pack is one file in the table's own format (UTF-8 text, the same lines as the asset). The app downloads, checks and
uses it like this:

1. **Look.** At keyboard open, at most every `check_hours` (remote setting, default 6), never before the first unlock.
   Packs only on an unmetered network (WorkManager `UNMETERED`); there is no "use mobile data" choice yet.
2. **Check.** The manifest entry must pass the APK's address rules (section 1) in a `packs/` folder, have a SHA-256 and
   a size up to 16 MB, and be newer than what the phone has (the built-in copy, the one in use, the one waiting). A pack
   whose `min_version_code` is above the running app is skipped (`full_pack_skipped reason=needs_app`) and the app's own
   update look runs (a store build's chip then opens the store page). The download follows no redirect and stops one
   byte past the listed size. Size, SHA-256, the kind's limits above and the table's own reader (strict UTF-8, at
   least one entry) must agree before any table is built from it,
   else the pack is refused for good (`full_pack_failed reason=size_mismatch|sha_mismatch|corrupt`); a new version is
   news again.
3. **Switch.** A checked pack waits. At the next keyboard open it becomes the one in use and its table is read again
   (never on a key press); the last confirmed one is kept as the rollback target (a pack switched to and never
   confirmed is replaced, not kept). The switch writes a crash marker and a new switch number (`gen`) first.
4. **Confirm.** The marker is cleared only when that switch's tables finished loading and a keyboard session closed
   normally after that (review 1, finding 2). A quick close while the tables still load, or a table that fails to
   load, confirms nothing.
5. **Rollback.** A new process that still finds the marker asks Android how the last one ended (ApplicationExitInfo,
   Android 11+). A crash or a freeze: back to the confirmed pack, or the built-in copy, and the new one is refused
   (`full_pack_rolled_back reason=crash`). Any other end (force stop, low memory) or an Android that does not say: the
   pack is tried again, at most 3 starts in all, then refused (`reason=unconfirmed`). A pack file whose SHA-256 no
   longer matches on the phone goes the same way (`reason=damaged`). An app update that ships a newer built-in copy
   wins over an older pack.
6. **Taken back.** When every manifest answered with a good document, a pack newer than the newest version it lists for
   its kind (or of a kind it no longer lists) is refused and dropped, and the confirmed one before it, or the built-in
   copy, is read again (`reason=revoked`, review 1, finding 4). A broken manifest takes nothing back.

One packs thread does the switches, settings changes, take-backs and the reloads they cause, one at a time. Each table
load takes a number first and its table goes live only while no newer load of that kind began, so a slow load of a
pack switched off never lands after the built-in table. The state is saved before any file is deleted; at each start
files the state does not name (a process killed in between) are deleted.

On the phone: `files/packs/state.properties` (written to a temporary file, then renamed) and
`files/packs/<kind>/<version>-<sha256>.pack`. Events carry the kind, version and a short reason, never content, and
none in private mode.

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

A manifest with another `format` is ignored; an unknown `name` is ignored. Test builds (`-PupdateChannel=beta`) read
the beta manifest too; per kind the higher version wins, the public one on a tie.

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
| `switches.packs` | true | false: the built-in copies are used again at once and no pack is downloaded (a kill switch for a bad pack). |
| `switches.update_check` | true | false: the background app-update look (section 3) pauses, for at most 7 days from when that document came; a forced update is still looked for once a day; «بررسی به‌روزرسانی» still works (review 1, finding 5). |
| `numbers.check_hours` | 6 (1–168) | Hours between background looks for packs and settings. |

Settings are read on any network (they are small). A document with another `format`, a `switches` or `numbers` that
is not an object, a known key of the wrong type or a number out of range is refused as a whole
(`full_settings_rejected`): the last good one stays, and a test build goes on to the public document when the beta
one is refused; before any good one,
the defaults above. The last good document is kept in `files/packs/settings.json`. Unknown keys are ignored, so a newer
server never breaks an older app. A new key gets its default in `MirzaPackPolicy.SETTINGS` before any code reads it.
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
4. Back up `manifest.json` to `manifest.json.bak`. Write the new entry with `jq`: `sha256sum`, `stat -c %s`, and
   `min_version_code` = the lowest app `versionCode` whose reader understands the file.
5. `chmod 644` both files. Check that `https://getmirza.ir/app/keyboard-full/packs/manifest.json` answers with the
   new entry and the file's SHA-256 matches.
6. Roll back a bad pack: set `switches.packs` to false in `settings.json` (phones go back to the built-in copies at
   their next settings look), then restore `manifest.json.bak`: phones drop every pack newer than the manifest lists
   (section 7, step 6) and the switch can go back to true. A phone goes down to a lower version only this way.
7. Settings: back up `settings.json`, write the new one, check it with `jq` and against section 8 before it goes live.

Emulator test (debug builds): serve a folder holding `packs/manifest.json`, the pack files and `settings.json` with
`python3 -m http.server 8765`, then
`adb shell run-as app.getmirza.keyboard.full sh -c 'echo http://10.0.2.2:8765/ > files/packs_test_url'` and force-stop
the app. Remove the file after the test.

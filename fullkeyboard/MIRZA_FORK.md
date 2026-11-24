# AnySoftKeyboard inside Mirza (full keyboard 1.0)

Source: https://github.com/AnySoftKeyboard/AnySoftKeyboard at commit
1ee43e7f037b905e1c762e3beceac1c0178797b6 (2026-11-09), Apache License 2.0 (see LICENSE).
Language packs (Persian, Arabic, English) from the same repository, Apache License 2.0.
Persian frequency wordlist (`addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml`)
is built from Leipzig Corpora Collection (`fas_news_2020_100K` and `fas_newscrawl_2011_100K`,
Wortschatz Universität Leipzig, CC BY 4.0) combined with conversational Persian frequency boosts.

Kept: the keyboard engine (`ime/`, `api/`), the build setup, and three language packs.
Removed: every other language pack, the themes and quick-text add-on packs, store assets and the Bazel build.

Mirza's changes are listed in git history under this folder (`git log -- fullkeyboard`).
Owner decision for this base: 2026-11-22 (Trello card «کیبرد کامل میرزا ۱.۰»).

Build (on uln, never on the workstation; the app module is `:mirza`, `:ime:app` is only the engine library):
`cd fullkeyboard && ./gradlew --max-workers=4 :mirza:testDebugUnitTest :mirza:assembleDebug`
→ `mirza/build/outputs/apk/debug/mirza-debug.apk`. Emulator steps: `keyboard/EMULATOR_TESTING.md`.

Arabic keys use Noto Sans Arabic (Medium, Bold) by the Noto Project, SIL Open Font License 1.1
(`mirza/licenses/NotoSansArabic-OFL.txt`); Persian and English use Mirza's Estedad.

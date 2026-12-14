# Adding a language to the Mirza full keyboard

Pilot: Turkish (`addons/languages/turkish`, 13 Dec 2026). Copy that pack and change the names. Everything runs on `uln`
(nothing runs on the workstation); use a `feature/kb-lang-<code>` worktree.

## Files, in order

1. **Pack skeleton** `addons/languages/<name>/build.gradle` (empty file) and `<name>/pack/build.gradle`:
   `ext.status_icon_text = "<code>"`, the two `ext.dictionaryInput...` lines, `apply from: "$rootDir/addons/gradle/language_pack_lib.gradle"`.
   The folder name (`turkish`) is the language name: it becomes the dictionary prefix (`turkish_words_1.dict`).
2. **Manifest and receiver** `pack/src/main/AndroidManifest.xml` and `java/com/anysoftkeyboard/languagepack/<name>/PackBroadcastReceiver.kt`
   (copy Persian's, replace the name; the manifest points at `@xml/<name>_keyboards` and `@xml/<name>_dictionaries`).
3. **Keyboard list** `res/xml/<name>_keyboards.xml`: one `<Keyboard>` with a NEW UUID (`python3 -c "import uuid;print(uuid.uuid4())"`),
   `defaultDictionaryLocale`, `defaultEnabled="false"`, name, description, icon.
4. **Layout** `res/xml/<name>_qwerty.xml`. Letters are keys with `android:codes="<unicode>"` (no label needed). Extra letters
   as direct keys (Turkish: `ğ ü` after `p`, `ş i` after `l`, `ö ç` after `m`) or in `popupCharacters`. Shift that is not
   plain upper-casing needs `ask:shiftedCodes` (Turkish `i` -> `İ`, `ı` -> `I`). Number row: Latin layouts need none (the
   long-press digits on the top row; the Mirza symbols page is shared by every non-Persian language).
5. **Dictionary entry** `res/xml/<name>_dictionaries.xml` (NEW UUID, `locale`, `type="binary_resource"`,
   `dictionaryResourceId="@array/<name>_words_dict_array"`, `initialSuggestions`) and `res/values/<name>_words_dict_array.xml`
   listing the `@raw/<name>_words_N` files that exist.
6. **Strings** `res/values/<name>_pack_strings.xml` (English) and `res/values-fa/...` (Persian name and description).
   The keyboard ID lives in a string (`main_<name>_keyboard_id`).
7. **Icon** `res/drawable-*/ic_status_<name>.png`: white text on transparent; sizes xxxhdpi 96, xxhdpi 72, xhdpi 48,
   hdpi 36, mdpi 24. The repo script needs ImageMagick (`convert`), which `uln` and the workstation lack; use
   `uv run --with pillow python -I addons/scripts/generate_status_icon.py <text> <name> <pack>/src/main/res <Liberation Sans Bold .ttf>`.
8. **Word list** (below) -> `pack/dictionary/prebuilt/<Name>Prebuild.xml` and the built `res/raw/<name>_words_1.dict`.
9. **Register** the pack: `fullkeyboard/settings.gradle` (`include ':addons:languages:<name>:pack'`) and
   `fullkeyboard/ime/app/build.gradle` (`implementation project(':addons:languages:<name>:pack')`).
10. **Settings list** (`mirza/src/main/java/app/getmirza/keyboard/full/`): `MirzaFullKeyboardApp.<CODE>_KEYBOARD_ID` (the UUID of step 3),
    a `Language(...)` line in `MirzaLanguages.ALL` (`MirzaKeysSettings.kt`), and remove the code from `MirzaRequestedLanguages.ALL`.
    Do NOT add it to `MirzaLanguageDefaults.ALL`: that list is the first-run set, and the language stays off.
11. **Licences**: a notice in `MirzaLicences.kt` (`val <CODE>`, the `notices` list, `DATA_FILES` rows for the XML and the `.dict`),
    a row in the table of `MIRZA_FORK.md`, a `NOTICE` file in the pack, and the language name in the folder list of
    `MirzaLicencesTest.everyShippedDataFileHasALicenceEntryAndATableRow`.
12. **Tests**: copy `MirzaTurkishKeyboardTest` (registered, off by default, expected letters and shift codes, dictionary
    registered, in `MirzaLanguages.ALL`, not in `MirzaRequestedLanguages`). Update `MirzaFullKeyboardRegressionTest`
    (language name list and the «coming soon» assertion).

## Word lists of new languages are downloaded, not shipped (owner, 13 Dec 2026)

From tr, de, fr, ru, az on, a new language keeps its layout in the APK and downloads its word list when the person
switches it on in settings (`MirzaLanguageDicts`; publishing: `DEPLOYING_LANGUAGE_DICTS.md`). So, for a new language:

- In `pack/build.gradle` add `ext.dictionaryDownloaded = true`: `makeDictionary` then writes to `dist/build/<name>/raw`
  (git-ignored) and is no longer part of `preBuild`.
- In `<name>_dictionaries.xml` write `downloadedDictionary="true"` instead of `dictionaryResourceId`; no
  `<name>_words_dict_array.xml`.
- Run `python3 -I addons/scripts/make_dist.py --rebuild`, add the locale to `LANGUAGES` there, and add an
  `Entry(...)` (keyboard id, size, SHA-256) to `MirzaLanguageDicts.ALL`. `MirzaLanguageDictsTest` checks table,
  manifest and files agree and that the pack has no `.dict` in `res/raw`.
- Licence rows name `addons/languages/dist/files/dict-<locale>-1.dict` (step 11).

## Word list: how it is built

`pack/dictionary/tools/wordlist.py <corpus.tar.gz>=<weight> ...` reads the `-words.txt` of Leipzig Corpora downloads
(`https://downloads.wortschatz-leipzig.de/corpora/<lang3>_<genre>_<year>_<size>.tar.gz`; keep the archives outside the repo,
e.g. `~/rjobs/<job>-data`), lower-cases with the language's rules, keeps words made of the alphabet only, and writes
`<w f="1..255">word</w>` (log scale, 255 = most common). The Gradle plugin `make-dictionary` merges `dictionary/prebuilt/*.xml`
(also `*.combined*` AOSP lists and `dictionary/inputs/` text) and writes `res/raw/<name>_words_N.dict`. Generate it with:

    ./gradlew :addons:languages:<name>:pack:makeDictionary

and commit the `.dict` (Persian, English, Arabic: the build regenerates it at `preBuild` into `res/raw`; the downloaded languages: see the section above).
Size: 60,000 Turkish words = 620 KB.

## Licence checklist (do before any word data goes in)

- Source named with version and download address; licence read on the source's own page, date written down.
- Allowed here: CC0, CC BY, MIT, Apache 2.0, public domain. CC BY needs attribution plus citation in the app (step 11).
- Not used without the owner: OpenSubtitles-based lists (subtitle copyright unclear; owner rule: unsure is not forbidden, but
  record it as «unknown» in the table), share-alike data, non-commercial-only data in the shipped app.
- Ship words and scores only, never corpus sentences.
- Leipzig downloads were recorded as CC BY 4.0 on 25 Nov 2026 (`MIRZA_FORK.md`). On 13 Dec the usage page sat behind a bot
  check and could not be re-read: re-check by hand once, in a browser, before a store release.

## Pitfalls hit in the pilot

- `local.properties` with `sdk.dir=/opt/android-sdk` is needed in every worktree (git-ignored).
- The dictionary plugin writes ONE `.dict` for a 60k list; the array XML must list only files that exist, or `aapt` fails.
- Leipzig lists mix proper nouns, so rank-60,000 words have score 1 (rare names). Raise the cut (`MIN`/`--size`) if suggestions
  look noisy; a hand-reviewed drop list (as for Persian) is the next step, not done for Turkish.
- Python tools run with `python3 -I` (isolated), as in the Persian tools.
- No gradle outside the worktree; temp files under `~/rjobs/owner-tasks-tmp`, never `/tmp`.

## Pitfalls from de, fr, ru, az (13 Dec 2026)

- The four packs were made with a throw-away generator that copies the Turkish pack and swaps names, UUIDs, layout, alphabet
  regex and corpora; the shared-file edits (step 9-12) are the error-prone part, so grep for the last language's name.
- Row widths: the keys of a row must add to 100%p. 11 keys: `9.09`; 10 keys: `10`; 12 keys: `8.33`. The shift and backspace
  widths are set per layout (de 18.18, fr 20, ru 13.64, az 12.5).
- Accents that are only on a long press (French, Russian ё ъ) are not primary codes: tests look at `primaryCode` plus
  every character of `key.popupCharacters`.
- Digits on long press: the first ten letter keys carry 1..9,0 first, then the language's extras (`"5ё"`, `"3éèêë€"`).
  The digit comes first, so it is the first popup key.
- Leipzig names are not regular: `aze_news_*` does not exist; Azerbaijani uses `aze_wikipedia_2021_100K` and
  `aze_newscrawl_2013_100K`. Probe with `curl -sI` (HTTP 200 or 404) before writing the corpus names into the notices.
- French drops apostrophe tokens (`l'`, `d'`) because the word filter is letters only: 55,856 words, not 60,000.
- German lower-cases nouns, so the list merges `Haus` and `haus`; the engine's case handling covers it.
- One-letter words are only kept from a short allowed list per language (fr `a à y`, ru `в к с о у я и а`, az `o`, de none).
- Corpora are fetched into `~/rjobs/kb-lang-more-data` (outside the repo); each pack's `wordlist.py` is a copy with its own
  alphabet, so a fix in one must be copied to the others.

## Right-to-left packs: ur, ps, ckb (14 Dec 2026)

Urdu (`urdu`), Pashto (`pashto`) and Kurdish Sorani (`sorani`, locale `ckb`) are done with the same steps; differences:

- Layout: three rows of 10 keys, backspace as the tenth key of row 3, no shift (Arabic pack's shape); rare letters and
  the language's punctuation on long press; the first long-press key of each top-row letter is the digit (the language's
  own digits, then Latin). Urdu: phonetic QWERTY order; Pashto: the Arabic key order; Sorani: phonetic QWERTY order.
  All three are written for Mirza, not copied from a vendor layout: a native speaker should review them.
- Corpora: `urd_wikipedia_2021_100K` + `urd_newscrawl_2016_100K` (39,259 words), `pus_news_2020_100K` +
  `pus_wikipedia_2021_10K` (35,720), `ckb_wikipedia_2021_100K` (57,005). The `wordlist.py` of each folds look-alike letters
  (Urdu `ي ى ك ه` to `ی ی ک ہ`; Pashto `ك ہ` to `ک ه`; Sorani `ي ى ك ھ` to `ی ی ک ه`). Pashto keeps both `ی` and `ي` (both are common).
- Glyphs: every key and long-press letter is in the key fonts (Noto Sans Arabic, Vazirmatn), checked with fontTools.
- Three-letter locale `ckb`: file `dict-ckb-1.dict`; the nginx rule needs `{2,3}` (`DEPLOYING_LANGUAGE_DICTS.md`).
- The coming-soon list (`MirzaRequestedLanguages`) is empty now and settings hides its section.

## Languages still «به‌زودی» (not done)

- **ku** Kurmanji (Latin `ç ê î ş û`): no Leipzig 100K corpus (`kmr`); decide with the owner first.

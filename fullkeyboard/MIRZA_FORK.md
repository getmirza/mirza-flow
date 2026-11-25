# AnySoftKeyboard inside Mirza (full keyboard 1.0)

Source: https://github.com/AnySoftKeyboard/AnySoftKeyboard at commit
1ee43e7f037b905e1c762e3beceac1c0178797b6 (2026-11-09), Apache License 2.0 (see LICENSE).
Language packs (Persian, Arabic, English) from the same repository, Apache License 2.0.
Persian word data (work package D1, 25 Nov 2026; rebuild with `addons/languages/persian/pack/dictionary/tools/build.sh`):
- Word list `addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml` (81,965 words after wave 2a removed 47 misspellings; the engine builds
  `persian_words_1.dict` and `persian_words_2.dict`, 1.07 MB together, from it; 0.60 MB before), the half-space map
  `mirza/src/main/assets/persian_halfspace.tsv`, the typo-fix table `mirza/src/main/assets/persian_words.tsv` and the
  next-word table `mirza/src/main/assets/persian_nextwords.tsv`.
- Sources, all from the Leipzig Corpora Collection (Deutscher Wortschatz, Universität Leipzig; Sächsische Akademie der
  Wissenschaften zu Leipzig; InfAI), https://wortschatz.uni-leipzig.de. Licence: CC BY 4.0. Checked on 25 Nov 2026 at
  https://wortschatz.uni-leipzig.de/en/usage: "The text corpora offered for download are made available under the
  Creative Commons licence CC BY" (the site's other data and services are CC BY-NC; only the downloads are used).
  Word counts (`-words.txt`) and sentences of: `pes_community_2017` (forums, spoken-style Persian; weight 0.5),
  `pes_wikipedia_2021_1M` (0.25), `fas_newscrawl_2019_1M` (0.2), `fas_news_2019_100K` (0.05). The list before D1
  (`fas_news_2020_100K`, `fas_newscrawl_2011_100K` and hand-tuned boosts for chat words) is kept: its words stay and
  its scores are floors. Attribution: D. Goldhahn, T. Eckart, U. Quasthoff, "Building Large Monolingual Dictionaries
  at the Leipzig Corpora Collection: From 100 to 200 Languages", LREC 2012. The app ships only words, scores and
  word pairs, never corpus sentences.
- Hand lists written for Mirza (no outside source): `dictionary/tools/everyday.txt` (apps, brands, chat words, spoken
  verbs, months, cities, names), `dictionary/tools/offensive.txt` (kept typeable, never offered) and
  `dictionary/tools/misspellings.txt` (wave 2a: 47 corpus misspellings such as «دانلد», removed by `misspellings.py`).
- In the app: settings → «دربارهٔ کیبرد و مجوزها» shows this attribution (corpora, institutions, citation, CC BY 4.0,
  source and licence links, what was derived) beside the engine's and the font's notices
  (`mirza/src/main/java/app/getmirza/keyboard/full/MirzaLicences.kt`; `MirzaLicencesTest` checks both stay in step).
- Not used: OpenSubtitles-based frequency lists (the subtitles' own copyright is unclear), the persian-writing skill's
  bundled list (from shahind/Persian-Words-Database, licence not stated with the copy), any Mirza user text or speech.
- The typing bench's test sentences are not in these corpora (`scripts/typing_bench/build_testset.py --check`: 0 of
  300 in the two news corpora added by D1; the community and Wikipedia corpora were already in the split).

Kept: the keyboard engine (`ime/`, `api/`), the build setup, and three language packs.
Removed: every other language pack, the themes and quick-text add-on packs, store assets and the Bazel build.

Mirza's changes are listed in git history under this folder (`git log -- fullkeyboard`).
Owner decision for this base: 2026-11-22 (Trello card «کیبرد کامل میرزا ۱.۰»).

Build (on uln, never on the workstation; the app module is `:mirza`, `:ime:app` is only the engine library):
`cd fullkeyboard && ./gradlew --max-workers=4 :mirza:testDebugUnitTest :mirza:assembleDebug`
→ `mirza/build/outputs/apk/debug/mirza-debug.apk`. Emulator steps: `keyboard/EMULATOR_TESTING.md`.

Arabic keys use Noto Sans Arabic (Medium, Bold) by the Noto Project, SIL Open Font License 1.1
(`mirza/licenses/NotoSansArabic-OFL.txt`); Persian and English use Mirza's Estedad.

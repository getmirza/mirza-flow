# AnySoftKeyboard inside Mirza (full keyboard 1.0)

Source: https://github.com/AnySoftKeyboard/AnySoftKeyboard at commit
1ee43e7f037b905e1c762e3beceac1c0178797b6 (2026-11-09), Apache License 2.0 (see LICENSE).
Language packs (Persian, Arabic, English) from the same repository, Apache License 2.0.
Persian word data (work package D1, 25 Nov 2026; rebuild with `addons/languages/persian/pack/dictionary/tools/build.sh`):
- Word list `addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml` (81,965 words after wave 2a removed 47 misspellings; the engine builds
  `persian_words_1.dict` and `persian_words_2.dict`, 1.07 MB together, from it; 0.60 MB before), the half-space map
  `mirza/src/main/assets/persian_halfspace.tsv`, the typo-fix table `mirza/src/main/assets/persian_words.tsv` and the
  next-word table `mirza/src/main/assets/persian_nextwords.tsv`. D1b (26 Nov 2026): the real-word table
  `mirza/src/main/assets/persian_realwords.tsv` (`dictionary/tools/realwords.py`: 56,060 words of the same four corpora,
  seen at least 10 times, that the typo-fix table lacks, with their corpus score; 1.0 MB) — space keeps such a word
  unless its fix is far more common (`PersianTypoFixer.MAX_REAL_WORD_GAP` = 120). The gap is on the score scale of the
  shipped `persian_words.tsv`: a downloaded dictionary pack with another score scale shifts the comparison, so such a
  pack must keep the scale (or the gap be re-measured). D1b review 1: hand-reviewed lists `realwords_keep.tsv` (real
  words marked "always keep", score 255) and `realwords_drop.tsv` (corpus typos left out), and the reviewed «…ی» pairs
  in `halfspace.py`. K4 (27 Nov 2026): every table word that changes what space writes is in one of the two lists
  (`RealWordReviewTest`; `keyboard/reviews/REALWORDS_REVIEW.md`); the table has 55,348 words.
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
- In the app: settings → «دربارهٔ کیبورد و مجوزها» shows this attribution (corpora, institutions, citation, CC BY 4.0,
  source and licence links, what was derived) beside the engine's and the font's notices
  (`mirza/src/main/java/app/getmirza/keyboard/full/MirzaLicences.kt`; `MirzaLicencesTest` checks both stay in step).
- Not used: OpenSubtitles-based frequency lists (the subtitles' own copyright is unclear), the persian-writing skill's
  bundled list (from shahind/Persian-Words-Database, licence not stated with the copy), any Mirza user text or speech.
- The typing bench's test sentences are not in these corpora (`scripts/typing_bench/build_testset.py --check`: 0 of
  300 in the two news corpora added by D1; the community and Wikipedia corpora were already in the split).

## Data file licences (work package D1-R4, 26 Nov 2026)

One row per shipped data file. «Commercial redistribution»: yes / no / unknown (unknown = the owner must decide; nothing
was removed). Checked on 26 Nov 2026 from the repo and the sources' pages. `MirzaLicences.DATA_FILES` and the licence
screen follow this table (`MirzaLicencesTest`).

| File | Source and version | Licence | Commercial redistribution | Notice needed |
|---|---|---|---|---|
| `emoji.tsv` | Unicode `emoji-test.txt` 15.1 (`mirza/tools/emoji.py`) | Unicode License v3 | yes | Copyright line and permission notice (screen: UNICODE) |
| `iranian_texts.tsv` | Original Mirza messages, published Iranian calendar dates, and classical Persian verses | Original copy, calendar date facts, and public-domain verse | yes | Each verse names its source in the picker. See [content and sources](../keyboard/IRANIAN_CONTENT.md). |
| `stickers/` (`stickers/iran/`: `stickers.json` and 68 WebP pictures) | Made for Mirza with an image model (OpenAI gpt-image-2 through the team router, 16 Dec 2026); no third-party artwork, no logos or text | The model provider assigns the output to the user (Mirza) | yes | Screen: STICKERS |
| `ai_row.json` | Mirza's own button labels and command list | Mirza's own | yes | Screen: AI_ROW |
| `persian_halfspace.tsv`, `persian_words.tsv`, `persian_nextwords.tsv`, `persian_realwords.tsv`, `PersianPrebuild.xml`, `persian_words_1.dict`, `persian_words_2.dict` | Leipzig Corpora Collection, corpora listed above, plus Mirza hand lists | CC BY 4.0 (downloads page) | yes | Attribution, citation, licence link (screen: LEIPZIG) |
| `nextword_lm.int8.onnx`, `nextword_lm_pieces.tsv` | Next-word model g1 trained by Mirza (27 Nov 2026, `lab/small-fa-bench/STEP8_GPU.md` in the hub): 8.8M parameters, int8; training mix from the run's record `a16k.json`: Leipzig, fineweb2-HQ-persian (60M words), Reza2kn persian-asr-text, Kamtera questions and answers, Maral subtitles, aictsharif comments, yeganehmohammadi98 multi-source (60M words), divar ads (5M words). Its word pieces were learned from a sample that also held FarhanFarsi/subkade subtitles | Apache 2.0, CC BY 4.0, MIT, ODC-By 1.0, ODbL 1.0 (dataset cards); subkade: "other" (pieces only) | yes for the dataset cards' licences (a card is its uploader's claim, not the text owner's); **unknown** for subkade's "other" (owner's rule, 22 Nov: unsure is not forbidden) | Every set named with its licence (screen: NEXTWORD_LM); ONNX Runtime MIT notice |
| `libqalam_tinyasr.so` (in the app, arm64) and the downloaded `model.tzf`, `silero_vad.onnx` (Shenava Rizeh v1.5, served unchanged at getmirza.ir/app/engine/models/rizeh-v15/) | tinyasr (dkaraush/tinyasr@c2e03f26, our JNI shim `native/tinyasr` in mirza-flow); Reza2kn/Shenava-Rizeh-v1.5 at revision 1ffa079a; Silero VAD | Apache-2.0 (engine); GPL-3.0-or-later (model); MIT (Silero VAD) | **owner accepted 3 Dec 2026** («همه برنامه‌های ما اوپن‌سورس باشن»). Open: publishing the app's own source, an owner step before a store release; it blocks no beta | GPL notice with the source addresses and the licence link (screen: RIZEH_ASR); Silero MIT notice |
| the downloaded `model.tzf` of every language (served unpacked at getmirza.ir/app/engine/models/tinyasr-<pack>/, list in `OfflineModels`) | the packs of Telegram's TinyASR, dkaraush/tinyasr@c2e03f2 `models/<pack>.tzf.gz`, the same bytes at TelegramMessenger/TinyASR | Apache 2.0 | yes | Named with its address and licence link (screen: RIZEH_ASR) |
| `TurkishPrebuild.xml`, `dict-tr-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `tur_news_2020_100K` and `tur_wikipedia_2021_300K` (weights 0.5 / 0.5; `addons/languages/turkish/pack/dictionary/tools/wordlist.py`; 60,000 words), pilot of the recipe `addons/languages/ADDING_A_LANGUAGE.md` (13 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read on 13 Dec: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: TURKISH) |
| `GermanPrebuild.xml`, `dict-de-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `deu_news_2023_100K` and `deu_wikipedia_2021_100K` (weights 0.5 / 0.5; `addons/languages/german/pack/dictionary/tools/wordlist.py`; 60,000 words), recipe `addons/languages/ADDING_A_LANGUAGE.md` (13 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read on 13 Dec: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: GERMAN) |
| `FrenchPrebuild.xml`, `dict-fr-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `fra_news_2023_100K` and `fra_wikipedia_2021_100K` (weights 0.5 / 0.5; `addons/languages/french/pack/dictionary/tools/wordlist.py`; 55,856 words), recipe `addons/languages/ADDING_A_LANGUAGE.md` (13 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read on 13 Dec: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: FRENCH) |
| `RussianPrebuild.xml`, `dict-ru-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `rus_news_2023_100K` and `rus_wikipedia_2021_100K` (weights 0.5 / 0.5; `addons/languages/russian/pack/dictionary/tools/wordlist.py`; 60,000 words), recipe `addons/languages/ADDING_A_LANGUAGE.md` (13 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read on 13 Dec: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: RUSSIAN) |
| `AzerbaijaniPrebuild.xml`, `dict-az-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `aze_wikipedia_2021_100K` and `aze_newscrawl_2013_100K` (weights 0.5 / 0.5; `addons/languages/azerbaijani/pack/dictionary/tools/wordlist.py`; 60,000 words), recipe `addons/languages/ADDING_A_LANGUAGE.md` (13 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read on 13 Dec: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: AZERBAIJANI) |
| `UrduPrebuild.xml`, `dict-ur-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `urd_wikipedia_2021_100K` and `urd_newscrawl_2016_100K` (weights 0.5 / 0.5; `addons/languages/urdu/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: URDU) |
| `PashtoPrebuild.xml`, `dict-ps-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `pus_news_2020_100K` and `pus_wikipedia_2021_10K` (weights 0.7 / 0.3; `addons/languages/pashto/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: PASHTO) |
| `SoraniPrebuild.xml`, `dict-ckb-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ckb_wikipedia_2021_100K` (weights 1.0; `addons/languages/sorani/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: SORANI) |
| `SpanishPrebuild.xml`, `dict-es-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `spa_wikipedia_2021_100K` and `spa_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/spanish/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: SPANISH) |
| `ItalianPrebuild.xml`, `dict-it-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ita_wikipedia_2021_100K` and `ita_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/italian/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: ITALIAN) |
| `PortuguesePrebuild.xml`, `dict-pt-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `por_wikipedia_2021_100K` and `por_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/portuguese/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: PORTUGUESE) |
| `DutchPrebuild.xml`, `dict-nl-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `nld_wikipedia_2021_100K` and `nld_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/dutch/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: DUTCH) |
| `PolishPrebuild.xml`, `dict-pl-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `pol_wikipedia_2021_100K` and `pol_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/polish/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: POLISH) |
| `UkrainianPrebuild.xml`, `dict-uk-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ukr_wikipedia_2021_100K` and `ukr_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/ukrainian/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: UKRAINIAN) |
| `HindiPrebuild.xml`, `dict-hi-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `hin_wikipedia_2021_100K` and `hin_news_2022_100K` (weights 0.5 / 0.5; `addons/languages/hindi/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: HINDI) |
| `IndonesianPrebuild.xml`, `dict-id-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ind_wikipedia_2021_100K` and `ind_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/indonesian/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: INDONESIAN) |
| `SwedishPrebuild.xml`, `dict-sv-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `swe_wikipedia_2021_100K` and `swe_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/swedish/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: SWEDISH) |
| `RomanianPrebuild.xml`, `dict-ro-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ron_wikipedia_2021_100K` and `ron_news_2022_100K` (weights 0.5 / 0.5; `addons/languages/romanian/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: ROMANIAN) |
| `CzechPrebuild.xml`, `dict-cs-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ces_wikipedia_2021_100K` and `ces_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/czech/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: CZECH) |
| `GreekPrebuild.xml`, `dict-el-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `ell_wikipedia_2021_100K` and `ell_news_2023_100K` (weights 0.5 / 0.5; `addons/languages/greek/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: GREEK) |
| `HebrewPrebuild.xml`, `dict-he-1.dict` (downloaded by the app, not in the APK: `addons/languages/dist`) | Leipzig Corpora Collection, corpora `heb_wikipedia_2021_100K` and `heb_news_2020_100K` (weights 0.5 / 0.5; `addons/languages/hebrew/pack/dictionary/tools/wordlist.py`), recipe `addons/languages/ADDING_A_LANGUAGE.md` (14 Dec 2026) | CC BY 4.0 (downloads page, as for Persian; the usage page could not be re-read: it sits behind a bot check) | yes | Attribution, citation, licence link (screen: HEBREW) |
| `lulua.combined.gz`, `arabic_words_1.dict`, `arabic_words_2.dict`, `arabic_words_3.dict` | lulua word list (PromyLOPh/lulua), 2019 (`date=1572789457`, version 1). lulua's page names OpenSubtitles 2018, the UN Parallel Corpus v1.0 and the Tanzil Quran text as its corpora | The AnySoftKeyboard copy is Apache 2.0, but the data comes from third-party corpora: OpenSubtitles subtitles have unclear copyright; the UN corpus has its own terms; Tanzil text is CC BY 3.0, verbatim use only | **unknown** (OpenSubtitles, UN); Tanzil word counts: probably yes | Tanzil Project name and link, OpenSubtitles and UN source naming (screen: ARABIC) |
| `en_wordlist.combined.gz`, `english_words_1.dict`, `english_words_2.dict` | AnySoftKeyboard English list, header `version=54, date=1414726273` (AOSP-style list) and the frequency inputs below | Apache 2.0 as published by AnySoftKeyboard; the origin of the 2014 base list is not documented in the repo | **unknown** | Apache notice, MASC and Wikipedia notices (screen: ENGLISH) |
| `inputs` (English: 144 text files such as `110CYL067.txt`, `sw2014-ms98-a-trans.txt`, Wikipedia pages) | MASC of the Open American National Corpus and Wikipedia pages (`LICENSE_for_en_wikipedia.txt`) | MASC: CC BY 3.0 US (anc.org/data/masc, "for any purpose"); the site footer says "All rights reserved". Wikipedia: CC BY-SA 3.0 | MASC: probably yes; **unknown** for the footer conflict and for ShareAlike on Wikipedia pages | Attribution (screen: ENGLISH). Build input only: the app ships words and counts, not this text |
| `touch_bias.tsv` | Next-letter shares for the touch areas (WP A6, `scripts/touchbias.py`), counted from `PersianPrebuild.xml`, `en_wordlist.combined.gz` and `lulua.combined.gz`; holds no words, only how often each letter follows 0–2 letters | as its three sources | yes for the Persian part; **unknown** for the English and Arabic parts, as their sources | The three sources' notices (screens: LEIPZIG, ENGLISH, ARABIC) |
| `wrong_language.tsv` | The most common words of `persian_words.tsv` and `en_wordlist.combined.gz`, each with the keys the other layout has at the same places (spec پ۱۳, `scripts/wronglang.py`); words only, no counts | as its two sources | yes for the Persian part; **unknown** for the English part, as its source | The two sources' notices (screens: LEIPZIG, ENGLISH) |
| `additionals.xml`, `websites.xml` | AnySoftKeyboard hand lists (words, site names) | Apache 2.0 | yes | Engine notice (screen: ENGINE) |
| `persian_autotext.xml`, `arabic_autotext.xml`, `english_autotext.xml` (AutoText) | AnySoftKeyboard / Android Open Source Project (copyright 2008 AOSP in the English file) | Apache 2.0 | yes | Engine notice (screen: ENGINE) |

Not verifiable from the repo or the web: the origin of `en_wordlist.combined.gz`, and whether lulua's corpora may be
redistributed as word frequencies. Both are left for the owner (see the pull request).

## Next-word language model (downloaded as a pack since 1.2.0, owner 15 Dec 2026; built in from 1.0.36)

**Since 1.2.0 the release carries no model** (owner, 15 Dec 2026: AI models are downloaded later, never built into the
app). The phone downloads the `language_model` and `language_model_pieces` packs (keyboard/UPDATES.md, section 7) on Wi-Fi
after Persian typing; until then the word tables alone fill the strip. The files below now live in `mirza/src/debug/assets`
(tests and debug builds); `checkReleaseNoModel` fails a release APK that holds a model. **Before a stable release:** the
stable manifest (getmirza.ir/app/keyboard-full/packs/manifest.json) must list both packs, or stable users get no model.
The text below describes the built-in copy of 1.0.36 to 1.1.x.

Persian next words and completions come from a small language model trained by Mirza (`MirzaNextWordLm`,
`MirzaLmPredictor`, `MirzaLmPieces`; run by ONNX Runtime 1.31.1, MIT licence). Every build ships it in
`mirza/src/main/assets` (`nextword_lm.int8.onnx`, 13 MB, and `nextword_lm_pieces.tsv`), kept in git like the other data
files. `mirza/nextword_lm.sha256` holds their SHA-256; the `verifyNextWordModel` task (run before every build) stops the
build if a file is missing or differs. A new model is put in with `scripts/nextword_lm_assets.sh <folder>`, which also
rewrites the checksums and the bench's reference answers. Its training sources and licences are the table row above and
the NEXTWORD_LM notice in the app's settings (`MirzaLicences`).
A `language_model` content pack, if the site ever lists one, replaces the built-in copy from the next start
(keyboard/UPDATES.md, section 7); without one the built-in copy is used from the first Persian typing. The speed gate
(slowest 5% of runs above 20 ms, three slow answers at most) drops the model for good on that install and keeps the word
tables; a file that cannot be read keeps the tables too. The model runs on the phone, reads only the words before the
cursor, sends nothing and learns nothing; it adds words to the strip and never changes what space writes.
`-PlmTest=true` still makes the owner's side-by-side test package (`.lmtest`), now with the same assets.

### English next-word model (21 Dec 2026, owner: «برای انگلیسی هم می‌خوایمش»)

A second model of the same shape (e1: 8.8M parameters, 16,000 pieces, int8, 13 MB) gives next words and completions on
the English keys (`MirzaLmLanguage.ENGLISH`, `MirzaNextWordLm.english`). It is in no build and not in git: the phone
downloads the packs `language_model_en` and `language_model_en_pieces` only after the person asked for them: from the
offer in the top bar (`MirzaEnglishOffer`, below) or from «مدل‌های میرزا», whose English row shows once a manifest of
the site names the pack (tap to download; tap an installed model to remove it). It is loaded when the English keys first
come up, has its own speed gate and counters, and is asked only in an ordinary text field with suggestions on and not
in private mode, as the Persian model is. It gives the strip's words only: the swipe's ranking, the touch areas and the
personal layer stay Persian (not measured for English yet). Trained by Mirza on lower-case text from
HuggingFaceFW/fineweb (ODC-By 1.0), allenai/soda (CC BY 4.0), Tatoeba English (CC BY 2.0 FR), OpenAssistant/oasst1
(Apache 2.0) and HuggingFaceTB/everyday-conversations-llama3.1-2k (Apache 2.0): the NEXTWORD_LM_EN notice in
`MirzaLicences`. The training run writes a plain graph; `scripts/nextword_lm_cached.py` turns its checkpoint into the
graph the keyboard runs (pieces after a cache), the pieces file and the tests' reference answers. Measured against the
English tables with the keyboard's own counting: `scripts/typing_bench_lm_en.sh` (keyboard/TYPING_BENCH.md).

The offer (`MirzaEnglishOffer`, `MirzaEnglishOfferBar`): a chip in the top bar, «کلمه‌ی بعدی انگلیسی را هم حدس بزنم؟ ۱۳
مگابایت» with «دانلود» and «فعلاً نه», for a person whose typing of the last 7 days is at least 30% English letters and
200 English words. The measure is counts per day kept on the phone only (letters, English letters, English words; no
text, nothing sent, nothing counted in private mode or a sensitive field). It shows at a keyboard open, leaves at the
first key, at most once in 14 days and 3 times in all, and never after a download or a second «فعلاً نه»; never in
private mode or a field that is not plain text. On a metered line «دانلود» asks once more («دانلود» / «با وای‌فای»);
«با وای‌فای» leaves the files to the background look, which downloads pack files on Wi-Fi only. One line in the bar
says the model is ready once it was downloaded and read (no restart).

Kept: the keyboard engine (`ime/`, `api/`), the build setup, and three language packs.
Removed: every other language pack, the themes and quick-text add-on packs, store assets and the Bazel build.

Mirza's changes are listed in git history under this folder (`git log -- fullkeyboard`).
Owner decision for this base: 2026-11-22 (Trello card «کیبورد کامل میرزا ۱.۰»).

Release install (30 Nov 2026): R8 shrinks and drops unused resources (`mirza/proguard-rules.pro`; not obfuscated, the native
dictionaries register classes by name); only the `fa` and `en` locales; only the Persian and English packs (the Arabic pack
is in debug builds only; its settings row is hidden until a download exists); phone ABIs only (arm64-v8a, armeabi-v7a).
Debug builds keep everything, for the emulator and the unit tests.

Build (on uln, never on the workstation; the app module is `:mirza`, `:ime:app` is only the engine library):
`cd fullkeyboard && ./gradlew --max-workers=4 :mirza:testDebugUnitTest :mirza:assembleDebug`
→ `mirza/build/outputs/apk/debug/mirza-debug.apk`. Emulator steps: `keyboard/EMULATOR_TESTING.md`.

Arabic keys use Noto Sans Arabic (Medium, Bold) by the Noto Project, SIL Open Font License 1.1
(`mirza/licenses/NotoSansArabic-OFL.txt`); Persian and English keys use Vazirmatn v33.003 (Regular, Bold; `mirza/src/main/res/font/vazirmatn_*.ttf`), SIL Open Font License 1.1 (`mirza/licenses/Vazirmatn-OFL.txt`, Copyright 2015 The Vazirmatn Project Authors).

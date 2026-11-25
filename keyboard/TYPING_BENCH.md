# Mirza full keyboard — typing-quality bench (plan WP F3)

One repeatable number for Persian suggestion and swipe quality (spec پ۵, پ۶; the base for ب۳ and پ۴ج).
It runs on the JVM with the unit tests (no emulator, no phone) and gives the same numbers on every run.

Rerun (from `fullkeyboard/`, on uln): `scripts/typing_bench.sh` — prints the report below (also written to
`mirza/build/typing-bench/report.txt`). It also runs inside `./gradlew :mirza:testDebugUnitTest`.
The bench measures only; it never fails because a number got worse. Compare against the baseline by hand.

## Baseline (24 Nov 2026, `feature/full-keyboard` at 596ea90, full keyboard 1.0.13-alpha14)

Rerun on 25 Nov 2026 (wave 1, after the review fixes below): every number is the same. Only the test set's checksum
changed, from `189630a29f97` to `ebee2c3b9910`, because each row now carries its licence and author (same 300
sentences, same order).

```
Mirza typing bench (F3). Test set: 300 sentences {conversational=150, formal=150}, sha256 ebee2c3b9910

Suggestions: correct word among the 3 shown        all   conversational   formal
  words                                              2579     1079     1500
  before typing (word after a word)                 14.9%    12.1%    16.8%
  after 1 letter                                    28.6%    27.5%    29.4%
  after 2 letters                                   30.1%    32.5%    28.3%
  after 3 letters                                   42.3%    45.0%    40.4%
  after 4 letters                                   44.3%    50.3%    40.6%
Keystrokes saved                                    24.0%    24.5%    23.7%
Words in the dictionary                             91.8%    94.0%    90.2%
Space after the full word writes it                 94.5%    96.0%    93.4%
Space changes a correctly typed word                 1.9%     2.2%     1.6%

Swipe: 200 most frequent dictionary words (2+ letters)        top 1    top 3
  exact path through key centres                                    83.5%    86.5%
  turning points moved by 0.25 key width (3 seeds)                  68.8%    71.2%
```

Exact-path swipe misses (word → what was written): باشه→روسیه, بله→به, می‌کنم→می‌دونم, می‌شه→چیه, چرا→چناران,
دوست→درست, کی→ولی, ببین→بین, بیا→با, جلسه→حاشیه, داری→اداری, دقیقه→به, می‌کنه→متاسفانه, پروژه→مزرعه, اضافه→تقابل,
پرداخت→مدت, می→چی, کیبرد→تولید, اصلا→واقعا, می‌خوای→نسل‌های, می‌کنی→نیروی, نمی‌شه→نسیه, یک→ثبت, اوکی→توکلی,
می‌آم→می‌ام, شد→سید, ان‌شاءالله→انشالله, گفت→نفت, وی→ای, های→عالی, کشور→نور, تیم→هستم, دو→تو.
Short words and colloquial verbs fail most. Spec پ۶ asks 9 of 10 on a real phone; the clean synthetic path already
gives 8.4 of 10.

## What each number means

- **Correct word among the 3 shown, after k letters**: of the words still not finished after k letters, the share
  whose exact spelling is in the strip (the 3 words the user sees). "Before typing" counts only words that follow
  another word in the same sentence (next-word prediction). The typed letters themselves always take one of the 3
  places, as on the phone.
- **Keystrokes saved**: 1 − (taps with the keyboard's help ÷ taps by hand). By hand = every letter (2 taps for a
  shift or long-press letter, 1 for the half-space key) plus a space. With help, the simulated user picks the word as
  soon as it is in the strip (1 tap; the keyboard adds the space), or types it and lets space write it when space
  writes the right word; otherwise pays the by-hand cost. This is an upper bound for a user who always notices the
  strip.
- **Words in the dictionary**: share of test words the main dictionary knows (explains most misses).
- **Space after the full word writes it**: after typing the whole word (without its half-space), space writes the
  right word. **Space changes a correctly typed word**: auto-correct damage — the user typed the exact word and space
  wrote another one (spec پ۴).
- **Swipe top 1 / top 3**: the word written / the word among the 3 shown, for the 200 most frequent dictionary words
  with 2 or more letters.

## Method

Test set: `fullkeyboard/mirza/src/test/resources/typing_bench/testset.tsv`, built by
`fullkeyboard/scripts/typing_bench/build_testset.py`.
- Conversational: 150 Tatoeba Persian sentences (https://tatoeba.org). Each row keeps its Tatoeba sentence number and
  its author's Tatoeba username (from the official export `pes_sentences_detailed.tsv.bz2`), and its own licence:
  CC BY 2.0 FR (https://creativecommons.org/licenses/by/2.0/fr/), or CC0 1.0 if Tatoeba's `sentences_CC0` export
  lists it (none of the 150 does, export of 25 Nov 2026).
- Formal: 150 sentences from the test part of UD_Persian-PerDT (Universal Dependencies,
  https://github.com/UniversalDependencies/UD_Persian-PerDT), CC BY-SA 4.0
  (https://creativecommons.org/licenses/by-sa/4.0/); sent_id kept. Contributors: Mohammad Sadegh Rasooli, Pegah
  Safari, Amirsaeid Moloodi, Alireza Nourian. Citation: Rasooli, Kouhestani and Moloodi, "Development of a Persian
  syntactic dependency treebank", NAACL-HLT 2013; Rasooli, Safari, Moloodi and Nourian, "The Persian Dependency
  Treebank Made Universal", 2020.
- The file has no single licence: each row carries its own (columns `licence` and `author`). It is test data only
  and is not in the app. `build_testset.py --attribute` refreshes those columns from the Tatoeba exports.
- No Mirza user text or speech.
- Kept: only Persian letters of the layout, half-space and . ، ؟ ! ؛ : « », 3–16 words; Arabic ي ك changed to ی ک,
  vowel marks and tatweel removed (as `nextwords.py`). Spelling otherwise as written (for example «می رفتم» with a
  space stays two words).
- Split from the keyboard's data: a candidate sentence is dropped when its letters (spaces and half-spaces ignored)
  are a sentence of any corpus the word list or next-word table came from: Leipzig `fas_news_2020_100K` and
  `fas_newscrawl_2011_100K` (word list, `MIRZA_FORK.md`), `pes_wikipedia_2021_1M` and `pes_community_2017` (next-word
  table, `nextwords.py`). Dropped: 6, 4, 8 and 349 sentences. Word pairs of course still occur in those corpora; the
  check removes only whole repeated sentences.
- The 150 per register are the first by SHA-1 of the sentence: no random state, same inputs give the same set.

Typing replay (`mirza/src/test/java/app/getmirza/keyboard/full/bench/`), under Robolectric with the full keyboard's
merged resources:
- Real code: the Persian layout (`57fe6e29…`) loaded at 411 dp width; the engine's touch-to-key step
  (`ProximityKeyDetector`, set up as `AnyKeyboardView` does) decides which key each tap at the key centre hits, and
  the replay sends that key's letter and its nearby letters, as `PointerTracker` does (until 25 Nov the replay sent
  the intended letter whatever key was found, so a touch-mapping fault would not have moved the numbers; checked:
  moving every tap 0.6 key width to the left now types «پبدکپ» for «میروم» and the bench stops);
  the dictionary add-on the keyboard picks for that layout, with the shipped `persian_words_1.dict` and the engine's
  native C++ lookup (`ime/dictionaries/jnidictionaryv2`, compiled for the build machine with g++ on first run);
  `SuggestImpl` and `SuggestionsProvider` with Mirza's defaults (auto-pick medium, next words medium, contacts off,
  empty user dictionary); `MirzaHalfSpace.install` and `MirzaNextWords.install` reading the app's assets; and
  `MirzaSuggestionsPolicy.trim`.
- Repeated in the harness (a few lines each, marked in the code): what `performUpdateSuggestionsTimed` sends to the
  strip and what space writes; calling `getNextSuggestions` after each word; resetting at a sentence end.
- A word with a half-space is typed joined («میروم»), as the half-space rewriter expects, because the engine treats
  the half-space key as a word separator (PERSIAN_WEAKNESSES ۶).
- The next-word state follows the true text, as if every earlier word ended up right.

Swipe replay: `GestureTypingDetector` built as `AnySoftKeyboardWithGestureTyping` builds it (15 candidates, the app's
dimensions) with the words of every loaded dictionary. A synthetic path goes through the key centres of the word's
letters (half-spaces skipped, a repeated key once), one point every 6 px. Jitter moves each turning point by a normal
offset of 0.25 key width (seeds 1, 2, 3). The candidates are read from `getCandidates`, as the keyboard does.

Determinism: every random choice uses a fixed seed. One test-only adjustment: the detector stores words in a
`HashMap` keyed by key objects, whose order changes in every process, so candidates with equal scores swap places
between runs (seen: 82.5% vs 84.0% top 1). The bench reorders that map by key position after loading; the keyboard
itself is unchanged. On phones this order is still random — a finding for A7, not fixed here.

Not a keyboard change: test code, test data, two test dependencies and `includeAndroidResources` in
`mirza/build.gradle`. No version bump.

## What this bench does not measure

- Real fingers and real phones: taps land exactly on key centres (no typos, no fat-finger errors), and swipe paths
  are straight lines with simple noise, not human strokes with speed and curvature. Spec پ۶ (9 of 10 on a real
  phone) still needs the owner's phone.
- Timing: the swipe's minimum time and length checks in the keyboard service, and every speed budget (F2).
- Users who correct typos, use backspace, or ignore the strip; learning from the user's own typing (the user
  dictionary and next-word memory are empty here).
- Words the engine splits at the half-space key, punctuation, digits, English words, and sentence starts.
- Screen size: one 411 dp portrait layout at mdpi.
- Whether the 300 sentences represent what Mirza users write: Tatoeba is short, often translated everyday text;
  PerDT is mixed formal prose. Neither is chat-style Persian.

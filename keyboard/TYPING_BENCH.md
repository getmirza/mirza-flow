# Mirza full keyboard — typing-quality bench (plan WP F3)

One repeatable number for Persian suggestion and swipe quality (spec پ۵, پ۶; the base for ب۳ and پ۴ج).
It runs on the JVM with the unit tests (no emulator, no phone) and gives the same numbers on every run.

Rerun (from `fullkeyboard/`, on uln; the monkeytype part needs `scripts/typing_bench/fetch_monkeytype.py` once): `scripts/typing_bench.sh` — prints the report below (also written to
`mirza/build/typing-bench/report.txt`). It also runs inside `./gradlew :mirza:testDebugUnitTest`.
The bench fails only on its regression floors (the swipe numbers, in `TypingQualityBenchTest`: Persian 200 list, and the monkeytype floors when the lists are fetched). Every other number is compared against the baseline by hand. The six-factor swipe sweep runs only with `scripts/typing_bench.sh --sweep`.

## Personal layer of the next-word model (card 133dcxZR, ن۳۳, 10 Dec 2026)

`MirzaPersonalLm`, a port of the bench's reference (`lab/small-fa-bench/nextword/personal.py`, class `User`): the
words this person writes after the last two words, the last word and alone, counted on the phone only (half-life
20,000 words, Witten-Bell), mixed as P = a·U + (1−a)·M with one weight per amount of history (0.2 at first, one EM
step of 0.02 per learned word, kept in [0.02, 0.95]; a written word outside the model's answers gets M = 1e-4, as the
reference scores M for every word). It is mixed into all three uses of the model through `MirzaNextWordLm.wrap`: the
strip's words, the swipe's ranking (`MirzaSwipeLm`) and the touch areas (`MirzaTouchBias`). The user dictionary stays
(state 4).

What it learns (review of 38796346): only words the person typed from the keys or picked, taught with the next
question when that word is the last one before the cursor. Never text the cursor walks over, never in private mode,
incognito or a sensitive field, and nothing after a private stretch in the same field (the model then gets no words
before, as the engine's next-word context is cut). A word only the person knows is offered from its second time.

Cost: U is computed only for the words asked about, from running totals per history; the person's words offered come
from best-8 lists per history and per first letter. Load, save and clear run on the model's one thread. Stored in
`noBackupFilesDir/mirza_personal_lm.txt` (the branch's unreleased version 1 file in `filesDir` is deleted), read and
written line by line, written with fsync and a rename at a close after 100 new words or 5 minutes since the last write
(a clear goes at once), damaged lines skipped and counted. A store that cannot be read (an error, out of memory, an
unknown first line) is kept and never written over in that process. At most 20,000 counts per level for this release;
a level over it is pruned to 90%, so the sort runs now and then, not at every close. A word followed directly by
punctuation («…می‌روم.») is learned. «پاک کردن یادگیری» in the keys settings
erases it. Daily event: `picks_from_personal`.

`fullkeyboard/scripts/typing_bench_lm.sh` (uln, JVM). The layer learns each set in its order, as one person writing it.

| | Test set (300 unrelated sentences) | One writer (205 paragraphs, 10k words; not in git) |
|---|---:|---:|
| Keystrokes saved, ranked completions → + layer | 42.7% → 42.8% | 37.2% → 41.0% |
| Swipe top 1, odd, exact path → + layer | 87.9% → 87.8% | 85.1% → 85.5% |
| Swipe top 1, odd, moved 0.25 key → + layer | 80.5% → 80.3% | 77.5% → 78.0% |
| Layer's added CPU per key, p95, last tenth | 0.1 ms | 0.1 ms (1.6 ms before the review's fixes) |

Typo fixes do not use the model: space writes another wrong word 6.6% with and without the layer.
At its cap (`PersonalLayerCapBenchTest`, uln JVM, measured with about 74,000 counts, a little over 3 × 20,000):
added CPU per question p95 0.05 ms, learning a word p95 0.01 ms; heap 19.6 MB; the store 3.6 MB of text, written
(synced) in 0.3 s and read in 0.6 s; pruning a level over its cap 0.3 s. All on the model's thread at a close or start.

## Next-word model in every build (1 Dec 2026, full keyboard 1.0.36)

The owner asked (1 Dec) that the small next-word model (g1, 8.8M parameters, int8, 13 MB; MIRZA_FORK.md) ship in every
build. **This JVM bench does not show it:** `scripts/typing_bench.sh` printed the same numbers with and without the model
(Persian keystrokes saved 26.6% / 26.1% / 27.0%, the wave 2a baseline below), because the bench asks the word tables
directly and not the model's worker. Wiring the model into this bench is not done.

The model's own numbers come from the training bench's counter (`ngram.evaluate`, hub `lab/small-fa-bench/STEP8_GPU.md`):
same 200 lines per set, same counting as the tables. Measured on 1 Dec 2026 on the shipped int8 weights
(`model.int8.onnx`, the same weights as `nextword_lm.int8.onnx` without its past-token cache):

| Keystrokes saved | keyboard now (tables) | g1 float (27 Nov) | **g1 int8 (shipped)** |
|---|---|---|---|
| Colloquial, Telegram-like | 22.0% | 33.5% | **32.2%** |
| Formal web | 38.8% | 55.4% | **54.2%** |

Int8 costs about 1.2–1.3 points. The words counted differ a little from the 27 Nov rows (1495 vs 1536 on Telegram), so
compare the columns as estimates, not to the tenth.

## Work package A7 (26 Nov 2026): swipe ranked by letter coverage

The swipe decoder (`GestureTypingDetector`) matches the finger's path only at its turning points, so a letter the finger
passes in a straight line counts for nothing and a more common word with another letter there wins («جلسه» became
«محاسبه», «بر» «در», «کیبرد» «کاربرد»; all three now come out right). Added: the 15 best candidates are ranked again with, for each of their letters in
order, how far the real path stays from that letter's key beyond 1.5 halves of the key's smaller side (a path through
or next to the key costs nothing; a missed letter does not use up the path). Weight 8 per pixel
(`MirzaSwipeRanking`, set by the service; the bench asserts the values). Work: letters × path points for 15 words,
once per swipe, nothing on the key-press path.

Sweep (exact top 1 / moved top 1 / moved top 3 on the Persian 200; monkeytype Persian and English exact top 1), weight:tolerance:
0 (before): 88.0 / 76.2 / 83.5; 60.0; 78.3 · 1:1 90.5 / 76.5 / 84.0; 65.1; 80.8 · 4:1 90.5 / 77.0 / 83.8; 70.3; 82.3 ·
4:1.5 90.5 / 79.2 / 85.2; 68.2; 81.3 · 8:1.5 (shipped) 90.5 / 79.3 / 85.3; 69.7; 81.8. A first version that took each
letter's nearest point anywhere later in the path lost 4–10 points on the moved paths (a wobbly path matched a later
pass and used up the rest of the word); taking the first point within reach fixed it.

Same test set, words and seeds; "before" is `feature/full-keyboard` at 5d9c3fb, measured the same day.

| Number | Before | After |
|---|---|---|
| Persian 200 swipe, exact path, top 1 / top 3 | 88.0 / 94.5 | **90.5** / 94.5 (9 of 10: the A7 target) |
| Persian 200 swipe, moved 0.25 key width, top 1 / top 3 | 76.2 / 83.5 | 79.3 / 85.3 |
| Monkeytype Persian (196), exact top 1 / top 3 | 60.0 / 75.9 | 69.7 / 83.1 |
| Monkeytype Persian, moved, top 1 / top 3 | 46.7 / 64.8 | 57.3 / 73.3 |
| Monkeytype Persian_1k, exact top 1 / top 3 | 67.7 / 83.8 | 74.2 / 87.9 |
| Monkeytype English (200), exact top 1 / top 3 | 78.3 / 85.4 | 81.8 / 88.4 |
| Monkeytype English, moved, top 1 / top 3 | 64.8 / 75.3 | 71.2 / 79.8 |
| Monkeytype English_1k, exact top 1 / top 3 | 75.8 / 86.3 | 81.1 / 89.2 |
| Tap typing: suggestions, keystrokes, typos, English | | same (every line identical) |

Floors raised (`TypingQualityBenchTest`): Persian 200 exact top 1 87 → 90, moved top 3 82 → 84, new moved top 1 78;
monkeytype Persian exact top 1 58 → 68, English 77 → 80.
Still missed on the exact path (19 of 200): the «می‌…» verbs against «می‌دونم» forms (same corners), «باشه» → «باشی»,
«بله» → «به», start-key misses («وی» → «ولی»). Not measured: a real finger (the owner's phone, human gate).

## Work package A6 (26 Nov 2026, after review 1): probability-sized touch areas (spec پ۴ج)

Test: `TouchReplayBenchTest` (reports in `mirza/build/typing-bench/touch-replay*.txt`). Each letter of the bench
sentences is tapped on the real phone-size layout through the engine's real touch-to-key step. Every tap goes once
through the drawn keys and once through Mirza's touch areas (a paired run). **Noise model (synthetic; no recorded
touches yet):** each tap lands at the key's centre plus an independent normal offset, standard deviation σ × the key's
width across and σ × its height down; no systematic thumb drift. The context for the next letter is the letters the
touch-area run produced, pushed after each letter as the keyboard service does. Letters only on a long press are not
counted. Strength and maximum shift were chosen on the even-numbered sentences (`touch-replay-sweep.txt`, strengths
1.5 to 8); the numbers below are the odd-numbered sentences and an out-of-list set (`typing_bench/touch_oov.tsv`:
names, brand names and Persian loan verbs on the Persian page, Finglish on the English page, minus any word in the
keyboard's lists), 3 seeds each.

Shipped settings (review 1): the areas act **only on touches outside every drawn key** (the gaps), so a touch inside a
drawn key always selects it; a border moves at most 0.15 of the key's shorter side; full move at a letter about
e^4 ≈ 55 times likelier than average (`MirzaTouchBias.DEFAULT_STRENGTH` 4.0).

| Set, σ | Letters | Wrong, drawn keys | Wrong, touch areas | Fixed | Stolen | Stolen inside the drawn key |
|---|---|---|---|---|---|---|
| Persian, 0.15 | 15,678 | 11 | 5 | 6 | 0 | 0 |
| Persian, 0.20 | 15,678 | 141 | 117 | 34 | 10 | 0 |
| Persian, 0.25 | 15,678 | 699 | 544 | 175 | 20 | 0 |
| Persian out-of-list, 0.20 | 1,164 | 10 | 5 | 5 | 0 | 0 |
| Persian out-of-list, 0.25 | 1,164 | 35 | 31 | 9 | 5 | 0 |
| English, 0.15 | 6,318 | 3 | 1 | 2 | 0 | 0 |
| English, 0.20 | 6,318 | 52 | 37 | 16 | 1 | 0 |
| English, 0.25 | 6,318 | 251 | 215 | 45 | 9 | 0 |
| English (Finglish) out-of-list, 0.20 | 846 | 8 | 4 | 4 | 0 | 0 |
| English (Finglish) out-of-list, 0.25 | 846 | 27 | 26 | 4 | 3 | 0 |

"Stolen": right with the drawn keys, wrong with the touch areas. Not shipped, for comparison: letting the areas also
move up to 0.15 inside a key's border gives Persian σ 0.20 141 → 114 and σ 0.25 699 → 511, but takes 1 letter from
inside its own drawn key at each of those levels (and 1 on each out-of-list set). Centre taps (σ = 0): no wrong letter.
Cost per touch on the JVM of this server: 327 ns drawn keys, 339 ns touch areas (context pushed on the key path; the
touch path allocates nothing; the test fails above 20 µs). Not measured: real fingers (systematic offsets are larger
than this model); the effect on suggestions (the nearby-letter list starts with the chosen letter); Arabic (no Arabic
test set).

## Work package D1b (26 Nov 2026): real words the list lacks, ambiguous half-space forms

D1 second review, D1-R2. Space kept rewriting real words the word list lacks («مسته» → «پسته», «رافق» → «بافق») and
the joined form «میدانی» (a word: «پژوهش میدانی») into «می‌دانی». Added: `persian_realwords.tsv` (56,060 words seen
10+ times in the same four Leipzig corpora but not in the typo table, with their corpus score; 1.0 MB, about 270 KB
compressed in the app; parsed on the fixer's start-up thread). Space keeps such a word unless the fix scores more than
120 points (about 500 times more common) above it; the fix stays in the bar. A joined half-space form that is a
common plain word plus «ی» (29 of the 4,694 pairs, such as «میدانی», «میلادی», «میامی») stays; the half-space form
is offered in the bar.

Same test set, typos and swipe words; "before" is `feature/full-keyboard` at 1169ca3.

| Number | Before | After |
|---|---|---|
| Space changes a correctly typed word | 0.3% (7 words) | 0.2% (5 words) |
| Typos corrected by space (all kinds) | 62.8% | 62.6% |
| … neighbour key / missing / doubled / swapped | 67.2 / 24.8 / 82.7 / 61.8% | 67.1 / 24.0 / 82.7 / 61.7% |
| Typo: space writes another wrong word | 6.8% | 6.6% |
| Typo: right word among the 3 | 73.5% | 73.5% |
| Keystrokes saved | 26.6% | 26.6% |
| Suggestions after 1–4 letters, next word, swipe, English | | same |

The two fixed words are «مسته» and «رافق». The five still changed are test-set spellings the corpora do not vouch
for («ماشیینها», «بیماریی», «بلمها», «کازه») and «میده» (written «می‌ده» by the half-space table). Gap 150 was tried
first: the same two words fixed, but typo fixes fell to 62.0% (53 bench typos are in the table, 79–150 points below
their word). Not solved by the gap: a real word far rarer than a near word («باهش» against «باشه», 232 points).

### D1b review 1 (26 Nov 2026): reviewed real-word lists and half-space pairs

Fixes for the first D1b review (F1, F2). `realwords_keep.tsv`: of the 2,994 table words space still
replaced, 740 judged real are marked "always keep" (score 255; the fix stays in the bar). `realwords_drop.tsv`: 499
corpus typos (101–120 points below their fix, swaps, doubled letters, two named by the reviewer) dropped from the table
(55,561 words now). The runtime «…ی» rule is replaced by the 29 hand-reviewed pairs in `halfspace.py`: 11 bogus pairs
deleted («میلادی» stays, «می‌لادی» is gone from the lists), 3 bar only («میدانی», «میمونی», «آنهای»), 15 fixed on space
(«میگی», «میشی», «میری», «دانشآموزی»). All three columns measured on the same day, same bench.

| Number | Base (`feature/full-keyboard`) | D1b at review (cf343e7c) | After review fixes |
|---|---|---|---|
| Space changes a correctly typed word | 0.3% | 0.2% | 0.2% |
| Typos corrected by space (all kinds) | 62.8% | 62.6% | 62.3% |
| … neighbour key / missing / doubled / swapped | 67.2 / 24.8 / 82.7 / 61.8% | 67.1 / 24.0 / 82.7 / 61.7% | 66.7 / 23.5 / 82.7 / 61.2% |
| Typo: space writes another wrong word | 6.8% | 6.6% | 6.6% |
| Typo: right word among the 3 | 73.5% | 73.5% | 73.5% |
| Keystrokes saved | 26.6% | 26.6% | 26.6% |
| Suggestions after 1–4 letters, next word, swipe, English | | same | same |

The 0.3-point drop in typo fixes is the price of the 740 always-kept words (bench typos that hit a word on that list are
now left as typed; the fix is in the bar). Not reviewed by hand: about 5,000 newly kept words with a missing letter or a
near key less than 100 points below their fix.

### K4 (27 Nov 2026): the rest of the real-word table hand-reviewed

The 5,020 newly kept words of `persian_realwords.tsv` that no one had read (D1b review 1, last paragraph) were reviewed:
213 typos left out of the table (Space fixes them again), 4,807 marked "always keep" (`keyboard/reviews/REALWORDS_REVIEW.md`).
"Before" is `feature/full-keyboard` at aba6516b, measured the same day on the same bench.

| Number | Before | After |
|---|---|---|
| Space changes a correctly typed word | 0.2% | 0.2% |
| Typos corrected by space (all kinds) | 62.3% | 62.3% |
| … neighbour key / missing / doubled / swapped | 66.7 / 23.5 / 82.7 / 61.2% | 66.7 / 23.5 / 82.7 / 61.2% |
| Typo: space writes another wrong word | 6.6% | 6.6% |
| Typo: right word among the 3 | 73.5% | 73.5% |
| Every other line of the report | | identical |

None of the 213 dropped typos is among the bench's 5,948 seeded typos, so the numbers do not move. Real-word audit after
the rebuild: 0 unreviewed kept words; Space writes the near word for all 213.

## Work package Q (26 Nov 2026): English, monkeytype lists, swipe and case

Added to the bench: an English set (Tatoeba English, 150 conversational sentences, `testset_en.tsv`, built by
`scripts/typing_bench/build_english_testset.py`) run on the full keyboard's English layout and dictionary, and the four
monkeytype lists (`english`, `english_1k`, `persian`, `persian_1k`; GPL-3.0; fetched with
`scripts/typing_bench/fetch_monkeytype.py` at a pinned commit into `mirza/build/typing-bench/monkeytype/`). The
monkeytype lists are NOT in the repository or in the app. Each list is typed as one running text in list order, so
"before typing" and next word are meaningless there (the lists are random). Also written: `monkeytype-letter-misses.tsv`
(what the strip showed, with each word's dictionary score) and `monkeytype-swipe-details.tsv` (the three top candidates
with scores), both in `build/typing-bench/`.

Persian suggestion, typo and keystroke numbers did not change (same as the wave 2a table below). Changes:
1. **Swipe frequency factor 2.5 → 1.5 dp** (`mirza/src/main/res/values/mirza_dictionary_defaults.xml`). The score is the
   path distance minus factor × frequency, so a common word beat a rarer word with the exact path (monkeytype Persian:
   «خار» (score 77) lost to «از» (246), «گریزان» (63) to «میزان» (164)). Sweep (report section "Swipe frequency factor"):
   1.0 gives the best monkeytype Persian numbers but costs 5.5 points of top 3 on the 200 Persian words; 1.5 keeps the
   200 list within 2 points and gains on monkeytype.
2. **Case duplicates take no place in the strip** (`MirzaSuggestionsPolicy.trim`): typing «i» showed «i», «I», «in»;
   now «i», «in», «is». English after 1 letter 23.5% → 25.0% (Tatoeba set).

| Number | Before | After | Note |
|---|---|---|---|
| Persian 200 swipe, exact top 1 / top 3 | 89.0 / 95.0 | 88.0 / 94.5 | −1.0 / −0.5 |
| Persian 200 swipe, moved 0.25 key width, top 1 / top 3 | 74.5 / 85.7 | 76.2 / 83.5 | +1.7 / −2.2 |
| Persian suggestions, keystrokes, typos | (unchanged) | (unchanged) | same as wave 2a |
| Monkeytype Persian (196): swipe exact top 1 / top 3 | 44.1 / 67.7 | 60.0 / 75.9 | +15.9 / +8.2 |
| Monkeytype Persian: swipe moved, top 1 / top 3 | 32.1 / 52.5 | 46.7 / 64.8 | +14.6 / +12.3 |
| Monkeytype Persian_1k (998): swipe exact top 1 / top 3 | 54.3 / 75.9 | 67.6 / 83.7 | +13.3 / +7.8 |
| Monkeytype Persian (196): after 1 / 2 / 3 / 4 letters | 7.2 / 17.2 / 49.7 / 67.4 | same | not changed |
| Monkeytype English (200): swipe exact top 1 / top 3 | 78.3 / 86.9 | 78.3 / 85.4 | top 3 −1.5 |
| Monkeytype English: swipe moved, top 1 / top 3 | 65.7 / 78.5 | 64.8 / 75.3 | −0.9 / −3.2 (cost of 1.5) |
| Monkeytype English_1k: swipe exact top 1 / top 3 | 71.3 / 86.6 | 75.8 / 86.3 | +4.5 / −0.3 |
| Monkeytype English (200): after 1 / 2 / 3 / 4 letters | 13.1 / 36.7 / 65.1 / 78.6 | 13.1 / 40.0 / 66.4 / 80.0 | 2–4 letters up (case rule) |
| Monkeytype English_1k: after 1 / 2 / 3 / 4 letters | 3.9 / 14.7 / 47.1 / 69.7 | 4.0 / 16.1 / 48.9 / 71.8 | up |
| Monkeytype keystrokes saved (english / english_1k / persian / persian_1k) | 28.7 / 24.3 / 21.7 / 24.9 | 29.3 / 25.0 / 21.7 / 24.9 | |
| English (Tatoeba): after 1 / 2 / 3 / 4 letters | 23.5 / 28.9 / 45.2 / 47.2 | 25.0 / 29.5 / 46.3 / 47.8 | |
| English (Tatoeba): keystrokes saved | 24.3% | 24.8% | |

Not changed, not yet fixed (evidence in the diagnostic files):
- **English frequency order.** The English list is old (2014). It scores «be» 173 below «by» 194, «have» 178 below
  «his» 190, «they» 174 below «the» 222 and «to» 215. After one letter the strip is the typed letter plus two
  completions, so common words lose (`monkeytype-letter-misses.tsv`). Tried: a linear fit of the dictionary score on
  Tatoeba counts (test sentences excluded). It did not put «be» above «by» (the fit gives «be» 169), so it was not
  shipped. Needs a rank-based source with a checked licence.
- **Persian rare words.** monkeytype Persian_1k is literary («شهرک» 124, «گریزان» 63, «پشتکار» 75) and the common words
  around it score 200–250; after one letter 956 of 1000 are missed. Our corpora (news, forums, Wikipedia) do not rank
  literary words. Needs a Persian frequency source with literary text and a checked licence.
- **Auto-correct on correct English words:** space changes 8.1% of correctly typed Tatoeba words (0.5% on the
  monkeytype lists). English has no typo guard (MirzaTypoFix is Persian only). Doubled letters are never corrected in
  English (0%).
- **Typed letters take a strip place** (product question, not changed): after one letter only two completions show.
- **English next word:** no English next-word data (0.8% before typing); Persian table only.

Load: on uln the bench took 1–25 minutes at load 40–500 (the English swipe builds a 165,000-word detector each time).

## Baseline (25 Nov 2026, wave 2a review fixes, full keyboard 1.0.15-alpha16)

```
Mirza typing bench (F3). Test set: 300 sentences {conversational=150, formal=150}, sha256 ebee2c3b9910

Suggestions: correct word among the 3 shown        all   conversational   formal
  words                                              2579     1079     1500
  before typing (word after a word)                 15.8%    13.1%    17.7%
  after 1 letter                                    29.7%    28.9%    30.2%
  after 2 letters                                   31.4%    33.8%    29.6%
  after 3 letters                                   43.9%    47.5%    41.5%
  after 4 letters                                   51.7%    56.8%    48.5%
Keystrokes saved                                    26.6%    26.1%    27.0%
Words in the dictionary                             94.5%    96.0%    93.4%
Space after the full word writes it                 97.6%    98.2%    97.1%
Space changes a correctly typed word                 0.3%     0.6%     0.1%

Typos: one error per test word of 3+ letters (seeded)  count  corrected  in the 3  left  wrong word
  neighbour key                                       1254      67.2%     82.5% 26.2%        6.6%
  missing letter                                      1287      24.8%     45.8% 62.8%       12.4%
  doubled letter                                      1287      82.7%     87.7% 13.9%        3.4%
  swapped letters                                     1287      61.8%     70.3% 31.2%        6.9%
  Arabic ي/ك                                           662      90.8%     90.8%  5.7%        3.5%
  joined half-space                                    171      67.3%     67.3% 31.0%        1.8%
  all                                                 5948      62.8%     73.5% 30.4%        6.8%

Swipe: 200 frequent words (2+ letters, fixed list)              top 1    top 3
  exact path through key centres                                    89.0%    95.0%
  turning points moved by 0.25 key width (3 seeds)                  74.5%    85.7%
```

### Before and after the wave 2a review (same test set, same typos, same swipe words)

"Before" is the D1 baseline below (pull request #66). What changed: space writes a typo fix only when it is
confident (a certain fix; a doubled letter; else a word scoring 40+ that leads every other word one error away by 10+
points); dropping a letter that is not a repeat is offered in the bar only; and 47 corpus misspellings («دانلد»)
left the word list (`dictionary/tools/misspellings.txt`).

| Number | D1 (#66) | Wave 2a |
|---|---|---|
| Space changes a correctly typed word | 0.5% | 0.3% |
| Typo: space writes another wrong word (all kinds) | 12.7% | 6.8% |
| … neighbour key / missing / doubled / swapped | 13.9 / 19.9 / 4.4 / 17.8% | 6.6 / 12.4 / 3.4 / 6.9% |
| … Arabic «ي/ك» / joined half-space | 5.1 / 5.3% | 3.5 / 1.8% |
| Typos corrected by space (all kinds) | 61.7% | 62.8% |
| … neighbour key / missing / doubled / swapped | 66.0 / 23.6 / 82.4 / 59.2% | 67.2 / 24.8 / 82.7 / 61.8% |
| … Arabic «ي/ك» / joined half-space | 90.8 / 67.3% | same |
| Typo: right word among the 3 | 71.2% | 73.5% |
| Typo: left as typed | 25.6% | 30.4% |
| Space after the full word writes it | 97.4% | 97.6% |
| Correct word in the 3 after 3 / 4 letters | 43.2 / 51.1% | 43.9 / 51.7% |
| Keystrokes saved | 26.5% | 26.6% |
| Next word, after 1 / 2 letters, words in the dictionary, swipe | | same |

Only "left as typed" rose (25.6% to 30.4%): that is the safety change asked for, typos the keyboard is not sure
about now stay as typed with the fix in the bar, instead of being turned into another wrong word (6.8% instead of
12.7%). Every other number is the same or better. The correctly typed words space still changes (7 distinct words; 0.3% of 2,579) are in
`build/typing-bench/changed-correct-words.tsv`: mostly test-set spellings («ماشیینها», «بیماریی») and half-space
forms («میده» → «می‌ده»).

## English next-word model (21 Dec 2026)

The same counting as the Persian tables above, on English text: the real English layout, dictionary and suggestion
engine type each line; a word in the strip's first three is picked (taps so far + 1), otherwise it is typed and ended by
a space. One engine answer gives both columns: the strip as it is today (the English tables), and the same strip with
the model's words merged in as the keyboard does (`MirzaNextWordLm.merge`). A word is found whatever its capitals.
Run: `scripts/typing_bench_lm_en.sh <model folder> <text folder> 300` (`EnglishModelBenchTest`); 300 lines per set,
seed 7, from the test part of the model's own text sets.

| set | words | next word in the 3: tables / +model | keystrokes saved: tables / +model | gain |
| --- | ---: | ---: | ---: | ---: |
| tatoeba (short sentences) | 2136 | 2.6% / 45.8% | 26.5% / 57.6% | +31.1 |
| soda (dialogue) | 2648 | 6.5% / 59.5% | 28.5% / 64.8% | +36.3 |
| fineweb (web text) | 4719 | 2.8% / 31.4% | 27.3% / 50.8% | +23.6 |
| all | 9503 | 3.8% / 42.1% | 27.4% / 55.9% | +28.4 |

Model time per key on the build machine (JVM, one thread): p50 10.4 ms, p95 20.1 ms, max 48.3 ms.

Limits: the lines are the training run's test files (`test_*.txt`; that they share no line with the training text was
not checked here) and come from the same three sources as the training text, so a person's own messages may gain less; the model had no time limit here, while the phone drops an answer that comes after the next key and the
speed gate (p95 20 ms) may switch the model off on a slow phone; phone speed and memory were not measured.

## Earlier baseline (25 Nov 2026, work package D1, pull request #66)

```
Mirza typing bench (F3). Test set: 300 sentences {conversational=150, formal=150}, sha256 ebee2c3b9910

Suggestions: correct word among the 3 shown        all   conversational   formal
  words                                              2579     1079     1500
  before typing (word after a word)                 15.8%    13.1%    17.7%
  after 1 letter                                    29.7%    28.9%    30.2%
  after 2 letters                                   31.4%    33.8%    29.6%
  after 3 letters                                   43.2%    46.8%    40.8%
  after 4 letters                                   51.1%    56.8%    47.6%
Keystrokes saved                                    26.5%    26.0%    26.8%
Words in the dictionary                             94.5%    96.0%    93.4%
Space after the full word writes it                 97.4%    98.1%    96.8%
Space changes a correctly typed word                 0.5%     0.7%     0.4%

Typos: one error per test word of 3+ letters (seeded)  count  corrected  in the 3  left  wrong word
  neighbour key                                       1254      66.0%     82.3% 20.1%       13.9%
  missing letter                                      1287      23.6%     42.7% 56.5%       19.9%
  doubled letter                                      1287      82.4%     87.4% 13.3%        4.4%
  swapped letters                                     1287      59.2%     63.1% 23.0%       17.8%
  Arabic ي/ك                                           662      90.8%     90.8%  4.1%        5.1%
  joined half-space                                    171      67.3%     67.3% 27.5%        5.3%
  all                                                 5948      61.7%     71.2% 25.6%       12.7%

Swipe: 200 frequent words (2+ letters, fixed list)              top 1    top 3
  exact path through key centres                                    89.0%    95.0%
  turning points moved by 0.25 key width (3 seeds)                  74.5%    85.7%
```

### Before and after D1 (all numbers, same test set, same typo set, same 200 swipe words)

The bench is deterministic: a number that did not move is shown as "same"; every change below is a real change of
behaviour on these sentences, not run-to-run noise. "Before" is `feature/full-keyboard` at 1e031e1 (1.0.14-alpha15)
with the new typo measurement and the fixed swipe list added to the bench (its other numbers are the 24 Nov baseline).

| Number | Before | After |
|---|---|---|
| Next word before typing | 14.9% | 15.8% |
| Correct word in the 3, after 1 / 2 / 3 / 4 letters | 28.6 / 30.1 / 42.3 / 44.3% | 29.7 / 31.4 / 43.2 / 51.1% |
| Keystrokes saved | 24.0% | 26.5% |
| Words in the dictionary (conversational / formal) | 91.8% (94.0 / 90.2) | 94.5% (96.0 / 93.4) |
| Space after the full word writes it | 94.5% | 97.4% |
| Space changes a correctly typed word | 1.9% | 0.5% |
| Typos corrected by space (all kinds) | 18.9% | 61.7% |
| … neighbour key / missing / doubled / swapped | 66.7 / 6.6 / 0.6 / 9.6% | 66.0 / 23.6 / 82.4 / 59.2% |
| … Arabic «ي/ك» / joined half-space | 0.0 / 43.3% | 90.8 / 67.3% |
| Typo: right word among the 3 | 23.8% | 71.2% |
| Typo: space writes another wrong word | 40.6% | 12.7% |
| Swipe top 1 / top 3, exact path | 83.5 / 86.5% | 89.0 / 95.0% |
| Swipe top 1 / top 3, jittered | 68.8 / 71.2% | 74.5 / 85.7% |

Only "neighbour key corrected" went down (66.7% to 66.0%, 9 of 1,254 typos): those are the engine's own picks
that D1 drops when no word is one error away, the price of writing far fewer wrong words (19.3% to 13.9% for this
kind). What moved each number: the word list (coverage, «و», half-space spellings), the typo fixer (typos, space
damage), the rebuilt next-word table (next word), the completion of half-space words (after 4 letters, keystrokes),
and the swipe decoder fix (swipe). Detail per change: `keyboard/CHANGELOG.md` and the D1 pull request.

Where the remaining typos fail (25 Nov, details in `mirza/build/typing-bench/typo-misses.tsv`): of 958 missing-letter
misses, 598 typos are themselves real words («کشیده» → «کشید»), which only sentence context can fix; 106 target words
are not in the dictionary. A near key that makes a more common word one letter shorter («راخ» → «را», not «راه»)
still loses to frequency.

## Earlier baseline (24 Nov 2026, `feature/full-keyboard` at 596ea90, full keyboard 1.0.13-alpha14)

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
- **Swipe top 1 / top 3**: the word written / the word among the 3 shown, for 200 frequent words with 2 or more
  letters: since D1 a fixed list (`typing_bench/swipe_words.txt`, the 200 most frequent words of the list before D1),
  so a new dictionary is measured on the same words. Before D1 the list came from the current dictionary.
- **Typos** (since D1): every distinct test word of 3 or more letters gets one error of each kind that applies; space
  then writes the intended word (**corrected**), the intended word is among the 3 (**in the 3**), space writes the
  typo (**left**), or space writes another word (**wrong word**, the worst outcome). Kinds: the key left or right of
  the intended key in the same row, tapped at its centre (**neighbour key**); one letter left out (**missing**); one
  letter typed twice (**doubled**); two neighbouring letters swapped (**swapped**); «ی/ک» typed as Arabic «ي/ك», as
  from another keyboard (**Arabic**); a half-space word typed without it (**joined half-space**). The first letter is
  never changed. The position comes from a fixed seed per word; the set depends only on the test set and the layout,
  so it is the same for any dictionary. Some typos are real words; they count as misses.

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
  table, `nextwords.py`). Dropped: 6, 4, 8 and 349 sentences. D1 added `fas_newscrawl_2019_1M` and `fas_news_2019_100K` to the word
  list; `build_testset.py --check` finds none of the 300 sentences in them (25 Nov 2026), so the set is unchanged. Word pairs of course still occur in those corpora; the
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

Typo replay (since D1): each typo is typed like a word (key centres, the touch step's nearby letters) with the
next-word state reset, and the strip and space are read as above. `build/typing-bench/` also gets the details:
`typo-misses.tsv`, `changed-correct-words.tsv` and `unknown-words.tsv` (diagnosis only, not part of the numbers).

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
- Real typing errors: the typo set is synthetic (one error per word, at key centres); real people make several
  errors per word, tap between keys and type fast. Users who use backspace or ignore the strip; learning from the
  user's own typing (the user dictionary and next-word memory are empty here; `MirzaLearningTest` covers learning).
- Words the engine splits at the half-space key, punctuation, digits, English words, and sentence starts.
- Screen size: one 411 dp portrait layout at mdpi.
- Whether the 300 sentences represent what Mirza users write: Tatoeba is short, often translated everyday text;
  PerDT is mixed formal prose. Neither is chat-style Persian.

## Step 2 (6 Dec 2026): whole-path shape ranking for swipe

`GestureTypingDetector.rankByShape`: the corner step keeps 16 candidates; each is ranked again by the mean distance
between the finger's path and the word's key-centre path, both resampled to 32 points (free 0.2 key, weight 16 px).
Sweep over weight 2-32 and free 0.2/0.5 and frequency factor 0.5/1.0/1.5: 8-32 are one plateau; 1.5 dp stays best.

| Number | Before | After |
|---|---|---|
| Persian 200, exact top 1 / top 3 | 90.5 / 94.5 | 93.5 / 96.0 |
| Persian 200, moved 0.25, top 1 / top 3 | 79.3 / 85.3 | 85.0 / 87.2 |
| Monkeytype Persian, exact / moved top 1 | 69.7 / 57.3 | 83.1 / 72.5 |
| Monkeytype Persian_1k, exact / moved top 1 | 74.2 / 61.7 | 86.3 / 76.6 |
| Monkeytype English, exact / moved top 1 | 81.8 / 71.2 | 88.4 / 79.6 |
| Monkeytype English_1k, exact / moved top 1 | 81.1 / 63.7 | 87.9 / 73.9 |

Weights were tuned on the 200-word list, the monkeytype lists were not used for tuning. Synthetic paths, not a real
finger (human gate).

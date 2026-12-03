# Real-word table: hand review of the unreviewed entries (K4, 27 Nov 2026)

Closes the open part of D1-R2 (`keyboard/reviews/D1_REVIEW_2.md`). Reviewer: Claude (Fable) for Mirza. A person's
spot-check is still needed; the samples at the end are for that.

## What was reviewed

`persian_realwords.tsv` stops Space from "correcting" a word the typo fixer does not know. At `feature/full-keyboard`
aba6516b it had 55,561 words:

| Group | Words | State before K4 |
|---|---|---|
| Space leaves the word alone with or without the table | 44,981 | The table changes nothing for them; not reviewed (see "Not done") |
| Space would change the word and the table keeps it, reviewed in D1b (`realwords_drop.tsv`, K) | 2,566 | Reviewed |
| The table did not keep it, reviewed in D1b (`realwords_keep.tsv`): 740 K (always kept), 2,254 T (still fixed) | 2,994 | Reviewed |
| **Space would change the word, the table keeps it, no person read it** | **5,020** | **This review** |

The 5,020 are a missing letter (1,630) or a near key (3,390), at most 100 points below the fix. The pool is the
real-word audit (`RealWordAuditTest`, `MIRZA_REALWORD_AUDIT=1`): every table word typed through the bench engine with
and without the table. `RealWordReviewTest` finds the same 5,020 words with the fixer alone.

## Method

1. Every word was read with its near word (what Space would write), the kind of error, the score gap and its counts
   in the four Leipzig corpora (community, Wikipedia, news), in 8 batches of about 630. No script decided.
2. Typo (T) only when both hold: the reviewer is sure the form is not a word, name, spoken form or accepted spelling,
   and the near word is what the writer meant. A misspelling of some other word is kept (Space would write a wrong
   word: «اسیاب» is «آسیاب» without its madda, but Space would write «اسباب»).
3. «ا» typed for «آ» is a typo when the rest of the word is the same and the «آ» form is the only reading
   («اشپزخانه», «ازادگان»), as in D1b ("madda missing").
4. Kept on purpose: spoken forms («اختیارتون», «جونوری»), older or common spellings («ئی» for «یی», «ة», «ۀ»,
   «لشگرهای», «هالیود»), names, loanwords, Arabic words, built forms («بنده‌ی», «آبادی‌ای») and two words written
   joined («تاکجا», «ودلش»).
5. Unsure: kept, and marked "unsure (kept)" in the reason column (owner's rule: a changed correct word is worse than
   a typo left).
6. The words judged typos were read a second time; one went back to "unsure".

No text of Mirza's users was used. Sources: the word lists in the repository, the Leipzig counts (CC BY 4.0) and the
reviewer's knowledge of Persian.

## Result

| Decision | Words | Where | Effect |
|---|---|---|---|
| Keep, sure | 3,751 | `realwords_keep.tsv`, K, pass K4 | Table score 255: Space never replaces it; the near word stays in the bar |
| Keep, unsure | 1,056 | same, reason "unsure (kept)" (1,042) or "misspelling of another word …" (14) | same |
| Drop (typo) | 213 | `realwords_drop.tsv`, T, pass K4 | Left out of the table: Space fixes it again |

Kept, by reason: real word 1,149; name 992; spoken form 627; spelling variant 393; two words joined 200; built form
160; Arabic 129; loanword 101. Dropped: 128 madda missing, 85 other misspellings («آشپرخانه», «سیاستمدارن»).
The table now has 55,348 words (5,547 always kept).

Checks (27 Nov 2026, uln):
- Audit after the rebuild: 0 unreviewed words kept by the table; all 4,807 keeps stay as typed; for all 213 drops
  Space writes the near word; no other word of the table changed.
- Typing bench (`TypingQualityBenchTest`, 300 sentences, 5,948 seeded typos): the report is identical line for line
  before and after (typos corrected 62.3%, wrong word 6.6%, Space changes a correct word 0.2%). None of the 213
  typos is a bench typo, so the bench cannot show the gain; it shows no loss.
- `:mirza:testDebugUnitTest`: 1,002 tests, 0 failed, 9 skipped (`MirzaHalfSpaceCompletionTest`, skipped before too).
- New guard `RealWordReviewTest` (2 tests): every table word Space would change without the table is in exactly one
  reviewed list, and the table holds what the lists decided. It fails on the base data with "5020 words … read by
  no one".

## Not done

- The 44,981 table words Space leaves alone anyway were not read. They change no behaviour today. If the typo table
  or the layout changes so that Space would touch one, `RealWordReviewTest` fails until it is reviewed.
- 1,056 words are kept without the reviewer being sure. Some are typos that now stay (for example «تگان», «پنچه»).
- A person has not checked the lists.

## For a person's spot-check

Seeded random samples (seed 20261127). Say which rows are wrong; the fix is one line in the list and a rebuild
(`dictionary/tools/realwords.py`).

### 30 kept, sure

| Word | Near word (Space's fix) | Reason |
|---|---|---|
| آخونده | آخوندها | spoken form |
| اختیارتون | اختیارتان | spoken form |
| اسپوت | اسپورت | loanword |
| اشکو | اسکو | spoken form |
| اعدام‌شده | اعلامشده | real word |
| اکسپلور | اکسپلورر | loanword |
| بنده‌ی | بندهای | built form |
| بیفزائیم | بیفزاییم | spelling variant |
| تاکجا | ناکجا | joined words |
| تضیع | تضییع | spelling variant |
| جامة | جامعة | Arabic |
| جونوری | جانوری | spoken form |
| خاستن | خواستن | real word |
| خفته‌ای | هفتهای | real word |
| راهنمائیهای | راهنمایی‌های | spelling variant |
| روبرتز | رابرتز | name |
| ریسه‌ها | ریشه‌ها | real word |
| زلاتا | زلاتان | name |
| سابقین | سارقین | real word |
| شادگانی | شادمانی | name |
| لرزان‌تر | ارزانتر | real word |
| لشگرهای | لشکرهای | spelling variant |
| ماخوذ | ماخوذه | real word |
| معالی | متعالی | real word |
| موادغذائی | موادغذایی | spelling variant |
| می‌بخشی | می‌بخشید | real word |
| هولاند | اولاند | name |
| ودلش | والش | joined words |
| گالاتسرای | گالاتاسرای | name |
| گیگان | کیگان | name |

### 30 kept, unsure

| Word | Near word (Space's fix) | Reason |
|---|---|---|
| ابکی | الکی | misspelling of another word |
| اوداد | اولاد | unsure |
| اوها | اولا | unsure |
| بلینکم | بلینکن | unsure |
| تلکه | ترکه | unsure |
| توانمندهای | توانمندی‌های | unsure |
| جربه | جرقه | unsure |
| حالیا | تالیا | unsure |
| دستهاست | دستهایت | unsure |
| دستوا | استوا | unsure |
| دیالو | دیالوگ | unsure |
| رسنگ | رینگ | unsure |
| رسولا | رسولان | unsure |
| شورک | شورت | unsure |
| ضالع | ضاله | unsure |
| غلتش | علتش | unsure |
| فوت‌های | فوتیهای | unsure |
| قریبه | قرطبه | unsure |
| قلبک | قلبت | unsure |
| لبکی | لبنی | unsure |
| مراده | مراوده | unsure |
| وامیر | واگیر | unsure |
| پرمی | جرمی | unsure |
| ژنیک | ژنتیک | unsure |
| کتالم | کتابم | unsure |
| کوئه | توئه | unsure |
| کوبیا | کوبید | unsure |
| گانا | گانه | unsure |
| یتهای | یخ‌های | unsure |
| ینها | زن‌ها | unsure |

### 30 dropped (Space fixes them again)

| Word | Near word (Space's fix) | Reason |
|---|---|---|
| اباعبدلله | اباعبدالله | typo |
| ابنبات | آبنبات | typo |
| اخرشم | آخرشم | typo |
| ارایشگر | آرایشگر | typo |
| ارزومندم | آرزومندم | typo |
| ارزوهایم | آرزوهایم | typo |
| ارزویم | آرزویم | typo |
| اسوده | آسوده | typo |
| اغوشت | آغوشت | typo |
| اغوشی | آغوشی | typo |
| اقاجان | آقاجان | typo |
| اقتدارگریان | اقتدارگرایان | typo |
| اقتصادان | اقتصاددان | typo |
| الزایمر | آلزایمر | typo |
| المسلین | المسلمین | typo |
| امارها | آمارها | typo |
| اموختند | آموختند | typo |
| اوارگی | آوارگی | typo |
| اورید | آورید | typo |
| اپارتمان | آپارتمان | typo |
| اکوستیک | آکوستیک | typo |
| براوردن | برآوردن | typo |
| تحلیگران | تحلیلگران | typo |
| خوداگاه | خودآگاه | typo |
| خوناشام | خون‌آشام | typo |
| دراورده | درآورده | typo |
| سانفراسیسکو | سانفرانسیسکو | typo |
| سیاستمدارن | سیاستمداران | typo |
| شهراورد | شهرآورد | typo |
| کارامدترین | کارآمدترین | typo |

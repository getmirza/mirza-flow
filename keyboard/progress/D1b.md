# D1b progress (26 Nov 2026)

Branch `feature/full-keyboard-d1b`, from `feature/full-keyboard` at 1169ca3.

Done:
1. D1-R2 real words: `fullkeyboard/addons/languages/persian/pack/dictionary/tools/realwords.py` writes
   `mirza/src/main/assets/persian_realwords.tsv` (56,060 words, 1.0 MB) from the four Leipzig corpora (CC BY 4.0) that
   build the word list. Corpus copies on uln: `~/kbcmp/corpus/`, `~/.local/share/small-fa-bench/corpora/`.
   `PersianTypoFixer.vouchedFor`: space keeps a listed word unless the fix is more than `MAX_REAL_WORD_GAP` = 120 above.
2. Ambiguous half-space forms: `PersianTypoFixer.alsoAPlainWord` (plain common word + «ی», not after «ه»);
   `MirzaHalfSpace` offers the half-space form but space keeps the typed form.
3. D1-R3 rest: `NextWordDictionary.forgetWord` and `forgetEverywhere` (open copies of the locale and the stored file);
   `MirzaForget.forget` calls it.
4. Bench before/after in `keyboard/TYPING_BENCH.md` (section D1b).

Tests: `MirzaRealWordSpaceTest` (8, real service; 5 failed on the base code as expected), `MirzaTypoFixTest` (+3),
`MirzaForgetWordTest` (+1), `PersianDictionaryRegressionTest` (KEEP +3, TYPOS +2), `NextWordDictionaryTest` (+2).

Review 1 (Fable, 26 Nov) fixes:
- F1: `dictionary/tools/realwords_keep.tsv` (2,994 still-replaced words, 740 K = always kept) and
  `realwords_drop.tsv` (3,065 reviewed, 499 T = dropped). Pool: `mirza/src/test/.../bench/RealWordAuditTest.kt`
  (`MIRZA_REALWORD_AUDIT=1`). Judged in four passes (header of each file).
- F2: `halfspace.py` NOT_HALFSPACE (11) and BAR_ONLY (3, also `MirzaHalfSpace.BAR_ONLY`); dictionaries rebuilt
  (`:addons:languages:persian:pack:makeDictionary`).
- F3, F6: `NextWordDictionary` file lock; `NextWordsStorage.readStoredNextWords` returns null on a failed read.
- F4: `MirzaForgetNextWordServiceTest`. F5: real-word table parsed once, before the fixer. F7: tests.
- Bench: keyboard/TYPING_BENCH.md, "D1b review 1".

Left: about 5,000 newly kept words not hand-reviewed (D1-R2 partly); human spot-check of the two lists; emulator
check; owner's phone check.

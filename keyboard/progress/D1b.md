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

Left: emulator check; owner's phone check.

# Swipe reliability: theory and one measurement (21 Dec 2026)

Card: «اطمینان‌پذیری سوایپ (نظری)» (board کیبرد میرزا). Base: branch `fix/swipe-salam` (eec7e401).
Owner's four ideas: (1) score each letter near the path by its distance from the key centre; (2) the word in its
sentence, with a language model; (3) build 64 or 128 candidate words and give each a probability from frequency and
topic; (4) time (finger speed).

## What the decoder does today (observed in code)

`swipe-core/src/lib.rs` + `MirzaSwipeRanking` + `MirzaSwipeLm`:

- Search: only words whose first key is near the path start and last key near the path end; each is scored by the
  distance between the path's corners and the word's corners (a skipped corner costs 60 px), minus a log frequency
  prior (640 · ln(1+f)). The best 128 are kept.
- Rerank 1 (inside Rust): + 8 × letter coverage (how far the path stays from each letter's key, in order) and
  + 16 × whole-shape distance (32 resampled points, 0.2 key free). This is already close to idea (1), but as a
  distance in px, not a probability.
- Rerank 2 (Kotlin): the next-word model reorders **only the first 8** (weight − 20 × log p); 20 ms budget.
- Time: not used anywhere. `add_point(x, y)` gets no timestamp.
- Real-use data: the quality summary has only counts (`swipe_attempts`, `swipe_accepted`, `swipe_corrected`,
  `swipe_deleted`, …). No path and no time is recorded, so no real swipe can be replayed.

## Measurement: where is the right word in the list?

`swipe-core/tests/theory.rs` on the bench's exported swipes (`SwipeParityExportTest`: 5 synthetic noise modes ×
(200 frequent + 500 rarer words), 81 962-word dictionary), shipped tuning, list of 128. Rank of the swiped word, %:

| mode    | first | in 3 shown | in 8 (model) | in 64 | in 128 | not found |
|---------|------:|-----------:|-------------:|------:|-------:|----------:|
| exact   | 97.1 | 99.6 | 99.6 | 99.6 | 99.6 | 0.4 |
| noise25 | 96.7 | 99.7 | 99.7 | 99.7 | 99.7 | 0.3 |
| skip10  | 82.1 | 85.7 | 89.4 | 96.6 | 99.1 | 0.9 |
| neigh10 | 87.3 | 95.0 | 97.7 | 99.3 | 99.6 | 0.4 |
| both10  | 56.5 | 68.4 | 77.0 | 95.0 | 99.0 | 1.0 |
| **all** | **83.9** | **89.7** | **92.7** | **98.0** | **99.4** | **0.6** |

A list of 256 (pool 256) is worse (first 83.9, in 128 98.5): more look-alike words come in.

What this shows (limits: synthetic noise, single words, no sentence; real hands may differ):

1. The search is not the problem: the right word is in the 128 in 99.4% of swipes. Idea (3) is already true for
   the search; a larger list does not help.
2. The ranking is the problem: 15.5 points of swipes have the word in the list but not first. In the hard modes
   (skip10, both10) the word sits at ranks 9–128 in 10–22% of swipes, where the language model
   never looks (it sees only 8).
3. So ideas (1), (2) and (4) are the ones that can move the number, and they all belong in one scorer over the 128.

## Proposal (in order; each step measured on this table before the next)

1. **One probability score over all 128 (ideas 1+3).** For each candidate:
   `log P(word | path) ≈ Σ_letters log N(dist(path point aligned to letter, key centre); σ = 0.5 key)`
   `+ log P_shape + λ_f · log freq`. The aligned point per letter already exists (coverage search); turning px into
   a Gaussian log-likelihood makes it comparable with the model's log p. Cheap: 128 × letters per swipe.
2. **Model over 64 instead of 8 (idea 2).** The same `weight − factor·log p` on the first 64. Upper bound from the
   table: hard-mode swipes with the word at rank 9–64 (skip10 7.2 pts, both10 18 pts). Cost: one model call scores a
   list; check the 20 ms budget on a phone before shipping. Topic (idea 3) = the personal layer / recent words as a
   second prior term, after this works.
3. **Time (idea 4).** Pass the event time into `add_point`. Use it two ways: (a) a slow point (finger speed below
   ~30% of the stroke's median) is a strong "this letter is here" signal, so its key gets a bonus and corners at fast
   points count less; (b) stroke duration vs. word length as a weak prior. Needs a change in the Java → Rust bridge
   and a new bench with timed synthetic strokes (speed drops at corners); no real timed data exists.
4. **Real data (owner's decision).** Every number above is from synthetic noise. To measure real hands we need real
   paths: either a test page where the owner swipes a fixed word list (recorded on the device, no upload), or opt-in
   path logging. The test page needs no privacy decision and is enough to start.

Reproduce: `fullkeyboard/scripts/swipe_parity.sh` once (export), then
`SWIPE_PARITY_DIR=$PWD/../mirza/build/swipe-parity cargo test --release --test theory -- --nocapture` in `swipe-core`.

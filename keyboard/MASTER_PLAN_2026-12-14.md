# Keyboard master plan: speed, fewer clicks, one clean release (owner brief, 14 Dec 2026)

Owner goals: (1) reaction under 10 ms where we control it; (2) the cost function is **the user's clicks**; (3) heavy work
(swipe decoder, voice path, models) in Rust; (4) all pending keyboard work merged into one clean, complete release.
Labels: **V** verified (measured or read in code), **H** hypothesis, **O** owner report, not reproduced yet.

## 1. Metric
Extra clicks per word over a perfect swipe: 0 if first, 1 to tap a shown suggestion, else delete + retype (length + 1).
In the bench (`SwipeNoiseSweepTest`, `PersianTypingBench.SwipeScore.clicks`). V. Next: the same cost for typing (backspace
after a wrong auto-correction, strip taps) so one number covers touch, suggestions and swipe.

## 2. Work items
| # | Item | State |
|---|---|---|
| A | Swipe pool 16 to 128 (clicks -30% at noise 0.25, floors kept) | done, branch `feature/swipe-noise-bench` V |
| B | Swipe tolerance for a skipped letter / neighbour key (about 1.1 / 0.9 extra clicks at 10% errors) | next V |
| C | **MAP scoring**: weight = path distance cost + log prior of the word; today a linear frequency bonus (`frequencyFactor * freq`) | H, test with the clicks metric |
| D | Rust swipe decoder, same output as Java on 2100 swipes, 1.6x faster on uln (2.5 vs 4.4 ms) | `feature/rust-swipe-core` V; JNI bridge and arm64 build still to do |
| E | Space hit box: owner sees taps under/near space typed but not accepted (video in another session) | O: find the video, reproduce with a touch replay (TouchReplayBenchTest exists) |
| F | Backspace timing, suggestions not shown | O: same |
| G | Suggestion strip taller than before the last merge | O: compare key/strip heights between 1.1.0 and main |
| H | Parentheses | merged in main (alpha17 line) V; `feature/restore-persian-parentheses` (1 commit) not merged: decide |
| I | Latency on a real phone: the only numbers are emulator with software graphics (key reaction p50 47-66 ms) | owner step: install a build with the meter |
| J | Voice path: record, chunk, send, 3 models (next-word LM, Shenava STT, speaker detection) | not audited yet; plan: measure per stage, then Rust for chunking, resampling, VAD |
| K | App size: release 1.1.1 is 48 MB = ONNX Runtime 32.6 + next-word model 12.4 + the rest. Target about 20 MB | download model and runtime with the language, later Rust inference |
| L | Spell-check marks off by default (owner, 14 Dec) | done, same branch as A V |

Notes: io_uring does not help the touch path; Android is believed to block it for apps (H, check). The display (16.7 ms at
60 Hz) is the floor for a visible reaction; under 5 ms is not reachable for drawing.

## 3. Unmerged keyboard branches (checked against main 05a4a4f8, 14 Dec)
`dispatch/keyboard-theme-stable` (1), `feature/kb-owner-tasks` (6), `feature/kb-behavior-trace` (3),
`dispatch/layout-templates` (1), `test/keyboard-trace-1` (3), `feature/kb-emoji-remove-recent` (1),
`feature/restore-persian-parentheses` (1), `feature/full-keyboard-size` (1), plus A, D, L above.
Several belong to other sessions: they decide their own branch; the integration branch takes them in this order
once each has its review: size, theme, layout templates, emoji, owner tasks, behaviour trace, then A, B, D, L.

## 4. Release gate (one package)
Bench floors (`TypingQualityBenchTest`), spell-check tests, swipe parity (`scripts/swipe_parity.sh`), release speed gate
(`:mirza:checkReleaseSpeed`), and numbers from the owner's phone for I. Publishing needs the owner's word.

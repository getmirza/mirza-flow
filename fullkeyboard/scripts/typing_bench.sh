#!/usr/bin/env bash
# Typing-quality bench for the Mirza full keyboard (plan WP F3, spec پ۵ and پ۶; method and baseline in
# keyboard/TYPING_BENCH.md). Replays the fixed Persian test set through the real suggestion code and synthetic swipes
# through the real swipe decoder, on the JVM (no emulator), and prints the numbers. Needs g++ and a JDK (run on uln).
# Usage: scripts/typing_bench.sh [--sweep]   (--sweep: also the swipe frequency factor sweep, slow)
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ "${1:-}" == "--sweep" ]]; then export TYPING_BENCH_SWEEP=1; fi
./gradlew --no-daemon --max-workers=4 -q :mirza:testDebugUnitTest --rerun \
  --tests 'app.getmirza.keyboard.full.bench.TypingQualityBenchTest' >/dev/null
cat mirza/build/typing-bench/report.txt

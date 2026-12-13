#!/usr/bin/env bash
# Swipe noise sweep (disc radius 0..1 key width) on the JVM, no emulator. Needs g++ and a JDK (run on uln).
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew --no-daemon --max-workers=4 -q :mirza:testDebugUnitTest --rerun \
  --tests 'app.getmirza.keyboard.full.bench.SwipeNoiseSweepTest' >/dev/null
cat mirza/build/typing-bench/swipe-noise-sweep.txt

#!/usr/bin/env bash
# Parity of the Rust swipe decoder (swipe-core) with the Java one: the Java bench exports the keys, words and 2100 noisy
# swipes with the candidates it answered, then the Rust test replays them. Needs g++, a JDK and cargo (run on uln).
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew --no-daemon --max-workers=4 -q :mirza:testDebugUnitTest --rerun \
  --tests 'app.getmirza.keyboard.full.bench.SwipeParityExportTest' >/dev/null
cd swipe-core
SWIPE_PARITY_DIR="$PWD/../mirza/build/swipe-parity" cargo test --release --test parity -- --nocapture

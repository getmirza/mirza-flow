#!/usr/bin/env bash
# The next-word model in swipe, suggestions and touch areas (owner, 3 Dec 2026): replays the Persian test set with the
# words before each word through the real decoder and the real model file, on the JVM (no emulator). Needs g++ and a
# JDK (run on uln). Settings are chosen on the even sentences; the odd ones are the reported numbers.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew --no-daemon --max-workers=4 -q :mirza:testDebugUnitTest --rerun \
  --tests 'app.getmirza.keyboard.full.bench.ModelTypingBenchTest' >/dev/null
cat mirza/build/typing-bench/model-report.txt

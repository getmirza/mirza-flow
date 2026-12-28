#!/usr/bin/env bash
# The English next-word model against the keyboard's own English tables, on the same held-out text with the keyboard's
# own counting (EnglishModelBenchTest; keyboard/TYPING_BENCH.md, "English next-word model"). JVM only (no emulator);
# needs g++ and a JDK (run on uln). The model and the text are not in git:
#   scripts/typing_bench_lm_en.sh <model folder: lm.int8.onnx, pieces.tsv> <text folder: test_<name>.txt> [lines per set, default 300]
# The text folder holds the training run's held-out sets (one lower-case run of words a line; never trained on). The
# lines of each set are picked as the training run's own evaluation picked them (en_lm.py test_lines: seed 7, runs of
# 3+ words), so its numbers and these are of the same lines.
set -euo pipefail
cd "$(dirname "$0")/.."
model="$(cd "$1" && pwd)"; text="$(cd "$2" && pwd)"; lines="${3:-300}"
picked="$PWD/mirza/build/typing-bench/english-lm-lines"
rm -rf "$picked"; mkdir -p "$picked"
python3 - "$text" "$picked" "$lines" <<'PY'
import os, random, sys
src, out, k = sys.argv[1], sys.argv[2], int(sys.argv[3])
rnd = random.Random(7)
for i, n in enumerate(("tatoeba", "soda", "fineweb", "dailydialog_NC")):
    p = os.path.join(src, f"test_{n}.txt")
    if not os.path.exists(p): continue
    ls = [l.split() for l in open(p, encoding="utf-8") if len(l.split()) >= 3]
    with open(os.path.join(out, f"{i + 1}_{n}.txt"), "w", encoding="utf-8") as f:
        for l in rnd.sample(ls, min(k, len(ls))): f.write(" ".join(l) + "\n")
PY
MIRZA_EN_LM_DIR="$model" MIRZA_EN_LM_TEXT="$picked" ./gradlew --max-workers=2 -q :mirza:testDebugUnitTest --rerun \
  --tests 'app.getmirza.keyboard.full.bench.EnglishModelBenchTest' >/dev/null
cat mirza/build/typing-bench/model-report-en.txt

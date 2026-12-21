#!/usr/bin/env bash
# The English next-word model's files for the tests and the bench (MIRZA_FORK.md, "English next-word model"). The model
# is in no build and not in git: the phone downloads it as a pack. From a folder made by scripts/nextword_lm_cached.py
# (lm.int8.onnx, pieces.tsv, golden.json) this puts
#   - the pieces and the reference answers into mirza/src/test/resources (in git; MirzaEnglishLmTest),
#   - the model and the pieces into mirza/build/english-lm (not in git), where the tests that run the real model and
#     scripts/typing_bench_lm_en.sh look for them; without that folder those tests are skipped.
#   scripts/nextword_lm_en_assets.sh <folder>
set -euo pipefail
from="$1"
root="$(cd "$(dirname "$0")/.." && pwd)"
golden="$root/mirza/src/test/resources"
local="$root/mirza/build/english-lm"
mkdir -p "$golden" "$local"
cp "$from/lm.int8.onnx" "$from/pieces.tsv" "$local/"
cp "$from/pieces.tsv" "$golden/nextword_lm_en_pieces.tsv"
python3 - "$from/golden.json" "$golden" <<'PY'
import json, sys
g = json.load(open(sys.argv[1], encoding="utf-8"))
with open(sys.argv[2] + "/nextword_lm_en_golden_pieces.tsv", "w", encoding="utf-8") as f:
    for r in g["tokenize"]: f.write(r["text"] + "\t" + " ".join(map(str, r["ids"])) + "\n")
with open(sys.argv[2] + "/nextword_lm_en_golden_words.tsv", "w", encoding="utf-8") as f:
    for r in g["predict"]: f.write(" ".join(r["ctx"]) + "\t" + r["prefix"] + "\t" + " ".join(r["top3"]) + "\n")
PY
(cd "$local" && sha256sum lm.int8.onnx pieces.tsv && wc -c lm.int8.onnx pieces.tsv)
ls -l "$golden"/nextword_lm_en_*

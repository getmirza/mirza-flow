#!/usr/bin/env bash
# Puts the next-word language model (a Mirza-trained TEST model, see MIRZA_FORK.md) into this checkout before a test
# build. The files are not in git: the model and its pieces go to mirza/src/main/assets, the bench's reference answers
# to mirza/src/test/resources (MirzaLmPiecesTest, MirzaLmPredictorTest; without them these tests are skipped).
#   scripts/nextword_lm_assets.sh [folder with lm.int8.onnx, pieces.tsv, golden.json]
set -euo pipefail
from="${1:-$HOME/.local/share/small-fa-bench/lm/g1}"
root="$(cd "$(dirname "$0")/.." && pwd)"
assets="$root/mirza/src/lmtest/assets"
golden="$root/mirza/src/test/resources"
mkdir -p "$golden"
cp "$from/lm.int8.onnx" "$assets/nextword_lm.int8.onnx"
cp "$from/pieces.tsv" "$assets/nextword_lm_pieces.tsv"
# golden.json as two tab-separated files: text, piece numbers; words before, letters typed, the three words.
python3 - "$from/golden.json" "$golden" <<'PY'
import json, sys
g = json.load(open(sys.argv[1], encoding="utf-8"))
with open(sys.argv[2] + "/nextword_lm_golden_pieces.tsv", "w", encoding="utf-8") as f:
    for r in g["tokenize"]: f.write(r["text"] + "\t" + " ".join(map(str, r["ids"])) + "\n")
with open(sys.argv[2] + "/nextword_lm_golden_words.tsv", "w", encoding="utf-8") as f:
    for r in g["predict"]: f.write(" ".join(r["ctx"]) + "\t" + r["prefix"] + "\t" + " ".join(r["top3"]) + "\n")
PY
ls -l "$assets"/nextword_lm* "$golden"/nextword_lm*

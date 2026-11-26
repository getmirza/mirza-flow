"""Builds the English test set of the typing-quality bench (keyboard/TYPING_BENCH.md, English part).

Writes mirza/src/test/resources/typing_bench/testset_en.tsv: id, register, source, sentence, licence, author. The
sentences are Tatoeba English (https://tatoeba.org), file eng_sentences_detailed.tsv.bz2 from
https://downloads.tatoeba.org/exports/per_language/eng/ (it names each sentence's author). Licence per sentence:
CC BY 2.0 FR, or CC0 1.0 when its id is in https://downloads.tatoeba.org/exports/sentences_CC0.tar.bz2.

Only everyday English: ASCII letters, apostrophes and . , ! ? ; : - ; 3 to 12 words; lower-cased for the bench (the
keyboard's word lists are lower case). Same selection as the Persian set: one row per distinct sentence, then the first
150 by SHA-1 of the sentence (no random state).

Run (stdlib only, from this folder):
  python3 -I build_english_testset.py <eng_sentences_detailed.tsv.bz2> <sentences_CC0.tar.bz2>
"""
import bz2
import hashlib
import os
import re
import sys
import tarfile

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "mirza", "src", "test", "resources", "typing_bench", "testset_en.tsv")
PER_REGISTER = 150
MIN_WORDS, MAX_WORDS = 3, 12
ALLOWED = re.compile(r"^[A-Za-z' .,!?;:\-]+$")
WORD = re.compile(r"[A-Za-z']+")
LICENCES = {"tatoeba": "CC BY 2.0 FR", "tatoeba-cc0": "CC0 1.0"}


def tatoeba(path):
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                yield parts[0], parts[2]


def authors(path):
    out = {}
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 4:
                out[parts[0]] = "" if parts[3] in ("\\N", "") else parts[3]
    return out


def cc0(path):
    tar = tarfile.open(path, "r:bz2")
    member = next(m for m in tar if m.name.endswith(".csv"))
    return {raw.decode("utf-8").split("\t", 1)[0] for raw in tar.extractfile(member)}


def usable(text):
    if not ALLOWED.match(text):
        return False
    words = WORD.findall(text)
    return MIN_WORDS <= len(words) <= MAX_WORDS


def main(detailed_path, cc0_path):
    names = authors(detailed_path)
    cc0_ids = cc0(cc0_path)
    seen, pool = set(), []
    for sid, text in tatoeba(detailed_path):
        text = text.strip()
        if not usable(text):
            continue
        key = " ".join(WORD.findall(text.lower()))
        if key in seen:
            continue
        seen.add(key)
        pool.append((sid, text.lower()))
    pool.sort(key=lambda r: hashlib.sha1(r[1].encode()).hexdigest())
    chosen = pool[:PER_REGISTER]
    print(f"conversational: {len(pool)} usable, {len(chosen)} kept", file=sys.stderr)
    rows = [
        f"{i + 1}\tconversational\ttatoeba:{sid}\t{text}\t{LICENCES['tatoeba-cc0' if sid in cc0_ids else 'tatoeba']}\t{names.get(sid, '')}"
        for i, (sid, text) in enumerate(chosen)
    ]
    header = (
        "# English typing-bench test set. Built by fullkeyboard/scripts/typing_bench/build_english_testset.py.\n"
        "# Columns: id, register, source, sentence, licence, author. Each row keeps its own source's licence.\n"
        "# Source: Tatoeba English sentences (https://tatoeba.org), lower-cased. Test data only: not in the app.\n"
    )
    with open(OUT, "w", encoding="utf-8") as f:
        f.write(header + "\n".join(rows) + "\n")
    print(f"wrote {os.path.normpath(OUT)}", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])

"""Builds the fixed Persian test set of the typing-quality bench (plan WP F3, spec پ۵ and پ۶).

Writes mirza/src/test/resources/typing_bench/testset.tsv: id, register, source, sentence. Two registers:
- conversational: Tatoeba Persian sentences (https://tatoeba.org, CC BY 2.0 FR), file pes_sentences.tsv.bz2 from
  https://downloads.tatoeba.org/exports/per_language/pes/;
- formal: the test part of the Persian Dependency Treebank in Universal Dependencies (UD_Persian-PerDT, CC BY-SA 4.0),
  file fa_perdt-ud-test.conllu from https://github.com/UniversalDependencies/UD_Persian-PerDT.

Split from the keyboard's own data: a sentence is dropped when its letters (spaces and half-spaces removed) are also a
sentence of any corpus the word list or the next-word table was built from (Leipzig fas_news_2020_100K and
fas_newscrawl_2011_100K for PersianPrebuild.xml, pes_community_2017 and pes_wikipedia_2021_1M for
persian_nextwords.tsv). The script prints how many it dropped per corpus.

Never use real Mirza users' text here. Run (stdlib only, from this folder):
  uv run python build_testset.py <tatoeba.tsv.bz2> <perdt-test.conllu> <leipzig.tar.gz> [<leipzig.tar.gz> ...]
"""
import bz2
import hashlib
import os
import re
import sys
import tarfile

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "mirza", "src", "test", "resources", "typing_bench", "testset.tsv")
PER_REGISTER = 150
MIN_WORDS, MAX_WORDS = 3, 16

ZWNJ = "‌"
# The same character clean-up as the next-word table (dictionary/tools/nextwords.py).
CLEAN = str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "‍": None, "‎": None, "‏": None, " ": " "})
MARKS = re.compile("[ً-ْٰـ]")  # vowel marks and tatweel
PUNCT = ".،؟!؛:«»"
# Persian letters on the Mirza layout (main and shift layers) plus the half-space; anything else drops the sentence.
LETTERS = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیآأإؤئءۀة"
ALLOWED = re.compile("^[" + LETTERS + ZWNJ + " " + re.escape(PUNCT) + "]+$")
WORD = re.compile("[" + LETTERS + ZWNJ + "]+")


def clean(text):
    text = MARKS.sub("", text.translate(CLEAN))
    text = re.sub(" *" + ZWNJ + "+ *", ZWNJ, text)
    return re.sub(" +", " ", text).strip()


def key(text):
    """Letters only: the same sentence with other spacing or half-spaces is the same sentence."""
    return "".join(WORD.findall(text)).replace(ZWNJ, "")


def usable(text):
    if not ALLOWED.match(text):
        return False
    words = WORD.findall(text)
    return MIN_WORDS <= len(words) <= MAX_WORDS and all(not w.startswith(ZWNJ) and not w.endswith(ZWNJ) for w in words)


def tatoeba(path):
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) == 3:
                yield "tatoeba:" + parts[0], parts[2]


def perdt(path):
    sent_id = None
    for line in open(path, encoding="utf-8"):
        if line.startswith("# sent_id = "):
            sent_id = line.split("=", 1)[1].strip()
        elif line.startswith("# text = "):
            yield "ud-perdt:" + sent_id, line.split("=", 1)[1].strip()


def leipzig_sentences(path):
    with tarfile.open(path, "r|gz") as tar:
        for member in tar:
            if member.name.endswith("-sentences.txt"):
                for raw in tar.extractfile(member):
                    yield raw.decode("utf-8", "replace").rstrip("\n").split("\t", 1)[-1]


def candidates(register, rows):
    seen = set()
    for source_id, text in rows:
        text = clean(text)
        k = key(text)
        if usable(text) and k not in seen:
            seen.add(k)
            yield register, source_id, text, k


def main(tatoeba_path, perdt_path, corpora):
    pool = list(candidates("conversational", tatoeba(tatoeba_path))) + list(candidates("formal", perdt(perdt_path)))
    keys = {row[3] for row in pool}
    leaked = set()
    for corpus in corpora:
        hits = {k for k in (key(clean(s)) for s in leipzig_sentences(corpus)) if k in keys}
        print(f"{os.path.basename(corpus)}: {len(hits)} candidate sentences also appear there, dropped", file=sys.stderr)
        leaked |= hits
    # A fixed, content-based order (no random state): the same inputs always give the same set.
    pool = sorted((r for r in pool if r[3] not in leaked), key=lambda r: hashlib.sha1(r[2].encode()).hexdigest())
    rows = []
    for register in ("conversational", "formal"):
        chosen = [r for r in pool if r[0] == register][:PER_REGISTER]
        print(f"{register}: {sum(1 for r in pool if r[0] == register)} usable, {len(chosen)} kept", file=sys.stderr)
        rows += chosen
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as out:
        out.write("# Persian typing-bench test set. Built by fullkeyboard/scripts/typing_bench/build_testset.py.\n")
        out.write("# conversational: Tatoeba (tatoeba.org), CC BY 2.0 FR, ids are Tatoeba sentence numbers.\n")
        out.write("# formal: UD_Persian-PerDT test part (Universal Dependencies), CC BY-SA 4.0, ids are sent_id.\n")
        out.write("# Characters normalised (Arabic yeh/kaf, vowel marks, tatweel). This file is CC BY-SA 4.0.\n")
        for i, (register, source_id, text, _) in enumerate(rows, 1):
            out.write(f"{i}\t{register}\t{source_id}\t{text}\n")
    print(f"wrote {len(rows)} sentences to {os.path.normpath(OUT)}", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) < 4:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2], sys.argv[3:])

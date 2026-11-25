"""Persian next-word table for the keyboard (owner, 24 Nov: Persian keyboard weaknesses).

Counts which word follows which in Persian text and writes mirza/src/main/assets/persian_nextwords.tsv:
one line per word, a tab, then up to TOP next words by frequency, space separated. The keyboard shows them in the
strip after a word and space («سلام» -> «خوبی», «علیکم», ...).

Text: Leipzig Corpora Collection (CC BY 4.0, https://wortschatz.uni-leipzig.de), the Persian community (forums,
informal) and Wikipedia collections. Both words of a pair must be in the keyboard word list (PersianPrebuild.xml,
already cleaned by halfspace.py), so junk never reaches the strip; the half-space map turns «میروم» into «می‌روم»
and a split «می روم» / «کتاب ها» is joined with a half-space when the joined word is in the list.
Words with the lowest score (offensive.txt, see wordlist.py) are never offered as a next word.
Run: uv run python nextwords.py [--out <file>] <corpus.tar.gz> [<corpus.tar.gz> ...] (from this folder).
"""
import html
import os
import re
import sys
import tarfile
from collections import Counter, defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
WORDS = os.path.join(HERE, "..", "prebuilt", "PersianPrebuild.xml")
ASSETS = os.path.join(HERE, "..", "..", "..", "..", "..", "..", "mirza", "src", "main", "assets")
HALFSPACE = os.path.join(ASSETS, "persian_halfspace.tsv")
OUT = os.path.join(ASSETS, "persian_nextwords.tsv")

ZWNJ = "‌"
TOP = 5  # next words kept per word (the strip shows at most 5 next words at medium setting)
MIN_COUNT = 4  # a pair must be seen this many times
# One-letter words («و», «ه») are one key press anyway: no point offering them.
MIN_NEXT_LEN = 2
JOIN_ENDINGS = {"ها", "های", "هایی", "تر", "ترین"}
# Letters only (Persian, Arabic, half-space); everything else splits words, sentence punctuation ends the run.
TOKEN = re.compile("[؀-ۿ‌]+|[.!?؟؛:\n«»()\"]")
ENDS = set(".!?؟؛:\n«»()\"")
CLEAN = str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "‍": None, "‎": None, "‏": None})
MARKS = re.compile("[ً-ْٰـ]")  # vowel marks and tatweel


def load_words():
    text = open(WORDS, encoding="utf-8").read()
    return {html.unescape(w): int(f) for f, w in re.findall(r'<w f="(\d+)">([^<]*)</w>', text)}


def load_halfspace():
    pairs = {}
    for line in open(HALFSPACE, encoding="utf-8"):
        parts = line.rstrip("\n").split("\t")
        if len(parts) == 2:
            pairs[parts[0]] = parts[1]
    return pairs


def sentences(path):
    with tarfile.open(path, "r|gz") as tar:
        for member in tar:
            if member.name.endswith("-sentences.txt"):
                for raw in tar.extractfile(member):
                    yield raw.decode("utf-8", "replace").split("\t", 1)[-1]


def words_of(sentence, vocab, halfspace):
    """The sentence as runs of known words (None marks a break: punctuation or an unknown word)."""
    tokens = []
    for t in TOKEN.findall(MARKS.sub("", sentence.translate(CLEAN))):
        if t in ENDS:
            tokens.append(None)
            continue
        t = halfspace.get(t.strip(ZWNJ), t.strip(ZWNJ))
        # «می روم», «کتاب ها»: join with a half-space when the joined word is a known word. Only after «می»/«نمی»
        # and before a plural or comparative ending: «این است» stays two words.
        if tokens and tokens[-1] is not None and (tokens[-1] in ("می", "نمی") or t in JOIN_ENDINGS) and (tokens[-1] + ZWNJ + t) in vocab:
            tokens[-1] = tokens[-1] + ZWNJ + t
            continue
        tokens.append(t)
    return [t if t in vocab else None for t in tokens]


def main(paths, out_path=OUT):
    vocab = load_words()
    never = {w for w, f in vocab.items() if f <= 1}
    halfspace = load_halfspace()
    ids = {w: i for i, w in enumerate(vocab)}
    names = list(vocab)
    n = len(names)
    pairs = Counter()
    seen = 0
    for path in paths:
        for sentence in sentences(path):
            ws = words_of(sentence, vocab, halfspace)
            for a, b in zip(ws, ws[1:]):
                if a is not None and b is not None and len(b) >= MIN_NEXT_LEN and b not in never:
                    pairs[ids[a] * n + ids[b]] += 1
            seen += 1
            if seen % 2_000_000 == 0:
                print(f"{seen:,} sentences, {len(pairs):,} pairs", file=sys.stderr)
                if len(pairs) > 40_000_000:  # keep memory bounded: drop pairs seen once
                    pairs = Counter({k: c for k, c in pairs.items() if c > 1})
    following = defaultdict(list)
    for key, count in pairs.items():
        if count >= MIN_COUNT:
            following[key // n].append((count, key % n))
    lines = []
    for a in sorted(following, key=lambda i: names[i]):
        best = sorted(following[a], reverse=True)[:TOP]
        lines.append(names[a] + "\t" + " ".join(names[b] for _, b in best))
    with open(out_path, "w", encoding="utf-8") as out:
        out.write("\n".join(lines) + "\n")
    print(f"{seen:,} sentences -> {len(lines):,} words with next words -> {out_path}", file=sys.stderr)


if __name__ == "__main__":
    args = sys.argv[1:]
    if args[:1] == ["--out"]:
        main(args[2:], args[1])
    else:
        main(args)

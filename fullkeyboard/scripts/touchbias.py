"""Next-letter table for probability-sized touch areas (plan WP A6, spec پ۴ج).

Writes mirza/src/main/assets/touch_bias.tsv from the keyboard's own word lists (no other model, spec note پ۴ج):
Persian addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml, English
addons/languages/english/pack/dictionary/en_wordlist.combined.gz, Arabic
addons/languages/arabic/pack/dictionary/lulua.combined.gz.

For each language and each context (the last 0, 1 or 2 letters of the word being typed; "" is the start of a word) it
gives, for every letter of the language, round(8 * ln(p / uniform)), clamped to [-40, 40]: how much more (or less)
likely than average that letter is next. The keyboard turns this into a small grow or shrink of the touch area
(app/getmirza/keyboard/full/MirzaTouchBias.kt). A word's weight is exp(f * ln(500) / 120) for its 0-255 frequency
score f (120 points is about 500 times more common, keyboard/TYPING_BENCH.md, D1b). Two-letter contexts are smoothed
towards the one-letter context, one-letter towards the start, with weight n / (n + 5) for n distinct words.

Line format: lang<TAB>context<TAB>values, comma-separated in the order of the language's alphabet, which is the first
line of each language: lang<TAB>*<TAB>letters. A context is written only when it has MIN_WORDS words.
Run (from fullkeyboard/): python3 scripts/touchbias.py
"""
import gzip
import math
import os
import re
import sys
from collections import defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, "..")
OUT = os.path.join(ROOT, "mirza", "src", "main", "assets", "touch_bias.tsv")
SOURCES = {
    "fa": os.path.join(ROOT, "addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml"),
    "en": os.path.join(ROOT, "addons/languages/english/pack/dictionary/en_wordlist.combined.gz"),
    "ar": os.path.join(ROOT, "addons/languages/arabic/pack/dictionary/lulua.combined.gz"),
}
SCALE = math.log(500) / 120
ORDER = 2  # letters of context
MIN_WORDS = 20
SHARE = 1e-4  # a letter is in the alphabet when it has this share of all letters (by weight)
ZWNJ = "‌"


def words(lang):
    path = SOURCES[lang]
    if path.endswith(".xml"):
        with open(path, encoding="utf-8") as f:
            for m in re.finditer(r'<w f="(\d+)">([^<]+)</w>', f.read()):
                yield m.group(2), int(m.group(1))
    else:
        with gzip.open(path, "rt", encoding="utf-8") as f:
            for line in f:
                m = re.match(r"\s*word=([^,]+),f=(\d+)", line)
                if m and "possibly_offensive" not in line:
                    yield m.group(1), int(m.group(2))


def letter_ok(lang, ch):
    if lang == "en":
        return "a" <= ch <= "z" or ch == "'"
    if "ً" <= ch <= "ٟ" or ch == "ٰ":
        return False  # Arabic vowel marks: long-press only, and they would split the letter contexts
    return "؀" <= ch <= "ۿ" or ch == ZWNJ


def table(lang):
    seen = {}
    for w, f in words(lang):
        w = w.lower() if lang == "en" else w
        if all(letter_ok(lang, c) for c in w) and len(w) >= 1:
            seen[w] = max(seen.get(w, 0), f)
    total = defaultdict(float)
    for w, f in seen.items():
        for c in w:
            total[c] += math.exp(f * SCALE)
    all_weight = sum(total.values())
    alphabet = sorted(c for c, v in total.items() if v / all_weight >= SHARE)
    letters = set(alphabet)
    counts = defaultdict(lambda: defaultdict(float))  # context -> letter -> weight
    types = defaultdict(int)  # context -> distinct words
    for w, f in seen.items():
        if not all(c in letters for c in w):
            continue
        weight = math.exp(f * SCALE)
        for i, c in enumerate(w):
            for k in range(ORDER + 1):
                if k > i:
                    break
                ctx = w[i - k:i]
                counts[ctx][c] += weight
                types[ctx] += 1
    uniform = 1.0 / len(alphabet)
    probs = {}

    def dist(ctx):
        if ctx in probs:
            return probs[ctx]
        row = counts.get(ctx, {})
        n = sum(row.values())
        ml = {c: (row.get(c, 0.0) / n if n else 0.0) for c in alphabet}
        if ctx == "":
            back = {c: uniform for c in alphabet}
            lam = 0.99
        else:
            back = dist(ctx[1:])
            lam = types[ctx] / (types[ctx] + 5.0)
        p = {c: lam * ml[c] + (1 - lam) * back[c] for c in alphabet}
        probs[ctx] = p
        return p

    lines = [f"{lang}\t*\t{''.join(alphabet)}"]
    for ctx in sorted(counts, key=lambda c: (len(c), c)):
        if ctx != "" and types[ctx] < MIN_WORDS:
            continue
        p = dist(ctx)
        values = [max(-40, min(40, round(8 * math.log(max(p[c], 1e-12) / uniform)))) for c in alphabet]
        lines.append(f"{lang}\t{ctx}\t{','.join(map(str, values))}")
    return lines


def main():
    out = []
    for lang in ("fa", "en", "ar"):
        rows = table(lang)
        print(f"{lang}: {len(rows) - 1} contexts, alphabet {len(rows[0].split(chr(9))[2])}", file=sys.stderr)
        out += rows
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print(f"{OUT}: {os.path.getsize(OUT)} bytes", file=sys.stderr)


if __name__ == "__main__":
    main()

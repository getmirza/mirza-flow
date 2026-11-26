"""Real Persian words the keyboard's list lacks, for Mirza's typo fixer (D1 second review, D1-R2, 26 Nov 2026: space
wrote «پسته» for the real word «مسته» and «بافق» for the name «رافق»).

Writes mirza/src/main/assets/persian_realwords.tsv: one line per word seen at least MIN_COUNT times in the same
Leipzig corpora as wordlist.py (CC BY 4.0; same weights) but not in persian_words.tsv (the typo fixer's table), in
the same format and order ("word<TAB>score", sorted by the word without half-spaces). The score is wordlist.py's
log scale extended below its lowest word (about 45 points per tenfold frequency; the 80,000th word is 10), plus
OFFSET so it fits one byte. A typo of a common word is also in the corpora, but far rarer than its word («کناب» 9
times, «کتاب» 106,738), so the keyboard compares: space keeps a listed word unless the fix scores more than
MirzaRealWords.MAX_GAP points above it (MirzaTypoFix.kt). Hand-reviewed misspellings and offensive words are left out.

Run (from this folder, after typofreq.py; build.sh does it):
  python3 -I realwords.py <corpus.tar.gz|words.txt>=<weight> ...
"""
import math
import os
import sys
from collections import defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)  # python3 -I leaves the script's folder out
import wordlist  # noqa: E402

ASSETS = os.path.join(HERE, "..", "..", "..", "..", "..", "..", "mirza", "src", "main", "assets")
TYPO_TABLE = os.path.join(ASSETS, "persian_words.tsv")
OUT = os.path.join(ASSETS, "persian_realwords.tsv")
MISSPELLINGS = os.path.join(HERE, "misspellings.txt")
ZWNJ = "‌"
# A word seen fewer times (in the four corpora, about 200 million words of text) is too often a one-off typo or junk to vouch for.
MIN_COUNT = 10
# Stored score = scale + OFFSET (the rarest listed words scale to about -22).
OFFSET = 100
SIZE = 80000  # wordlist.py --size: the scale's lowest word


def main(args):
    score = defaultdict(float)
    raw = defaultdict(int)
    for arg in args:
        path, weight = arg.rsplit("=", 1)
        c = wordlist.counts(path)
        total = sum(c.values())
        for w, n in c.items():
            score[w] += float(weight) * n / total
            raw[w] += n
        print(f"{os.path.basename(path)}: {len(c):,} words", file=sys.stderr)
    # The same scale as wordlist.py: the most frequent word is 255, the SIZE-th word 10.
    ranked = sorted((w for w in score if score[w] >= 1e-7), key=lambda w: (-score[w], w))[:SIZE]
    top, low = score[ranked[0]], score[ranked[-1]]

    def scale(s):
        return round(wordlist.MIN_F + (wordlist.MAX_F - wordlist.MIN_F) * math.log(s / low) / math.log(top / low))

    known = {line.split("\t", 1)[0].replace(ZWNJ, "") for line in open(TYPO_TABLE, encoding="utf-8")}
    drop = {w for w, _ in wordlist.read_list(MISSPELLINGS)} | {w for w, _ in wordlist.read_list(wordlist.OFFENSIVE)}
    best = {}
    for w, n in raw.items():
        key = w.replace(ZWNJ, "")
        if n < MIN_COUNT or len(key) < 2 or key in known or w in drop:
            continue
        s = max(1, min(255, scale(score[w]) + OFFSET))
        # One spelling per letters: the most frequent.
        if key not in best or score[w] > score[best[key][0]]:
            best[key] = (w, s)
    keys = sorted(best, key=lambda k: k.encode("utf-16-be"))
    with open(OUT, "w", encoding="utf-8") as out:
        for k in keys:
            out.write(f"{best[k][0]}\t{best[k][1]}\n")
    print(f"{len(keys):,} words -> {OUT}", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])

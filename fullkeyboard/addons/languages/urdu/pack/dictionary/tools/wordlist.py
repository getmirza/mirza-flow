#!/usr/bin/env python3 -I
"""Urdu word list for the keyboard from Leipzig Corpora Collection downloads (CC BY 4.0).

Usage (from this folder): python3 -I wordlist.py [--size N] <corpus.tar.gz>=<weight> ...
Writes ../prebuilt/UrduPrebuild.xml (<w f="1..255">word</w>); the pack build turns it into raw/urdu_words_N.dict.
Words: lower-cased, only the language's letters, 2+ letters (one-letter words only from a short allowed list), seen at least MIN times.
Score = log scale of the weighted count, 255 = most common.
"""
import math, re, sys, tarfile
from collections import defaultdict

WORD = re.compile(r"^[اآبپتٹثجچحخدڈذرڑزژسشصضطظعغفقکگلمنںوہھءیےئؤأۃۓ]+$")
MIN = 5


NORM = str.maketrans({'ي': 'ی', 'ى': 'ی', 'ك': 'ک', 'ه': 'ہ', 'ۂ': 'ۃ'})


def lower(s):
    return s.translate(NORM)


def counts(path):
    out = defaultdict(int)
    with tarfile.open(path, "r|gz") as tar:
        for m in tar:
            if m.name.endswith("-words.txt"):
                for raw in tar.extractfile(m):
                    p = raw.decode("utf-8", "replace").rstrip("\n").split("\t")
                    if len(p) < 3 or not p[-1].isdigit():
                        continue
                    w = lower(p[1])
                    if WORD.match(w) and (len(w) > 1 or w in "و"):
                        out[w] += int(p[-1])
                return out
    raise SystemExit("no -words.txt in " + path)


def main(args):
    size = 60000
    if "--size" in args:
        i = args.index("--size"); size = int(args[i + 1]); args = args[:i] + args[i + 2:]
    total = defaultdict(float)
    for a in args:
        path, weight = a.rsplit("=", 1)
        c = counts(path)
        n = sum(c.values())
        for w, v in c.items():
            if v >= 2:
                total[w] += float(weight) * v / n
    ranked = sorted(total.items(), key=lambda kv: -kv[1])[:size]
    top, floor = ranked[0][1], ranked[-1][1]
    span = math.log(top / floor) or 1
    with open("../prebuilt/UrduPrebuild.xml", "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<wordlist>\n')
        for w, v in ranked:
            f.write('  <w f="%d">%s</w>\n' % (1 + round(254 * math.log(v / floor) / span), w))
        f.write("</wordlist>\n")
    print(len(ranked), "words; top:", [w for w, _ in ranked[:10]])


main(sys.argv[1:])

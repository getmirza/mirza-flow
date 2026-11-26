#!/usr/bin/env python3
"""Builds mirza/src/main/assets/wrong_language.tsv for spec پ۱۳ («زبان را اشتباه گرفتم»).

Each line: typed keys <TAB> word. The typed keys are what the same key positions write on the other layout:
"sghl" (English keys) <TAB> «سلام», and «اقممج» (Persian keys) <TAB> "hello". The rows are Mirza's Persian layout
(persian_qwerty.xml, Samsung's rows) and the English qwerty.xml, matched key by key from the left of each row;
MirzaWrongLanguageTest checks these rows against the real keys.

Kept only when the typed keys are no word of their own language and the start of no common word of it, so typing
English never shows a Persian word for an unfinished English word, and the other way round. Words: the most common
Persian words of persian_words.tsv (not the offensive score 1) and English words of en_wordlist.combined.gz.

Run from fullkeyboard/: python3 scripts/wronglang.py
"""
import gzip
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, "..")
OUT = os.path.join(ROOT, "mirza", "src", "main", "assets", "wrong_language.tsv")
PERSIAN = os.path.join(ROOT, "mirza", "src", "main", "assets", "persian_words.tsv")
ENGLISH = os.path.join(ROOT, "addons", "languages", "english", "pack", "dictionary", "en_wordlist.combined.gz")

EN_ROWS = ["qwertyuiop", "asdfghjkl", "zxcvbnm"]
FA_ROWS = ["صثقفعهخحجچ", "شسیبلاتنمپ", "طزردوکگ"]
TO_FA = {e: f for er, fr in zip(EN_ROWS, FA_ROWS) for e, f in zip(er, fr)}
TO_EN = {f: e for e, f in TO_FA.items()}

MIN_LEN = 3
MAX_LEN = 12
PERSIAN_TOP = 12000
ENGLISH_TOP = 6000
PREFIX_TOP = 20000  # an unfinished common word of the typed language is never answered


def persian_words():
    out = []
    with open(PERSIAN, encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2 and parts[1].isdigit():
                out.append((parts[0], int(parts[1])))
    out.sort(key=lambda w: -w[1])
    return out


def english_words():
    out = []
    with gzip.open(ENGLISH, "rt", encoding="utf-8") as f:
        for line in f:
            m = re.match(r"\s*word=([^,]+),f=(\d+)", line)
            if m and "possibly_offensive" not in line:
                out.append((m.group(1), int(m.group(2))))
    out.sort(key=lambda w: -w[1])
    return out


def prefixes(words):
    s = set()
    for w in words:
        for i in range(1, len(w) + 1):
            s.add(w[:i])
    return s


def main():
    fa = persian_words()
    en = english_words()
    fa_all = {w for w, _ in fa}
    en_all = {w.lower() for w, _ in en}
    fa_prefix = prefixes([w for w, _ in fa[:PREFIX_TOP]])
    en_prefix = prefixes([w.lower() for w, _ in en[:PREFIX_TOP]])

    lines = []
    seen = set()
    taken = 0
    for word, score in fa:
        if taken >= PERSIAN_TOP:
            break
        if score <= 1 or not MIN_LEN <= len(word) <= MAX_LEN or any(c not in TO_EN for c in word):
            continue
        taken += 1
        keys = "".join(TO_EN[c] for c in word)
        if keys in en_all or keys in en_prefix or keys in seen:
            continue
        seen.add(keys)
        lines.append(f"{keys}\t{word}")
    taken = 0
    for word, _ in en:
        if taken >= ENGLISH_TOP:
            break
        if not MIN_LEN <= len(word) <= MAX_LEN or not re.fullmatch(r"[a-z]+", word):
            continue
        taken += 1
        keys = "".join(TO_FA[c] for c in word)
        if keys in fa_all or keys in fa_prefix or keys in seen:
            continue
        seen.add(keys)
        lines.append(f"{keys}\t{word}")
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print(f"{OUT}: {len(lines)} lines, {os.path.getsize(OUT)} bytes", file=sys.stderr)


if __name__ == "__main__":
    main()

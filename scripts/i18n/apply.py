"""Turns Persian literals into tr("fa", "en") pairs from a translation list.

Usage: python3 scripts/i18n/apply.py PAIRS.tsv FILE.kt...
PAIRS.tsv: one pair per line, `persian<TAB>english`, both exactly as they are (or should be) written between the
quotes in Kotlin (so \\n and $name stay as written). Only exact whole literals are replaced; `const val X = "..."`
becomes `val X get() = tr(...)` (a function call cannot be a constant). Prints what it did not find, and what
Persian text is still left in each file, so nothing is missed silently.
"""
import re
import sys

from lits import untranslated


def load(path):
    pairs = {}
    for n, line in enumerate(open(path, encoding="utf-8"), 1):
        line = line.rstrip("\n")
        if not line.strip() or line.startswith("#"):
            continue
        if "\t" not in line:
            sys.exit(f"{path}:{n}: no tab between Persian and English")
        fa, en = line.split("\t", 1)
        pairs[fa] = en
    return pairs


def apply(path, pairs, used):
    src = open(path, encoding="utf-8").read()
    out = src
    for fa, en in pairs.items():
        literal = '"' + fa + '"'
        pair = 'tr("' + fa + '", "' + en + '")'
        # Not when it is already the first half of a pair.
        pattern = re.compile(r'(?<!tr\()' + re.escape(literal))
        out, count = pattern.subn(lambda _: pair, out)
        if count:
            used.add(fa)
    out = re.sub(r"\bconst val (\w+)(\s*:\s*String)? = tr\(", r"val \1: String get() = tr(", out)
    if out != src:
        open(path, "w", encoding="utf-8").write(out)
    return list(untranslated(path))


if __name__ == "__main__":
    pairs = load(sys.argv[1])
    used = set()
    for f in sys.argv[2:]:
        left = apply(f, pairs, used)
        for t in left:
            print(f"LEFT {f}: {t}")
    for fa in pairs:
        if fa not in used:
            print(f"UNUSED: {fa}")

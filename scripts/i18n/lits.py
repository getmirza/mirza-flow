"""Lists the Persian string literals in Kotlin files that are not yet inside tr("fa", "en").

Usage: python3 scripts/i18n/lits.py FILE.kt...   (prints each literal once, as written in the source)
Part of the English version (plan step 10ب): the list is translated into a fa<TAB>en file for apply.py.
"""
import re
import sys

LITERAL = re.compile(r'"((?:[^"\\\n]|\\.)*)"')
PERSIAN = re.compile(r"[؀-ۿ]")
PAIR = re.compile(r'tr\(\s*"((?:[^"\\\n]|\\.)*)"\s*,\s*"((?:[^"\\\n]|\\.)*)"\s*\)')
# A Persian literal followed at once by a literal with no Persian: a pair given to a constructor or an enum.
NEIGHBOURS = re.compile(r'"(?:[^"\\\n]|\\.)*[؀-ۿ](?:[^"\\\n]|\\.)*"\s*,\s*"(?:[^"\\\n؀-ۿ]|\\.)*"')


def untranslated(path):
    for line in open(path, encoding="utf-8"):
        stripped = line.strip()
        if stripped.startswith(("//", "*", "/*")):
            continue
        code = PAIR.sub("", line)  # pairs already done
        code = NEIGHBOURS.sub("", code)  # enum and constructor pairs: ("خانه", "Home")
        code = re.sub(r"//.*$", "", code) if '"' not in code.split("//")[-1] else code
        for m in LITERAL.finditer(code):
            if PERSIAN.search(m.group(1)):
                yield m.group(1)


if __name__ == "__main__":
    seen = set()
    for f in sys.argv[1:]:
        for t in untranslated(f):
            if t not in seen:
                seen.add(t)
                print(t)

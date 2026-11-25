"""Word scores for Mirza's Persian typo fixer (work package D1; app/getmirza/keyboard/full/MirzaTypoFix.kt).

Reads dictionary/prebuilt/PersianPrebuild.xml (after wordlist.py and halfspace.py) and writes
mirza/src/main/assets/persian_words.tsv: one line per word, "word<TAB>score", sorted by the word without its
half-spaces, so the keyboard can find «می‌روم» from the typed «میروم». Score 1 marks a word the keyboard never offers
on its own (offensive.txt). Run: uv run python typofreq.py (from this folder), after halfspace.py.
"""
import html
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
WORDS = os.path.join(HERE, "..", "prebuilt", "PersianPrebuild.xml")
OUT = os.path.join(HERE, "..", "..", "..", "..", "..", "..", "mirza", "src", "main", "assets", "persian_words.tsv")
ZWNJ = "‌"


def main():
    text = open(WORDS, encoding="utf-8").read()
    best = {}
    for f, w in re.findall(r'<w f="(\d+)">([^<]+)</w>', text):
        w, f = html.unescape(w), int(f)
        key = w.replace(ZWNJ, "")
        # One spelling per typed form. A word without half-spaces is kept as it is (the engine knows it, so the
        # typed word stays); otherwise the most frequent half-space spelling.
        if key not in best or (w == key and best[key][0] != key) or (best[key][0] != key and f > best[key][1]):
            best[key] = (w, f)
    # Sorted by UTF-16 code units of the key, as Kotlin's String.compareTo sorts.
    keys = sorted(best, key=lambda k: k.encode("utf-16-be"))
    with open(OUT, "w", encoding="utf-8") as out:
        for k in keys:
            out.write(f"{best[k][0]}\t{best[k][1]}\n")
    print(f"{len(keys):,} words -> {OUT}")


if __name__ == "__main__":
    main()

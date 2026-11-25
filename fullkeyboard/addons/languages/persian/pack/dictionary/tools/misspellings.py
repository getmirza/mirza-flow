"""Removes the hand-reviewed misspellings (misspellings.txt) from the Persian word list and the next-word table
(wave 2a review, D1). Deterministic and idempotent; build.sh runs it after wordlist.py, before halfspace.py.

  python3 -I misspellings.py               apply misspellings.txt
  python3 -I misspellings.py --candidates  print the words one «و» away from a word >= 40 points more frequent,
                                           the pool misspellings.txt was reviewed from (most are real words)
"""
import html
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
WORDS = os.path.join(HERE, "..", "prebuilt", "PersianPrebuild.xml")
NEXT = os.path.join(HERE, "..", "..", "..", "..", "..", "..", "mirza", "src", "main", "assets", "persian_nextwords.tsv")
LIST = os.path.join(HERE, "misspellings.txt")
ENTRY = re.compile(r'  <w f="(\d+)">([^<]+)</w>\n')


def wanted():
    return {line.split("#", 1)[0].strip() for line in open(LIST, encoding="utf-8")} - {""}


def main(args):
    text = open(WORDS, encoding="utf-8").read()
    if "--candidates" in args:
        f = {html.unescape(w): int(x) for x, w in ENTRY.findall(text)}
        for w, s in sorted(f.items()):
            if len(w) >= 4 and any(f.get(w[:i] + "و" + w[i:], 0) - s >= 40 for i in range(1, len(w))):
                print(w)
        return
    drop = wanted()
    kept = ENTRY.sub(lambda m: "" if html.unescape(m.group(2)) in drop else m.group(0), text)
    open(WORDS, "w", encoding="utf-8").write(kept)
    lines = []
    for line in open(NEXT, encoding="utf-8").read().splitlines():
        word, _, nxt = line.partition("\t")
        if word in drop:
            continue
        lines.append(word + "\t" + " ".join(n for n in nxt.split(" ") if n and n not in drop))
    open(NEXT, "w", encoding="utf-8").write("\n".join(lines) + "\n")
    print(f"removed {len(text.splitlines()) - len(kept.splitlines())} words", file=sys.stderr)


if __name__ == "__main__":
    main(sys.argv[1:])

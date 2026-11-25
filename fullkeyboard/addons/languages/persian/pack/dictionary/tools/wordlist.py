"""Persian keyboard word list from public word counts (work package D1, owner 25 Nov 2026: "its dictionary is very
weak, out of date, and it does not correct where it should").

Writes dictionary/prebuilt/PersianPrebuild.xml (the engine builds persian_words_1.dict from it) from:
1. Leipzig Corpora Collection word counts (the `-words.txt` file inside each corpus download, CC BY 4.0,
   https://wortschatz.uni-leipzig.de/en/usage: "The text corpora offered for download are made available under the
   Creative Commons licence CC BY"). Each corpus is given as path=weight; the score of a word is the weighted sum of
   its share of each corpus, so a big corpus does not drown a small one. Default mix (see MIRZA_FORK.md): forums
   (spoken, chat-like) half, Wikipedia and news the other half.
2. everyday.txt next to this script: modern everyday words the 2017-2021 corpora lack or rank too low (apps, brands,
   chat words, spoken verb forms). Written by hand for Mirza; each gets at least the given score rank.
3. The list before D1 (--keep: PersianPrebuild.xml at git commit 1e031e1, news-based, 43,394 words): its words stay,
   so no word people could type before disappears, and its score is the word's lowest score.
4. offensive.txt next to this script: words that stay typeable but never get a high score, so the keyboard does not
   offer them on its own (the next-word table and the typo fixer skip them too).

Not filtered here: misspellings common in forum text («دانلد»). A filter for words one letter from a much more common
word was tried and dropped: even at 50 times it removed hundreds of real spoken forms («نذارم», «میمونن», «پاهاش»).
Instead misspellings.py (run next by build.sh) removes the hand-reviewed list misspellings.txt (wave 2a).

Clean-up: Arabic «ي ى ك» -> «ی ک», vowel marks, tatweel and joiners removed, punctuation stripped from the ends;
a word must be Persian letters (with half-spaces) only. Then run halfspace.py (half-space spellings) and
nextwords.py (next-word table); typofreq.py writes the typo fixer's table.

Run all steps with build.sh (from this folder); by hand:
  uv run python wordlist.py --keep <list before D1> <corpus.tar.gz|words.txt>=<weight> ... [--size N]
"""
import html
import math
import os
import re
import sys
import tarfile
from collections import defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
WORDS = os.path.join(HERE, "..", "prebuilt", "PersianPrebuild.xml")
EVERYDAY = os.path.join(HERE, "everyday.txt")
OFFENSIVE = os.path.join(HERE, "offensive.txt")

ZWNJ = "‌"
LETTERS = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیآأإؤئءۀة"
WORD = re.compile("^[" + LETTERS + "]+(?:" + ZWNJ + "[" + LETTERS + "]+)*$")
CLEAN = str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "‍": None, "‎": None, "‏": None})
MARKS = re.compile("[ً-ْٰـ]")  # vowel marks and tatweel
EDGE = re.compile("^[^" + LETTERS + "]+|[^" + LETTERS + "]+$")
# Letters that never join the next one: a half-space after them is noise (same rule as halfspace.py).
NON_JOINING = set("اآأإدذرزژوؤةءۀ")
# One-letter words worth knowing: «و» (and) is the most frequent Persian word; without it no next word follows it.
ONE_LETTER = {"و"}
MIN_F, MAX_F = 10, 255
SMALL_WORDS = set("به از در با را که این آن هم یک هر برای تا بر و یا اگر چه همین همان است بود شد شده می ما من تو او".split())
JOINED_OK = {"این‌که", "آن‌که", "آن‌چه", "همین‌که", "یک‌به‌یک", "به‌هم"}
OFFENSIVE_F = 1  # lowest score: typeable, never ahead of a normal word


def normalise(token):
    word = EDGE.sub("", MARKS.sub("", token.translate(CLEAN))).strip(ZWNJ)
    word = re.sub(ZWNJ + "+", ZWNJ, word)
    if not WORD.match(word):
        return None
    if any(word[i - 1] in NON_JOINING for i, ch in enumerate(word) if ch == ZWNJ):
        word = word.replace(ZWNJ, "")
    if len(word) < 2 and word not in ONE_LETTER:
        return None
    return word


def counts(path):
    """word -> count from a Leipzig `-words.txt` (id, word, [word,] count), inside a .tar.gz or on its own."""
    def lines():
        if path.endswith(".tar.gz"):
            with tarfile.open(path, "r|gz") as tar:
                for member in tar:
                    if member.name.endswith("-words.txt"):
                        for raw in tar.extractfile(member):
                            yield raw.decode("utf-8", "replace")
                        return
        else:
            yield from open(path, encoding="utf-8", errors="replace")

    out = defaultdict(int)
    for line in lines():
        parts = line.rstrip("\n").split("\t")
        if len(parts) < 3 or not parts[-1].isdigit():
            continue
        word = normalise(parts[1])
        if word:
            out[word] += int(parts[-1])
    return out


def read_list(path):
    """Lines of a hand list: a word, optionally a tab and a number; # starts a comment."""
    items = []
    for line in open(path, encoding="utf-8"):
        line = line.split("#", 1)[0].strip()
        if line:
            parts = line.split("\t")
            items.append((normalise(parts[0]) or parts[0], int(parts[1]) if len(parts) > 1 else None))
    return items


def load_previous(path):
    if not path:
        return {}
    text = open(path, encoding="utf-8").read()
    return {html.unescape(w): int(f) for f, w in re.findall(r'<w f="(\d+)">([^<]+)</w>', text)}


def main(args):
    def option(name, default):
        nonlocal args
        if name not in args:
            return default
        i = args.index(name)
        value = args[i + 1]
        args = args[:i] + args[i + 2:]
        return value

    size = int(option("--size", 80000))
    keep = option("--keep", None)
    score = defaultdict(float)
    for arg in args:
        path, weight = arg.rsplit("=", 1)
        c = counts(path)
        total = sum(c.values())
        for w, n in c.items():
            score[w] += float(weight) * n / total
        print(f"{os.path.basename(path)}: {len(c):,} words, {total:,} tokens, weight {weight}", file=sys.stderr)

    # Keep words seen at least ~1 per 10 million weighted tokens, then the top `size`.
    ranked = sorted((w for w in score if score[w] >= 1e-7), key=lambda w: (-score[w], w))[:size]
    top, low = score[ranked[0]], score[ranked[-1]]

    def scale(s):
        return max(MIN_F, min(MAX_F, round(MIN_F + (MAX_F - MIN_F) * math.log(s / low) / math.log(top / low))))

    freq = {w: scale(score[w]) for w in ranked}
    # The list before D1: no word disappears, and its score is a floor. It carries hand-tuned boosts for chat words
    # («تو», «بیا», «خوبم» about 215-225) that news and forum counts alone rank far lower; without them swipe and
    # chat suggestions got worse on the bench.
    previous = load_previous(keep)
    for w, f in previous.items():
        freq[w] = max(freq.get(w, 0), f)
    # Hand list of everyday words: at least the given score.
    for w, f in read_list(EVERYDAY):
        freq[w] = max(freq.get(w, 0), f or MIN_F + 100)
    # Small words joined by a half-space («به‌همین», «این‌است», «آن‌را»): web text that puts half-spaces between
    # words. They are two words; as entries they took the next word's place («این» -> «است» was lost).
    for w in [w for w in freq if ZWNJ in w and w not in JOINED_OK and all(p in SMALL_WORDS for p in w.split(ZWNJ)) and not w.startswith("می" + ZWNJ)]:
        del freq[w]
    for w, _ in read_list(OFFENSIVE):
        if w in freq:
            freq[w] = OFFENSIVE_F
    out = ['<?xml version="1.0" encoding="utf-8"?>', "<wordlist>"]
    for w, f in sorted(freq.items(), key=lambda kv: (-kv[1], kv[0])):
        out.append(f'  <w f="{f}">{html.escape(w, quote=False)}</w>')
    out.append("</wordlist>")
    open(WORDS, "w", encoding="utf-8").write("\n".join(out) + "\n")
    print(f"previous {len(previous):,} words -> {len(freq):,} words -> {WORDS}", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])

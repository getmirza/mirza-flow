"""Persian half-space (ZWNJ) clean-up for the keyboard word list (owner, 24 Nov: Persian keyboard weaknesses).

Reads dictionary/prebuilt/PersianPrebuild.xml and
1. drops junk entries whose half-space follows a letter that never joins the next one (corpus noise such as "د‌ر",
   "ا‌ست"), keeping the plain word with the higher frequency;
2. writes «می»/«نمی» verbs only in the standard half-space form (می‌روم, نمی‌دونم), also for joined-only colloquial
   verbs (میخوام), and plurals «ها/های/هایی» after a joining letter in the half-space form when the corpus uses it;
3. writes mirza/src/main/assets/persian_halfspace.tsv: joined spelling -> half-space spelling, so typing «میروم»
   suggests «می‌روم» and space writes it. For a pair in BAR_ONLY the half-space form is only offered and space keeps
   what was typed (the keyboard holds the same list: MirzaHalfSpace.BAR_ONLY, checked by MirzaRealWordSpaceTest).
Run: python3 halfspace.py (from this folder). The script is idempotent.
"""
import html
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
WORDS = os.path.join(HERE, "..", "prebuilt", "PersianPrebuild.xml")
MAP = os.path.join(HERE, "..", "..", "..", "..", "..", "..", "mirza", "src", "main", "assets", "persian_halfspace.tsv")

ZWNJ = "‌"
# Letters that never join the following letter: a half-space after them changes nothing and is noise.
NON_JOINING = set("اآأإدذرزژوؤةءۀ")
PLURALS = ("ها", "های", "هایی")
# Words that start with «می»/«نمی» but are not verbs.
NOT_VERBS = set("""میان میانه میانگین میز میزان میل میلیون میلیارد میرزا میدان میوه میهن میراث میلاد میهمان میش
مینا میخ میگو میمون میکروب میکروفون میکرو میلی میلیمتر میناکاری میس میسر میعاد میقات میکائیل میهمانی میزبان
میرحسین میرزایی میرزاده میثاق میثم میلانی میکده میگرن مینو میهنی میراثی میانی میانجی میانجیگری میادین
""".split())
# Written joined by the Academy's orthography rules, an exception to the «ها» rule; «آن‌ها» is also seen but
# «آنها» is not a mistake, so the keyboard does not change it.
KEEP_JOINED = {"آنها", "اینها"}
# Spoken forms of «آمدن»/«آوردن» are written joined (persian-writing: «سایت بالا نمیاد»), not «می‌اد».
SPOKEN_JOINED = set("""میام میای میاد میایم میاین نمیام نمیای نمیاد نمیایم نمیاین میارم میاری میاره میاریم میارین میارن
نمیارم نمیاری نمیاره""".split())

NEXT = os.path.join(HERE, "..", "..", "..", "..", "..", "..", "mirza", "src", "main", "assets", "persian_nextwords.tsv")
# D1b review 1, F2 (26 Nov 2026). Hand review of the 29 pairs whose joined form is a common word plus «ی» (stem
# score >= 50 in persian_words.tsv, stem not ending in «ه»), by Claude for Mirza, each judged by its meaning:
# NOT_HALFSPACE: the joined form is the word and the half-space form is not one («میلادی» is not «می‌لادی»): the pair
# is deleted and the corpus count of the bogus spelling goes back to the joined word (word list and next-word table).
NOT_HALFSPACE = {
    "میامی": "Miami", "میایی": "spoken «you come», written joined like «میای»", "میتی": "the name Mitty",
    "میرزای": "«Mirza» + ezafe", "میزی": "«a table»", "میسی": "the name Messi", "میلادی": "«AD, Gregorian»",
    "میمی": "«the letter mim» / a name", "مینای": "«Mina» + ezafe", "مینی": "«mini»", "میگوی": "«shrimp» + ezafe",
}
# BAR_ONLY: both spellings are words, so space must not choose: «میدانی» (field, adj.) / «می‌دانی» (you know),
# «میمونی» (monkey-like) / «می‌مونی» (you stay, spoken), «آنهای» (joined like «آنها», KEEP_JOINED) / «آن‌های».
BAR_ONLY = {"میدانی", "میمونی", "آنهای"}
# The other 15 stay fixed on space: their joined form is not a word («میگی» -> «می‌گی», «میشی», «میری», «دانشآموزی»,
# «روبهروی», «بینظیری», «شمالغربی», «خانهداری», «بهصورتی», «برنامهریزیهایی», «عمیقتری», «دیانای», «دیویدی»,
# «دیسی», «مادهای»).


def valid(word):
    if word.startswith(ZWNJ) or word.endswith(ZWNJ) or ZWNJ * 2 in word:
        return False
    return all(word[i - 1] not in NON_JOINING for i, ch in enumerate(word) if ch == ZWNJ)


def plain(word):
    return word.replace(ZWNJ, "")


def verb_halfspace(word, words):
    """The half-space form of a joined «می»/«نمی» verb, or None when it is not one."""
    for prefix in ("نمی", "می"):
        if word.startswith(prefix) and ZWNJ not in word:
            rest = word[len(prefix):]
            if len(rest) < 2 or word in NOT_VERBS or word in SPOKEN_JOINED or word in NOT_HALFSPACE:
                return None
            # The corpus itself writes this word with the half-space.
            if prefix + ZWNJ + rest in words:
                return prefix + ZWNJ + rest
            # A real verb also has a subjunctive «ب…» or negative «نمی…» form in the corpus.
            if prefix == "می" and not ("ب" + rest in words or "نمی" + rest in words or "نمی" + ZWNJ + rest in words):
                return None
            return prefix + ZWNJ + rest
    return None


def main():
    text = open(WORDS, encoding="utf-8").read()
    entries = [(html.unescape(w), int(f)) for f, w in re.findall(r'<w f="(\d+)">([^<]+)</w>', text)]
    freq = {}
    for w, f in entries:
        freq[w] = max(f, freq.get(w, 0))

    # 1. Junk half-spaces fold into the plain word.
    for w in [w for w in freq if ZWNJ in w and not valid(w)]:
        f = freq.pop(w)
        freq[plain(w)] = max(f, freq.get(plain(w), 0))

    # Not half-space words (NOT_HALFSPACE): a bogus «می‌لادی» left by an earlier run goes back to «میلادی».
    for w in NOT_HALFSPACE:
        for split in [x for x in freq if x != w and plain(x) == w]:
            freq[w] = max(freq.pop(split), freq.get(w, 0))

    # Spoken joined forms: fold a corpus «می‌اد» into «میاد».
    for w in SPOKEN_JOINED:
        split = w.replace("می", "می" + ZWNJ, 1)
        if split in freq:
            freq[w] = max(freq.pop(split), freq.get(w, 0))

    corrections = {}
    # 2a. «می»/«نمی» verbs: always the half-space form.
    for w in list(freq):
        target = verb_halfspace(w, freq)
        if target:
            corrections[w] = target
    # 2b. Plurals after a joining letter, when the corpus writes the half-space form often enough.
    for w in list(freq):
        if ZWNJ not in w:
            for suffix in PLURALS if w not in KEEP_JOINED else ():
                stem = w[: -len(suffix)]
                if w.endswith(suffix) and len(stem) >= 2 and stem[-1] not in NON_JOINING:
                    target = stem + ZWNJ + suffix
                    if target in freq and freq[target] >= freq[w] - 30:
                        corrections[w] = target
    # 2c. Any other word: when the half-space spelling is clearly more common than the same letters joined (30
    # points, about 3 times), the joined form is a missing half-space («دیجیکالا» -> «دیجی‌کالا»). Accepted solid
    # forms («بیشتر», «همکار») are the more common spelling, so they stay.
    for w in [w for w in freq if ZWNJ in w]:
        joined = plain(w)
        if joined in freq and joined not in corrections and joined not in KEEP_JOINED and joined not in SPOKEN_JOINED and joined not in NOT_HALFSPACE and freq[w] >= freq[joined] + 30:
            corrections[joined] = w
    for joined, target in corrections.items():
        f = freq.pop(joined)
        freq[target] = max(f, freq.get(target, 0))

    out = ['<?xml version="1.0" encoding="utf-8"?>', "<wordlist>"]
    for w, f in sorted(freq.items(), key=lambda kv: (-kv[1], kv[0])):
        out.append(f'  <w f="{f}">{html.escape(w, quote=False)}</w>')
    out.append("</wordlist>")
    open(WORDS, "w", encoding="utf-8").write("\n".join(out) + "\n")

    # Keep earlier corrections (the script may run again on its own output).
    old = {}
    if os.path.exists(MAP):
        for line in open(MAP, encoding="utf-8"):
            if "\t" in line:
                a, b = line.rstrip("\n").split("\t")
                old[a] = b
    # ... but only those whose target is still a word and whose joined form is not a word of its own now.
    old = {a: b for a, b in old.items() if b in freq and a not in freq and a not in SPOKEN_JOINED and a not in KEEP_JOINED and a not in NOT_HALFSPACE}
    old.update(corrections)
    os.makedirs(os.path.dirname(MAP), exist_ok=True)
    with open(MAP, "w", encoding="utf-8") as fh:
        for a in sorted(old):
            fh.write(f"{a}\t{old[a]}\n")
    # The next-word table names the bogus spellings too («سال می‌لادی»).
    with open(NEXT, encoding="utf-8") as fh:
        table = fh.read().splitlines()
    bogus = {t: plain(t) for line in table for t in line.replace("\t", " ").split() if t != plain(t) and plain(t) in NOT_HALFSPACE}
    if bogus:
        lines = []
        for line in table:
            word, _, nxt = line.partition("\t")
            lines.append(bogus.get(word, word) + "\t" + " ".join(bogus.get(n, n) for n in nxt.split(" ") if n))
        with open(NEXT, "w", encoding="utf-8") as fh:
            fh.write("\n".join(lines) + "\n")
    print(f"words {len(entries)} -> {len(freq)}; corrections {len(old)}")


if __name__ == "__main__":
    main()

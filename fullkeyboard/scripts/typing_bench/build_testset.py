"""Builds the fixed Persian test set of the typing-quality bench (plan WP F3, spec پ۵ and پ۶).

Writes mirza/src/test/resources/typing_bench/testset.tsv: id, register, source, sentence, licence, author. Each row
keeps its own source's licence; the file as a whole has no single licence. Two registers:
- conversational: Tatoeba Persian sentences (https://tatoeba.org), file pes_sentences_detailed.tsv.bz2 from
  https://downloads.tatoeba.org/exports/per_language/pes/ (it names each sentence's author). Licence per sentence:
  CC BY 2.0 FR, or CC0 1.0 when its id is in https://downloads.tatoeba.org/exports/sentences_CC0.tar.bz2;
- formal: the test part of the Persian Dependency Treebank in Universal Dependencies (UD_Persian-PerDT, CC BY-SA 4.0),
  file fa_perdt-ud-test.conllu from https://github.com/UniversalDependencies/UD_Persian-PerDT.

Split from the keyboard's own data: a sentence is dropped when its letters (spaces and half-spaces removed) are also a
sentence of any corpus the word list or the next-word table was built from (Leipzig fas_news_2020_100K and
fas_newscrawl_2011_100K for PersianPrebuild.xml, pes_community_2017 and pes_wikipedia_2021_1M for
persian_nextwords.tsv). The script prints how many it dropped per corpus.

Never use real Mirza users' text here. Run (stdlib only, from this folder):
  uv run python build_testset.py <pes_sentences_detailed.tsv.bz2> <sentences_CC0.tar.bz2> <perdt-test.conllu> \
      <leipzig.tar.gz> [<leipzig.tar.gz> ...]
  uv run python build_testset.py --attribute <pes_sentences_detailed.tsv.bz2> <sentences_CC0.tar.bz2>
The second form only rewrites the licence and author columns and the header of the existing set (same sentences).
  uv run python build_testset.py --check <leipzig.tar.gz> [<leipzig.tar.gz> ...]
The third form is the split check for a new corpus added to the keyboard's data: it prints every sentence of the
existing set that the corpus also has. None means a full rebuild with that corpus would keep the same 300 sentences
(the set is the first 150 per register in a fixed order, so dropping other candidates changes nothing); any hit
means the set must be rebuilt with the corpus added.
"""
import bz2
import hashlib
import os
import re
import sys
import tarfile

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "mirza", "src", "test", "resources", "typing_bench", "testset.tsv")
PER_REGISTER = 150
MIN_WORDS, MAX_WORDS = 3, 16

ZWNJ = "‌"
# The same character clean-up as the next-word table (dictionary/tools/nextwords.py).
CLEAN = str.maketrans({"ي": "ی", "ى": "ی", "ك": "ک", "‍": None, "‎": None, "‏": None, " ": " "})
MARKS = re.compile("[ً-ْٰـ]")  # vowel marks and tatweel
PUNCT = ".،؟!؛:«»"
# Persian letters on the Mirza layout (main and shift layers) plus the half-space; anything else drops the sentence.
LETTERS = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیآأإؤئءۀة"
ALLOWED = re.compile("^[" + LETTERS + ZWNJ + " " + re.escape(PUNCT) + "]+$")
WORD = re.compile("[" + LETTERS + ZWNJ + "]+")


def clean(text):
    text = MARKS.sub("", text.translate(CLEAN))
    text = re.sub(" *" + ZWNJ + "+ *", ZWNJ, text)
    return re.sub(" +", " ", text).strip()


def key(text):
    """Letters only: the same sentence with other spacing or half-spaces is the same sentence."""
    return "".join(WORD.findall(text)).replace(ZWNJ, "")


def usable(text):
    if not ALLOWED.match(text):
        return False
    words = WORD.findall(text)
    return MIN_WORDS <= len(words) <= MAX_WORDS and all(not w.startswith(ZWNJ) and not w.endswith(ZWNJ) for w in words)


def tatoeba(path):
    """id, lang, text (pes_sentences.tsv) or id, lang, text, username, added, modified (pes_sentences_detailed.tsv)."""
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                yield "tatoeba:" + parts[0], parts[2]


def tatoeba_authors(path):
    """Sentence id → the Tatoeba username that owns it ("" when the sentence has no owner)."""
    authors = {}
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 4:
                authors[parts[0]] = "" if parts[3] in ("\\N", "") else parts[3]
    return authors


def tatoeba_cc0(path):
    """Ids of the sentences Tatoeba publishes under CC0 (sentences_CC0.tar.bz2 or the .csv inside it)."""
    if path.endswith(".csv"):
        lines = open(path, encoding="utf-8")
    else:
        tar = tarfile.open(path, "r:bz2")
        member = next(m for m in tar if m.name.endswith(".csv"))
        lines = (raw.decode("utf-8") for raw in tar.extractfile(member))
    return {line.split("\t", 1)[0] for line in lines}


LICENCES = {"tatoeba": "CC BY 2.0 FR", "tatoeba-cc0": "CC0 1.0", "ud-perdt": "CC BY-SA 4.0"}
HEADER = """# Persian typing-bench test set. Built by fullkeyboard/scripts/typing_bench/build_testset.py.
# Columns: id, register, source, sentence, licence, author. Each row keeps its own source's licence; the file as a
# whole is not under one licence. Characters normalised (Arabic yeh/kaf, vowel marks, tatweel, spacing): see the script.
# conversational: Tatoeba, https://tatoeba.org; source column tatoeba:<sentence number>, the sentence is at
#   https://tatoeba.org/sentences/show/<number>; author is its Tatoeba username. Licence CC BY 2.0 FR
#   (https://creativecommons.org/licenses/by/2.0/fr/) or CC0 1.0 for sentences in Tatoeba's CC0 export.
#   Data: https://downloads.tatoeba.org/exports/per_language/pes/pes_sentences_detailed.tsv.bz2
# formal: UD_Persian-PerDT test part (Universal Dependencies), https://github.com/UniversalDependencies/UD_Persian-PerDT;
#   source column ud-perdt:<sent_id>. Licence CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/).
#   Contributors: Mohammad Sadegh Rasooli, Pegah Safari, Amirsaeid Moloodi, Alireza Nourian.
#   Cite: Mohammad Sadegh Rasooli, Manouchehr Kouhestani, and Amirsaeid Moloodi. "Development of a Persian syntactic
#   dependency treebank." Proceedings of NAACL-HLT 2013. And: Mohammad Sadegh Rasooli, Pegah Safari, Amirsaeid
#   Moloodi, and Alireza Nourian. "The Persian Dependency Treebank Made Universal." 2020.
"""


def credit(source_id, authors, cc0):
    """(licence, author) of one row."""
    corpus, sid = source_id.split(":", 1)
    if corpus == "tatoeba":
        if sid not in authors:
            sys.exit(f"tatoeba sentence {sid} is not in the detailed export: use a newer export")
        return LICENCES["tatoeba-cc0" if sid in cc0 else "tatoeba"], authors[sid]
    return LICENCES[corpus], "UD_Persian-PerDT contributors"


def write(rows, authors, cc0):
    """rows: (register, source_id, text)."""
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as out:
        out.write(HEADER)
        for i, (register, source_id, text) in enumerate(rows, 1):
            licence, author = credit(source_id, authors, cc0)
            out.write(f"{i}\t{register}\t{source_id}\t{text}\t{licence}\t{author}\n")
    print(f"wrote {len(rows)} sentences to {os.path.normpath(OUT)}", file=sys.stderr)


def attribute(detailed_path, cc0_path):
    rows = [line.rstrip("\n").split("\t")[1:4] for line in open(OUT, encoding="utf-8") if line.strip() and not line.startswith("#")]
    write([tuple(r) for r in rows], tatoeba_authors(detailed_path), tatoeba_cc0(cc0_path))


def perdt(path):
    sent_id = None
    for line in open(path, encoding="utf-8"):
        if line.startswith("# sent_id = "):
            sent_id = line.split("=", 1)[1].strip()
        elif line.startswith("# text = "):
            yield "ud-perdt:" + sent_id, line.split("=", 1)[1].strip()


def leipzig_sentences(path):
    with tarfile.open(path, "r|gz") as tar:
        for member in tar:
            if member.name.endswith("-sentences.txt"):
                for raw in tar.extractfile(member):
                    yield raw.decode("utf-8", "replace").rstrip("\n").split("\t", 1)[-1]


def candidates(register, rows):
    seen = set()
    for source_id, text in rows:
        text = clean(text)
        k = key(text)
        if usable(text) and k not in seen:
            seen.add(k)
            yield register, source_id, text, k


def main(tatoeba_path, cc0_path, perdt_path, corpora):
    pool = list(candidates("conversational", tatoeba(tatoeba_path))) + list(candidates("formal", perdt(perdt_path)))
    keys = {row[3] for row in pool}
    leaked = set()
    for corpus in corpora:
        hits = {k for k in (key(clean(s)) for s in leipzig_sentences(corpus)) if k in keys}
        print(f"{os.path.basename(corpus)}: {len(hits)} candidate sentences also appear there, dropped", file=sys.stderr)
        leaked |= hits
    # A fixed, content-based order (no random state): the same inputs always give the same set.
    pool = sorted((r for r in pool if r[3] not in leaked), key=lambda r: hashlib.sha1(r[2].encode()).hexdigest())
    rows = []
    for register in ("conversational", "formal"):
        chosen = [r for r in pool if r[0] == register][:PER_REGISTER]
        print(f"{register}: {sum(1 for r in pool if r[0] == register)} usable, {len(chosen)} kept", file=sys.stderr)
        rows += chosen
    write([(register, source_id, text) for register, source_id, text, _ in rows], tatoeba_authors(tatoeba_path), tatoeba_cc0(cc0_path))


def check(corpora):
    rows = [line.rstrip("\n").split("\t") for line in open(OUT, encoding="utf-8") if line.strip() and not line.startswith("#")]
    keys = {key(row[3]): row[0] for row in rows}
    total = 0
    for corpus in corpora:
        hits = sorted({keys[k] for k in (key(clean(s)) for s in leipzig_sentences(corpus)) if k in keys})
        total += len(hits)
        print(f"{os.path.basename(corpus)}: {len(hits)} of {len(rows)} test sentences also appear there {hits}")
    sys.exit(1 if total else 0)


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "--check":
        check(sys.argv[2:])
    elif len(sys.argv) == 4 and sys.argv[1] == "--attribute":
        attribute(sys.argv[2], sys.argv[3])
    elif len(sys.argv) >= 5:
        main(sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:])
    else:
        sys.exit(__doc__)

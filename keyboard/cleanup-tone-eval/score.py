"""Score cleanup results against samples.jsonl and write the human judging sheet.

Usage:  python3 score.py            (reads every results/*.jsonl)
Writes: scores.json (per sample, per run), summary.md (tables), judge_sheet.csv and judge_sheet.md

Word comparison uses a canonical form, so spelling-only differences do not count as changed words:
  Arabic ي/ك -> Persian, diacritics and tanvin removed («اصلاً» = «اصلا»), أ -> ا («تأیید» = «تایید»),
  half-space removed and «می»/«نمی» and suffixes («ها»، «ای»...) joined, punctuation removed, Latin lower-cased,
  Persian digits -> ASCII, then the sample's own `equiv` spellings mapped to one form.
Numbers written as digits instead of words («۱۰» for «ده») DO count as changed words: the speaker did not ask for it.

Metrics per sample (all automatic; none is a human judgement):
  exact            canonical cleaned text == canonical expected text
  over_edits       raw words the expected text keeps but the cleanup changed or dropped (the worst error)
  added            words in the cleanup that are in neither the raw nor the expected text
  missed_fixes     broken words (`fixes`) left unfixed
  kept_lost        spoken (or formal) forms from `keep` that are gone, with what replaced them
  formal_drift     formal markers the cleanup added (را، است، می‌شود، ...) that the raw did not have
  zwnj             half-space words of the expected text found in the cleanup / total
  punct            the cleanup ends with a sentence mark; a question keeps «؟»; Latin «,» «?» in Persian
  selfcorr         self-correction applied: dropped part gone and kept part present
  must_keep        names, numbers and English that are missing
"""

import csv
import json
import re
import unicodedata
from collections import Counter
from difflib import SequenceMatcher
from pathlib import Path

HERE = Path(__file__).parent
ZWNJ = "‌"
PREFIX = {"می", "نمی"}
SUFFIX = {"ها", "های", "هایی", "هایم", "هایت", "هایش", "ای", "ام", "ات", "اش", "ایم", "اید", "اند", "تر", "ترین"}
PUNCT = re.compile(r"[\.\،,؛;:!\?؟«»\"“”'‘’\(\)\[\]…\-–—]")
DIACRITICS = re.compile(r"[ً-ْٰٕٔ]")
FA_DIGITS = str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789")
# Formal markers whose appearance in a spoken text means the register moved toward written/formal Persian.
FORMAL = {"را", "است", "یک", "اگر", "برای", "آن", "اما", "میشود", "میخواهم", "نمیدانم", "نمیتوانم", "میکند",
          "میگیرد", "بیایی", "برایم", "برایت", "برایتان", "کمی", "مادرم", "باشد", "بروند", "گفتند", "خیابان",
          "خانه", "میآیم", "نرود", "شدهام", "نخواندهام", "هستند", "میشوم", "بفرستید", "بیندازید", "بدهید", "کدام"}


def canon(text, equiv=()):
    t = unicodedata.normalize("NFC", text).replace("ي", "ی").replace("ك", "ک").replace("ـ", "")
    t = t.replace("أ", "ا").replace("إ", "ا").replace("ۀ", "ه").replace("ة", "ه")
    t = DIACRITICS.sub("", t).replace(ZWNJ, "").translate(FA_DIGITS)
    # a lone «ه» after ezafe-hamza removal is not a word; keep apostrophes inside Latin words
    t = re.sub(r"(?<=[A-Za-z])'(?=[A-Za-z])", "QAPOS", t)
    t = PUNCT.sub(" ", t).replace("QAPOS", "'").lower()
    toks = t.split()
    out = []
    i = 0
    while i < len(toks):
        tok = toks[i]
        if tok in PREFIX and i + 1 < len(toks):
            tok = tok + toks[i + 1]
            i += 1
        if out and tok in SUFFIX:
            out[-1] += tok
        else:
            out.append(tok)
        i += 1
    s = " ".join(out)
    for variant, target in equiv:
        v = canon_plain(variant)
        g = canon_plain(target)
        s = re.sub(rf"(?<!\S){re.escape(v)}(?!\S)", g, s)
    return s.split()


def canon_plain(text):
    return " ".join(canon(text))


def raw_status(src, dst):
    """For each token of src: True if kept unchanged in dst. Also return the replacement text per src token."""
    kept = [False] * len(src)
    repl = [""] * len(src)
    for tag, i1, i2, j1, j2 in SequenceMatcher(None, src, dst, autojunk=False).get_opcodes():
        for i in range(i1, i2):
            kept[i] = tag == "equal"
            if tag != "equal":
                repl[i] = " ".join(dst[j1:j2])
    return kept, repl


def contains(tokens, phrase):
    p = phrase
    n = len(p)
    return n > 0 and any(tokens[i:i + n] == p for i in range(len(tokens) - n + 1))


def surface_tokens(text):
    t = unicodedata.normalize("NFC", text).replace("ي", "ی").replace("ك", "ک")
    return PUNCT.sub(" ", t).split()


def score(sample, cleaned):
    eq = [tuple(x) for x in sample["equiv"]]
    R, E, C = canon(sample["raw"], eq), canon(sample["expected"], eq), canon(cleaned, eq)
    opt = {canon_plain(w) for w in sample["optional_drop"]}
    e_kept, _ = raw_status(R, E)
    c_kept, c_repl = raw_status(R, C)
    over = []
    for i, tok in enumerate(R):
        if e_kept[i] and not c_kept[i] and tok not in opt:
            over.append(f"{tok} → {c_repl[i] or '∅'}")
    added = sorted((Counter(C) - Counter(E) - Counter(R)).elements())
    missed = [f"{b}→{g}" for b, g in sample["fixes"] if not contains(C, canon(g, eq))]
    kept_lost = []
    for k in sample["keep"]:
        kc = canon(k, eq)
        if not contains(C, kc):
            # what replaced it: look it up in the raw-to-cleanup alignment
            idx = next((i for i in range(len(R)) if R[i:i + len(kc)] == kc), None)
            kept_lost.append(f"{k} → {(c_repl[idx] or '∅') if idx is not None else '?'}")
    drift = sorted((Counter(t for t in C if t in FORMAL) - Counter(t for t in R if t in FORMAL)).elements())
    zw_words = [w for w in surface_tokens(sample["expected"]) if ZWNJ in w]
    c_surface = surface_tokens(cleaned)
    zw_hit = sum(1 for w in zw_words if w in c_surface)
    stripped = cleaned.strip().rstrip("»\"”)")
    has_end = bool(stripped) and stripped[-1] in ".!؟?…"
    question_ok = (not sample["question"]) or ("؟" in cleaned or "?" in cleaned)
    latin_punct = len(re.findall(r"(?<=[؀-ۿ‌]) ?[,?;]", cleaned))
    sc = sample.get("selfcorr")
    selfcorr = None
    if sc:
        selfcorr = (not contains(C, canon(sc["drop"], eq))) and contains(C, canon(sc["keep"], eq))
    must = [m for m in sample["must_keep"] if not contains(C, canon(m, eq))]
    return {
        "exact": C == E,
        "over_edits": over,
        "added": added,
        "missed_fixes": missed,
        "kept_lost": kept_lost,
        "formal_drift": drift,
        "zwnj": [zw_hit, len(zw_words)],
        "ends_with_mark": has_end,
        "question_ok": question_ok,
        "latin_punct": latin_punct,
        "selfcorr": selfcorr,
        "must_keep_missing": must,
    }


def main():
    samples = {json.loads(l)["id"]: json.loads(l) for l in (HERE / "samples.jsonl").open(encoding="utf-8")}
    runs = {}
    for path in sorted((HERE / "results").glob("*.jsonl")):
        rows = {}
        for line in path.open(encoding="utf-8"):
            r = json.loads(line)
            if "output" in r:
                rows[r["id"]] = r
        runs[path.stem] = rows
    scores = {run: {sid: {**score(samples[sid], r["output"]), "output": r["output"], "seconds": r.get("seconds")}
                    for sid, r in rows.items()} for run, rows in runs.items()}
    (HERE / "scores.json").write_text(json.dumps(scores, ensure_ascii=False, indent=1), encoding="utf-8")

    lines = ["# Automatic scores (generated by score.py; do not edit by hand)", ""]
    n_fix = sum(len(s["fixes"]) for s in samples.values())
    n_sc = sum(1 for s in samples.values() if s["selfcorr"])
    n_keep = sum(len(s["keep"]) for s in samples.values())
    n_q = sum(1 for s in samples.values() if s["question"])
    lines += ["| Run | Answered | Same words as expected | Samples with a changed correct word | Changed correct words | Added words | Spoken/formal forms lost | Samples with formal drift | Broken words fixed | Self-corrections applied | Half-spaces | Ends with a mark | Questions keep «؟» | Latin , ? ; | Names/numbers lost | Median seconds |",
              "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for run, sc in scores.items():
        v = list(sc.values())
        secs = sorted(x["seconds"] for x in v if x["seconds"] is not None)
        med = secs[len(secs) // 2] if secs else "-"
        qs = [samples[k]["question"] for k in sc]
        n_fix = sum(len(samples[k]["fixes"]) for k in sc)
        n_sc = sum(1 for k in sc if samples[k]["selfcorr"])
        n_keep = sum(len(samples[k]["keep"]) for k in sc)
        lines.append("| " + " | ".join(str(x) for x in [
            run, f"{len(v)}/{len(samples)}",
            sum(x["exact"] for x in v),
            sum(bool(x["over_edits"]) for x in v),
            sum(len(x["over_edits"]) for x in v),
            sum(len(x["added"]) for x in v),
            f"{sum(len(x['kept_lost']) for x in v)}/{n_keep}",
            sum(bool(x["formal_drift"]) for x in v),
            f"{n_fix - sum(len(x['missed_fixes']) for x in v)}/{n_fix}",
            f"{sum(1 for x in v if x['selfcorr'])}/{n_sc}",
            f"{sum(x['zwnj'][0] for x in v)}/{sum(x['zwnj'][1] for x in v)}",
            f"{sum(x['ends_with_mark'] for x in v)}/{len(v)}",
            f"{sum(1 for k, x in sc.items() if samples[k]['question'] and x['question_ok'])}/{sum(qs)}",
            sum(x["latin_punct"] for x in v),
            sum(len(x["must_keep_missing"]) for x in v),
            med]) + " |")
    n_fix = sum(len(s["fixes"]) for s in samples.values())
    n_sc = sum(1 for s in samples.values() if s["selfcorr"])
    n_keep = sum(len(s["keep"]) for s in samples.values())
    lines += ["", f"Totals in the sample set: {len(samples)} samples, {n_fix} broken words, {n_sc} self-corrections, "
              f"{n_keep} spoken/formal forms to keep, {n_q} questions.", ""]
    for run, sc in scores.items():
        lines += [f"## {run}", "", "| Id | Changed correct words | Added | Forms lost | Formal drift | Missed fixes | Self-correction | Missing |", "|---|---|---|---|---|---|---|---|"]
        for sid, x in sc.items():
            if x["exact"]:
                continue
            lines.append(f"| {sid} | {'; '.join(x['over_edits'])} | {' '.join(x['added'])} | {'; '.join(x['kept_lost'])} | "
                         f"{' '.join(x['formal_drift'])} | {'; '.join(x['missed_fixes'])} | "
                         f"{'' if x['selfcorr'] is None else ('yes' if x['selfcorr'] else 'NO')} | {' '.join(x['must_keep_missing'])} |")
        lines.append("")
    (HERE / "summary.md").write_text("\n".join(lines), encoding="utf-8")

    # Human judging sheet: one row per sample and run, in a mixed order so runs are not judged side by side.
    rows = []
    for run, sc in scores.items():
        for sid, x in sc.items():
            rows.append({"sheet_id": "", "sample": sid, "run": run, "speaker": samples[sid]["speaker"],
                         "raw": samples[sid]["raw"], "cleaned": x["output"]})
    rows.sort(key=lambda r: (hash_key(r["sample"] + r["run"])))
    for i, r in enumerate(rows, 1):
        r["sheet_id"] = f"J{i:03d}"
    with (HERE / "judge_sheet.csv").open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["sheet_id", "speaker", "raw", "cleaned", "همان آدم، همان لحن؟ (بله/نه)", "معنا عوض شد؟ (بله/نه)", "یادداشت"])
        for r in rows:
            w.writerow([r["sheet_id"], r["speaker"], r["raw"], r["cleaned"], "", "", ""])
    with (HERE / "judge_key.csv").open("w", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        w.writerow(["sheet_id", "sample", "run"])
        for r in rows:
            w.writerow([r["sheet_id"], r["sample"], r["run"]])
    md = ["# برگهٔ داوری پاک‌نویس", "",
          "برای هر ردیف، متن خام (آنچه گوینده گفت) و متن پاک‌نویس را بخوانید و دو پرسش را جواب دهید:",
          "۱. «همان آدم، همان لحن؟» اگر گوینده این متن را ببیند، می‌گوید «این خودمم»؟ بله یا نه.",
          "۲. «معنا عوض شد؟» چیزی اضافه، حذف یا عوض شده که حرف گوینده را تغییر دهد؟ بله یا نه.",
          "در یادداشت، واژه‌ای را که اذیتتان کرد بنویسید. نام مدل عمداً نیامده است.", "",
          "| شناسه | گوینده | خام | پاک‌نویس | همان آدم، همان لحن؟ | معنا عوض شد؟ | یادداشت |", "|---|---|---|---|---|---|---|"]
    for r in rows:
        md.append(f"| {r['sheet_id']} | {r['speaker']} | {r['raw']} | {r['cleaned'].replace('|', '/').replace(chr(10), ' ')} |  |  |  |")
    (HERE / "judge_sheet.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    print((HERE / "summary.md").read_text(encoding="utf-8").split("\n## ")[0])


def hash_key(s):
    import hashlib
    return hashlib.sha256(s.encode()).hexdigest()


if __name__ == "__main__":
    main()

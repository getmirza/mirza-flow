#!/usr/bin/env python3
"""Finds the app's texts and prepares new words for them, sent without an app update (keyboard/REMOTE_CONFIG.md, 5).

    remote-words.py find "وای‌فای" [--tag v1.2.13]
        the texts that hold these words, each as it must be named (a changing part is {1}, {2}, ...)
    remote-words.py body --live settings.json --words words.json --out body.json [--tag v1.2.13 ...] [--drop "old text"]
        words.json is {"text now": "new text"}; the body is the live document's with these lines added, for sign-remote.py

A text is named by its words in the version that shows it, so give a --tag for every version that is out; without one the
working tree is read. A line that no given version has is refused: phones would never use it. So is a line for the words
of privacy and consent, unless --consent-approved: the person agreed to those words, and the owner must have seen them.
"""
import argparse
import io
import json
import os
import re
import subprocess
import sys
import tarfile

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SOURCES = ("dictation/src/main", "keyboard/src/main", "fullkeyboard/mirza/src/main")
CONSENT = ("MirzaPrivacy", "MirzaPrivacyPage", "MirzaWordReports", "TraceConsentText")
CONSENT_NOTES = ("STORED_NOTE", "SENT_NOTE", "CONTROL_NOTE")
# A promise about the person's data may stand on any page: such words ask for the owner's look too.
CONSENT_WORDS = re.compile(r"حریم|رضایت|موافق|مخالف|می‌پذیرید|شرایط|خصوصی|نگه داشته|نگه نمی|ذخیره|داخل گوشی|روی گوشی|از گوشی|فرستاده|privacy|private|consent|agree|accept|on the phone|on your phone|leaves|is kept|not kept|stored|is sent|not sent", re.I)
GUARD = "fullkeyboard/mirza/src/test/java/app/getmirza/keyboard/full/RemoteWordsCoverageTest.kt"
MARKER = re.compile(r"%\d\$[sd]")
HOLE = re.compile(r"\{(\d)\}")
MAX_TEXT, MAX_WORDS, MIN_OWN = 1500, 400, 4  # RemoteWords.kt
MAX_DOC_BYTES = 64 * 1024


def end_of(src, i):
    if src.startswith('"""', i):
        return src.index('"""', i + 3) + 3
    k = i + 1
    while src[k] != '"':
        if src[k] == "\\":
            k += 2
        elif src.startswith("${", k):
            k, depth = k + 2, 1
            while depth:
                if src[k] == '"':
                    k = end_of(src, k)
                    continue
                depth += {"{": 1, "}": -1}.get(src[k], 0)
                k += 1
        else:
            k += 1
    return k + 1


def parts_of(literal):
    """A string literal as [text, None for a changing part, ...], and the code inside its ${...}."""
    if literal.startswith('"""'):
        return [literal[3:-3]], []
    out, code, k, s = [""], [], 1, literal
    while k < len(s) - 1:
        if s[k] == "\\":
            if s[k + 1] == "u":
                out[-1] += chr(int(s[k + 2:k + 6], 16))
                k += 6
            else:
                out[-1] += {"n": "\n", "t": "\t", "r": "\r", "b": "\b"}.get(s[k + 1], s[k + 1])
                k += 2
        elif s.startswith("${", k):
            start, k, depth = k + 2, k + 2, 1
            while depth:
                if s[k] == '"':
                    k = end_of(s, k)
                    continue
                depth += {"{": 1, "}": -1}.get(s[k], 0)
                k += 1
            code.append(s[start:k - 1])
            out += [None, ""]
        elif (m := re.compile(r"\$[A-Za-z_]\w*").match(s, k)):
            out += [None, ""]
            k = m.end()
        else:
            out[-1] += s[k]
            k += 1
    return out, code


def texts(src, name, line0=1):
    """(text as it is named, place) of every string of a source; strings joined with + are one text."""
    i, last, parts, at, calls, inside = 0, -1, None, 0, [], ()

    def named(p):
        n, s = 0, ""
        for x in p:
            if x is None:
                n += 1
            s += "{%d}" % n if x is None else x
        return s

    while i < len(src):
        if src.startswith("//", i):
            i = src.find("\n", i)
            if i < 0:
                break
        elif src.startswith("/*", i):
            i = src.index("*/", i) + 2
        elif src[i] == "'":
            i = src.index("'", i + 3) + 1 if src[i + 1] == "\\" else i + 3
        elif src[i] == '"':
            to = end_of(src, i)
            p, code = parts_of(src[i:to])
            if parts is not None and re.fullmatch(r"\s*\+\s*", src[last:i]):
                parts[-1] += p[0]
                parts += p[1:]
            else:
                if parts is not None:
                    yield named(parts), at, inside, last
                parts, at, inside = p, i, tuple(calls)
            for c in code:
                for t, _, within, _ in texts(c, name):
                    yield t, i, within, -1
            i = last = to
        elif src[i] == "(":
            calls.append(re.search(r"\w*$", src[max(0, i - 60):i].rstrip()).group())
            i += 1
        elif src[i] == ")":
            if calls:
                calls.pop()
            i += 1
        else:
            i += 1
    if parts is not None:
        yield named(parts), at, inside, last


def shown_later():
    """The texts kept as data and shown with tr later: {file: names of the calls that hold them}, from the guard test."""
    src = open(os.path.join(ROOT, GUARD), encoding="utf-8").read()
    src = src[src.index("SHOWN_LATER = mapOf("):]
    return {k: v.split() for k, v in re.findall(r'"(\w+)" to "([^"]*)"', src[:src.index("\n        )")])}


def unusable(src, at, to, calls, holders):
    """Why the phone never sees this string as it stands here, or None."""
    if "tr" not in calls and not (calls and calls[-1] in holders or "*" in holders):
        return "does not go through tr"
    if to >= 0 and re.match(r"\s*[.+]", src[to:]) or re.search(r"\+\s*$", src[max(0, at - 40):at]):
        return "is changed or joined in the code before it is shown"
    return None


def all_texts(tag):
    files = []
    if tag:
        data = subprocess.run(["git", "-C", ROOT, "archive", tag, *SOURCES], check=True, capture_output=True).stdout
        with tarfile.open(fileobj=io.BytesIO(data)) as tar:
            files = [(m.name, tar.extractfile(m).read().decode()) for m in tar if m.name.endswith(".kt")]
    else:
        for root in SOURCES:
            for d, _, names in os.walk(os.path.join(ROOT, root)):
                files += [(os.path.join(d, n), open(os.path.join(d, n), encoding="utf-8").read()) for n in names if n.endswith(".kt")]
    out, holders = {}, shown_later()
    for path, src in files:
        name = os.path.basename(path)[:-3]
        for text, at, calls, to in texts(src, name):
            if any(c.isalpha() for c in HOLE.sub("", text)):
                line = src.count("\n", 0, at) + 1
                note = src[src.rfind("\n", 0, at) + 1:at]
                consent = name in CONSENT or any(n in note for n in CONSENT_NOTES) or bool(CONSENT_WORDS.search(text))
                keyed = re.search(r'\btr\(\s*"(\w+)",[^()]*$', src[max(0, at - 700):at])
                out.setdefault(text, []).append((name, line, consent, unusable(src, at, to, calls, holders.get(name, [])), keyed and keyed.group(1)))
    return out


def problem(was, now):
    """Why the phone would leave the line out (RemoteWords.good), or None."""
    if not isinstance(now, str) or not was.strip() or not now.strip():
        return "a text is empty"
    if was == now:
        return "nothing changes"
    if max(len(was), len(now)) > MAX_TEXT:
        return f"longer than {MAX_TEXT} letters"
    holes = [int(n) for n in HOLE.findall(was)]
    own = HOLE.split(was)[::2]
    if holes != list(range(1, len(holes) + 1)):
        return "the changing parts are {1}, {2}, ... in their order"
    if holes and (sum(c.isalpha() for p in own for c in p) < MIN_OWN or any(p == "" for p in own[1:-1])):
        return "too few words of its own to be recognised"
    if any(int(n) not in holes for n in HOLE.findall(now)):
        return "the new text asks for a part the old one does not have"
    if sorted(MARKER.findall(was)) != sorted(MARKER.findall(now)):
        return "marks like %1$s stay as they are: the code puts a link there"
    return None


def cmd_find(args):
    for text, places in sorted(all_texts(args.tag[0] if args.tag else None).items()):
        if args.what in text:
            print(json.dumps(text, ensure_ascii=False), "  ", ", ".join(f"{n}:{l}" + (f" ({why})" if why else "") for n, l, _, why, _ in places))


def cmd_body(args):
    outer = json.load(open(args.live, encoding="utf-8"))
    body = json.loads(outer["docs"][0]["signed"])["body"]
    if len(outer["docs"]) > 1:
        sys.exit("REFUSED: a rollout is on its way (more than one entry); end it first")
    new = json.load(open(args.words, encoding="utf-8")) if args.words else {}
    versions = {t or "the working tree": all_texts(t) for t in args.tag or [None]}
    bad = []
    for was, now in new.items():
        why = problem(was, now)
        places = {v: known[was] for v, known in versions.items() if was in known}
        if not why and not places:
            why = "no given version has this text (try: remote-words.py find)"
        if not why and all(p[3] for v in places.values() for p in v):
            why = "a phone never sees it in this form: it " + next(iter(places.values()))[0][3]
        if not why and (keys := {p[4] for v in places.values() for p in v} & set(body.get("texts", {}))):
            why = f"the live document already words it under texts.{keys.pop()}: change it there"
        if not why and HOLE.search(was):
            like = re.compile(".+".join(re.escape(x) for x in HOLE.split(was)[::2]), re.S)
            places["also matched"] = [p for known in versions.values() for t, v in known.items() if t != was and like.fullmatch(t) for p in v]
        if not why and any(p[2] for v in places.values() for p in v) and not args.consent_approved:
            why = "words of privacy or consent: the owner sees them first, then --consent-approved"
        print(("REFUSED " + why if why else "ok") + ": " + was + ("" if why else f"\n    -> {now}\n    in " + "; ".join(f"{v}: " + ", ".join(f"{n}:{l}" for n, l, *_ in p) for v, p in places.items() if p)))
        if why:
            bad.append(was)
    if bad:
        sys.exit(f"REFUSED: {len(bad)} of {len(new)} lines")
    words = {**body.get("words", {}), **new}
    for was in args.drop:
        if words.pop(was, None) is None:
            sys.exit(f"REFUSED: the live document has no line for: {was}")
    if len(words) > MAX_WORDS:
        sys.exit(f"REFUSED: {len(words)} lines; a phone takes {MAX_WORDS}")
    body["words"] = words
    text = json.dumps(body, ensure_ascii=False, indent=1) + "\n"
    if len(text.encode()) > MAX_DOC_BYTES * 3 // 4:
        sys.exit("REFUSED: the document would be too large; drop the lines of versions nobody has")
    with open(args.out, "w", encoding="utf-8") as f:
        f.write(text)
    print(f"{args.out}: {len(words)} lines of words. Next: sign-remote.py sign --doc settings --body {args.out} --out settings.new.json")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    f = sub.add_parser("find")
    f.add_argument("what")
    b = sub.add_parser("body")
    b.add_argument("--live", required=True, help="the signed settings.json now on the site")
    b.add_argument("--words", default="", help="a JSON file: {text now: new text}")
    b.add_argument("--drop", action="append", default=[], help="take a line of the live document back")
    b.add_argument("--out", required=True)
    b.add_argument("--consent-approved", action="store_true")
    for s in (f, b):
        s.add_argument("--tag", action="append", default=[], help="a version's git tag")
    args = p.parse_args()
    {"find": cmd_find, "body": cmd_body}[args.cmd](args)


if __name__ == "__main__":
    main()

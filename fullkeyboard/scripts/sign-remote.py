#!/usr/bin/env python3
"""Signs and checks the keyboard's remote documents (keyboard/REMOTE_CONFIG.md).

The file a phone reads:

    {"format": 2, "docs": [{"signed": "<JSON text>", "sig": "<base64>"}, ...]}

`signed` is a JSON text carried as a string; `sig` is an ECDSA P-256 / SHA-256 signature (DER, base64) over the exact
UTF-8 bytes of that string. Nothing is re-serialised before the check, on either side. The phone takes the first entry
of `docs` that is for it (app version, rollout share, language, plan, not expired); the rules here are the phone's
(MirzaRemoteDoc.kt), and MirzaRemoteDocTest reads a file this script signed.

    sign-remote.py keygen [--key FILE]
    sign-remote.py pub [--key FILE]
    sign-remote.py sign --doc settings --body body.json --out settings.json [--percent 10 --salt x --fallback old.json]
    sign-remote.py verify settings.json --doc settings [--install ID --code 160 --lang fa --plan free] [--min-days-left 30]

The private key is read from --key (default ~/.mirza/signing/remote-p256.pem) and never printed.
"""
import argparse
import base64
import hashlib
import json
import os
import re
import sys
import time
from datetime import datetime, timedelta, timezone

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec

FORMAT = 2
MAX_DOCS = 8
MAX_DOC_BYTES = 64 * 1024
MAX_SERIAL = 2**53
DOCS = ("settings", "packs", "kill")
LANGS = ("any", "fa", "en")
PLANS = ("any", "free", "paid")
VARIANT = re.compile(r"^[a-z0-9_]{1,16}$")
SHA = re.compile(r"^[0-9a-f]{64}$")
DEFAULT_KEY = os.path.expanduser("~/.mirza/signing/remote-p256.pem")


APP = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
FLAG_FILES = ("dictation/src/main/java/app/getmirza/qalam/RemoteFlags.kt",
              "fullkeyboard/mirza/src/main/java/app/getmirza/keyboard/full/MirzaPackPolicy.kt")


class Bad(Exception):
    pass


def known_keys():
    """(switch names, {number name: (least, most)}) of the app in this tree."""
    src = "\n".join(open(os.path.join(APP, f), encoding="utf-8").read() for f in FLAG_FILES)
    numbers = re.findall(r'Number\("(\w+)", ([\d_]+), ([\d_]+), ([\d_]+)\)', src)
    return set(re.findall(r'Switch\("(\w+)"', src)), {k: (int(a), int(b)) for k, _, a, b in numbers}


def load_private(path):
    with open(path, "rb") as f:
        return serialization.load_pem_private_key(f.read(), password=None)


def public_b64(public):
    der = public.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    return base64.b64encode(der).decode()


def load_public(b64):
    return serialization.load_der_public_key(base64.b64decode(b64))


def instant(text):
    if not isinstance(text, str) or not text.endswith("Z"):
        raise Bad("a time is ISO-8601 in UTC, like 2026-12-16T10:00:00Z")
    return datetime.strptime(text, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)


def whole(value, low, high, what):
    if isinstance(value, bool) or not isinstance(value, int) or not low <= value <= high:
        raise Bad(f"{what} is a whole number from {low} to {high}")
    return value


def bucket(install, salt):
    """0..99, the same for one install and one salt (MirzaRemoteDoc.bucket)."""
    return int.from_bytes(hashlib.sha256(f"{install}\n{salt}".encode()).digest()[:4], "big") % 100


def header(h, doc):
    """The header's rules; returns it with the defaults filled in."""
    if not isinstance(h, dict):
        raise Bad("the signed text is not an object")
    if h.get("doc") != doc:
        raise Bad(f"this is a '{h.get('doc')}' document, not '{doc}'")
    out = {"serial": whole(h.get("serial"), 1, MAX_SERIAL, "serial")}
    instant(h.get("issued_at"))
    out["expires"] = instant(h.get("expires_at"))
    app = h.get("app", {})
    if not isinstance(app, dict):
        raise Bad("app is an object")
    out["min_code"] = whole(app.get("min_code", 0), 0, 2**31 - 1, "app.min_code")
    out["max_code"] = 2**31 - 1 if app.get("max_code") is None else whole(app["max_code"], 0, 2**31 - 1, "app.max_code")
    rollout = h.get("rollout", {"percent": 100})
    if not isinstance(rollout, dict) or not isinstance(rollout.get("salt", ""), str):
        raise Bad("rollout is {percent, salt}")
    out["percent"] = whole(rollout.get("percent"), 0, 100, "rollout.percent")
    out["salt"] = rollout.get("salt", "")
    variants = h.get("variants", {})
    if not isinstance(variants, dict) or len(variants) > 8:
        raise Bad("variants is an object of at most 8 names")
    for name, weight in variants.items():
        if not VARIANT.match(name):
            raise Bad(f"variant name '{name}'")
        whole(weight, 0, 100, f"variants.{name}")
    if variants and sum(variants.values()) != 100:
        raise Bad("the variants' shares add up to 100")
    out["variants"] = variants
    when = h.get("when", {})
    if not isinstance(when, dict):
        raise Bad("when is an object")
    out["lang"] = when.get("lang", "any")
    out["plan"] = when.get("plan", "any")
    # A condition this app does not know is never met (an older app does not take a document meant for others).
    out["when_known"] = set(when) <= {"lang", "plan"} and out["lang"] in LANGS and out["plan"] in PLANS
    if not isinstance(h.get("body"), dict):
        raise Bad("body is an object")
    out["body"] = h["body"]
    return out


def variant(h, install):
    at = bucket(install, h["salt"] + "/variant")
    upto = 0
    for name in sorted(h["variants"]):
        upto += h["variants"][name]
        if at < upto:
            return name
    return ""


def check_body(doc, body):
    """The shape of a body, so a slip is found here and not on the phones. Key names and ranges are the app's."""
    def flags(where, at):
        for name in ("switches", "numbers", "texts", "words"):
            if not isinstance(where.get(name, {}), dict):
                raise Bad(f"{at}{name} is an object")
        for k, v in where.get("switches", {}).items():
            if not isinstance(v, bool):
                raise Bad(f"{at}switches.{k} is true or false")
        for k, v in where.get("numbers", {}).items():
            if isinstance(v, bool) or not isinstance(v, int):
                raise Bad(f"{at}numbers.{k} is a whole number")
        for k, v in where.get("texts", {}).items():
            if not isinstance(v, dict) or not all(isinstance(v.get(l), str) and 0 < len(v[l]) <= 300 for l in ("fa", "en")):
                raise Bad(f"{at}texts.{k} is {{fa, en}}, each 1 to 300 letters")
        # remote-words.py prepares these and looks each up in the sources.
        if not all(isinstance(v, str) and k.strip() and v.strip() and max(len(k), len(v)) <= 1500 for k, v in where.get("words", {}).items()):
            raise Bad(f"{at}words is {{text now: new text}}, each 1 to 1500 letters")

    if doc == "settings":
        if body.get("format") != 1:
            raise Bad("a settings body has format 1")
        flags(body, "")
        by = body.get("variants", {})
        if not isinstance(by, dict):
            raise Bad("variants is an object")
        for name, part in by.items():
            if not isinstance(part, dict):
                raise Bad(f"variants.{name} is an object")
            flags(part, f"variants.{name}.")
    elif doc == "kill":
        off = body.get("off")
        if not isinstance(off, list) or not all(isinstance(x, str) for x in off):
            raise Bad("a kill body is {\"off\": [names]}")
    elif doc == "packs":
        if body.get("format") != 1 or not isinstance(body.get("packs"), list):
            raise Bad("a packs body is {\"format\": 1, \"packs\": [...]}")
        for p in body["packs"]:
            ok = (isinstance(p, dict) and isinstance(p.get("name"), str) and isinstance(p.get("url"), str)
                  and isinstance(p.get("version"), int) and p["version"] >= 1
                  and isinstance(p.get("size_bytes"), int) and p["size_bytes"] >= 1
                  and isinstance(p.get("sha256"), str) and SHA.match(p["sha256"]))
            if not ok:
                raise Bad(f"a pack entry needs name, version, url, size_bytes and sha256: {p}")


def read_file(path, doc, publics):
    """The entries of a signed file, each checked: (signed text, sig, header)."""
    raw = open(path, "rb").read()
    if len(raw) > MAX_DOC_BYTES:
        raise Bad(f"{len(raw)} bytes: the phone reads at most {MAX_DOC_BYTES}")
    outer = json.loads(raw.decode("utf-8"))
    if not isinstance(outer, dict) or outer.get("format") != FORMAT or not isinstance(outer.get("docs"), list):
        raise Bad("not a signed file: {format: 2, docs: [...]}")
    if not 1 <= len(outer["docs"]) <= MAX_DOCS:
        raise Bad(f"1 to {MAX_DOCS} entries")
    out = []
    for d in outer["docs"]:
        if not isinstance(d, dict) or not isinstance(d.get("signed"), str) or not isinstance(d.get("sig"), str):
            raise Bad("an entry is {signed, sig}")
        sig = base64.b64decode(d["sig"], validate=True)
        data = d["signed"].encode("utf-8")
        for public in publics:
            try:
                public.verify(sig, data, ec.ECDSA(hashes.SHA256()))
                break
            except InvalidSignature:
                continue
        else:
            raise Bad("bad signature")
        h = header(json.loads(d["signed"]), doc)
        check_body(doc, h["body"])
        out.append((d["signed"], d["sig"], h))
    return out


def cmd_keygen(args):
    if os.path.exists(args.key):
        sys.exit(f"{args.key} exists; a key is never overwritten")
    os.makedirs(os.path.dirname(args.key), mode=0o700, exist_ok=True)
    key = ec.generate_private_key(ec.SECP256R1())
    pem = key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
    fd = os.open(args.key, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(pem)
    print(public_b64(key.public_key()))


def cmd_pub(args):
    print(public_b64(load_private(args.key).public_key()))


def check_known(doc, body):
    """Signing only: a phone passes over a name it does not know and a number out of its range, without a word."""
    switches, numbers = known_keys()
    if doc == "kill":
        off = [n for n in body["off"] if n not in switches]
        if off:
            raise Bad(f"no switch of the app is called {off}")
    for part in [body, *body.get("variants", {}).values()] if doc == "settings" else []:
        for k in part.get("switches", {}):
            if k not in switches:
                raise Bad(f"no switch of the app is called {k}")
        for k, v in part.get("numbers", {}).items():
            if k not in numbers:
                raise Bad(f"no number of the app is called {k}")
            whole(v, *numbers[k], f"numbers.{k}")


def cmd_sign(args):
    key = load_private(args.key)
    body = json.load(open(args.body, encoding="utf-8"))
    now = datetime.now(timezone.utc).replace(microsecond=0)
    h = {
        "doc": args.doc,
        # The time is the serial: a later document always wins, also a way back to an older content.
        "serial": args.serial or int(time.time()),
        "issued_at": now.strftime("%Y-%m-%dT%H:%M:%SZ"),
        "expires_at": (now + timedelta(days=args.days)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "app": {"min_code": args.min_code, "max_code": args.max_code},
        "rollout": {"percent": args.percent, "salt": args.salt},
    }
    if args.variants:
        h["variants"] = {n: int(w) for n, w in (part.split("=") for part in args.variants.split(","))}
    if args.lang != "any" or args.plan != "any":
        h["when"] = {"lang": args.lang, "plan": args.plan}
    h["body"] = body
    header(h, args.doc)
    check_body(args.doc, body)
    check_known(args.doc, body)
    signed = json.dumps(h, ensure_ascii=False, separators=(",", ":"))
    sig = base64.b64encode(key.sign(signed.encode("utf-8"), ec.ECDSA(hashes.SHA256()))).decode()
    docs = [{"signed": signed, "sig": sig}]
    if args.fallback:
        # The entries of the file now on the site stay as they are, after the new one: phones outside the new
        # entry's share keep reading them.
        docs += [{"signed": s, "sig": g} for s, g, _ in read_file(args.fallback, args.doc, [key.public_key()])]
    out = json.dumps({"format": FORMAT, "docs": docs}, ensure_ascii=False, indent=1) + "\n"
    if len(out.encode("utf-8")) > MAX_DOC_BYTES:
        raise Bad(f"the file is over {MAX_DOC_BYTES} bytes")
    tmp = args.out + ".new"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(out)
    read_file(tmp, args.doc, [key.public_key()])
    os.replace(tmp, args.out)
    print(f"{args.out}: {args.doc} serial {h['serial']}, {args.percent}% of installs, until {h['expires_at']}, {len(docs)} entr{'y' if len(docs) == 1 else 'ies'}")


def cmd_verify(args):
    publics = [load_public(p) for p in args.pub] or [load_private(args.key).public_key()]
    entries = read_file(args.file, args.doc, publics)
    now = datetime.now(timezone.utc)
    taken = None
    for i, (_, _, h) in enumerate(entries):
        why = None
        if h["expires"] <= now:
            why = "expired"
        elif not h["min_code"] <= args.code <= h["max_code"]:
            why = "app"
        elif not h["when_known"] or h["lang"] not in ("any", args.lang) or h["plan"] not in ("any", args.plan):
            why = "when"
        elif args.install is not None and bucket(args.install, h["salt"]) >= h["percent"]:
            why = "rollout"
        elif h["serial"] < args.have:
            why = "stale"
        note = why or ("taken" if taken is None else "after the taken one")
        if why is None and taken is None:
            taken = i
        print(f"entry {i}: serial {h['serial']}, {h['percent']}% salt '{h['salt']}', app {h['min_code']}..{h['max_code']}, "
              f"lang {h['lang']}, plan {h['plan']}, until {h['expires']:%Y-%m-%dT%H:%M:%SZ}: {note}")
    if args.install is not None:
        print(f"install '{args.install}': " + ("no entry is for it" if taken is None else
              f"entry {taken}, bucket {bucket(args.install, entries[taken][2]['salt'])}, variant '{variant(entries[taken][2], args.install)}'"))
    soon = [h["expires"] for _, _, h in entries if h["expires"] <= now + timedelta(days=args.min_days_left)]
    if soon:
        raise Bad(f"an entry expires at {min(soon):%Y-%m-%dT%H:%M:%SZ}: sign the document again")
    print("OK: every signature and header is good")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    for name in ("keygen", "pub"):
        sub.add_parser(name).add_argument("--key", default=DEFAULT_KEY)
    s = sub.add_parser("sign")
    s.add_argument("--doc", required=True, choices=DOCS)
    s.add_argument("--body", required=True, help="the body, a JSON file")
    s.add_argument("--out", required=True)
    s.add_argument("--key", default=DEFAULT_KEY)
    s.add_argument("--serial", type=int, default=0, help="default: the time now, in seconds")
    s.add_argument("--days", type=int, default=180,
                   help="phones that do not have the document yet refuse it after this many days: sign it again before")
    s.add_argument("--min-code", type=int, default=0)
    s.add_argument("--max-code", type=int, default=None)
    s.add_argument("--percent", type=int, default=100)
    s.add_argument("--salt", default="", help="keep one salt through the steps of one rollout")
    s.add_argument("--variants", default="", help="like a=50,b=50")
    s.add_argument("--lang", default="any", choices=LANGS)
    s.add_argument("--plan", default="any", choices=PLANS)
    s.add_argument("--fallback", default="", help="a signed file whose entries follow the new one")
    v = sub.add_parser("verify")
    v.add_argument("file")
    v.add_argument("--doc", required=True, choices=DOCS)
    v.add_argument("--key", default=DEFAULT_KEY)
    v.add_argument("--pub", action="append", default=[], help="a public key (base64), instead of --key")
    v.add_argument("--install", default=None, help="an install id: says which entry and variant it gets")
    v.add_argument("--code", type=int, default=2**31 - 1)
    v.add_argument("--lang", default="fa", choices=("fa", "en"))
    v.add_argument("--plan", default="free", choices=("free", "paid"))
    v.add_argument("--have", type=int, default=0, help="the serial the phone has")
    v.add_argument("--min-days-left", type=int, default=0, help="fail when an entry expires within this many days")
    args = p.parse_args()
    try:
        {"keygen": cmd_keygen, "pub": cmd_pub, "sign": cmd_sign, "verify": cmd_verify}[args.cmd](args)
    except (Bad, ValueError, KeyError, OSError) as e:
        sys.exit(f"REFUSED: {e}")


if __name__ == "__main__":
    main()

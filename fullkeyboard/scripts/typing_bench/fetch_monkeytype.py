"""Fetches the monkeytype word lists the typing bench uses as its "monkeytype" sets (keyboard/TYPING_BENCH.md).

Source: https://github.com/monkeytypegame/monkeytype, frontend/static/languages/*.json, at a pinned commit, licence
GPL-3.0. The lists are fetched into mirza/build/typing-bench/monkeytype/ (one word per line) for the bench only.
They are NOT committed to the repository and NOT in the app: redistributing them is not needed for the bench and
their licence differs from the keyboard's (Apache 2.0). Each file's SHA-256 is checked against the pinned value.

Usage (stdlib only): python3 -I fetch_monkeytype.py
"""
import hashlib
import json
import os
import sys
import urllib.request

COMMIT = "63ea5370b7bb155633fd22f26975887afa4165c7"  # master at 2026-11-25
URL = "https://raw.githubusercontent.com/monkeytypegame/monkeytype/" + COMMIT + "/frontend/static/languages/{}.json"
FILES = {
    "english": "9eff3c4563d4409f4c18d6bd35963654570c72d688b4e01453eac916d614be1e",
    "english_1k": "43508d6d63920e87d97762ef775b7419e36f7f3496351be3ea76f8421e52757d",
    "persian": "e670df32e066a0b7bc7fdf07d0fddabd08a49fbf7948702f495e88d2185ff5be",
    "persian_1k": "7b30ebbbd4d1d6b2aba937462fcef0ab3d5c35d1ea9f4e0a8a6f44fd7f183dd9",
}
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "mirza", "build", "typing-bench", "monkeytype")


def main():
    os.makedirs(OUT, exist_ok=True)
    for name, digest in FILES.items():
        raw = urllib.request.urlopen(URL.format(name), timeout=60).read()
        got = hashlib.sha256(raw).hexdigest()
        if got != digest:
            sys.exit(f"{name}.json: sha256 {got} does not match the pinned {digest}")
        words = json.loads(raw.decode("utf-8"))["words"]
        with open(os.path.join(OUT, name + ".txt"), "w", encoding="utf-8") as f:
            f.write("\n".join(words) + "\n")
        print(f"{name}: {len(words)} words", file=sys.stderr)


if __name__ == "__main__":
    main()

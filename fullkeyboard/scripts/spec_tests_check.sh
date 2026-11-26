#!/usr/bin/env bash
# Feature guard check (plan rule 4a, work package G1): keyboard/SPEC_TESTS.md must name a real test for every built or
# partly built spec row, every test it names must exist, and every row of keyboard/FULL_KEYBOARD_SPEC.md must be in it.
# Usage: fullkeyboard/scripts/spec_tests_check.sh [repo root]   (default: the repository that holds this script)
# Exit 0 = all good; exit 1 = a problem, each printed on its own line.
set -euo pipefail
ROOT="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
exec python3 -I - "$ROOT" <<'PY'
import os, re, sys

root = sys.argv[1]
spec_path = os.path.join(root, "keyboard/FULL_KEYBOARD_SPEC.md")
map_path = os.path.join(root, "keyboard/SPEC_TESTS.md")
test_roots = ["fullkeyboard/mirza/src/test", "dictation/src/test", "keyboard/src/test"]
STATUSES = {"built", "partly", "not built"}
ID = r"[پظرعکسصبهامن][۰-۹]+(?:الف|ب|ج)?"

problems = []
spec_ids = []
for line in open(spec_path, encoding="utf-8"):
    m = re.match(r"^\|\s*(" + ID + r")\s*\|", line)
    if m and m.group(1) not in spec_ids:
        spec_ids.append(m.group(1))
if not spec_ids:
    problems.append(f"{spec_path}: no spec rows found (the table format changed?)")

rows = {}
named = []  # (where, test name)
section = None
for n, line in enumerate(open(map_path, encoding="utf-8"), 1):
    if line.startswith("#"):
        section = line.strip("# \n").lower()
    m = re.match(r"^\|\s*(" + ID + r")\s*\|([^|]*)\|([^|]*)\|", line)
    if m:
        rid, status, tests = m.group(1), m.group(2).strip(), m.group(3)
        if rid in rows:
            problems.append(f"SPEC_TESTS.md:{n}: row {rid} listed twice")
        if status not in STATUSES:
            problems.append(f"SPEC_TESTS.md:{n}: row {rid} has status «{status}»; use one of: {', '.join(sorted(STATUSES))}")
        names = re.findall(r"`([^`]+)`", tests)
        rows[rid] = (status, names, n)
        named += [(f"SPEC_TESTS.md:{n} ({rid})", t) for t in names]
    elif section == "broken today":
        named += [(f"SPEC_TESTS.md:{n} (broken today)", t) for t in re.findall(r"^\s*[-*]\s*`([^`]+)`", line)]

for rid in spec_ids:
    if rid not in rows:
        problems.append(f"SPEC_TESTS.md: spec row {rid} is missing")
for rid, (status, names, n) in rows.items():
    if rid not in spec_ids:
        problems.append(f"SPEC_TESTS.md:{n}: row {rid} is not in FULL_KEYBOARD_SPEC.md")
    if status in ("built", "partly") and not names:
        problems.append(f"SPEC_TESTS.md:{n}: row {rid} is {status} but names no test")

# Test sources: simple class name -> file text (Kotlin and Java).
sources = {}
for tr in test_roots:
    for d, _, files in os.walk(os.path.join(root, tr)):
        for f in files:
            if f.endswith((".kt", ".java")):
                sources.setdefault(f.rsplit(".", 1)[0], []).append(open(os.path.join(d, f), encoding="utf-8").read())

def is_test(text, method):
    lines = text.splitlines()
    pat = re.compile(r"\b(?:fun\s+(?:`" + re.escape(method) + r"`|" + re.escape(method) + r"\b)|void\s+" + re.escape(method) + r"\s*\()")
    for i, l in enumerate(lines):
        if pat.search(l) and any("@Test" in x for x in lines[max(0, i - 3): i + 1]):
            return True
    return False

for where, name in named:
    if "." not in name:
        problems.append(f"{where}: «{name}» is not Class.method")
        continue
    cls, method = name.split(".", 1)
    texts = sources.get(cls)
    if not texts:
        problems.append(f"{where}: test class {cls} not found under {', '.join(test_roots)}")
    elif not any(is_test(t, method) for t in texts):
        problems.append(f"{where}: test {cls}.{method} not found")

for p in problems:
    print(p)
built = sum(1 for s, _, _ in rows.values() if s == "built")
partly = sum(1 for s, _, _ in rows.values() if s == "partly")
print(f"spec_tests_check: {len(spec_ids)} spec rows, {len(rows)} mapped ({built} built, {partly} partly, {len(rows) - built - partly} not built), {len(named)} test names; {len(problems)} problem(s)")
sys.exit(1 if problems else 0)
PY

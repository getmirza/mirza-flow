#!/usr/bin/env python3
"""
Put a public release's notes on the site as a blog post (owner, 27 Nov: every release has a page on the site).

Reads the top section of CHANGELOG.md (the same notes the app's update dialog shows) and publishes
https://getmirza.ir/blog/posts/mirza-qalam-<version> through the blog's automation route. Publishing the same
version again updates that post. Run on uln (the token is read from the mirza-blog container, never printed).

usage: scripts/site-release-post.py <CHANGELOG.md> [--dry-run]
"""
import json
import re
import subprocess
import sys
import urllib.request

SITE = "https://getmirza.ir"
DOWNLOAD = SITE + "/app/mirza-qalam.apk"
FA_DIGITS = str.maketrans("0123456789", "۰۱۲۳۴۵۶۷۸۹")


def top_section(changelog: str) -> tuple[str, list[tuple[str, str]]]:
    """The newest version and its notes as (bold label, rest), without the build-file line."""
    sections = re.split(r"^## ", changelog, flags=re.M)[1:]
    if not sections:
        raise SystemExit("no version section in the changelog")
    head, *lines = sections[0].splitlines()
    match = re.search(r"\(v([0-9][0-9.]*)\)", head)
    if not match:
        raise SystemExit(f"no (vX.Y.Z) in {head!r}")
    notes = []
    for line in lines:
        if not line.startswith("- ") or "فایل بیلد" in line:
            continue
        text = line[2:].replace("`", "")
        bold = re.match(r"\*\*(.+?)\*\*\s*(.*)", text)
        notes.append((bold.group(1) + " ", bold.group(2)) if bold else ("", text))
    if not notes:
        raise SystemExit("the top section has no notes")
    return match.group(1), notes


def span(text: str, marks: list[str] | None = None) -> dict:
    return {"_type": "span", "text": text, **({"marks": marks} if marks else {})}


def payload(version: str, notes: list[tuple[str, str]]) -> dict:
    fa = version.translate(FA_DIGITS)
    items = [
        {"_type": "block", "style": "normal", "listItem": "bullet", "level": 1,
         "children": ([span(label, ["strong"])] if label else []) + [span(rest or label)]}
        for label, rest in notes
    ]
    first = notes[0][0].rstrip(" :：") or notes[0][1][:60]
    return {
        "title": f"میرزا قلم {fa}: {first}"[:180],
        "excerpt": (f"تغییرهای نسخهٔ {fa} میرزا قلم: " + "؛ ".join(n[0].rstrip(" :") or n[1][:40] for n in notes))[:500],
        "slug": "mirza-qalam-" + version.replace(".", "-"),
        "content": [
            {"_type": "block", "style": "normal", "children": [span(
                f"نسخهٔ {fa} میرزا قلم منتشر شد. اگر برنامه را دارید، خودش به‌روزرسانی را پیشنهاد می‌دهد؛ «نصب» را بزنید. "
                "پرونده‌ها و متن‌هایتان سر جایشان می‌مانند.")]},
            {"_type": "block", "style": "h2", "children": [span(f"تازه در {fa}")]},
            *items,
            {"_type": "block", "style": "normal", "markDefs": [{"_key": "dl", "_type": "link", "href": DOWNLOAD}],
             "children": [span("دریافت میرزا قلم برای اندروید", ["dl"])]},
        ],
    }


def main() -> None:
    args = [a for a in sys.argv[1:] if a != "--dry-run"]
    if len(args) != 1:
        raise SystemExit(__doc__)
    version, notes = top_section(open(args[0], encoding="utf-8").read())
    body = json.dumps(payload(version, notes), ensure_ascii=False).encode()
    if "--dry-run" in sys.argv:
        print(body.decode())
        return
    token = subprocess.run(["docker", "exec", "mirza-blog", "printenv", "BLOG_AUTOMATION_TOKEN"],
                           capture_output=True, text=True, check=True).stdout.strip()
    request = urllib.request.Request(SITE + "/blog/api/automation/publish", data=body, method="POST", headers={
        "authorization": f"Bearer {token}", "content-type": "application/json"})
    with urllib.request.urlopen(request, timeout=60) as response:
        print("site page:", SITE + json.loads(response.read())["url"])


if __name__ == "__main__":
    main()

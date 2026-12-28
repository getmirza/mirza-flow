#!/usr/bin/env python3
"""Summary of a Mirza keyboard diagnostic report («ارسال گزارش مشکل», kind kb_diag, schema 1).

Usage: kb_diag_summary.py REPORT.json [--json]

Prints:
  1. the share of off-centre touches (the finger's down point more than OFF_CENTRE of the key's size from its centre),
     overall and per key class, and the mean offset (a steady lean to one side);
  2. touches where the key under the finger is not the key entered, grouped by touched -> entered;
  3. the events before each stuck popup (open and not closed within STUCK_MS while the person went on, or opened over
     another) and before each failed hide (the hide button asked the system to hide and the window did not hide within
     HIDE_MS; or the press was taken by a popup or dialog instead).
Format: keyboard/QUALITY_TELEMETRY.md, «kind = kb_diag». Standard library only.
"""

import json
import sys

OFF_CENTRE = 0.3
STUCK_MS = 3000
HIDE_MS = 1000
BEFORE = 12

FUNCTION_NAMES = {
    32: "space", 10: "enter", 9: "tab", -1: "shift", -2: "symbols", -3: "cancel", -4: "voice", -5: "delete",
    -7: "delete_word", -10: "quick_text", -14: "shift_lock", -94: "mode_change", -98: "alphabet_popup",
    -99: "alphabet", -100: "settings", -102: "quick_text_popup",
}


def key_name(cls, code):
    if cls == "function":
        return FUNCTION_NAMES.get(code, f"function({code})")
    return cls


def describe(e):
    rest = " ".join(f"{k}={v}" for k, v in e.items() if k not in ("t", "e"))
    return f"{e['t']:>9} ms  {e['e']:<13} {rest}"


def summarise(report):
    if report.get("kind") != "kb_diag" or report.get("schema") != 1:
        raise ValueError("not a kb_diag schema 1 report")
    events = report["events"]
    keys = [e for e in events if e["e"] == "key"]

    def is_off(k):
        return max(abs(k["fx"]), abs(k["fy"])) > OFF_CENTRE

    off = [k for k in keys if is_off(k)]
    by_class = {}
    for k in keys:
        c = by_class.setdefault(k["tc"], [0, 0])
        c[0] += 1
        c[1] += is_off(k)
    n = len(keys) or 1
    offsets = {
        "touches": len(keys),
        "off_centre": len(off),
        "off_centre_share": round(len(off) / n, 3),
        "by_class": {c: {"touches": v[0], "off_centre": v[1], "share": round(v[1] / v[0], 3)} for c, v in by_class.items()},
        "mean_fx": round(sum(k["fx"] for k in keys) / n, 3),
        "mean_fy": round(sum(k["fy"] for k in keys) / n, 3),
    }

    mismatch = {}
    for k in keys:
        if k["diff"]:
            label = f"{key_name(k['tc'], k.get('tk'))} -> {key_name(k['ec'], k.get('ek'))}"
            m = mismatch.setdefault(label, {"count": 0, "fx": [], "fy": []})
            m["count"] += 1
            m["fx"].append(k["fx"])
            m["fy"].append(k["fy"])
    mismatches = {
        "count": sum(m["count"] for m in mismatch.values()),
        "share": round(sum(m["count"] for m in mismatch.values()) / n, 3),
        "pairs": sorted(
            ({"pair": p, "count": m["count"], "mean_fx": round(sum(m["fx"]) / m["count"], 2),
              "mean_fy": round(sum(m["fy"]) / m["count"], 2)} for p, m in mismatch.items()),
            key=lambda x: -x["count"]),
    }

    def before(i):
        return [describe(e) for e in events[max(0, i - BEFORE):i + 1]]

    stuck = []
    for i, e in enumerate(events):
        if e["e"] != "popup_open":
            continue
        reason = None
        if e["open"] > 1:
            reason = "opened while another popup was open"
        else:
            closed = next((x for x in events[i + 1:] if x["e"] == "popup_close"), None)
            later = [x for x in events[i + 1:] if x["e"] in ("key", "hide", "window") and x["t"] - e["t"] > STUCK_MS]
            if closed is None and later:
                reason = "never closed while the keyboard was used"
            elif closed is not None and closed["t"] - e["t"] > STUCK_MS and any(x["t"] < closed["t"] for x in later):
                reason = f"closed after {closed['t'] - e['t']} ms"
        if reason:
            stuck.append({"at": e["t"], "reason": reason, "before": before(i)})
    for i, e in enumerate(events):
        if e["e"] == "window" and not e["shown"] and e.get("popups", 0) > 0:
            stuck.append({"at": e["t"], "reason": "window hidden with a popup still counted open", "before": before(i)})

    hides = []
    for i, e in enumerate(events):
        if e["e"] != "hide":
            continue
        if e["result"] == "hide_requested":
            hidden = any(x["e"] == "window" and not x["shown"] and 0 <= x["t"] - e["t"] <= HIDE_MS for x in events[i + 1:])
            if not hidden:
                hides.append({"at": e["t"], "reason": f"hide asked, window not hidden within {HIDE_MS} ms", "before": before(i)})
        elif e["result"] == "closed_other":
            hides.append({"at": e["t"], "reason": "press taken by a popup or dialog", "before": before(i)})

    return {
        "id": report.get("id"),
        "app_version": report.get("app_version"),
        "events": len(events),
        "offsets": offsets,
        "mismatches": mismatches,
        "stuck_popups": stuck,
        "failed_hides": hides,
    }


def print_text(s):
    o = s["offsets"]
    print(f"report {s['id']}  app {s['app_version']}  events {s['events']}")
    print(f"\n1. off-centre touches (> {OFF_CENTRE} of the key from its centre): "
          f"{o['off_centre']}/{o['touches']} = {o['off_centre_share']:.1%}; mean offset fx={o['mean_fx']} fy={o['mean_fy']}")
    for c, v in sorted(o["by_class"].items()):
        print(f"   {c:<9} {v['off_centre']}/{v['touches']} = {v['share']:.1%}")
    m = s["mismatches"]
    print(f"\n2. key touched != key entered: {m['count']} = {m['share']:.1%}")
    for p in m["pairs"]:
        print(f"   {p['pair']:<28} {p['count']:>4}  mean fx={p['mean_fx']} fy={p['mean_fy']}")
    for title, items in (("3. stuck popups", s["stuck_popups"]), ("4. failed hides", s["failed_hides"])):
        print(f"\n{title}: {len(items)}")
        for it in items:
            print(f"   at {it['at']} ms: {it['reason']}")
            for line in it["before"]:
                print(f"      {line}")


def main(argv):
    args = [a for a in argv[1:] if not a.startswith("--")]
    if len(args) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    with (sys.stdin if args[0] == "-" else open(args[0], encoding="utf-8")) as f:
        summary = summarise(json.load(f))
    if "--json" in argv:
        print(json.dumps(summary, ensure_ascii=False))
    else:
        print_text(summary)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))

"""Run today's server cleanup prompt on samples.jsonl through the Omniroute gateway on uln.

This does what ai-toolkit does for POST /dictation/cleanup, minus the database, billing and user vocabulary:
  - same prompt file (a copy in prompts/, taken from ai-toolkit origin/main; see README in the report),
  - same rendering (PromptEngine wraps the system text in <system>...</system>; user = the `prompt` template),
  - same temperature and max_tokens,
  - one model only (no fallback chain), named on the command line, so we know which model answered.
It never calls the production API, so no user is billed and nothing is stored on the server.

The gateway key is read from the ai-toolkit .env on uln at run time and is never printed or written.

Usage:  uv run --with jinja2 --with pyyaml --with requests run_cleanup.py <prompt: cleanup|cleanup_accuracy> <model>
Output: results/<prompt>__<model with / replaced>.jsonl  (one line per sample; re-running skips finished ids)
"""

import json
import sys
import time
from pathlib import Path

import requests
import yaml
from jinja2 import Template

HERE = Path(__file__).parent
URL = "https://omni.uln.me/v1/chat/completions"
ENV = Path("/home/mahdi/Projects/mirza/ai-toolkit/.env")


def key():
    for line in ENV.read_text(encoding="utf-8").splitlines():
        if line.startswith("OPENAI_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    raise SystemExit("OPENAI_API_KEY not found in the ai-toolkit .env")


def render(cfg, text):
    ctx = {"content": text, "terms": "", "language": "Persian"}
    system = "<system>\n" + Template(cfg["system"]).render(ctx).strip() + "\n</system>"
    return system, Template(cfg["prompt"]).render(ctx)


def main():
    prompt_name, model = sys.argv[1], sys.argv[2]
    cfg = yaml.safe_load((HERE / "prompts" / f"{prompt_name}.yaml").read_text(encoding="utf-8"))
    out = HERE / "results" / f"{prompt_name}__{model.replace('/', '_')}.jsonl"
    out.parent.mkdir(exist_ok=True)
    done = set()
    if out.exists():
        done = {json.loads(line)["id"] for line in out.open(encoding="utf-8") if '"output"' in line}
    samples = [json.loads(line) for line in (HERE / "samples.jsonl").open(encoding="utf-8")]
    api_key = key()
    for s in samples:
        if s["id"] in done:
            continue
        system, user = render(cfg, s["raw"])
        body = {"model": model, "stream": False, "temperature": cfg.get("temperature", 0.2),
                "max_tokens": cfg.get("max_tokens"),
                "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}]}
        row = {"id": s["id"], "prompt": prompt_name, "model": model}
        for attempt in range(1, 4):
            started = time.monotonic()
            try:
                r = requests.post(URL, json=body, timeout=120, headers={"Authorization": f"Bearer {api_key}"})
                row.update(http=r.status_code, seconds=round(time.monotonic() - started, 2), attempt=attempt)
                if r.ok:
                    d = r.json()
                    content = (d["choices"][0]["message"].get("content") or "").strip()
                    if content:
                        row.update(output=content, served_model=d.get("model"))
                        break
                    row["error"] = "empty answer"
                else:
                    row["error"] = r.text[:200]
            except Exception as e:  # network or JSON problem: record and retry
                row.update(error=f"{type(e).__name__}: {e}"[:200], seconds=round(time.monotonic() - started, 2))
            time.sleep(3 * attempt)
        with out.open("a", encoding="utf-8") as f:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
        print(s["id"], row.get("http"), row.get("seconds"), "OK" if "output" in row else row.get("error"), flush=True)


if __name__ == "__main__":
    main()

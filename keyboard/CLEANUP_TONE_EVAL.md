# Does today's dictation cleanup keep the speaker's tone? (WP V1, spec ص۳, 24 Nov 2026)

Status: automatic measurement done; human judgement not done yet (sheet ready).
Labels: **Fact** = read in code or config. **Observed** = seen in this run's output. **Guess** = our reading, not proven.

## 1. Answer

**The default cleanup («سریع», prompt `cleanup`) mostly keeps the tone. The «دقیق» cleanup (prompt `cleanup_accuracy`) does not: it rewrites spoken Persian into formal Persian and sometimes changes the meaning.**

| Run (36 synthetic dictations each) | Same words as the expected tidy text | Dictations with a correct word changed | Spoken/formal forms lost (of 127) | Broken words fixed (of 10) | Self-corrections applied (of 5) | Names or numbers lost |
|---|---|---|---|---|---|---|
| `cleanup` on `codex/gpt-6-luna` | 31 | 4 | 2 | 10 | 4 | 0 |
| `cleanup` on `agy/gemini-3.8-flash-tiered` | 30 | 6 | 4 | 10 | 5 | 0 |
| `cleanup_accuracy` («دقیق») on `codex/gpt-6-luna` | 1 | 35 | 85 | 9 | 1 | 7 |

- Spec ص۳ target: «هیچ واژهٔ محاوره‌ای رسمی نشود». Default prompt: 2 to 4 small losses in 127 forms, none of them a full formal rewrite. «دقیق»: 85 of 127 lost; formal markers (را، است، می‌شود…) added in 27 of 36 dictations. **Observed.**
- The human target (≥ 9 of 10 «همان آدم، همان لحن») is not measured yet. **Guess:** the default prompt will pass it and «دقیق» will fail it clearly.
- The production speed chain's first model (Groq `gpt-oss-120b`) was **not** run (section 6).

## 2. How cleanup is called today (Fact)

Keyboard (`mirza-flow`):
- `dictation/.../MirzaApi.kt` `cleanup(text, transcribeTaskUid, mode = "speed")` → `POST {apiBase}/dictation/cleanup` with JSON `{text, mode, transcribe_task_uid?}` and the user's bearer token. Answer: `{uid, text, raw_text}`.
- The full keyboard's AI «مرتب کن» button (`MirzaFullKeyboardService.kt` `AiAction.TIDY`) calls `api.cleanup(text, null)`: always `speed`.
- Voice dictation (`FlowKeyboardService`, `FieldDictation`, `FlowBubbleService`, `DictationRecovery`) sends `prefs.cleanupMode`. Default `speed`. The user can pick «خاموش / سریع / دقیق» in `KeyboardSettingsCard.kt` («مرتب‌سازی متن — نگارش و جمله‌بندی پس از دیکته»). «دقیق» sends `accuracy`.

Server (`ai-toolkit`):
- `app/apps/dictation/routes.py` `POST /dictation/cleanup` → `services.cleanup_dictation`: strips a trailing `end`/`<end>` token, adds the user's personal vocabulary (`terms`), sets `language=Persian`, creates a billed `PrompticTask` (402 `insufficient_quota` when credit is out) and runs it synchronously.
- Prompt `cleanup` for `speed`, `cleanup_accuracy` for `accuracy`: `app/apps/language/promptic/prompts/`. Copies of the versions used here (ai-toolkit `origin/main` at `a4576df`): `cleanup-tone-eval/prompts/`.
  - `cleanup`: "silent dictation keyboard… smallest edits… The speaker's register… Never convert"; temperature 0.1; max 1000 tokens.
  - `cleanup_accuracy`: "output polished, grammatically refined, and elegant Persian… Transform conversational, unpolished spoken Persian into elegant, natural written Persian… Refine sentence structures"; temperature 0.2. **This prompt asks for the formal rewrite by design.**
- Model order. `origin/main`: `codex/gpt-6-luna` first for both prompts. The ai-toolkit container running on uln: `direct:groq/openai/gpt-oss-120b` first for `cleanup` (the revert in ai-toolkit commit `056b375` is merged but not deployed there). Prompt text is otherwise the same. **Guess:** that container serves production; not checked.
- `GET /dictation/config` still returns `"cleanup_model": "deepseek/deepseek-chat"`, which no prompt uses. Stale value; harmless today (**Guess**: nothing reads it).

## 3. Method

- **Samples:** 36 synthetic dictations written for this WP (`cleanup-tone-eval/build_samples.py` → `samples.jsonl`). No real user speech or text. 8 registers and 36 different speakers: teen slang, family chat, older formal letters and condolences, grandparents, business (formal and colloquial), customer complaint, notes to self, mixed Persian-English. Raw text imitates the on-device engine (earlier report: broken words, no half-spaces, few fillers): 10 broken words («حامگی»، «سرگم»، «دانگاه»، «پرداخ»…), 5 self-corrections («ساعت چهار نه ببخشید سه»، «به علی بگو نه به رضا بگو»), 1 filler sound («اِم»), 2 repeated words, 5 questions. Each sample has the expected tidy text (same words, same register, Persian-writing skill rules), the forms that must stay, names and numbers, and accepted spelling variants.
  Limit: the samples are ours, so they share our idea of "error". Real dictation was out of scope (no user data).
- **Runs:** `run_cleanup.py` renders the server's prompt file the same way the PromptEngine does (`<system>…</system>` + `prompt` template, empty vocabulary) and sends it, with the prompt's temperature and token limit, to the Omniroute gateway on uln with ONE model (no fallback). It does not call the Mirza API: no user billed, nothing stored. Models: `codex/gpt-6-luna` (first in both prompts on main) and `agy/gemini-3.8-flash-tiered` (4th in the chain; a second model as a check). Both are subscription routes (`promptic/model_prices.yaml`), so no new cost. `opencode-go/deepseek-v4.1-flash` was tried: HTTP 401, "No active credentials for provider: opencode-go" on this gateway; dropped.
- **Scoring:** `score.py` (no model). Words are compared after a canonical form that ignores spelling-only differences (half-space, «اصلاً»/«اصلا», «تأیید»/«تایید», listed variants). Digits for spoken numbers count as a change. Outputs: `summary.md` (all tables and per-sample lists), `scores.json`.
- **Human sheet:** `judge_sheet.csv` / `judge_sheet.md`: 108 rows (36 × 3 runs) in shuffled order, run names hidden; columns «همان آدم، همان لحن؟», «معنا عوض شد؟», note. `judge_key.csv` maps rows back to runs.

## 4. Automatic results (Observed)

Full table with half-spaces, punctuation and timing: `cleanup-tone-eval/summary.md`.

Default prompt `cleanup`:
- Every broken word fixed by both models (10 of 10). Every output ends with a sentence mark; every question keeps «؟»; no Latin «,» or «?» in Persian.
- Half-spaces: 24 of 25 (Codex), 22 of 25 (Gemini). Misses: «میشه» left joined (S12, S15).
- Correct words changed (all small):
  - «ببین» dropped as a filler in S16 and S29 by both models. The prompt allows it («ببین/خب/یعنی only when they carry no meaning»); in both samples it is how the speaker opens, so the voice changes.
  - S36 Codex: «قیمتا» → «قیمت‌ها» (spoken plural made written).
  - S27 Gemini: «دخترخالم» → «دخترخاله‌م»; S21 Gemini: «هزینش» → «هزینه‌ش» (spelling, same register).
  - S13 Gemini: «دیپلوی، لاگین، ریکوئستا» → «deploy، login، requestها». S30 both: «اوه مای گاد» → «Oh my God». The prompt asks for English words in Latin script; for slang this changes how the message looks.
  - S07 both: «بهم رسانید» → «به هم رسانید» (spelling).
  - S34 both: «پس فردا» → «پس‌فردا». Ambiguous in speech ("so, tomorrow" or "day after tomorrow"); the half-space picks one meaning. Not counted as an error.
- Self-corrections: Codex missed «به علی بگو نه به رضا بگو» (S19), kept both and added commas. Gemini applied all 5.
- Speed: median 2.2 s (Codex) and 2.6 s (Gemini), one call at a time from uln.

«دقیق» prompt `cleanup_accuracy` (same Codex model):
- Spoken forms rewritten in 35 of 36 dictations: «می‌خوام» → «می‌خواهم»، «رو» → «را»، «یه» → «یک/کمی»، «نداره» → «نیست»، «بفرستین» → «بفرستید»، «مامانم» → «مادرم»، «دستته» → …
- Meaning changes (7 or more):
  - S32: «پلاک چهل و دو نه چهل و سه» → «پلاک ۴۲، واحد ۴۳» (invented a unit number).
  - S09: «دکتر گفت قندت یه کم بالاست» → «دکتر گفت قند خونم کمی بالاست» (whose blood sugar changed).
  - S02: «چرا گوشیت دستته» → «چرا گوشیم دستمه» (person changed).
  - S25: «به آرایشگاه زنگ بزنم» dropped.
  - S31: «صبر جزیل» → «صبر جمیل» (different word).
  - S20: «دوشنبه نه نه سه‌شنبه» → «دوشنبه نه، سه‌شنبه بهتر است» (correction kept as content); S19 the same.
  - S14: «ددلاین» → «مهلت تحویل»; S06: «حاملگی» → «بارداری»; S28: «واتساپ می‌کنم» → «در واتساپ می‌فرستم».
- Spoken numbers turned into digits (S07, S11, S32): «دویست و سی و پنج» → «۲۳۵».

## 5. Recommendations

1. **Decide what «دقیق» is (owner decision).** Today it breaks spec principle 2 (tone belongs to the user) for every user who picks it, and it changes meaning. Options:
   a. Make «دقیق» use the same tidy rules as `cleanup`, with a stronger model. Formal rewriting moves to the tone button (ص۵), only when asked. **Recommended.**
   b. Rename it to say what it does («نوشتاری/رسمی») and keep it.
   c. Remove it.
   If no decision is made, users who chose «دقیق» keep getting rewritten text.
2. **`cleanup` prompt: stop removing «ببین»، «خب»، «یعنی».** Remove only hesitation sounds («اِم»، «آآ»، «اوم»). Both models dropped a meaningful «ببین». This matches principle 3: "in doubt, do not touch".
3. **`cleanup` prompt: keep the script the speaker's words came in.** Replace "Write English words the speaker used in Latin script" with: keep loanwords as the engine wrote them; do not switch Persian-script words («دیپلوی»، «اوه مای گاد») to Latin. (Guess: the rule was written for a speech engine that writes English in Latin.)
4. **`cleanup` prompt: protect spoken suffixes.** Add a line with examples: «قیمتا» stays «قیمتا», «دخترخالم» stays «دخترخالم», «هزینش» stays «هزینش».
5. **`cleanup` prompt: one more self-correction example** with a whole repeated phrase: «به علی بگو نه به رضا بگو» → «به رضا بگو».
6. **Do not let the model choose an ambiguous half-space** («پس فردا»). Leave the words as spoken.
7. **Half-spaces after the model** with the rule-based pass (spec ب۲): «میشه» → «می‌شه» was missed 2 times in 36.
8. **Keep this set as a regression check.** Run `run_cleanup.py` + `score.py` before any change to the cleanup prompt or model chain. The earlier bench measured only similarity to the input (it passes a model that does nothing); this one checks fixes and tone together.
9. Housekeeping (ai-toolkit, not this WP): the merged revert of the cleanup model order is not running on uln; `/dictation/config` `cleanup_model` is stale.

## 6. Not verified

- **Groq `gpt-oss-120b`**, first in the speed chain of the running container, was not run. It is a `direct:` route with its own provider key; its plan is unknown (`model_prices.yaml`: "omniroute says 0; plan unknown"), so it may cost money. Estimate for one run: 36 calls × about 1,000 input + 100 output tokens ≈ under $0.01 at list price. Needs the owner's OK.
- No human has judged the outputs yet; all numbers above are automatic.
- Real dictations: none used. Real speech errors may differ from ours (the earlier report found about 13 broken words per 100 words; our samples have fewer).
- The user's personal vocabulary (`terms`) was empty in all runs.
- One run per model at temperature 0.1/0.2; run-to-run variation not measured.

## 7. Files

`keyboard/cleanup-tone-eval/`: `build_samples.py`, `samples.jsonl`, `prompts/` (copies), `run_cleanup.py`, `results/*.jsonl` (raw model answers), `score.py`, `scores.json`, `summary.md`, `judge_sheet.csv`, `judge_sheet.md`, `judge_key.csv`.

Re-run: `cd keyboard/cleanup-tone-eval && python3 build_samples.py && uv run --with jinja2 --with pyyaml --with requests run_cleanup.py cleanup codex/gpt-6-luna && python3 score.py` (on uln; reads the gateway key from the ai-toolkit `.env` and never prints it).

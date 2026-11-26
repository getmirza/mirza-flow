# V2b — word records "gone at the first key" after «مرتب کن» (follow-up to PR #81)

Branch `feature/full-keyboard-v2b` (from `feature/full-keyboard` at dd0ebec), checkout `/home/mahdi/wt/fk-v2b`.

## Cause (found)
- The records were not lost at the first key. They were never made: `MirzaTidyDiff.hunks` built a table of every
  token pair and gave up above 250,000 cells (about 500 words a side). The PR #81 emulator runs used a 3,643-character
  Chrome field (~700 words), so `recordTidyWords` got no changes and recorded nothing. The other observation (the
  speed script) force-stops the keyboard first, which clears the in-memory records by design.
- Seen on the emulator (26 Nov, debug build with temporary trace lines): a 3,516-character Chrome textarea, select all,
  «مرتب کن» → «مرتب شد», but no record was made; with a short text the records were made and survived typing.
- The suspected "edit at a stale cursor" rule was checked: the engine updates its cursor on every report, and in
  Messages and Chrome the report after the tidy arrives before the next key. Only a fake field that never reports
  the write leaves the old selection start (0) and drops everything; no real field was seen doing that.

## Fix
- `MirzaTidyDiff.hunks`: the longest common token sequence now comes from the shortest edit script (Myers). Memory
  and time grow with the number of changed tokens, not with the text's length squared; the same cap (250,000 numbers)
  now means about 500 changed tokens. All 18 earlier comparison tests pass unchanged, including "too long to compare
  gives no word changes". No safety check of PR #81 changed; nothing new on the key path (the diff runs off the main
  thread with the request).

## Tests (written first, failing before the fix where marked)
- `MirzaTidyDiffTest.V2b a long field with a few scattered changes keeps every word change` (failed: no changes).
- `MirzaTidyRestoreTest.V2b-3 a long field - after the tidy and typing at the end the first changed word restores`.
- `MirzaTidyRestoreTest.V2b-1`, `V2b-2` ×4 (plain, Compose-like, ignores range replacement, applies one read late):
  tidy, type 5 letters at the end, cursor on the first changed word → offered and restored.
- `MirzaOwnWordTest.V2b in a long field, typing on at the end keeps the earlier correction` (A3).

## Emulator (26 Nov, debug build, stand-in cleanup server on the host, fake token, Chrome textarea 3,516 characters)
- «مرتب کن» → 2 records; 5 letters typed at the end → records kept (a read per report: 4–54 ms on the loaded
  emulator); cursor on «می‌خواهم» → strip offered «می خواهم»; one tap restored it, the rest unchanged.
- Speed, same build, 225 letters at the end of the same field, keyboard restarted before each run
  (char_written p50/p95 ms): with records (225 reads) 140/321 and 150/349; without records 157/368, 199/436,
  194/408. No slowdown seen; the emulator was heavily loaded (baseline release build: 117/282), so the numbers only
  compare with each other.

## Left
- The reads while records exist run in `onUpdateSelection` on the main thread (PR #81 design; 4–54 ms each on this
  emulator for a 3,500-character field). Not on the key press itself; worth a look on a real phone.

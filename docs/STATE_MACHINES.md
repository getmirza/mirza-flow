# State machines in Qalam (app, dictation, library)

Owner, 9 Azar 1405: make the implicit state machines explicit, so the user, the developer and the agent all see the same
state. This is the map. Read it before changing how a file, a job or a session moves from one state to another.

## Rule

1. A user-visible state is decided in one function. Screens, lists and sync snapshots call it; they never read the raw
   fields themselves.
2. Every transition writes one `Monitoring.event` (the name says what happened) and, for a file, one `LibraryDb.event`.
3. Data that belongs to an account is cleared or re-tied when another account signs in (`AccountData`).
4. A new state machine gets a pure decision function and a unit test for every combination it allows.

## Done (0.24.1)

| Machine | One place that decides | Test |
|---|---|---|
| Recording text, on the phone | `FileStates.recording` | `FileStatesTest` |
| Recording text, for the account | `FileStates.recordingForAccount` (ready if the server made it, even when the phone lost its copy) | `FileStatesTest` |
| Link / document reading | `FileStates.source` | `FileStatesTest` |
| "Stopped only for sign-in" | `FileStates.isSignInError` (both languages; was a translated-text compare) | `FileStatesTest` |
| Which account owns the library record and «بپرس» conversations | `AccountData.decide` / `claim` | `FileStatesTest`, `LibraryDbTest` (device) |
| Recording text job, as its page words it (0.24.2) | `FileStates.textPhase` → `TextPhase`; every stop logs `text_stopped` with a fixed `reason` (signed_out, unauthorized_401/403, no_credit, server_failed, no_speech, crash, gave_up) | `FileStatesTest` |
| Post-first-dictation offline backup & keyboard no-internet recovery | `OfflineFallback.decide`, `OfflineFallback.cardLook`, `OfflineFallback.keyboardNoInternet` | `OfflineFallbackTest`, `MirzaOfflineFallbackTest` |

Account change, known limits: data already mixed before 0.24.1, or an upgrade while signed out followed by a sign-in
to another account, is adopted as the signed-in account's (the old id is not known). The old account's unsent
removals and conversations kept only on the phone are dropped with the reset.

## Still implicit (in order of user impact)

| # | Machine | Where the state lives | Known risk | Next step |
|---|---|---|---|---|
| 1 | Recording text job (rest) | `TextJob` JSON (`files/library-text/`), `LibraryTranscriber.running/uploaded` in memory | `attempts` is stored but never counted; the stored `error` is user text, not a code | keep a stop code in the job; drop `attempts` |
| 2 | Library sync row | `items` table in `library.db` | `SyncRules.display` ignores `error`, `processOnly`, `remoteDeleted`; dead branches in `LibraryStates.of`; refused removals retried forever | one display function over the whole row, with a test matrix |
| 3 | Auth session | prefs tokens | empty refresh token with an access token: 401s without sign-out | treat it as signed out |
| 4 | Link / document | `SourceItem` JSON | `addLink` saves before `start`: a crash leaves it "working" forever | save it as queued |
| 5 | Recorder | `RecorderService`, memory | stop-then-start race in `finishWith`; resume-failure notice lost | explicit STOPPING phase |
| 6 | Outputs (minutes, booklet) | `PendingOutput` (with the server's task id), `MeetingTask` on the server | sign-in stops are not resumed after sign-in | resume in `SignedInTasks` |
| 7 | «بپرس» | `ask.db` | PENDING questions not sent right after sign-in | flush in `SignedInTasks` |
| 8 | App update | prefs `UpdateDownloads.Phase` | READY while the APK was cleared from cache | check the file before READY |
| 9 | Offline model (manual chooser) | file existence + memory (`OfflineCard` / `ModelDownloads`); post-first-dictation fallback queue & errors persisted via WorkManager (`OfflineFallbackDownloads`) | manual chooser download and errors in `OfflineCard` still live in memory only | persist manual `OfflineCard` queue too if needed |
| 10 | Onboarding, scan session, dictation, one-shot flags | prefs / folders | duplicate scan or legacy import after a crash at the wrong moment | — |

Source: a read of origin/main on 9 Azar 1405 (line numbers drift; search by name).

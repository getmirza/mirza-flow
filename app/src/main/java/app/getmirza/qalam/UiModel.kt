package app.getmirza.qalam

/** Semantic colour roles of the Qalam UI; MirzaTokens maps them to the Mirza palette. */
enum class Tone { MUTED, ACTIVE, OK, WARN, ERROR }

/** What the dictation try-out field says about the dictation going on. */
data class StudioStatus(val label: String, val tone: Tone, val recording: Boolean)

fun studioStatus(state: DictationState): StudioStatus = when (state) {
    DictationState.Idle -> StudioStatus("آماده", Tone.OK, false)
    DictationState.Connecting -> StudioStatus("در حال اتصال…", Tone.ACTIVE, true)
    is DictationState.Recording ->
        StudioStatus(if (state.live.isEmpty()) "در حال شنیدن…" else "در حال شنیدن · ${state.live}", Tone.ACTIVE, true)
    is DictationState.AsyncRecording -> StudioStatus(state.message, Tone.ACTIVE, true)
    is DictationState.Finishing -> StudioStatus("در حال پایان…", Tone.MUTED, false)
    DictationState.Cleaning -> StudioStatus("در حال مرتب‌کردن…", Tone.MUTED, false)
    is DictationState.Failed -> StudioStatus(state.message, Tone.ERROR, false)
}

package app.getmirza.qalam

/** Semantic colour roles of the Qalam UI; MirzaTokens maps them to the Mirza palette. */
enum class Tone { MUTED, ACTIVE, OK, WARN, ERROR }

/** What the dictation try-out field says about the dictation going on. */
data class StudioStatus(val label: String, val tone: Tone, val recording: Boolean)

fun studioStatus(state: DictationState): StudioStatus = when (state) {
    DictationState.Idle -> StudioStatus(tr("آماده", "Ready"), Tone.OK, false)
    DictationState.Connecting -> StudioStatus(tr("در حال اتصال…", "Connecting…"), Tone.ACTIVE, true)
    is DictationState.Recording ->
        StudioStatus(if (state.live.isEmpty()) tr("در حال شنیدن…", "Listening…") else tr("در حال شنیدن · ${state.live}", "Listening · ${state.live}"), Tone.ACTIVE, true)
    is DictationState.AsyncRecording -> StudioStatus(state.message, Tone.ACTIVE, true)
    is DictationState.Finishing -> StudioStatus(tr("در حال پایان…", "Finishing…"), Tone.MUTED, false)
    DictationState.Cleaning -> StudioStatus(tr("در حال مرتب‌کردن…", "Tidying…"), Tone.MUTED, false)
    is DictationState.Failed -> StudioStatus(state.message, Tone.ERROR, false)
}

package app.getmirza.qalam

/** Semantic colour roles of the Qalam UI; the Activity maps them to the Mirza palette. */
enum class Tone { MUTED, ACTIVE, OK, WARN, ERROR }

object QalamTabs {
    const val DICTATION = 0
    const val MEETINGS = 1
    const val HISTORY = 2
    const val SETTINGS = 3

    val labels = listOf("دیکته", "جلسه", "تاریخچه", "تنظیمات")
    /** One Solar duotone icon per tab (the set the web dashboard uses), tinted by tab tone. */
    val icons = listOf(
        R.drawable.ic_tab_dictation,
        R.drawable.ic_tab_meeting,
        R.drawable.ic_tab_history,
        R.drawable.ic_tab_settings,
    )
}

/** The active tab is the only one with the accent colour. */
fun tabTone(index: Int, selected: Int) = if (index == selected) Tone.ACTIVE else Tone.MUTED

data class StudioStatus(val label: String, val tone: Tone, val recording: Boolean)

fun studioStatus(state: DictationState): StudioStatus = when (state) {
    DictationState.Idle -> StudioStatus("آماده", Tone.OK, false)
    DictationState.Connecting -> StudioStatus("در حال اتصال…", Tone.ACTIVE, true)
    is DictationState.Recording ->
        StudioStatus(if (state.live.isEmpty()) "در حال شنیدن…" else "در حال شنیدن · ${state.live}", Tone.ACTIVE, true)
    is DictationState.AsyncRecording -> StudioStatus(state.message, Tone.ACTIVE, true)
    is DictationState.Finishing -> StudioStatus("در حال پایان…", Tone.MUTED, false)
    DictationState.Cleaning -> StudioStatus("در حال پاک‌نویس…", Tone.MUTED, false)
    is DictationState.Failed -> StudioStatus(state.message, Tone.ERROR, false)
}

fun studioButtonLabel(recording: Boolean) = if (recording) "■ پایان" else "🎙  شروع دیکته"

fun templateChip(t: MeetingTemplate) = when (t) {
    MeetingTemplate.MINUTES -> "صورت‌جلسه"
    MeetingTemplate.PAMPHLET -> "جزوه"
    MeetingTemplate.SUMMARY -> "خلاصه"
}

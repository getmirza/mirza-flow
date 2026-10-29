package app.getmirza.qalam

/** Semantic colour roles of the Qalam UI; the Activity maps them to the Mirza palette. */
enum class Tone { MUTED, ACTIVE, OK, WARN, ERROR }

/**
 * The pages of the main screen.
 *
 * The first three are the bottom menu (same sections as the Mirza panel: home, files, account).
 * The rest are pages from the old design that still do real work; they are not in the menu, they
 * open from a button inside a menu page and show a back bar on top. They go away one by one as
 * the new pages replace them.
 */
object QalamTabs {
    const val HOME = 0
    const val FILES = 1
    const val ACCOUNT = 2

    /** Keyboard setup and the dictation test. Opened from the Account page. */
    const val STUDIO = 3
    /** The old meeting recorder (online meetings, calls). Opened from the record choices on Home. */
    const val MEETINGS = 4
    /** The old dictation history. Opened from the Files page. */
    const val DICTATION_HISTORY = 5

    /** Only the menu pages have a label and an icon. */
    val labels = listOf("خانه", "فایل‌ها", "حساب")
    val icons = listOf(
        R.drawable.ic_nav_home,
        R.drawable.ic_nav_files,
        R.drawable.ic_nav_account,
    )

    fun isSubPage(page: Int) = page >= STUDIO

    /** The menu page a sub page belongs to; for a menu page, itself. The menu lights this item. */
    fun menuItemFor(page: Int) = when (page) {
        STUDIO -> ACCOUNT
        MEETINGS -> HOME
        DICTATION_HISTORY -> FILES
        else -> page
    }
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

package app.getmirza.library

import app.getmirza.qalam.tr

/** One thing Mirza did for a question: the tool, and the files or words it was about. */
data class AgentStep(val tool: String, val about: String, val state: State) {
    enum class State { RUNNING, DONE, FAILED }
}

/** The steps in the user's words. A name of the work, not a claim: the same words fit a step that runs, ended or failed. */
object AgentWords {
    fun step(s: AgentStep): String {
        val work = if (s.tool.startsWith("make_")) made(s.tool.removePrefix("make_")) else when (s.tool) {
            "library_list" -> tr("نگاه به فهرست پرونده‌ها", "Looking at the list of files")
            "library_search" -> tr("گشتن در پرونده‌ها", "Searching the files")
            "library_read" -> tr("خواندن پرونده", "Reading a file")
            "library_edit" -> tr("کار روی پرونده", "Working on a file")
            "chat_history" -> tr("مرور گفت‌وگوهای قبلی", "Going over earlier talk")
            "web_search" -> tr("گشتن در وب", "Searching the web")
            "standing_order" -> tr("دستور همیشگی", "Standing order")
            "bot" -> tr("کار با حساب، تنظیمات یا یادداشت‌ها", "Account, settings or notes")
            else -> tr("یک کار دیگر", "Another task")
        }
        return if (s.about.isBlank()) work else tr("$work: «${s.about}»", "$work: “${s.about}”")
    }

    /** The making goes on after the step is over, so the step is only its start. */
    private fun made(kind: String): String {
        val (fa, en) = when (kind) {
            "summary" -> "خلاصه" to "a summary"
            "notes" -> "جزوه" to "notes"
            "minutes" -> "صورت‌جلسه" to "minutes"
            "quiz" -> "آزمون" to "a quiz"
            "outline" -> "سرفصل‌ها" to "an outline"
            "highlights" -> "لحظه‌های مهم" to "highlights"
            "translation" -> "ترجمه" to "a translation"
            "voice" -> "خوانش" to "a reading"
            "subtitles" -> "زیرنویس" to "subtitles"
            "audio" -> "صدا" to "audio"
            "subtitled_video" -> "ویدئوی زیرنویس‌دار" to "a subtitled video"
            "highlight_clip" -> "کلیپ لحظه‌های مهم" to "a highlight clip"
            else -> "خروجی" to "an output"
        }
        return tr("سفارش ساخت $fa", "Starting $en")
    }

    /** What is shown: the same work done several times in a row is one line, with its last state. */
    fun lines(steps: List<AgentStep>): List<Pair<String, AgentStep.State>> {
        val out = ArrayList<Pair<String, AgentStep.State>>()
        for (s in steps) {
            val words = step(s)
            if (out.lastOrNull()?.first == words) out.removeAt(out.size - 1)
            out += words to s.state
        }
        return out
    }
}

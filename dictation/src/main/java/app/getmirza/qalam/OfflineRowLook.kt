package app.getmirza.qalam

/**
 * One offline model's row as words and actions ([OfflineCard] draws it): its state — on the phone, downloadable, or
 * downloading with a ring — and what can be done with it (owner, 3 Dec: «اشتراک‌ها» shows the models and the options).
 */
object OfflineRowLook {
    enum class Action { USE, DOWNLOAD, CONTINUE, STOP, DELETE, SHARE }

    /** The ring turns: the download's size is not known yet. */
    const val TURNING = -1

    /** [ring]: 0..100, [TURNING], or null for no ring. */
    data class Look(val tag: String?, val tone: Tone?, val ring: Int?, val actions: List<Action>)

    /**
     * [active]: the chosen model of its language; [offlineMode]: dictation runs offline now; [coming]: this one
     * downloads; [otherBusy]: another one downloads; [shareable]: it may go to another phone as one file.
     */
    fun look(
        onPhone: Boolean, active: Boolean, offlineMode: Boolean, coming: Boolean, fraction: Float?,
        keptMb: Int, fits: Boolean, otherBusy: Boolean, shareable: Boolean,
    ): Look {
        if (coming) {
            val pc = fraction?.let { (it * 100).toInt().coerceIn(0, 100) }
            val tag = pc?.let { Dates.persianDigits(tr("٪$it", "$it%")) } ?: tr("در حال دانلود", "Downloading")
            return Look(tag, Tone.ACTIVE, pc ?: TURNING, listOf(Action.STOP))
        }
        if (onPhone) {
            val share = if (shareable) listOf(Action.SHARE) else emptyList()
            return if (active) Look(if (offlineMode) tr("فعال", "On") else tr("انتخاب‌شده", "Chosen"), if (offlineMode) Tone.OK else Tone.MUTED, null, share)
            else Look(tr("دانلود شده", "Downloaded"), Tone.MUTED, null, listOf(Action.USE, Action.DELETE) + share)
        }
        if (keptMb > 0) return Look(tr("نیمه‌کاره", "Half done"), Tone.WARN, null,
            if (otherBusy) emptyList() else listOf(Action.DELETE) + if (fits) listOf(Action.CONTINUE) else emptyList())
        if (!fits) return Look(tr("برای این گوشی سنگین است", "Too heavy for this phone"), Tone.ERROR, null, emptyList())
        return Look(null, null, null, if (otherBusy) emptyList() else listOf(Action.DOWNLOAD))
    }
}

package app.getmirza.keyboard.full

import app.getmirza.qalam.tr

/**
 * The «میرزا» row's rewrites (V4; spec ص۵, ص۶, م۶, م۱۰): tone, translate («ترجمه») and bullets, made by the server's
 * cleanup endpoint with a `style` (keyboard/VOICE_PANEL.md, "Rewrite"). The new text is a proposal: it shows beside
 * the person's text and goes into the field only when they tap «بگذار» (principle 2: tone belongs to the person).
 */
class MirzaRewrite(
    /** The name this rewrite goes by in the row's remote settings ([MirzaAiRow]). */
    val id: String,
    /** The server's `style` value. */
    val wire: String,
    val fa: String,
    val en: String,
    /**
     * After the proposal is written, the cursor on a changed word offers the person's own word (V2). Only where the
     * word comparison means something: a translation has no word-for-word match, so translate («ترجمه») keeps «برگردان» only.
     */
    val wordRestore: Boolean,
    /** An icon name of [MirzaAiRow.ICONS]. */
    val icon: String = "pencil",
) {
    val label: String get() = tr(fa, en)

    // A rewrite is its id: the row's settings make new objects for the same choice.
    override fun equals(other: Any?) = other is MirzaRewrite && other.id == id
    override fun hashCode() = id.hashCode()
    override fun toString() = id

    companion object {
        val FORMAL = MirzaRewrite("formal", "formal", "رسمی", "Formal", true, "text")
        val FRIENDLY = MirzaRewrite("friendly", "friendly", "دوستانه", "Friendly", true, "emoji")
        val SHORTER = MirzaRewrite("shorter", "shorter", "کوتاه‌تر", "Shorter", true, "minus")
        val REGISTER = MirzaRewrite("register", "register", "محاوره ↔ نوشتاری", "Casual ↔ Formal", true, "refresh")
        val ENGLISH = MirzaRewrite("english", "english", "ترجمه", "Translate", false, "globe")
        val PROOFREAD = MirzaRewrite("proofread", "proofread", "ویراستاری", "Proofread", true, "check")
        /** «نویسنده» (owner, 20 Dec 2026): the person's idea becomes a whole text of one kind; sent as style `write` with a `write_kind`. */
        val WRITE = MirzaRewrite("write", "write", "نویسنده", "Writer", false, "text")
        /** «لحن‌یاد» (K3, spec ص۹): in the person's own tone in this app; sent with a `tone_profile` ([MirzaTone]). */
        val OWN = MirzaRewrite("own", "own", "مثل خودم", "Like me", true, "user")
        /**
         * «مرتب کن» itself, only when its answer dropped much of the text ([app.getmirza.qalam.KeptWords]): then it is a
         * proposal like the others, never written by itself (owner, 27 Nov 2026). No chip, and never sent as a style.
         */
        val TIDY = MirzaRewrite("tidy", "tidy", "مرتب کن", "Tidy", true, "pencil")

        /** The four choices behind «لحن», in the order the row shows them (right to left): the row's settings decide. */
        val TONES: List<MirzaRewrite> get() = MirzaAiRow.current.tones
    }

    /**
     * A rewrite the server made and the person has not chosen yet. [whole] is the field as read at the request,
     * [start]–[end] the range rewritten (the selection, else the whole text), [session] the field it belongs to.
     */
    class Proposal(
        val style: MirzaRewrite,
        val whole: String,
        val start: Int,
        val end: Int,
        val text: String?,
        val changes: List<MirzaOwnWords.Change>,
        val session: Int,
        val transcript: String? = null,
    ) {
        val original: String get() = transcript ?: whole.substring(start, end)

        /** It may be written now: the same field, and the field reads exactly as it did at the request. */
        fun stillFits(field: String?, session: Int): Boolean = session == this.session && field == whole
    }
}

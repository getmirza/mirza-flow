package app.getmirza.keyboard.full

import app.getmirza.qalam.tr

/**
 * The «میرزا» row's rewrites (V4; spec ص۵, ص۶, م۶, م۱۰): tone, translate («ترجمه») and bullets, made by the server's
 * cleanup endpoint with a `style` (keyboard/VOICE_PANEL.md, "Rewrite"). The new text is a proposal: it shows beside
 * the person's text and goes into the field only when they tap «بگذار» (principle 2: tone belongs to the person).
 */
enum class MirzaRewrite(
    /** The server's `style` value. */
    val wire: String,
    private val faLabel: String,
    private val enLabel: String,
    /**
     * After the proposal is written, the cursor on a changed word offers the person's own word (V2). Only where the
     * word comparison means something: a translation has no word-for-word match, so translate («ترجمه») keeps «برگردان» only.
     */
    val wordRestore: Boolean,
) {
    FORMAL("formal", "رسمی", "Formal", true),
    FRIENDLY("friendly", "دوستانه", "Friendly", true),
    SHORTER("shorter", "کوتاه‌تر", "Shorter", true),
    REGISTER("register", "محاوره ↔ نوشتاری", "Casual ↔ Formal", true),
    ENGLISH("english", "ترجمه", "Translate", false),
    PROOFREAD("proofread", "ویراستاری", "Proofread", true),
    /** «لحن‌یاد» (K3, spec ص۹): in the person's own tone in this app; sent with a `tone_profile` ([MirzaTone]). */
    OWN("own", "مثل خودم", "Like me", true),
    /**
     * «مرتب کن» itself, only when its answer dropped much of the text ([app.getmirza.qalam.KeptWords]): then it is a
     * proposal like the others, never written by itself (owner, 27 Nov 2026). No chip, and never sent as a style.
     */
    TIDY("tidy", "مرتب کن", "Tidy", true),
    ;

    val label: String get() = tr(faLabel, enLabel)

    companion object {
        /** The four choices behind «لحن», in the order the row shows them (right to left). */
        val TONES = listOf(FORMAL, FRIENDLY, SHORTER, REGISTER)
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

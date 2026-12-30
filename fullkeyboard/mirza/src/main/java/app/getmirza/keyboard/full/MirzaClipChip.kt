package app.getmirza.keyboard.full

/**
 * The «ready» chip's rules (spec ک۳, م۵): what was just copied shows in the top bar; one tap pastes it. It goes away
 * when used, or [FRESH_MS] after the copy. While the person types it steps aside (word suggestions come first) and
 * comes back when the field is empty again (owner, 30 Dec 2026). A clip from a
 * password field never shows its content. In private mode no chip shows. Times are the phone's uptime clock
 * (ClipDescription.getTimestamp), not wall time. Plain Kotlin: MirzaClipChipTest.
 */
class MirzaClipChip {
    /** [key]: the clip's generation (copy time and a hash), so a used chip is recognised again; "" when unknown. */
    data class Clip(val text: String, val copiedAt: Long, val sensitive: Boolean, val key: String = "")
    data class Shown(val label: String, val kind: ClipKind, val masked: Boolean)

    var shown: Shown? = null
        private set
    private var clip: Clip? = null
    /** The clip that was used or closed: it does not come back when the keyboard reopens. */
    private var done: Clip? = null
    /** The clip typing moved aside: not offered until the field is empty again ([takeTypedOver]). */
    private var typedOver: Clip? = null
    val isTypedOver: Boolean get() = typedOver != null
    /** The generation of a clip used or dismissed before this process started ([MirzaClipStore.chipDone]). */
    var doneKey: String = ""

    /** The clip offered now, for checks at tap time. */
    val current: Clip? get() = clip?.takeIf { shown != null }

    fun onCopied(clip: Clip, now: Long, privateMode: Boolean): Shown? = offer(clip, now, privateMode)

    fun onOpen(clip: Clip?, now: Long, privateMode: Boolean): Shown? {
        if (clip == null) return hide()
        return offer(clip, now, privateMode)
    }

    private fun offer(clip: Clip, now: Long, privateMode: Boolean): Shown? {
        val age = now - clip.copiedAt
        // A clip seen in private mode never shows, also after private mode ends.
        if (privateMode) done = clip
        if (privateMode || clip == done || typedOver?.let { clip == it || (clip.key.isNotEmpty() && clip.key == it.key) } == true || (clip.key.isNotEmpty() && clip.key == doneKey) || age < 0 || age >= FRESH_MS || clip.text.isBlank()) return hide()
        this.clip = clip
        val kind = if (clip.sensitive) ClipKind.TEXT else MirzaClipClassifier.classify(clip.text)
        return Shown(label(clip.text, kind, clip.sensitive), kind, clip.sensitive).also { shown = it }
    }

    /**
     * What one tap pastes: the code alone for a message that holds a code (the chip says so: it shows the code), else
     * the whole text exactly as copied (C5).
     */
    fun pasteText(): String? {
        val c = clip ?: return null
        if (shown == null) return null
        if (!c.sensitive && shown?.kind == ClipKind.CODE) MirzaClipClassifier.codeIn(c.text)?.let { return it }
        return c.text
    }

    fun onUsed() { done = clip; hide() }

    fun onTyping() { if (shown != null) { typedOver = clip; hide() } }

    /** The field is empty again: a typed-over clip may be offered once more. False when there is none. */
    fun takeTypedOver(): Boolean = (typedOver != null).also { typedOver = null }

    fun onTick(now: Long): Shown? {
        val c = clip ?: return null
        if (shown != null && now - c.copiedAt >= FRESH_MS) hide()
        return shown
    }

    /** How long the shown chip has left. */
    fun remainingMs(now: Long): Long = clip?.let { FRESH_MS - (now - it.copiedAt) } ?: 0

    /** Forgets everything, e.g. when private mode starts. */
    fun clear() { clip = null; typedOver = null; hide() }

    private fun hide(): Shown? { shown = null; return null }

    companion object {
        /** The chip shows for 2 minutes after the copy. */
        const val FRESH_MS = 2 * 60 * 1000L
        const val MAX_LABEL = 28

        fun label(text: String, kind: ClipKind, masked: Boolean): String {
            if (masked) return "••••••"
            if (kind == ClipKind.CODE) MirzaClipClassifier.codeIn(text)?.let { return it }
            val line = text.trim().replace(Regex("\\s+"), " ")
            return if (line.length > MAX_LABEL) line.take(MAX_LABEL) + "…" else line
        }
    }
}

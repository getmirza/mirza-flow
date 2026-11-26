package app.getmirza.qalam

/**
 * Picks the typed words sent to the speech recogniser as hints (spec ص۸, keyboard/VOICE_COMMANDS.md).
 *
 * The server adds the person's own saved vocabulary to these hints and refuses the whole dictation when the sum is over
 * [SERVER_MAX_TERMS] or one word is over 64 characters (ai-toolkit `merge_context_terms`). So hints are sent only when
 * the size of that saved vocabulary is known, and never more than the room it leaves.
 */
object VoiceHints {
    const val MAX_HINTS = 40
    const val SERVER_MAX_TERMS = 200
    const val MAX_CHARS = 32

    /** [words] most useful first; [serverTerms] the size of the person's saved vocabulary, null when unknown. */
    fun pick(words: List<String>, serverTerms: Int?): List<String> {
        if (serverTerms == null) return emptyList()
        val room = minOf(MAX_HINTS, SERVER_MAX_TERMS - serverTerms)
        if (room <= 0) return emptyList()
        return words.asSequence()
            .map { it.trim().split(Regex("\\s+")).joinToString(" ") }
            .filter { it.length in 2..MAX_CHARS && it.any(Char::isLetter) }
            .distinct()
            .take(room)
            .toList()
    }
}

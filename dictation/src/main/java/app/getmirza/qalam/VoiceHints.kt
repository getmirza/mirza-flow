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
    const val SERVER_MAX_CHARS = 64
    const val MAX_CHARS = 32

    /**
     * [words] most useful first; [serverTerms] the person's saved vocabulary, null when unknown. The room left is
     * counted as the server counts (ai-toolkit `normalize_terms`: spaces joined, repeats once); a hint already saved
     * takes no room and is not sent again.
     */
    fun pick(words: List<String>, serverTerms: List<String>?): List<String> {
        if (serverTerms == null) return emptyList()
        val saved = serverTerms.map(::serverForm).filter { it.isNotEmpty() }.toSet()
        // The server refuses such a list with or without hints; sending hints would only hide the reason.
        if (saved.any { it.length > SERVER_MAX_CHARS }) return emptyList()
        val room = minOf(MAX_HINTS, SERVER_MAX_TERMS - saved.size)
        if (room <= 0) return emptyList()
        return words.asSequence()
            .map(::serverForm)
            .filter { it.length in 2..MAX_CHARS && it.any(Char::isLetter) && it !in saved }
            .distinct()
            .take(room)
            .toList()
    }

    /** The saved words in a `GET /dictation/vocabulary` answer; null when the answer has no list of words. */
    fun serverTerms(body: String): List<String>? {
        val array = runCatching { org.json.JSONObject(body).opt("terms") }.getOrNull() as? org.json.JSONArray ?: return null
        return (0 until array.length()).map { i -> array.opt(i) as? String ?: return null }
    }

    /** A word as the server keeps it: Python's `" ".join(term.split())`. */
    private fun serverForm(word: String): String =
        word.splitWhere { it.isWhitespace() || Character.isSpaceChar(it) }.filter { it.isNotEmpty() }.joinToString(" ")

    private fun String.splitWhere(isSpace: (Char) -> Boolean): List<String> {
        val out = mutableListOf<String>()
        val part = StringBuilder()
        for (c in this) if (isSpace(c)) { out += part.toString(); part.clear() } else part.append(c)
        out += part.toString()
        return out
    }
}

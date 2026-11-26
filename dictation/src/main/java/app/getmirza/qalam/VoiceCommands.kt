package app.getmirza.qalam

/**
 * The fixed list of Persian voice commands (spec ص۷, keyboard/VOICE_COMMANDS.md). Matched on the phone, on the text the
 * recogniser wrote, before any server cleanup.
 *
 * A dictation is a command only when the whole dictation is one of the phrases below: "نقطهٔ ضعف" or "عکس را بفرست" is
 * text, never a command. That one rule keeps false triggers under 1 in 100 normal sentences (VoiceCommandsTest).
 */
enum class VoiceCommand {
    PERIOD, COMMA, QUESTION, NEW_LINE, DELETE_SENTENCE, SEND, UNDO;
}

object VoiceCommands {
    /** Each command's phrases, in the form [normalize] gives. */
    val PHRASES: Map<VoiceCommand, List<String>> = mapOf(
        VoiceCommand.PERIOD to listOf("نقطه", "نقطه بذار", "نقطه بگذار"),
        VoiceCommand.COMMA to listOf("ویرگول", "ویرگول بذار", "کاما"),
        VoiceCommand.QUESTION to listOf("علامت سوال", "علامت سوال بذار"),
        VoiceCommand.NEW_LINE to listOf("خط بعد", "خط بعدی", "خط جدید", "برو خط بعد", "برو خط بعدی"),
        VoiceCommand.DELETE_SENTENCE to listOf(
            "پاک کن", "پاکش کن", "جمله اخر را پاک کن", "جمله اخر رو پاک کن", "جمله اخرو پاک کن", "جمله اخری رو پاک کن",
        ),
        VoiceCommand.SEND to listOf("بفرست", "بفرستش", "ارسال کن"),
        VoiceCommand.UNDO to listOf("برگردون", "برگردان", "برگردونش"),
    )

    private val byPhrase: Map<String, VoiceCommand> =
        PHRASES.flatMap { (command, phrases) -> phrases.map { normalize(it) to command } }.toMap()

    /** Longest phrase in words: a longer dictation is never a command, so matching stays a few string operations. */
    private val maxChars = byPhrase.keys.maxOf { it.length } + 8

    /**
     * The command [text] is, or null. Besides the phrase, only spaces and one full stop at the end may be there: the
     * recogniser adds that full stop by itself (keyboard/VOICE_COMMANDS.md rule 2). Quotes, «؟», «!», «،» or any other
     * mark make the dictation text, because the person said them or the recogniser heard a sentence (review 1).
     */
    fun match(text: String): VoiceCommand? {
        if (text.length > maxChars * 2) return null
        val core = text.trim().removeSuffix(".").trimEnd()
        if (core.any { !it.isLetter() && !it.isWhitespace() && !isMark(it) && Character.getType(it) != Character.FORMAT.toInt() }) return null
        return byPhrase[normalize(core)]
    }

    private fun isMark(c: Char) = Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    /**
     * One spelling for what a recogniser may write: Arabic letters as Persian, no vowel marks or hamza above, «آ» as
     * «ا», «جمله‌ی» as «جمله», other punctuation as a space. A half-space (and any other invisible join mark) inside a
     * word keeps the word whole: «ب‌فرست» is «بفرست», «پاک‌کن» is one word, not «پاک کن».
     */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        val src = text.replace(Regex("ه\u200c(ی|ي)(?=\\s|$)"), "ه")
        for (c in src) {
            when {
                c == 'ي' || c == 'ى' -> out.append('ی')
                c == 'ك' -> out.append('ک')
                c == 'ؤ' -> out.append('و')
                c == 'آ' || c == 'أ' || c == 'إ' -> out.append('ا')
                c == 'ة' -> out.append('ه')
                c == 'ٔ' || c == 'ٰ' || c in 'ً'..'ٟ' -> Unit
                Character.getType(c) == Character.FORMAT.toInt() -> Unit
                else -> out.append(if (Character.isLetterOrDigit(c)) c else ' ')
            }
        }
        return out.toString().trim().split(Regex("\\s+")).joinToString(" ").replace(Regex("ه ی( |$)"), "ه$1")
    }
}

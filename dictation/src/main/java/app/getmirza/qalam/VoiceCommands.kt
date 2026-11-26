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

    fun match(text: String): VoiceCommand? {
        if (text.length > maxChars * 2) return null
        return byPhrase[normalize(text)]
    }

    /**
     * One spelling for what a recogniser may write: Arabic letters as Persian, no vowel marks or hamza above, «آ» as
     * «ا», half-space and punctuation as a space, «جمله‌ی» as «جمله».
     */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) {
            when (c) {
                'ي', 'ى' -> out.append('ی')
                'ك' -> out.append('ک')
                'ؤ' -> out.append('و')
                'آ', 'أ', 'إ' -> out.append('ا')
                'ة' -> out.append('ه')
                'ٔ', 'ٰ' -> Unit
                in 'ً'..'ٟ' -> Unit
                else -> out.append(if (Character.isLetterOrDigit(c)) c else ' ')
            }
        }
        return out.toString().trim().split(Regex("\\s+")).joinToString(" ").replace(Regex("ه ی( |$)"), "ه$1")
    }
}

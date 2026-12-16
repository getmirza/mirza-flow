package app.getmirza.qalam

/**
 * Why this dictation's wait is not the usual one, for the line under the microphone (owner, 16 Dec: "under the circle,
 * only when something unusual happens, say why, so the person waits and does not cancel"). The line above the
 * microphone keeps saying what is being done; this one only says why it is slower than usual.
 */
enum class WaitReason(private val fa: String, private val en: String) {
    SERVER_DOWN("سرور در دسترس نیست؛ مدل روی گوشی می‌نویسد، کمی بیشتر طول می‌کشد", "The server can't be reached; the phone's model is writing, it takes a little longer"),
    NO_INTERNET("اینترنت وصل نیست؛ مدل روی گوشی می‌نویسد", "No internet; the phone's model is writing"),
    NO_CREDIT("زمان آنلاین تمام شده؛ مدل رایگان روی گوشی می‌نویسد", "Online time is used up; the free model on the phone is writing"),
    SLOW_LINK("اتصال به سرور کند است؛ صبر کنید، متن می‌آید", "The link to the server is slow; please wait, the text is coming");

    val text: String get() = tr(fa, en)

    companion object {
        /** How long a connecting or sending step may take before it counts as slow. */
        const val SLOW_MS = 3_000L

        /**
         * The reason, or null when nothing unusual happens. [offline]: the phone's model writes this dictation;
         * [slowLink]: a connecting or sending step has lasted [SLOW_MS] or more. A failure has its own buttons, so none.
         */
        fun of(
            state: DictationState,
            offline: Boolean,
            noInternet: Boolean,
            serverFallback: Boolean,
            afterNoCredit: Boolean,
            slowLink: Boolean,
        ): WaitReason? {
            if (state == DictationState.Idle || state is DictationState.Failed) return null
            return when {
                offline && serverFallback -> SERVER_DOWN
                offline && noInternet -> NO_INTERNET
                offline && afterNoCredit -> NO_CREDIT
                !offline && slowLink -> SLOW_LINK
                else -> null
            }
        }
    }
}

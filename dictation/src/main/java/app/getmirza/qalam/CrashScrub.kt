package app.getmirza.qalam

/**
 * Removes secrets and personal data from crash-report text before it leaves the phone:
 * sign-in tokens (JWT, Bearer, token fields), emails and phone numbers.
 * Pure Kotlin so it is unit-tested on the JVM.
 */
object CrashScrub {
    const val MASK = "[redacted]"

    private val rules = listOf(
        // Bearer <anything>
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]+") to "$1$MASK",
        // JWTs such as the USSO access/refresh tokens.
        Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*") to MASK,
        // token=..., "refresh_token":"...", usso-access-token=..., api_key: ...
        Regex("(?i)((?:[a-z_-]*token|api[_-]?key|password|secret|cookie)\"?\\s*[:=]\\s*\"?)[^\"&;,\\s]+") to "$1$MASK",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to MASK,
        // Iranian mobile numbers: 09xxxxxxxxx, +989xxxxxxxxx, 00989xxxxxxxxx.
        Regex("(?<!\\d)(?:\\+98|0098|0)9\\d{9}(?!\\d)") to MASK,
    )

    fun scrub(text: String?): String? {
        if (text.isNullOrEmpty()) return text
        return rules.fold(text) { acc, (re, repl) -> re.replace(acc, repl) }
    }
}

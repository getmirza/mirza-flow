package app.getmirza.qalam

/**
 * Renews the sign-in, one caller at a time for the whole app.
 *
 * The sign-in server accepts each refresh token once and answers with a new one. Every part of the app (text,
 * outputs, sources, dictation, wallet) has its own [MirzaApi], so two of them used to renew together: the first
 * got new tokens, the second sent the now-used token, was refused, and the app took that as "the session ended" and
 * signed the user out — after updates (everything starts together) and at the end of a recording (seen in the
 * sign-in server's log on 2 and 3 Nov: two renewals 80 ms apart, the second refused).
 *
 * Now: one lock for all instances; whoever waited reads the tokens again and uses the fresh ones; a refusal for a
 * token that is no longer the saved one is retried with the saved one; only a refusal of the current token signs out.
 */
class TokenRefresher(
    private val read: () -> Pair<String, String>,
    private val valid: (access: String) -> Boolean,
    private val exchange: (refresh: String) -> Exchange,
    private val save: (UssoTokens) -> Unit,
    private val signOut: () -> Unit,
) {
    sealed interface Exchange {
        data class Ok(val tokens: UssoTokens) : Exchange
        /** The server refused this refresh token (400/401/403). */
        data object Rejected : Exchange
    }

    /** Blocking. A usable access token, or ApiException(401) when the user really has to sign in again. */
    fun accessToken(): String = synchronized(LOCK) {
        val (access, refresh) = read()
        if (access.isNotEmpty() && valid(access)) return access
        if (refresh.isEmpty()) throw ApiException(401, tr("وارد نشده‌اید", "You're not signed in"))
        renew(refresh, retriesLeft = 1)
    }

    private fun renew(refresh: String, retriesLeft: Int): String {
        when (val answer = exchange(refresh)) {
            is Exchange.Ok -> {
                // Signed out (or signed in anew) while the server answered (owner, 16 Dec 2026: «خروج می‌زنم، اپ را
                // می‌بندم و باز می‌کنم، هنوز لاگینم»): the old session's tokens are not written back.
                if (read().second != refresh) {
                    runCatching { Monitoring.event("auth_renewal_after_sign_out") }
                    throw ApiException(401, tr("وارد نشده‌اید", "You're not signed in"))
                }
                save(answer.tokens)
                return answer.tokens.access
            }
            Exchange.Rejected -> {
                // Renewed elsewhere in the meantime: the saved tokens are newer than the one that was refused.
                val (access, saved) = read()
                if (saved.isNotEmpty() && saved != refresh) {
                    if (access.isNotEmpty() && valid(access)) return access
                    if (retriesLeft > 0) return renew(saved, retriesLeft - 1)
                }
                Monitoring.event("signed_out", mapOf("why" to "refresh_refused"))
                signOut()
                throw ApiException(401, tr("نشست کاربری منقضی شده است", "Your session has expired"))
            }
        }
    }

    companion object {
        /** Shared by every instance: the app has many MirzaApi objects but one sign-in. */
        private val LOCK = Any()
    }
}

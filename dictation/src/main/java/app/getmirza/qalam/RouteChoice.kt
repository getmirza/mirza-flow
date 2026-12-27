package app.getmirza.qalam

/** How long after a failed connection the Iran route is left alone. */
const val IRAN_RETRY_MS = 10 * 60 * 1000L

/** Which server the live dictation link goes to (the manual switch; automatic choosing is a later design). */
object RouteChoice {
    const val IRAN_HOST = "ir.getmirza.ir"
    private const val MAIN_HOST = "getmirza.ir"

    /** [base] with its main host swapped for the Iran relay when [chosen] and the relay has not failed lately. */
    fun base(base: String, chosen: Boolean, sinceFailureMs: Long): String =
        if (chosen && sinceFailureMs >= IRAN_RETRY_MS) base.replaceFirst("://$MAIN_HOST/", "://$IRAN_HOST/") else base
}

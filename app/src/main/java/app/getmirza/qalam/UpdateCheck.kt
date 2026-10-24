package app.getmirza.qalam

/**
 * Decides whether to offer an app update from the backend's `/dictation/config`.
 * Pure Kotlin so it is unit-tested on the JVM.
 */
object UpdateCheck {
    data class Offer(
        val version: String,
        val url: String,
        val changelog: String,
        /** The running version is below `min_version`: the dialog cannot be dismissed. */
        val required: Boolean,
    )

    /** Only our own site may hand out APKs. */
    private val trustedUrl = Regex("^https://getmirza\\.ir/[^\\s]*\\.apk$")

    fun offer(latest: String?, minVersion: String?, url: String?, changelog: String?, current: String): Offer? {
        if (latest.isNullOrBlank() || url == null || !trustedUrl.matches(url)) return null
        if (!isNewer(latest, current)) return null
        val required = !minVersion.isNullOrBlank() && isNewer(minVersion, current)
        return Offer(latest.trim(), url, changelog.orEmpty().trim(), required)
    }

    /** True when [a] is a higher dotted version than [b] ("0.9.32" > "0.9.31", "1.0" > "0.9.99"). */
    fun isNewer(a: String, b: String): Boolean {
        val x = a.trim().split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.trim().split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }
}

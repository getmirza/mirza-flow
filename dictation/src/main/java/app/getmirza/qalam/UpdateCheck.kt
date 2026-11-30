package app.getmirza.qalam

/**
 * Decides whether to offer an app update. Two channels: the public one (the backend's `/dictation/config`, which
 * reads `getmirza.ir/app/latest.json`) and, for test builds only, `getmirza.ir/app/beta/latest.json`. A test build
 * looks at both and takes the newer, so it can also move on to a public release.
 * Pure Kotlin so it is unit-tested on the JVM.
 */
object UpdateCheck {
    data class Offer(
        val version: String,
        val url: String,
        val changelog: String,
        /** The running version is below `min_version`: the dialog cannot be dismissed. */
        val required: Boolean,
        /** The file's SHA-256 and size as published; the download is checked against them when given. */
        val sha256: String? = null,
        val sizeBytes: Long = 0,
        val channel: String = STABLE,
    )

    const val STABLE = "stable"
    const val BETA = "beta"

    /**
     * Whether the app reads its test list ([AppIdentity.betaUpdateUrl]): test builds do, and so does every app with
     * no public release announced by the server (the keyboard app: its list on the site is the only place its new
     * versions appear). Before this, a keyboard build not marked as a test build looked nowhere, and «بررسی
     * به‌روزرسانی» said at once to check the internet (owner, 16 Nov).
     */
    fun readsTestList(channel: String, hasPublicRelease: Boolean): Boolean = channel == BETA || !hasPublicRelease

    /** Only our own site may hand out APKs. */
    private val trustedUrl = Regex("^https://getmirza\\.ir/[^\\s]*\\.apk$")
    private val sha = Regex("^[0-9a-f]{64}$")

    fun offer(
        latest: String?,
        minVersion: String?,
        url: String?,
        changelog: String?,
        current: String,
        sha256: String? = null,
        sizeBytes: Long = 0,
        channel: String = STABLE,
    ): Offer? {
        if (latest.isNullOrBlank() || url == null || !trustedUrl.matches(url)) return null
        if (!isNewer(latest, current)) return null
        val required = !minVersion.isNullOrBlank() && isNewer(minVersion, current)
        val hash = sha256?.trim()?.lowercase()?.takeIf { sha.matches(it) }
        return Offer(latest.trim(), url, changelog.orEmpty().trim(), required, hash, sizeBytes.coerceAtLeast(0), channel)
    }

    /** The newest of the offers; on equal versions the public one wins. Null when there is none. */
    fun newest(vararg offers: Offer?): Offer? =
        offers.filterNotNull().fold(null as Offer?) { best, o -> if (best == null || isNewer(o.version, best.version)) o else best }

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

    /**
     * A saved download state about a version the app already runs (or an older one) is no longer news: the user
     * installed it by hand, or Android finished the install while the app was closed. Without this, «نسخه‌ی تازه آماده
     * است» stayed on the screen of an app that already was that version (owner's phone, 15 Nov).
     */
    fun stillNews(saved: UpdateDownloads.State, running: String): UpdateDownloads.State =
        if (saved.phase != UpdateDownloads.Phase.IDLE && saved.version != null && !isNewer(saved.version, running)) UpdateDownloads.State() else saved

    /**
     * WorkManager stopped the download while it ran (the system, not the person: a cancel clears the saved state first).
     * It did not finish, so it must say so and not stay «در حال دریافت» on the card and in the notification.
     */
    fun stoppedMidDownload(saved: UpdateDownloads.State, version: String): Boolean =
        saved.phase == UpdateDownloads.Phase.DOWNLOADING && saved.version == version

    /**
     * A saved «در حال دریافت» with no queued or running work behind it (left over when the process was killed): it
     * does not block «به‌روزرسانی»; the download starts again.
     */
    fun downloadIsStale(saved: UpdateDownloads.State, version: String, workAlive: Boolean): Boolean =
        saved.phase == UpdateDownloads.Phase.DOWNLOADING && saved.version == version && !workAlive

    /**
     * The person asked to install [version]; the mark is kept until that install opens. It holds an offer back only while
     * that download runs or its file is ready. Otherwise it is stale (the download failed or was cancelled, or the
     * permission screen was closed before the download began), and the offer must come back.
     */
    fun installStillAsked(asked: String?, version: String, saved: UpdateDownloads.State): Boolean =
        asked == version && saved.version == version &&
            (saved.phase == UpdateDownloads.Phase.DOWNLOADING || saved.phase == UpdateDownloads.Phase.READY)
}

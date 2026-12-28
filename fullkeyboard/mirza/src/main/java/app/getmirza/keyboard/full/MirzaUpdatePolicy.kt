package app.getmirza.keyboard.full

import app.getmirza.qalam.Dates
import app.getmirza.qalam.tr

/**
 * One version of the full keyboard as its list on getmirza.ir announces it (the JSON contract is in
 * keyboard/UPDATES.md). [versionCode] decides what is newer: the names («1.0.16-alpha17») do not compare as numbers.
 */
data class MirzaUpdateFeed(
    val versionName: String,
    val versionCode: Int,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    /** The lowest Android API level the version runs on. */
    val minSdk: Int = 0,
    /** Security or server incompatibility: the chip cannot be closed (spec ر۵). Typing is never blocked. */
    val forced: Boolean = false,
    val notes: String = "",
    val channel: String = STABLE,
) {
    companion object {
        const val STABLE = "stable"
        const val BETA = "beta"
        const val ALPHA = "alpha"
        /** The debug-only test address (keyboard/UPDATES.md, emulator test). */
        const val TEST = "test"
    }
}

/**
 * Where this build looks for new versions, and whether it may install them itself. The full keyboard has its own
 * lists, apart from the voice keyboard's (app/beta/keyboard/) and Qalam's (app/, app/beta/).
 */
data class MirzaUpdateConfig(
    /** (address of a latest.json, its channel), read in this order. */
    val lists: List<Pair<String, String>>,
    /** Debug builds with a test address: APKs from this origin are trusted too. Always null in a release build. */
    val debugOrigin: String?,
    /** "" for the site build; "bazaar" or "myket" for a store build (U3). */
    val store: String,
    /** Downloads and installs by itself: never in a store build. */
    val selfUpdate: Boolean,
) {
    /** The lists to read now. A store build is updated by its store, so it never reads the alpha list. */
    fun listsFor(alphaUser: Boolean): List<Pair<String, String>> =
        if (alphaUser && selfUpdate) lists + (ALPHA_LIST to MirzaUpdateFeed.ALPHA) else lists

    companion object {
        const val STABLE_LIST = "https://getmirza.ir/app/keyboard-full/latest.json"
        const val BETA_LIST = "https://getmirza.ir/app/beta/keyboard-full/latest.json"
        /** The alpha versions: read only for the accounts the server names ([MirzaUpdater]), whatever build they run. */
        const val ALPHA_LIST = "https://getmirza.ir/app/beta/keyboard-full/alpha.json"
        private val testAddress = Regex("^https?://[^/\\s]+/\\S*$")

        /**
         * [testUrl] is the debug-only override (a file the emulator test writes); a release build ignores it, so it
         * only ever reads getmirza.ir. Test builds (channel beta) read the public list too and take the newer.
         */
        fun build(debug: Boolean, channel: String, store: String, inAppUpdate: Boolean, testUrl: String?): MirzaUpdateConfig {
            val selfUpdate = inAppUpdate && store.isEmpty()
            val test = testUrl?.trim()?.takeIf { debug && testAddress.matches(it) }
            if (test != null) return MirzaUpdateConfig(listOf(test to MirzaUpdateFeed.TEST), origin(test), store, selfUpdate)
            val lists = listOf(STABLE_LIST to MirzaUpdateFeed.STABLE) +
                if (channel == MirzaUpdateFeed.BETA) listOf(BETA_LIST to MirzaUpdateFeed.BETA) else emptyList()
            return MirzaUpdateConfig(lists, null, store, selfUpdate)
        }

        private fun origin(url: String): String = Regex("^https?://[^/]+").find(url)!!.value
    }
}

/** The update decisions of the full keyboard (spec ر۳–ر۷), apart from Android: MirzaUpdatePolicyTest. */
object MirzaUpdatePolicy {
    private const val HOUR = 60 * 60 * 1000L
    /** Background checks: at most one per this time, so at most six a day. */
    const val CHECK_EVERY_MS = 4 * HOUR

    /** The largest APK the keyboard downloads (today's build is about 60 MB); a bigger list entry is ignored. */
    const val MAX_APK_BYTES = 150L * 1024 * 1024
    /** The largest latest.json read (a list is under 2 KB); a bigger answer counts as no answer. */
    const val MAX_FEED_BYTES = 64 * 1024
    /** The longest notes and version name kept from a list (shown in «تازه‌ها» and the settings dialog). */
    const val NOTES_MAX = 2_000
    const val NAME_MAX = 40
    /** The only folders an APK of the full keyboard comes from (keyboard/UPDATES.md). */
    val RELEASE_FOLDERS = listOf("/app/keyboard-full/", "/app/beta/keyboard-full/")

    private val sha = Regex("^[0-9a-f]{64}$")
    private val apkName = Regex("^[A-Za-z0-9._-]+\\.apk$")

    /**
     * Only Mirza's site hands out the app (U-2): https, host exactly getmirza.ir, no port, user, query or fragment,
     * a path already in normal form inside a release folder ([RELEASE_FOLDERS]) naming one .apk file. A debug build's
     * test address: the same rules on its own origin, any folder.
     */
    fun trusted(url: String, debugOrigin: String?): Boolean = trustedFile(url, debugOrigin, RELEASE_FOLDERS, apkName)

    /** [trusted]'s rules for any file of the site: one file named by [name] right inside one of [folders] (U2 packs too). */
    fun trustedFile(url: String, debugOrigin: String?, folders: List<String>, name: Regex): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val path = uri.rawPath ?: return false
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null || uri.isOpaque) return false
        if ('%' in path || "//" in path || path.split('/').any { it == "." || it == ".." }) return false
        if (!name.matches(path.substringAfterLast('/'))) return false
        if (debugOrigin != null && url.startsWith("$debugOrigin/")) return true
        return uri.scheme == "https" && uri.rawAuthority == "getmirza.ir" && uri.host == "getmirza.ir" && uri.port == -1 &&
            folders.any { path.startsWith(it) && '/' !in path.removePrefix(it) }
    }

    /** A list entry the keyboard may act on now: [pick]'s rules, also for an offer kept from an earlier run (U-2). */
    fun usable(f: MirzaUpdateFeed, running: Int, sdk: Int, debugOrigin: String?): Boolean =
        f.versionCode > running && trusted(f.url, debugOrigin) && sha.matches(f.sha256) && f.sizeBytes in 1..MAX_APK_BYTES && f.minSdk <= sdk

    /**
     * The version to offer: newer than [running], from a trusted address, with its size and SHA-256 (nothing is
     * installed that cannot be checked), for this Android. The highest version code wins; on a tie the public list.
     */
    fun pick(feeds: List<MirzaUpdateFeed?>, running: Int, sdk: Int, debugOrigin: String?): MirzaUpdateFeed? =
        feeds.filterNotNull()
            .filter { usable(it, running, sdk, debugOrigin) }
            .maxWithOrNull(compareBy<MirzaUpdateFeed>({ it.versionCode }, { if (it.channel == MirzaUpdateFeed.STABLE) 1 else 0 }))

    /**
     * A text from the server, as the keyboard shows it (U-5): no control or formatting characters (bidi overrides,
     * escapes) except line breaks and the half-space, at most [max] characters.
     */
    fun clean(text: String, max: Int, lines: Boolean): String {
        val out = StringBuilder()
        for (c in text) {
            val keep = when {
                c == '\n' -> lines
                c == '\u200C' -> true
                Character.isISOControl(c) -> false
                Character.getType(c) == Character.FORMAT.toInt() -> false
                else -> true
            }
            if (keep) out.append(c)
            if (out.length >= max) break
        }
        return out.toString().trim()
    }

    /** A background check: after the first unlock, at most every [CHECK_EVERY_MS]; a clock set back allows one. */
    fun checkDue(now: Long, lastTry: Long, unlocked: Boolean): Boolean =
        unlocked && (lastTry <= 0 || now - lastTry >= CHECK_EVERY_MS || now < lastTry)

    /** A download by itself waits for Wi-Fi (an unmetered network); the person's tap or a forced update uses any. */
    fun anyNetwork(userAsked: Boolean, forced: Boolean): Boolean = userAsked || forced

    /** «بستن» keeps that version's chip away until the next version (spec ر۷); a forced one cannot be closed. */
    @Suppress("UNUSED_PARAMETER")
    fun dismissedUntil(now: Long): Long = Long.MAX_VALUE

    enum class Phase { IDLE, DOWNLOADING, READY, FAILED }

    /** UPDATE: «به‌روزرسانی»; DOWNLOADING: the download's progress; UPDATED: «میرزا به‌روز شد» after a silent install. */
    enum class ChipKind { UPDATE, DOWNLOADING, UPDATED }

    data class Chip(val kind: ChipKind, val dismissible: Boolean, val percent: Int? = null)

    data class ChipInput(
        val offerCode: Int?,
        val forced: Boolean,
        val phase: Phase,
        val percent: Int?,
        /** The version installed silently whose notice has not been shown yet. */
        val noticeCode: Int?,
        val dismissedCode: Int,
        /** Kept for the stored value; a closed version stays away until the next version whatever it says (ر۷). */
        val dismissedUntil: Long,
        val now: Long,
        /** A key was pressed since the keyboard opened: word suggestions own the bar (spec ر۷). */
        val typing: Boolean,
    )

    /**
     * What the top bar's update chip shows when the keyboard opens. Typing hides it; a closed chip stays away until
     * the next version (spec ر۷), unless it is forced. The bar itself puts a fresh clipboard chip first (MirzaTopBar).
     */
    fun chip(i: ChipInput): Chip? = when {
        i.typing -> null
        i.noticeCode != null -> Chip(ChipKind.UPDATED, dismissible = true)
        i.offerCode == null -> null
        !i.forced && i.dismissedCode == i.offerCode -> null
        i.phase == Phase.DOWNLOADING -> Chip(ChipKind.DOWNLOADING, !i.forced, i.percent)
        else -> Chip(ChipKind.UPDATE, !i.forced)
    }

    /** What decides a silent install (Android's PackageInstaller.SessionParams.setRequireUserAction rules). */
    data class Device(
        val sdk: Int,
        val targetSdk: Int,
        /** «اجازه‌ی نصب از این برنامه» is on (PackageManager.canRequestPackageInstalls). */
        val canRequestInstalls: Boolean,
        /** The manifest declares UPDATE_PACKAGES_WITHOUT_USER_ACTION. */
        val declaresSilentPermission: Boolean,
        /** Android 14+: the app that owns this app's updates (InstallSourceInfo.updateOwnerPackageName), or null. */
        val updateOwner: String?,
        val packageName: String,
        /** Android asked the person anyway on an earlier silent try (a phone maker's rule): from then on a tap. */
        val silentRefused: Boolean = false,
    )

    /**
     * The lowest target API level Android accepts for an update without the person's tap, per Android version
     * (PackageInstaller.SessionParams.setRequireUserAction, read 25 Nov 2026). Later versions raise it; two below
     * the phone's level is the pattern so far.
     */
    fun minTargetForSilent(sdk: Int): Int = when {
        sdk <= 32 -> 29
        sdk == 33 -> 30
        sdk == 34 -> 31
        sdk == 35 -> 33
        sdk == 36 -> 34
        sdk == 37 -> 35
        else -> sdk - 2
    }

    /**
     * Android 12+ installs an update of the app by itself without a tap when: the session asks for it, the app's
     * target is recent enough, the installer updates itself (and no store owns its updates), it holds «install from
     * this app», and it declares UPDATE_PACKAGES_WITHOUT_USER_ACTION.
     */
    fun silentPossible(d: Device): Boolean =
        d.sdk >= 31 && d.canRequestInstalls && d.declaresSilentPermission && d.targetSdk >= minTargetForSilent(d.sdk) &&
            (d.updateOwner == null || d.updateOwner == d.packageName) && !d.silentRefused

    enum class Route { NONE, STORE_PAGE, ASK_PERMISSION, SILENT, PROMPT }

    fun route(store: String, selfUpdate: Boolean, d: Device): Route = when {
        store.isNotEmpty() -> Route.STORE_PAGE
        !selfUpdate -> Route.NONE
        !d.canRequestInstalls -> Route.ASK_PERMISSION
        silentPossible(d) -> Route.SILENT
        else -> Route.PROMPT
    }

    /**
     * A silent install only while the keyboard is not on screen (spec ر۳), also after the person's tap (review R5);
     * on the prompt route Android shows its own install screen, so the tap goes ahead.
     */
    fun commitNow(route: Route, keyboardShowing: Boolean, userTapped: Boolean): Boolean = when (route) {
        Route.SILENT -> !keyboardShowing
        Route.PROMPT -> userTapped
        else -> false
    }

    fun storePage(store: String, packageName: String): String? = when (store) {
        "bazaar" -> "bazaar://details?id=$packageName"
        "myket" -> "myket://details?id=$packageName"
        else -> null
    }

    fun storeWeb(store: String, packageName: String): String? = when (store) {
        "bazaar" -> "https://cafebazaar.ir/app/$packageName"
        "myket" -> "https://myket.ir/app/$packageName"
        else -> null
    }

    /** [NOT_FOUND]: the site answered, but with an error or a list that cannot be read (owner, 1 Dec: not «internet»). */
    enum class Answer { NOT_REACHED, NOT_FOUND, LATEST, FOUND }

    /**
     * «بررسی به‌روزرسانی»: "you have the latest" only when every list really answered ([all]). [siteAnswered]: some
     * list got an answer from the site that was not a usable list (an error status, a redirect, too long, not JSON, no
     * version in it); then the connection works and the message must not blame it. One list read and another not is
     * "nothing found now", not "the latest" (review of alpha53, 1 Dec).
     */
    fun answer(reached: Boolean, offer: MirzaUpdateFeed?, siteAnswered: Boolean = false, all: Boolean = reached): Answer = when {
        offer != null -> Answer.FOUND
        reached && all && !siteAnswered -> Answer.LATEST
        reached || siteAnswered -> Answer.NOT_FOUND
        else -> Answer.NOT_REACHED
    }

    /** A list the site answered with an error or that could not be read: status or reason (owner, 1 Dec). */
    const val LIST_ERROR = "full_update_list_error"
    const val FOUND = "full_update_found"
    const val DOWNLOADED = "full_update_downloaded"
    const val INSTALL_STARTED = "full_update_install_started"
    const val INSTALLED = "full_update_installed"
    const val FAILED = "full_update_failed"

    /** A usage event (spec ر۶): the version, its channel and codes; never the notes or anything typed. */
    fun event(name: String, feed: MirzaUpdateFeed?, extra: Map<String, Any?> = emptyMap()): Pair<String, Map<String, Any?>> {
        val props = linkedMapOf<String, Any?>()
        if (feed != null) {
            props["version_code"] = feed.versionCode
            props["channel"] = feed.channel
            props["forced"] = feed.forced
        }
        props.putAll(extra)
        return name to props
    }

    /** [stage]: check, download or install; [raw] becomes a short code ([reason]), so no message text rides along. */
    fun failed(feed: MirzaUpdateFeed?, stage: String, raw: String): Pair<String, Map<String, Any?>> =
        event(FAILED, feed, mapOf("stage" to stage, "reason" to reason(raw)))

    fun reason(raw: String): String {
        val r = raw.lowercase()
        return when {
            "sha" in r -> "sha_mismatch"
            "size" in r -> "size_mismatch"
            else -> Regex("http (\\d{3})").find(r)?.let { "http_${it.groupValues[1]}" }
                ?: r.replace(Regex("[^a-z0-9_]+"), "_").trim('_').take(32).ifEmpty { "unknown" }
        }
    }
}

/**
 * WorkManager switched one of its own components in this app on or off (ACTION_PACKAGE_CHANGED naming only
 * `androidx.work.` classes): what it does around the update download. The engine read it as an add-on change and hid
 * the keys (AnySoftKeyboard.onCriticalPackageChanged), so this one change is skipped. Any other component of this
 * app (a language pack, a theme), or the app itself, still reloads the add-ons (U-4).
 */
object MirzaOwnPackageChange {
    private const val WORK_MANAGER = "androidx.work."

    fun componentsOnly(action: String?, packageName: String?, own: String, changed: Array<String>?): Boolean =
        action == "android.intent.action.PACKAGE_CHANGED" && packageName == own && !changed.isNullOrEmpty() &&
            changed.all { it.startsWith(WORK_MANAGER) }
}

/** The update's short Persian texts (persian-writing skill: short and plain). */
object MirzaUpdateText {
    /** A version name kept left to right inside Persian text («۱.۰.۱۹-alpha۲۰», not «alpha۲۰-۱.۰.۱۹»). */
    fun version(name: String) = "\u2066${Dates.persianDigits(name)}\u2069"

    fun answer(answer: MirzaUpdatePolicy.Answer, running: String): String = when (answer) {
        MirzaUpdatePolicy.Answer.NOT_REACHED -> tr("بررسی نشد؛ اتصال اینترنت را ببینید و دوباره بزنید.", "Couldn't check; check your connection and try again.")
        MirzaUpdatePolicy.Answer.NOT_FOUND -> tr("الان نسخه‌ی تازه‌ای پیدا نشد؛ بعداً دوباره بررسی کنید.", "No new version was found now; check again later.")
        MirzaUpdatePolicy.Answer.LATEST -> tr("نسخه‌ی شما (${version(running)}) تازه‌ترین است.", "Your version ($running) is the latest.")
        MirzaUpdatePolicy.Answer.FOUND -> tr("نسخه‌ی تازه آماده است.", "A new version is ready.")
    }

    val chipUpdate get() = tr("به‌روزرسانی", "Update")
    val chipReady get() = tr("نسخه‌ی تازه‌ی میرزا آماده است", "A new Mirza version is ready")
    val chipForced get() = tr("این نسخه باید به‌روز شود", "This version must be updated")
    fun chipDownloading(percent: Int?) =
        tr("در حال دریافت نسخه‌ی تازه", "Downloading the new version") + (percent?.let { " ${Dates.persianDigits(it.toString())}٪" } ?: "…")
    val chipUpdated get() = tr("میرزا به‌روز شد", "Mirza was updated")
    val chipNotes get() = tr("تازه‌ها", "What's new")
    val close get() = tr("بستن", "Close")
}

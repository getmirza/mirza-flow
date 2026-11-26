package app.getmirza.keyboard.full

/**
 * The kinds of content pack (spec ر۱, work package U2): data the keyboard reads, updated apart from the app.
 * [asset] is the built-in copy the app always ships ("" = no built-in copy and no reader yet); [builtin] is that
 * copy's pack version: a pack is used only when it is newer, so an app update that ships newer tables wins.
 */
enum class MirzaPackKind(val id: String, val asset: String, val builtin: Int) {
    DICTIONARY("dictionary", MirzaTypoFix.ASSET, 1),
    HALF_SPACE("half_space", MirzaHalfSpace.ASSET, 1),
    NEXT_WORDS("next_words", MirzaNextWords.ASSET, 1),
    LETTERS("letters", "", 0),
    EMOJI("emoji", "emoji.tsv", 1),
    STICKERS("stickers", "", 0),
    THEMES("themes", "", 0),
    VOICE_COMMANDS("voice_commands", "", 0);

    companion object {
        fun of(id: String): MirzaPackKind? = entries.firstOrNull { it.id == id }
    }
}

/** One pack as the manifest names it (keyboard/UPDATES.md, section 7). */
data class MirzaPackEntry(
    val kind: MirzaPackKind,
    val version: Int,
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    /** The lowest app versionCode that can read this pack; an older app skips it. */
    val minVersionCode: Int = 0,
    val channel: String = MirzaUpdateFeed.STABLE,
) {
    /** The one name of a pack file: its version and digest. */
    val key get() = "$version:$sha256"
}

/** Where this build reads its pack manifest and remote settings. Only getmirza.ir, except a debug build's test address. */
data class MirzaPackConfig(
    /** (address of a manifest.json, its channel), read in this order. */
    val manifests: List<Pair<String, String>>,
    /** settings.json addresses: the first that answers with a good document wins. */
    val settings: List<String>,
    val debugOrigin: String?,
) {
    companion object {
        const val STABLE_MANIFEST = "https://getmirza.ir/app/keyboard-full/packs/manifest.json"
        const val BETA_MANIFEST = "https://getmirza.ir/app/beta/keyboard-full/packs/manifest.json"
        const val STABLE_SETTINGS = "https://getmirza.ir/app/keyboard-full/settings.json"
        const val BETA_SETTINGS = "https://getmirza.ir/app/beta/keyboard-full/settings.json"
        private val testBase = Regex("^https?://[^/\\s]+/\\S*$")

        /** [testBase] (debug builds only): a folder holding packs/manifest.json and settings.json. */
        fun build(debug: Boolean, channel: String, testBaseUrl: String?): MirzaPackConfig {
            val test = testBaseUrl?.trim()?.takeIf { debug && testBase.matches(it) }?.let { if (it.endsWith('/')) it else "$it/" }
            if (test != null) {
                val origin = Regex("^https?://[^/]+").find(test)!!.value
                return MirzaPackConfig(listOf("${test}packs/manifest.json" to MirzaUpdateFeed.TEST), listOf("${test}settings.json"), origin)
            }
            val beta = channel == MirzaUpdateFeed.BETA
            return MirzaPackConfig(
                listOf(STABLE_MANIFEST to MirzaUpdateFeed.STABLE) + if (beta) listOf(BETA_MANIFEST to MirzaUpdateFeed.BETA) else emptyList(),
                (if (beta) listOf(BETA_SETTINGS) else emptyList()) + STABLE_SETTINGS,
                null,
            )
        }
    }
}

/** The pack and remote-settings decisions (spec ر۱, ر۲), apart from Android and the network: MirzaPackPolicyTest. */
object MirzaPackPolicy {
    /** The largest pack downloaded (today's largest table, the next words, is 2.6 MB). */
    const val MAX_PACK_BYTES = 16L * 1024 * 1024
    /** The largest manifest or settings document read; a longer answer counts as no answer. */
    const val MAX_DOC_BYTES = 64 * 1024
    /** The only manifest format this app reads; another one is ignored as a whole. */
    const val FORMAT = 1
    /** Refused pack builds remembered per kind (a refused one is never downloaded again). */
    const val REFUSED_KEEP = 8
    val PACK_FOLDERS = listOf("/app/keyboard-full/packs/", "/app/beta/keyboard-full/packs/")

    private val sha = Regex("^[0-9a-f]{64}$")
    private val packName = Regex("^[A-Za-z0-9._-]+$")

    /** A pack file's address: the same rules as the APK's (U1, U-2), in a packs folder. */
    fun trusted(url: String, debugOrigin: String?): Boolean =
        MirzaUpdatePolicy.trustedFile(url, debugOrigin, PACK_FOLDERS, packName)

    enum class Decision { DOWNLOAD, HAVE, NEEDS_APP, REFUSED, UNTRUSTED }

    /**
     * What to do with one manifest entry. [have] is the newest version on the phone for its kind (built-in, in use or
     * waiting for the next open). A pack that needs a newer app is skipped, never half-used.
     */
    fun decide(e: MirzaPackEntry, running: Int, have: Int, refused: Collection<String>, debugOrigin: String?): Decision = when {
        !trusted(e.url, debugOrigin) || !sha.matches(e.sha256) || e.sizeBytes !in 1..MAX_PACK_BYTES || e.version <= 0 -> Decision.UNTRUSTED
        e.version <= have -> Decision.HAVE
        e.key in refused -> Decision.REFUSED
        e.minVersionCode > running -> Decision.NEEDS_APP
        else -> Decision.DOWNLOAD
    }

    /** Per kind, the newest entry over all manifests; on a tie the public list. */
    fun newest(entries: List<MirzaPackEntry>): Map<MirzaPackKind, MirzaPackEntry> =
        entries.groupBy { it.kind }.mapValues { (_, list) ->
            list.maxWith(compareBy<MirzaPackEntry>({ it.version }, { if (it.channel == MirzaUpdateFeed.STABLE) 1 else 0 }))
        }

    /** Background look for packs and settings at keyboard open: at most every [hours]; a clock set back allows one. */
    fun checkDue(now: Long, lastTry: Long, hours: Int): Boolean =
        lastTry <= 0 || now < lastTry || now - lastTry >= hours * 60L * 60 * 1000

    /** One remote setting, with the value used when the server says nothing, or before it ever answered. */
    sealed class Setting(val key: String) {
        class Switch(key: String, val default: Boolean) : Setting(key)
        class Number(key: String, val default: Int, val min: Int, val max: Int) : Setting(key)
    }

    /**
     * The remote settings this app reads (spec ر۲). Add a key here with its safe default before any code reads it;
     * keys the app does not know are ignored, so a newer server never breaks an older app.
     */
    val SETTINGS: List<Setting> = listOf(
        /** Content packs on or off: off means the built-in copies are used and nothing is downloaded (a kill switch). */
        Setting.Switch("packs", true),
        /** The app's background update look (U1) on or off; «بررسی به‌روزرسانی» in the settings page always works. */
        Setting.Switch("update_check", true),
        /** Hours between background looks for packs and settings. */
        Setting.Number("check_hours", 6, 1, 168),
    )

    data class Settings(val values: Map<String, Any>) {
        fun switch(key: String): Boolean = values[key] as? Boolean ?: (SETTINGS.first { it.key == key } as Setting.Switch).default
        fun number(key: String): Int = values[key] as? Int ?: (SETTINGS.first { it.key == key } as Setting.Number).default

        companion object {
            val DEFAULTS = Settings(emptyMap())
        }
    }

    /**
     * A settings document from the server ([format], and its "switches" and "numbers" as read), or null when it is
     * not good: another format, a known key of the wrong type, or a number out of its range. A bad document is
     * refused as a whole, so the last good one stays (spec ر۲).
     */
    fun settings(format: Int, switches: Map<String, Any?>, numbers: Map<String, Any?>): Settings? {
        if (format != FORMAT) return null
        val out = HashMap<String, Any>()
        for (s in SETTINGS) when (s) {
            is Setting.Switch -> if (s.key in switches) out[s.key] = switches[s.key] as? Boolean ?: return null
            is Setting.Number -> if (s.key in numbers) {
                val v = numbers[s.key]
                val n = (v as? Number)?.takeIf { it.toDouble() == Math.floor(it.toDouble()) }?.toLong() ?: return null
                if (n !in s.min..s.max) return null
                out[s.key] = n.toInt()
            }
        }
        return Settings(out)
    }

    const val READY = "full_pack_ready"
    const val SWITCHED = "full_pack_switched"
    const val ROLLED_BACK = "full_pack_rolled_back"
    const val FAILED = "full_pack_failed"
    const val SKIPPED = "full_pack_skipped"
    const val SETTINGS_REJECTED = "full_settings_rejected"

    /** A usage event: the pack's kind and version and a short reason; never its content. */
    fun event(name: String, kind: MirzaPackKind?, version: Int?, reason: String? = null): Pair<String, Map<String, Any?>> {
        val props = linkedMapOf<String, Any?>()
        if (kind != null) props["kind"] = kind.id
        if (version != null) props["version"] = version
        if (reason != null) props["reason"] = reason
        return name to props
    }
}

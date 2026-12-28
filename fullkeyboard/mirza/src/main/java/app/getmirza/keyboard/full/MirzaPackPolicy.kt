package app.getmirza.keyboard.full

import app.getmirza.qalam.RemoteFlags

/**
 * The kinds of content pack (spec ر۱, work package U2): data the keyboard reads, updated apart from the app.
 * [asset] is the built-in copy the app always ships ("" = no built-in copy and no reader yet); [builtin] is that
 * copy's pack version: a pack is used only when it is newer, so an app update that ships newer tables wins.
 * One pack of a kind is bounded before and while its table is built (reviews 1 and 2): [maxBytes] of file, [maxRows]
 * lines, [maxWords] words in all, [maxDistinct] different words and [maxMemory] bytes of parsed table as
 * [MirzaPackPolicy.memory] estimates them. A kind with [maxBytes] 0 has no reader that takes packs today and
 * downloads nothing.
 */
enum class MirzaPackKind(
    val id: String,
    val asset: String,
    val builtin: Int,
    val maxBytes: Long = 0,
    val maxRows: Int = 0,
    val maxWords: Int = 0,
    val maxDistinct: Int = 0,
    val maxMemory: Long = 0,
) {
    // Built-in today: 1.35 MB, 78,664 words.
    DICTIONARY("dictionary", MirzaTypoFix.ASSET, 1, 4L shl 20, 240_000, 240_000, 240_000, 8L shl 20),
    // Built-in today: 164 KB, 4,694 pairs.
    HALF_SPACE("half_space", MirzaHalfSpace.ASSET, 1, 1L shl 20, 20_000, 40_000, 40_000, 6L shl 20),
    // Built-in today: 2.6 MB, 63,697 lines, 64,272 different words, 229,281 next words; parsed about 3 MB.
    NEXT_WORDS("next_words", MirzaNextWords.ASSET, 1, 6L shl 20, 150_000, 700_000, 200_000, 12L shl 20),
    LETTERS("letters", "", 0),
    // The emoji panel still reads its asset: no pack until it reads them.
    EMOJI("emoji", "emoji.tsv", 1),
    // Not one table file: each sticker pack is a folder with its own id, limits and reader ([MirzaStickerPacks]).
    STICKERS("stickers", "", 0),
    THEMES("themes", "", 0),
    VOICE_COMMANDS("voice_commands", "", 0),
    // Occasions, verses and courtesy phrases (spec ه۳, ه۵; WP I3). Built-in today: about 14 KB, 125 lines.
    IRANIAN_TEXTS("iranian_texts", MirzaIranianTexts.ASSET, 1, 256L shl 10, 4_000, 4_000, 4_000, 2L shl 20),
    // The next-word language model (MIRZA_FORK.md): an ONNX file, 13 MB today. Not built in (owner, 15 Dec 2026: AI
    // models are downloaded later): version 1 and up come as a pack, on Wi-Fi, after the keyboard was used in Persian.
    // Debug builds keep a copy in their assets for the tests. The speed gate drops the model.
    LANGUAGE_MODEL("language_model", "", 0, 15L shl 20),
    // Its pieces (SentencePiece vocabulary, a tab and a score a line): 16,000 lines, 337 KB today.
    LANGUAGE_MODEL_PIECES("language_model_pieces", "", 0, 2L shl 20, 100_000, 100_000),
    // The English next-word model and its pieces (owner, 21 Dec 2026; [MirzaLmLanguage.ENGLISH]): 13 MB and 281 KB,
    // a pack of their own, never built in, downloaded after the keyboard was used in English or from the models page.
    LANGUAGE_MODEL_EN("language_model_en", "", 0, 15L shl 20),
    LANGUAGE_MODEL_EN_PIECES("language_model_en_pieces", "", 0, 2L shl 20, 100_000, 100_000),
    // The «میرزا» row (labels, chips, tones, translate languages): one small JSON document ([MirzaAiRow], owner, 20 Dec 2026).
    AI_ROW("ai_row", MirzaAiRow.ASSET, 1, 64L shl 10);

    /** A reader takes this kind's packs today. */
    val readable get() = maxBytes > 0

    /** The language whose next-word model this kind is a file of; null: another kind. */
    val modelLanguage get() = MirzaLmLanguage.entries.firstOrNull { this == it.model || this == it.pieces }

    /** A next-word model's two files: downloaded and dropped together (MirzaNextWordLm). */
    val isLanguageModel get() = modelLanguage != null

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
    /** A sticker pack's own name ([MirzaPackKind.STICKERS]: many packs of one kind); "" for the other kinds. */
    val id: String = "",
) {
    /** The one name of a pack file: its version and digest. */
    val key get() = "$version:$sha256"
}

/**
 * Where this build reads its signed documents ([MirzaRemoteDoc]): the pack manifest, the remote settings and the kill
 * list. Only getmirza.ir, except a debug build's test address. The names are not the unsigned `packs/manifest.json`
 * and `settings.json` of the versions up to 1.2.0-alpha17: those versions keep reading their own files.
 */
data class MirzaPackConfig(
    /** (address of a signed manifest, its channel), read in this order. */
    val manifests: List<Pair<String, String>>,
    /** Signed settings addresses: the first that answers with a good document wins. */
    val settings: List<String>,
    val debugOrigin: String?,
    /** Signed kill list addresses, read as [settings] are. */
    val kills: List<String> = emptyList(),
) {
    companion object {
        const val STABLE = "https://getmirza.ir/app/keyboard-full/remote/"
        const val BETA = "https://getmirza.ir/app/beta/keyboard-full/remote/"
        const val MANIFEST = "packs.json"
        const val SETTINGS = "settings.json"
        const val KILL = "kill.json"
        const val STABLE_MANIFEST = STABLE + MANIFEST
        const val BETA_MANIFEST = BETA + MANIFEST
        const val STABLE_SETTINGS = STABLE + SETTINGS
        const val BETA_SETTINGS = BETA + SETTINGS
        private val testBase = Regex("^https?://[^/\\s]+/\\S*$")

        /** [testBase] (debug builds only): a folder holding remote/packs.json, remote/settings.json and remote/kill.json. */
        fun build(debug: Boolean, channel: String, testBaseUrl: String?): MirzaPackConfig {
            val test = testBaseUrl?.trim()?.takeIf { debug && testBase.matches(it) }?.let { if (it.endsWith('/')) it else "$it/" }
            if (test != null) {
                val origin = Regex("^https?://[^/]+").find(test)!!.value
                return MirzaPackConfig(listOf("${test}remote/$MANIFEST" to MirzaUpdateFeed.TEST), listOf("${test}remote/$SETTINGS"), origin, listOf("${test}remote/$KILL"))
            }
            val beta = channel == MirzaUpdateFeed.BETA
            val folders = (if (beta) listOf(BETA) else emptyList()) + STABLE
            return MirzaPackConfig(
                listOf(STABLE_MANIFEST to MirzaUpdateFeed.STABLE) + if (beta) listOf(BETA_MANIFEST to MirzaUpdateFeed.BETA) else emptyList(),
                folders.map { it + SETTINGS },
                null,
                folders.map { it + KILL },
            )
        }
    }
}

/** The pack and remote-settings decisions (spec ر۱, ر۲), apart from Android and the network: MirzaPackPolicyTest. */
object MirzaPackPolicy {
    /** No pack is larger than this, whatever its kind (the per-kind limit is [MirzaPackKind.maxBytes]). */
    const val MAX_PACK_BYTES = 16L * 1024 * 1024
    /** The longest word in a table (today's longest is 17 letters). */
    const val MAX_WORD = 48
    /** The next words kept after one word (the engine shows 3 to 5). */
    const val MAX_NEXT = 16
    /** Files a kind keeps at most: a new one in use, the confirmed one before it, and one waiting. */
    const val FILES_PER_KIND = 3
    /**
     * A new pack that was started this many times and never confirmed is dropped at the next start. The same for a new
     * settings document: after two starts whose keyboard showed and was gone within [SETTLE_MS], the settings before
     * it are back.
     */
    const val MAX_ATTEMPTS = 2
    /** A keyboard that is still there this long after its first input view came up well (the settings' crash guard). */
    const val SETTLE_MS = 5_000L
    /** Hours between looks at the kill list, at keyboard open: the server's fastest way to switch a feature off. */
    const val KILL_LOOK_HOURS = 1
    /** A server's pause of the background update look ends by itself after this long (review 1, finding 5). */
    const val PAUSE_MAX_MS = 7L * 24 * 60 * 60 * 1000
    /** The background look for a forced update while the server pauses update looks. */
    const val FORCED_LOOK_MS = 24L * 60 * 60 * 1000
    /** The largest manifest or settings document read; a longer answer counts as no answer. */
    const val MAX_DOC_BYTES = 64 * 1024
    /** The only manifest format this app reads; another one is ignored as a whole. */
    const val FORMAT = 1
    /** Refused pack builds remembered per kind (a refused one is never downloaded again). */
    const val REFUSED_KEEP = 8
    val PACK_FOLDERS = listOf("/app/keyboard-full/packs/", "/app/beta/keyboard-full/packs/")

    val sha = Regex("^[0-9a-f]{64}$")
    private val packName = Regex("^[A-Za-z0-9._-]+$")

    /** A pack file's address: the same rules as the APK's (U1, U-2), in a packs folder. */
    fun trusted(url: String, debugOrigin: String?): Boolean =
        MirzaUpdatePolicy.trustedFile(url, debugOrigin, PACK_FOLDERS, packName)

    enum class Decision { DOWNLOAD, HAVE, NEEDS_APP, REFUSED, UNTRUSTED, NO_READER }

    /**
     * What to do with one manifest entry. [have] is the newest version on the phone for its kind (built-in, in use or
     * waiting for the next open). A pack that needs a newer app is skipped, never half-used. [maxBytes]: the kind's
     * limit, or a sticker pack's ([MirzaStickerPacks.MAX_PACK_BYTES]; [have] is then the version of its id).
     */
    fun decide(e: MirzaPackEntry, running: Int, have: Int, refused: Collection<String>, debugOrigin: String?, maxBytes: Long = e.kind.maxBytes): Decision = when {
        maxBytes <= 0 -> Decision.NO_READER
        e.sizeBytes > maxBytes -> Decision.UNTRUSTED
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

    /**
     * The bytes a kind's parsed table takes, from above: the dictionary as one char array with an offset and a score a
     * word; the half-space pairs as a hash map of strings; the next words as [MirzaNextWords.Compact] (one char array
     * of the [distinct] words, six numbers a word, one a line and one a next word).
     */
    fun memory(kind: MirzaPackKind, rows: Int, distinct: Int, chars: Long, words: Int): Long = when (kind) {
        MirzaPackKind.DICTIONARY -> 2 * chars + 5L * rows
        MirzaPackKind.HALF_SPACE -> 2 * chars + 160L * rows
        MirzaPackKind.NEXT_WORDS -> 2 * chars + 24L * distinct + 4L * rows + 4L * words
        else -> Long.MAX_VALUE
    }

    /**
     * A pack's text fits its kind before any table is built from it (review 1, finding 1): at most [MirzaPackKind.maxRows]
     * lines and [MirzaPackKind.maxWords] words, words up to [MAX_WORD] letters; dictionary lines "word<TAB>score" sorted
     * as the typo fixer searches them; half-space lines "typed<TAB>spelling" where the spelling is the typed word with
     * only half-spaces or spaces added; next-word lines "word<TAB>next next ..." with at most [MAX_NEXT] next words.
     * The dictionary and the half-space table also stay under [MirzaPackKind.maxMemory]; the next-word reader counts
     * its different words itself and stops at its limits ([MirzaNextWords.Compact.parse]).
     */
    fun fits(kind: MirzaPackKind, text: String): Boolean {
        if (!kind.readable || text.length > kind.maxBytes) return false
        // One record a line in its own format (MirzaIranianTexts.parse): good as a whole or refused.
        if (kind == MirzaPackKind.AI_ROW) return MirzaAiRow.parse(text) != null
        if (kind == MirzaPackKind.IRANIAN_TEXTS) return text.lineSequence().count { it.isNotEmpty() } <= kind.maxRows && MirzaIranianTexts.parse(text) != null
        var rows = 0
        var words = 0
        var chars = 0L
        var last: String? = null
        fun word(w: String) = w.isNotEmpty() && w.length <= MAX_WORD && w.none { it == '\t' || it == '\r' || Character.isISOControl(it) }
        for (line in text.lineSequence()) {
            if (line.isEmpty()) continue
            if (++rows > kind.maxRows) return false
            val parts = line.split('\t')
            if (parts.size != 2 || !word(parts[0])) return false
            when (kind) {
                MirzaPackKind.DICTIONARY -> {
                    if (parts[1].trim().toIntOrNull()?.takeIf { it in 0..255 } == null) return false
                    val plain = parts[0].replace("\u200c", "")
                    if (last != null && last > plain) return false
                    last = plain
                    words++
                    chars += parts[0].length
                }
                MirzaPackKind.HALF_SPACE -> {
                    val (typed, spelling) = parts
                    if (!word(spelling) || spelling == typed || bare(spelling) != bare(typed)) return false
                    words += 2
                    chars += typed.length + spelling.length
                }
                MirzaPackKind.NEXT_WORDS -> {
                    val next = parts[1].split(' ').filter { it.isNotEmpty() }
                    if (next.isEmpty() || next.size > MAX_NEXT || !next.all(::word)) return false
                    words += 1 + next.size
                }
                MirzaPackKind.LANGUAGE_MODEL_PIECES, MirzaPackKind.LANGUAGE_MODEL_EN_PIECES -> {
                    if (parts[1].trim().toFloatOrNull() == null) return false
                    words++
                }
                else -> return false
            }
            if (words > kind.maxWords) return false
            if ((kind == MirzaPackKind.DICTIONARY || kind == MirzaPackKind.HALF_SPACE) && memory(kind, rows, words, chars, words) > kind.maxMemory) return false
        }
        return rows > 0
    }

    private fun bare(w: String) = w.replace("\u200c", "").replace(" ", "")

    /**
     * The background app-update look (U1) is paused when the server's last good settings say `update_check` false and
     * the first document that said so arrived less than [PAUSE_MAX_MS] ago ([receivedAt]: reading the same answer
     * again does not move it; a clock set back ends the pause). A pause never stops the look for a forced update
     * ([FORCED_LOOK_MS], review 1, finding 5).
     */
    fun updateLookPaused(updateCheck: Boolean, receivedAt: Long, now: Long): Boolean =
        !updateCheck && receivedAt > 0 && now >= receivedAt && now - receivedAt < PAUSE_MAX_MS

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
        /** Content packs on or off: off means nothing is downloaded and, from the app's next start, the built-in copies. */
        Setting.Switch("packs", true),
        /**
         * The app's background update look (U1) on or off; «بررسی به‌روزرسانی» in the settings page always works, a
         * forced update is still looked for once a day, and off ends by itself after 7 days ([updateLookPaused]).
         */
        Setting.Switch("update_check", true),
        /** Hours between background looks for packs and settings. */
        Setting.Number("check_hours", 6, 1, 168),
        // The switches and numbers the code outside this module reads too: one list, in [RemoteFlags].
    ) + RemoteFlags.ALL.map {
        when (it) {
            is RemoteFlags.Switch -> Setting.Switch(it.key, it.default)
            is RemoteFlags.Number -> Setting.Number(it.key, it.default, it.min, it.max)
        }
    }

    data class Settings(val values: Map<String, Any>) {
        fun switch(key: String): Boolean = values[key] as? Boolean ?: (SETTINGS.first { it.key == key } as Setting.Switch).default
        fun number(key: String): Int = values[key] as? Int ?: (SETTINGS.first { it.key == key } as Setting.Number).default

        companion object {
            val DEFAULTS = Settings(emptyMap())
        }
    }

    /**
     * A settings body from the server ([format], and its "switches" and "numbers" as read), or null when it is of
     * another format: then the last good one stays (spec ر۲). A known key of the wrong type or a number out of its
     * range is refused by itself: its name goes to [bad], its built-in default is used, and the other keys count, so a
     * slip in one number never holds back a switch in the same document. Keys the app does not know are ignored.
     */
    fun settings(format: Int, switches: Map<String, Any?>, numbers: Map<String, Any?>, bad: MutableList<String>? = null): Settings? {
        if (format != FORMAT) return null
        val out = HashMap<String, Any>()
        for (s in SETTINGS) when (s) {
            is Setting.Switch -> if (s.key in switches) (switches[s.key] as? Boolean)?.let { out[s.key] = it } ?: bad?.add(s.key)
            is Setting.Number -> if (s.key in numbers) {
                val n = (numbers[s.key] as? Number)?.takeIf { it.toDouble() == Math.floor(it.toDouble()) }?.toLong()
                if (n != null && n in s.min..s.max) out[s.key] = n.toInt() else bad?.add(s.key)
            }
        }
        return Settings(out)
    }

    /**
     * The texts the server words, (fa, en) by key: only keys of [RemoteFlags.TEXTS], each with both languages, not
     * blank and at most [RemoteFlags.MAX_TEXT] letters. Another one is left out (its name goes to [bad] when the key
     * is known) and the app's own text is shown.
     */
    fun texts(raw: Map<String, Pair<Any?, Any?>>, bad: MutableList<String>? = null): Map<String, Pair<String, String>> {
        fun good(v: Any?) = (v as? String)?.takeIf { it.isNotBlank() && it.length <= RemoteFlags.MAX_TEXT }
        val out = HashMap<String, Pair<String, String>>()
        for (key in RemoteFlags.TEXTS) {
            val (fa, en) = raw[key] ?: continue
            val pair = good(fa)?.let { f -> good(en)?.let { e -> f to e } }
            if (pair != null) out[key] = pair else bad?.add(key)
        }
        return out
    }

    const val READY = "full_pack_ready"
    const val SWITCHED = "full_pack_switched"
    const val ROLLED_BACK = "full_pack_rolled_back"
    const val FAILED = "full_pack_failed"
    const val SKIPPED = "full_pack_skipped"
    const val SETTINGS_REJECTED = "full_settings_rejected"
    /** A kill list or a pack manifest was refused (unsigned, badly signed, expired, older than the phone has). */
    const val REMOTE_REJECTED = "full_remote_rejected"
    /** The crash guard put the settings before the last document back. */
    const val SETTINGS_ROLLED_BACK = "full_settings_rolled_back"
    const val STICKERS_READY = "full_stickers_ready"

    /** A usage event: the pack's kind and version and a short reason; never its content. */
    fun event(name: String, kind: MirzaPackKind?, version: Int?, reason: String? = null): Pair<String, Map<String, Any?>> {
        val props = linkedMapOf<String, Any?>()
        if (kind != null) props["kind"] = kind.id
        if (version != null) props["version"] = version
        if (reason != null) props["reason"] = reason
        return name to props
    }
}

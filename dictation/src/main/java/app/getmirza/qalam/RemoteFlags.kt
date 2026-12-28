package app.getmirza.qalam

/**
 * The server's switches, numbers and worded texts as this process reads them (keyboard/REMOTE_CONFIG.md). Every key
 * has a built-in default here, used until the keyboard's signed settings were read from the phone's storage and
 * whenever the server says nothing about the key. Memory only: a read never touches a file or the network, so the
 * typing path may ask. The full keyboard's pack store fills it (MirzaPacks); in the other apps the defaults hold.
 */
object RemoteFlags {
    sealed class Flag(val key: String)
    class Switch(key: String, val default: Boolean) : Flag(key)
    /** A value outside [min]..[max] is never used: the default is. */
    class Number(key: String, val default: Int, val min: Int, val max: Int) : Flag(key)

    /** Online dictation: off, the phone's own engine writes, or its download is offered. */
    val DICTATION_ONLINE = Switch("dictation_online", true)
    /** The «میرزا» row's server edits: tidy, tone, translation, bullets. */
    val REWRITE = Switch("rewrite", true)
    /** The sync of the pinned clips and emoji between the user's devices (the keyboard's MirzaPinSync). */
    val CLIPBOARD_SYNC = Switch("clipboard_sync", true)
    /** The keyboard's settings kept on the account (the keyboard's MirzaSettingsSync): off, nothing is read, offered or saved. */
    val SETTINGS_SYNC = Switch("settings_sync", true)
    /** The stickers panel and its downloaded packs. */
    val STICKERS = Switch("stickers", true)
    /** A recording ends by itself once the speaker has finished ([EndOfSpeech], card 141); off, only the person ends it. */
    val DICTATION_END_ON_SILENCE = Switch("dictation_end_on_silence", true)
    /** Swipe typing: off, a swipe types the key under the finger as a tap does. */
    val SWIPE = Switch("swipe", true)
    /** The warning before the online minutes run out, in minutes left ([GiftStatus]). */
    val LOW_MINUTES = Number("low_minutes", 10, 1, 120)
    /** A plan warns in its last days ([GiftStatus]). */
    val PLAN_LOW_DAYS = Number("plan_low_days", 3, 1, 30)

    /** The «میرزا» row's single options, each on its own (owner, 21 Dec 2026): «لحن»، «ترجمه»، «ویراستاری»، «نویسنده». */
    val AI_TONE = Switch("ai_tone", true)
    val AI_TRANSLATE = Switch("ai_translate", true)
    val AI_PROOFREAD = Switch("ai_proofread", true)
    val AI_WRITER = Switch("ai_writer", true)

    val ALL: List<Flag> = listOf(
        DICTATION_ONLINE, REWRITE, CLIPBOARD_SYNC, STICKERS, SWIPE, LOW_MINUTES, PLAN_LOW_DAYS,
        AI_TONE, AI_TRANSLATE, AI_PROOFREAD, AI_WRITER, DICTATION_END_ON_SILENCE, SETTINGS_SYNC,
    )

    /** The texts the server may word: the keys of the [tr] calls that take one. Another key is ignored. */
    val TEXTS = setOf("no_credit", "signed_out", "suggest_download", "dictation_off", "rewrite_off", "server_error")
    /** The longest text taken, in letters. */
    const val MAX_TEXT = 300

    /** The values the server gave, by key; a key that is missing has its default. */
    @Volatile var values: Map<String, Any> = emptyMap()
    /** (fa, en) by key. */
    @Volatile var texts: Map<String, Pair<String, String>> = emptyMap()

    fun on(flag: Switch): Boolean = values[flag.key] as? Boolean ?: flag.default
    fun number(flag: Number): Int = (values[flag.key] as? Int)?.takeIf { it in flag.min..flag.max } ?: flag.default
}

/** [tr], unless the server words the text [key] (one of [RemoteFlags.TEXTS]). */
fun tr(key: String, fa: String, en: String): String =
    RemoteFlags.texts[key]?.let { (serverFa, serverEn) -> if (AppLanguage.isFa) serverFa else serverEn } ?: tr(fa, en)

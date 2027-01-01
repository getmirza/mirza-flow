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

    // Owner, 29 Dec 2026: what goes wrong for people is put right for everyone the same day, without an app update.
    // Every feature that offers, warns, corrects or takes a way of its own has its switch here, and every wait and limit
    // of a dictation its number. Any mix of numbers inside the ranges still writes.

    /** Dictation in small packets over many connections ([Way.packets]). */
    val DICTATION_PACKETS = Switch("dictation_packets", true)
    /** Dictation through the relay ([Way.relay]). */
    val DICTATION_RELAY = Switch("dictation_relay", true)
    /** The live text goes into the field at release, before the final one ([DictationController]). */
    val DICTATION_EARLY_TEXT = Switch("dictation_early_text", true)
    /** Online dictation shows the phone's own live words and takes the server's text when it comes in time ([PhoneFirstSession]). */
    val DICTATION_PHONE_FIRST = Switch("dictation_phone_first", true)
    /** Spoken commands («پاک کن»): off, they are written as words. */
    val VOICE_COMMANDS = Switch("voice_commands", true)
    /** The Persian word corrector over the engine's suggestions. */
    val TYPO_FIX = Switch("typo_fix", true)
    /** The word meant when the other language's letters were on («sghl» → «سلام»). */
    val WRONG_LANGUAGE = Switch("wrong_language", true)
    /** The next-word model: suggestions, touch areas and swipe order that come from it. */
    val NEXT_WORD_MODEL = Switch("next_word_model", true)
    /** The model puts a swipe's words in order; off, the swipe engine's own order stays. */
    val SWIPE_MODEL = Switch("swipe_model", true)
    /** Touch areas sized by what is likely to be typed. */
    val TOUCH_MODEL = Switch("touch_model", true)
    /** The chip of a text just copied. */
    val CLIP_CHIP = Switch("clip_chip", true)
    /** A copied code or secret pasted once from the clipboard page. */
    val CLIP_HELD = Switch("clip_held", true)
    /** The reminders of a word in two pieces or a space beside a mark. */
    val WRITING_HINT = Switch("writing_hint", true)
    /** The word under the cursor offered as the keyboard opens. */
    val WORD_AT_OPEN = Switch("word_at_open", true)
    /** Suggestions for a whole word the person selected. */
    val WORD_SELECTED = Switch("word_selected", true)
    /** The misspelled-word mark, for the accounts that have it ([Prefs.spellMarks]): off here, nobody has it. */
    val SPELL_MARKS = Switch("spell_marks", true)
    /** The line that says private mode is on. */
    val PRIVATE_NOTICE = Switch("private_notice", true)
    /** Offers above the keys: the English models, the Persian swipe model, a rating, the day's occasion, keeping a sign-in. */
    val ENGLISH_OFFER = Switch("english_offer", true)
    val MODEL_OFFER = Switch("model_offer", true)
    val RATING_PROMPT = Switch("rating_prompt", true)
    val OCCASIONS = Switch("occasions", true)
    val VAULT_OFFER = Switch("vault_offer", true)
    /** The warning on a card number or a password in a risky place. */
    val RISK_WARNING = Switch("risk_warning", true)
    /** The phone's own password manager in the bar. */
    val AUTOFILL = Switch("autofill", true)
    /** The floating keyboard for a phone held sideways. */
    val FLOATING = Switch("floating", true)

    /** The texts reworded over the air ([RemoteWords]): in the kill list, every text is the app's own again within the hour. */
    val REMOTE_WORDS = Switch("remote_words", true)

    /** The silence that ends a recording ([EndOfSpeech]): least and most after a finished sentence, after words with no closing mark, and after words that go on. */
    val SILENCE_MIN_MS = Number("silence_min_ms", 2_000, 1_000, 4_000)
    val SILENCE_MAX_MS = Number("silence_max_ms", 5_000, 4_000, 15_000)
    val SILENCE_UNFINISHED_MS = Number("silence_unfinished_ms", 10_000, 4_000, 60_000)
    val SILENCE_OPEN_MS = Number("silence_open_ms", 30_000, 10_000, 120_000)
    /** No new word for this long ends it too. */
    val WORDS_QUIET_MS = Number("words_quiet_ms", 6_000, 3_000, 60_000)
    /** A live link with no progress for this long is left; the first one may take longer to say it hears. */
    val LINK_STALL_MS = Number("link_stall_ms", 3_000, 2_000, 10_000)
    val LINK_FIRST_MS = Number("link_first_ms", 6_000, 3_000, 15_000)
    /** The longest wait for the last words after the stop, and for the whole answer. */
    val FINISH_WAIT_MS = Number("finish_wait_ms", 30_000, 10_000, 60_000)
    val ANSWER_WAIT_MS = Number("answer_wait_ms", 45_000, 20_000, 120_000)
    /** How long the server's better text is waited for after the stop, and twice this while it is still at work ([PhoneFirstSession]). */
    val BETTER_TEXT_MS = Number("better_text_ms", 4_000, 1_000, 15_000)
    /** The phone's own engine starts beside the packets after this; its text is taken after the fair wait. */
    val PHONE_BESIDE_MS = Number("phone_beside_ms", 5_000, 1_000, 20_000)
    val PACKETS_FAIR_MS = Number("packets_fair_ms", 10_000, 5_000, 30_000)
    val PACKETS_SILENT_MS = Number("packets_silent_ms", 7_000, 4_000, 20_000)
    val PACKETS_LIMIT_MS = Number("packets_limit_ms", 25_000, 10_000, 60_000)
    /** How long a way that failed, or stalled, is left alone, in minutes ([RouteChoice]). */
    val WAY_FAILED_MIN = Number("way_failed_min", 10, 1, 1_440)
    val WAY_STALLED_MIN = Number("way_stalled_min", 360, 1, 2_880)
    /** A step of a dictation this long is called slow under the microphone ([WaitReason]). */
    val SLOW_NOTICE_MS = Number("slow_notice_ms", 3_000, 1_000, 30_000)
    /** The English offer: days between two, and how many in all. The rating prompt: days after a «بعداً». */
    val ENGLISH_OFFER_DAYS = Number("english_offer_days", 14, 1, 180)
    val ENGLISH_OFFER_MAX = Number("english_offer_max", 3, 1, 10)
    /** English words typed in a week before the English models are offered (owner, 31 Dec 2026: offer early). */
    val ENGLISH_OFFER_WORDS = Number("english_offer_words", 30, 10, 500)
    val RATING_LATER_DAYS = Number("rating_later_days", 14, 7, 180)

    val ALL: List<Flag> = listOf(
        DICTATION_ONLINE, REWRITE, CLIPBOARD_SYNC, STICKERS, SWIPE, LOW_MINUTES, PLAN_LOW_DAYS,
        AI_TONE, AI_TRANSLATE, AI_PROOFREAD, AI_WRITER, DICTATION_END_ON_SILENCE, SETTINGS_SYNC,
        DICTATION_PACKETS, DICTATION_RELAY, DICTATION_EARLY_TEXT, DICTATION_PHONE_FIRST, VOICE_COMMANDS, TYPO_FIX, WRONG_LANGUAGE,
        NEXT_WORD_MODEL, SWIPE_MODEL, TOUCH_MODEL, CLIP_CHIP, ENGLISH_OFFER, MODEL_OFFER, RATING_PROMPT, OCCASIONS,
        VAULT_OFFER, RISK_WARNING, AUTOFILL, FLOATING, REMOTE_WORDS,
        CLIP_HELD, WRITING_HINT, WORD_AT_OPEN, WORD_SELECTED, PRIVATE_NOTICE, SPELL_MARKS,
        SILENCE_MIN_MS, SILENCE_MAX_MS, SILENCE_UNFINISHED_MS, SILENCE_OPEN_MS, WORDS_QUIET_MS, LINK_STALL_MS,
        LINK_FIRST_MS, FINISH_WAIT_MS, ANSWER_WAIT_MS, PHONE_BESIDE_MS, PACKETS_FAIR_MS, PACKETS_SILENT_MS,
        PACKETS_LIMIT_MS, WAY_FAILED_MIN, WAY_STALLED_MIN, SLOW_NOTICE_MS, ENGLISH_OFFER_DAYS, ENGLISH_OFFER_MAX,
        ENGLISH_OFFER_WORDS,
        RATING_LATER_DAYS, BETTER_TEXT_MS,
    )

    /** The first texts the server could word, by key; versions up to 1.2.12 know only these. Any other text: [RemoteWords]. */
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

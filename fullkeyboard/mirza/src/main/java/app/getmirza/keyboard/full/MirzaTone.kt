package app.getmirza.keyboard.full

import app.getmirza.qalam.tr

/**
 * «لحن‌یاد» (K3; spec ص۹; principle 2: the tone belongs to the person): what the phone counts in the person's own
 * typing, and the short description made of it. Only counts are kept, never the text. The description is a list of
 * [Descriptor]s, a fixed vocabulary: nothing the person wrote can be inside a profile, and the server takes nothing
 * else (keyboard/VOICE_PANEL.md, "Tone profile"). Plain Kotlin, so JVM tests cover it (MirzaToneTest); the saved
 * counts and the switches are [MirzaToneStore].
 */
object MirzaTone {
    /** The server refuses a longer `tone_profile`. One descriptor of each kind is about 110 characters. */
    const val MAX_PROFILE_CHARS = 300
    /** Fewer sentences than this say nothing sure about a person: no description, no «مثل خودم». */
    const val MIN_SENTENCES = 20
    /** Past this many sentences every count halves: the size stays bounded and old typing weighs less. */
    const val DECAY_AT = 400
    /** Counts not added to for this many days halve once for each such period. */
    const val HALF_LIFE_DAYS = 90
    /** Characters of typing kept in memory until the keyboard closes; more is not counted. */
    const val MAX_BUFFER = 2000

    /** One thing a profile may say: [wire] goes to the server, [label] is what the settings page shows. */
    enum class Descriptor(val wire: String, private val fa: String, private val en: String) {
        FORMAL("formal", "رسمی", "Formal"),
        COLLOQUIAL("colloquial", "خودمانی", "Casual"),
        SHORT_SENTENCES("short_sentences", "جمله‌های کوتاه", "Short sentences"),
        LONG_SENTENCES("long_sentences", "جمله‌های بلند", "Long sentences"),
        EMOJI("emoji", "با شکلک", "With emoji"),
        NO_EMOJI("no_emoji", "بدون شکلک", "No emoji"),
        END_MARK("end_mark", "با نقطه در پایان جمله", "Full stop at the end"),
        NO_END_MARK("no_end_mark", "بدون نقطه در پایان", "No full stop at the end"),
        EXCLAIMS("exclaims", "با علامت تعجب", "Exclamation marks"),
        GREET_SALAM("greet_salam", "سلام با «سلام»", "Greets with «سلام»"),
        GREET_DOROOD("greet_dorood", "سلام با «درود»", "Greets with «درود»"),
        GREET_SALAM_ALEYKOM("greet_salam_aleykom", "سلام با «سلام علیکم»", "Greets with «سلام علیکم»"),
        GREET_VAGHT_BEKHEYR("greet_vaght_bekheyr", "سلام با «وقت بخیر»", "Greets with «وقت بخیر»"),
        GREET_SOBH_BEKHEYR("greet_sobh_bekheyr", "سلام با «صبح بخیر»", "Greets with «صبح بخیر»"),
        THANKS_MAMNOON("thanks_mamnoon", "تشکر با «ممنون»", "Thanks with «ممنون»"),
        THANKS_MERCI("thanks_merci", "تشکر با «مرسی»", "Thanks with «مرسی»"),
        THANKS_MOTESHAKERAM("thanks_moteshakeram", "تشکر با «متشکرم»", "Thanks with «متشکرم»"),
        THANKS_SEPAS("thanks_sepas", "تشکر با «سپاس»", "Thanks with «سپاس»"),
        THANKS_TASHAKOR("thanks_tashakor", "تشکر با «تشکر»", "Thanks with «تشکر»"),
        THANKS_DAMET_GARM("thanks_damet_garm", "تشکر با «دمت گرم»", "Thanks with «دمت گرم»");

        val label get() = tr(fa, en)
    }

    // The counts, by place. The greetings and thanks follow, one count for each descriptor of the two lists.
    const val SENTENCES = 0
    const val WORDS = 1
    const val FORMAL = 2
    const val COLLOQUIAL = 3
    const val EMOJI = 4
    /** Sentences that end with «.», «!», «?» or «؟» (the others end with a new line or the end of the typing). */
    const val MARKED = 5
    const val EXCLAIMS = 6
    private const val FIRST_PHRASE = 7
    private val GREETINGS = Descriptor.entries.filter { it.name.startsWith("GREET_") }
    private val THANKS = Descriptor.entries.filter { it.name.startsWith("THANKS_") }
    private val PHRASES = GREETINGS + THANKS
    val SIZE = FIRST_PHRASE + PHRASES.size

    /** The place of the count of a greeting or a thanks. */
    fun indexOf(phrase: Descriptor): Int = FIRST_PHRASE + PHRASES.indexOf(phrase).also { require(it >= 0) }

    // Written without the half-space: «می‌خوام» and «میخوام» are the same word here.
    private val FORMAL_WORDS = setOf(
        "میخواهم", "میخواهی", "میخواهد", "میخواهیم", "میخواهید", "میخواهند", "است", "میشود", "نمیشود", "میتوانم",
        "میتواند", "میتوانید", "میگویم", "میگوید", "بگویم", "بگویید", "میروم", "میرود", "بروم", "میآیم", "میدهم",
        "میدانم", "نمیدانم", "را", "اگر", "آنها", "اینها", "دیگر", "یک", "چه", "آن", "خانه", "هستند", "میکنند",
    )
    private val COLLOQUIAL_WORDS = setOf(
        "میخوام", "میخوای", "میخواد", "میخوایم", "میخواید", "میخوان", "هستش", "میشه", "نمیشه", "میتونم",
        "میتونه", "میتونید", "میگم", "میگه", "بگم", "بگید", "میرم", "میره", "برم", "میام", "میدم",
        "میدونم", "نمیدونم", "رو", "اگه", "اونا", "اینا", "دیگه", "یه", "چی", "اون", "خونه", "هستن", "میکنن",
    )

    private fun isEnd(c: Char) = c == '.' || c == '!' || c == '?' || c == '؟' || c == '…'

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '‌' || Character.getType(c) == Character.NON_SPACING_MARK.toInt()

    private fun isEmoji(codePoint: Int) = codePoint in 0x1F000..0x1FAFF || codePoint in 0x2600..0x27BF

    /** The word as the lists have it: no half-space, no marks, Arabic «ي ك» as Persian. */
    private fun plain(word: String): String = buildString {
        for (c in word) when {
            c == '‌' || Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
            c == 'ي' -> append('ی')
            c == 'ك' -> append('ک')
            else -> append(c)
        }
    }

    /** What [text] adds to the counts. Nothing of [text] is in the result. */
    fun count(text: CharSequence): Counts {
        val c = Counts()
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (isEmoji(cp)) c.n[EMOJI]++
            i += Character.charCount(cp)
        }
        var start = 0
        for (at in 0..text.length) {
            val ch = if (at < text.length) text[at] else '\n'
            if (ch != '\n' && !isEnd(ch)) continue
            val words = wordsOf(text.subSequence(start, at))
            start = at + 1
            if (words.isEmpty()) continue
            c.n[SENTENCES]++
            c.n[WORDS] += words.size
            if (isEnd(ch)) c.n[MARKED]++
            if (ch == '!') c.n[EXCLAIMS]++
            var w = 0
            while (w < words.size) {
                val word = words[w]
                if (word in FORMAL_WORDS) c.n[FORMAL]++
                if (word in COLLOQUIAL_WORDS) c.n[COLLOQUIAL]++
                val phrase = phraseAt(word, words.getOrNull(w + 1))
                if (phrase != null) {
                    c.n[indexOf(phrase.first)]++
                    w += phrase.second
                } else {
                    w++
                }
            }
        }
        return c
    }

    private fun wordsOf(sentence: CharSequence): List<String> {
        val words = ArrayList<String>()
        var from = -1
        for (at in 0..sentence.length) {
            val inWord = at < sentence.length && isWordChar(sentence[at])
            if (inWord && from < 0) from = at
            if (!inWord && from >= 0) {
                plain(sentence.substring(from, at)).takeIf { it.isNotEmpty() }?.let(words::add)
                from = -1
            }
        }
        return words
    }

    /** The greeting or thanks that starts at [word], and how many words it takes; the longest first. */
    private fun phraseAt(word: String, next: String?): Pair<Descriptor, Int>? = when {
        word == "سلام" && next == "علیکم" -> Descriptor.GREET_SALAM_ALEYKOM to 2
        word == "وقت" && next == "بخیر" -> Descriptor.GREET_VAGHT_BEKHEYR to 2
        word == "صبح" && next == "بخیر" -> Descriptor.GREET_SOBH_BEKHEYR to 2
        word == "دمت" && next == "گرم" -> Descriptor.THANKS_DAMET_GARM to 2
        word == "وقتبخیر" -> Descriptor.GREET_VAGHT_BEKHEYR to 1
        word == "صبحبخیر" -> Descriptor.GREET_SOBH_BEKHEYR to 1
        word == "سلام" -> Descriptor.GREET_SALAM to 1
        word == "درود" -> Descriptor.GREET_DOROOD to 1
        word.startsWith("ممنون") -> Descriptor.THANKS_MAMNOON to 1
        word == "مرسی" -> Descriptor.THANKS_MERCI to 1
        word.startsWith("متشکر") -> Descriptor.THANKS_MOTESHAKERAM to 1
        word.startsWith("سپاس") -> Descriptor.THANKS_SEPAS to 1
        word == "تشکر" -> Descriptor.THANKS_TASHAKOR to 1
        else -> null
    }

    // The words of the settings page, the «چه چیزی کجا می‌رود» page and keyboard/PRIVACY_WORDS_DRAFT.md (one text).
    val STORED_NOTE get() = tr("وقتی لحن‌یاد روشن است، کیبورد از چیزی که خودتان با کلیدها می‌نویسید برای هر برنامه جدا چند شمارش نگه می‌دارد: " +
        "واژه‌های رسمی یا خودمانی، سلام و تشکری که به کار می‌برید (از یک فهرست ثابت)، شکلک، بلندی جمله و نقطه‌گذاری. " +
        "خودِ متن نگه داشته نمی‌شود و این شمارش‌ها فقط روی همین گوشی می‌ماند. " +
        "در حالت خصوصی و در کادر رمز، کد، شماره کارت و شبا، تلفن یا ایمیل چیزی شمرده نمی‌شود؛ " +
        "متنی که با صدا گفته‌اید، چسبانده‌اید یا میرزا بازنویسی کرده هم شمرده نمی‌شود.", "While the tone learner is on, the keyboard keeps a few counts, separately for each app, of what you type on the keys: formal or casual words, the greetings and thanks you use (from a fixed list), emoji, sentence length and punctuation. The text itself is not kept and these counts stay on this phone only. Nothing is counted in private mode or in password, code, card and IBAN, phone or email fields; text you dictated, pasted or Mirza rewrote is not counted either.")
    val SENT_NOTE get() = tr("فقط وقتی خودتان «مثل خودم» را بزنید، همراه متن انتخاب‌شده (یا اگر چیزی انتخاب نشده، کل متن کادر) " +
        "یک توصیف کوتاه از لحن شما در همان برنامه به سرور میرزا می‌رود. این توصیف فقط از چند واژه‌ی ثابت ساخته می‌شود " +
        "(مثل «خودمانی، جمله‌های کوتاه، با شکلک») و هیچ متنی از نوشته‌های قبلی شما در آن نیست. " +
        "روشن کردن لحن‌یاد یعنی با همین موافقید.", "Only when you tap \"Like me\" yourself, a short description of your tone in that app goes to Mirza's server together with the selected text (or, if nothing is selected, the whole field). The description is built from a few fixed words (such as \"casual, short sentences, with emoji\") and holds none of your earlier writing. Turning on the tone learner means you agree to this.")
    val CONTROL_NOTE get() = tr("لحن‌یاد تا خودتان روشنش نکنید خاموش است. با خاموش کردن آن، یا کلید هر برنامه، شمارش‌های آن پاک می‌شود؛ " +
        "«پاک کردن همه» همه را پاک می‌کند.", "The tone learner is off until you turn it on. Turning it off, or an app's own switch, deletes its counts; \"Delete all\" deletes everything.")

    /** The counts of one app: [SIZE] numbers and nothing else. */
    class Counts internal constructor(internal val n: IntArray = IntArray(SIZE)) {
        operator fun get(index: Int): Int = n[index]

        fun values(): IntArray = n.copyOf()

        /** Adds [more]; past [DECAY_AT] sentences every count halves. */
        fun add(more: Counts) {
            for (i in n.indices) n[i] += more.n[i]
            if (n[SENTENCES] > DECAY_AT) halve()
        }

        /** [days] passed since the counts were last added to: they halve once for each [HALF_LIFE_DAYS]. */
        fun age(days: Int) = repeat((days / HALF_LIFE_DAYS).coerceIn(0, 31)) { halve() }

        private fun halve() { for (i in n.indices) n[i] /= 2 }

        /** There is enough typing to say how the person writes here. */
        val enough: Boolean get() = n[SENTENCES] >= MIN_SENTENCES && descriptors().isNotEmpty()

        /** What the counts say, in a fixed order; empty below [MIN_SENTENCES]. A habit is named only when it is clear. */
        fun descriptors(): List<Descriptor> {
            val sentences = n[SENTENCES]
            if (sentences < MIN_SENTENCES) return emptyList()
            val out = ArrayList<Descriptor>()
            val marked = n[FORMAL] + n[COLLOQUIAL]
            if (marked >= 5) {
                if (n[COLLOQUIAL] * 10 >= marked * 7) out += Descriptor.COLLOQUIAL
                if (n[FORMAL] * 10 >= marked * 7) out += Descriptor.FORMAL
            }
            if (n[WORDS] <= sentences * 6) out += Descriptor.SHORT_SENTENCES
            if (n[WORDS] >= sentences * 14) out += Descriptor.LONG_SENTENCES
            if (n[EMOJI] * 5 >= sentences) out += Descriptor.EMOJI
            if (n[EMOJI] == 0) out += Descriptor.NO_EMOJI
            if (n[MARKED] * 5 >= sentences * 4) out += Descriptor.END_MARK
            if (n[MARKED] * 5 <= sentences) out += Descriptor.NO_END_MARK
            if (n[EXCLAIMS] * 5 >= sentences) out += Descriptor.EXCLAIMS
            for (list in listOf(GREETINGS, THANKS)) list.maxByOrNull { n[indexOf(it)] }?.takeIf { n[indexOf(it)] >= 2 }?.let { out += it }
            return out
        }

        /** The `tone_profile` for the server: descriptor words joined by commas; null without enough typing. */
        fun profile(): String? = descriptors().takeIf { it.isNotEmpty() }?.joinToString(",") { it.wire }?.take(MAX_PROFILE_CHARS)

        /** The same in plain Persian for the settings page: «خودمانی، جمله‌های کوتاه، با شکلک». */
        fun summary(): String? = descriptors().takeIf { it.isNotEmpty() }?.joinToString("، ") { it.label }

        fun encode(): String = n.joinToString(",")

        companion object {
            /** The saved form read back; null when it is not [SIZE] whole numbers. */
            fun decode(saved: String): Counts? {
                val parts = saved.split(",")
                if (parts.size != SIZE) return null
                val n = IntArray(SIZE)
                for ((i, part) in parts.withIndex()) n[i] = part.toIntOrNull()?.takeIf { it >= 0 } ?: return null
                return Counts(n)
            }
        }
    }

    /**
     * What the keys typed since the keyboard opened, in memory only. Every call is constant time (a word call is as
     * long as the word), so the typing path stays as fast as before; [count] reads it when the keyboard closes, and
     * the text is dropped then. Used on the typing thread only.
     */
    class Buffer {
        private val text = StringBuilder()

        fun key(codePoint: Int) { if (text.length + Character.charCount(codePoint) <= MAX_BUFFER) text.appendCodePoint(codePoint) }

        /** A backspace: the last character goes (a whole emoji, not half of it). */
        fun delete() {
            if (text.isEmpty()) return
            text.setLength(text.offsetByCodePoints(text.length, -1))
        }

        /** Text from the emoji page. */
        fun text(more: CharSequence) { if (text.length + more.length <= MAX_BUFFER) text.append(more) }

        /**
         * A picked or swiped word. It takes the place of [typed] (the letters typed before a pick) at the end, else it
         * stands apart from the word before it; [space] is its automatic space.
         */
        fun word(word: CharSequence, space: Boolean, typed: CharSequence = "") {
            if (text.length + word.length + 2 > MAX_BUFFER) return
            if (typed.isNotEmpty() && text.endsWith(typed)) text.setLength(text.length - typed.length)
            else if (text.isNotEmpty() && !text.last().isWhitespace()) text.append(' ')
            text.append(word)
            if (space) text.append(' ')
        }

        /** The first backspace after a swiped word (or held word delete) takes the word and its automatic space. */
        fun deleteWord() {
            var end = text.length
            while (end > 0 && text[end - 1].isWhitespace()) end--
            while (end > 0 && !text[end - 1].isWhitespace()) end--
            text.setLength(end)
        }

        fun clear() = text.setLength(0)

        /** The typed text, once: the buffer is empty after it. */
        fun take(): String = text.toString().also { text.setLength(0) }
    }
}

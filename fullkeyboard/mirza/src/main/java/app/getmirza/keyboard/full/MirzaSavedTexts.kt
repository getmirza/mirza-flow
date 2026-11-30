package app.getmirza.keyboard.full

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One saved text (spec پ۱۲): typing [shortcut] as a word offers [text] in the bar. */
data class SavedText(val shortcut: String, val text: String)

/**
 * Saved texts and today's date (spec پ۱۲). The person keeps a few texts they type often (an address, an IBAN) with a
 * short word for each; typing that word, or «امروز», offers the text, or today's Jalali date, in the bar beside the
 * suggestions, as Gboard offers a personal-dictionary shortcut. Nothing is applied by itself: Space writes the typed
 * word. The texts stay on the phone. A text that holds an IBAN or a card number is masked in the bar ([Offer.label]).
 * Lookup is one hash-map read of the typed word, so it is safe on the typing path. Plain Kotlin: MirzaSavedTextsTest.
 */
class MirzaSavedTexts(private val today: () -> java.time.LocalDate = { java.time.LocalDate.now() }) {
    /** What the bar shows ([label]) and what a tap writes ([text]). [sensitive]: an IBAN or a card number. */
    data class Offer(val label: String, val text: String, val sensitive: Boolean)

    /** What [add] did: added (or already there), refused as invalid, or refused because the list is full. */
    enum class Added { OK, INVALID, FULL }

    /** Each text's offer, made once when the list changes (not on each typed letter). */
    @Volatile private var byShortcut: Map<String, List<Offer>> = emptyMap()
    @Volatile var all: List<SavedText> = emptyList()
        private set

    /** Called after a change that must be written to the phone. */
    var onChanged: () -> Unit = {}

    val isEmpty: Boolean get() = all.isEmpty()

    fun add(shortcut: String, text: String): Added {
        val s = shortcut.trim()
        val t = text.trim()
        if (!isValid(s, t)) return Added.INVALID
        val others = all.filterNot { key(it.shortcut) == key(s) && it.text == t }
        // A full list refuses: an old text is never dropped without the person knowing (review of #85).
        if (others.size >= MAX) return Added.FULL
        replace(others + SavedText(s, t))
        return Added.OK
    }

    fun remove(item: SavedText) = replace(all - item)

    fun clear() = replace(emptyList())

    private fun replace(list: List<SavedText>, notify: Boolean = true) {
        all = list
        byShortcut = list.groupBy({ key(it.shortcut) }, { offerFor(it.text) })
        if (notify) onChanged()
    }

    /** What to offer for the word being typed; empty for most words. */
    fun offers(typed: CharSequence): List<Offer> {
        if (typed.isEmpty() || typed.length > MAX_SHORTCUT) return emptyList()
        val word = key(typed.toString())
        val saved = byShortcut[word]
        val date = if (word == TODAY) dateOffers() else emptyList()
        if (saved == null) return date
        return saved + date
    }

    private var dateDay: java.time.LocalDate? = null
    private var dateCache: List<Offer> = emptyList()

    /** Today's date, long form then numbers (۵ آذر ۱۴۰۵، ۱۴۰۵/۰۹/۰۵); made once a day. */
    private fun dateOffers(): List<Offer> {
        val day = today()
        if (day != dateDay) {
            val j = MirzaJalali.of(day)
            dateCache = listOf(MirzaJalali.long(j), MirzaJalali.numeric(j)).map { Offer(it, it, false) }
            dateDay = day
        }
        return dateCache
    }

    /** One line per text: `shortcut<TAB>text`, with `\\`, tab and new line escaped. */
    fun encode(): String = all.joinToString("\n") { escape(it.shortcut) + "\t" + escape(it.text) }

    fun load(encoded: String) {
        val list = encoded.lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val s = unescape(line.substring(0, tab))
            val t = unescape(line.substring(tab + 1))
            if (isValid(s, t)) SavedText(s, t) else null
        }.take(MAX).toList()
        // A text added before the file was read stays: the read texts come first, the newer ones after them.
        val merged = (list + all).distinctBy { key(it.shortcut) to it.text }.takeLast(MAX)
        replace(merged, notify = false)
    }

    companion object {
        const val TODAY = "امروز"
        const val MAX = 50
        const val MAX_SHORTCUT = 24
        const val MAX_TEXT = 1000
        /** The longest label in the bar's suggestion slot. */
        const val MAX_LABEL = 18

        fun isValid(shortcut: String, text: String) =
            shortcut.isNotBlank() && shortcut.length <= MAX_SHORTCUT && shortcut.none { it.isWhitespace() } &&
                text.isNotBlank() && text.length <= MAX_TEXT

        /** Shortcuts match without case («Adr» = «adr»). */
        private fun key(word: String) = word.lowercase()

        /** An IBAN or a card number anywhere in [text] (spaces, dashes and Persian digits allowed). */
        private val separators = Regex("[\\s\\-\\u200c]")
        private val ibanRun = Regex("IR[0-9]{24}", RegexOption.IGNORE_CASE)
        private val cardRun = Regex("(?<![0-9])[0-9]{16}(?![0-9])")
        private val spaces = Regex("\\s+")

        fun isSensitive(text: String): Boolean {
            val compact = separators.replace(MirzaClipClassifier.latinDigits(text), "")
            if (ibanRun.findAll(compact).any { MirzaClipClassifier.iban(it.value) != null }) return true
            return cardRun.findAll(compact).any { MirzaClipClassifier.luhn(it.value) }
        }

        /** The strip's list with the offers in it; the offers are the items from [offersAt] on, in order. */
        data class Merged(val list: List<CharSequence>, val highlighted: Int, val offersAt: Int)

        /**
         * The strip's list with the [offers]' labels after its first item (the typed word, as Gboard keeps it). The
         * highlighted item (what Space writes) stays the same item, so an offer is never applied by itself. Labels may
         * repeat (two masked IBANs): a tap is matched to its offer by place ([Merged.offersAt]), never by its label.
         */
        fun merge(list: List<CharSequence>, highlighted: Int, offers: List<Offer>): Merged {
            val at = minOf(1, list.size)
            if (offers.isEmpty()) return Merged(list, highlighted, at)
            val merged = list.take(at) + offers.map { it.label } + list.drop(at)
            return Merged(merged, if (highlighted >= at) highlighted + offers.size else highlighted, at)
        }

        fun offerFor(text: String): Offer {
            val sensitive = isSensitive(text)
            return Offer(label(text, sensitive), text, sensitive)
        }

        /** A sensitive text shows only its last four digits; any other text its start, on one line. */
        fun label(text: String, sensitive: Boolean): String {
            if (sensitive) {
                val digits = text.filter { it.isDigit() }
                return "••••" + digits.takeLast(4)
            }
            val line = text.trim().replace(spaces, " ")
            return if (line.length > MAX_LABEL) line.take(MAX_LABEL - 1) + "…" else line
        }

        private fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")

        private fun unescape(s: String): String {
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    out.append(when (s[i + 1]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i + 1] })
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }
    }
}

/** The Jalali (Iranian) calendar date of a Gregorian day, and its Persian forms. Plain Kotlin: MirzaSavedTextsTest. */
object MirzaJalali {
    data class Date(val year: Int, val month: Int, val day: Int)

    val MONTHS = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

    fun of(day: java.time.LocalDate) = fromGregorian(day.year, day.monthValue, day.dayOfMonth)

    /** The arithmetic of the 33-year cycle (as in the common jdf algorithm), exact for 1900–2100. */
    fun fromGregorian(gy: Int, gm: Int, gd: Int): Date {
        val before = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + before[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        return if (days < 186) Date(jy, 1 + days / 31, 1 + days % 31)
        else Date(jy, 7 + (days - 186) / 30, 1 + (days - 186) % 30)
    }

    /** «۵ آذر ۱۴۰۵» */
    fun long(d: Date) = Digits.to("${d.day} ${MONTHS[d.month - 1]} ${d.year}", DigitShape.PERSIAN)

    /** «۱۴۰۵/۰۹/۰۵» */
    fun numeric(d: Date) = Digits.to("%04d/%02d/%02d".format(java.util.Locale.ROOT, d.year, d.month, d.day), DigitShape.PERSIAN)
}

/** The phone's one list of saved texts, in the app's no-backup folder (it never leaves the phone, not even in a backup). */
object MirzaSavedTextStore {
    private const val FILE = "mirza_saved_texts.txt"
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-saved-texts").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var instance: MirzaSavedTexts? = null
    /** Today, for «امروز» (tests set a fixed day). */
    @Volatile var today: () -> java.time.LocalDate = { java.time.LocalDate.now() }

    /** The shared list; reads the file in the background the first time. Call only after the first unlock. */
    fun get(context: Context): MirzaSavedTexts {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE))
            val texts = MirzaSavedTexts { today() }
            texts.onChanged = {
                io.execute {
                    val out = file.startWrite()
                    try { out.write(texts.encode().toByteArray()); file.finishWrite(out) } catch (e: java.io.IOException) { file.failWrite(out) }
                }
            }
            io.execute { runCatching { if (file.baseFile.exists()) texts.load(String(file.readFully())) } }
            instance = texts
            return texts
        }
    }

    /** The list when it is open already; null before the first unlock. */
    fun peek(): MirzaSavedTexts? = instance

    /** Runs [block] on the store's thread after the file was read (the settings page draws the list then). */
    fun afterLoad(block: () -> Unit) { io.execute(block) }

    /** Waits for the background reads and writes (tests). */
    fun awaitIdle() { io.submit {}.get(5, TimeUnit.SECONDS) }

    fun resetForTests() {
        awaitIdle()
        instance = null
    }
}

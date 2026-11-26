package app.getmirza.keyboard.full

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The person's most-used symbols (spec م۲, Samsung's bar on its symbols page): while a symbols page is open the bar
 * shows [SHOWN] symbols, the most used first, filled up from a fixed list for the language. [count] is one hash-map
 * update, safe on the key path; the order is worked out only when a page opens ([top]). The caller never counts in
 * private mode or in a password field. Counts stay on the phone. Plain Kotlin: MirzaSymbolCountsTest.
 */
class MirzaSymbolCounts {
    private val counts = HashMap<Int, Int>()
    /** Counted since the last [encode]: the file needs writing. */
    @Volatile var dirty = false
        private set

    /** One typed symbol. False for letters, digits, spaces and control characters (they are not counted). */
    fun count(code: Int): Boolean {
        if (!isSymbol(code)) return false
        synchronized(this) {
            // At most MAX_SYMBOLS kept: a new one takes the place of the least used (a scan of at most 64, rare).
            if (code !in counts && counts.size >= MAX_SYMBOLS) evictLeastUsed()
            val n = (counts[code] ?: 0) + 1
            counts[code] = n
            // Old habits fade: past the cap every count halves, so a new favourite can still come first.
            if (n >= CAP) for (k in counts.keys.toList()) counts[k] = counts.getValue(k) / 2
            dirty = true
        }
        return true
    }

    val size: Int get() = synchronized(this) { counts.size }

    private fun evictLeastUsed() {
        counts.minByOrNull { it.value }?.let { counts.remove(it.key) }
    }

    fun countOf(symbol: String): Int = synchronized(this) { counts[symbol.codePointAt(0)] ?: 0 }

    /** The bar's symbols for [language]: the most used first (ties in the fixed list's order), then the fixed list. */
    fun top(language: String, n: Int = SHOWN): List<String> {
        val defaults = defaultsFor(language)
        val used = synchronized(this) { counts.filterValues { it > 0 }.toList() }
            .sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenBy { defaults.indexOf(str(it.first)).let { i -> if (i < 0) Int.MAX_VALUE else i } }.thenBy { it.first })
            .map { str(it.first) }
        return (used + defaults).distinct().take(n)
    }

    fun clear() = synchronized(this) { counts.clear(); dirty = true }

    /** One line per symbol: `codepoint<TAB>count`. */
    fun encode(): String = synchronized(this) {
        dirty = false
        counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }

    /** The counts read from the phone; counts made before the read came are added to them. */
    fun load(text: String) = synchronized(this) {
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            val code = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val n = parts.getOrNull(1)?.toIntOrNull() ?: continue
            if (n > 0 && isSymbol(code)) counts[code] = (counts[code] ?: 0) + minOf(n, CAP - 1)
        }
        while (counts.size > MAX_SYMBOLS) evictLeastUsed()
    }

    companion object {
        /** Six, as on Samsung's bar: they fit beside the microphone on a 360 dp phone. */
        const val SHOWN = 6
        const val CAP = 10_000
        /** The most symbols kept (review of #85): more than any person uses, small enough to scan. */
        const val MAX_SYMBOLS = 64
        /** Persian: the Persian question mark, quotes and brackets; the spec's Samsung list (^ ؟ / ! ( )) for the rest. */
        val DEFAULTS_FA = listOf("؟", "!", "«", "»", "(", ")", "/", "٪")
        val DEFAULTS_EN = listOf("?", "!", "@", "#", "(", ")", "/", "%")

        fun defaultsFor(language: String) = if (language == "en") DEFAULTS_EN else DEFAULTS_FA

        fun isSymbol(code: Int): Boolean {
            if (code <= 0x20 || code == 0x7F || !Character.isValidCodePoint(code)) return false
            if (Character.isLetterOrDigit(code) || Character.isWhitespace(code) || Character.isSpaceChar(code)) return false
            val type = Character.getType(code)
            return type != Character.CONTROL.toInt() && type != Character.FORMAT.toInt() &&
                type != Character.NON_SPACING_MARK.toInt() && type != Character.UNASSIGNED.toInt()
        }

        private fun str(code: Int) = String(Character.toChars(code))
    }
}

/** The phone's one set of symbol counts, in the app's no-backup folder; written when a symbols page closes. */
object MirzaSymbolStore {
    private const val FILE = "mirza_symbol_counts.txt"
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-symbols").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var instance: MirzaSymbolCounts? = null
    @Volatile private var file: AtomicFile? = null

    /** The shared counts; reads the file in the background the first time. Call only after the first unlock. */
    fun get(context: Context): MirzaSymbolCounts {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val f = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE))
            val counts = MirzaSymbolCounts()
            io.execute { runCatching { if (f.baseFile.exists()) counts.load(String(f.readFully())) } }
            file = f
            instance = counts
            return counts
        }
    }

    fun peek(): MirzaSymbolCounts? = instance

    /** Writes the counts when they changed (off the main thread). */
    fun save() {
        val counts = instance ?: return
        val f = file ?: return
        if (!counts.dirty) return
        io.execute {
            val text = counts.encode()
            val out = f.startWrite()
            try { out.write(text.toByteArray()); f.finishWrite(out) } catch (e: java.io.IOException) { f.failWrite(out) }
        }
    }

    fun awaitIdle() { io.submit {}.get(5, TimeUnit.SECONDS) }

    fun resetForTests() {
        awaitIdle()
        instance = null
        file = null
    }
}

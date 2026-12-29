package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas

/**
 * Probability-sized touch areas (plan WP A6, spec پ۴ج). After each letter, the letters likely to come next get a
 * slightly larger touch area and unlikely ones a slightly smaller one, so a touch near the border of «e» and «w» after
 * «th» types «e». The engine's touch-to-key step (`ProximityKeyDetector.mirzaLikelyKey`) asks [bias] for the keys
 * around the touch; the keys are drawn as before (owner, 3 Azar: only the touch area changes).
 *
 * Guards: a touch [MirzaTouchAreas.sMaxShift] of the key's shorter side or deeper inside a key always selects it (the
 * centre of a key is its own); no area grows or shrinks by more than that on any side; on only in plain text fields
 * with suggestions on ([allows]); only letters of the current language take part; off while another key press has not
 * been written yet (two-thumb rollover: its letter is not in the context yet) and during a swipe ([pressDown]).
 *
 * Context (A6 review 1, items 2-4): the keyboard service pushes the letters before the cursor in the word being
 * composed ([setContext]) when a key is written, the selection moves or suggestions restart. The touch path never reads
 * the composer. An empty word counts as the start of a word only when the service knows the cursor follows a
 * separator or the start of the field; otherwise the touch areas are the drawn keys.
 *
 * The table is assets/touch_bias.tsv, made from the keyboard's own word lists by `scripts/touchbias.py`: per language,
 * the alphabet, then per context (the last 0 to 2 letters of the word) 8 * ln(p / uniform) for each letter. It is read
 * at low priority off the main thread; until it is there the touch areas are the drawn keys. [prepare] and [bias] run on
 * the touch path, allocate nothing and are constant time (a binary search in an alphabet of about 40 letters).
 */
class MirzaTouchBias : MirzaTouchAreas.Bias {
    /** The letter table; null until it is read (the touch areas stay the drawn keys). */
    @Volatile var table: MirzaTouchTable? = null
        set(value) { field = value; version++ }

    /** The language of the letters page ("fa", "en", "ar"), set when the page changes. */
    var language: String = "fa"
        set(value) { if (value != field) { field = value; version++ } }

    /** On only where [allows] says so (set when a field opens). */
    var fieldAllows: Boolean = true

    /** ln(p / uniform) that gives the full grow (or shrink): a letter this many times likelier than average gets it. */
    var strength: Float = DEFAULT_STRENGTH

    /** The share of the next-word model's next-letter odds in a blended row (the table has the rest). */
    var modelWeight: Float = DEFAULT_MODEL_WEIGHT

    // Main thread only. The word before the cursor the context is for (null: not known); the model's row for [modelWord].
    private var contextWord: String? = ""
    private var modelWord: String? = null
    private var modelRow: FloatArray? = null
    private var blended: ByteArray? = null

    // Main thread only. The context pushed last (null: not known), and the row resolved for it.
    private var context: String? = ""
    @Volatile private var version = 0
    private var resolved = -1
    private var lang: MirzaTouchTable.Language? = null
    private var row: ByteArray? = null
    private var presses = 0
    private var lastPressNanos = 0L

    /**
     * The word being composed and the cursor inside it (the engine's composer), after a key was written, the selection
     * moved or suggestions restarted. [wordStart]: an empty word means the start of a word (after a separator or at
     * the start of the field); false: what is before the cursor is not known, the touch areas are the drawn keys.
     */
    fun setContext(word: CharSequence, cursor: Int, wordStart: Boolean) {
        val at = cursor.coerceIn(0, word.length)
        val ctx = when {
            at > 0 -> word.subSequence(maxOf(0, at - 2), at).toString()
            word.isNotEmpty() -> "" // the cursor at the start of a composed word
            wordStart -> ""
            else -> null
        }
        if (ctx != context) {
            context = ctx
            version++
        }
        val full = when {
            at > 0 -> word.subSequence(0, at).toString()
            word.isNotEmpty() || wordStart -> ""
            else -> null
        }
        if (full != contextWord) {
            contextWord = full
            version++
        }
    }

    /**
     * The next-word model's next letters after [word] (the letters before the cursor in the word being composed), as
     * ln(p / uniform) in the alphabet's order ([nextLetters]); used only while the context is that word, blended with
     * the table by [modelWeight]. Null: none (the table alone). Set on the main thread when the model's answer comes;
     * until then, and for any other word, the table alone.
     */
    fun setModelRow(word: String?, row: FloatArray?) {
        modelWord = word
        modelRow = row
        if (row != null && blended?.size != row.size) blended = ByteArray(row.size)
        version++
    }

    /** A key went down (the engine's onPress): until it is written, other touches use the drawn keys. */
    fun pressDown() {
        presses++
        lastPressNanos = System.nanoTime()
    }

    /** A key went up (the engine's onRelease). */
    fun pressUp() {
        if (presses > 0) presses--
    }

    /** A field opened: no key press is pending. */
    fun resetPresses() {
        presses = 0
    }

    override fun prepare(): Int {
        if (!fieldAllows) return MirzaTouchAreas.OFF
        // A press not released for a long time is a lost release, not a pending letter.
        if (presses > 0 && System.nanoTime() - lastPressNanos < STALE_PRESS_NANOS) return MirzaTouchAreas.HELD
        if (resolved != version) {
            resolved = version
            val l = table?.language(language)
            lang = l
            val tableRow = context?.let { l?.row(it) }
            val lm = modelRow
            val out = blended
            row = if (tableRow != null && lm != null && out != null && modelWord == contextWord && lm.size == tableRow.size) {
                for (i in tableRow.indices) {
                    val ln = (1 - modelWeight) * tableRow[i] / MirzaTouchTable.UNIT + modelWeight * lm[i]
                    out[i] = (ln * MirzaTouchTable.UNIT).toInt().coerceIn(-127, 127).toByte()
                }
                out
            } else tableRow
        }
        return if (row != null) MirzaTouchAreas.ON else MirzaTouchAreas.OFF
    }

    override fun bias(code: Int): Float {
        val l = lang ?: return Float.NaN
        val r = row ?: return Float.NaN
        val i = l.indexOf(code)
        if (i < 0) return Float.NaN
        val lnRatio = r[i] / MirzaTouchTable.UNIT
        return (lnRatio / strength).coerceIn(-1f, 1f)
    }

    companion object {
        const val ASSET = "touch_bias.tsv"
        private const val TAG = "MirzaTouchBias"
        private const val STALE_PRESS_NANOS = 2_000_000_000L

        /** Chosen on the touch-replay bench (keyboard/TYPING_BENCH.md, A6). */
        const val DEFAULT_STRENGTH = 4.0f

        /** The model's share in a blended row; chosen on the even sentences of the model bench (bench/ModelTypingBenchTest). */
        const val DEFAULT_MODEL_WEIGHT = 0.75f

        /** The share of an even spread mixed into the model's odds: its words are a few, the other letters still happen. */
        private const val SPREAD = 0.2

        /**
         * The next letter's odds from the model's [words] after the letters [typed] (each with its log-probability,
         * [MirzaLmPredictor.search]), as ln(p / uniform) per letter of [language]'s alphabet: a word's mass goes to its
         * letter after [typed] (half-spaces skipped); words that end at [typed] give none. Null: no word gives a letter.
         */
        fun nextLetters(language: MirzaTouchTable.Language, typed: String, words: List<Pair<String, Double>>): FloatArray? {
            val n = language.letters.length
            if (n == 0) return null
            val mass = DoubleArray(n)
            val top = words.maxOfOrNull { it.second } ?: return null
            var total = 0.0
            for ((word, logp) in words) {
                val letters = word.replace("\u200c", "")
                if (letters.length <= typed.length || !letters.startsWith(typed)) continue
                val i = language.indexOf(letters[typed.length].code)
                if (i < 0) continue
                val p = Math.exp(logp - top)
                mass[i] += p
                total += p
            }
            if (total <= 0) return null
            return FloatArray(n) { i -> Math.log(((1 - SPREAD) * mass[i] / total + SPREAD / n) * n).toFloat() }
        }

        /** The one instance the keyboard service feeds and the engine asks. */
        val shared = MirzaTouchBias()

        /**
         * On only where the text is words the table knows (A6 review 1, item 5): a plain text field with suggestions
         * on. Off in password, code, card, IBAN, phone, number, URL and e-mail fields and where the engine predicts nothing.
         */
        fun allows(kind: FieldKind, predictionOn: Boolean): Boolean =
            kind == FieldKind.TEXT && predictionOn && app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.TOUCH_MODEL)

        /** Reads the table at low priority off the main thread and plugs [shared] into the engine. */
        fun install(context: Context) {
            MirzaTouchAreas.sBias = shared
            if (shared.table != null) return
            val app = context.applicationContext
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                runCatching { MirzaTouchTable.parse(app.assets.open(ASSET).bufferedReader().use { it.readText() }) }
                    .onSuccess { shared.table = it }
                    .onFailure { android.util.Log.w(TAG, "touch table not loaded: ${it.javaClass.simpleName}") }
            }, "mirza-touch-bias").apply { priority = Thread.MIN_PRIORITY }.start()
        }
    }
}

/** The next-letter table of assets/touch_bias.tsv (see [MirzaTouchBias]). Plain Kotlin. */
class MirzaTouchTable private constructor(private val languages: Map<String, Language>) {
    /** One language: its sorted alphabet and a row per context. */
    class Language internal constructor(private val alphabet: CharArray, private val rows: Map<String, ByteArray>, private val lowerCase: Boolean) {
        val letters: String get() = String(alphabet)

        /** The contexts that have their own row. */
        val contexts: Set<String> get() = rows.keys

        /** The letter's place in the alphabet, or -1. */
        fun indexOf(code: Int): Int {
            if (code <= 0 || code > Char.MAX_VALUE.code) return -1
            val ch = if (lowerCase) code.toChar().lowercaseChar() else code.toChar()
            return alphabet.binarySearch(ch).let { if (it < 0) -1 else it }
        }

        /** The row for what comes after [word]: its last two letters, else its last one, else the start of a word. */
        fun row(word: CharSequence): ByteArray? {
            val n = word.length
            var start = n
            while (start > 0 && n - start < 2 && indexOf(word[start - 1].code) >= 0) start--
            for (from in start..n) {
                val ctx = buildString { for (i in from until n) append(if (lowerCase) word[i].lowercaseChar() else word[i]) }
                rows[ctx]?.let { return it }
            }
            return null
        }

        /** The value 8 * ln(p / uniform) of [letter] after [context], for tests. */
        fun value(context: String, letter: Char): Int? = rows[context]?.get(indexOf(letter.code).takeIf { it >= 0 } ?: return null)?.toInt()
    }

    fun language(code: String): Language? = languages[code]

    companion object {
        /** Values are 8 * ln(p / uniform). */
        const val UNIT = 8f

        fun parse(text: String): MirzaTouchTable {
            val alphabets = HashMap<String, CharArray>()
            val rows = HashMap<String, HashMap<String, ByteArray>>()
            for (line in text.lineSequence()) {
                val parts = line.split('\t')
                if (parts.size != 3) continue
                val (lang, ctx, data) = parts
                if (ctx == "*") {
                    alphabets[lang] = data.toCharArray().also { it.sort() }
                    continue
                }
                val alphabet = alphabets[lang] ?: continue
                val values = data.split(',')
                if (values.size != alphabet.size) continue
                rows.getOrPut(lang) { HashMap() }[ctx] = ByteArray(values.size) { values[it].trim().toInt().coerceIn(-127, 127).toByte() }
            }
            return MirzaTouchTable(alphabets.mapValues { (lang, alphabet) -> Language(alphabet, rows[lang].orEmpty(), lowerCase = lang == "en") })
        }
    }
}

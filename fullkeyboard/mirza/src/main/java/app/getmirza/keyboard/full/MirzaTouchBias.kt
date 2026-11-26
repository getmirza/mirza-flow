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
 * centre of a key is its own); no area grows or shrinks by more than that on any side; off in password, URL and e-mail
 * fields ([allows]); only letters of the current language take part.
 *
 * The table is assets/touch_bias.tsv, made from the keyboard's own word lists by `scripts/touchbias.py`: per language,
 * the alphabet, then per context (the last 0 to 2 letters of the word) 8 * ln(p / uniform) for each letter. It is read
 * off the main thread; until it is there the touch areas are the drawn keys. [prepare] and [bias] run on the touch
 * path and are constant time: one look at the word being typed, a hash lookup when it changed, a binary search in an
 * alphabet of at most about 40 letters.
 */
class MirzaTouchBias : MirzaTouchAreas.Bias {
    /** The letter table; null until it is read (the touch areas stay the drawn keys). */
    @Volatile var table: MirzaTouchTable? = null

    /** The language of the letters page ("fa", "en", "ar"), set when the page changes. */
    @Volatile var language: String = "fa"

    /** False in a password, URL or e-mail field ([allows]). */
    @Volatile var fieldAllows: Boolean = true

    /** The letters of the word being typed (the engine's composer); null: no keyboard service. */
    @Volatile var typed: (() -> CharSequence)? = null

    /** ln(p / uniform) that gives the full grow (or shrink): a letter this many times likelier than average gets it. */
    var strength: Float = DEFAULT_STRENGTH

    // Touch-path state, main thread only: the row for the word as it was at the last prepare.
    private var lang: MirzaTouchTable.Language? = null
    private var row: ByteArray? = null
    private var lastLength = -1
    private var last1 = 0.toChar()
    private var last2 = 0.toChar()
    private var lastLanguage: String? = null

    override fun prepare(): Boolean {
        val table = table ?: return false
        if (!fieldAllows) return false
        val word = typed?.invoke() ?: ""
        val language = language
        val n = word.length
        val c1 = if (n >= 1) word[n - 1] else 0.toChar()
        val c2 = if (n >= 2) word[n - 2] else 0.toChar()
        if (language == lastLanguage && n == lastLength && c1 == last1 && c2 == last2) return row != null
        lastLanguage = language
        lastLength = n
        last1 = c1
        last2 = c2
        val l = table.language(language)
        lang = l
        row = l?.row(word)
        return row != null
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

        /** Chosen on the touch-replay bench (keyboard/TYPING_BENCH.md, A6): about 20 times likelier for the full grow. */
        const val DEFAULT_STRENGTH = 3.0f

        /** The one instance the keyboard service feeds and the engine asks. */
        val shared = MirzaTouchBias()

        /** Touch areas follow the letters except where text is not words: passwords, web addresses, e-mail addresses. */
        fun allows(kind: FieldKind): Boolean = kind != FieldKind.PASSWORD && kind != FieldKind.URL && kind != FieldKind.EMAIL

        /** Reads the table off the main thread and plugs [shared] into the engine; [typed] gives the word being typed. */
        fun install(context: Context, typed: () -> CharSequence) {
            shared.typed = typed
            MirzaTouchAreas.sBias = shared
            if (shared.table != null) return
            val app = context.applicationContext
            Thread({
                runCatching { app.assets.open(ASSET).bufferedReader().use { it.readText() } }
                    .onSuccess { shared.table = MirzaTouchTable.parse(it) }
            }, "mirza-touch-bias").start()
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

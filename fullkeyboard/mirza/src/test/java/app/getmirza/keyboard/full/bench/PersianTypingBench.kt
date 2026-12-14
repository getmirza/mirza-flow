package app.getmirza.keyboard.full.bench

import android.content.Context
import app.getmirza.keyboard.full.MirzaHalfSpace
import app.getmirza.keyboard.full.MirzaNextWords
import app.getmirza.keyboard.full.MirzaSuggestionsPolicy
import app.getmirza.keyboard.full.MirzaSwipeRanking
import app.getmirza.keyboard.full.MirzaTypoFix
import app.getmirza.keyboard.full.MirzaTypoFixKeys
import com.anysoftkeyboard.dictionaries.Dictionary
import com.anysoftkeyboard.dictionaries.DictionaryAddOnAndBuilder
import com.anysoftkeyboard.dictionaries.DictionaryBackgroundLoader
import com.anysoftkeyboard.dictionaries.SuggestImpl
import com.anysoftkeyboard.dictionaries.SuggestionsProvider
import com.anysoftkeyboard.dictionaries.WordComposer
import com.anysoftkeyboard.dictionaries.jni.ResourceBinaryDictionary
import com.anysoftkeyboard.gesturetyping.GestureTypingDetector
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardDimens
import com.anysoftkeyboard.keyboards.views.BenchKeyDetector
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import java.util.Locale
import java.util.Random
import org.mockito.Mockito

/**
 * Typing-quality bench (plan WP F3, spec پ۵ and پ۶). Replays the fixed Persian test set through the keyboard's real
 * code: the Persian layout and touch-to-key step, the dictionary add-on the keyboard picks for Persian (its native
 * C++ word lookup, compiled for this machine), [SuggestImpl] and [SuggestionsProvider], Mirza's half-space rewriter
 * and next-word table (installed by their own `install`), and the 3-word trim. Glue the keyboard service normally
 * does (which word goes to the strip, what space writes) is repeated here in a few lines; each place says so.
 */
object PersianTypingBench {
    const val PERSIAN_KEYBOARD_ID = "57fe6e29-f514-4ae8-a268-88fe2c1d8332"
    const val ZWNJ = '‌'
    private val SENTENCE_END = setOf('.', '؟', '!', '؛', ':', '?', ';')
    private val WORD = Regex("[\\p{IsArabic}‌]+")
    /** English words for the English set (apostrophes kept: «i'm»). */
    val WORD_EN = Regex("[A-Za-z']+")

    /** A phone-like keyboard in dp (Robolectric runs at mdpi, so 1 px = 1 dp): 411 dp wide, Mirza theme gaps. */
    val PHONE = object : KeyboardDimens {
        override fun getKeyboardMaxWidth() = 411
        override fun getKeyHorizontalGap() = 4f
        override fun getRowVerticalGap() = 6f
        override fun getNormalKeyHeight() = 48
        override fun getSmallKeyHeight() = 32
        override fun getLargeKeyHeight() = 54
        override fun getPaddingBottom() = 0f
    }

    // ---------------------------------------------------------------- engine

    /**
     * One keyboard (Persian by default, or English: the full keyboard's English layout and dictionary). Create the
     * Persian engine first: Mirza's tables are installed once, by it, and are global.
     */
    class Engine(val context: Context, nativeLib: File, keyboardId: String = PERSIAN_KEYBOARD_ID, val persian: Boolean = true) {
        val keyboard: AnyKeyboard
        val suggest: SuggestImpl
        val loadedDictionaries = mutableListOf<Dictionary>()
        val keys: BenchKeyDetector
        val rewriter: AnySoftKeyboardSuggestions.SuggestionRewriter

        init {
            BenchDictionary.libraryPath = nativeLib.absolutePath
            keyboard = AnyApplication.getKeyboardFactory(context).getAddOnById(keyboardId)
                .createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
            keyboard.loadKeyboard(PHONE)
            TestRxSchedulers.drainAllTasks()
            keys = BenchKeyDetector(keyboard)
            MirzaSwipeRanking.install() // the swipe ranking as MirzaFullKeyboardService.onCreate sets it

            // The dictionaries the keyboard service picks for this layout; only the native library loading differs.
            val builders = AnyApplication.getExternalDictionaryFactory(context).getBuildersForKeyboard(keyboard).map { builder ->
                Mockito.spy(builder).also { spy -> Mockito.doAnswer { BenchDictionary.of(builder) }.`when`(spy).createDictionary() }
            }
            check(builders.isNotEmpty()) { "no dictionary for keyboard $keyboardId" }
            suggest = SuggestImpl(SuggestionsProvider(context))
            // As AnySoftKeyboardSuggestions sets it with Mirza's defaults: suggestions on, auto-pick "medium"
            // (length difference 2, distance 3), word splitting off.
            suggest.setCorrectionMode(true, 2, 3, false)
            suggest.setupSuggestionsForKeyboard(builders, object : DictionaryBackgroundLoader.Listener {
                override fun onDictionaryLoadingStarted(dictionary: Dictionary) {}
                override fun onDictionaryLoadingDone(dictionary: Dictionary) { loadedDictionaries += dictionary }
                override fun onDictionaryLoadingFailed(dictionary: Dictionary, exception: Throwable) = throw exception
            })
            TestRxSchedulers.drainAllTasks()
            check(suggest.isValidWord(if (persian) "سلام" else "the")) {
                "the dictionary did not load: ${builders.size} builders, ${loadedDictionaries.size} loaded: " +
                    builders.joinToString { it.packageContext?.packageName ?: "-" } +
                    " valid: " + listOf("the", "hello", "and", "you").map { suggest.isValidWord(it) } +
                    " " + loadedDictionaries.joinToString {
                        var n = 0
                        runCatching { it.getLoadedWords { w, _ -> n += w.size } }
                        it.javaClass.simpleName + "=" + n
                    }
            }
            if (persian) installMirzaTables(context)
            rewriter = checkNotNull(AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter) { "half-space table did not load" }
            activate()
        }

        /** Mirza's own loaders, exactly as the app starts them (assets read off the main thread). */
        private fun installMirzaTables(context: Context) {
            AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
            SuggestionsProvider.sMirzaPrebuiltNextWords = null
            MirzaHalfSpace.install(context)
            MirzaTypoFix.install(context)
            MirzaNextWords.install(context)
            val deadline = System.currentTimeMillis() + 60_000
            while ((AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter == null || SuggestionsProvider.sMirzaPrebuiltNextWords == null ||
                    MirzaTypoFix.fixer == null) &&
                System.currentTimeMillis() < deadline
            ) Thread.sleep(20)
            checkNotNull(MirzaTypoFix.fixer) { "typo-fix word table did not load" }
            check(SuggestionsProvider.sMirzaPrebuiltNextWords!!.getNextWords("سلام", 5, 0).any()) { "next-word table is empty" }
        }

        /**
         * Makes the Persian-only steps follow this engine's language, as MirzaFullKeyboardService does when the
         * layout changes (`MirzaTypoFix.persianActive = language == "fa"`). Call it before measuring.
         */
        fun activate() {
            MirzaTypoFix.persianActive = persian
            if (persian) MirzaTypoFix.setKeys(MirzaTypoFixKeys.of(keyboard))
        }

        /** Best dictionary score of every loaded word (diagnosis only: what the strip ranks by). */
        val frequencies: Map<String, Int> by lazy {
            val out = HashMap<String, Int>()
            for (d in loadedDictionaries) runCatching {
                d.getLoadedWords { w, f -> for (i in w.indices) out.merge(String(w[i]), f[i]) { a, b -> maxOf(a, b) } }
            }
            out
        }

        /** The key that types [ch] and whether shift is needed; null when only a long-press popup has it. */
        fun keyFor(ch: Char): Pair<Keyboard.Key, Boolean>? {
            val all = keyboard.keys
            all.firstOrNull { it.getCodesCount() > 0 && it.getCodeAtIndex(0, false) == ch.code }?.let { return it to false }
            all.firstOrNull { it.getCodesCount() > 0 && it.getCodeAtIndex(0, true) == ch.code }?.let { return it to true }
            return null
        }

        /** Taps to type [ch] by hand: 1, or 2 with shift or a long-press popup. */
        fun taps(ch: Char): Int = if (keyFor(ch)?.second == false) 1 else 2

        /**
         * A tap at the centre of [ch]'s key, added to [word] as the touch step reports it: the letter of the key the
         * detector finds there (which is [ch] only while touch-to-key works), with its nearby letters.
         */
        fun tap(word: WordComposer, ch: Char) {
            val found = keyFor(ch)
            if (found == null) {
                word.add(ch.code, intArrayOf(ch.code)) // long-press popup: the keyboard sends the one letter
                return
            }
            val (key, shifted) = found
            tapAt(word, Keyboard.Key.getCenterX(key), Keyboard.Key.getCenterY(key), shifted)
        }

        /** A tap at (x, y): adds what the touch step sends (nothing when it hits no key). */
        fun tapAt(word: WordComposer, x: Int, y: Int, shifted: Boolean = false) {
            keyboard.setShifted(shifted)
            keys.tap(x, y, shifted)?.let { word.add(it.code, it.nearby) }
            keyboard.setShifted(false)
        }

        /**
         * What the strip shows for [word] and what space writes, as
         * `AnySoftKeyboardSuggestions.performUpdateSuggestionsTimed` (auto-correct on in a plain text field) and
         * `MirzaFullKeyboardService.setSuggestions` do it.
         */
        fun strip(word: WordComposer): Pair<List<String>, String> {
            val list: MutableList<CharSequence> = ArrayList(suggest.getSuggestions(word))
            var highlighted = suggest.lastValidSuggestionIndex
            highlighted = rewriter.rewrite(word.typedWord, list, highlighted, true)
            val spaceWrites = if (highlighted >= 0) list[highlighted].toString() else word.typedWord.toString()
            return MirzaSuggestionsPolicy.trim(list, highlighted).suggestions.map { it.toString() } to spaceWrites
        }

        /** Types [typed] at the key centres and returns the strip and what space writes. */
        fun type(typed: String): Pair<List<String>, String> {
            val word = WordComposer()
            typed.forEach { tap(word, it) }
            return strip(word)
        }

        /** After a word and a space or a pick (`handleSeparator`, `pickSuggestionManually`). */
        fun nextWords(previous: String): List<String> =
            MirzaSuggestionsPolicy.trim(ArrayList(suggest.getNextSuggestions(previous, false)), -1).suggestions.map { it.toString() }
    }

    /** The shipped binary dictionary and native lookup; only the library comes from this machine's build. */
    class BenchDictionary(name: CharSequence, context: Context, resId: Int) : ResourceBinaryDictionary(name, context, resId) {
        override fun loadNativeLibrary(originPackageContext: Context) {
            System.load(libraryPath)
        }

        companion object {
            @Volatile lateinit var libraryPath: String

            fun of(builder: DictionaryAddOnAndBuilder): BenchDictionary {
                val ctx = builder.packageContext!!
                // The builder's own word-list array (its dictionaryResourceId in the pack's XML). Read by reflection:
                // the builder has no getter, and a resource name would pick the Persian array for every language.
                val resId = DictionaryAddOnAndBuilder::class.java.getDeclaredField("mDictionaryResId")
                    .apply { isAccessible = true }.getInt(builder)
                check(resId != 0) { "no word-list array for ${builder.name}" }
                return BenchDictionary(builder.name, ctx, resId)
            }
        }
    }

    /** Compiles the engine's dictionary C++ (ime/dictionaries/jnidictionaryv2) for this machine, once. */
    fun nativeLibrary(moduleDir: File): File? {
        val jni = File(moduleDir, "../ime/dictionaries/jnidictionaryv2/src/main/jni").canonicalFile
        val sources = File(jni, "source").listFiles { f -> f.name.endsWith(".cpp") }!!.sorted()
        val out = File(moduleDir, "build/typing-bench/libanysoftkey2_jni.so")
        val newest = (sources + File(jni, "include").listFiles()!!).maxOf { it.lastModified() }
        if (out.isFile && out.lastModified() >= newest) return out
        out.parentFile.mkdirs()
        val javaInclude = File(System.getProperty("java.home"), "include")
        val cmd = listOf("g++", "-O2", "-shared", "-fPIC", "-w", "-I$javaInclude", "-I$javaInclude/linux", "-I${File(jni, "include")}") +
            sources.map { it.path } + listOf("-o", out.path)
        val process = runCatching { ProcessBuilder(cmd).redirectErrorStream(true).start() }.getOrNull() ?: return null
        val log = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "native dictionary build failed:\n$log" }
        return out
    }

    // ---------------------------------------------------------------- test set

    data class Sentence(val id: Int, val register: String, val words: List<List<String>>)

    /** Rows of testset.tsv; each row split into runs of words between sentence ends. */
    fun testSet(text: String, wordPattern: Regex = WORD): List<Sentence> = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
        val (id, register, _, sentence) = line.split('\t')
        val runs = mutableListOf<List<String>>()
        var run = mutableListOf<String>()
        var i = 0
        while (i < sentence.length) {
            val m = wordPattern.find(sentence, i) ?: break
            if (sentence.substring(i, m.range.first).any { it in SENTENCE_END } && run.isNotEmpty()) { runs += run; run = mutableListOf() }
            run += m.value
            i = m.range.last + 1
        }
        if (run.isNotEmpty()) runs += run
        Sentence(id.toInt(), register, runs)
    }.toList()

    // ---------------------------------------------------------------- typing replay

    const val MAX_PREFIX = 4

    class TypingScore {
        var words = 0
        var inDictionary = 0
        val shown = IntArray(MAX_PREFIX + 1) // words still unfinished after k letters
        val hit = IntArray(MAX_PREFIX + 1) // ... and the word was among the 3 suggestions
        var tapsByHand = 0
        var tapsWithKeyboard = 0
        var spaceWritesWord = 0
        var spaceChangesCorrectWord = 0
        var typedIsWord = 0

        operator fun plusAssign(o: TypingScore) {
            words += o.words; inDictionary += o.inDictionary; tapsByHand += o.tapsByHand; tapsWithKeyboard += o.tapsWithKeyboard
            spaceWritesWord += o.spaceWritesWord; spaceChangesCorrectWord += o.spaceChangesCorrectWord; typedIsWord += o.typedIsWord
            for (k in shown.indices) { shown[k] += o.shown[k]; hit[k] += o.hit[k] }
        }
    }

    /**
     * Types every word letter by letter (key centres, no typos). A word that needs a half-space is typed joined
     * («میروم»), as the half-space rewriter expects. The user picks the word as soon as it is among the 3
     * suggestions (one tap, the keyboard adds the space); otherwise types it fully, by hand with its half-space,
     * and a space. Next-word state follows the real text, as if every word ended up right.
     */
    fun typeSentence(engine: Engine, sentence: Sentence, changed: MutableList<String>? = null, misses: MutableList<String>? = null): TypingScore {
        val score = TypingScore()
        for (run in sentence.words) {
            engine.suggest.resetNextWordSentence()
            var previous: String? = null
            for (target in run) {
                val typed = target.replace(ZWNJ.toString(), "")
                score.words++
                if (engine.suggest.isValidWord(target)) score.inDictionary++
                val byHand = target.sumOf { engine.taps(it) } + 1
                var withKeyboard = byHand
                if (previous != null) {
                    val shown0 = engine.nextWords(previous)
                    record(score, 0, target in shown0)
                    if (target in shown0) withKeyboard = 1
                }
                val word = WordComposer()
                var tapsSoFar = 0
                for ((i, ch) in typed.withIndex()) {
                    engine.tap(word, ch)
                    tapsSoFar += engine.taps(ch)
                    val (strip, spaceWrites) = engine.strip(word)
                    val k = i + 1
                    val finished = k == typed.length
                    if (!finished || typed != target) {
                        val inStrip = target in strip
                        if (!finished) record(score, k, inStrip)
                        // Diagnosis (not part of the numbers): what the strip showed when the word was not in it.
                        if (!finished && !inStrip) misses?.add("$target\t$k\t${engine.frequencies[target] ?: 0}\t" +
                            strip.joinToString(" ") { "$it(${engine.frequencies[it] ?: 0})" })
                        if (inStrip) withKeyboard = minOf(withKeyboard, tapsSoFar + 1)
                    }
                    if (finished) {
                        if (spaceWrites == target) {
                            score.spaceWritesWord++
                            withKeyboard = minOf(withKeyboard, tapsSoFar + 1)
                        }
                        if (typed == target) {
                            score.typedIsWord++
                            if (spaceWrites != target) { score.spaceChangesCorrectWord++; changed?.add("$target\t$spaceWrites") }
                        }
                    }
                }
                score.tapsByHand += byHand
                score.tapsWithKeyboard += withKeyboard
                previous = target
            }
        }
        return score
    }

    private fun record(score: TypingScore, k: Int, hit: Boolean) {
        if (k > MAX_PREFIX) return
        score.shown[k]++
        if (hit) score.hit[k]++
    }

    // ---------------------------------------------------------------- typo replay

    /** One realistic typing error of a test word: the letters actually typed, and how to type them. */
    data class Typo(val kind: String, val target: String, val typed: String)

    val TYPO_KINDS = listOf("neighbour key", "missing letter", "doubled letter", "swapped letters", "Arabic ي/ك", "joined half-space")

    /** Keys left and right of [ch]'s key in the same row (the main layer). */
    fun rowNeighbours(engine: Engine, ch: Char): List<Char> {
        val key = engine.keyFor(ch)?.takeIf { !it.second }?.first ?: return emptyList()
        return engine.keyboard.keys.filter { it.y == key.y && it !== key && it.getCodesCount() > 0 && Math.abs(it.x - key.x) <= key.width + 8 }
            .map { it.getCodeAtIndex(0, false).toChar() }
            .filter { Character.isLetter(it) }
    }

    /**
     * A fixed typo set: every distinct test word of 3+ letters gets one error of each kind that applies, at a
     * position chosen by a seeded random (seed from the word's place in the sorted list). It depends only on the
     * test set and the layout, never on the dictionary, so it is the same before and after a dictionary change.
     * Errors keep the first letter (people rarely miss it). A typo that equals the word is skipped.
     */
    fun typoSet(engine: Engine, sentences: List<Sentence>): List<Typo> {
        val words = sentences.flatMap { s -> s.words.flatten() }.distinct().filter { it.replace(ZWNJ.toString(), "").length >= 3 }.sorted()
        val out = mutableListOf<Typo>()
        for ((index, target) in words.withIndex()) {
            val joined = target.replace(ZWNJ.toString(), "")
            val random = Random(7_919L * index + 17)
            fun pos() = 1 + random.nextInt(joined.length - 1)
            // neighbour key: tap the key next to the intended one
            run {
                val i = pos()
                val near = rowNeighbours(engine, joined[i])
                if (near.isNotEmpty()) {
                    val typed = joined.substring(0, i) + near[random.nextInt(near.size)] + joined.substring(i + 1)
                    out += Typo("neighbour key", target, typed)
                }
            }
            run { val i = pos(); out += Typo("missing letter", target, joined.removeRange(i, i + 1)) }
            run { val i = pos(); out += Typo("doubled letter", target, joined.substring(0, i + 1) + joined.substring(i)) }
            run {
                val pairs = (1 until joined.length - 1).filter { joined[it] != joined[it + 1] }
                if (pairs.isNotEmpty()) {
                    val i = pairs[random.nextInt(pairs.size)]
                    out += Typo("swapped letters", target, joined.substring(0, i) + joined[i + 1] + joined[i] + joined.substring(i + 2))
                }
            }
            if ('ی' in joined || 'ک' in joined) out += Typo("Arabic ي/ك", target, joined.replace('ی', 'ي').replace('ک', 'ك'))
            if (ZWNJ in target) out += Typo("joined half-space", target, joined)
        }
        return out.filter { it.typed != it.target }
    }

    class TypoScore {
        var count = 0
        var corrected = 0 // space writes the intended word
        var inStrip = 0 // the intended word is among the 3 suggestions
        var leftAsTyped = 0 // space writes the typo
        var wrongWord = 0 // space writes another word
    }

    /** Types each typo at key centres (the neighbour-key letter at its own key's centre) and reads strip and space. */
    fun typos(engine: Engine, set: List<Typo>, misses: MutableList<String>? = null): Map<String, TypoScore> {
        val scores = linkedMapOf<String, TypoScore>()
        TYPO_KINDS.forEach { scores[it] = TypoScore() }
        scores["all"] = TypoScore()
        for (typo in set) {
            engine.suggest.resetNextWordSentence()
            val (strip, space) = engine.type(typo.typed)
            for (s in listOf(scores.getValue(typo.kind), scores.getValue("all"))) {
                s.count++
                if (space == typo.target) s.corrected++
                if (typo.target in strip) s.inStrip++
                if (space == typo.typed) s.leftAsTyped++ else if (space != typo.target) s.wrongWord++
            }
            if (space != typo.target) misses?.add("${typo.kind}\t${typo.target}\t${typo.typed}\t$space\t${strip.joinToString(" ")}")
        }
        return scores
    }

    // ---------------------------------------------------------------- swipe replay

    /** Chance per letter that the finger skips it ([drop]) or lands on a key next to it ([neighbour]). */
    class SwipeErrors(val drop: Double, val neighbour: Double) {
        companion object { val NONE = SwipeErrors(0.0, 0.0) }
    }

    class SwipeScore(val words: Int) {
        var top1 = 0
        var top3 = 0
        /** Extra user clicks over a perfect swipe: 0 if first, 1 to tap a shown suggestion, else delete + retype (length + 1). */
        var clicks = 0
        val misses = mutableListOf<String>() // "word→written" when top 1 was wrong
    }

    /** [frequencyFactor] overrides the app's gesture_typing_frequency_factor (the sweep in the report). */
    fun gestureDetector(engine: Engine, frequencyFactor: Double? = null): GestureTypingDetector {
        val res = engine.context.resources
        fun dimen(name: String) = res.getIdentifier(name, "dimen", engine.context.packageName).also { check(it != 0) { name } }
        // As AnySoftKeyboardWithGestureTyping.setupGestureDetector builds it, with the words of every loaded
        // dictionary (WordListDictionaryListener).
        val detector = GestureTypingDetector(
            frequencyFactor ?: res.getDimension(dimen("gesture_typing_frequency_factor")).toDouble(),
            15,
            res.getDimensionPixelSize(dimen("gesture_typing_min_point_distance")),
            res.getDimensionPixelSize(dimen("gesture_typing_proximity_threshold")),
            engine.keyboard.keys,
        )
        val words = mutableListOf<Array<CharArray>>()
        val frequencies = mutableListOf<IntArray>()
        // The keyboard skips dictionaries that cannot list their words (user dictionary), as here.
        for (dictionary in engine.loadedDictionaries) runCatching { dictionary.getLoadedWords { w, f -> words += w; frequencies += f } }
        var state: GestureTypingDetector.LoadingState? = null
        val sub = detector.state().subscribe { state = it }
        detector.setWords(words, frequencies)
        TestRxSchedulers.drainAllTasks()
        sub.dispose()
        check(state == GestureTypingDetector.LoadingState.LOADED) { "swipe words did not load: $state" }
        // The detector keeps words in a HashMap keyed by Keyboard.Key (identity hash), so equal-scoring candidates
        // (words that differ only by «ا»/«آ» or a half-space) come out in a different order in every process, on phones too. The bench
        // fixes that order (rows top to bottom, keys left to right) so two runs give the same numbers.
        val field = GestureTypingDetector::class.java.getDeclaredField("mWordsByStartKey").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val byKey = field.get(detector) as Map<Keyboard.Key, Any>
        field.set(detector, byKey.entries.sortedWith(compareBy({ it.key.y }, { it.key.x })).associateTo(LinkedHashMap()) { it.key to it.value })
        return detector
    }

    /** The [count] most frequent dictionary words of 2 letters or more (ties by spelling). */
    fun commonWords(engine: Engine, count: Int): List<String> {
        val all = mutableListOf<Pair<String, Int>>()
        for (dictionary in engine.loadedDictionaries) {
            runCatching { dictionary.getLoadedWords { w, f -> w.indices.forEach { all += String(w[it]) to f[it] } } }
        }
        return all.filter { it.first.replace(ZWNJ.toString(), "").length >= 2 }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .map { it.first }.distinct().take(count)
    }

    /**
     * A finger path through the key centres of [word] (half-spaces skipped, a repeated key once), one point every
     * [STEP] px. [jitter] moves each turning point by a normal offset of that many key widths (seeded).
     */
    fun path(engine: Engine, word: String, jitter: Double, random: Random, disc: Boolean = false, errors: SwipeErrors = SwipeErrors.NONE): List<Pair<Int, Int>> {
        val reference = if (engine.persian) 'ب' else 'a' // a letter key of this layout, for the key width
        val keyWidth = engine.keyboard.keys.first { it.getCodesCount() > 0 && it.getCodeAtIndex(0, false) == reference.code }.width
        val anchors = mutableListOf<Pair<Double, Double>>()
        var lastKey: Keyboard.Key? = null
        val lastIndex = word.indexOfLast { it != ZWNJ }
        for ((ci, ch) in word.withIndex()) {
            if (ch == ZWNJ) continue
            val key = engine.keyFor(ch)?.first ?: engine.keyboard.keys.first { k -> (0 until k.getCodesCount()).any { k.getCodeAtIndex(it, true) == ch.code } }
            if (key === lastKey) continue
            // Finger errors (the sweep's error modes; no random draw unless a rate is set, so the old numbers stay):
            // the finger skips a letter (never the first or the last) or lands on a key next to it.
            if (errors.drop > 0.0 && anchors.isNotEmpty() && ci != lastIndex && random.nextDouble() < errors.drop) continue
            lastKey = key
            val hit = if (errors.neighbour > 0.0 && random.nextDouble() < errors.neighbour) {
                val near = engine.keyboard.keys.filter {
                    it !== key && it.getCodesCount() > 0 && Character.isLetter(it.getCodeAtIndex(0, false)) &&
                        Math.hypot((Keyboard.Key.getCenterX(it) - Keyboard.Key.getCenterX(key)).toDouble(), (Keyboard.Key.getCenterY(it) - Keyboard.Key.getCenterY(key)).toDouble()) < 1.6 * keyWidth
                }
                if (near.isEmpty()) key else near[random.nextInt(near.size)]
            } else key
            val (dx, dy) = if (disc) {
                // Uniform in a disc of radius jitter * keyWidth around the key's centre (the radius sweep).
                val r = jitter * keyWidth * Math.sqrt(random.nextDouble())
                val a = 2 * Math.PI * random.nextDouble()
                r * Math.cos(a) to r * Math.sin(a)
            } else {
                random.nextGaussian() * jitter * keyWidth to random.nextGaussian() * jitter * keyWidth
            }
            anchors += (Keyboard.Key.getCenterX(hit) + dx) to (Keyboard.Key.getCenterY(hit) + dy)
        }
        val points = mutableListOf(anchors[0].let { it.first.toInt() to it.second.toInt() })
        for (i in 1 until anchors.size) {
            val (x0, y0) = anchors[i - 1]
            val (x1, y1) = anchors[i]
            val steps = maxOf(1, (Math.hypot(x1 - x0, y1 - y0) / STEP).toInt())
            for (s in 1..steps) points += (x0 + (x1 - x0) * s / steps).toInt() to (y0 + (y1 - y0) * s / steps).toInt()
        }
        return points
    }

    const val STEP = 6.0

    fun swipe(engine: Engine, detector: GestureTypingDetector, words: List<String>, jitter: Double, seed: Long, details: MutableList<String>? = null, disc: Boolean = false, errors: SwipeErrors = SwipeErrors.NONE): SwipeScore {
        val score = SwipeScore(words.size)
        for ((i, word) in words.withIndex()) {
            detector.clearGesture()
            for ((x, y) in path(engine, word, jitter, Random(seed * 1_000_003L + i), disc, errors)) detector.addPoint(x, y)
            val candidates = detector.candidates
            if (candidates.firstOrNull() == word) score.top1++ else score.misses += "$word→${candidates.firstOrNull() ?: "-"}"
            // Diagnosis (not part of the numbers): the word, its score, and the first three candidates with their scores.
            details?.add("$word\t${engine.frequencies[word] ?: 0}\t" + candidates.take(3).joinToString(" ") { "$it(${engine.frequencies[it.toString()] ?: 0})" } + "\trank=" + candidates.indexOfFirst { it.toString() == word } + "/" + candidates.size)
            if (word in candidates.take(MirzaSuggestionsPolicy.MAX_VISIBLE_SUGGESTIONS)) score.top3++
            val rank = candidates.indexOfFirst { it.toString() == word }
            score.clicks += when { rank == 0 -> 0; rank in 1 until MirzaSuggestionsPolicy.MAX_VISIBLE_SUGGESTIONS -> 1; else -> word.length + 1 }
        }
        return score
    }

    fun clk(clicks: Int, words: Int): String = if (words == 0) "-" else String.format(Locale.ROOT, "%.2f", clicks.toDouble() / words)

    fun pct(part: Int, whole: Int): String = if (whole == 0) "-" else String.format(Locale.ROOT, "%.1f%%", 100.0 * part / whole)
}

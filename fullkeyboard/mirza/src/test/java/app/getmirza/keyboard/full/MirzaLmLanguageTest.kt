package app.getmirza.keyboard.full

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The next-word model's languages ([MirzaLmLanguage]; English: owner, 21 Dec 2026). The Persian text rules are the
 * ones [MirzaNextWordLm] had before there was a second language: its answers are written down here, so a change of
 * them fails. The English rules follow the model's training text (lower-case runs of [a-z'] words).
 *
 * The English model is in no build and not in git. Its pieces and the reference answers are (test resources); the two
 * tests that run the model itself need its file in mirza/build/english-lm (scripts/nextword_lm_en_assets.sh) and are
 * skipped without it.
 */
class MirzaLmLanguageTest {
    private val fa = MirzaLmLanguage.PERSIAN
    private val en = MirzaLmLanguage.ENGLISH

    @Test
    fun `a layout's language picks its model, and only Persian and English have one`() {
        assertEquals(fa, MirzaLmLanguage.of("fa"))
        assertEquals(en, MirzaLmLanguage.of("en"))
        for (code in listOf("ar", "tr", "de", "", null)) assertNull("$code", MirzaLmLanguage.of(code))
        assertEquals(MirzaNextWordLm.persian, MirzaNextWordLm.of(fa))
        assertEquals(MirzaNextWordLm.english, MirzaNextWordLm.of(en))
        assertTrue("two models, never one for both", MirzaNextWordLm.persian !== MirzaNextWordLm.english)
    }

    @Test
    fun `the Persian text rules are what they were`() {
        // Letter forms: Arabic yeh and kaf, the vowel marks, the joiners.
        assertEquals("کتابی که", fa.clean("كتابي كه"))
        assertEquals("سلام", fa.clean("سَلام\u200d"))
        // The letters typed: no half-space; a Latin letter, a digit or a Persian digit is no word.
        assertEquals("میر", fa.prefix("می\u200cر"))
        assertEquals("", fa.prefix(""))
        for (typed in listOf("abc", "سلام1", "سلام۲", "سلام،")) assertNull(typed, fa.prefix(typed))
        // The run before the cursor: punctuation, a line end and a digit end it; Latin words are skipped.
        assertEquals(listOf("من", "امروز"), fa.context("سلام. من امروز ", "", false))
        assertEquals(listOf("من", "می\u200cروم"), fa.context("خوبی؟ من می\u200cروم خا", "خا", false))
        assertEquals(listOf("من", "به", "رفتم"), fa.context("من به Tehran رفتم ", "", false))
        assertEquals(emptyList<String>(), fa.context("سال ۱۴۰۵ ", "", false))
        assertEquals(listOf("بود"), fa.context("سال ۱۴۰۵ بود ", "", false))
        assertEquals("the text may start inside a word", listOf("خوبی"), fa.context("لام خوبی ", "", true))
        assertNull("letters glued to the cursor", fa.context("سلام", "", false))
        assertNull("another key came since", fa.context("سلام خو", "خب", false))
        // The word just written, without what follows it.
        assertEquals(listOf("من", "می\u200cروم"), fa.written("من می\u200cروم. ", "", false))
        assertEquals(emptyList<String>(), fa.written("", "", false))
        assertEquals("", fa.wordMarks)
        assertEquals("خوبی", fa.shown("خوبی", "خو", capital = true))
        assertFalse(fa.offensive("fuck"))
    }

    @Test
    fun `the loader's own Persian text functions are the Persian language's`() {
        val texts = listOf("سلام. من امروز " to "", "خوبي؟ من مي\u200cروم خا" to "خا", "hello world " to "", "سلام" to "", "" to "", "من به Tehran رفتم، ولی " to "")
        for ((before, typed) in texts) for (cut in listOf(false, true)) {
            assertEquals(before, fa.context(before, typed, cut), MirzaNextWordLm.context(before, typed, cut))
            assertEquals(before, fa.written(before, typed, cut), MirzaNextWordLm.written(before, typed, cut))
        }
        for (word in listOf("كتابي", "می\u200cروم", "abc", "", "سلام۲")) {
            assertEquals(word, fa.clean(word), MirzaNextWordLm.clean(word))
            assertEquals(word, fa.prefix(word), MirzaNextWordLm.prefix(word))
        }
        assertEquals(MirzaNextWordLm.GATE_TEXT, fa.gateText)
        // The tables' completions the model ranks: Persian by default, as every caller before the second language.
        val list = listOf("خو", "خوب", "خوبی", "خواب")
        assertEquals(MirzaNextWordLm.toRank(list, 1, "خو", listOf("خوبی"), fa), MirzaNextWordLm.toRank(list, 1, "خو", listOf("خوبی")))
        assertEquals(listOf("خوبی", "خواب"), MirzaNextWordLm.toRank(list, 1, "خو", listOf("خوبی")))
    }

    @Test
    fun `English text is read as the model was trained, lower case with its apostrophes`() {
        assertEquals("don't stop", en.clean("Don\u2019t STOP"))
        assertEquals("hel", en.prefix("Hel"))
        assertEquals("don'", en.prefix("Don\u2019"))
        assertEquals("", en.prefix(""))
        for (typed in listOf("سلام", "abc1", "'em", "e-mail", "caf\u00e9")) assertNull(typed, en.prefix(typed))
        // A run ends at «.!?;:» and a line end; commas, digits and quotes between words are left out, as in training.
        assertEquals(listOf("i'm", "going", "to"), en.context("Hello there. I'm going to th", "th", false))
        assertEquals(listOf("well", "i", "think", "so"), en.context("Well, I think so ", "", false))
        assertEquals(listOf("in", "the", "morning"), en.context("In 2024 the \"morning\" ", "", false))
        assertEquals(emptyList<String>(), en.context("Really? ", "", false))
        assertEquals(emptyList<String>(), en.context("first line\n", "", false))
        assertEquals("Persian words are skipped", listOf("i", "said", "to", "him"), en.context("I said سلام to him ", "", false))
        assertEquals("a word with a letter of another alphabet is skipped whole", listOf("a", "please"), en.context("a caf\u00e9 please ", "", false))
        assertEquals("quotes around a word are not its letters", listOf("the", "dogs", "bark"), en.context("the 'dogs' bark ", "", false))
        assertEquals(listOf("world"), en.context("llo world ", "", true))
        assertNull(en.context("hello", "", false))
        assertNull(en.context("hello wo", "wa", false))
        assertEquals("'", en.wordMarks)
    }

    @Test
    fun `an English word is shown with the capitals typed so far`() {
        assertEquals("hello", en.shown("hello", "he", capital = false))
        assertEquals("Hello", en.shown("hello", "He", capital = false))
        assertEquals("HELLO", en.shown("hello", "HE", capital = false))
        assertEquals("the", en.shown("the", "", capital = false))
        assertEquals("the shift key before a word", "The", en.shown("the", "", capital = true))
        assertEquals("a typed small letter is not capitalised by the shift state", "the", en.shown("the", "t", capital = true))
        assertEquals("I", en.shown("i", "", capital = false))
        assertEquals("I'm", en.shown("i'm", "i", capital = false))
        assertEquals("It", en.shown("it", "I", capital = false))
        assertEquals("is", en.shown("is", "i", capital = false))
        assertEquals("Don't", en.shown("don't", "Don'", capital = false))
    }

    @Test
    fun `the English model's strip leaves offensive words out and merges the tables' words whatever their capitals`() {
        assertTrue(en.offensive("fuck"))
        assertTrue(en.offensive("Fucking"))
        assertFalse(en.offensive("duck"))
        assertFalse(en.offensive("class"))
        // «Hello» of the tables and «hello» of the model are one word; the other completions are ranked with the model's.
        val list = listOf("Hel", "Hello", "Help", "Helmet", "World")
        assertEquals(listOf("Hello", "Help", "Helmet"), MirzaNextWordLm.toRank(list, -1, "Hel", listOf("Hello"), en))
        assertEquals("after a finished word: the model's own words only", listOf("the"), MirzaNextWordLm.toRank(list, -1, "", listOf("the"), en))
    }

    @Test
    fun `each language has its own pack kinds, counters and download mark`() {
        assertEquals(MirzaPackKind.LANGUAGE_MODEL, fa.model)
        assertEquals(MirzaPackKind.LANGUAGE_MODEL_PIECES, fa.pieces)
        assertEquals("persian", fa.useMark)
        assertEquals("mirza_nextword_lm", fa.prefs)
        assertEquals(MirzaPackKind.LANGUAGE_MODEL_EN, en.model)
        assertEquals(MirzaPackKind.LANGUAGE_MODEL_EN_PIECES, en.pieces)
        val all = MirzaLmLanguage.entries
        for (what in listOf<(MirzaLmLanguage) -> Any>({ it.code }, { it.model }, { it.pieces }, { it.useMark }, { it.prefs })) {
            assertEquals(all.size, all.map(what).toSet().size)
        }
        for (l in all) for (k in listOf(l.model, l.pieces)) assertEquals(l, k.modelLanguage)
        assertEquals(setOf(fa.model, fa.pieces, en.model, en.pieces), MirzaPackKind.entries.filter { it.isLanguageModel }.toSet())
        assertNull(MirzaPackKind.NEXT_WORDS.modelLanguage)
        assertTrue("the speed measure's text is English words", en.gateText.split(' ').all { en.prefix(it) != null } && en.gateText.split(' ').size > 40)
    }

    // ---- The English pieces (in git) and the model itself (not in git) ------------------------------------------

    private fun pieces() = MirzaLmPieces.parse(javaClass.getResource("/nextword_lm_en_pieces.tsv")!!.readText(), en.wordMarks)

    @Test
    fun `English texts get the pieces the SentencePiece encoder gave them`() {
        val encoder = pieces()
        assertEquals(16_000, encoder.size)
        val rows = javaClass.getResource("/nextword_lm_en_golden_pieces.tsv")!!.readText().lines().filter { it.isNotEmpty() }.map { it.split('\t') }
        val wrong = rows.filter { (text, ids) -> encoder.encode(text).joinToString(" ") != ids }
        println("English next-word LM pieces golden: ${rows.size - wrong.size}/${rows.size}")
        assertEquals("texts with other pieces: ${wrong.take(5).map { it[0] }}", 0, wrong.size)
        assertEquals(300, rows.size)
    }

    private fun predictor(): MirzaLmPredictor? {
        val model = File(System.getenv("MIRZA_EN_LM_DIR") ?: "build/english-lm", "lm.int8.onnx")
        if (!model.isFile) return null
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        return MirzaLmPredictor(pieces(), env, env.createSession(model.path, options))
    }

    @Test
    fun `the English model's golden cases get the reference search's words`() {
        val lm = predictor()
        assumeTrue("the English model is not in git: scripts/nextword_lm_en_assets.sh puts it in build/english-lm", lm != null)
        val rows = javaClass.getResource("/nextword_lm_en_golden_words.tsv")!!.readText().lines().filter { it.isNotEmpty() }.map { it.split('\t') }
        val wrong = ArrayList<String>()
        for ((context, prefix, words) in rows) {
            val got = lm!!.predict(context.split(' ').filter { it.isNotEmpty() }, prefix)
            if (got.joinToString(" ") != words) wrong += "after «$context» typed «$prefix»: reference «$words», here «${got.joinToString(" ")}»"
        }
        println("English next-word LM words golden: ${rows.size - wrong.size}/${rows.size} exact")
        wrong.take(8).forEach(::println)
        assertEquals(300, rows.size)
        assertTrue("exact matches ${rows.size - wrong.size}/${rows.size} (at least 97% wanted): ${wrong.take(3)}", (rows.size - wrong.size) * 100 >= rows.size * 97)
    }

    @Test
    fun `the English model writes short forms and passes the speed measure's replay`() {
        val lm = predictor()
        assumeTrue("the English model is not in git: scripts/nextword_lm_en_assets.sh puts it in build/english-lm", lm != null)
        assertTrue("«don't» after «i»: ${lm!!.predict(listOf("i"), "don")}", "don't" in lm.predict(listOf("i"), "don"))
        val scores = lm.score(listOf("thank"), listOf("you", "zebra", "i'm", "سلام"), Long.MAX_VALUE)!!
        assertTrue("«thank you» is likelier than «thank zebra»: ${scores.toList()}", scores[0] > scores[1])
        assertFalse("a word with an apostrophe has a score", scores[2].isNaN())
        assertTrue("a Persian word has none", scores[3].isNaN())
        val times = MirzaNextWordLm.replay(lm, 40, en)
        assertEquals(40, times.size)
        assertTrue("every question of the replay ran", times.all { it > 0 })
    }
}

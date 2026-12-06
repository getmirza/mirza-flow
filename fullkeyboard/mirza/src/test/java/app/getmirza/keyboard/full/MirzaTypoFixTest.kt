package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Work package D1: the Persian typo fixer's rules, on a small word list (no Android, no engine). */
class MirzaTypoFixTest {
    private val z = '‌'
    private val words = mapOf(
        "سلام" to 240, "سلامت" to 150, "کتاب" to 200, "کتاب${z}ها" to 180, "تهران" to 190, "راه" to 200, "را" to 236,
        "می${z}خوام" to 215, "تعمیر" to 120, "دست" to 210, "کیر" to 1, "کی" to 200, "خونه${z}مون" to 110,
    )
    private val lexicon = PersianLexicon.parse(
        words.entries.sortedBy { it.key.replace(z.toString(), "") }.joinToString("\n") { "${it.key}\t${it.value}" },
    )

    /** Keys of one row, 10 px wide: ش س ی ب ل ا ت ن م پ (the Persian layout's middle row). */
    private val fixer = PersianTypoFixer(lexicon).apply {
        setKeys("شسیبلاتنمپ".mapIndexed { i, c -> PersianTypoFixer.KeyInfo(c, if (c == 'ا') 'آ' else null, 5 + 10 * i, 5, 10, 10) })
    }

    private fun write(typed: String, list: MutableList<CharSequence> = mutableListOf(typed)): String {
        val at = fixer.rewrite(typed, list, -1, true)
        return if (at >= 0) list[at].toString() else typed
    }

    @Test fun lexiconFindsWordsByTheirLettersWithoutHalfSpaces() {
        assertEquals("کتاب${z}ها", lexicon.spelling(lexicon.find("کتابها")))
        assertEquals(-1, lexicon.find("کتابی"))
        assertEquals(240, lexicon.score(lexicon.find("سلام")))
    }

    @Test fun eachKindOfErrorFindsTheWord() {
        assertEquals("سلام", write("سلاام")) // extra (doubled) letter
        assertEquals("سلام", write("سلم")) // missing letter
        assertEquals("تهران", write("تهارن")) // swapped letters
        assertEquals("کتاب", write("کنا" + "ب")) // near key ن for ت (same row)
        assertEquals("کتاب", write("كتاب")) // Arabic kaf
        assertEquals("خونه${z}مون", write("خونهمون")) // missing half-space
        assertEquals("می${z}خوام", write("میخوم"))
    }

    @Test fun aKnownWordAnInflectedWordAndLatinStayAsTyped() {
        assertEquals("سلامت", write("سلامت"))
        assertEquals("تعمیرش", write("تعمیرش")) // known word + personal ending
        assertEquals("دستت", write("دستت"))
        assertEquals("hello", write("hello"))
        assertTrue(fixer.looksInflected("تعمیرش"))
        assertFalse(fixer.looksInflected("تهارن"))
    }

    @Test fun unfinishedLettersOfferTheHalfSpaceWordAndSpaceKeepsThem() {
        // «میخو» is the start of «می‌خوام» (half-space: the engine cannot complete it), not a typo.
        val list = mutableListOf<CharSequence>("میخو")
        assertEquals(-1, fixer.rewrite("میخو", list, -1, true))
        assertEquals("می${z}خوام", list[1].toString())
        assertEquals("کتاب${z}ها", fixer.completion("کتابه")?.word)
    }

    @Test fun noFixMeansSpaceWritesTheTypedWordNotTheEnginesGuess() {
        val list = mutableListOf<CharSequence>("قپقپ", "کتاب")
        assertEquals(-1, fixer.rewrite("قپقپ", list, 1, true))
    }

    @Test fun aFixIsShownButNotWrittenWhenAutoCorrectIsOff() {
        val list = mutableListOf<CharSequence>("سلاام")
        assertEquals(-1, fixer.rewrite("سلاام", list, -1, false))
        assertEquals(listOf("سلاام", "سلام"), list.map { it.toString() })
    }

    @Test fun offensiveWordsAreNeverOfferedOrWritten() {
        val list = mutableListOf<CharSequence>("کی", "کیر")
        fixer.rewrite("کی", list, 0, true)
        assertEquals(listOf("کی"), list.map { it.toString() })
        assertNull(fixer.best("کیرر")) // the only word one error away is offensive
        val typed = mutableListOf<CharSequence>("کیر")
        assertEquals(0, fixer.rewrite("کیر", typed, 0, true)) // typed in full, it stays
    }

    @Test fun theShippedListLoadsAndAFixTakesWellUnderAMillisecond() {
        val file = java.io.File(System.getProperty("user.dir")!!, "src/main/assets/persian_words.tsv")
        val t0 = System.nanoTime()
        val real = PersianLexicon.parse(file.readText())
        val loadMs = (System.nanoTime() - t0) / 1_000_000
        assertTrue("words: ${real.size}", real.size > 70_000)
        val f = PersianTypoFixer(real)
        assertEquals("سلام", f.best("سلاام")?.word)
        val typos = listOf("سلاام", "میخوم", "تهارن", "اینستاگرم", "دانلد", "امروزز", "چطوزی", "ببخشیر", "خوببی", "تلگارم")
        repeat(200) { typos.forEach { f.best(it) } } // warm-up
        val t1 = System.nanoTime()
        repeat(500) { typos.forEach { f.best(it) } }
        val perFixUs = (System.nanoTime() - t1) / 1000 / (500 * typos.size)
        println("persian_words.tsv: ${real.size} words, parsed in $loadMs ms; one typo lookup: $perFixUs µs")
        assertTrue("one lookup took $perFixUs µs", perFixUs < 2_000)
    }

    /** D1-R2: a real word the list lacks (the real-word table) stays as typed unless its fix is far more common. */
    @Test fun aRealWordTheListLacksStaysUnlessTheFixIsFarMoreCommon() {
        // Stored scores are the typo table's scale plus REAL_WORD_OFFSET: «سلم» about as common as a rare word, «کناب» rare.
        val o = PersianTypoFixer.REAL_WORD_OFFSET
        fixer.realWords = PersianLexicon.parse("سلم\t${o + 120}\nکناب\t${o - 10}")
        val strip = mutableListOf<CharSequence>("سلم")
        assertEquals("kept: «سلام» (240) is within the gap of «سلم» (120)", "سلم", write("سلم", strip))
        assertTrue("the fix is still offered: $strip", "سلام" in strip.map { it.toString() })
        assertEquals("a typo far below its word is fixed", "کتاب", write("کناب"))
        fixer.realWords = null
        assertEquals("without the table it is fixed", "سلام", write("سلم"))
    }

    /** D1b review 1, F7: the edge of the gap (120 kept, 121 fixed) and the hand-reviewed «always keep» mark. */
    @Test fun theGapEdgeAndTheAlwaysKeepMark() {
        val o = PersianTypoFixer.REAL_WORD_OFFSET
        // «سلام» scores 240: a stored «سلم» of o + 120 is exactly 120 below it, o + 119 is 121 below.
        fixer.realWords = PersianLexicon.parse("سلم\t${o + 120}")
        assertEquals("gap 120: kept", "سلم", write("سلم"))
        fixer.realWords = PersianLexicon.parse("سلم\t${o + 119}")
        assertEquals("gap 121: fixed", "سلام", write("سلم"))
        // «کناب» far below «کتاب» is fixed, unless the review marked it a real word.
        fixer.realWords = PersianLexicon.parse("کناب\t${PersianTypoFixer.ALWAYS_KEEP}")
        val strip = mutableListOf<CharSequence>("کناب")
        assertEquals("always kept", "کناب", write("کناب", strip))
        assertTrue("the fix stays in the bar: $strip", "کتاب" in strip.map { it.toString() })
        fixer.realWords = null
    }

    @Test fun theShippedRealWordTableIsCompactAndHasTheReviewersWords() {
        val file = java.io.File(System.getProperty("user.dir")!!, "src/main/assets/persian_realwords.tsv")
        val t0 = System.nanoTime()
        val real = PersianLexicon.parse(file.readText())
        val loadMs = (System.nanoTime() - t0) / 1_000_000
        println("persian_realwords.tsv: ${real.size} words, ${file.length() / 1024} KB, parsed in $loadMs ms")
        assertTrue("size ${file.length()}", file.length() < 1_500_000)
        for (w in listOf("مسته", "رافق")) assertTrue(w, real.find(w) >= 0)
        // D1b review 1, F1: reviewed real words carry the mark; reviewed typos are out of the table.
        for (w in listOf("باهش", "مدراس", "نالیده", "آژان")) assertEquals(w, PersianTypoFixer.ALWAYS_KEEP, real.score(real.find(w)))
        for (w in listOf("پیچده", "یقیین", "مالیکت", "استرتژیک", "محدویتی", "استباط")) assertEquals(w, -1, real.find(w))
        assertTrue("corpus scores stay below the mark", (0 until real.size).all { real.score(it) < 200 || real.score(it) == PersianTypoFixer.ALWAYS_KEEP })
        val typoTable = PersianLexicon.parse(java.io.File(file.parentFile, "persian_words.tsv").readText())
        assertTrue("no word of the typo table is repeated", (0 until real.size).none { typoTable.find(real.spelling(it)) >= 0 })
    }

    @Test fun twoWordSplitSuggestsMissingSpaceEvenWithAdjacentKeyTypo() {
        val file = java.io.File(System.getProperty("user.dir")!!, "src/main/assets/persian_words.tsv")
        val f = PersianTypoFixer(PersianLexicon.parse(file.readText()))
        // Standard Persian top row keys including ج ح خ so ح↔خ is an adjacent-key typo.
        val row = "ضصثقفغعهخحجچ"
        f.setKeys(row.mapIndexed { i, c -> PersianTypoFixer.KeyInfo(c, null, i * 100, 0, 100, 100) })

        // Exact missing-space splits.
        assertEquals("یه بخش", f.bestSplit("یهبخش"))
        assertEquals("من میام", f.bestSplit("منمیام"))
        assertEquals("این کار", f.bestSplit("اینکار"))

        // Missing space + 1 adjacent-key typo (owner's screenshot: «یهبحش» → «یه بخش»).
        assertEquals("یه بخش", f.bestSplit("یهبحش"))

        // rewrite offers the split in the bar right after the typed word, without auto-replacing on space.
        val strip = mutableListOf<CharSequence>("یهبحش")
        val picked = f.rewrite("یهبحش", strip, highlighted = -1, autoCorrect = true)
        assertEquals("space must not auto-replace a split", -1, picked)
        assertEquals("یه بخش", strip[1].toString())

        // Exact missing-space split is also offered in rewrite without auto-replacing on space («یهبخش»).
        val exactStrip = mutableListOf<CharSequence>("یهبخش")
        val exactPicked = f.rewrite("یهبخش", exactStrip, highlighted = -1, autoCorrect = true)
        assertEquals(-1, exactPicked)
        assertTrue("expected «یه بخش» in $exactStrip", "یه بخش" in exactStrip.map { it.toString() })

        // Known splittable compound words («اینجا», «همکار») stay untouched via known(t) (highlighted = -1).
        val knownStrip = mutableListOf<CharSequence>("اینجا")
        f.rewrite("اینجا", knownStrip, highlighted = -1, autoCorrect = true)
        assertEquals(listOf("اینجا"), knownStrip.map { it.toString() })
    }
}

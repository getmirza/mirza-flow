package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * WP A4 (spec ب۲): [PersianTidy] after the narrowing of 26 Nov (two reviews, then the orchestrator's decision to drop
 * the «می / نمی» join too): only «ي ك» → «ی ک» in plain words is left. Every input of reviews 1 and 2 is here with its
 * exact expected text. Spec principle 3: changing a correct word is worse than leaving an error.
 */
class PersianTidyTest {
    private val z = "‌"

    private fun tidy(s: String) = PersianTidy.tidy(s)

    /** [input] becomes [expected]; a second pass changes nothing; every change restores to the input. */
    private fun tidies(input: String, expected: String) {
        val r = tidy(input)
        assertEquals("«$input»", expected, r.text)
        assertEquals("twice «$input»", expected, tidy(expected).text)
        assertRestores(r)
    }

    private fun keeps(text: String) {
        val r = tidy(text)
        assertEquals("«$text» must stay", text, r.text)
        assertEquals("«$text»: no changes", emptyList<MirzaOwnWords.Change>(), r.changes)
    }

    /** Each change is one word at its place, with no mark and no space; all put back give the original. */
    private fun assertRestores(r: PersianTidy.Result) {
        var all = r.text
        for (c in r.changes.reversed()) {
            assertEquals("written at its place", c.written, r.text.substring(c.start, c.end))
            assertTrue("«${c.written}» is one word", c.written.all { it.isLetter() || it == '‌' })
            assertTrue("«${c.typed}» is one word", c.typed.all { it.isLetter() || it == '‌' })
            assertTrue("a tidy record (V2 shape)", c.tidy)
            all = all.replaceRange(c.start, c.end, c.typed)
        }
        assertEquals("all changes restored", r.original, all)
    }

    @Test
    fun `arabic ya and kaf become persian in plain words`() {
        tidies("كتاب علي", "کتاب علی")
        tidies("علي.", "علی.")
        tidies("علي، كتاب؟!", "علی، کتاب؟!")
        tidies("يك كيك\nكوچك", "یک کیک\nکوچک")
        tidies("كتاب${z}هاي من", "کتاب${z}های من")
    }

    @Test
    fun `mi and nemi are never joined to the next word`() {
        // The join rule was dropped (orchestrator, 26 Nov): the word list cannot tell a verb from «می» (wine) or «نمی»
        // (moisture) before a word. These joined before the decision; now each stays as said, letters aside.
        keeps("می میرد")
        keeps("او نمی ومد خونه")
        keeps("می خندن.")
        tidies("مي ميرد", "می میرد")
        keeps("می شده${z}است")
        keeps("می میرد می میرد")
    }

    @Test
    fun `mi before a word that can stand alone is never joined`() {
        keeps("می روم")
        keeps("نمی شود")
        keeps("او می خواست برود")
        keeps("می خوای بیای؟")
        keeps("این می ناب است") // review 2
        keeps("نت می دومین نت") // review 1
        keeps("نمی روی شیشه بود") // review 1
        keeps("جام می روی میز است")
        keeps("جام می را بده")
        keeps("این می است")
    }

    @Test
    fun `mi stays apart across any gap and beside literal text`() {
        keeps("می  میرد")
        keeps("می\nمیرد")
        keeps("می، میرد")
        keeps("می. میرد")
        keeps("می «میرد»")
        keeps("«می» میرد")
        keeps("می میرد2")
        keeps("می میرد@x")
        keeps("همی میرد")
    }

    @Test
    fun `the text keeps its length - no space is ever added or removed`() {
        val r = tidy("مي ميرد، كتاب")
        assertEquals("می میرد، کتاب", r.text)
        assertEquals("مي ميرد، كتاب".length, r.text.length)
    }

    @Test
    fun `rules removed by the narrowing leave the text as said`() {
        // Plural «ها» (review 2: an address to Setareh became a plural; review 1: the «ها» of emphasis).
        keeps("ستاره ها یادت نره")
        keeps("بیا ها یادت نره")
        keeps("بیا ها ها بخند")
        keeps("کتاب ها را خواندم")
        keeps("کتاب های من")
        keeps("آدم هایی که دیدم")
        // Enclitics (review 1).
        keeps("فاطمه ام کلثوم")
        keeps("در این صفحه اش را جدا بنویس")
        keeps("صفحه اند را")
        keeps("رفته اند")
        keeps("خانه ام")
        // Punctuation and spacing: a mark is not a word, and after a Persian word it can be literal.
        keeps("سلام, خوبی?")
        keeps("اول;دوم")
        keeps("سلام ، خوبی ؟")
        keeps("سلام،خوبی")
        keeps("خیلی  خوب   بود")
        keeps("می رود و خانه اش و 123 و ?")
        // «ى» and digits.
        keeps("مصطفى")
        keeps("٤٥٦ تومان")
        keeps("نسخهٔ 2.5.1 و ۱۱۱")
    }

    @Test
    fun `review A4-1 - literal text is never touched`() {
        keeps("https://example.com/راهنما?q=1")
        keeps("\"الف,ب\"@example.com")
        keeps("علي@example.com")
        keeps("AB١٢-3")
        keeps("٠٩١٢٣٤٥٦٧٨٩")
        keeps("«الْكَوْثَرَ»")
        keeps("الْكَوْثَرَ")
        keeps("www.example.com/a?b")
        keeps("Ref AB١٢, علي?".substringBefore(" علي")) // the Latin part of the English fixture
        // Prose around a literal run is still tidied; the run is not.
        tidies("علي https://example.com/كتاب?q=1 كتاب", "علی https://example.com/كتاب?q=1 کتاب")
        tidies("شماره ٠٩١٢٣٤٥٦٧٨٩ است, علي", "شماره ٠٩١٢٣٤٥٦٧٨٩ است, علی")
        tidies("او گفت «الْكَوْثَرَ» را مي ميرد", "او گفت «الْكَوْثَرَ» را می میرد")
        tidies("نامه به علي@example.com رسید علي", "نامه به علي@example.com رسید علی")
        keeps("او گفت «می میرد علي ?»")
    }

    @Test
    fun `review 2 A4-1 - addresses without latin letters are never touched`() {
        keeps("//مثال.ايران/كتاب")
        keeps("مثال.ايران")
        keeps("علي.كتاب")
        keeps("برو به //مثال.ايران/كتاب و علي.كتاب")
        keeps("كتاب/علي")
        keeps("علي_كتاب")
        keeps("علي-كتاب")
        keeps("#علي")
        keeps("علي:كتاب")
        keeps("علي،كتاب")
        keeps(".ايران")
        keeps("(علي)")
        keeps("علي=كتاب&ك=ي")
        keeps("علي۱")
        keeps("ﻋﻠﻲ") // presentation forms: not plain letters
    }

    @Test
    fun `review 2 A4-1 - quoted text is never touched, nested, over lines, or left open`() {
        keeps("«علي گفت «سلام» و برگشت»")
        keeps("«علي گفت\nكتاب را «بده» به علي»")
        keeps("«علي “كتاب «علي» كتاب” علي»")
        keeps("\"علي گفت كتاب\"")
        keeps("“علي گفت كتاب”")
        keeps("'علي گفت كتاب'")
        keeps("‹علي گفت كتاب›")
        // An open quote is literal to the end of the text.
        keeps("او گفت «علي كتاب را بده")
        keeps("او گفت \"علي كتاب را بده\nو علي رفت")
        keeps("او گفت «علي “كتاب» را بده علي")
        // A closing mark without its opening: the quote began before this text.
        tidies("علي كتاب» را به علي بده", "علي كتاب» را به علی بده")
        // Outside a closed quote the prose is tidied.
        tidies("علي گفت «علي» و علي رفت", "علی گفت «علي» و علی رفت")
        tidies("علي «علي «علي» علي» علي", "علی «علي «علي» علي» علی")
        // An apostrophe opens nothing.
        tidies("it's علي", "it's علی")
        tidies("it’s علي", "it’s علی")
    }

    @Test
    fun `correctly written words never change`() {
        keeps("تأثیر مؤسسه بر مسئله")
        keeps("خانه${z}ی من و خانهٔ تو")
        keeps("نان تر و تازه")
        keeps("در گرفت")
        keeps("لطفا بیا")
        keeps("۱۱۱ و ههههه")
        keeps("Hello, world? yes; ok")
        keeps("Hello  world !")
        keeps("مواظب باش ها")
        keeps("به اش")
        keeps("می${z}روم و کتاب${z}ها و رفته${z}اند")
        keeps("سلام 😀 خوبی")
        keeps("")
        keeps(" ")
    }

    @Test
    fun `review 2 A4-4 - one change record per word, never across punctuation`() {
        // The reviewer's input is one run with a mark between letters: literal, no record at all.
        keeps("علي،كتاب")
        val r = tidy("علي، كتاب. مي ميرد؟ «علي» علي")
        assertEquals("علی، کتاب. می میرد؟ «علي» علی", r.text)
        assertEquals("علي، كتاب. مي ميرد؟ «علي» علي", r.original)
        assertEquals(
            listOf(
                MirzaOwnWords.Change("علي", "علی", 0, tidy = true),
                MirzaOwnWords.Change("كتاب", "کتاب", 5, tidy = true),
                MirzaOwnWords.Change("مي", "می", 11, tidy = true),
                MirzaOwnWords.Change("ميرد", "میرد", 14, tidy = true),
                MirzaOwnWords.Change("علي", "علی", 26, tidy = true),
            ),
            r.changes,
        )
        // One word alone, then the whole result.
        assertEquals("علی، كتاب. می میرد؟ «علي» علی", r.restore(r.changes[1]))
        assertEquals("علی، کتاب. مي میرد؟ «علي» علی", r.restore(r.changes[2]))
        assertRestores(r)
    }

    @Test
    fun `a second pass changes nothing and only the letter rule ever acts, on 20000 seeded texts`() {
        val parts = listOf(
            "علي", "كتاب", "می", "نمی", "مي", "میرد", "ومد", "روم", "ناب", "ها", "ام", "خندن", "سلام", "«", "»", "\"", "'", "“", "”",
            "،", ".", "?", "؟", ",", ";", "@", "/", "//", "a", "B", "1", "۲", "٣", "َ", z, "_", "-", ":", "(", ")", "😀", "’",
        )
        val gaps = listOf(" ", " ", " ", " ", "", "", "  ", "\n")
        val random = Random(20261126)
        repeat(20_000) {
            val s = buildString { repeat(1 + random.nextInt(12)) { append(parts[random.nextInt(parts.size)]).append(gaps[random.nextInt(gaps.size)]) } }
            val r = tidy(s)
            assertEquals("twice «$s»", r.text, tidy(r.text).text)
            assertRestores(r)
            // Character by character: the same, or «ي ك» → «ی ک». No space ever changes.
            assertEquals("length «$s»", s.length, r.text.length)
            for (i in s.indices) {
                val a = s[i]
                val b = r.text[i]
                assertTrue("«$s» → «${r.text}» at $i", a == b || (a == 'ي' && b == 'ی') || (a == 'ك' && b == 'ک'))
            }
            // A run with anything but letters before its closing marks is written as said.
            val said = s.split(Regex("\\s+")).filter { run -> run.trimEnd { it in ".،؛؟!:,;?" }.any { !it.isLetter() && it != '‌' } }
            val written = r.text.split(Regex("\\s+")).toSet()
            said.forEach { assertTrue("«$it» of «$s» → «${r.text}»", it in written) }
        }
    }

    @Test
    fun `review 2 A4-6 - every row of the typing bench set has its exact output - none changes`() {
        // The bench set (typing_bench/testset.tsv: Tatoeba and UD PerDT sentences, normalised) is correct text. Before
        // the narrowing 13 rows changed (12 «می / نمی / های» joins, one «؛با» → «؛ با»). Now each of the 300 rows must
        // come out exactly as it went in, the 11 rows with «می / نمی» + space (12 places) too: no rule joins words.
        assertEquals("sentences", 300, BENCH.size)
        val spaced = BENCH.filter { Regex("(^| )ن?می ").containsMatchIn(it) }
        assertEquals("rows with «می / نمی» and a space", 11, spaced.size)
        var changed = 0
        for (row in BENCH) {
            val r = tidy(row)
            if (r.text != row) changed++
            assertEquals(row, r.text)
            assertEquals(emptyList<MirzaOwnWords.Change>(), r.changes)
        }
        println("PersianTidy bench: ${BENCH.size} sentences, $changed changed")
    }

    companion object {
        val BENCH: List<String> by lazy {
            PersianTidyTest::class.java.classLoader!!.getResource("typing_bench/testset.tsv")!!.readText().lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t')[3] }.toList()
        }
    }
}

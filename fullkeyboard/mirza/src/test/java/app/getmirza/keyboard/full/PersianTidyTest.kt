package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * WP A4 (spec ب۲): the persian-writing skill's deterministic rules ([PersianTidy]) with the keyboard's real word list.
 * The cases are the skill's own examples (docstrings of `scripts/persian_cleanup.py` and `scripts/fa_lint.py`,
 * `references/cleanup/paknevis-rules.md`, `references/orthography.md`), and the inputs of review A4 (26 Nov), each
 * with its exact expected text. Spec principle 3: changing a correct word is worse than leaving an error.
 */
class PersianTidyTest {
    private val z = "‌"

    private fun tidy(s: String) = PersianTidy.tidy(s, WORDS)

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

    /** Each change alone puts back only its own stretch; all of them, last first, give the original. */
    private fun assertRestores(r: PersianTidy.Result) {
        var all = r.text
        for (c in r.changes.reversed()) {
            assertEquals("written at its place", c.written, r.text.substring(c.start, c.end))
            all = all.replaceRange(c.start, c.end, c.typed)
        }
        assertEquals("all changes restored", r.original, all)
    }

    @Test
    fun `the skill's editor example - verb and question mark, digits stay`() {
        // persian_cleanup.py --edit "می رود و خانه اش و 123 و ?". «خانه‌اش» is not in the word list: no evidence.
        tidies("می رود و خانه اش و 123 و ?", "می${z}رود و خانه اش و 123 و؟")
    }

    @Test
    fun `arabic letters become persian, digits never change`() {
        tidies("كتاب علي", "کتاب علی")
        tidies("مصطفى", "مصطفی")
        keeps("٤٥٦ تومان")
        keeps("نسخهٔ 2.5.1 و ۱۱۱")
    }

    @Test
    fun `mi and nemi join the verb with a half-space when the word list has the verb`() {
        tidies("می روم", "می${z}روم")
        tidies("نمی شود", "نمی${z}شود")
        tidies("او می خواست برود", "او می${z}خواست برود")
        tidies("می شه بیای؟", "می${z}شه بیای؟")
        tidies("مي كنند", "می${z}کنند")
    }

    @Test
    fun `plural ha joins the word with a half-space when the word list has the plural`() {
        tidies("کتاب ها را خواندم", "کتاب${z}ها را خواندم")
        tidies("کتاب های من", "کتاب${z}های من")
        tidies("آدم هایی که دیدم", "آدم${z}هایی که دیدم")
    }

    @Test
    fun `enclitics after a final he join only with the word list's evidence`() {
        tidies("رفته اند", "رفته${z}اند")
        // Not in the word list: left as said.
        keeps("خانه ام")
        keeps("نامه ای نوشتم")
        keeps("گفته اید")
    }

    @Test
    fun `latin punctuation in persian text becomes persian and spacing is fixed`() {
        tidies("سلام, خوبی?", "سلام، خوبی؟")
        tidies("اول;دوم", "اول؛ دوم")
        tidies("سلام ، خوبی ؟", "سلام، خوبی؟")
        tidies("سلام،خوبی", "سلام، خوبی")
        tidies("خیلی  خوب   بود", "خیلی خوب بود")
    }

    @Test
    fun `review A4-1 - literal text is never touched`() {
        keeps("https://example.com/راهنما?q=1")
        keeps("\"الف,ب\"@example.com")
        keeps("علي@example.com")
        keeps("AB١٢-3")
        keeps("٠٩١٢٣٤٥٦٧٨٩")
        keeps("«الْكَوْثَرَ»")
        keeps("www.example.com/a?b")
        // Prose around a literal span is still tidied; the span is not.
        tidies("می روم https://example.com/راهنما?q=1 کتاب ها را", "می${z}روم https://example.com/راهنما?q=1 کتاب${z}ها را")
        tidies("شماره ٠٩١٢٣٤٥٦٧٨٩ است, علي", "شماره ٠٩١٢٣٤٥٦٧٨٩ است، علی")
        tidies("او گفت «الْكَوْثَرَ» را می خواند", "او گفت «الْكَوْثَرَ» را می${z}خواند")
        tidies("نامه به علي@example.com رسید?", "نامه به علي@example.com رسید؟")
        keeps("او گفت «می روم خانه ام ?»")
    }

    @Test
    fun `review A4-2 - independent words are not joined`() {
        keeps("نت می دومین نت")
        keeps("نمی روی شیشه بود")
        keeps("بیا ها یادت نره")
        keeps("فاطمه ام کلثوم")
        keeps("در این صفحه اش را جدا بنویس")
        keeps("صفحه اند را")
        keeps("بیا ها ها بخند")
        // «می» (wine) before a word much more common alone than as a verb: «می‌روی» is listed, «روی» far more often.
        keeps("جام می روی میز است")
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
        keeps("جام می را بده")
        keeps("این می است")
        keeps("مواظب باش ها")
        keeps("بیا ها!")
        keeps("به اش")
        keeps("که ای")
        keeps("می${z}روم و کتاب${z}ها و رفته${z}اند")
        keeps("")
    }

    @Test
    fun `without the word list nothing is joined`() {
        assertEquals("می روم، کتاب ها", PersianTidy.tidy("می روم , کتاب ها", null).text)
    }

    @Test
    fun `each changed word is restorable alone and the whole text from the original`() {
        val r = tidy("علي می روم , کتاب ها را بخوان")
        assertEquals("علی می${z}روم، کتاب${z}ها را بخوان", r.text)
        assertEquals("علي می روم , کتاب ها را بخوان", r.original)
        assertEquals(
            listOf(
                MirzaOwnWords.Change("علي", "علی", 0),
                MirzaOwnWords.Change("می روم ,", "می${z}روم،", 4),
                MirzaOwnWords.Change("کتاب ها", "کتاب${z}ها", 12),
            ),
            r.changes,
        )
        assertEquals("علی می${z}روم، کتاب ها را بخوان", r.restore(r.changes[2]))
        assertRestores(r)
    }

    @Test
    fun `a second pass changes nothing`() {
        val inputs = BENCH + listOf(
            "بیا ها ها بخند", "کتاب  ها را", "می  روم", "کتاب ها ؟ را", "می روم , کتاب ها", "رفته اند ها هایی",
            "\"الف,ب\"@example.com می روم", "نمی شود ; می شه ?",
        )
        for (s in inputs) {
            val once = tidy(s).text
            assertEquals("twice «$s»", once, tidy(once).text)
        }
    }

    @Test
    fun `on the typing bench set only spaces that should be half-spaces change`() {
        // The bench set (typing_bench/testset.tsv: Tatoeba and UD PerDT sentences, normalised) is correct text, but
        // some Tatoeba sentences write «می رفتم», «شخصیت های» with a space. Exact guard: apart from «؛با» → «؛ با», a
        // changed sentence differs only where a space became a half-space, and the joined word is in the word list.
        val changed = BENCH.mapNotNull { s -> tidy(s).takeIf { it.text != s } }
        println("PersianTidy bench: ${BENCH.size} sentences, ${changed.size} changed")
        changed.forEach { println("  «${it.original}» → «${it.text}»") }
        assertEquals("sentences", 300, BENCH.size)
        for (r in changed) {
            assertRestores(r)
            for (c in r.changes) {
                val onlyJoin = c.typed.length == c.written.length &&
                    c.typed.indices.all { c.typed[it] == c.written[it] || (c.typed[it] == ' ' && c.written[it] == '‌') }
                val spaceAfter = c.typed.replace("؛", "؛ ") == c.written
                assertTrue("«${c.typed}» → «${c.written}»", onlyJoin || spaceAfter)
                if (onlyJoin) {
                    val joined = c.written.split(' ').map { it.trim { ch -> !ch.isLetter() && ch != '‌' } } - c.typed.split(' ').toSet()
                    joined.forEach { assertTrue("«$it» is in the word list", WORDS.score(it) > 1) }
                }
            }
        }
        assertEquals("changed sentences (each listed above, reviewed)", EXPECTED_BENCH_CHANGES, changed.size)
    }

    companion object {
        val WORDS: PersianTidy.Words by lazy {
            PersianTidy.Words.parse(File(System.getProperty("user.dir")!!, "src/main/assets/persian_words.tsv").readText())
        }

        val BENCH: List<String> by lazy {
            PersianTidyTest::class.java.classLoader!!.getResource("typing_bench/testset.tsv")!!.readText().lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t')[3] }.toList()
        }

        /** The reviewed run of 26 Nov 2026 (A4.md): 12 sentences with «می / نمی» or «های» joined, one «؛با» → «؛ با». */
        const val EXPECTED_BENCH_CHANGES = 13
    }
}

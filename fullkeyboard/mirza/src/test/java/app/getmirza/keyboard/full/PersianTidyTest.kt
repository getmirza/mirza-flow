package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP A4 (spec ب۲): the persian-writing skill's deterministic rules ([PersianTidy]). The cases are the skill's own
 * examples (docstrings of `scripts/persian_cleanup.py` and `scripts/fa_lint.py`, `references/cleanup/paknevis-rules.md`,
 * `references/orthography.md`); the skill's `evals/evals.json` holds writing prompts for a model, not rule cases.
 * The second half is the guard of the WP: correct text never changes.
 */
class PersianTidyTest {
    private val z = "‌"

    private fun tidies(input: String, expected: String) {
        assertEquals("«$input»", expected, PersianTidy.tidy(input))
        assertEquals("twice «$input»", expected, PersianTidy.tidy(expected))
    }

    private fun keeps(text: String) = assertEquals("«$text» must stay", text, PersianTidy.tidy(text))

    @Test
    fun `the skill's editor example - verb, enclitic and question mark`() {
        // persian_cleanup.py --edit "می رود و خانه اش و 123 و ?" (digits stay Latin here, see the class comment).
        tidies("می رود و خانه اش و 123 و ?", "می${z}رود و خانه${z}اش و 123 و؟")
    }

    @Test
    fun `arabic letters and digits become persian`() {
        tidies("كتاب علي", "کتاب علی")
        tidies("مصطفى", "مصطفی")
        tidies("٤٥٦ تومان", "۴۵۶ تومان")
    }

    @Test
    fun `mi and nemi join the verb with a half-space`() {
        tidies("می روم", "می${z}روم")
        tidies("نمی شود", "نمی${z}شود")
        tidies("او می خواست برود", "او می${z}خواست برود")
        tidies("می شه بیای؟", "می${z}شه بیای؟")
        tidies("مي كنند", "می${z}کنند")
    }

    @Test
    fun `plural ha joins the word with a half-space`() {
        tidies("کتاب ها را خواندم", "کتاب${z}ها را خواندم")
        tidies("کتاب های من", "کتاب${z}های من")
        tidies("آدم هایی که دیدم", "آدم${z}هایی که دیدم")
    }

    @Test
    fun `enclitics after a final he join with a half-space`() {
        tidies("خانه ام", "خانه${z}ام")
        tidies("نامه ای نوشتم", "نامه${z}ای نوشتم")
        tidies("رفته اند", "رفته${z}اند")
        tidies("گفته اید", "گفته${z}اید")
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
    fun `correctly written words never change`() {
        // Spellings with hamza and the two correct ezafe forms.
        keeps("تأثیر مؤسسه بر مسئله")
        keeps("خانه${z}ی من و خانهٔ تو")
        // «تر و تازه», the preposition «در» before a verb, tanvin left as the keyboard's words have it.
        keeps("نان تر و تازه")
        keeps("در گرفت")
        keeps("لطفا بیا")
        // Digits, laughter, versions and Latin text.
        keeps("۱۱۱ و ههههه")
        keeps("نسخهٔ 2.5.1")
        keeps("Hello, world? yes; ok")
        // «می» (wine) and «نمی» (moisture) as nouns.
        keeps("جام می را بده")
        keeps("این می است")
        // «ها» of emphasis at the end of a clause, and the interjection.
        keeps("مواظب باش ها")
        keeps("بیا ها!")
        // Words that end in «ه» but take no enclitic.
        keeps("به اش")
        keeps("که ای")
        // Already correct half-spaces.
        keeps("می${z}روم و کتاب${z}ها و خانه${z}ام")
        keeps("")
    }

    @Test
    fun `on the typing bench set no letter of a word changes, only spaces that should be half-spaces`() {
        // The bench set (typing_bench/testset.tsv: Tatoeba and UD PerDT sentences, normalised) is correct text, but
        // some Tatoeba sentences write «می رفتم», «داشته اید», «شخصیت های» with a space. On 26 Nov 2026 the rules
        // changed 15 of the 300 sentences, each such a space into a half-space (and one «؛با» into «؛ با»).
        // The guard: no letter of any word ever changes; only the gaps between words do.
        val rows = javaClass.classLoader!!.getResource("typing_bench/testset.tsv")!!.readText().lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t')[3] }.toList()
        fun letters(s: String) = s.filter { !it.isWhitespace() && it != '\u200c' }
        val changed = rows.mapNotNull { s -> PersianTidy.tidy(s).takeIf { it != s }?.let { s to it } }
        println("PersianTidy bench: ${rows.size} sentences, ${changed.size} changed")
        changed.forEach { (a, b) -> println("  «$a» → «$b»") }
        assertEquals("sentences", 300, rows.size)
        val wordsChanged = changed.filter { (a, b) -> letters(a) != letters(b) }
        assertEquals("sentences whose letters changed", emptyList<Pair<String, String>>(), wordsChanged)
        assertEquals("changed sentences (all reviewed: spaces that should be half-spaces)", 15, changed.size)
    }
}

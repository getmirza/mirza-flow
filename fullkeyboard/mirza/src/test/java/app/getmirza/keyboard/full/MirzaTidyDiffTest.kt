package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V2 (spec ص۴, principle 3): the word comparison of the text before and after «مرتب کن». Each expectation is the pairs a
 * person sees: their own words and the tidy words that replaced them, and that putting back any one pair changes only
 * that stretch of the tidy text.
 */
class MirzaTidyDiffTest {
    private fun pairs(raw: String, tidy: String) = MirzaTidyDiff.changes(raw, tidy).map { it.typed to it.written }

    /** Restoring [c] in [tidy] as the service does: only the written stretch at its place changes. */
    private fun restore(tidy: String, c: MirzaOwnWords.Change): String {
        assertEquals(c.written, tidy.substring(c.start, c.end))
        return tidy.substring(0, c.start) + c.typed + tidy.substring(c.end)
    }

    /** Every change sits on its written words and none of its written stretch is glued to a letter outside it. */
    private fun assertStandsAlone(tidy: String, changes: List<MirzaOwnWords.Change>) {
        for (c in changes) {
            assertEquals(c.written, tidy.substring(c.start, c.end))
            if (c.start > 0) assertTrue("glued before: $c", !MirzaOwnWords.isWordChar(tidy.codePointBefore(c.start)))
            if (c.end < tidy.length) assertTrue("glued after: $c", !MirzaOwnWords.isWordChar(tidy.codePointAt(c.end)))
        }
    }

    @Test
    fun `nothing changed gives nothing, spaces alone are not a word change`() {
        assertEquals(emptyList<Pair<String, String>>(), pairs("من رفتم خانه", "من رفتم خانه"))
        assertEquals(emptyList<Pair<String, String>>(), pairs("من  رفتم\nخانه", "من رفتم خانه"))
    }

    @Test
    fun `a broken word of speech recognition is one pair, the rest stays`() {
        assertEquals(listOf("حامگی" to "حاملگی"), pairs("دوران حامگی سخت بود", "دوران حاملگی سخت بود"))
    }

    @Test
    fun `two words written as one with a half-space are one pair, both ways`() {
        assertEquals(listOf("می خوام" to "می‌خوام"), pairs("من می خوام برم", "من می‌خوام برم"))
        assertEquals(listOf("کتاب‌ها" to "کتاب ها"), pairs("این کتاب‌ها", "این کتاب ها"))
    }

    @Test
    fun `arabic and persian letter variants are a change`() {
        assertEquals(listOf("علي" to "علی", "كتاب" to "کتاب"), pairs("علي كتاب را آورد", "علی کتاب را آورد"))
        // a vowel mark belongs to its word
        assertEquals(listOf("کتاب" to "کتابِ"), pairs("کتاب من", "کتابِ من"))
    }

    @Test
    fun `next to each other, words that agree apart from spelling still restore one by one`() {
        assertEquals(listOf("علي" to "علی", "می خوام" to "می‌خوام"), pairs("علي می خوام فردا", "علی می‌خوام فردا"))
        assertEquals(listOf("كتاب‌ها" to "کتاب ها", "ي" to "ی"), pairs("كتاب‌ها ي", "کتاب ها ی"))
    }

    @Test
    fun `punctuation added around changed words keeps them one by one (seen on the emulator)`() {
        assertEquals(listOf("سلام" to "سلام،", "سلام" to "سلام‌ها."), pairs("سلام سلام", "سلام، سلام‌ها."))
        assertEquals(listOf("یه" to "یک", "روزی" to "روز،", "رفتیم" to "رفتیم."), pairs("یه روزی رفتیم", "یک روز، رفتیم."))
    }

    @Test
    fun `added punctuation goes with the word before it`() {
        assertEquals(listOf("رفتم" to "رفتم."), pairs("من رفتم", "من رفتم."))
        assertEquals(listOf("سلام" to "سلام،", "خوبی" to "خوبی؟"), pairs("سلام خوبی", "سلام، خوبی؟"))
    }

    @Test
    fun `changed punctuation glued to a word takes the word, so it stands alone`() {
        val raw = "رفتم، آمدم"
        val tidy = "رفتم؛ آمدم"
        assertEquals(listOf("رفتم،" to "رفتم؛"), pairs(raw, tidy))
        assertStandsAlone(tidy, MirzaTidyDiff.changes(raw, tidy))
    }

    @Test
    fun `a dropped word goes with the word before it, or after it at the start`() {
        assertEquals(listOf("من خب" to "من"), pairs("من خب رفتم", "من رفتم"))
        assertEquals(listOf("خب من" to "من"), pairs("خب من رفتم", "من رفتم"))
    }

    @Test
    fun `a self-correction is one pair`() {
        // the dropped words take the word before them
        assertEquals(listOf("ساعت ۴، نه" to "ساعت"), pairs("ساعت ۴، نه ۳ بیا", "ساعت ۳ بیا"))
    }

    @Test
    fun `changes keep the tidy offset of the field`() {
        val c = MirzaTidyDiff.changes("علي آمد", "علی آمد", offset = 7).single()
        assertEquals(7, c.start)
        assertTrue(c.tidy)
    }

    @Test
    fun `restoring any one pair changes only that stretch, all of them gives the words back`() {
        val raw = "سلام علي  جان من می خوام فردا ساعت ۴، نه ۳ بیام خب باشه"
        val tidy = "سلام علی‌جان، من می‌خوام فردا ساعت ۳ بیام. باشه."
        val changes = MirzaTidyDiff.changes(raw, tidy)
        assertTrue(changes.size >= 4)
        assertStandsAlone(tidy, changes)
        for (c in changes) {
            val once = restore(tidy, c)
            assertEquals(tidy.substring(0, c.start), once.substring(0, c.start))
            assertEquals(tidy.substring(c.end), once.substring(c.start + c.typed.length))
        }
        // From the last to the first, so earlier offsets stay right: the person's words come back, spaces as tidied.
        var text = tidy
        for (c in changes.sortedByDescending { it.start }) text = restore(text, c)
        assertEquals(raw.split(Regex("\\s+")), text.split(Regex("\\s+")))
    }

    @Test
    fun `changes never overlap and are in text order`() {
        val changes = MirzaTidyDiff.changes("یه روز خب رفتیم، اونجا ، دیدیم", "یک روز رفتیم؛ آنجا دیدیم.")
        assertTrue(changes.size >= 3)
        for (k in 1 until changes.size) assertTrue(changes[k - 1].end <= changes[k].start)
    }

    /**
     * V2b (emulator, 26 Nov: a 3,643-character Chrome field kept no word records after «مرتب کن»): a field up to the
     * own-word limit (4,000 characters, about 800 words) with a few scattered changes keeps every one of them.
     */
    @Test
    fun `V2b a long field with a few scattered changes keeps every word change`() {
        val words = (1..800).map { "و$it" }
        val raw = words.toMutableList().apply { this[0] = "علي"; this[400] = "می خوام"; this[799] = "بیام" }.joinToString(" ")
        val tidy = words.toMutableList().apply { this[0] = "علی"; this[400] = "می‌خوام"; this[799] = "بیام." }.joinToString(" ")
        assertTrue(raw.length in 3_500..4_000)
        val changes = MirzaTidyDiff.changes(raw, tidy)
        assertEquals(listOf("علي" to "علی", "می خوام" to "می‌خوام", "بیام" to "بیام."), changes.map { it.typed to it.written })
        assertStandsAlone(tidy, changes)
    }

    @Test
    fun `too long to compare gives no word changes`() {
        val raw = (1..600).joinToString(" ") { "الف$it" }
        val tidy = (1..600).joinToString(" ") { "ب$it" }
        assertEquals(emptyList<MirzaOwnWords.Change>(), MirzaTidyDiff.changes(raw, tidy))
    }

    @Test
    fun `the undo follows restored words and gives the exact text back`() {
        val raw = "علي  رفت"
        val tidy = "علی رفت."
        val field = "ab $tidy"
        val undo = MirzaTidyUndo(raw, tidy, 3, field)
        assertTrue(undo.matches(field))
        val c = MirzaTidyDiff.changes(raw, tidy, 3).first()
        undo.restored(c, field)
        assertEquals("علي رفت.", undo.after)
        assertTrue(undo.matches("ab علي رفت."))
        // V2 review 1, finding 1: only the whole field exactly as the keyboard left it (stricter than before)
        assertFalse(undo.matches("ab علي رفت. بعد"))
        // a change not where the undo expects it: «برگردان» refuses rather than guess
        undo.restored(c.copy(start = 50), "ab علي رفت.")
        assertNull(undo.after)
    }

    // ---- V2 review 1, finding 5 ----

    @Test
    fun `R1-5 a changed emoji is one change of whole characters, never a part of one`() {
        assertEquals(listOf("👍🏽" to "👍🏻"), pairs("خوبه 👍🏽", "خوبه 👍🏻"))
        val family = "👨‍👩‍👧" // a family: three people joined by ZWJ
        assertEquals(listOf(family to "👨"), pairs("ما $family", "ما 👨"))
        assertEquals(listOf("🇮🇷" to "🇩🇪"), pairs("از 🇮🇷", "از 🇩🇪"))
    }

    /** Stated limit: words changed together with a different word count restore as one group, not one by one. */
    @Test
    fun `R1-5 words replaced by fewer words restore as one group`() {
        assertEquals(listOf("saw three" to "watched"), pairs("we saw three birds", "we watched birds"))
    }

    @Test
    fun `R1-5 the typing's own corrections never push out the records of a tidy`() {
        val words = MirzaOwnWords()
        val tidy = (0 until MirzaOwnWords.MAX_TIDY + 5).map { MirzaOwnWords.Change("a$it", "b$it", it * 10, tidy = true) }
        words.recordTidy(tidy, session = 1)
        words.measured((0 until MirzaOwnWords.MAX_TIDY + 5).joinToString("") { "b$it".padEnd(10) })
        for (k in 0 until MirzaOwnWords.MAX + 3) words.record("x$k", "y$k", 5_000 + k * 10, session = 1)
        val field = { at: Int, text: String -> MirzaOwnWords.Field(" $text", at - 1, at + 1, at + 1, false) }
        // The oldest typing corrections go, the tidy records all stay.
        assertEquals("b5", words.at(field(50, "b5 "), 1)?.written)
        assertEquals("b204", words.at(field(2040, "b204 "), 1)?.written)
        assertNull("the oldest typing correction went", words.at(field(5_000, "y0 "), 1))
        assertEquals("y${MirzaOwnWords.MAX + 2}", words.at(field(5_000 + (MirzaOwnWords.MAX + 2) * 10, "y${MirzaOwnWords.MAX + 2} "), 1)?.written)
    }
}

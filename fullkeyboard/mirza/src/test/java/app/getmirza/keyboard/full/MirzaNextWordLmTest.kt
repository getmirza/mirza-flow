package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the next-word model is asked ([MirzaNextWordLm.context], [MirzaNextWordLm.prefix]) and where its words go ([MirzaNextWordLm.merge]). */
class MirzaNextWordLmTest {
    private fun context(before: String, typed: String = "", cut: Boolean = false) = MirzaNextWordLm.context(before, typed, cut)

    @Test
    fun theWordsBeforeAreTheRunOfPersianWordsAtTheCursor() {
        assertEquals(listOf("سلام", "خوبی"), context("سلام خوبی "))
        assertEquals(listOf("من", "می‌روم"), context("رفت. من می‌روم "))
        assertEquals(emptyList<String>(), context(""))
        assertEquals(emptyList<String>(), context("سلام، "))
        assertEquals(emptyList<String>(), context("سلام\n"))
        assertEquals(emptyList<String>(), context("ساعت ۵ "))
    }

    @Test
    fun theTextIsCleanedAsTheTrainingTextWas() {
        // Arabic yeh and kaf, a vowel mark, a stretched word; Latin letters are skipped.
        assertEquals(listOf("کتاب", "علی", "سلام"), context("كتابِ علي ok ســلام "))
    }

    @Test
    fun theWordBeingTypedIsNotAWordBefore() {
        assertEquals(listOf("سلام"), context("سلام خو", "خو"))
        assertNull("another key came since the question", context("سلام خوب", "خو"))
        assertNull("letters glued to the cursor", context("سلام", ""))
        assertNull("a digit glued to the word", context("۵تا", "تا"))
    }

    @Test
    fun aReadThatStartsInsideAWordDropsThatWord() {
        assertEquals(listOf("خوبی"), context("لام خوبی ", cut = true))
        assertEquals(emptyList<String>(), context("لام", "", cut = true).orEmpty())
    }

    @Test
    fun thePrefixIsThePersianLettersWithoutHalfSpace() {
        assertEquals("میخ", MirzaNextWordLm.prefix("می‌خ"))
        assertEquals("کی", MirzaNextWordLm.prefix("كي"))
        assertEquals("", MirzaNextWordLm.prefix(""))
        assertNull(MirzaNextWordLm.prefix("ok"))
        assertNull(MirzaNextWordLm.prefix("م۲"))
    }

    @Test
    fun afterAFinishedWordTheModelsWordsComeFirst() {
        assertEquals(listOf("خوبی", "به", "علیکم", "دوست"), MirzaNextWordLm.merge(listOf("علیکم", "خوبی", "دوست"), -1, "", listOf("خوبی", "به")))
    }

    @Test
    fun whileTypingTheTypedWordAndTheWordSpaceWritesKeepTheirPlaces() {
        assertEquals(listOf("خو", "خوب", "خوبی", "خواب"), MirzaNextWordLm.merge(listOf("خو", "خوب", "خواب"), 1, "خو", listOf("خوب", "خوبی", "خواب")))
        assertEquals(listOf("خو", "خوبی", "خوب"), MirzaNextWordLm.merge(listOf("خو", "خوب"), -1, "خو", listOf("خوبی")))
        assertEquals(emptyList<String>(), MirzaNextWordLm.merge(emptyList(), -1, "خو", listOf("خوبی")))
    }

    @Test
    fun theSpeedGateReadsTheSlowestFivePercent() {
        val speed = MirzaNextWordLm.speed(LongArray(100) { (it + 1) * 1_000_000L })
        assertEquals(95.0, speed.p95Ms, 1e-9)
        assertEquals(50.0, speed.p50Ms, 1e-9)
        assertEquals(100.0, speed.maxMs, 1e-9)
    }

    @Test
    fun aModelWithoutAFileDescriptorIsReadIntoOneNativeBufferWhole() {
        val bytes = ByteArray(3 * 1024 * 1024 + 17) { (it * 31).toByte() }
        // available() says nothing, as a compressed asset's stream may: the buffer must still grow to the whole file.
        val stream = object : java.io.ByteArrayInputStream(bytes) { override fun available() = 0 }
        val buffer = MirzaNextWordLm.readDirect(stream)
        org.junit.Assert.assertTrue("off the heap", buffer.isDirect)
        assertEquals(bytes.size, buffer.remaining())
        val back = ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }
        org.junit.Assert.assertArrayEquals(bytes, back)
    }
}

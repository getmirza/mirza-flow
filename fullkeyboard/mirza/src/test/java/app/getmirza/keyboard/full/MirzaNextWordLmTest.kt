package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun theSpeedGateAsksTheKeyboardsOwnQuestionsWhileItTypesItsText() {
        // Card 31JOTgnz: the gate measured single model runs (3 to 10 ms on phones) while the phones' real answers
        // (full_lm_speed, the time of Engine.predict) took about 27 ms. The gate now times that same call.
        val asked = ArrayList<Pair<List<String>, String>>()
        val lm = object : MirzaNextWordLm.Engine {
            override fun benchmark() = LongArray(0)
            override fun predict(context: List<String>, prefix: String): List<String> { asked += context to prefix; return emptyList() }
            override fun close() {}
        }
        val times = MirzaNextWordLm.replay(lm)
        assertEquals(MirzaNextWordLm.SPEED_RUNS, times.size)
        assertEquals(MirzaNextWordLm.SPEED_RUNS, asked.size)
        // After each letter, and after each space (the next word): what the service asks at those keys.
        assertEquals(listOf(emptyList<String>() to "", emptyList<String>() to "س", emptyList<String>() to "سل",
            emptyList<String>() to "سلا", emptyList<String>() to "سلام", listOf("سلام") to "", listOf("سلام") to "و"), asked.take(7))
        // The words before grow as the text goes on, as they do in a message.
        assertEquals(listOf("سلام", "وقت", "بخیر", "امروز"), asked.first { it.first.size == 4 }.first)
        assertTrue("the gate reaches long contexts: ${asked.maxOf { it.first.size }}", asked.maxOf { it.first.size } >= 15)
        // The telemetry's measure (full_lm_speed) is this replay, with nothing else in between.
        val n = asked.size
        assertEquals(MirzaNextWordLm.SPEED_RUNS, MirzaNextWordLm.lookups(lm).runs)
        assertEquals(MirzaNextWordLm.SPEED_RUNS, asked.size - n)
    }

    @Test
    fun theOnOffGateKeepsItsPerRunMeasureAndItsLimit() {
        // Owner's decision (10 Dec 2026): the release keeps what turns the model on or off; no phone loses the model.
        var asked = 0
        val lm = object : MirzaNextWordLm.Engine {
            override fun benchmark() = LongArray(100) { (it % 10 + 1) * 1_000_000L } // 1 to 10 ms a run
            override fun predict(context: List<String>, prefix: String): List<String> { asked++; return emptyList() }
            override fun close() {}
        }
        val speed = MirzaNextWordLm.gate(lm)
        assertEquals("the gate times the engine's single runs, not its answers", 0, asked)
        assertEquals(10.0, speed.p95Ms, 1e-9)
        assertEquals(20.0, MirzaNextWordLm.MAX_P95_MS, 0.0)
        assertTrue(MirzaNextWordLm.on(speed))
        assertTrue(MirzaNextWordLm.on(MirzaNextWordLm.Speed(100, 15.0, 15.0, 20.0, 30.0)))
        assertTrue(!MirzaNextWordLm.on(MirzaNextWordLm.Speed(100, 15.0, 15.0, 20.01, 30.0)))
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

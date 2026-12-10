package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The personal layer (card 133dcxZR, ن۳۳): the person's own words after the last one or two words, mixed with the
 * model as P = a·U + (1−a)·M. U and the weight a follow the bench's reference (lab/small-fa-bench/nextword/
 * personal.py, class User); the numbers below are that code's output for the same words.
 */
class MirzaPersonalLmTest {
    private val seq = listOf(
        emptyList<String>() to "من", listOf("من") to "امروز", listOf("من", "امروز") to "به",
        listOf("امروز", "به") to "خانه", emptyList<String>() to "من", listOf("من") to "امروز", listOf("من", "امروز") to "رفتم",
    )

    private fun taught(): MirzaPersonalLm = MirzaPersonalLm(halfLife = 4.0).apply {
        for ((ctx, w) in seq) learn(ctx, w, 0.01)
    }

    private fun assertProbs(expected: Map<String, Double>, got: Map<String, Double>) {
        assertEquals(expected.keys, got.keys)
        for ((w, p) in expected) assertEquals(w, p, got.getValue(w), 1e-5)
    }

    @Test
    fun `the person's probabilities are the reference's Witten-Bell mix of 2, 1 and 0 words before`() {
        val u = taught()
        u.prob(listOf("من", "امروز")).let { (p, n) ->
            assertEquals(1.5, n, 1e-5)
            assertProbs(mapOf("امروز" to 0.043738, "به" to 0.241828, "خانه" to 0.020618, "رفتم" to 0.483656, "من" to 0.036779), p)
        }
        u.prob(listOf("من")).let { (p, n) ->
            assertEquals(1.261345, n, 1e-5)
            assertProbs(mapOf("امروز" to 0.617019, "به" to 0.023481, "خانه" to 0.027923, "رفتم" to 0.046961, "من" to 0.04981), p)
        }
        u.prob(emptyList()).let { (p, n) ->
            assertEquals(1.06066, n, 1e-5)
            assertEquals(0.569379, p.getValue("من"), 1e-5)
        }
        u.prob(listOf("x")).let { (p, n) ->
            assertEquals(0.0, n, 0.0)
            assertEquals(0.133949, p.getValue("امروز"), 1e-5)
        }
    }

    @Test
    fun `the mixing weight starts at 0·2 per history bucket and moves by one EM step, between 0·02 and 0·95`() {
        val u = taught()
        assertEquals(0.208915, u.weight(0.0), 1e-5)
        assertEquals(0.2, u.weight(1.2), 0.0)
        assertEquals(0.2, u.weight(60.0), 0.0)
        val v = MirzaPersonalLm()
        repeat(2000) { v.learn(listOf("سلام"), "خوبی", 0.0) } // the person always, the model never: a goes up to its cap
        assertEquals(0.95, v.weight(v.prob(listOf("سلام")).second), 1e-9)
        val m = MirzaPersonalLm()
        repeat(2000) { m.learn(listOf("سلام"), "خوبی" + it, 1.0) } // new words the model knows well: a goes down to its floor
        assertEquals(0.02, m.weight(m.prob(listOf("سلام")).second), 1e-9)
        val n = MirzaPersonalLm()
        n.learn(listOf("سلام"), "خوبی", null) // no model probability known: counted, the weight is left alone
        assertEquals(0.2, n.weight(0.0), 0.0)
        assertTrue(n.prob(listOf("سلام")).first.containsKey("خوبی"))
    }

    @Test
    fun `old counts fade with the half-life`() {
        val u = MirzaPersonalLm(halfLife = 2.0)
        u.learn(emptyList(), "الف", null)
        repeat(2) { u.learn(listOf("پ"), "ب", null) }
        // «الف» was counted 2 words ago: half of one count is left; «ب» has 1 + the first count after one word, √½.
        val (p, _) = u.prob(listOf("ت"))
        assertEquals(0.5 / (1 + Math.sqrt(0.5)), p.getValue("الف") / p.getValue("ب"), 1e-9)
    }

    @Test
    fun `the strip's words are ranked by the mix, and a word only the person wrote comes in`() {
        val u = MirzaPersonalLm()
        repeat(30) { u.learn(listOf("سلام"), "عزیزدلم", 0.0) }
        val model = listOf("خوبی" to Math.log(0.3), "عزیزم" to Math.log(0.2), "دوست" to Math.log(0.1), "جان" to Math.log(0.05))
        val mixed = u.mix(listOf("سلام"), "", model)
        assertEquals("عزیزدلم", mixed.first().first)
        assertEquals(listOf("عزیزدلم", "خوبی", "عزیزم"), mixed.take(3).map { it.first })
        // The prefix: only words that start with the typed letters, the person's too.
        assertEquals(listOf("عزیزدلم", "عزیزم"), u.mix(listOf("سلام"), "عز", model.filter { it.first.startsWith("عز") }).map { it.first })
        // Log-probabilities of the mix, the model's words keep their own spelling (a half-space).
        val a = u.weight(u.prob(listOf("سلام")).second)
        val got = u.mix(listOf("سلام"), "", listOf("می‌روم" to Math.log(0.4))).first { it.first == "می‌روم" }
        assertEquals(Math.log((1 - a) * 0.4), got.second, 1e-9)
        // With nothing learned the model's order is kept.
        assertEquals(model.map { it.first }, MirzaPersonalLm().mix(listOf("سلام"), "", model).map { it.first })
    }

    @Test
    fun `scores for the swipe and the ranking mix the person in, and keep a missing answer missing`() {
        val u = MirzaPersonalLm()
        repeat(30) { u.learn(listOf("خیلی"), "ممنوع", 0.0) }
        val words = listOf("ممنون", "ممنوع", "hello")
        val s = u.mixScores(listOf("خیلی"), words, doubleArrayOf(Math.log(0.5), Math.log(0.01), Double.NaN))!!
        assertTrue("the person's word wins: ${s.toList()}", s[1] > s[0])
        assertTrue("a word neither knows stays unscored", s[2].isNaN())
        assertNull(u.mixScores(listOf("خیلی"), words, null))
    }

    @Test
    fun `a written word is learned with the model's probability from the answers seen for its words before`() {
        val v = MirzaPersonalLm()
        v.seen(listOf("سلام"), listOf("خوبی" to Math.log(0.9)))
        v.wrote(listOf("سلام"), "خوبی")
        assertEquals(1, v.words)
        assertTrue("the model knew it well: a goes down", v.weight(0.0) < 0.2)
        // No answers seen for these words before: counted, the weight is left alone.
        val n = MirzaPersonalLm()
        n.wrote(listOf("کتاب"), "دفتر")
        assertEquals(0.2, n.weight(0.0), 0.0)
    }

    // Review of 38796346, finding 3: the reference (personal.py) scores M for every written word. A word outside the
    // model's answers has a small M, not none: the EM step still runs, and the person's weight goes up.
    @Test
    fun `a written word outside the model's answers gets a small floor for M in the EM step`() {
        val u = MirzaPersonalLm()
        u.learn(listOf("سلام"), "قندعسلم", null)
        val (p, n) = u.prob(listOf("سلام"))
        assertTrue(p.getValue("قندعسلم") > 0)
        val before = u.weight(n)
        u.seen(listOf("سلام"), listOf("خوبی" to Math.log(0.3), "دوست" to Math.log(0.2)))
        u.wrote(listOf("سلام"), "قندعسلم")
        val pm = MirzaPersonalLm.PM_FLOOR
        val pu = p.getValue("قندعسلم")
        val post = before * pu / (before * pu + (1 - before) * pm)
        assertEquals(before + MirzaPersonalLm.STEP * (post - before), u.weight(n), 1e-12)
    }

    // Review of 38796346, finding 5: a word only the person wrote comes onto the strip from its second time.
    @Test
    fun `a word only the person knows is offered from its second time`() {
        val u = MirzaPersonalLm()
        val model = listOf("خوبی" to Math.log(0.001))
        u.learn(listOf("سلام"), "قندعسلم", null)
        assertFalse(u.mix(listOf("سلام"), "", model).any { it.first == "قندعسلم" })
        u.learn(listOf("سلام"), "قندعسلم", null)
        assertTrue(u.mix(listOf("سلام"), "", model).any { it.first == "قندعسلم" })
    }

    // Review of 38796346, finding 2: the strip's own words come from short best-first lists, not a scan of all words.
    @Test
    fun `the person's words offered are the best of the words before, and of the letters typed`() {
        val u = MirzaPersonalLm()
        for (i in 0 until 500) repeat(2) { u.learn(listOf("w${i % 7}"), "x$i", null) }
        repeat(40) { u.learn(listOf("سلام"), "عزیزدلم", null) }
        repeat(3) { u.learn(listOf("کتاب"), "ززز", null) }
        assertEquals("عزیزدلم", u.mix(listOf("سلام"), "", emptyList()).first().first)
        // A word written often enough, typed by its first letters after other words, is still found.
        assertTrue(u.mix(listOf("هوا"), "زز", emptyList()).any { it.first == "ززز" })
    }

    @Test
    fun `clearing forgets everything, and the store round trip keeps everything`() {
        val u = taught()
        val back = MirzaPersonalLm.decode(u.encode())!!
        assertEquals(u.encode(), back.encode())
        assertProbs(u.prob(listOf("من")).first, back.prob(listOf("من")).first)
        assertEquals(u.weight(0.0), back.weight(0.0), 0.0)
        u.clear()
        assertTrue(u.prob(listOf("من")).first.isEmpty())
        assertEquals(0, u.words)
        assertEquals(0.2, u.weight(0.0), 0.0)
        assertNull("a damaged store is not read", MirzaPersonalLm.decode("garbage\tline"))
    }

    // Review of 38796346, finding 6: a damaged line is skipped (and counted), not the whole file.
    @Test
    fun `a damaged line is skipped, the rest of the store is read`() {
        val u = taught()
        val lines = u.encode().split('\n').toMutableList()
        lines.add(3, "1\tمن\tbroken")
        lines.add(4, "9\tx\ty\ty\t1.0\t1\t1")
        val back = MirzaPersonalLm.decode(lines.joinToString("\n"))!!
        assertEquals(2, back.skipped)
        assertEquals(u.encode(), back.encode())
    }

    @Test
    fun `NaN and out-of-range values are clamped or dropped on load`() {
        val text = listOf(
            "mirza-personal-lm 2", "h\tNaN", "t\t5",
            "a\tNaN,7.0,-1.0,0.5,0.2",
            "2\t\tمن\tمن\tNaN\t1\t1",
            "2\t\tتو\tتو\t-3.0\t1\t1",
            "2\t\tاو\tاو\t2.0\t99\t0",
        ).joinToString("\n")
        val u = MirzaPersonalLm.decode(text)!!
        assertEquals(2, u.skipped)
        assertEquals(0.2, u.weight(0.0), 0.0)
        assertEquals(MirzaPersonalLm.MAX_WEIGHT, u.weight(1.0), 0.0)
        assertEquals(MirzaPersonalLm.MIN_WEIGHT, u.weight(3.0), 0.0)
        val (p, _) = u.prob(emptyList())
        assertEquals(setOf("او"), p.keys)
        assertTrue(p.values.all { it.isFinite() && it in 0.0..1.0 })
        assertEquals(5, u.words)
    }

    @Test
    fun `nothing learned since the last save leaves the version alone`() {
        val u = taught()
        val v = u.version
        u.prune()
        u.mix(listOf("من"), "", emptyList())
        assertEquals(v, u.version)
        u.learn(listOf("من"), "تو", null)
        assertTrue(u.version != v)
    }

    // Re-review F2: the store is read line by line from a reader and written to a writer (no whole-file string).
    @Test
    fun `the store is read from a reader and written to a writer`() {
        val u = taught()
        val out = java.io.StringWriter()
        u.write(out)
        assertEquals(u.encode(), out.toString())
        val back = MirzaPersonalLm.read(java.io.BufferedReader(java.io.StringReader(out.toString())))!!
        assertEquals(u.encode(), back.encode())
        assertNull(MirzaPersonalLm.read(java.io.BufferedReader(java.io.StringReader(""))))
    }

    @Test
    fun `the store stays bounded`() {
        val u = MirzaPersonalLm(maxEntries = 100)
        for (i in 0 until 1000) u.learn(listOf("w${i % 37}"), "x$i", null)
        u.prune()
        assertTrue(u.entries <= 3 * 100)
        assertTrue("the newest words stay", u.prob(emptyList()).first.containsKey("x999"))
        assertTrue("the spellings of dropped words go too", u.spellings <= u.entries)
    }
}

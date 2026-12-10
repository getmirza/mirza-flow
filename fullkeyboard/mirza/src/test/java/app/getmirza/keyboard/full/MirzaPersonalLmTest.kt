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
    fun `a new word after the last question's words is learned once, a repeated question or a jump is not`() {
        val u = MirzaPersonalLm()
        u.observe(emptyList())
        u.observe(listOf("من")) // the word «من» was written
        u.observe(listOf("من")) // the same question again (the strip and the touch areas)
        u.observe(listOf("من", "امروز"))
        u.observe(listOf("کتاب", "دفتر", "قلم")) // the cursor went elsewhere: nothing learned
        assertEquals(2, u.words)
        assertTrue(u.prob(listOf("من")).first.containsKey("امروز"))
        assertFalse(u.prob(emptyList()).first.containsKey("قلم"))
        // A window that dropped its first word (300 letters read) still learns the new last word.
        u.observe(listOf("الف", "ب", "پ"))
        u.observe(listOf("ب", "پ", "ت"))
        assertEquals(3, u.words)
        // The model's probability of the learned word comes from the answers seen for its context.
        val v = MirzaPersonalLm()
        v.observe(listOf("سلام"))
        v.seen(listOf("سلام"), listOf("خوبی" to Math.log(0.9)))
        v.observe(listOf("سلام", "خوبی"))
        assertTrue("the model knew it well: a goes down", v.weight(0.0) < 0.2)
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

    @Test
    fun `the store stays bounded`() {
        val u = MirzaPersonalLm(maxEntries = 100)
        for (i in 0 until 1000) u.learn(listOf("w${i % 37}"), "x$i", null)
        u.prune()
        assertTrue(u.entries <= 3 * 100)
        assertTrue("the newest words stay", u.prob(emptyList()).first.containsKey("x999"))
    }
}

package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaPackPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The content-pack and remote-settings decisions (spec ر۱, ر۲, ر۴; work packages U2, U3), apart from Android. */
class MirzaPackPolicyTest {
    private val sha = "a".repeat(64)

    private fun entry(version: Int = 2, url: String = "https://getmirza.ir/app/keyboard-full/packs/dictionary-$version.tsv", min: Int = 0, channel: String = MirzaUpdateFeed.STABLE) =
        MirzaPackEntry(MirzaPackKind.DICTIONARY, version, url, 1000, sha, min, channel)

    @Test
    fun `only getmirza ir pack folders are trusted, a test address only in a debug build`() {
        assertTrue(MirzaPackPolicy.trusted("https://getmirza.ir/app/keyboard-full/packs/dictionary-2.tsv", null))
        assertTrue(MirzaPackPolicy.trusted("https://getmirza.ir/app/beta/keyboard-full/packs/next_words-3.tsv", null))
        for (bad in listOf(
            "http://getmirza.ir/app/keyboard-full/packs/d.tsv",
            "https://getmirza.ir.evil.example/app/keyboard-full/packs/d.tsv",
            "https://getmirza.ir:8443/app/keyboard-full/packs/d.tsv",
            "https://user@getmirza.ir/app/keyboard-full/packs/d.tsv",
            "https://getmirza.ir/app/keyboard-full/packs/d.tsv?x=1",
            "https://getmirza.ir/app/keyboard-full/packs/../latest.json",
            "https://getmirza.ir/app/keyboard-full/packs/sub/d.tsv",
            "https://getmirza.ir/app/keyboard-full/d.tsv",
            "https://getmirza.ir/app/keyboard-full/packs/%2e%2e/d.tsv",
        )) assertFalse(bad, MirzaPackPolicy.trusted(bad, null))
        assertTrue(MirzaPackPolicy.trusted("http://127.0.0.1:9/any/d.tsv", "http://127.0.0.1:9"))
        val release = MirzaPackConfig.build(debug = false, channel = "stable", testBaseUrl = "http://10.0.2.2:8765/")
        assertNull("a release build ignores the test address", release.debugOrigin)
        assertEquals(listOf(MirzaPackConfig.STABLE_MANIFEST), release.manifests.map { it.first })
    }

    @Test
    fun `a pack that needs a newer app is skipped, one the phone has is not downloaded again`() {
        assertEquals(Decision.DOWNLOAD, MirzaPackPolicy.decide(entry(2), running = 19, have = 1, refused = emptyList(), debugOrigin = null))
        assertEquals(Decision.NEEDS_APP, MirzaPackPolicy.decide(entry(2, min = 20), running = 19, have = 1, refused = emptyList(), debugOrigin = null))
        assertEquals(Decision.HAVE, MirzaPackPolicy.decide(entry(2), running = 19, have = 2, refused = emptyList(), debugOrigin = null))
        assertEquals("the built-in copy is version 1", Decision.HAVE, MirzaPackPolicy.decide(entry(1), running = 19, have = 1, refused = emptyList(), debugOrigin = null))
        assertEquals(Decision.REFUSED, MirzaPackPolicy.decide(entry(2), running = 19, have = 1, refused = listOf("2:$sha"), debugOrigin = null))
        assertEquals(Decision.UNTRUSTED, MirzaPackPolicy.decide(entry(2, url = "https://example.com/app/keyboard-full/packs/d.tsv"), 19, 1, emptyList(), null))
        assertEquals(Decision.UNTRUSTED, MirzaPackPolicy.decide(entry(2).copy(sha256 = "xyz"), 19, 1, emptyList(), null))
        assertEquals(Decision.UNTRUSTED, MirzaPackPolicy.decide(entry(2).copy(sizeBytes = MirzaPackPolicy.MAX_PACK_BYTES + 1), 19, 1, emptyList(), null))
    }

    @Test
    fun `the newest pack of each kind wins, the public list on a tie`() {
        val beta = entry(3, url = "https://getmirza.ir/app/beta/keyboard-full/packs/d-3.tsv", channel = MirzaUpdateFeed.BETA)
        assertEquals(beta, MirzaPackPolicy.newest(listOf(entry(2), beta))[MirzaPackKind.DICTIONARY])
        val tie = beta.copy(version = 2)
        assertEquals(entry(2), MirzaPackPolicy.newest(listOf(tie, entry(2)))[MirzaPackKind.DICTIONARY])
    }

    @Test
    fun `every pack kind of the spec has an id, and the wired tables ship a built-in copy`() {
        assertEquals(
            listOf("dictionary", "half_space", "next_words", "letters", "emoji", "stickers", "themes", "voice_commands", "iranian_texts", "language_model", "language_model_pieces", "language_model_en", "language_model_en_pieces", "ai_row"),
            MirzaPackKind.entries.map { it.id },
        )
        for (k in listOf(MirzaPackKind.DICTIONARY, MirzaPackKind.HALF_SPACE, MirzaPackKind.NEXT_WORDS, MirzaPackKind.IRANIAN_TEXTS, MirzaPackKind.AI_ROW)) assertTrue(k.asset.isNotEmpty() && k.builtin >= 1)
    }

    /** Owner, 15 Dec 2026: no model is built in, so the site's first model pack (version 1) is downloaded. */
    @Test
    fun `the next-word model is not built in, so the first model pack is downloaded`() {
        for (k in listOf(MirzaPackKind.LANGUAGE_MODEL, MirzaPackKind.LANGUAGE_MODEL_PIECES)) {
            assertEquals(k.id, 0, k.builtin)
            val e = MirzaPackEntry(k, 1, "https://getmirza.ir/app/keyboard-full/packs/${k.id}-1.bin", sizeBytes = 1000L, sha256 = "a".repeat(64))
            assertEquals(k.id, MirzaPackPolicy.Decision.DOWNLOAD, MirzaPackPolicy.decide(e, running = 99, have = k.builtin, refused = emptySet(), debugOrigin = null))
        }
    }

    @Test
    fun `remote settings - a bad key is refused by itself, unknown keys are ignored, missing keys keep their defaults`() {
        val good = MirzaPackPolicy.settings(1, mapOf("packs" to false, "future_switch" to "x"), mapOf("check_hours" to 12))!!
        assertFalse(good.switch("packs"))
        assertTrue("not said: the default", good.switch("update_check"))
        assertEquals(12, good.number("check_hours"))
        assertNull("another format", MirzaPackPolicy.settings(2, emptyMap(), emptyMap()))
        // A switch that is not true or false, a number out of range, not whole, or given as text: each by itself.
        val bad = ArrayList<String>()
        val mixed = MirzaPackPolicy.settings(1, mapOf("packs" to "no", "swipe" to false), mapOf("check_hours" to 0, "low_minutes" to 1.5, "plan_low_days" to "6"), bad)!!
        assertEquals(listOf("packs", "check_hours", "low_minutes", "plan_low_days"), bad)
        assertTrue("its default", mixed.switch("packs"))
        assertFalse("the good key counts", mixed.switch("swipe"))
        assertEquals(6, mixed.number("check_hours"))
        assertEquals(10, mixed.number("low_minutes"))
        assertEquals(3, mixed.number("plan_low_days"))
        val d = MirzaPackPolicy.Settings.DEFAULTS
        assertTrue(d.switch("packs") && d.switch("update_check"))
        assertEquals(6, d.number("check_hours"))
    }

    @Test
    fun `packs and settings are looked for at most every few hours, a clock set back allows one`() {
        val h = 60 * 60 * 1000L
        assertTrue(MirzaPackPolicy.checkDue(10 * h, 0, 6))
        assertFalse(MirzaPackPolicy.checkDue(10 * h, 5 * h, 6))
        assertTrue(MirzaPackPolicy.checkDue(11 * h, 5 * h, 6))
        assertTrue(MirzaPackPolicy.checkDue(4 * h, 5 * h, 6))
    }

    @Test
    fun `store builds read the same packs and settings as the site build`() {
        // ر۴: a store build never installs the app itself, but packs and settings work in it as in the site build.
        val site = MirzaPackConfig.build(debug = false, channel = "stable", testBaseUrl = null)
        assertEquals(listOf(MirzaPackConfig.STABLE_SETTINGS), site.settings)
        val beta = MirzaPackConfig.build(debug = false, channel = "beta", testBaseUrl = null)
        assertEquals(listOf(MirzaPackConfig.BETA_SETTINGS, MirzaPackConfig.STABLE_SETTINGS), beta.settings)
        assertEquals(listOf(MirzaPackConfig.STABLE_MANIFEST, MirzaPackConfig.BETA_MANIFEST), beta.manifests.map { it.first })
    }

    // Review 1, finding 1: only kinds with a reader take packs, and every pack fits its kind before a table is built.
    @Test
    fun `only the kinds with a reader today take packs, each up to its own size`() {
        val readable = MirzaPackKind.entries.filter { it.readable }
        assertEquals(listOf(MirzaPackKind.DICTIONARY, MirzaPackKind.HALF_SPACE, MirzaPackKind.NEXT_WORDS, MirzaPackKind.IRANIAN_TEXTS, MirzaPackKind.LANGUAGE_MODEL, MirzaPackKind.LANGUAGE_MODEL_PIECES, MirzaPackKind.LANGUAGE_MODEL_EN, MirzaPackKind.LANGUAGE_MODEL_EN_PIECES, MirzaPackKind.AI_ROW), readable)
        for (k in MirzaPackKind.entries - readable) {
            val e = MirzaPackEntry(k, 2, "https://getmirza.ir/app/keyboard-full/packs/${k.id}-2.tsv", 1000, sha)
            assertEquals(k.id, Decision.NO_READER, MirzaPackPolicy.decide(e, 19, 1, emptyList(), null))
        }
        val big = entry(2).copy(sizeBytes = MirzaPackKind.DICTIONARY.maxBytes + 1)
        assertEquals(Decision.UNTRUSTED, MirzaPackPolicy.decide(big, 19, 1, emptyList(), null))
        // Review 1, finding 3: what the packs can take on the phone at most, over all kinds. The next-word model's two
        // files (about 15 MB + 2 MB, MIRZA_FORK.md) take the total past the 64 MB of the word tables alone.
        val tables = readable.filterNot { it.isLanguageModel }.sumOf { it.maxBytes } * MirzaPackPolicy.FILES_PER_KIND
        assertTrue("$tables", tables <= 64L shl 20)
        // Each language's model is a pair of its own (the English one since 21 Dec 2026), under the same bound.
        for ((language, kinds) in readable.filter { it.isLanguageModel }.groupBy { it.modelLanguage }) {
            val model = kinds.sumOf { it.maxBytes } * MirzaPackPolicy.FILES_PER_KIND
            assertTrue("$language: $model", model <= 64L shl 20)
        }
    }

    @Test
    fun `a half-space pack may only add half-spaces to the typed word`() {
        val k = MirzaPackKind.HALF_SPACE
        assertTrue(MirzaPackPolicy.fits(k, "میروم\tمی‌روم\nکتابها\tکتاب‌ها\n"))
        assertFalse("another word", MirzaPackPolicy.fits(k, "سلام\tخداحافظ\n"))
        assertFalse("a letter changed", MirzaPackPolicy.fits(k, "میروم\tمی‌رود\n"))
        assertFalse("no change", MirzaPackPolicy.fits(k, "میروم\tمیروم\n"))
        assertFalse("three fields", MirzaPackPolicy.fits(k, "میروم\tمی‌روم\tx\n"))
        assertFalse("too many lines", MirzaPackPolicy.fits(k, "ab\ta\u200cb\n".repeat(k.maxRows + 1)))
        assertFalse("empty", MirzaPackPolicy.fits(k, "\n\n"))
    }

    @Test
    fun `a next-word pack cannot grow far beyond its size, a dictionary pack must be sorted`() {
        val n = MirzaPackKind.NEXT_WORDS
        assertTrue(MirzaPackPolicy.fits(n, "سلام\tخوبی علیکم\n"))
        assertFalse("too many next words", MirzaPackPolicy.fits(n, "a\t" + (1..MirzaPackPolicy.MAX_NEXT + 1).joinToString(" ") { "w$it" } + "\n"))
        assertFalse("too many words in all", MirzaPackPolicy.fits(n, (0..n.maxWords / 9).joinToString("") { "w$it\ta b c d e f g h\n" }))
        assertFalse("a word too long", MirzaPackPolicy.fits(n, "a\t" + "b".repeat(MirzaPackPolicy.MAX_WORD + 1) + "\n"))
        val d = MirzaPackKind.DICTIONARY
        assertTrue(MirzaPackPolicy.fits(d, "الف\t20\nب\t30\n"))
        assertFalse("not sorted", MirzaPackPolicy.fits(d, "ب\t30\nالف\t20\n"))
        assertFalse("a score out of range", MirzaPackPolicy.fits(d, "ب\t300\n"))
        assertFalse("no reader", MirzaPackPolicy.fits(MirzaPackKind.EMOJI, "😀\tsmile\n"))
    }

    // Review 1, finding 5.
    @Test
    fun `the server's update pause ends by itself after 7 days`() {
        val day = 24 * 60 * 60 * 1000L
        assertTrue(MirzaPackPolicy.updateLookPaused(updateCheck = false, receivedAt = 10 * day, now = 16 * day))
        assertFalse(MirzaPackPolicy.updateLookPaused(false, 10 * day, 17 * day))
        assertFalse("a clock set back", MirzaPackPolicy.updateLookPaused(false, 10 * day, 9 * day))
        assertFalse("never received", MirzaPackPolicy.updateLookPaused(false, 0, day))
        assertFalse(MirzaPackPolicy.updateLookPaused(true, 10 * day, 11 * day))
        assertTrue(MirzaPackPolicy.FORCED_LOOK_MS <= day)
    }
}

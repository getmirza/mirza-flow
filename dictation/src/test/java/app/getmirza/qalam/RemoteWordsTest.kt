package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** New words over the air for any text of the app (keyboard/REMOTE_CONFIG.md). */
class RemoteWordsTest {
    @After
    fun tearDown() {
        RemoteWords.words = emptyMap()
        RemoteFlags.values = emptyMap()
        AppLanguage.current = Lang.FA
    }

    private fun server(vararg lines: Pair<String, String>) { RemoteWords.words = RemoteWords.good(mapOf(*lines)) }

    @Test
    fun `with no words from the server a text is the very one in the code`() {
        val text = "متن"
        assertSame(text, tr(text, "Text"))
        assertSame(text, tr(text))
    }

    @Test
    fun `any text of the app is reworded in its own language and no other text is touched`() {
        server("سرور کند است" to "متن کمی دیرتر می‌رسد", "Slow" to "A little later")
        assertEquals("متن کمی دیرتر می‌رسد", tr("سرور کند است", "Slow"))
        assertEquals("متن کمی دیرتر می‌رسد", tr("سرور کند است"))
        assertEquals("سرور کند است؛", tr("سرور کند است؛", "Slow;"))
        AppLanguage.current = Lang.EN
        assertEquals("A little later", tr("سرور کند است", "Slow"))
        server()
        assertEquals("Slow", tr("سرور کند است", "Slow"))
    }

    @Test
    fun `a text with changing parts keeps them, moved or left out as the new words say`() {
        server("نسخه‌ی {1} آماده است ({2} مگابایت)" to "{2} مگابایت؛ نسخه‌ی {1} رسید", "{1} روز مانده" to "اشتراکتان نزدیک پایان است")
        assertEquals("۲۴ مگابایت؛ نسخه‌ی ۱٫۲ رسید", tr("نسخه‌ی ۱٫۲ آماده است (۲۴ مگابایت)"))
        assertEquals("اشتراکتان نزدیک پایان است", tr("۳ روز مانده"))
        assertEquals("نسخه‌ی ۱٫۲ آماده است", tr("نسخه‌ی ۱٫۲ آماده است"))
        assertEquals("a part may hold braces or signs", "\$1 {1} مگابایت؛ نسخه‌ی \\x رسید", tr("نسخه‌ی \\x آماده است (\$1 {1} مگابایت)"))
    }

    @Test
    fun `a bad line is left out by itself`() {
        val good = RemoteWords.good(
            mapOf(
                "خوب" to "بهتر", "" to "الف", "ب" to " ", "پ" to "پ", "ت" to 5,
                "ث".repeat(RemoteWords.MAX_TEXT + 1) to "ج", "چ" to "ح".repeat(RemoteWords.MAX_TEXT + 1),
                "{1}" to "هر چیزی", "{1} و" to "کوتاه", "سلام {2}" to "از یک شمرده نشده", "سلام {1}{2} دوست" to "چسبیده", "سلام {1} دوست" to "بخش {2} نیست",
            ),
        )
        assertEquals(mapOf("خوب" to "بهتر"), good)
        assertEquals(RemoteWords.MAX_WORDS, RemoteWords.good((1..500).associate { "متن $it" to "نو" }).size)
    }

    @Test
    fun `the ways of a dictation follow the switches and the straight link always stays`() {
        assertEquals(Way.entries, Way.all(forced = false, auto = true))
        RemoteFlags.values = mapOf("dictation_packets" to false)
        assertEquals(listOf(Way.DIRECT_LIVE, Way.RELAY_LIVE), Way.all(forced = false, auto = true))
        RemoteFlags.values = mapOf("dictation_packets" to false, "dictation_relay" to false)
        assertEquals(listOf(Way.DIRECT_LIVE), Way.all(forced = false, auto = true))
        assertEquals(listOf(Way.DIRECT_LIVE), Way.all(forced = true, auto = true))
    }

    @Test
    fun `with the relay switched off the only side is asked again`() {
        assertEquals(Way.RELAY_LIVE, RouteChoice.other(listOf(Way.DIRECT_LIVE, Way.RELAY_LIVE), Way.DIRECT_LIVE))
        assertEquals(Way.DIRECT_LIVE, RouteChoice.other(listOf(Way.DIRECT_LIVE), Way.DIRECT_LIVE))
    }

    @Test
    fun `whatever the server's numbers, the recording can still be sent again before the answer is given up`() {
        assertEquals(30_000L, DictationController.FINISH_WAIT_CAP_MS)
        for (finish in listOf(10_000, 60_000)) for (answer in listOf(20_000, 120_000)) {
            RemoteFlags.values = mapOf("finish_wait_ms" to finish, "answer_wait_ms" to answer)
            assertTrue(DictationController.FINISH_WAIT_CAP_MS in 1..DictationController.ANSWER_DEADLINE_MS - DictationController.FALLBACK_MS)
        }
    }

    @Test
    fun `of two lines that fit, the one that says more of the text is used, in any order`() {
        val wide = "{1} دانلود شد" to "تمام"
        val close = "{1} مگابایت دانلود شد" to "{1} مگ رسید"
        server(wide, close)
        assertEquals("۵ مگ رسید", tr("۵ مگابایت دانلود شد"))
        server(close, wide)
        assertEquals("۵ مگ رسید", tr("۵ مگابایت دانلود شد"))
    }

    @Test
    fun `the silence that ends a recording follows the server's numbers, whatever their mix`() {
        assertEquals(2_500, EndOfSpeech().needMs().coerceAtMost(2_500))
        for (min in listOf(1_000, 4_000)) for (max in listOf(4_000, 15_000)) {
            RemoteFlags.values = mapOf("silence_min_ms" to min, "silence_max_ms" to max, "silence_open_ms" to 60_000)
            assertTrue(EndOfSpeech().needMs() in min..max)
            assertEquals(60_000, EndOfSpeech().apply { ending = EndOfSpeech.Ending.OPEN }.needMs())
        }
    }

    @Test
    fun `every key is there once and its default is inside its range`() {
        assertEquals(RemoteFlags.ALL.size, RemoteFlags.ALL.map { it.key }.toSet().size)
        for (n in RemoteFlags.ALL.filterIsInstance<RemoteFlags.Number>()) assertTrue(n.key, n.default in n.min..n.max)
    }
}

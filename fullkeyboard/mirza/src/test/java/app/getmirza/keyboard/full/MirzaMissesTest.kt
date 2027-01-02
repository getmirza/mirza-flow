package app.getmirza.keyboard.full

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The misses (owner, 1 Jan 2027; keyboard/WORD_REPORTING.md): the rule of each kind, the shape the server checks
 * (ai-toolkit, apps/dictation/words.py: extra fields and wrong words are refused), and the gates of the word reports
 * on the reporter that sends them. Every "nothing goes" test also shows the same thing going once the reason is gone.
 * (Robolectric only for the JSON reader that checks the shapes.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class MirzaMissesTest {
    private val id = "3f0c2f0e-1111-4222-8333-444455556666"

    // ---- no_offer ----

    private fun typed(word: String, strips: Map<Int, List<String>>, picked: String = word): JSONObject? {
        val probe = MirzaNoOffer()
        probe.start()
        for ((letters, words) in strips) probe.strip(letters, words)
        return probe.finish(picked, word, "fa", 7)?.let(::JSONObject)
    }

    @Test fun `a word the bar never showed is sent with what the bar showed instead`() {
        val miss = typed("کیانی", mapOf(1 to listOf("ک", "که", "کار"), 3 to listOf("کیا", "کیان")))!!
        assertEquals("no_offer", miss.getString("kind"))
        assertEquals("کیانی", miss.getString("word"))
        assertEquals(5, miss.getInt("letters"))
        assertTrue(miss.isNull("offered_at"))
        assertEquals("fa", miss.getString("lang"))
        assertEquals(7, miss.getLong("at"))
        assertEquals("""[{"letters":1,"words":["ک","که","کار"]},{"letters":3,"words":["کیا","کیان"]}]""", miss.getJSONArray("strips").toString())
        assertEquals("only the fields the server takes", setOf("id", "at", "lang", "kind", "word", "letters", "offered_at", "strips"), miss.keys().asSequence().toSet())
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(miss.getString("id")))
    }

    @Test fun `a word offered by the fifth letter is not a miss, one offered after it is`() {
        assertNull(typed("سلامتی", mapOf(2 to listOf("سل", "سلام"), 5 to listOf("سلامت", "سلامتی"))))
        val late = typed("سلامتی", mapOf(2 to listOf("سل", "سلام"), 6 to listOf("سلامتی", "سلامتی‌ها")), picked = "سلامتی‌ها")!!
        assertEquals(6, late.getInt("offered_at"))
        assertEquals("letters: what the keys had typed when the word ended", 6, late.getInt("letters"))
        assertEquals("سلامتی‌ها", late.getString("word"))
    }

    @Test fun `a short word offered at any letter is not a miss`() {
        assertNull(typed("سلام", mapOf(1 to listOf("س", "سلام"))))
        assertNotNull(typed("سلام", mapOf(1 to listOf("س", "سال"))))
    }

    @Test fun `the bar's copy of the whole typed word is not an offer`() {
        val miss = typed("سلام", mapOf(3 to listOf("سلا", "سلاح"), 4 to listOf("سلام", "سلامت")))!!
        assertTrue(miss.isNull("offered_at"))
    }

    @Test fun `nothing is sent when the bar showed nothing before the word was whole, for one letter, or without a start`() {
        assertNull("the bar had no chance", typed("سلام", mapOf(4 to listOf("سلام"))))
        assertNull(typed("و", mapOf(1 to listOf("و"))))
        val probe = MirzaNoOffer()
        probe.strip(1, listOf("س"))
        assertNull("not a word from the keys", probe.finish("سلام", "سلام", "fa", 0))
        probe.start()
        probe.strip(1, listOf("س"))
        probe.cancel()
        assertNull("a swipe or a paste came in between", probe.finish("سلام", "سلام", "fa", 0))
    }

    @Test fun `letters erased take their bar with them`() {
        val probe = MirzaNoOffer()
        probe.start()
        probe.strip(1, listOf("س"))
        probe.strip(2, listOf("سل", "سلام"))
        probe.strip(1, listOf("س")) // a backspace: the second letter's bar is gone
        probe.strip(2, listOf("سا", "سال"))
        val miss = JSONObject(probe.finish("سلام", "سلام", "fa", 0)!!)
        assertTrue("the first try's offer does not count", miss.isNull("offered_at"))
        assertEquals(2, miss.getJSONArray("strips").length())
    }

    @Test fun `a word that is not a word, and the signs on the bar, never go`() {
        assertNull(typed("رمز۱۲۳", mapOf(1 to listOf("ر"))))
        assertNull(typed("a@b", mapOf(1 to listOf("a"))))
        val miss = typed("سلام", mapOf(1 to listOf("س", "۰۹۱۲", "a@b.ir", "دو واژه", "😀", "سال") + List(12) { "سیم" }))!!
        val words = miss.getJSONArray("strips").getJSONObject(0).getJSONArray("words")
        assertEquals("at most ten, words only", 10, words.length())
        assertEquals("س", words.getString(0))
        assertEquals("سال", words.getString(1))
        val long = MirzaNoOffer().apply { start(); for (n in 1..20) strip(n, listOf("ا")) }.finish("ب".repeat(20), "ب".repeat(20), "fa", 0)!!
        assertEquals("at most twelve bars", 12, JSONObject(long).getJSONArray("strips").length())
    }

    // ---- swipe_fix ----

    @Test fun `a long swipe keeps at most 64 points, the first and the last among them, in time order`() {
        val path = MirzaSwipePath()
        path.start(1000)
        for (i in 0..999) path.add(i, 500 - i / 2, 1000L + i * 8)
        val out = path.end(width = 1000, height = 500)!!
        val points = out.size / 3
        assertTrue("points: $points", points in 33..64)
        assertEquals(listOf(0, 1000, 0), out.take(3))
        assertEquals("the last point: x scaled, y scaled, ms", listOf(999, 2, 7992), out.takeLast(3))
        for (i in 1 until points) assertTrue(out[i * 3 + 2] > out[(i - 1) * 3 + 2])
        assertTrue(out.filterIndexed { i, _ -> i % 3 != 2 }.all { it in 0..1000 })
    }

    @Test fun `a short swipe keeps every point and a tap gives no path`() {
        val path = MirzaSwipePath()
        path.start(0)
        path.add(10, 10, 0)
        assertNull(path.end(100, 100))
        path.start(50)
        path.add(10, 10, 50)
        path.add(20, 10, 66)
        path.add(30, 10, 82)
        assertEquals(listOf(100, 100, 0, 200, 100, 16, 300, 100, 32), path.end(100, 100)!!.toList())
        assertNull("no size, no path", MirzaSwipePath().apply { start(0); add(1, 1, 0); add(2, 2, 9) }.end(0, 0))
    }

    @Test fun `a swipe read wrong goes as the word written, the guesses, the word chosen, the way and the keys`() {
        val keys = MirzaMisses.keys(listOf(Triple("س", 50, 20), Triple("ل", 150, 20), Triple("shift", 10, 10)), 200, 40)
        assertEquals("""[["س",250,500],["ل",750,500]]""", keys)
        val miss = JSONObject(MirzaMisses.swipeFix("سال", listOf("سال", "سلام", "سیل"), "سلام", "pick", intArrayOf(0, 0, 0, 500, 500, 120), keys, "fa", 9, id)!!)
        assertEquals(setOf("id", "at", "lang", "kind", "written", "guesses", "chosen", "via", "path", "keys"), miss.keys().asSequence().toSet())
        assertEquals("swipe_fix", miss.getString("kind"))
        assertEquals("[[0,0,0],[500,500,120]]", miss.getJSONArray("path").toString())
        assertEquals("""["سال","سلام","سیل"]""", miss.getJSONArray("guesses").toString())
        assertEquals(id, miss.getString("id"))
        assertNull("the same word again is not a fix", MirzaMisses.swipeFix("سال", emptyList(), "سال", "swipe", intArrayOf(0, 0, 0, 1, 1, 1), keys, "fa", 9))
        assertNull("what replaced it is not one word", MirzaMisses.swipeFix("سال", emptyList(), "۰۹۱۲", "typed", intArrayOf(0, 0, 0, 1, 1, 1), keys, "fa", 9))
        assertNull("one point is not a swipe", MirzaMisses.swipeFix("سال", emptyList(), "سلام", "typed", intArrayOf(0, 0, 0), keys, "fa", 9))
        assertEquals(60, org.json.JSONArray(MirzaMisses.keys(List(80) { Triple("a", it, it) }, 100, 100)).length())
    }

    // ---- voice_fix ----

    private val said = "فردا ساعت ده جلسه داریم لطفا بیاید"

    private fun watch(field: String, dictation: String = said, cursor: Int = field.length) = MirzaVoiceFix().apply {
        dictated(dictation, 1_000)
        toKeys(field, cursor)
    }

    @Test fun `a dictation changed with the keys is the stretch before and after, nothing around it`() {
        val fix = watch("سلام. $said ")
        assertTrue(fix.watching)
        fix.seen("سلام. فردا ساعت ده جلسه داریم لطفا بیایید ", 4_000)
        val took = fix.take()!!
        assertEquals(said, took.before)
        assertEquals("فردا ساعت ده جلسه داریم لطفا بیایید", took.after)
        assertEquals(3_000, took.ms)
        assertNull("taken once", fix.take())
    }

    @Test fun `text written after the dictation is not a change of it and is never taken`() {
        val fix = watch(said)
        fix.seen("$said و این را خودم نوشتم", 2_000)
        assertNull(fix.take())
        val edited = watch(said)
        edited.seen("فردا ساعت نه جلسه داریم لطفا بیاید و این را خودم نوشتم", 2_000)
        assertEquals("فردا ساعت نه جلسه داریم لطفا بیاید", edited.take()!!.after)
    }

    @Test fun `a dictation in the middle of a text is found by what stands after it`() {
        val fix = watch("اول $said آخر", cursor = 4 + said.length)
        fix.seen("اول فردا ساعت ده جلسه نداریم لطفا بیاید آخر", 2_000)
        assertEquals("فردا ساعت ده جلسه نداریم لطفا بیاید", fix.take()!!.after)
    }

    @Test fun `a sent message keeps the last reading and the next message is not read`() {
        val fix = watch(said)
        fix.seen("فردا ساعت نه جلسه داریم لطفا بیاید", 2_000)
        fix.seen("", 3_000) // sent
        assertFalse(fix.watching)
        fix.seen("پیام بعدی که هیچ ربطی ندارد", 9_000)
        val took = fix.take()!!
        assertEquals("فردا ساعت نه جلسه داریم لطفا بیاید", took.after)
        assertEquals(1_000, took.ms)
        val untouched = watch(said)
        untouched.seen("", 2_000)
        untouched.seen("پیام بعدی", 3_000)
        assertNull("sent as dictated: nothing", untouched.take())
    }

    @Test fun `text changed before the dictation ends the watch, a change undone is no change`() {
        val moved = watch("سلام. $said")
        moved.seen("درود. فردا ساعت نه جلسه داریم لطفا بیاید", 2_000)
        assertNull(moved.take())
        val undone = watch(said)
        undone.seen("فردا ساعت نه جلسه داریم لطفا بیاید", 2_000)
        undone.seen(said, 3_000)
        assertNull(undone.take())
    }

    @Test fun `no mark when the field does not hold the dictation before the cursor, or the keyboard itself put text in`() {
        assertFalse(watch("چیز دیگری").watching)
        assertFalse(watch(said, cursor = 3).watching)
        val pasted = watch(said)
        pasted.edited()
        pasted.seen("فردا ساعت نه جلسه داریم لطفا بیاید", 2_000)
        assertNull(pasted.take())
        val none = MirzaVoiceFix().apply { toKeys(said, said.length) }
        assertFalse("no dictation, no mark", none.watching)
    }

    @Test fun `voice gave nothing - what the keys wrote in its place, up to 200 letters, and only while it grows`() {
        val fix = watch("قبلی ", dictation = "")
        fix.seen("قبلی متنی که خود برنامه گذاشت", 1_000) // no key yet: not the person's
        fix.keyed()
        fix.seen("قبلی سلام", 2_000)
        fix.seen("قبلی سلام خوبی", 5_000)
        fix.seen("", 6_000) // sent
        fix.seen("یک پیام دیگر", 8_000)
        val took = fix.take()!!
        assertEquals("", took.before)
        assertEquals("سلام خوبی", took.after)
        assertEquals(4_000, took.ms)
        val silent = watch("", dictation = "")
        assertEquals("nothing typed either: the failure alone", "", silent.take()!!.after)
        val long = watch("", dictation = "")
        long.keyed()
        long.seen("ب".repeat(500), 2_000)
        assertEquals(200, long.take()!!.after.length)
    }

    @Test fun `digits go as a sign, and a text with an e-mail or a link does not go at all`() {
        val miss = JSONObject(MirzaMisses.voiceFix("ساعت ۱۰ و 30 دقیقه", "ساعت ۱۱ و 30 دقیقه بود", 99, "fa", 5, id)!!)
        assertEquals(setOf("id", "at", "lang", "kind", "before", "after", "ms"), miss.keys().asSequence().toSet())
        assertEquals("ساعت ## و ## دقیقه", miss.getString("before"))
        assertEquals("ساعت ## و ## دقیقه بود", miss.getString("after"))
        assertEquals(99, miss.getLong("ms"))
        assertNull("only a digit changed: nothing to see", MirzaMisses.voiceFix("ساعت ۱۰", "ساعت ۱۱", 1, "fa", 5))
        for (secret in listOf("به ali@example.com بفرست", "ببین https://getmirza.ir", "www.getmirza.ir را ببین", "getmirza.ir خوب است")) {
            assertNull(secret, MirzaMisses.voiceFix(secret, "چیز دیگر", 1, "fa", 5))
            assertNull(secret, MirzaMisses.voiceFix("چیز دیگر", secret, 1, "fa", 5))
        }
        assertNull("too long", MirzaMisses.voiceFix("ب".repeat(1001), "ب", 1, "fa", 5))
        assertEquals(3_600_000, JSONObject(MirzaMisses.voiceFix("", "x", Long.MAX_VALUE, "fa", 5)!!).getLong("ms"))
        assertEquals("a quote cannot break the JSON", "او گفت \"نه\"\n", JSONObject(MirzaMisses.voiceFix("او گفت نه", "او گفت \"نه\"\n", 1, "fa", 5)!!).getString("after"))
    }

    @Test fun `the language is one of the four the server takes`() {
        assertEquals(listOf("fa", "en", "ar", "other", "en", "other"), listOf("fa", "en", "ar", "de", "en-US", "").map(MirzaMisses::lang))
    }

    // ---- the reporter: the gates of the word reports ----

    private val sent = mutableListOf<Pair<String, String>>()
    private val tasks = ArrayDeque<Runnable>()
    private var online = true
    private val saved = mutableListOf<Set<String>>()
    private val miss = MirzaMisses.voiceFix("سلام خوبی", "سلام خوبید", 5, "fa", 1, id)!!

    private fun reporter(batch: Int = 1) = WordReporter(
        "https://trial.example.test", { tasks.addLast(it) }, { url, body -> if (online) { sent += url to body; true } else false }, batch,
        saveDeletions = { saved += it }, path = "misses", appVersion = "1.2.16-alpha-misses",
    ).apply {
        consented = true
        reportId = "r-1"
    }

    private fun runBackground() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }

    @Test fun `a miss goes in the background to the misses address with the build's name`() {
        val r = reporter()
        assertTrue(r.reportMiss(miss, FieldKind.TEXT, false))
        assertTrue("nothing on the typing thread", sent.isEmpty())
        runBackground()
        assertEquals(listOf("https://trial.example.test/misses" to """{"report_id":"r-1","app_version":"1.2.16-alpha-misses","events":[$miss]}"""), sent)
    }

    @Test fun `private mode, a field that is not ordinary text and the switch off keep nothing`() {
        val r = reporter()
        assertFalse(r.reportMiss(miss, FieldKind.TEXT, true))
        for (kind in FieldKind.values().filter { it != FieldKind.TEXT }) assertFalse(kind.name, r.reportMiss(miss, kind, false))
        r.consented = false
        assertFalse(r.reportMiss(miss, FieldKind.TEXT, false))
        runBackground()
        assertTrue(sent.isEmpty())
        r.consented = true
        assertTrue(r.reportMiss(miss, FieldKind.TEXT, false))
        runBackground()
        assertEquals(1, sent.size)
    }

    @Test fun `a no after a miss was kept sends nothing, also after a quick off and on`() {
        val r = reporter(batch = 5)
        assertTrue(r.reportMiss(miss, FieldKind.TEXT, false))
        r.consented = false
        r.consented = true
        r.flush()
        runBackground()
        assertTrue(sent.isEmpty())
    }

    @Test fun `a delete request drops the misses that wait and asks the misses' server under the old id`() {
        val r = reporter(batch = 5)
        assertTrue(r.reportMiss(miss, FieldKind.TEXT, false))
        r.requestDeletion("r-1", next = "r-2")
        assertEquals(0, r.pending)
        assertEquals(setOf("r-1"), saved.first())
        runBackground()
        assertEquals(listOf("https://trial.example.test/delete" to """{"report_id":"r-1"}"""), sent)
        assertTrue(r.reportMiss(miss, FieldKind.TEXT, false))
        r.flush()
        runBackground()
        assertTrue("a later miss goes under the new id", sent.last().second.startsWith("""{"report_id":"r-2","""))
    }

    @Test fun `offline, the misses wait and go later`() {
        val r = reporter()
        online = false
        assertTrue(r.reportMiss(miss, FieldKind.TEXT, false))
        runBackground()
        assertEquals(1, r.pending)
        online = true
        r.flush()
        runBackground()
        assertEquals(1, sent.size)
        assertEquals(0, r.pending)
    }

    @Test fun `only shipped words of the bar go with a miss, and what the bar offered is still counted`() {
        val miss = MirzaNoOffer()
        miss.start()
        miss.strip(1, listOf("کیانی", "که"))
        miss.strip(2, listOf("کیان"))
        assertNull("offered in time, even by a word that stays on the phone", miss.finish("کیانی", "کیان", "fa", 1) { false })
        miss.start()
        miss.strip(2, listOf("سلام", "کیانوش"))
        val json = JSONObject(miss.finish("کیمیا", "کیمیا", "fa", 1) { it == "سلام" }!!)
        assertEquals("[{\"letters\":2,\"words\":[\"سلام\"]}]", json.getJSONArray("strips").toString())
    }

    @Test fun `an address field takes no miss`() {
        fun field(hint: String?, type: Int = android.text.InputType.TYPE_CLASS_TEXT) =
            android.view.inputmethod.EditorInfo().apply { hintText = hint; inputType = type }
        assertTrue(MirzaMisses.addressField(field("آدرس تحویل")))
        assertTrue(MirzaMisses.addressField(field("نشانی")))
        assertTrue(MirzaMisses.addressField(field("Home address")))
        assertTrue(MirzaMisses.addressField(field(null, android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS)))
        assertFalse(MirzaMisses.addressField(field("پیام")))
    }

    @Test fun `a failed dictation with nothing typed is not a miss`() {
        assertNull(MirzaMisses.voiceFix("", "", 0, "fa", 1))
    }

    @Test fun `the misses notice is due only with an address, with word reports on, until answered`() {
        assertTrue(MirzaWordReports.missesCardDue(build = true, wordsOn = true, asked = false))
        assertFalse(MirzaWordReports.missesCardDue(build = false, wordsOn = true, asked = false))
        assertFalse(MirzaWordReports.missesCardDue(build = true, wordsOn = false, asked = false))
        assertFalse(MirzaWordReports.missesCardDue(build = true, wordsOn = true, asked = true))
    }
}

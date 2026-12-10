package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The language model's words in the real keyboard's strip ([MirzaNextWordLm]), with a stand-in for the model: they
 * come after a word and space and while a word is typed, on the strip they were asked for only; space writes what it
 * wrote without the model; a private or password field asks nothing.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaNextWordLmServiceTest {
    private val kb = KeyboardHarness()
    private val asked = mutableListOf<Pair<List<String>, String>>()
    /** The worker's waiting jobs: a test runs them when the "model" answers. */
    private val waiting = ArrayDeque<Runnable>()
    private val oldWorker = MirzaNextWordLm.worker

    @After
    fun tearDown() {
        MirzaNextWordLm.words = null
        MirzaNextWordLm.personal = null
        MirzaNextWordLm.worker = oldWorker
        kb.stop()
    }

    private fun start(model: (List<String>, String) -> List<String>) {
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        MirzaNextWordLm.words = MirzaNextWordLm.Words { context, prefix -> asked += context to prefix; model(context, prefix) }
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.reopen()
    }

    private fun answer() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        kb.idle()
    }

    // Hamidi, 2 Dec: "sometimes a word appears on the keyboard, what is it?". The first time the model's word shows on
    // this phone, a small bubble above the strip says what it is, for 3 s, once (coordinator, 2 Dec: it never replaces
    // the suggestions; they stay visible and tappable under it; a tap anywhere closes it).
    @Test
    fun `the first next-word suggestion on the phone is explained once, in a bubble above the strip`() {
        MirzaNextWordHint.resetForTests(androidx.test.core.app.ApplicationProvider.getApplicationContext())
        start { _, _ -> listOf("خوبی", "دوست", "عزیزم") }
        kb.attachWindow() // a bubble needs the keyboard's window on the screen, as on a phone
        kb.type("سلام")
        kb.space()
        answer()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        fun bubble() = org.robolectric.Shadows.shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()).latestPopupWindow?.takeIf { it.isShowing }
        val shown = bubble()
        assertTrue("a bubble is showing", shown != null)
        assertTrue(kb.views(shown!!.contentView).filterIsInstance<android.widget.TextView>().any { it.text.toString() == MirzaNextWordHint.TEXT })
        assertFalse("never a touch trap", shown.isFocusable)
        assertTrue("a tap outside closes it", shown.isOutsideTouchable)
        assertEquals("the suggestions stay", listOf("خوبی", "دوست", "عزیزم"), kb.service.strip())
        fun bar() = kb.views(kb.topBar.view).filterIsInstance<android.widget.TextView>().filter { it.visibility == android.view.View.VISIBLE }.map { it.text.toString() }
        assertFalse("not on the bar in the suggestions' place", bar().contains(MirzaNextWordHint.TEXT))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(MirzaNextWordHint.SHOW_MS + 500))
        assertFalse("gone after 3 s", shown.isShowing)
        kb.type("من")
        kb.space()
        answer()
        assertTrue("once", bubble() == null)
    }

    // Field data (9 Dec 2026): picks_from_model was always 0 (picks_total about 450, shown_from_model about 43,000). A
    // word that only the model gave, picked from the strip, is one pick from the model.
    @Test
    fun `a picked word that only the model gave counts as a pick from the model`() {
        MirzaTypingDaily.resetForTests()
        try {
            start { _, _ -> listOf("زمردین", "دوست") }
            kb.type("سلام")
            kb.space()
            answer()
            assertTrue("the model's word is on the strip: ${kb.service.strip()}", "زمردین" in kb.service.strip())
            kb.pick("زمردین")
            val counts = MirzaTypingDaily.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()).props()
            assertEquals(counts.toString(), 1L, counts["picks_total"])
            assertEquals(counts.toString(), 1L, counts["picks_from_model"])
            assertEquals(counts.toString(), 0L, counts["picks_from_tables"])
        } finally {
            MirzaTypingDaily.resetForTests()
        }
    }

    @Test
    fun `after a word and space the model's words take the first places`() {
        start { _, _ -> listOf("خوبی", "دوست", "عزیزم") }
        kb.type("سلام")
        kb.space()
        val before = kb.service.strip()
        answer()
        assertEquals(listOf("سلام") to "", asked.last())
        assertEquals("the strip before the answer was the tables' ($before)", listOf("خوبی", "دوست", "عزیزم"), kb.service.strip())
    }

    @Test
    fun `while a word is typed the typed word stays first and space writes what it wrote without the model`() {
        start { _, prefix -> listOf("خوبی", "خواب").filter { it.startsWith(prefix) } }
        kb.type("سلام")
        kb.space()
        answer()
        kb.type("خو")
        answer()
        assertEquals(listOf("سلام") to "خو", asked.last())
        val strip = kb.service.strip()
        assertEquals("خو", strip.first())
        assertTrue("the model's word is offered: $strip", "خوبی" in strip)
        kb.space()
        answer()
        val withModel = kb.field.value

        MirzaNextWordLm.words = null
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.reopen()
        kb.type("سلام"); kb.space(); kb.type("خو"); kb.space()
        assertEquals(kb.field.value, withModel)
    }

    @Test
    fun `an answer for an older strip is dropped and only the last strip is asked`() {
        start { _, prefix -> listOf(prefix + "ب") }
        kb.type("سلام")
        kb.space()
        answer()
        asked.clear()
        kb.type("خ")
        val late = waiting.toList()
        waiting.clear()
        kb.type("و")
        late.forEach { it.run() } // the first letter's question, after the second letter
        kb.idle()
        assertTrue("an old question does not reach the model: $asked", asked.isEmpty())
        assertTrue("nothing of it is shown: ${kb.service.strip()}", "خب" !in kb.service.strip())
        answer()
        assertEquals(listOf(listOf("سلام") to "خو"), asked)
        assertTrue("the last strip gets its answer: ${kb.service.strip()}", "خوب" in kb.service.strip())
    }

    @Test
    fun `an answer asked before the model was switched off is not shown`() {
        start { _, _ -> listOf("خوبی") }
        kb.type("سلام")
        kb.space()
        MirzaNextWordLm.unload() // the switch-off comes while the question waits on the worker
        val askedBefore = asked.size
        answer()
        assertEquals("the switched-off model is not asked", askedBefore, asked.size)
        assertTrue("nothing of it is shown: ${kb.service.strip()}", "خوبی" !in kb.service.strip())
    }

    @Test
    fun `a private field and a password field ask the model nothing`() {
        start { _, _ -> listOf("خوبی") }
        kb.service.privateMode(true)
        kb.type("سلام"); kb.space(); kb.type("خ")
        answer()
        kb.service.privateMode(false)
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        kb.type("سلام"); kb.space(); kb.type("خ")
        answer()
        assertTrue("asked: $asked", asked.isEmpty())
        assertTrue("shown: ${kb.service.strip()}", "خوبی" !in kb.service.strip())
    }

    /** A model stand-in with whole-word log-probabilities, wrapped as the loader wraps the real one (with the personal layer). */
    private fun startPersonal(): MirzaPersonalLm {
        val model = listOf("خوبی" to Math.log(0.3), "دوست" to Math.log(0.2), "عزیزم" to Math.log(0.1), "جان" to Math.log(0.05))
        val engine = object : MirzaNextWordLm.Engine {
            override fun benchmark() = LongArray(0)
            override fun predict(context: List<String>, prefix: String) = search(context, prefix).take(3).map { it.first }
            override fun search(context: List<String>, prefix: String): List<Pair<String, Double>> {
                asked += context to prefix
                return model.filter { it.first.startsWith(prefix) }
            }
            override fun close() {}
        }
        val layer = MirzaPersonalLm()
        MirzaNextWordLm.personal = layer
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        MirzaNextWordLm.words = MirzaNextWordLm.wrap(engine)
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.reopen()
        return layer
    }

    // Card 133dcxZR (ن۳۳): the words this person writes after a word come onto the strip, and a pick of one is counted.
    @Test
    fun `the personal layer learns the words written after a word and brings them onto the strip`() {
        MirzaTypingDaily.resetForTests()
        try {
            val layer = startPersonal()
            repeat(6) {
                kb.type("سلام"); kb.space(); answer()
                kb.type("قندعسلم"); kb.space(); answer()
            }
            assertTrue("learned: ${layer.words}", layer.words >= 6)
            kb.type("سلام"); kb.space(); answer()
            assertTrue("the person's word is on the strip: ${kb.service.strip()}", "قندعسلم" in kb.service.strip())
            kb.pick("قندعسلم")
            val counts = MirzaTypingDaily.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()).props()
            assertEquals(counts.toString(), 1L, counts["picks_from_personal"])
        } finally {
            MirzaTypingDaily.resetForTests()
        }
    }

    @Test
    fun `the personal layer learns nothing in private mode or a password field`() {
        val layer = startPersonal()
        kb.service.privateMode(true)
        repeat(3) { kb.type("سلام"); kb.space(); answer(); kb.type("قندعسلم"); kb.space(); answer() }
        kb.service.privateMode(false)
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        repeat(3) { kb.type("سلام"); kb.space(); answer(); kb.type("قندعسلم"); kb.space(); answer() }
        assertEquals(0, layer.words)
        assertTrue("asked: $asked", asked.isEmpty())
    }

    // «پاک کردن یادگیری» (card 133dcxZR): the settings row erases the layer, in memory and on the phone.
    @Test
    fun `clearing learning in the settings erases the personal layer`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val layer = startPersonal()
        repeat(3) { kb.type("سلام"); kb.space(); answer(); kb.type("قندعسلم"); kb.space(); answer() }
        assertTrue(layer.words > 0)
        repeat(MirzaNextWordLm.SAVE_WORDS) { layer.learn(listOf("کتاب"), "دفتر", null) }
        MirzaNextWordLm.savePersonal(context)
        answer()
        assertTrue("kept on the phone", MirzaNextWordLm.personalFile(context).isFile)
        val page = MirzaKeysSettings.sections(org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get())[2].view!!
        kb.views(page).first { it.contentDescription == app.getmirza.qalam.tr("پاک کردن یادگیری", "Clear learning") }.performClick()
        answer()
        assertEquals(0, layer.words)
        assertFalse("gone from the phone", MirzaNextWordLm.personalFile(context).isFile)
    }

    // Review of 38796346, finding 1: text typed in private is never learned, also after private mode goes off in the
    // same field (the words before are cut there, as privacyBoundary() cuts the engine's).
    @Test
    fun `the personal layer learns nothing after a private stretch in the same field`() {
        val layer = startPersonal()
        kb.service.privateMode(true)
        kb.type("دال"); kb.space(); kb.type("عین"); kb.space(); answer()
        kb.service.privateMode(false)
        kb.type("خوب"); kb.space(); answer()
        kb.type("سلام"); kb.space(); answer()
        assertEquals(0, layer.words)
        assertTrue("the private words are not asked about: $asked", asked.none { (c, _) -> "دال" in c || "عین" in c })
    }

    // Review of 38796346, finding 5: moving the cursor over text already in the field teaches nothing.
    @Test
    fun `moving the cursor across existing text teaches the personal layer nothing`() {
        val layer = startPersonal()
        kb.service.ownEdit("علی رضا حسن ")
        kb.idle()
        for (end in listOf(4, 8, 12)) {
            kb.field.setSelection(end, end)
            kb.idle(); answer()
            kb.type("ب"); answer()
            kb.backspace(); answer()
        }
        assertEquals(0, layer.words)
    }

    // Review of 38796346, finding 4: load and clear run on the model's one thread, so either order ends cleared.
    @Test
    fun `clearing while the layer loads leaves it cleared, in either order`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        fun stored() = MirzaPersonalLm().apply { repeat(3) { learn(listOf("سلام"), "خوبی", null) } }.encode()
        for (clearFirst in listOf(false, true)) {
            MirzaNextWordLm.personal = null
            MirzaNextWordLm.personalFile(context).apply { parentFile?.mkdirs(); writeText(stored()) }
            java.io.File(MirzaNextWordLm.personalFile(context).path + ".tmp").writeText("half")
            if (clearFirst) MirzaNextWordLm.clearPersonal(context)
            MirzaNextWordLm.loadPersonal(context)
            if (!clearFirst) MirzaNextWordLm.clearPersonal(context)
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
            assertEquals("clear first: $clearFirst", 0, MirzaNextWordLm.personal?.words ?: 0)
            assertFalse(MirzaNextWordLm.personalFile(context).exists())
            assertFalse(java.io.File(MirzaNextWordLm.personalFile(context).path + ".tmp").exists())
        }
    }

    // Review of 38796346, finding 7; re-review F6: kept out of backups. The only older file is the branch's version 1
    // in filesDir (never released, not this format): it is deleted, not read.
    @Test
    fun `the layer is kept outside backups and the old version 1 file is deleted`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        MirzaNextWordLm.personal = null
        assertTrue(MirzaNextWordLm.personalFile(context).path.startsWith(context.noBackupFilesDir.path))
        val old = java.io.File(context.filesDir, "mirza_personal_lm.txt")
        MirzaNextWordLm.personalFile(context).delete()
        old.writeText("mirza-personal-lm 1\nt\t2\na\t0.2,0.2,0.2,0.2,0.2\n2\t\tخوبی\tخوبی\t2.0\t2\n")
        MirzaNextWordLm.loadPersonal(context)
        assertEquals(0, MirzaNextWordLm.personal?.words)
        assertFalse("deleted", old.exists())
        assertFalse(MirzaNextWordLm.personalFile(context).exists())
    }

    // Re-review F1, focused review finding 1: a read that threw is kept and read again at a later close; a store with
    // an unknown first line is put aside once as «.bad», and a new one starts.
    @Test
    fun `a store whose read threw is kept and read again at a later close`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        val file = MirzaNextWordLm.personalFile(context).apply { parentFile?.mkdirs() }
        val oldRead = MirzaNextWordLm.readPersonal
        val oldClock = MirzaNextWordLm.clock
        var now = 5_000_000L
        MirzaNextWordLm.clock = { now }
        try {
            val text = MirzaPersonalLm().apply { repeat(3) { learn(listOf("سلام"), "خوبی", null) } }.encode()
            file.writeText(text)
            MirzaNextWordLm.personal = null
            MirzaNextWordLm.readPersonal = { throw OutOfMemoryError("test") }
            MirzaNextWordLm.loadPersonal(context)
            repeat(200) { MirzaNextWordLm.personal!!.learn(listOf("کتاب"), "دفتر$it", null) }
            now += MirzaNextWordLm.SAVE_GAP_MS
            MirzaNextWordLm.savePersonal(context)
            assertEquals("kept while it cannot be read", text, file.readText())
            MirzaNextWordLm.readPersonal = oldRead
            MirzaNextWordLm.savePersonal(context)
            assertEquals("read again at the next close", 3, MirzaNextWordLm.personal!!.words)
            assertEquals(text, file.readText())
        } finally {
            MirzaNextWordLm.readPersonal = oldRead
            MirzaNextWordLm.clock = oldClock
        }
    }

    @Test
    fun `a store with an unknown first line is put aside once and a new one starts`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        val file = MirzaNextWordLm.personalFile(context).apply { parentFile?.mkdirs() }
        val bad = java.io.File(file.path + ".bad")
        bad.delete()
        file.writeText("mirza-personal-lm 9\nt\t3\n")
        MirzaNextWordLm.personal = null
        MirzaNextWordLm.loadPersonal(context)
        assertEquals("mirza-personal-lm 9\nt\t3\n", bad.readText())
        assertFalse(file.exists())
        val layer = MirzaNextWordLm.personal!!
        repeat(MirzaNextWordLm.SAVE_WORDS) { layer.learn(listOf("کتاب"), "دفتر", null) }
        MirzaNextWordLm.savePersonal(context)
        assertEquals(MirzaNextWordLm.SAVE_WORDS, MirzaPersonalLm.decode(file.readText())!!.words)
    }

    // Focused review: the cap holds while the store is not written (the prune comes first).
    @Test
    fun `the layer is pruned at a close even when its store is not written`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        val file = MirzaNextWordLm.personalFile(context).apply { parentFile?.mkdirs() }
        val oldRead = MirzaNextWordLm.readPersonal
        try {
            file.writeText(MirzaPersonalLm().apply { learn(emptyList(), "من", null) }.encode())
            MirzaNextWordLm.personal = null
            MirzaNextWordLm.readPersonal = { throw java.io.IOException("test") }
            MirzaNextWordLm.loadPersonal(context)
            MirzaNextWordLm.readPersonal = { throw java.io.IOException("test") } // still unreadable at the close
            val layer = MirzaNextWordLm.personal!!
            for (i in 0 until MirzaPersonalLm.MAX_ENTRIES + 10) layer.learn(emptyList(), "w$i", null)
            MirzaNextWordLm.savePersonal(context)
            assertTrue("entries ${layer.entries}", layer.entries <= 3 * MirzaPersonalLm.MAX_ENTRIES)
            assertTrue(layer.prob(emptyList()).first.size <= MirzaPersonalLm.MAX_ENTRIES)
        } finally {
            MirzaNextWordLm.readPersonal = oldRead
        }
    }

    // Focused review finding 2: a clear removes the files before the person sees «پاک شد», whatever waits on the
    // model's thread; the layer in memory is cleared there, after it.
    @Test
    fun `a clear removes the files at once, before the model's thread runs`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        val file = MirzaNextWordLm.personalFile(context).apply { parentFile?.mkdirs(); writeText("mirza-personal-lm 2\n") }
        val tmp = java.io.File(file.path + ".tmp").apply { writeText("half") }
        val old = java.io.File(context.filesDir, "mirza_personal_lm.txt").apply { writeText("old") }
        val layer = MirzaPersonalLm().apply { repeat(3) { learn(listOf("سلام"), "خوبی", null) } }
        MirzaNextWordLm.personal = layer
        MirzaNextWordLm.clearPersonal(context)
        assertFalse(file.exists()); assertFalse(tmp.exists()); assertFalse(old.exists())
        assertEquals("in memory: on the model's thread", 3, layer.words)
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        assertEquals(0, layer.words)
        assertFalse("a save that waited before the clear wrote nothing back", file.exists())
    }

    // Focused review finding 3: a file that cannot be deleted is written over with an empty store.
    @Test
    fun `a store that cannot be deleted is written over with an empty one`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        val file = MirzaNextWordLm.personalFile(context).apply { parentFile?.mkdirs() }
        file.writeText(MirzaPersonalLm().apply { repeat(3) { learn(listOf("سلام"), "خوبی", null) } }.encode())
        val dir = file.parentFile!!
        dir.setWritable(false)
        try {
            org.junit.Assume.assumeFalse("the folder is still writable (root?)", dir.canWrite())
            MirzaNextWordLm.personal = MirzaPersonalLm()
            MirzaNextWordLm.clearPersonal(context)
            assertTrue(file.exists())
            assertEquals(0, MirzaPersonalLm.decode(file.readText())!!.words)
        } finally {
            dir.setWritable(true)
        }
    }

    // Focused review nit: nothing learned, nothing written.
    @Test
    fun `no store is written when nothing has been learned`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        val oldClock = MirzaNextWordLm.clock
        var now = 7_000_000L
        MirzaNextWordLm.clock = { now }
        try {
            val file = MirzaNextWordLm.personalFile(context)
            file.delete()
            MirzaNextWordLm.personal = null
            MirzaNextWordLm.loadPersonal(context)
            now += 2 * MirzaNextWordLm.SAVE_GAP_MS
            MirzaNextWordLm.savePersonal(context)
            assertFalse(file.exists())
        } finally {
            MirzaNextWordLm.clock = oldClock
        }
    }

    // Re-review F3: the store is written after enough new words or a long gap, not at every close; a clear goes at once.
    @Test
    fun `the store is written after enough new words or a long gap, and a clear at once`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        MirzaNextWordLm.worker = java.util.concurrent.Executor { it.run() }
        val oldClock = MirzaNextWordLm.clock
        var now = 1_000_000L
        MirzaNextWordLm.clock = { now }
        try {
            val file = MirzaNextWordLm.personalFile(context)
            file.delete()
            MirzaNextWordLm.personal = null
            MirzaNextWordLm.loadPersonal(context)
            val layer = MirzaNextWordLm.personal!!
            repeat(3) { layer.learn(listOf("سلام"), "خوبی", null) }
            MirzaNextWordLm.savePersonal(context)
            assertFalse("3 words and no gap: not yet", file.exists())
            repeat(MirzaNextWordLm.SAVE_WORDS) { layer.learn(listOf("سلام"), "خوبی", null) }
            MirzaNextWordLm.savePersonal(context)
            assertTrue("enough new words", file.isFile)
            layer.learn(listOf("سلام"), "جان", null)
            file.setLastModified(0)
            MirzaNextWordLm.savePersonal(context)
            assertEquals("one more word, no gap: not written", 0L, file.lastModified())
            now += MirzaNextWordLm.SAVE_GAP_MS
            MirzaNextWordLm.savePersonal(context)
            assertTrue("after a long gap", MirzaPersonalLm.decode(file.readText())!!.prob(listOf("سلام")).first.containsKey("جان"))
            MirzaNextWordLm.clearPersonal(context)
            assertFalse("a clear goes to the phone at once", file.exists())
        } finally {
            MirzaNextWordLm.clock = oldClock
        }
    }

    // Re-review F4: a word with punctuation right after it («…می‌روم.») is still learned.
    @Test
    fun `a word followed directly by punctuation is learned`() {
        val layer = startPersonal()
        kb.type("من"); kb.space(); answer()
        kb.type("میروم"); kb.press('.'.code); kb.space(); answer()
        kb.type("ب"); answer()
        assertTrue("learned: ${layer.prob(listOf("من")).first}", layer.prob(listOf("من")).first.containsKey("میروم"))
    }

    /** The words [layer] learned right after the one word [after] (its one-word-context lines, keys without the half-space). */
    private fun learnedAfter(layer: MirzaPersonalLm, after: String) =
        layer.encode().lines().map { it.split('\t') }.filter { it.size > 2 && it[0] == "1" && it[1] == after }.map { it[2] }.toSet()

    // Emulator check of 364d670a (10 Dec 2026): at about 0.35 s a key only half the words were learned. The worker
    // reads the field late, after the next keys; every word must be learned whatever the speed (here: no idle at all).
    @Test
    fun `fast typing with no idle time teaches every word`() {
        val layer = startPersonal()
        val words = listOf("من", "هر", "روز", "صبح", "سیب", "بنفش", "میخرم", "و", "با", "دوستم", "نان", "تازه", "میخورم")
        for (word in words) { word.forEach { kb.press(it.code, waitForApp = false) }; kb.press(KeyCodes.SPACE, waitForApp = false) }
        answer()
        for ((before, word) in words.zipWithNext()) assertTrue("«$word» after «$before»: ${learnedAfter(layer, before)}", word in learnedAfter(layer, before))
    }

    // Emulator check of 364d670a: «می‌خرم» typed with the half-space key was stored as «می». The half-space stays inside
    // the word, as in the model's words.
    @Test
    fun `a word typed with the half-space key is learned whole`() {
        val layer = startPersonal()
        kb.type("سیب"); kb.space(); answer()
        kb.type("می"); kb.press(0x200C); kb.type("خرم"); kb.space(); answer()
        kb.type("و"); kb.space(); answer()
        assertEquals(setOf("میخرم"), learnedAfter(layer, "سیب"))
        assertEquals(setOf("و"), learnedAfter(layer, "میخرم"))
        assertTrue("written with its half-space", "\tمی\u200cخرم\t" in layer.encode())
    }

    // Emulator check of 364d670a: «می‌روم.» was learned in no app; the F4 test typed «میروم» without the half-space.
    @Test
    fun `a half-space word at a sentence end is learned`() {
        val layer = startPersonal()
        kb.type("بازار"); kb.space(); answer()
        kb.type("می"); kb.press(0x200C); kb.type("روم"); kb.press('.'.code); kb.space(); answer()
        kb.type("ب"); answer()
        assertEquals(setOf("میروم"), learnedAfter(layer, "بازار"))
    }

    // Review of 38796346, finding 8: an answer that came after its deadline is late, even when it came.
    @Test
    fun `a completion answer that comes after its deadline counts as late`() {
        MirzaTypingDaily.resetForTests()
        try {
            MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
            MirzaNextWordLm.words = object : MirzaNextWordLm.Words {
                override fun words(context: List<String>, prefix: String) = listOf("سفر").filter { it.startsWith(prefix) }
                override fun score(context: List<String>, words: List<String>, deadline: Long): DoubleArray {
                    while (System.nanoTime() < deadline + 1_000_000) Thread.yield()
                    return DoubleArray(words.size) { -1.0 }
                }
            }
            kb.start()
            runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
            kb.reopen()
            kb.type("من"); kb.space(); answer()
            kb.type("س"); answer() // the tables' «سال», «سیم», «سلام» are ranked by the model
            val counts = MirzaTypingDaily.get(androidx.test.core.app.ApplicationProvider.getApplicationContext()).props()
            assertTrue(counts.toString(), (counts["completion_lm_asked"] as Long) > 0)
            assertEquals(counts.toString(), counts["completion_lm_asked"], counts["completion_lm_late"])
        } finally {
            MirzaTypingDaily.resetForTests()
        }
    }

    @Test
    fun `English keys ask the model nothing`() {
        start { _, _ -> listOf("خوبی") }
        kb.press(com.anysoftkeyboard.api.KeyCodes.MODE_ALPHABET)
        kb.type("hello"); kb.space(); kb.type("w")
        answer()
        assertTrue("asked: $asked", asked.isEmpty())
    }
}

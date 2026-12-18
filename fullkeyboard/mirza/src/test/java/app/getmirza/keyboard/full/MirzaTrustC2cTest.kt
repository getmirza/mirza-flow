package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.MicRecorder
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.RecentDictations
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.mirza.MirzaSpeed
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * C2 review 2 (keyboard/reviews/C2_REVIEW_2.md; WP C2c) on the real keyboard service: the privacy of a dictation is
 * the privacy of the moment its recording began, a field's private mode holds from the start of its input session, a
 * plain text field named as a password, an e-mail or a code keeps nothing at any sink, and the settings read after the
 * first unlock are the person's own. Dictations here are real: the real voice panel and controller, a file as the
 * microphone, and a closed local port as the server, so nothing leaves the test.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTrustC2cTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val clipboardManager get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    /** Bodies the word reporter sent. */
    private val sent = mutableListOf<String>()
    private val tasks = ArrayDeque<Runnable>()

    @Before
    fun setUp() {
        MirzaWordReports.reporter = WordReporter("https://words.example.test", { tasks.addLast(it) }, { _, body -> sent += body; true }, batch = 1).apply {
            consented = true
            reportId = "test"
        }
        kb.start(mapOf("تهارن" to "تهران", "سلم" to "سلام"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
    }

    @After
    fun tearDown() {
        // A dictation a test left running ends here: its microphone thread must not live into the next test.
        kb.service.onFinishInputView(true)
        kb.waitFor("the microphone stopped") { !micRuns() }
        MicRecorder.testInput = null
        kb.stop()
        MirzaWordReports.reporter = null
        Monitoring.usage = null
        Monitoring.usageAllowed = { true }
        MirzaPrivacy.setUsage(context, true)
        MirzaUpdates.keyboardPrivate = false
    }

    private fun words(): List<String> {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        return sent.toList()
    }

    private fun open(info: EditorInfo.() -> Unit) {
        kb.im.restartInput(field, kb.textField().apply(info))
        kb.idle()
    }

    // ---- Finding 1: an interrupted private or sensitive-field dictation leaves no audio for a later send ----

    /** Audio kept on the phone for the later send to the server ([app.getmirza.qalam.DictationRecovery] reads this folder only). */
    private fun keptAudio() = File(context.filesDir, "dictation-spool").listFiles().orEmpty().filter { it.length() > 0 }

    private fun micRuns() = Thread.getAllStackTraces().keys.any { it.name == "mirza-mic-test" && it.isAlive }

    /** Signed in, the microphone allowed, a file as the microphone, and a server address nothing listens on. */
    private fun readyToDictate() {
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.apiBase = "http://127.0.0.1:9"
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        MicRecorder.testInput = File(context.cacheDir, "speech.pcm").apply { writeBytes(ByteArray(64_000) { 1 }) }
    }

    /** Taps the microphone and waits until the recording runs and has given the controller some frames. */
    private fun startDictation() {
        kb.service.voicePanel.startListening()
        kb.waitFor("the microphone runs") { micRuns() }
        Thread.sleep(450) // four frames at the microphone's pace
        kb.idle()
    }

    private fun closeKeyboard() {
        kb.service.onFinishInputView(true)
        kb.waitFor("the microphone stopped") { !micRuns() }
    }

    @Test
    fun `C2c-1 a dictation interrupted in private mode or in a sensitive field leaves no audio for a later send`() {
        readyToDictate()
        // An ordinary field first: an interrupted dictation keeps its audio. This is the file the later send would use.
        kb.service.voicePanel.startListening()
        kb.waitFor("an ordinary dictation writes its audio to the disk", timeoutMs = 60_000) { keptAudio().isNotEmpty() }
        closeKeyboard()
        assertEquals("kept for the later send", 1, keptAudio().size)
        keptAudio().forEach { it.delete() }

        kb.service.onStartInputView(kb.textField(), false)
        kb.service.privateMode(true)
        startDictation()
        assertEquals("private mode: nothing on the disk while it records", emptyList<File>(), keptAudio())
        closeKeyboard()
        assertEquals("private mode: nothing left after the interruption", emptyList<File>(), keptAudio())
        kb.service.privateMode(false)

        for (hint in listOf("Password", "کد تأیید", "Email address", "شماره شبا")) {
            val info = kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = hint }
            kb.service.onStartInput(info, false)
            kb.service.onStartInputView(info, false)
            startDictation()
            closeKeyboard()
            assertEquals("$hint: nothing left", emptyList<File>(), keptAudio())
        }
    }

    @Test
    fun `C2c-1 private mode switched on while a dictation records removes the audio it kept`() {
        readyToDictate()
        // A server that takes the call and never answers: a refused one ends the dictation by itself, and on a slow
        // machine that happened before private mode was switched on (an ended dictation rightly keeps its audio).
        val silent = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
        app.getmirza.qalam.Prefs(context).apiBase = "http://127.0.0.1:${silent.localPort}"
        MicRecorder.testInput!!.writeBytes(ByteArray(960_000) { 1 })
        kb.service.voicePanel.startListening()
        kb.waitFor("an ordinary dictation writes its audio to the disk") { keptAudio().isNotEmpty() }
        kb.service.privateMode(true)
        // Waits for the state instead of sleeping a fixed time: on a slow two-core runner a fixed sleep let this test
        // fail now and then (Blacksmith runs of 6 and 7 Dec); on a fast machine the waits end at once.
        kb.waitFor("private mode removes the audio it kept") { keptAudio().isEmpty() }
        kb.waitFor("the microphone goes on") { micRuns() }
        kb.service.privateMode(false) // the dictation stays protected
        Thread.sleep(300) // a negative check: nothing may appear, so a slow machine only checks less
        assertEquals(emptyList<File>(), keptAudio())
        closeKeyboard()
        assertEquals(emptyList<File>(), keptAudio())
    }

    // ---- Finding 7: Recent Dictations and the timing record follow the dictation, not the moment its text arrives ----

    @Test
    fun `C2c-7 a dictation recorded in private mode is not listed or timed when its text comes after private mode ended`() {
        readyToDictate()
        MirzaPrivacy.setUsage(context, true)
        MirzaPrivacy.installUsageGate()
        val voice = kb.service.voicePanel
        kb.service.privateMode(true)
        startDictation()
        kb.service.privateMode(false)
        voice.insertDictation("دیکتهٔ خصوصی") // what the controller calls when the text arrives
        assertEquals(emptyList<String>(), RecentDictations.list(context))
        assertFalse("no timing record for it", voice.usageAllowed())
        closeKeyboard()

        // The next dictation starts in an ordinary field: it is listed and timed again.
        kb.service.onStartInputView(kb.textField(), false)
        startDictation()
        voice.insertDictation("دیکتهٔ عادی")
        assertEquals(listOf("دیکتهٔ عادی"), RecentDictations.list(context))
        assertTrue(voice.usageAllowed())
    }

    /** The speed meter's summary is a usage event: what was measured in private mode is in no later summary. */
    @Test
    fun `C2c-7 nothing typed in private mode is in the speed summary`() {
        fun measure() {
            MirzaSpeed.touched(android.os.SystemClock.uptimeMillis())
            MirzaSpeed.charWritten()
            MirzaSpeed.frameDrawn()
            MirzaSpeed.add(MirzaSpeed.SUGGESTIONS, 3)
            MirzaSpeed.frame(40.0)
        }
        var counts = listOf<Long>()
        val before = MirzaSpeed.sink
        MirzaSpeed.sink = MirzaSpeed.Sink { _, stats -> counts = stats.map { it[0] } }
        try {
            MirzaSpeed.reset()
            kb.service.privateMode(true)
            repeat(5) { measure() }
            kb.service.privateMode(false)
            MirzaSpeed.report()
            assertEquals("measured in private mode: $counts", 0L, counts.sum())
            assertEquals(listOf(0L, 0L), MirzaSpeed.frameCounts().toList())
            measure()
            MirzaSpeed.report()
            assertTrue("measured in the open: $counts", counts.sum() >= 3)
        } finally {
            MirzaSpeed.sink = before
            MirzaSpeed.reset()
        }
    }

    // ---- Finding 2: the field's private mode holds from the start of the input session ----

    @Test
    fun `C2c-2 an incognito tab and a field named Password are private from the start of the input session, keys hidden`() {
        kb.service.onFinishInputView(true)
        kb.service.onStartInput(kb.textField().apply { imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }, false)
        assertTrue("an incognito tab", kb.service.isPrivateNow())
        assertTrue("usage events are off too", MirzaUpdates.keyboardPrivate)
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "از زبانهٔ ناشناس"))
        kb.idle()
        kb.service.onStartInput(kb.textField().apply { hintText = "Password" }, false)
        assertTrue("a plain text field named Password", kb.service.isPrivateNow())
        kb.service.onStartInput(kb.textField(), false)
        assertFalse("an ordinary field again", kb.service.isPrivateNow())
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "یادداشت عادی"))
        kb.idle()
        kb.waitFor("an ordinary field's copy is kept") { MirzaClipStore.get(context).visible().any { it.text == "یادداشت عادی" } }
        assertTrue(MirzaClipStore.get(context).visible().none { it.text == "از زبانهٔ ناشناس" })
    }

    // ---- Finding 3: a plain text field named as a password, an e-mail or a code, at each sink ----

    private val namedFields = listOf("Email address", "Password", "Verification PIN", "رمز", "ایمیل", "کد تأیید")

    @Test
    fun `C2c-3 a plain text field named as a password, an e-mail or a code learns nothing, predicts nothing and sends no word`() {
        for (hint in namedFields) {
            open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = hint }
            if (!kb.service.keysShown()) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
            kb.type("تهارن")
            kb.space()
            kb.type("میرزاگرامی")
            kb.service.pickSuggestionManually(0, "میرزاگرامی")
            kb.idle()
            kb.type("میرزاگرامی")
            kb.space()
            kb.backspace()
            kb.idle()
            assertFalse("$hint: learned", kb.service.knows("میرزاگرامی"))
            assertEquals("$hint: words sent", emptyList<String>(), words())
        }
        // The same steps in an ordinary field do learn and report, so the checks above are not empty.
        open { }
        kb.type("تهارن")
        kb.space()
        assertEquals(1, words().size)
    }

    @Test
    fun `C2c-3 such a field offers no «مرتب کن», keeps no copy, no Recent Dictation, and sends no usage event of voice or clipboard`() {
        MirzaPrivacy.setUsage(context, true)
        MirzaPrivacy.installUsageGate()
        val voice = kb.service.voicePanel
        for (hint in namedFields) {
            open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = hint }
            val ai = kb.views(kb.topBar.view).firstOrNull { kb.name(it) == tr("هوش مصنوعی میرزا", "Mirza AI") }
            assertTrue("$hint: the «میرزا» row is offered", ai == null || ai.visibility != View.VISIBLE)
            clipboardManager.setPrimaryClip(ClipData.newPlainText("", "کپی در $hint"))
            kb.idle()
            voice.insertDictation("دیکته در $hint")
            assertFalse("$hint: voice usage events", voice.usageAllowed())
            assertTrue("$hint: the voice panel keeps nothing", voice.keepsNothing())
        }
        open { }
        clipboardManager.setPrimaryClip(ClipData.newPlainText("", "کپی عادی"))
        kb.idle()
        kb.waitFor("an ordinary field's copy is kept") { MirzaClipStore.get(context).visible().any { it.text == "کپی عادی" } }
        val kept = MirzaClipStore.get(context).visible().map { it.text }
        assertEquals("only the ordinary copy is kept", listOf("کپی عادی"), kept)
        assertEquals("no dictation into those fields is listed", emptyList<String>(), RecentDictations.list(context).filter { it.startsWith("دیکته در") })
        assertTrue("an ordinary field: voice usage events again", voice.usageAllowed())
    }

    @Test
    fun `C2c-3 a chat field that only mentions a code or a password stays ordinary`() {
        for (hint in listOf("Discuss verification code", "کد تخفیف", "Compose email", "Message")) {
            open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = hint }
            assertFalse(hint, kb.service.isPrivateNow())
            assertFalse(hint, kb.service.voicePanel.keepsNothing())
        }
        open { inputType = EditorInfo.TYPE_CLASS_NUMBER; hintText = "کد تخفیف" }
        assertFalse("a numeric discount code is not a one-time code", kb.service.isPrivateNow())
    }

    // ---- Finding 5: a word typed in private mode never reaches the engine's learning ----

    /** The person puts the cursor at [offset] (a tap in the text); the engine takes the word there up again. */
    private fun cursorAt(offset: Int) {
        field.setSelection(offset, offset)
        kb.idle(500)
    }

    /** Types [word], with private mode on while it is typed when [private], then taps inside it and picks it from the bar. */
    private fun typeTapAndPick(word: String, private: Boolean) {
        if (private) kb.service.privateMode(true)
        kb.type(word)
        if (private) kb.service.privateMode(false)
        val end = field.value.length
        cursorAt(end - 2)
        assertEquals("the word is the one being typed again", word, kb.service.typedNow())
        kb.service.pickSuggestionManually(0, word)
        kb.settle()
    }

    @Test
    fun `C2c-5 a word typed in private mode is not learnt when the cursor takes it up again after private mode and it is picked`() {
        // The engine's own learning counts picks of a word it does not know; a few are enough for it.
        repeat(6) {
            typeTapAndPick("میرزاگرامی", private = true)
            kb.space()
        }
        assertFalse("learnt by the picks", kb.service.knows("میرزاگرامی"))
        assertEquals("nothing reported", emptyList<String>(), words())
        // The same taps on a word typed in the open do teach it, so the check above is not empty.
        typeTapAndPick("میرزانگاری", private = false)
        assertTrue("control: learnt in the open", kb.service.knows("میرزانگاری"))
    }

    @Test
    fun `C2c-5 the engine is not asked to learn a word typed in private mode, by a pick or by the space after it`() {
        kb.service.privateMode(true)
        kb.type("میرزاگرامی")
        kb.service.privateMode(false)
        cursorAt(field.value.length - 2)
        assertEquals("میرزاگرامی", kb.service.typedNow())
        assertFalse("taken up again after private mode", kb.service.mayLearnNow())
        cursorAt(field.value.length)
        kb.space() // the space ends the word; the engine learns typed words at this moment
        assertEquals(listOf(false), kb.service.learnAsks.takeLast(1))
        // A word started from the keys after that is learnt as before.
        kb.type("سلام")
        assertTrue(kb.service.mayLearnNow())
    }

    @Test
    fun `C2c-5 the space that ends a word typed across the private boundary is still inside the fence`() {
        kb.type("میرزاگ")
        kb.service.privateMode(true)
        kb.type("رامی")
        kb.service.privateMode(false)
        kb.type("ن")
        kb.service.learnAsks.clear()
        kb.space()
        assertTrue("the engine asked: ${kb.service.learnAsks}", kb.service.learnAsks.isNotEmpty() && kb.service.learnAsks.none { it })
        kb.type("سلام")
        assertTrue("the next word is in the open", kb.service.mayLearnNow())
    }

    /** PR #87 review, 2: a half-space is part of the word, so the fence does not end at it. */
    @Test
    fun `C2c-5 a half-space inside a word typed across the private boundary does not end the fence`() {
        kb.service.privateMode(true)
        kb.type("می")
        kb.service.privateMode(false)
        kb.service.learnAsks.clear()
        kb.press(0x200C)
        kb.type("روم")
        assertFalse("after the half-space the word is still inside the fence", kb.service.mayLearnNow())
        kb.space()
        assertTrue("the engine asked: ${kb.service.learnAsks}", kb.service.learnAsks.isNotEmpty() && kb.service.learnAsks.none { it })
        assertFalse(kb.service.knows("می\u200cروم"))
        assertEquals("nothing reported", emptyList<String>(), words())
        kb.type("سلام")
        assertTrue("the next word is in the open", kb.service.mayLearnNow())
    }

    // ---- Findings 6 and 7: what is read after the first unlock ----

    private fun lock(locked: Boolean) {
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(!locked)
        if (!locked) {
            context.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `C2c-7 the usage switch is not guessed while the phone is locked after a restart and is read after the unlock`() {
        MirzaPrivacy.setUsage(context, false) // the person turned usage reports off
        lock(true)
        MirzaPrivacy.loadUsage(context) // the app starts before the first unlock
        assertFalse("locked: not switched on by a default", MirzaPrivacy.usageOn)
        DirectBootAwareSharedPreferences.create(context) // (locked: reads nothing)
        lock(false)
        assertFalse("unlocked: the person's own choice", MirzaPrivacy.usageOn)

        // And a saved «on» is read after the unlock too.
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean("mirza_usage_reports", true).commit()
        lock(true)
        MirzaPrivacy.loadUsage(context)
        assertFalse(MirzaPrivacy.usageOn)
        lock(false)
        assertTrue(MirzaPrivacy.usageOn)
    }

    @Test
    fun `C2c-6 a keyboard started before the first unlock reads the choice, the id and the waiting delete requests after it`() {
        DirectBootAwareSharedPreferences.create(context).edit()
            .putBoolean("mirza_word_reports", true)
            .putString("mirza_word_report_id", "id-on-disk")
            .putStringSet("mirza_word_reports_delete_pending", setOf("old-id"))
            .commit()
        lock(true)
        MirzaWordReports.start(context, endpoint = "http://127.0.0.1:9/words") // nothing listens there: the request stays
        val reporter = MirzaWordReports.reporter!!
        assertFalse("locked: no consent is assumed", reporter.consented)
        assertEquals("locked: no id is made up", "", reporter.reportId)
        assertEquals(emptySet<String>(), reporter.pendingDeletions)
        lock(false)
        assertTrue("unlocked: the person's own choice", reporter.consented)
        assertEquals("id-on-disk", reporter.reportId)
        assertEquals("the delete request of the last run waits again", setOf("old-id"), reporter.pendingDeletions)
        assertEquals("and is still on disk", setOf("old-id"), MirzaWordReports.pendingDeletions(context))
    }

    @Test
    fun `C2c-4 a delete request puts the switch, the new id and the waiting request on disk together`() {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean("mirza_word_reports", true).putString("mirza_word_report_id", "id-1").commit()
        MirzaWordReports.start(context, endpoint = "http://127.0.0.1:9/words")
        val reporter = MirzaWordReports.reporter!!
        assertEquals("id-1", reporter.reportId)
        MirzaWordReports.requestDeletion(context)
        val prefs = DirectBootAwareSharedPreferences.create(context)
        assertFalse(prefs.getBoolean("mirza_word_reports", true))
        assertFalse(reporter.consented)
        val next = prefs.getString("mirza_word_report_id", null)
        assertTrue("a new id: $next", !next.isNullOrEmpty() && next != "id-1")
        assertEquals(next, reporter.reportId)
        assertEquals(setOf("id-1"), MirzaWordReports.pendingDeletions(context))
        assertEquals(setOf("id-1"), reporter.pendingDeletions)
    }
}

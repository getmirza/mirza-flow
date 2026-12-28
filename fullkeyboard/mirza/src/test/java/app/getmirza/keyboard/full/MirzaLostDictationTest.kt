package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.ApiException
import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.DictationEngines
import app.getmirza.qalam.MicRecorder
import app.getmirza.qalam.NoInternet
import app.getmirza.qalam.RealtimeListener
import app.getmirza.qalam.RealtimeSession
import app.getmirza.qalam.RecentDictations
import app.getmirza.qalam.ServerMessage
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Duration
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import app.getmirza.qalam.DictationController
import app.getmirza.qalam.DictationState
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * P0 (owner, 27 Nov 2026, on 1.0.27: "a long dictation went into cleanup, came back, and almost nothing of it was
 * left"). Spec principle 3: the person's words are never lost. A dictation of several minutes goes through the real
 * keyboard: the panel's record button, its dictation controller and its ports, live text in the field, the cleanup
 * call (a local stand-in server: normal, cut short, a summary, late, an error), then «مرتب کن», «برگردان» and the word
 * restore. Only the link to the recogniser and the microphone are stand-ins. The field always ends with the whole raw
 * text or the whole cleaned text, and «دیکته‌های اخیر» always has the whole raw text.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaLostDictationTest {
    /** The server heard every bit of audio (its progress message; 15 Dec 2026). */
    private val HEARD_ALL = 1_000_000_000L

    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val panel: VoicePanel
        get() = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as VoicePanel
    private lateinit var server: HttpServer
    /** What the stand-in server answers for the next cleanup; null: an error (502). */
    @Volatile private var answer: String? = ""
    /** While set, the stand-in server holds its answer until the test opens it (the person acts meanwhile). */
    @Volatile private var hold: java.util.concurrent.CountDownLatch? = null
    private val cleanups = java.util.concurrent.atomic.AtomicInteger()
    /** The mode each cleanup call asked for (owner, 4 Dec: always "speed"). */
    private val cleanupModes = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var link: RealtimeListener? = null
    /** The panel's own way to open a link (the real engine choice), as it was before the stand-in took its place. */
    private lateinit var realLink: (RealtimeListener, List<String>, String, () -> List<String>) -> RealtimeSession
    private lateinit var audio: java.io.File
    private var liveBefore = false

    /** About 2,900 characters and 560 words: a dictation of several minutes. */
    private val raw = (1..80).joinToString(" ") { "علي می خوام جملهٔ شمارهٔ $it رو بگم" }
    private val cleaned = (1..80).joinToString(" ") { "علی می‌خوام جملهٔ شمارهٔ $it رو بگم." }
    private val cut = cleaned.take(cleaned.length / 3)

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            cleanupModes += JSONObject(String(ex.requestBody.readBytes())).optString("mode")
            cleanups.incrementAndGet()
            hold?.await(20, java.util.concurrent.TimeUnit.SECONDS)
            val text = answer
            val body = (if (text == null) JSONObject().put("detail", "cleanup failed") else JSONObject().put("text", text).put("uid", "t1")).toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(if (text == null) 502 else 200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        kb.start()
        kb.attachWindow() // the first open is the voice screen
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.apiBase = "http://127.0.0.1:${server.address.port}"
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        // The stand-ins: a link that says what the test says, and silence for a microphone.
        realLink = panel.openLink
        panel.openLink = { listener, _, _, _ -> link = listener; Link() }
        audio = java.io.File.createTempFile("mic", ".pcm").apply { writeBytes(ByteArray(3_200)) }
        MicRecorder.testInput = audio
        // An earlier test of this run may have left the on-phone engine as the last one: cleanup is skipped after it.
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, false)
        DictationEngines::class.java.getDeclaredField("lastNoInternet").apply { isAccessible = true }.setBoolean(null, false)
        liveBefore = AppIdentity.liveTextInField
        AppIdentity.liveTextInField = true // as in the keyboard app (KeyboardApp)
        context.getSharedPreferences("mirza_recent_dictations", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        hold?.countDown()
        // A dictation a test left running ends here: its microphone thread must not live into the next test.
        kb.service.onFinishInputView(true)
        kb.waitFor("the microphone stopped") { Thread.getAllStackTraces().keys.none { it.name == "mirza-mic-test" && it.isAlive } }
        // The engine's flags are one per process: a test that sets them leaves them as they were.
        DictationEngines::class.java.getDeclaredField("lastNoInternet").apply { isAccessible = true }.setBoolean(null, false)
        DictationEngines::class.java.getDeclaredField("lastWasOffline").apply { isAccessible = true }.setBoolean(null, false)
        AppIdentity.liveTextInField = liveBefore
        MicRecorder.testInput = null
        audio.delete()
        kb.stop()
        server.stop(0)
    }

    private class Link : RealtimeSession() {
        override fun sendAudio(buffer: ByteArray, length: Int) = Unit
        override fun queuedBytes(): Long = 0
        override fun end() = Unit
        override fun cancel() = Unit
    }

    private fun settle() {
        shadowOf(android.os.Looper.getMainLooper()).idle()
        kb.idle()
    }

    private val buttons get() = kb.buttons(kb.voiceView).map(kb::name)
    private val startName = tr("شروع دیکته", "Start dictation")
    private val stopName = tr("پایان دیکته", "Stop dictation")
    private val cancelName = tr("لغو؛ چیزی نوشته نمی‌شود", "Cancel; nothing is written")
    private val recent get() = RecentDictations.list(context)

    /** The person taps the record button and speaks [text]: its words come over the link and show in the field. */
    private fun speak(text: String = raw) {
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        link!!.onMessage(ServerMessage.Progress(HEARD_ALL)) // the server says it heard the audio (15 Dec 2026)
        settle()
        val words = text.split(" ")
        for (part in words.chunked(40)) {
            val said = part.joinToString(" ")
            link!!.onMessage(ServerMessage.Final(if (part.last() === words.last()) said else "$said "))
            settle()
        }
        assertEquals("the live text is in the field", text, field.value)
    }

    /** The person taps the button again; the recogniser says it has all the audio, and the cleanup call goes out. */
    private fun stop() {
        kb.tap(kb.voiceView, stopName)
        link!!.onMessage(ServerMessage.Finished("tr1"))
        settle()
    }

    /** Waits until the dictation is over (the button offers a new one). */
    private fun untilDone() = kb.waitFor("the end of the dictation") { settle(); startName in buttons && !controller.awaitingBetterText }

    /** The panel's dictation; it may still await the better text of a live text written at release. */
    private val controller: app.getmirza.qalam.DictationController
        get() = VoicePanel::class.java.getDeclaredField("controller").apply { isAccessible = true }.get(panel) as app.getmirza.qalam.DictationController

    private fun dictate(serverAnswer: String?) {
        answer = serverAnswer
        speak()
        stop()
        untilDone()
        assertEquals("one cleanup call", 1, cleanups.get())
    }

    // ---- The dictation itself: live text, then the cleanup answer ----------------------------------------------------

    @Test
    fun `P0-1 a normal cleanup answer - the field has the whole cleaned text, recent dictations has the whole raw text`() {
        dictate(cleaned)
        assertEquals(cleaned, field.value)
        assertTrue("the raw text is in recent dictations", raw in recent)
    }

    @Test
    fun `P0-2 a cleanup answer cut short is not written - the field keeps the whole raw text`() {
        dictate(cut)
        assertEquals(raw, field.value)
        assertTrue("the raw text is in recent dictations", raw in recent)
    }

    @Test
    fun `P0-3 a cleanup answer that summarises is not written - the field keeps the whole raw text`() {
        dictate("هشتاد جمله گفته شد.")
        assertEquals(raw, field.value)
        assertTrue(raw in recent)
    }

    @Test
    fun `P0-4 an empty cleanup answer is not written - the field keeps the whole raw text`() {
        dictate(" ")
        assertEquals(raw, field.value)
        assertTrue(raw in recent)
    }

    @Test
    fun `P0-5 a cleanup error - the field has the whole raw text`() {
        dictate(null)
        assertEquals(raw, field.value)
        assertTrue(raw in recent)
    }

    @Test
    fun `P0-6 a late cut answer after the person moved the cursor - the whole raw text stays`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cut
        speak()
        stop()
        field.setSelection(0, 0) // the person looks at the start of the message while the cleanup runs
        settle()
        hold!!.countDown()
        untilDone()
        assertTrue("the whole raw text is in the field: ${field.value.length} of ${raw.length} characters", raw in field.value)
        assertEquals("the raw text once, and nothing beside it", raw, field.value)
        assertTrue(raw in recent)
    }

    @Test
    fun `P0-7 a late normal answer after the app closed the live text - nothing of the dictation is missing`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.finishComposingText() // a chat app that settles the composing text by itself
        field.setSelection(0, 0)
        settle()
        hold!!.countDown()
        untilDone()
        assertTrue("the whole raw or cleaned text is in the field", raw in field.value || cleaned in field.value)
        // Owner, 14 Dec 2026: the cursor moved after the text was written at release, so the cleaned text stays out.
        assertEquals("the written text once: nothing beside it", raw, field.value)
        assertTrue(raw in recent)
        assertTrue(cleaned in recent)
    }

    // Owner, 14 Dec 2026: the text is in the field the moment the finger lifts; the cleaned text takes its place later,
    // only while the field is as it was left.

    @Test
    fun `the live text is written at release, the keyboard is free, and the cleaned text takes its place`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        kb.tap(kb.voiceView, stopName)
        settle()
        assertEquals("written at release", raw, field.value)
        // Owner, 17 Dec 2026: the words stay the keyboard's (underlined) until the cleaned text is written.
        assertEquals("still held", raw, field.composingText)
        assertTrue("the wait shows with its cancel: $buttons", keepName in buttons)
        link!!.onMessage(ServerMessage.Finished("tr1"))
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals(cleaned, field.value)
        assertEquals("no composing text left", "", field.composingText)
    }

    @Test
    fun `the person types after release - the cleaned text does not land, the field keeps what it has`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        kb.tap(kb.voiceView, stopName)
        settle()
        kb.service.onText(null, " و") // the person goes on typing: the held words are let go first
        settle()
        link!!.onMessage(ServerMessage.Finished("tr1"))
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("$raw و", field.value)
        assertTrue("the raw text is in recent dictations", raw in recent)
    }

    // P0 review 1, finding 4: the final text takes the live text's place wherever the app left it, and only there.

    @Test
    fun `P0-17 a chat app settles the live text by itself, the cursor stays - the cleaned text is there once`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.finishComposingText() // Telegram and WhatsApp settle the composing text by themselves
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals(cleaned, field.value)
    }

    @Test
    fun `P0-18 text stood in the field and the app settled the live text - only the dictation is replaced`() {
        field.appReplace("قبل ")
        settle()
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        link!!.onMessage(ServerMessage.Progress(HEARD_ALL)) // the server says it heard the audio (15 Dec 2026)
        link!!.onMessage(ServerMessage.Final(raw))
        settle()
        assertEquals("قبل $raw", field.value)
        stop()
        field.finishComposingText()
        field.setSelection(0, 0)
        settle()
        hold!!.countDown()
        untilDone()
        // Owner, 14 Dec 2026: the cursor moved after the text was written at release, so the cleaned text stays out.
        assertEquals("قبل $raw", field.value)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-19 the person changed the live text while the cleanup ran - nothing is replaced and nothing is written twice`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        val edited = raw.replaceFirst("جملهٔ شمارهٔ 40 ", "")
        field.appReplace(edited) // the person took some words out
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals(edited, field.value)
        assertTrue("the cleaned text is still in recent dictations", cleaned in recent)
        assertTrue(raw in recent)
    }

    // P0 review 2, 2c and 3 said a final text that was not written is said in the panel. Owner, 14 Dec 2026: the live
    // text is written at release, and a better text that finds no place is dropped silently (one timing record); the
    // cleaned text is still in Recent Dictations.

    private val status: String
        get() = kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>()
            .first { it.accessibilityLiveRegion == android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE }.text.toString()
    private val notWritten = tr("متن مرتب‌شده نوشته نشد؛ در «دیکته‌های اخیر» هست", "The tidied text was not written; it is in “Recent dictations”")

    /** The cleanup answers [cleaned] after [meanwhile] happened in the field. */
    private fun dictateWhile(meanwhile: () -> Unit) {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        meanwhile()
        settle()
        hold!!.countDown()
        untilDone()
    }

    @Test
    fun `P0-22 the person changed the live text - the panel says the tidied text was not written and where it is`() {
        val edited = raw.replaceFirst("جملهٔ شمارهٔ 40 ", "")
        dictateWhile { field.appReplace(edited) }
        assertEquals(edited, field.value)
        assertFalse("dropped silently", notWritten == status)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-23 the app shares only part of the long text - the text just before the cursor is checked, and replaced`() {
        // Owner, 14 Dec 2026: the place is the cursor the write left and the exact text before it, not a search of the
        // shared text, so a clipped read no longer keeps the tidied text out.
        dictateWhile { field.readLimit = 1_000 }
        assertEquals(cleaned, field.value)
        assertFalse(notWritten == status)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-24 the app refuses the place of the final text - the panel says the tidied text was not written`() {
        dictateWhile { field.failReplace = true }
        assertEquals(raw, field.value)
        assertFalse("dropped silently", notWritten == status)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-25 a written final text says nothing of the kind, and the next dictation clears the line`() {
        dictateWhile { field.failReplace = true }
        assertFalse("dropped silently", notWritten == status)
        field.failReplace = false
        field.appReplace("")
        settle()
        answer = "دیکتهٔ کوتاه بعدی."
        speak("خب دیکتهٔ کوتاه بعدی")
        assertFalse("the line goes when the next dictation starts", notWritten == status)
        stop()
        kb.waitFor("the end of the next dictation") { settle(); startName in buttons && field.value == answer }
        // Signed in, no offline model on the phone: the idle line under the microphone suggests the download (owner, 13 Dec).
        assertEquals(NoInternet.suggestDownload(), status)
    }

    @Test
    fun `P0-26 in private mode the unwritten tidied text is nowhere, and the panel does not say it is in recent dictations`() {
        kb.service.privateMode(true)
        settle()
        dictateWhile { field.failReplace = true }
        assertEquals(raw, field.value)
        assertFalse("dropped silently", status.startsWith(tr("متن مرتب‌شده نوشته نشد", "The tidied text was not written")))
        assertTrue("nothing is kept in private mode", recent.isEmpty())
    }

    // P0 review 2, 2b: a dictation in private mode or a sensitive field keeps nothing on the phone. It was a cancel that
    // stands; since the owner's decision of 14 Dec 2026 the words are written at release, and no cancel is offered then.

    private val spoolFiles get() = java.io.File(context.filesDir, "dictation-spool").listFiles().orEmpty().toList()

    private fun cancelThatStands() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        assertFalse("no cancel once the words are written: $buttons", cancelName in buttons)
        hold!!.countDown()
        untilDone()
    }

    @Test
    fun `P0-27 a dictation in private mode keeps no audio and lists nothing in recent dictations`() {
        kb.service.privateMode(true)
        settle()
        cancelThatStands()
        assertTrue("no audio on the phone: $spoolFiles", spoolFiles.isEmpty())
        assertTrue("nothing in recent dictations", recent.isEmpty())
    }

    @Test
    fun `P0-28 a dictation in a sensitive field keeps no audio and lists nothing in recent dictations`() {
        kb.open(kb.textField().apply { imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING })
        settle()
        cancelThatStands()
        assertTrue("no audio on the phone: $spoolFiles", spoolFiles.isEmpty())
        assertTrue("nothing in recent dictations", recent.isEmpty())
    }

    // P0 review 2, 2b minor: the keyboard service ends while a dictation runs.

    @Test
    fun `P0-29 the keyboard service is destroyed while the person speaks - the words stay in the field and in recent dictations`() {
        speak()
        panel.onDestroy()
        settle()
        assertEquals(raw, field.value)
        assertTrue(raw in recent)
    }

    // P0 review 1, finding 2: the raw text stays findable after later dictations.

    @Test
    fun `P0-20 six later dictations - recent dictations still has the long raw text`() {
        dictate(cleaned)
        for (n in 1..6) {
            field.appReplace("")
            settle()
            answer = "دیکتهٔ کوتاه شمارهٔ $n."
            speak("خب دیکتهٔ کوتاه شمارهٔ $n")
            stop()
            kb.waitFor("the end of dictation $n") { settle(); startName in buttons && field.value == answer }
        }
        assertTrue("the long raw text is in recent dictations: ${recent.size} texts", raw in recent)
        assertTrue("and its cleaned text", cleaned in recent)
    }

    // ---- A dictation that ends without its final text ----------------------------------------------------------------

    @Test
    fun `P0-8 the keyboard closes while the person speaks - the words already shown stay in the field and in recent dictations`() {
        speak()
        kb.service.onFinishInputView(true)
        settle()
        assertEquals(raw, field.value)
        assertTrue(raw in recent)
    }

    /** The usage events sent while [block] runs, as the error reports' trail has them: «name key=value». */
    private fun events(block: () -> Unit): List<String> {
        val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
        val before = app.getmirza.qalam.Monitoring.errors
        app.getmirza.qalam.Monitoring.errors = object : app.getmirza.qalam.Monitoring.ErrorSink {
            override fun setUser(id: String?) = Unit
            override fun setTag(key: String, value: String) = Unit
            override fun breadcrumb(category: String, message: String) { seen += message }
        }
        try { block() } finally { app.getmirza.qalam.Monitoring.errors = before }
        return seen
    }

    /**
     * Owner, 17 Dec 2026 (1.2.1): «when I press stop, the rewrite is not applied». The keyboard's view ended while the
     * cleanup ran, and the cleaned text was kept out of a field that still held the words exactly as they were written
     * (live_text_final dropped, keyboard_early_not_replaced why=live_dropped). It was: the field keeps the raw text.
     */
    @Test
    fun `P0-9 the keyboard closes while the cleanup runs - the field is as it was left, so the cleaned text takes the place of the words`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        val sent = events {
            kb.service.onFinishInputView(false) // the keyboard hides; the field, its text and its cursor stay
            settle()
            assertEquals("the words stay while the cleanup runs", raw, field.value)
            hold!!.countDown()
            untilDone()
        }
        assertEquals("not refused: $sent", emptyList<String>(), sent.filter { "keyboard_early_not_replaced" in it })
        assertEquals(cleaned, field.value)
        assertTrue(raw in recent)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-30 the keyboard closes and the app sends the words while the cleanup runs - nothing is typed into the emptied field`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        val sent = events {
            kb.service.onFinishInputView(false)
            field.appReplace("") // the app sends the message and clears its box
            settle()
            hold!!.countDown()
            untilDone()
        }
        assertEquals("", field.value)
        assertTrue("the event says why, without the text: $sent", sent.any { it.startsWith("keyboard_early_not_replaced why=no_early_text:sent") })
        assertTrue(raw in recent)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-31 the keyboard closes and the cursor moves while the cleanup runs - the words stay as they are`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        kb.service.onFinishInputView(false)
        field.setSelection(0, 0)
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals(raw, field.value)
        assertTrue(cleaned in recent)
    }

    /** A chat app hides the keyboard for a moment (a menu, a picture) and shows it again in the same input. */
    @Test
    fun `P0-33 the keyboard closes and opens again in the same field while the cleanup runs - the cleaned text takes the place of the words`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        kb.service.onFinishInputView(false)
        kb.service.onStartInputView(kb.textField(), false) // the same input: no input start or end between
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals(cleaned, field.value)
        assertTrue(raw in recent)
    }

    /** The keyboard is hidden, so no view starts in the next field: only the input session says the field is another one. */
    @Test
    fun `P0-32 the keyboard closes and the input moves to another field with the same words - nothing is written there`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        val other = FakeField(kb.service)
        other.appReplace(raw)
        val sent = events {
            kb.service.hideWindow()
            settle()
            kb.im.startInput(other, kb.textField())
            settle()
            assertTrue("the keyboard now writes to the other field", kb.service.currentInputConnection === other)
            hold!!.countDown()
            untilDone()
        }
        assertEquals("the other field keeps its own text", raw, other.value)
        assertEquals("the first field keeps the words as said", raw, field.value)
        assertTrue("the event says why, without the text: $sent", "keyboard_early_not_replaced why=no_early_text:input_changed" in sent)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-10 the dictation fails while the person speaks - the words already shown stay in the field and in recent dictations`() {
        speak()
        link!!.onFailure(ApiException(401, "signed out"))
        settle()
        assertEquals(raw, field.value)
        assertTrue(raw in recent)
    }

    @Test
    fun `P0-11 the words are written at release - the cancel that writes nothing is not offered, and recent dictations has them`() {
        // It was a cancel that stands during the cleanup; owner, 14 Dec 2026: the words are written at release instead.
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        assertFalse("no cancel that takes the words out: $buttons", cancelName in buttons)
        // Owner, 17 Dec 2026: the wait shows, and its cancel keeps the words as they are.
        assertTrue("the cancel that keeps the words: $buttons", keepName in buttons)
        assertEquals(raw, field.value)
        assertTrue("the raw text is in recent dictations", raw in recent)
        hold!!.countDown()
        untilDone()
    }

    // ---- After the stop: the last words still come, and the tidied text takes the place of all of them ---------------
    // Owner, 17 Dec 2026 (1.2.2-alpha1, a chat app): the field stopped at the words of the stop, and the tidied text was
    // refused (keyboard_early_not_replaced why=text_changed) though the person had changed nothing.

    private val tail = " و این هم آخر حرف من بود"
    private val cleanedAll = "$cleaned و این هم آخر حرف من بود."

    /** The person taps the button again; the recogniser has not said yet that it has all the audio. */
    private fun stopOnly() {
        kb.tap(kb.voiceView, stopName)
        settle()
        assertEquals("the words of the stop are in the field", raw, field.value)
    }

    /** Words the recogniser sends after the stop. */
    private fun late(text: String) {
        link!!.onMessage(ServerMessage.Final(text))
        settle()
    }

    private fun finished() {
        link!!.onMessage(ServerMessage.Finished("tr1"))
        settle()
    }

    private fun refusals(sent: List<String>) = sent.filter { "keyboard_early_not_replaced" in it || "keyboard_early_tail" in it }

    @Test
    fun `P0-34 the app adds a space after the words - the cleaned text still takes their place, and the space stays`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        val sent = events {
            field.appReplace("$raw ")
            settle()
            hold!!.countDown()
            untilDone()
        }
        assertEquals("$cleaned ", field.value)
        assertEquals("the cursor is after the app's space", field.value.length, field.cursor)
        assertEquals("not refused: $sent", emptyList<String>(), refusals(sent))
    }

    @Test
    fun `P0-35 the app adds a half-space after the words - the cleaned text still takes their place`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.appReplace("$raw\u200C")
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("$cleaned\u200C", field.value)
    }

    @Test
    fun `P0-36 the app writes its own kind of space between the words - the cleaned text still takes their place`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.appReplace(raw.replace(' ', '\u00A0') + " ")
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("$cleaned ", field.value)
    }

    @Test
    fun `P0-37 words come after the stop - they show in the field, then the cleaned text takes the place of all of them`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleanedAll
        speak()
        stopOnly()
        val sent = events {
            late(" و این هم")
            assertEquals("the first late words are in the field", "$raw و این هم", field.value)
            late(" آخر حرف من بود")
            assertEquals("all the words said are in the field", raw + tail, field.value)
            finished()
            assertEquals("the words stay while the cleanup runs", raw + tail, field.value)
            hold!!.countDown()
            untilDone()
        }
        assertEquals(cleanedAll, field.value)
        assertEquals("not refused: $sent", emptyList<String>(), refusals(sent))
        assertTrue("the whole raw text is in recent dictations", raw + tail in recent)
        assertTrue(cleanedAll in recent)
    }

    @Test
    fun `P0-38 the app adds a space after each write - the late words and the cleaned text still take the place`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.appReplace("$raw ")
        settle()
        late(tail)
        assertEquals("the late words are before the app's space", "$raw$tail ", field.value)
        assertEquals(field.value.length, field.cursor)
        finished()
        untilDone()
        assertEquals("$cleanedAll ", field.value)
    }

    @Test
    fun `P0-39 the person changes the words after the stop - no late word and no cleaned text is written, both are in recent dictations`() {
        answer = cleanedAll
        speak()
        stopOnly()
        late(" و این هم")
        field.appReplace(field.value.dropLast(1)) // the person deletes a letter
        settle()
        val mine = field.value
        val sent = events {
            late(" آخر حرف من بود")
            assertEquals("the person's text stays", mine, field.value)
            finished()
            untilDone()
        }
        assertEquals("the person's text stays", mine, field.value)
        assertTrue("one event says the late words stopped, without the text: $sent", sent.count { it.startsWith("keyboard_early_tail why=text_changed ") } == 1)
        assertTrue("and one that the cleaned text was kept out: $sent", sent.count { it.startsWith("keyboard_early_not_replaced why=text_changed ") } == 1)
        assertTrue("no event carries the words: $sent", sent.none { "حرف" in it || "جمله" in it })
        assertTrue("the whole raw text is in recent dictations", raw + tail in recent)
        assertTrue(cleanedAll in recent)
    }

    @Test
    fun `P0-40 the app sends the words after the stop - nothing is typed into the emptied field`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.appReplace("") // the app sends the message and clears its box
        settle()
        late(tail)
        assertEquals("", field.value)
        finished()
        untilDone()
        assertEquals("", field.value)
        assertTrue(raw + tail in recent)
        assertTrue(cleanedAll in recent)
    }

    /** Owner, 28 Dec 2026 (ChatGPT): sent during the tidy, and the tidied text stood in the box again. */
    @Test
    fun `P0-73 sent after the stop, then the app shows the same words again - the wait is over and the tidied text is not written`() {
        answer = cleaned
        speak()
        stopOnly()
        field.appReplace("")
        settle()
        assertTrue("the wait is over for the person: $buttons", startName in buttons)
        field.appReplace(raw) // a draft the app puts back, or an old answer of its field
        settle()
        finished()
        untilDone()
        assertEquals("the keyboard writes nothing after a send", raw, field.value)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-74 the app says the box was emptied but still answers with the old words - nothing is written`() {
        answer = cleaned
        speak()
        stopOnly()
        panel.onSelectionReported(0, 0, -1)
        finished()
        untilDone()
        assertEquals(raw, field.value)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-75 words of the dictation only in the panel, typed text sent meanwhile - the dictation is not written into the emptied box`() {
        AppIdentity.liveTextInField = false
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        field.appReplace("متن قبلی ")
        settle()
        speak2()
        field.appReplace("")
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("", field.value)
        assertTrue(cleaned in recent)
    }

    /** A dictation to its stop, with its words in the panel only. */
    private fun speak2() {
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        link!!.onMessage(ServerMessage.Final(raw))
        settle()
        kb.tap(kb.voiceView, stopName)
        settle()
        finished()
    }

    @Test
    fun `P0-41 the person moves the cursor after the stop - the late words and the cleaned text are not written`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.setSelection(5, 5)
        settle()
        late(tail)
        finished()
        untilDone()
        assertEquals(raw, field.value)
        assertEquals(5, field.cursor)
        assertTrue(cleanedAll in recent)
    }

    @Test
    fun `P0-42 the same words stand once more later in the text and the cursor is after those - nothing is replaced there`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.appReplace("$raw $raw", cursor = raw.length)
        field.setSelection(raw.length * 2 + 1, raw.length * 2 + 1) // the app's own text now ends where the cursor is
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("the words before the cursor are not the ones written", "$raw $raw", field.value)
    }

    @Test
    fun `P0-43 the person selects words after the stop - nothing is replaced`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.setSelection(0, raw.length)
        settle()
        late(tail)
        finished()
        untilDone()
        assertEquals(raw, field.value)
    }

    /** A space the person typed is not a space the app added: the words are theirs, as after any other key. */
    @Test
    fun `P0-45 the person taps the panel's space after the stop - the words stay as said, and the cleaned text is in recent dictations`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        kb.tap(kb.voiceView, tr("ابزارهای بیشتر", "More tools"))
        kb.tap(kb.voiceView, tr("فاصله", "Space"))
        settle()
        assertEquals("$raw ", field.value)
        val sent = events {
            hold!!.countDown()
            untilDone()
        }
        assertEquals("$raw ", field.value)
        assertTrue("the event says why: $sent", "keyboard_early_not_replaced why=no_early_text:typed" in sent)
        assertTrue(cleaned in recent)
    }

    @Test
    fun `P0-46 the person goes to the keys and types a space after the stop - no late word and no cleaned text is written`() {
        answer = cleanedAll
        speak()
        stopOnly()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        kb.space()
        settle()
        assertEquals("$raw ", field.value)
        late(tail)
        finished()
        kb.waitFor("the end of the wait for the better text") { settle(); !controller.awaitingBetterText } // on the keys: no record button
        assertEquals("$raw ", field.value)
        assertTrue(raw + tail in recent)
        assertTrue(cleanedAll in recent)
    }

    /** As in 1.1 (owner, 28 Nov): going to the keys takes the words as they are, and nothing changes them later. */
    @Test
    fun `P0-47 the person goes to the keys after the stop - the words are let go as said, and no late word or cleaned text changes them`() {
        answer = cleanedAll
        speak()
        stopOnly()
        assertEquals(raw, held)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        settle()
        assertEquals("the keys never work beside words that are held", "", held)
        late(tail)
        finished()
        kb.waitFor("the end of the wait for the better text") { settle(); !controller.awaitingBetterText } // on the keys: no record button
        assertEquals(raw, field.value)
        assertEquals("", held)
        assertTrue("the whole raw text is in recent dictations", raw + tail in recent)
        assertTrue(cleanedAll in recent)
    }

    @Test
    fun `P0-44 an app that tells no cursor adds a space - the late words and the cleaned text still take the place`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.appReplace("سلام $raw ")
        field.nullSelection = true
        settle()
        late(tail)
        assertEquals("سلام $raw$tail ", field.value)
        finished()
        untilDone()
        assertEquals("سلام $cleanedAll ", field.value)
    }

    // ---- After the stop the keyboard still holds the words: underlined until the tidy is done or given up ------------
    // Owner, 17 Dec 2026 (1.2.2-alpha3): «the underline must stay after the stop, as in 1.1; the text is the keyboard's
    // until the rewrite is done». It was: settled at the stop (it looked finished), then changed.

    private val held get() = field.composingText

    @Test
    fun `P0-48 after the stop the words stay underlined while the last words come and the tidy runs, and are let go with the tidied text`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleanedAll
        speak()
        assertEquals("while the person speaks, all the words are one underlined text", raw, held)
        stopOnly()
        assertEquals("the words of the stop are still the keyboard's", raw, held)
        late(tail)
        assertEquals("the late words too", raw + tail, held)
        finished()
        assertEquals("still held while the tidy runs", raw + tail, held)
        assertEquals(raw + tail, field.value)
        hold!!.countDown()
        untilDone()
        assertEquals(cleanedAll, field.value)
        assertEquals("let go with the tidied text", "", held)
        assertEquals(field.value.length, field.cursor)
    }

    @Test
    fun `P0-49 the tidy fails - the words are let go as said`() {
        answer = null
        speak()
        stopOnly()
        late(tail)
        assertEquals(raw + tail, held)
        finished()
        untilDone()
        assertEquals(raw + tail, field.value)
        assertEquals("", held)
    }

    @Test
    fun `P0-50 the end never comes - the words are let go as said when the wait is given up`() {
        speak()
        stopOnly()
        assertEquals(raw, held)
        // No end from the recogniser: after the longest wait the whole audio goes, and the stand-in server refuses it.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(DictationController.FINISH_WAIT_CAP_MS + 1_000))
        kb.waitFor("the wait given up") { settle(); !controller.awaitingBetterText }
        assertEquals(raw, field.value)
        assertEquals("", held)
        assertTrue("no wait shows any more: $buttons", keepName !in buttons)
    }

    @Test
    fun `P0-51 the keyboard closes while the tidy runs - the words are let go with the tidied text that takes their place`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        assertEquals(raw, held)
        kb.service.onFinishInputView(false)
        settle()
        assertEquals(raw, field.value)
        hold!!.countDown()
        untilDone()
        assertEquals(cleaned, field.value)
        assertEquals("", held)
    }

    @Test
    fun `P0-52 the input moves to another field while the tidy runs - the words in the first field are let go`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        assertEquals(raw, held)
        val other = FakeField(kb.service)
        kb.im.startInput(other, kb.textField())
        settle()
        assertEquals("", held)
        assertEquals(raw, field.value)
        hold!!.countDown()
        untilDone()
        assertEquals("", other.value)
        assertEquals("", other.composingText)
        assertEquals(raw, field.value)
    }

    @Test
    fun `P0-53 the person taps the panel's space while the words are held - they are let go first, and the space comes after them`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        kb.tap(kb.voiceView, tr("ابزارهای بیشتر", "More tools"))
        assertEquals(raw, held)
        kb.tap(kb.voiceView, tr("فاصله", "Space"))
        settle()
        assertEquals("the space did not take the place of the words", "$raw ", field.value)
        assertEquals("", held)
        hold!!.countDown()
        untilDone()
        assertEquals("$raw ", field.value)
        assertEquals("", held)
    }

    @Test
    fun `P0-54 the person taps the panel's delete while the words are held - they are let go first, and one letter of them goes`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        assertEquals(raw, held)
        val delete = kb.views(kb.voiceView).first { kb.name(it) == tr("پاک کردن", "Delete") && it.isShown }
        val down = android.os.SystemClock.uptimeMillis()
        delete.dispatchTouchEvent(android.view.MotionEvent.obtain(down, down, android.view.MotionEvent.ACTION_DOWN, 1f, 1f, 0))
        delete.dispatchTouchEvent(android.view.MotionEvent.obtain(down, down + 10, android.view.MotionEvent.ACTION_UP, 1f, 1f, 0))
        settle()
        assertEquals(raw.dropLast(1), field.value)
        assertEquals("", held)
        hold!!.countDown()
        untilDone()
        assertEquals("the person's text stays", raw.dropLast(1), field.value)
        assertTrue(cleaned in recent)
    }

    // Owner, 17 Dec 2026 (1.2.2-alpha4): while the held words are tidied the panel shows the wait, as 1.1 did, and
    // its button is the cancel: it takes the words as they are. It was: the idle invitation, and a tap on the
    // microphone dropped the tidy without a word.

    private val keepName = tr("لغو مرتب‌کردن؛ متن همین می‌ماند", "Cancel the tidy; the text stays as it is")
    private val panelTexts get() = kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }

    @Test
    fun `P0-56 the cancel while the held words are tidied - they are let go as said at once, and the tidied text is in recent dictations`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleanedAll
        speak()
        stopOnly()
        late(tail)
        finished()
        assertEquals(raw + tail, held)
        val sent = events {
            kb.tap(kb.voiceView, keepName)
            settle()
            assertEquals("the words as said, with the late ones", raw + tail, field.value)
            assertEquals("let go", "", held)
            assertTrue("idle at once: $buttons", startName in buttons && keepName !in buttons)
            hold!!.countDown()
            untilDone()
        }
        assertEquals("the tidy that comes later writes nothing", raw + tail, field.value)
        assertTrue("the event says why: $sent", "keyboard_early_not_replaced why=no_early_text:cancelled" in sent)
        assertTrue(raw + tail in recent)
        assertTrue(cleanedAll in recent)
        assertTrue(startName in buttons)
    }

    @Test
    fun `P0-62 while the held words are tidied the panel shows the wait and its cancel, never the invitation to speak`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleanedAll
        speak()
        stopOnly()
        assertTrue("the wait for the last words shows: $buttons", keepName in buttons && startName !in buttons)
        assertFalse("no invitation: $panelTexts", VoicePanel.statusText(DictationState.Idle, false) in panelTexts)
        late(tail)
        finished()
        assertTrue("the tidy shows: $buttons", keepName in buttons && startName !in buttons)
        assertTrue("it says what it does: $panelTexts", VoicePanel.statusText(DictationState.Cleaning, false) in panelTexts)
        assertFalse("the cancel that writes nothing is not offered: $buttons", cancelName in buttons)
        hold!!.countDown()
        untilDone()
        assertEquals(cleanedAll, field.value)
        assertTrue("idle again: $buttons", startName in buttons && keepName !in buttons)
    }

    @Test
    fun `P0-63 the microphone key while the held words are tidied starts nothing - the tidied text still takes their place`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        panel.startListening() // the keys' microphone, the toolbar's
        settle()
        assertEquals("still held", raw, held)
        assertTrue("still the wait: $buttons", keepName in buttons && stopName !in buttons)
        hold!!.countDown()
        untilDone()
        assertEquals(cleaned, field.value)
    }

    @Test
    fun `P0-64 the panel is idle again however the wait ends - a failed tidy, a refused answer, the person's key, another input`() {
        for (end in listOf("failed", "refused", "typed", "input")) {
            field.appReplace("")
            settle()
            hold = java.util.concurrent.CountDownLatch(1)
            answer = when (end) { "failed" -> null; "refused" -> cut; else -> cleaned }
            speak()
            stop()
            assertTrue("$end: the wait shows: $buttons", keepName in buttons)
            when (end) {
                "typed" -> { kb.service.onText(null, " "); settle(); assertTrue("$end: idle at once: $buttons", startName in buttons) }
                "input" -> { kb.service.onFinishInput(); settle(); assertTrue("$end: idle at once: $buttons", startName in buttons) }
            }
            hold!!.countDown()
            untilDone()
            assertTrue("$end: idle: $buttons", startName in buttons && keepName !in buttons)
            assertEquals("$end: nothing held", "", held)
            assertTrue("$end: the words are there", field.value.startsWith(raw))
        }
    }

    @Test
    fun `P0-57 the app settles the held words by itself - the late words mark them again, and the tidied text lets them go`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.finishComposingText() // a chat app ends the composing text; the words stay
        settle()
        assertEquals("", held)
        late(tail)
        assertEquals(raw + tail, field.value)
        assertEquals("held again", raw + tail, held)
        finished()
        untilDone()
        assertEquals(cleanedAll, field.value)
        assertEquals("", held)
    }

    @Test
    fun `P0-58 an app that tells no cursor - the words stay underlined after the stop and with the late words, and are let go with the tidied text`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleanedAll
        field.nullSelection = true
        speak()
        stopOnly()
        assertEquals(raw, held)
        late(tail)
        assertEquals(raw + tail, field.value)
        assertEquals(raw + tail, held)
        finished()
        hold!!.countDown()
        untilDone()
        assertEquals(cleanedAll, field.value)
        assertEquals("", held)
    }

    /** Review of alpha3: with no cursor told, only a read after the write shows that the field took the words as written. */
    @Test
    fun `P0-59 an app that tells no cursor stores the late words in another form - no more is written over them`() {
        answer = cleanedAll
        speak()
        stopOnly()
        field.nullSelection = true
        field.nbspSpaces = true // from now on the app writes its own kind of space
        val sent = events {
            late(" و این هم")
            late(" آخر حرف من بود")
            finished()
            untilDone()
        }
        assertEquals("only the first late words went in, as the app stores them", (raw + " و این هم").replace(' ', '\u00A0'), field.value)
        assertEquals("", held)
        assertTrue("the event says why: $sent", "keyboard_early_tail why=not_as_written" in sent)
        assertTrue(cleanedAll in recent)
    }

    /** Review of alpha3: text from a key's popup or quick text is the person's typing too. */
    @Test
    fun `P0-60 the person writes a space from a popup after the stop - the words are theirs, and the tidied text is in recent dictations`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        kb.service.onText(null, " ")
        settle()
        assertEquals("$raw ", field.value)
        assertEquals("", held)
        val sent = events {
            hold!!.countDown()
            untilDone()
        }
        assertEquals("$raw ", field.value)
        assertTrue("the event says why: $sent", "keyboard_early_not_replaced why=no_early_text:typed" in sent)
        assertTrue(cleaned in recent)
    }

    /** Review of alpha3: a key taken by the code keys (Ctrl armed) is the person's too. */
    @Test
    fun `P0-61 the person taps a key with Ctrl armed after the stop - the words are theirs`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        kb.service.onKey(MirzaCodeKeys.CTRL, null, 0, intArrayOf(MirzaCodeKeys.CTRL), true)
        kb.service.onKey('c'.code, null, 0, intArrayOf('c'.code), true)
        settle()
        assertEquals("", held)
        val sent = events {
            hold!!.countDown()
            untilDone()
        }
        assertEquals(raw, field.value)
        assertTrue("the event says why: $sent", "keyboard_early_not_replaced why=no_early_text:typed" in sent)
    }

    // Owner, 17 Dec 2026 (alpha5): «substantial semantic and structural rewrites are possible». It was: the keyboard
    // refused an answer that kept under half of the words of a text of 8 words or more, and wrote the raw text.

    @Test
    fun `P0-65 the owner's five rewrites take the place of the held words as the server answered them, the list on its lines`() {
        val examples = listOf(
            "سلام، اممم، می‌خواستم بگم، می‌خواستم بگم فردا جلسه داریم." to "سلام، می‌خواستم بگم فردا جلسه داریم.",
            "جلسه فردا ساعت سه، نه ببخشید ساعت چهار برگزار می‌شه." to "جلسه فردا ساعت چهار برگزار می‌شه.",
            "به علی بگو بیاد، نه اصلاً علی رو ول کن، به محمد بگو بیاد." to "به محمد بگو بیاد.",
            "سه تا کار داریم. یک بررسی لاگ‌ها، دو اصلاح باگ‌ها، سه انتشار نسخه جدید." to "سه تا کار داریم:\n\n۱. بررسی لاگ‌ها\n۲. اصلاح باگ‌ها\n۳. انتشار نسخه جدید",
            "خیلی ممنونم ازت، اموجی قلب." to "خیلی ممنونم ازت ❤️",
        )
        for ((spoken, written) in examples) {
            field.appReplace("")
            settle()
            answer = written
            speak(spoken)
            stop()
            untilDone()
            assertEquals(written, field.value)
            assertEquals("", held)
            assertTrue("what was said is in recent dictations", spoken in recent)
        }
    }

    @Test
    fun `P0-66 an answer in other words than the person's is still not written - the held words are let go as said`() {
        val spoken = "به علی بگو بیاد، نه اصلاً علی رو ول کن، به محمد بگو بیاد."
        answer = "باشه، حتماً این کار رو انجام می‌دم."
        speak(spoken)
        stop()
        untilDone()
        assertEquals(spoken, field.value)
        assertEquals("", held)
    }

    // ---- «مرتب کن», «برگردان» and the word restore on the long text ---------------------------------------------------

    private val bar get() = kb.topBar.view
    private val names get() = kb.buttons(bar).map(kb::name)
    private val ai = tr("هوش مصنوعی میرزا", "Mirza AI")
    private val tidyName = tr("مرتب کن", "Tidy")
    private val undo = tr("برگردان", "Undo")
    private val use = tr("بگذار", "Use it")
    private val no = tr("نه", "No")

    /** The long dictation is in the field as raw text; the person goes to the keys and opens the «میرزا» row. */
    private fun openRow() {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        field.appReplace(raw, cursor = 0)
        kb.idle(500)
        kb.tap(bar, ai)
    }

    private fun cursorAt(offset: Int) {
        field.setSelection(offset, offset)
        kb.idle(500)
    }

    @Test
    fun `P0-12 «مرتب کن» on the long text, then «برگردان» - the whole raw text is back`() {
        openRow()
        answer = cleaned
        kb.tap(bar, tidyName)
        kb.waitFor("the tidy text") { settle(); field.value != raw }
        assertEquals(cleaned, field.value)
        kb.idle(500)
        kb.tap(bar, undo)
        settle()
        assertEquals(raw, field.value)
    }

    @Test
    fun `P0-13 «مرتب کن» on the long text, one word restored, then «برگردان» - the whole raw text is back`() {
        openRow()
        answer = cleaned
        kb.tap(bar, tidyName)
        kb.waitFor("the tidy text") { settle(); field.value != raw }
        kb.idle(500)
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
        kb.pick("علي")
        assertEquals("only that word changed", "علي" + cleaned.drop(3), field.value)
        cursorAt(0)
        kb.tap(bar, ai)
        kb.tap(bar, undo)
        settle()
        assertEquals(raw, field.value)
    }

    @Test
    fun `P0-14 a «مرتب کن» answer cut short is never written by itself - it is offered, and «نه» keeps the text`() {
        openRow()
        answer = cut
        kb.tap(bar, tidyName)
        kb.waitFor("the offer") { settle(); use in names }
        assertEquals("nothing written yet", raw, field.value)
        assertTrue("the review page shows", kb.rewritePanel.isShowing)
        kb.tap(bar, no)
        settle()
        assertEquals(raw, field.value)
        assertFalse(kb.rewritePanel.isShowing)
    }

    // P0 review 1, finding 6: an empty answer is a failure, never a proposal («بگذار» would erase the text).
    @Test
    fun `P0-21 a blank «مرتب کن» answer is not offered - the row says it did not work and the text stays`() {
        openRow()
        answer = "  "
        kb.tap(bar, tidyName)
        val failed = ServerActionState.messageOf(ServerActionState.Outcome.SERVER_ERROR)
        fun saysFailed() = kb.views(bar).any { (it as? android.widget.TextView)?.text?.toString() == failed }
        kb.waitFor("the end of the request") { settle(); use in names || saysFailed() }
        assertTrue("the row says it failed", saysFailed())
        assertFalse("no proposal", use in names)
        assertFalse(kb.rewritePanel.isShowing)
        assertEquals(raw, field.value)
    }

    @Test
    fun `P0-15 the person takes the short answer with «بگذار», and «برگردان» gives the whole raw text back`() {
        openRow()
        answer = cut
        kb.tap(bar, tidyName)
        kb.waitFor("the offer") { settle(); use in names }
        kb.tap(bar, use)
        kb.waitFor("the short text") { settle(); field.value == cut }
        kb.idle(500)
        kb.tap(bar, undo)
        settle()
        assertEquals(raw, field.value)
    }

    @Test
    fun `P0-16 the app reports a shorter text than it holds - «مرتب کن» and «برگردان» never remove the part they did not read`() {
        openRow()
        val seen = raw.indexOf(" علي", 1_000) // the app shares only this much of its text
        field.readLimit = seen
        answer = cleaned.take(cleaned.indexOf(" علی", 1_000))
        kb.tap(bar, tidyName)
        kb.waitFor("the tidy text") { settle(); field.value != raw }
        kb.idle(500)
        assertTrue("the part the app did not share is untouched", field.value.endsWith(raw.substring(seen)))
        val tidied = field.value
        field.readLimit = seen / 2 // now it shares even less: «برگردان» cannot be sure of the field
        if (undo in names) kb.tap(bar, undo)
        settle()
        assertEquals("nothing removed", tidied, field.value)
    }

    // ---- Owner, 28 Nov ----

    /**
     * "In tidy mode I wanted to go on quickly and it got stuck; I tapped Enter and my underlined text was wiped and an
     * Enter came in its place. Enter must accept what is there and go on; I do not want the tidy."
     */
    @Test
    fun `Enter during the tidy keeps the words as said, adds the line, and the late tidy changes nothing`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = "سلام، خوبی؟"
        speak("سلام خوبی")
        stop()
        kb.tap(kb.voiceView, tr("ابزارهای بیشتر", "More tools"))
        kb.tap(kb.voiceView, tr("اینتر", "Enter"))
        settle()
        assertTrue("the words are kept: «${field.value}»", field.value.startsWith("سلام خوبی"))
        assertTrue("the microphone offers a new dictation: $buttons", startName in buttons)
        val after = field.value
        hold!!.countDown()
        Thread.sleep(300)
        settle()
        assertEquals("the tidy that came late writes nothing", after, field.value)
        assertTrue("kept in the recent dictations: $recent", "سلام خوبی" in recent)
    }

    /** "While it records, the button blinks very softly, every two seconds: it is alive, something is happening." */
    @Test
    fun `the microphone blinks softly while it records and stops blinking after`() {
        speak("یک دو سه")
        assertTrue("it blinks while it records", panel.micBlinking)
        // The fade itself is an animator (checked on the emulator); here: it never hides the button.
        val mic = kb.buttons(kb.voiceView).first { kb.name(it) == stopName }
        repeat(4) {
            shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(VoicePanel.MIC_BLINK_MS / 4))
            assertTrue("never gone: ${mic.alpha}", mic.alpha >= 0.4f)
        }
        stop()
        untilDone()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(VoicePanel.MIC_BLINK_MS))
        assertFalse("no blink after the recording", panel.micBlinking)
        assertEquals("whole again after the recording", 1f, kb.buttons(kb.voiceView).first { kb.name(it) == startName }.alpha)
    }

    /** Owner, 28 Nov: "I tapped record, text was written, then I tapped backspace and it locked; nothing else worked." */
    @Test
    fun `backspace while recording keeps the words, deletes one letter, and the dictation stops rewriting the field`() {
        speak("سلام خوبی")
        backspace()
        assertEquals("one letter gone, the rest stays", "سلام خوب", field.value)
        assertTrue("a new dictation is offered: $buttons", startName in buttons)
        link?.onMessage(ServerMessage.Final("سلام خوبی چطوری"))
        settle()
        assertEquals("later words do not come back over the edit", "سلام خوب", field.value)
        backspace()
        assertEquals("the next backspace works too", "سلام خو", field.value)
    }

    /** A finger on the voice screen's backspace, down and up (it acts on the touch, not on a click). */
    private fun backspace() {
        val key = kb.buttons(kb.voiceView).last { kb.name(it) == tr("پاک کردن", "Delete") }
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val t = android.os.SystemClock.uptimeMillis()
            key.dispatchTouchEvent(android.view.MotionEvent.obtain(t, t, action, 5f, 5f, 0))
        }
        settle()
    }

    /** Owner, 28 Nov (screenshot of Telegram): "I tapped send, and it wrote the text again." */
    @Test
    fun `the app sends and clears the field while recording - the text is not written again`() {
        speak("ساعت سه کجا باشم")
        field.appReplace("") // the chat app sent the message and emptied its field
        settle()
        link?.onMessage(ServerMessage.Final("ساعت سه کجا باشم دیگه"))
        settle()
        assertEquals("the field stays empty", "", field.value)
        assertTrue("a new dictation is offered: $buttons", startName in buttons)
        assertTrue("the words are kept: $recent", recent.any { "ساعت سه کجا باشم" in it })
    }

    /** Owner, 28 Nov: "I left voice mode for the keys while it tidied; it then wrote in the middle of what I typed." */
    @Test
    fun `going to the keys during the tidy keeps the words as said and the late tidy writes nothing`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = "سلام، خوبی؟"
        speak("سلام خوبی")
        stop()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        settle()
        assertEquals("the words as said", "سلام خوبی", field.value)
        kb.type(" من")
        val typed = field.value
        hold!!.countDown()
        Thread.sleep(300)
        settle()
        assertEquals("nothing written into what was typed", typed, field.value)
    }
    /**
     * Owner, 29 Nov: «در حال ارسال صدا» was written in the app's text box, and it stayed there after an error. A waiting
     * note is the keyboard's, never the person's words: it is shown on the voice screen only, and an error leaves the
     * field as it was. The voice screen draws each state as the dictation passes through it.
     */
    @Test
    fun `a waiting note is never written into the field, and an error after it leaves the field as it was`() {
        val render = VoicePanel::class.java.getDeclaredMethod("render", DictationState::class.java).apply { isAccessible = true }
        for (note in listOf(DictationController.SENDING_AUDIO, DictationController.CONNECTING_AFTER_RELEASE)) {
            field.appReplace("سلام ")
            settle()
            render.invoke(panel, DictationState.Finishing(note))
            settle()
            assertEquals("while «$note» shows", "سلام ", field.value)
            render.invoke(panel, DictationState.Failed("اینترنت قطع است"))
            settle()
            assertEquals("after the error", "سلام ", field.value)
            assertFalse("«$note» is not kept as a dictation", recent.any { note in it })
        }
    }

    // ---- Owner, 4 Dec: the app took the live text (sent) or the input changed: the result is not typed again ----------

    /** The keyboard hears the send while the cleanup is awaited: the cleaned text goes to Recent Dictations only. */
    @Test
    fun `sent while the cleanup is awaited - the cleaned text is not typed again, and recent dictations has it`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.appReplace("") // Telegram: Send clears the field
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("nothing typed into the emptied field", "", field.value)
        assertTrue("the cleaned text is in recent dictations", cleaned in recent)
        assertTrue(raw in recent)
    }

    /** Owner's report: the server's partial text kept arriving while the end was awaited, and the field got it back. */
    @Test
    fun `sent while the end is awaited - a later server text does not put the live text back`() {
        answer = cleaned
        speak()
        kb.tap(kb.voiceView, stopName) // Finishing: the recogniser's end has not come yet
        settle()
        field.appReplace("")
        settle()
        link!!.onMessage(ServerMessage.Final("")) // the server's next word-free update: the screen is drawn again
        settle()
        assertEquals("nothing typed back into the emptied field", "", field.value)
        link!!.onMessage(ServerMessage.Finished("tr1"))
        untilDone()
        assertEquals("still nothing typed", "", field.value)
        assertTrue(cleaned in recent)
    }

    /** The app does not share its text (no extracted text): it reports the composing text gone, so nothing is written. */
    @Test
    fun `sent without the app sharing its text - the cleaned text is not typed again`() {
        field.nullSelection = true // the app's read of its text gives null
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.appReplace("")
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("", field.value)
        assertTrue(cleaned in recent)
    }

    /** The null branch of the final text's place: the app shares no text and the live text was not sent, so it is replaced. */
    @Test
    fun `no send, the app does not share its text - the cleaned text replaces the live text`() {
        field.nullSelection = true
        dictateWhile { }
        assertEquals(cleaned, field.value)
        assertTrue(cleaned in recent)
    }

    /** The field was emptied, but the keyboard never heard of it: the final text finds nothing to replace. */
    @Test
    fun `field emptied without the keyboard hearing it - the cleaned text is not written`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        field.holdReports = true
        field.appReplace("")
        field.dropHeldReports()
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("", field.value)
        assertTrue(cleaned in recent)
    }

    /** The person moved to another field while the cleanup was awaited: the old field keeps what it has, the new one gets nothing. */
    @Test
    fun `another field while the cleanup is awaited - the cleaned text goes to recent dictations, not to the new field`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        stop()
        val other = FakeField(kb.service)
        kb.im.startInput(other, kb.textField())
        settle()
        assertTrue("the keyboard now writes to the new field", kb.service.currentInputConnection === other)
        hold!!.countDown()
        untilDone()
        assertEquals("the new field gets nothing", "", other.value)
        assertEquals("the old field keeps the words as said", raw, field.value)
        assertTrue("the cleaned text is in recent dictations", cleaned in recent)
    }

    /** The person moved to another field while the words are still being said: the words stay in recent dictations only. */
    @Test
    fun `another field while the person speaks - the words go to recent dictations, not to the new field`() {
        hold = java.util.concurrent.CountDownLatch(1)
        answer = cleaned
        speak()
        val other = FakeField(kb.service)
        kb.im.startInput(other, kb.textField())
        settle()
        assertTrue("the keyboard now writes to the new field", kb.service.currentInputConnection === other)
        link!!.onMessage(ServerMessage.Final("جملهٔ آخر"))
        link!!.onMessage(ServerMessage.Finished("tr1")) // the recogniser ends after the person moved on
        settle()
        hold!!.countDown()
        untilDone()
        assertEquals("the new field gets nothing", "", other.value)
        assertTrue("the words are in recent dictations", raw in recent)
    }

    // ---- Review of 4 Dec: the keyboard closed, the app settled the words, or the same field restarted its input ---------

    /**
     * Review, finding 1: the person let go and hid the keyboard before the recogniser's last words. The words stay in
     * the field once; the later words join them there (owner, 17 Dec 2026), and the failed cleanup writes nothing more.
     */
    @Test
    fun `the keyboard closes while the end is awaited - later words and a cleanup error leave the words in the field once`() {
        answer = null
        speak("سلام خوبی")
        kb.tap(kb.voiceView, stopName) // Finishing: the recogniser's end has not come yet
        settle()
        kb.service.onFinishInputView(true)
        settle()
        link!!.onMessage(ServerMessage.Final(" چطوری"))
        settle()
        // Owner, 17 Dec 2026: the field is as it was left, so the words that come after the stop show in it at once.
        assertEquals("the later words take the place of the words, never beside them", "سلام خوبی چطوری", field.value)
        link!!.onMessage(ServerMessage.Finished("tr1"))
        untilDone()
        assertEquals("one cleanup call", 1, cleanups.get())
        assertEquals("the whole text is in the field once", "سلام خوبی چطوری", field.value)
        assertTrue("the whole text is in recent dictations: $recent", "سلام خوبی چطوری" in recent)
    }

    /** The app settled the live text by itself while the end was awaited: the recogniser's later words take its place. */
    @Test
    fun `the app settles the words while the end is awaited - later words replace them, never beside them`() {
        answer = null
        speak("سلام خوبی")
        kb.tap(kb.voiceView, stopName)
        settle()
        field.finishComposingText() // the app ends the composing text; the words stay
        settle()
        link!!.onMessage(ServerMessage.Final(" چطوری"))
        settle()
        // Owner, 17 Dec 2026: the words were written at release; later words take their place as they come.
        assertEquals("سلام خوبی چطوری", field.value)
        link!!.onMessage(ServerMessage.Finished("tr1"))
        untilDone()
        assertEquals("سلام خوبی چطوری", field.value)
    }

    /** The app restarts its input as a chat app does on a text change: the words are settled, and the cursor report comes late. */
    private fun appRestartsInput() {
        field.holdReports = true
        field.finishComposingText()
        kb.im.restartInput(field, kb.textField())
        field.releaseReports()
        settle()
    }

    /** Review, finding 3: a chat app restarts its input on every text change; that is not the person moving on. */
    @Test
    fun `the same field restarts its input while the person speaks - the dictation goes on and the words are there once`() {
        answer = "سلام، خوبی؟ چطوری؟"
        speak("سلام خوبی")
        appRestartsInput()
        assertTrue("still listening: $buttons", stopName in buttons)
        link!!.onMessage(ServerMessage.Final(" چطوری"))
        settle()
        assertEquals("the later words go on from the words in the field", "سلام خوبی چطوری", field.value)
        appRestartsInput()
        stop()
        untilDone()
        assertEquals("the cleaned text takes the place of the words", "سلام، خوبی؟ چطوری؟", field.value)
    }

    @Test
    fun `the same field restarts its input while the cleanup is awaited - the cleaned text still takes the place of the words`() {
        dictateWhile { appRestartsInput() }
        assertEquals(cleaned, field.value)
    }

    /** A chat app that uses one text box for the next chat: the input restarts and the words are gone from the field. */
    @Test
    fun `the same field restarts its input without the words - the dictation ends and nothing more is written`() {
        speak("سلام خوبی")
        field.holdReports = true
        field.appReplace("")
        field.dropHeldReports()
        kb.im.restartInput(field, kb.textField())
        settle()
        link!!.onMessage(ServerMessage.Final(" چطوری"))
        settle()
        assertEquals("nothing is written into the restarted field", "", field.value)
        assertTrue("a new dictation is offered: $buttons", startName in buttons)
        assertTrue("the words are in recent dictations: $recent", "سلام خوبی" in recent)
    }

    // ---- Review 2 of 4 Dec: an input restart with nothing of the dictation in the field is not the person moving on ----

    @Test
    fun `the same field restarts its input before the first words - the dictation goes on and is written`() {
        answer = "سلام، خوبی؟"
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        link!!.onMessage(ServerMessage.Progress(HEARD_ALL)) // the server says it heard the audio (15 Dec 2026)
        settle()
        kb.im.restartInput(field, kb.textField())
        settle()
        assertTrue("still listening: $buttons", stopName in buttons)
        link!!.onMessage(ServerMessage.Final("سلام خوبی"))
        settle()
        assertEquals("the words show in the field", "سلام خوبی", field.value)
        stop()
        untilDone()
        assertEquals("سلام، خوبی؟", field.value)
    }

    /** The words are shown in the panel only (the voice keyboard's way): a restart of the same field takes nothing of theirs. */
    @Test
    fun `the same field restarts its input while the words are in the panel only - the dictation goes on and is written`() {
        AppIdentity.liveTextInField = false
        answer = "سلام، خوبی؟"
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        link!!.onMessage(ServerMessage.Progress(HEARD_ALL)) // the server says it heard the audio (15 Dec 2026)
        link!!.onMessage(ServerMessage.Final("سلام خوبی"))
        settle()
        assertEquals("nothing in the field yet", "", field.value)
        kb.im.restartInput(field, kb.textField())
        settle()
        assertTrue("still listening: $buttons", stopName in buttons)
        stop()
        untilDone()
        assertEquals("سلام، خوبی؟", field.value)
    }

    /**
     * The words were settled by an input restart after release. It was a cancel taken back; owner, 14 Dec 2026: the
     * words are written at release and no cancel is offered, so they are in the field once.
     */
    @Test
    fun `the same field restarts its input after release - the words are in the field once`() {
        app.getmirza.qalam.Prefs(context).cleanupEnabled = false
        try {
            speak("سلام خوبی")
            kb.tap(kb.voiceView, stopName)
            appRestartsInput()
            assertFalse("no cancel: $buttons", cancelName in buttons)
            link!!.onMessage(ServerMessage.Finished("tr1"))
            untilDone()
            assertEquals("سلام خوبی", field.value)
        } finally {
            app.getmirza.qalam.Prefs(context).cleanupEnabled = true
        }
    }

    /**
     * The person cancelled the wait, the input restarted with the words gone from the field, and the cancel was taken
     * back: the text is kept only. The panel says so, and nothing is noted as written offline.
     */
    @Test
    fun `a text kept back after an input restart - the panel says it was not written, and no offline note is made`() {
        var offlineNotes = 0
        val before = panel.offlineWritten
        panel.offlineWritten = { offlineNotes++ }
        panel.openLink = { listener, _, _, _ ->
            link = listener
            object : RealtimeSession() { // the phone's own engine
                override val onDevice: Boolean get() = true
                override val model get() = app.getmirza.qalam.OfflineModelInfo("test-fa", "fa")
                override fun sendAudio(buffer: ByteArray, length: Int) = Unit
                override fun queuedBytes(): Long = 0
                override fun end() = Unit
                override fun cancel() = Unit
            }
        }
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.cleanupEnabled = false
        try {
            speak("سلام خوبی")
            kb.tap(kb.voiceView, stopName) // Finishing: the engine's end has not come yet
            val button = kb.buttons(kb.voiceView).first { kb.name(it) == cancelName }
            button.performClick() // cancelled; it can be taken back for a second
            field.holdReports = true
            field.appReplace("") // the app cleared its text box, and the keyboard hears only of the restart
            field.dropHeldReports()
            kb.im.restartInput(field, kb.textField())
            link!!.onMessage(ServerMessage.Finished(null))
            shadowOf(android.os.Looper.getMainLooper()).idle()
            button.performClick() // the cancel is taken back: the text heard would be written now
            settle()
            assertEquals("nothing is written into the restarted field", "", field.value)
            assertTrue("the words are in recent dictations: $recent", recent.any { "سلام خوبی" in it })
            assertEquals("never silent", notWritten, status)
            assertEquals("nothing was written, so nothing is noted as written offline", 0, offlineNotes)
        } finally {
            prefs.cleanupEnabled = true
            panel.offlineWritten = before
        }
    }

    /** The person changed the words before the phone's text came: it finds no place, so nothing is noted as written offline. */
    @Test
    fun `the final text of the phone's engine finds no place - no offline note is made`() {
        var offlineNotes = 0
        val before = panel.offlineWritten
        panel.offlineWritten = { offlineNotes++ }
        panel.openLink = { listener, _, _, _ ->
            link = listener
            object : RealtimeSession() { // the phone's own engine
                override val onDevice: Boolean get() = true
                override val model get() = app.getmirza.qalam.OfflineModelInfo("test-fa", "fa")
                override fun sendAudio(buffer: ByteArray, length: Int) = Unit
                override fun queuedBytes(): Long = 0
                override fun end() = Unit
                override fun cancel() = Unit
            }
        }
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.cleanupEnabled = false
        try {
            speak("سلام خوبی")
            kb.tap(kb.voiceView, stopName)
            field.holdReports = true
            field.appReplace("سلام") // the person changed the words, and the keyboard has not heard of it
            field.dropHeldReports()
            link!!.onMessage(ServerMessage.Finished(null))
            untilDone()
            assertEquals("the field keeps what the person made of it", "سلام", field.value)
            assertEquals("nothing was written, so nothing is noted as written offline", 0, offlineNotes)
        } finally {
            prefs.cleanupEnabled = true
            panel.offlineWritten = before
        }
    }

    // ---- Owner, 4 Dec: cleanup always runs in the fast mode; a stored «دقیق» choice is ignored --------------------------

    @Test
    fun `cleanup always asks for the speed mode, also when the stored choice was accuracy`() {
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.cleanupMode = "accuracy"
        assertEquals("speed", prefs.cleanupMode)
        dictate(cleaned)
        assertEquals(listOf("speed"), cleanupModes.toList())
    }

    // ---- Owner, 4 Dec: no internet at the start: one short line in the panel --------------------------------------------

    private fun setEngineFlag(name: String, on: Boolean) =
        DictationEngines::class.java.getDeclaredField(name).apply { isAccessible = true }.setBoolean(null, on)

    @Test
    fun `no internet with the offline model on the phone - the panel says it is written offline`() {
        setEngineFlag("lastNoInternet", true)
        setEngineFlag("lastWasOffline", true)
        kb.tap(kb.voiceView, startName)
        settle()
        assertEquals(NoInternet.offlineWritten(), status)
    }

    /**
     * Review, finding 5: the real engine choice, with no flag set by hand. The phone reports no working internet and the
     * offline model's files are on the phone: the phone's engine is picked and the panel says so. The engine itself is
     * not run (a test has no model): its session is closed as soon as it is picked.
     */
    @Test
    fun `no internet with the offline model on the phone - the real engine choice picks the phone and the panel says so`() {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) // joined, but nothing answers
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        val spec = app.getmirza.qalam.OfflineModels.current(context)
        val made = mutableListOf(java.io.File(context.filesDir, spec.dir))
        spec.runtime.requiredFiles.forEach { java.io.File(made[0], it).apply { parentFile?.mkdirs() }.writeText("x") }
        if (spec.runtime.needsPack) {
            val pack = app.getmirza.qalam.EnginePack.dir(context).also { made += it; it.mkdirs() }
            listOf(app.getmirza.qalam.EnginePack.JAR, app.getmirza.qalam.EnginePack.LIB).forEach { java.io.File(pack, it).writeText("x") }
        }
        try {
            val quiet = object : RealtimeListener {
                override fun onOpen() = Unit
                override fun onMessage(message: ServerMessage) = Unit
                override fun onFailure(error: Throwable) = Unit
                override fun onClosed() = Unit
            }
            var picked: RealtimeSession? = null
            panel.openLink = { _, languages, attempt, terms ->
                picked = realLink(quiet, languages, attempt, terms).also { it.cancel() }
                Link()
            }
            kb.tap(kb.voiceView, startName)
            settle()
            assertTrue("the phone's engine is picked: $picked", picked?.onDevice == true)
            assertEquals(NoInternet.offlineWritten(), status)
        } finally {
            made.forEach { it.deleteRecursively() }
        }
    }

    @Test
    fun `no internet and no offline model - the panel says what to do`() {
        setEngineFlag("lastNoInternet", true)
        setEngineFlag("lastWasOffline", false)
        kb.tap(kb.voiceView, startName)
        settle()
        assertEquals(NoInternet.needsModel(), status)
    }

    // ---- Owner, 22 Dec 2026: words written in the field must not go and come back while the person speaks -----------

    /** One message of the link, and the field after it. */
    private fun fieldAfter(message: ServerMessage): String {
        link!!.onMessage(message)
        settle()
        return field.value
    }

    private fun startLive() {
        kb.tap(kb.voiceView, startName)
        link!!.onOpen()
        link!!.onMessage(ServerMessage.Progress(HEARD_ALL))
        settle()
    }

    @Test
    fun `P0-70 one answer of the recogniser, a final and a partial message - the field never loses its last words between them`() {
        startLive()
        val first = "علی امروز عصر میاد"
        val seen = listOf(
            fieldAfter(ServerMessage.Partial(first)),
            // One answer: two words are final now, the others are still open and one more came.
            fieldAfter(ServerMessage.Final("علی امروز ")),
            fieldAfter(ServerMessage.Partial("عصر میاد خونه")),
        )
        assertEquals(listOf(first, first, "علی امروز عصر میاد خونه"), seen)
        assertEquals("one underlined text", "علی امروز عصر میاد خونه", held)
    }

    @Test
    fun `P0-71 last words gone for one answer stay in the field, gone in two answers they are taken out, and the stop writes the end text once`() {
        answer = "علی امروز عصر میاد."
        startLive()
        val seen = listOf(
            fieldAfter(ServerMessage.Partial("علی امروز عصر میاد خونه")),
            fieldAfter(ServerMessage.Partial("علی امروز")),
            fieldAfter(ServerMessage.Partial("علی امروز عصر میاد خونه ما")),
            fieldAfter(ServerMessage.Partial("علی امروز عصر")),
            fieldAfter(ServerMessage.Partial("علی امروز عصر")),
            fieldAfter(ServerMessage.Partial("علی امروز عصر میاد پیش ما")),
            fieldAfter(ServerMessage.Partial("علی امروز عصر میاد")),
        )
        assertEquals(
            listOf(
                "علی امروز عصر میاد خونه",
                "علی امروز عصر میاد خونه",
                "علی امروز عصر میاد خونه ما",
                "علی امروز عصر میاد خونه ما",
                "علی امروز عصر",
                "علی امروز عصر میاد پیش ما",
                "علی امروز عصر میاد پیش ما",
            ),
            seen,
        )
        kb.tap(kb.voiceView, stopName)
        settle()
        assertEquals("the stop takes nothing out", "علی امروز عصر میاد پیش ما", field.value)
        link!!.onMessage(ServerMessage.Final("علی امروز عصر میاد."))
        finished()
        untilDone()
        assertEquals("the end text, once", "علی امروز عصر میاد.", field.value)
        assertEquals("", held)
    }

    @Test
    fun `P0-72 an app that tells no cursor - a tidied text that only adds to the end is written without deleting the words`() {
        answer = "$raw."
        field.nullSelection = true
        speak()
        stopOnly()
        val before = field.deletedBefore
        finished()
        untilDone()
        assertEquals("$raw.", field.value)
        assertEquals("nothing of the words was deleted and typed again", 0, field.deletedBefore - before)
        assertEquals("", held)
    }
}

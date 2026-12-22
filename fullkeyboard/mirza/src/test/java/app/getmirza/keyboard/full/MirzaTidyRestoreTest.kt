package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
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
 * V2 (spec ص۴, principle 3; owner: "no change without a way back, at word level"): after «مرتب کن» each word the server
 * changed offers the person's own word when the cursor is on it, one tap restores only that word, and «برگردان» puts
 * the exact text back, also after some words were restored. The real service on a fake field; a local stand-in
 * server answers the cleanup (no sign-in needed).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTidyRestoreTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: HttpServer
    /** What the stand-in server answers for the next cleanup. */
    private var answer = ""
    /** When set, the stand-in server waits for it before it answers (the person acts while the request runs). */
    @Volatile private var gate: java.util.concurrent.CountDownLatch? = null

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            ex.requestBody.readBytes()
            gate?.await(10, java.util.concurrent.TimeUnit.SECONDS)
            val body = org.json.JSONObject().put("text", answer).put("uid", "t1").toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.apiBase = "http://127.0.0.1:${server.address.port}"
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    @After
    fun tearDown() {
        kb.stop()
        server.stop(0)
    }

    private val bar get() = kb.topBar.view

    /** The person's text is in the field (dictated or typed earlier); the server will tidy it to [tidy]. */
    private fun tidy(raw: String, tidy: String) {
        field.appReplace(raw, cursor = 0) // the cursor at the start: the bar shows its buttons
        kb.idle()
        answer = tidy
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(bar, tr("مرتب کن", "Tidy"))
        kb.waitFor("the tidy text") { shadowOf(android.os.Looper.getMainLooper()).idle(); field.value != raw }
        assertEquals(tidy, field.value)
        kb.idle(500)
    }

    private fun cursorAt(offset: Int) {
        field.setSelection(offset, offset)
        kb.idle(500)
    }

    /**
     * «برگردان» in the open «میرزا» row; when the row has closed, as a person does: the cursor off any word (the bar
     * shows its buttons), the «میرزا» row, then «برگردان».
     */
    private fun restoreAll() {
        if (runCatching { kb.tap(bar, tr("برگردان", "Undo")) }.isSuccess) return kb.idle()
        cursorAt(0)
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(bar, tr("برگردان", "Undo"))
        kb.idle()
    }

    private val raw = "علي می خوام فردا بیام"
    private val cleaned = "علی می‌خوام فردا بیام."

    @Test
    fun `the cursor on a changed word offers the spoken word and one tap restores only that word`() {
        tidy(raw, cleaned)
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
        kb.pick("علي")
        assertEquals("علي می‌خوام فردا بیام.", field.value)
        assertEquals("cursor after the restored word", 3, field.cursor)
        cursorAt(6)
        assertTrue("strip: ${kb.service.strip()}", "می خوام" in kb.service.strip())
        kb.pick("می خوام")
        assertEquals("علي می خوام فردا بیام.", field.value)
        assertEquals("cursor after the restored words", 11, field.cursor)
    }

    /** V2b (emulator, PR #81): letters typed at the end after «مرتب کن» must keep the earlier tidy words. */
    @Test
    fun `V2b-1 typing at the end after the tidy keeps the earlier changed words`() {
        tidy(raw, cleaned)
        cursorAt(cleaned.length)
        kb.type("سلامم")
        assertEquals(cleaned + "سلامم", field.value)
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        kb.pick("علي")
        assertEquals("علي می‌خوام فردا بیام.سلامم", field.value)
    }

    /** V2b, as on the emulator: the whole text selected, «مرتب کن», then letters typed where the cursor is left. */
    private fun tidySelectedThenType(afterTidy: () -> Unit = {}, mode: () -> Unit = {}) {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        mode()
        field.setSelection(0, raw.length)
        kb.idle(500)
        tidyNow(cleaned)
        assertEquals(cleaned, field.value)
        afterTidy()
        val at = field.cursor
        kb.type("سلامم")
        val typed = cleaned.substring(0, at) + "سلامم" + cleaned.substring(at)
        assertEquals(typed, field.value)
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        kb.pick("علي")
        kb.idle(1_000) // a field that ignores the range replacement gets the checked write after the wait
        assertEquals("علي" + typed.substring(3), field.value)
    }

    @Test
    fun `V2b-2 a selected text tidied, then typing - the earlier changed words stay`() = tidySelectedThenType()

    @Test
    fun `V2b-2 the same in a Compose-like field`() = tidySelectedThenType { field.deferEdits = true }

    @Test
    fun `V2b-2 the same in a field that ignores the range replacement`() = tidySelectedThenType { field.ignoreReplaceText = true }

    @Test
    fun `V2b-2 the same in a field that applies edits one read late`() = tidySelectedThenType(afterTidy = { field.applyAfterRead = false }) { field.deferEdits = true; field.applyAfterRead = true }

    /** The emulator case (26 Nov): a 3,600-character field; before V2b the word comparison gave up and kept no records. */
    @Test
    fun `V2b-3 a long field - after the tidy and typing at the end the first changed word restores`() {
        val filler = " سلام".repeat(700)
        tidy(raw + filler, cleaned + filler)
        assertTrue(field.value.length in 3_500..4_000)
        cursorAt(field.value.length)
        kb.type("سلامم")
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        kb.pick("علي")
        assertEquals("علي می‌خوام فردا بیام." + filler + "سلامم", field.value)
    }

    @Test
    fun `the last word, at the very end of the field, restores alone too`() {
        tidy(raw, cleaned)
        cursorAt(cleaned.length - 2) // inside «بیام.»
        assertTrue("strip: ${kb.service.strip()}", "بیام" in kb.service.strip())
        kb.pick("بیام")
        assertEquals("علی می‌خوام فردا بیام", field.value)
        assertEquals("cursor after the restored word", field.value.length, field.cursor)
    }

    @Test
    fun `«برگردان» after a restored word gives the exact text back`() {
        tidy(raw, cleaned)
        cursorAt(6)
        kb.pick("می خوام")
        assertEquals("علی می خوام فردا بیام.", field.value)
        restoreAll()
        assertEquals(raw, field.value)
        assertEquals("cursor at the end of the restored text", raw.length, field.cursor)
        cursorAt(6)
        assertFalse("used up: ${kb.service.strip()}", "می خوام" in kb.service.strip())
    }

    @Test
    fun `«برگردان» right after the tidy gives the exact text back, spaces too`() {
        val spaced = "علي  رفت\nخونه"
        tidy(spaced, "علی رفت خانه.")
        restoreAll()
        assertEquals(spaced, field.value)
    }

    @Test
    fun `«برگردان» puts a long text back too`() {
        val long = (1..700).joinToString(" ") { "علي$it" } // about 5,000 characters, past the own-word read limit
        tidy(long, long.replace("علي", "علی") + ".")
        restoreAll()
        assertEquals(long, field.value)
    }

    @Test
    fun `a word the server left as it was offers nothing`() {
        tidy(raw, cleaned)
        cursorAt(14) // inside «فردا»
        val strip = kb.service.strip()
        assertFalse("strip: $strip", strip.any { it == "علي" || it == "می خوام" || it == "بیام" })
    }

    @Test
    fun `a tidied selection keeps its place - a word and the whole stretch restore there`() {
        val before = "اول. "
        field.appReplace(before + "علي رفت")
        kb.idle()
        field.setSelection(before.length, before.length + "علي رفت".length)
        kb.idle()
        answer = "علی رفت."
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(bar, tr("مرتب کن", "Tidy"))
        kb.waitFor("the tidy text") { shadowOf(android.os.Looper.getMainLooper()).idle(); field.value == "اول. علی رفت." }
        kb.idle(500)
        cursorAt(before.length + 1)
        kb.pick("علي")
        assertEquals("اول. علي رفت.", field.value)
        restoreAll()
        assertEquals("اول. علي رفت", field.value)
    }

    @Test
    fun `an app change after the tidy - nothing is offered and «برگردان» leaves the text`() {
        tidy(raw, cleaned)
        field.appReplace("متن دیگر " + cleaned)
        kb.idle(500)
        cursorAt(10)
        assertFalse("strip: ${kb.service.strip()}", "علي" in kb.service.strip())
        restoreAll()
        assertEquals("متن دیگر " + cleaned, field.value)
    }

    @Test
    fun `a restored tidy word teaches the typing nothing`() {
        tidy(raw, cleaned)
        cursorAt(1)
        kb.pick("علي")
        TestRxSchedulers.drainAllTasks()
        kb.idle()
        assertFalse("not learned", kb.service.knows("علي"))
    }

    // ---- V2 review 1 (findings 1–6): if the place is not sure, nothing changes and nothing is offered ----

    private fun status(): List<String> = kb.views(bar).filterIsInstance<android.widget.TextView>().map { it.text.toString() }

    private val running = MirzaPrivacy.TIDY_RUNNING

    /** Taps «مرتب کن» on what the field holds now and waits for the answer to be handled. */
    private fun tidyNow(tidy: String, meanwhile: () -> Unit = {}) {
        answer = tidy
        gate = java.util.concurrent.CountDownLatch(1)
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.tap(bar, tr("مرتب کن", "Tidy"))
        meanwhile()
        gate?.countDown()
        kb.waitFor("the answer") { shadowOf(android.os.Looper.getMainLooper()).idle(); running !in status() }
        kb.idle(500)
    }

    private fun offered(word: String) = word in kb.service.strip()

    /** Finding 1: the same text put before the tidy text: «برگردان» must not write into the new copy. */
    @Test
    fun `R1-1 «برگردان» refuses when the field is not exactly as the keyboard left it`() {
        tidy("علي", "علی")
        field.appReplace("علی علی", cursor = 0)
        kb.idle(500)
        runCatching { restoreAll() }
        assertEquals("علی علی", field.value)
    }

    @Test
    fun `R1-1 after a single restore, a copy put before the text - «برگردان» leaves the field`() {
        tidy("علي رفت", "علی رفت.")
        cursorAt(1)
        kb.pick("علي")
        assertEquals("علي رفت.", field.value)
        field.appReplace("علي رفت. علي رفت.", cursor = 0)
        kb.idle(500)
        runCatching { restoreAll() }
        assertEquals("علي رفت. علي رفت.", field.value)
    }

    @Test
    fun `R1-1 exact «برگردان» after several restores that change the length`() {
        val raw = "من خب رفتم علي خونه"
        tidy(raw, "من رفتم علی خانه.")
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("من خب"))
        kb.pick("من خب")
        assertEquals("من خب رفتم علی خانه.", field.value)
        cursorAt(16)
        assertTrue("strip: ${kb.service.strip()}", offered("خونه"))
        kb.pick("خونه")
        assertEquals("من خب رفتم علی خونه", field.value)
        restoreAll()
        assertEquals(raw, field.value)
    }

    /** Finding 2: the app removes the changed word and delays its report; the untouched copy now sits at its place. */
    @Test
    fun `R1-2 a delayed report and a duplicate word - the tap restores nothing`() {
        tidy("علي علی", "علی علی")
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        field.holdReports = true
        field.appReplace("علی", cursor = 1)
        kb.pick("علي")
        assertEquals("علی", field.value)
        field.releaseReports()
        kb.idle()
        assertEquals("علی", field.value)
    }

    @Test
    fun `R1-2 a chip made stale by a report writes nothing when tapped`() {
        tidy(raw, cleaned)
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        field.appReplace("ب$cleaned", cursor = 1) // the cursor stays where it was
        kb.idle(500)
        if (offered("علي")) kb.pick("علي")
        assertEquals("ب$cleaned", field.value)
    }

    /** Finding 3: the request's text and range are kept; a new selection meanwhile does not move the write. */
    @Test
    fun `R1-3 a selection changed while the request runs - the tidy text goes where it was asked`() {
        field.appReplace("علي و علي", cursor = 0)
        kb.idle()
        field.setSelection(0, 3)
        kb.idle()
        tidyNow("علی") { field.setSelection(6, 9); kb.idle() }
        assertEquals("علی و علي", field.value)
    }

    @Test
    fun `R1-3 a refused selection never puts the tidy text at the cursor`() {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        field.failSelection = true
        tidyNow(cleaned)
        assertTrue("field: ${field.value}", field.value == raw || field.value == cleaned)
    }

    @Test
    fun `R1-3 a refused write changes nothing and arms no «برگردان»`() {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        field.failReplaceText = true
        field.failSelection = true
        tidyNow(cleaned)
        assertEquals(raw, field.value)
        assertFalse("status: ${status()}", "مرتب شد" in status())
        assertFalse("no «برگردان»", kb.buttons(bar).any { kb.name(it) == tr("برگردان", "Undo") })
    }

    @Test
    fun `R1-3 a slice of the field is never taken as the whole field`() {
        val before = "اول. "
        field.appReplace(before + raw, cursor = 0)
        kb.idle()
        field.extractedFrom = before.length
        tidyNow(cleaned)
        assertEquals(before + raw, field.value)
    }

    /** The checked write without a range replacement (Android 13 and older): the selection and the commit must hold. */
    @Test
    fun `R1-3 the checked whole-field write without a range replacement writes exactly the range or nothing`() {
        field.appReplace("علي و علي", cursor = 0)
        kb.idle()
        val read = { field.selection.let { (a, b) -> FieldSnapshot(field.value, a, b) } }
        fun write() = MirzaRangeEdit.replaceInField(field, "علي و علي", 0, 3, "علی", rangeReplace = false, read = read)
        field.failSelection = true
        assertEquals(MirzaRangeEdit.FieldResult.NOT_WRITTEN, write())
        field.failSelection = false
        field.selectionShift = 6
        assertEquals(MirzaRangeEdit.FieldResult.NOT_WRITTEN, write())
        field.selectionShift = 0
        field.failCommit = true
        assertEquals(MirzaRangeEdit.FieldResult.NOT_WRITTEN, write())
        field.failCommit = false
        assertEquals("علي و علي", field.value)
        assertEquals(0, field.batchDepth)
        assertEquals(MirzaRangeEdit.FieldResult.VERIFIED, write())
        assertEquals("علی و علي", field.value)
        assertEquals("other text: nothing", MirzaRangeEdit.FieldResult.NOT_WRITTEN, write())
        assertEquals(0, field.batchDepth)
    }

    /** Finding 4: no extra read of the whole field on a cursor move, unless the cursor is on a changed word. */
    @Test
    fun `R1-4 a cursor move onto an unchanged word costs no extra whole-field read`() {
        tidy(raw, cleaned)
        val reads = field.extractedReads
        cursorAt(14) // inside «فردا»
        // Two selection reports (one whole-field read each, R1), the engine's own cursor read and, while the AI row is
        // open, its empty-field check (20 Dec); the end check of every restart added one more before the fix.
        assertTrue("reads: ${field.extractedReads - reads}", field.extractedReads - reads <= 4)
    }

    @Test
    fun `R1-4 a clipped read never proves the field ends after a changed word`() {
        field.appReplace("علي رفتها", cursor = 0)
        kb.idle()
        field.setSelection(0, 7)
        kb.idle()
        field.readLimit = 8 // the app shares only «علي رفته» / «علی رفت.»
        tidyNow("علی رفت.")
        cursorAt(6)
        if (offered("رفت")) kb.pick("رفت") // the engine may show the word itself; the own word must not restore
        assertTrue("field: ${field.value}", field.value.endsWith(".ها") || field.value == "علي رفتها")
    }

    /** Finding 6: private mode keeps nothing of the text: «برگردان» ends when it starts. */
    @Test
    fun `R1-6 private mode ends «برگردان»`() {
        tidy(raw, cleaned)
        kb.service.privateMode(true)
        runCatching { restoreAll() }
        assertEquals(cleaned, field.value)
        kb.service.privateMode(false)
        runCatching { restoreAll() }
        assertEquals(cleaned, field.value)
    }

    // ---- V2 review 2 ----

    /** A: a Compose text field applies the batch's edits only when it closes and reads answer the old text meanwhile. */
    @Test
    fun `R2-A in a Compose-like field «مرتب کن», a word restore and «برگردان» all work`() {
        field.deferEdits = true
        tidy(raw, cleaned)
        assertTrue("status: ${status()}", "مرتب شد" in status())
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        kb.pick("علي")
        assertEquals("علي می‌خوام فردا بیام.", field.value)
        restoreAll()
        assertEquals(raw, field.value)
    }

    @Test
    fun `R2-A in a Compose-like field without a range replacement the tidy text goes exactly in place`() {
        field.appReplace("علي و علي", cursor = 0)
        kb.idle()
        field.deferEdits = true
        val read = { field.selection.let { (a, b) -> FieldSnapshot(field.value, a, b) } }
        val result = MirzaRangeEdit.replaceInField(field, "علي و علي", 6, 9, "علی", rangeReplace = false, read = read)
        assertEquals("علي و علی", field.value)
        assertEquals(MirzaRangeEdit.FieldResult.VERIFIED, result)
        assertEquals(0, field.batchDepth)
    }

    /** B: a field that changes what it is given (a WebView's no-break spaces): the tidy text is kept and «برگردان» works. */
    @Test
    fun `R2-B a field that normalises the tidy text - «برگردان» still gives the text back`() {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        field.nbspSpaces = true
        tidyNow(cleaned)
        assertEquals(cleaned.replace(' ', '\u00A0'), field.value)
        assertTrue("status: ${status()}", "مرتب شد" in status())
        field.nbspSpaces = false
        restoreAll()
        assertEquals(raw, field.value)
    }

    /** C: a word at the end of a clipped read is offered only when the field really ends there. */
    @Test
    fun `R2-C a clipped read and letters after the word - the tap never glues the word to them`() {
        tidy(raw, cleaned)
        field.appReplace(cleaned + "ها", cursor = 0) // the app adds letters right after «بیام.»
        kb.idle(500)
        field.surroundingAfterLimit = 2 // from the cursor inside «بیام.» the app shares «م.» only
        cursorAt(cleaned.length - 2) // inside «بیام.»
        // The strip may show the engine's own suggestion «بیام» for the word at the cursor; the own word must not restore.
        if (offered("بیام")) kb.pick("بیام")
        assertFalse("glued: ${field.value}", field.value.contains("بیامها"))
    }

    /** Seen on the emulator (Chrome, Android 15): a web field refuses the one-call range replacement. */
    @Test
    fun `R2-A an app that refuses the range replacement gets the checked select-and-commit write`() {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        field.failReplaceText = true
        tidyNow(cleaned)
        assertEquals(cleaned, field.value)
        assertTrue("status: ${status()}", "مرتب شد" in status())
        restoreAll()
        kb.idle(1_000) // the fallback write comes after the wait
        assertEquals(raw, field.value)
    }

    /** Seen on the emulator (Chrome, Android 15): the range replacement answers true and changes nothing. */
    @Test
    fun `R2-A an app that ignores the range replacement gets the checked select-and-commit write`() {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        field.ignoreReplaceText = true
        tidyNow(cleaned)
        assertEquals(cleaned, field.value)
        assertTrue("status: ${status()}", "مرتب شد" in status())
        cursorAt(1)
        kb.pick("علي")
        kb.idle(1_000) // the fallback write comes after the wait
        assertEquals("علي می‌خوام فردا بیام.", field.value)
        restoreAll()
        kb.idle(1_000) // the fallback write comes after the wait
        assertEquals(raw, field.value)
    }

    // ---- Final review: a field that applies the edit one read later (older Compose, value/onValueChange) ----

    private fun lateField() {
        field.deferEdits = true
        field.applyAfterRead = true
    }

    @Test
    fun `R3 a field that shows the edit one read later - «مرتب کن» writes once, never twice`() {
        field.appReplace(raw, cursor = 0)
        kb.idle()
        lateField()
        tidyNow(cleaned)
        kb.idle(1_000) // past the wait: no second write comes
        assertEquals(cleaned, field.value)
        assertTrue("status: ${status()}", "مرتب شد" in status())
    }

    @Test
    fun `R3 a field that shows the edit one read later - a word restore writes once`() {
        tidy(raw, cleaned)
        lateField()
        cursorAt(1)
        assertTrue("strip: ${kb.service.strip()}", offered("علي"))
        kb.pick("علي")
        kb.idle(1_000)
        assertEquals("علي می‌خوام فردا بیام.", field.value)
        // The restore was seen as written, so «برگردان» still knows the text and gives back the exact original.
        restoreAll()
        kb.idle(1_000)
        assertEquals(raw, field.value)
    }

    @Test
    fun `R3 a field that shows the edit one read later - «برگردان» writes once and gives the exact text`() {
        tidy(raw, cleaned)
        lateField()
        restoreAll()
        kb.idle(1_000)
        assertEquals(raw, field.value)
        assertTrue("status: ${status()}", "متن قبلی برگشت" in status())
    }

    /** Private mode while a «برگردان» waits for an app that ignores the range replacement: no fallback write. */
    @Test
    fun `R3 private mode during the wait - the person's text is not written`() {
        tidy(raw, cleaned)
        field.ignoreReplaceText = true
        restoreAll()
        kb.service.privateMode(true)
        kb.idle(1_000)
        assertEquals(cleaned, field.value)
    }
}

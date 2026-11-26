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

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            ex.requestBody.readBytes()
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
}

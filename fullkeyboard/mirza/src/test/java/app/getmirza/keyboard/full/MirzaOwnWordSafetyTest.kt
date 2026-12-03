package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Wave 2b review of «my own word» (O-1, O-2, O-3) and of the one rule for edits the person did not type (X-1): the
 * keyboard never offers or makes a change on a word it did not change. The real service on a fake field; the app's
 * own edits are the fake field's `appReplace`, sent the way an app sends them.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOwnWordSafetyTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        kb.start(mapOf("teh" to "the", "تهارن" to "تهران"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
    }

    @After
    fun tearDown() = kb.stop()

    private fun write(vararg words: String) = words.forEach { kb.type(it); kb.space() }

    private fun cursorAt(offset: Int) {
        field.setSelection(offset, offset)
        kb.idle(500)
    }

    /** Time passes, as between typing and the next thing a person does in the app. */
    private fun later() = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    private fun strip() = kb.service.strip()

    /** Nothing offers the typed word; a tap on any strip word that is the typed word would change nothing here. */
    private fun assertNothingOffered(typed: String, at: Int) {
        cursorAt(at)
        assertFalse("strip at $at: ${strip()}", typed in strip())
    }

    // ---- O-1: an edit the keyboard did not make ----

    @Test
    fun `O-1 the app removing an earlier identical word never puts the correction on the word typed as it is`() {
        write("teh", "the")
        assertEquals("the the ", field.value)
        later()
        field.appReplace("the ", cursor = 4) // the app (its undo, a cut) removes the first word
        kb.idle()
        assertNothingOffered("teh", 1)
        assertEquals("the ", field.value)
    }

    /** Review R1: the app's change comes at once after a key (a rich editor normalizing, its undo): no time window. */
    @Test
    fun `R1 an app change right after a keystroke is not taken for the keyboard's own`() {
        write("teh", "the")
        assertEquals("the the ", field.value)
        field.appReplace("the ", cursor = 4) // no time passes
        kb.idle()
        assertNothingOffered("teh", 1)
        assertEquals("the ", field.value)
    }

    @Test
    fun `R1 the app rearranging words with the same length drops the record`() {
        write("teh", "dog", "the")
        assertEquals("the dog the ", field.value)
        later()
        field.appReplace("the the dog ")
        kb.idle()
        assertNothingOffered("teh", 1)
    }

    @Test
    fun `R1 a word typed later and a cursor move keep the record`() {
        write("teh", "dog")
        kb.type("ca")
        kb.backspace()
        kb.type("at")
        kb.space()
        later()
        cursorAt(1)
        assertTrue("strip ${strip()}", "teh" in strip())
        kb.pick("teh")
        assertEquals("teh dog cat ", field.value)
    }

    /** Review R3: Android's content-permission check compares the app's connection with the keyboard's. */
    @Test
    fun `R3 the framework accessor gives the app's own connection`() {
        assertTrue(kb.service.currentInputConnection === field)
    }

    @Test
    fun `O-1 the app deleting text before the corrected word in persian drops the record`() {
        write("تهارن", "تهران")
        later()
        field.appReplace("تهران ", cursor = 6)
        kb.idle()
        assertNothingOffered("تهارن", 2)
        assertEquals("تهران ", field.value)
    }

    @Test
    fun `O-1 a plain cursor move keeps the offer and the restore changes only that word`() {
        write("تهارن", "را")
        later()
        cursorAt(2)
        assertTrue("strip ${strip()}", "تهارن" in strip())
        kb.pick("تهارن")
        assertEquals("تهارن را ", field.value)
    }

    @Test
    fun `O-1 a letter outside the 16-bit range joined to the word means it does not stand alone`() {
        val words = MirzaOwnWords()
        val bold = String(Character.toChars(0x1D400)) // MATHEMATICAL BOLD CAPITAL A, a letter
        words.record("teh", "the", bold.length, 1)
        assertNull(words.at(MirzaOwnWords.Field("${bold}the ", 0, bold.length + 1, bold.length + 1, false), 1))
        words.record("teh", "the", 0, 2)
        assertNull(words.at(MirzaOwnWords.Field("the$bold", 0, 1, 1, false), 2))
        assertEquals("teh", words.at(MirzaOwnWords.Field("the ", 0, 1, 1, false), 2)?.typed)
    }

    @Test
    fun `O-1 a word the reply ends on is not offered, the field may go on`() {
        val words = MirzaOwnWords()
        words.record("teh", "the", 0, 1)
        assertNull(words.at(MirzaOwnWords.Field("the", 0, 1, 1, toFieldEnd = false), 1))
    }

    // ---- O-2: private mode and the backspace restore ----

    @Test
    fun `O-2 turning private mode on drops the typed words, also after it is off again`() {
        write("تهارن", "را")
        cursorAt(2)
        assertTrue("strip ${strip()}", "تهارن" in strip())
        kb.service.privateMode(true)
        kb.idle()
        assertFalse("the strip forgot it: ${strip()}", "تهارن" in strip())
        assertEquals("تهران را ", field.value)
        kb.service.privateMode(false)
        assertNothingOffered("تهارن", 2)
    }

    @Test
    fun `O-2 a backspace restore uses the record up`() {
        write("تهارن")
        assertEquals("تهران ", field.value)
        kb.backspace()
        assertEquals("تهارن", field.value)
        val ownWords = MirzaFullKeyboardService::class.java.getDeclaredField("ownWords").apply { isAccessible = true }.get(kb.service) as MirzaOwnWords
        assertTrue("no record left for the restored word", ownWords.isEmpty)
    }

    // ---- O-3, X-1: every edit the person did not type, with a cursor report that is late ----

    /** «تهران تهران »: the first one corrected from «تهارن», the second typed as it is; the app moved the cursor to the
     * start and its report has not come yet. */
    private fun twoWordsCursorAtStartUnreported() {
        write("تهارن", "تهران")
        assertEquals("تهران تهران ", field.value)
        later()
        field.holdReports = true
        field.setSelection(0, 0)
    }

    private fun copy(text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", text))
        kb.idle()
    }

    @Test
    fun `X-1 O-3 a paste before the corrected word never makes the pasted word restorable`() {
        twoWordsCursorAtStartUnreported()
        copy("تهران ")
        kb.buttons(kb.topBar.view).first { kb.name(it).startsWith("چسباندن") }.performClick()
        field.releaseReports()
        kb.idle()
        assertEquals("تهران تهران تهران ", field.value)
        assertNothingOffered("تهارن", 2)
        assertEquals("تهران تهران تهران ", field.value)
    }

    @Test
    fun `X-1 a paste in the field's digit shape before the corrected word drops the record`() {
        twoWordsCursorAtStartUnreported()
        copy("12 ")
        val choices = kb.buttons(kb.topBar.view).filter { kb.name(it).startsWith("چسباندن") }
        assertTrue("a digit choice: ${choices.map(kb::name)}", choices.any { "۱۲" in kb.name(it) })
        choices.first { "۱۲" in kb.name(it) }.performClick()
        field.releaseReports()
        kb.idle()
        assertEquals("۱۲ تهران تهران ", field.value)
        assertNothingOffered("تهارن", 5)
    }

    @Test
    fun `X-1 an emoji before the corrected word drops the record`() {
        twoWordsCursorAtStartUnreported()
        val panel = kb.emojiPanel
        @Suppress("UNCHECKED_CAST")
        val onEmoji = MirzaEmojiPanel::class.java.getDeclaredField("onEmoji").apply { isAccessible = true }.get(panel) as (String) -> Unit
        onEmoji("😀")
        field.releaseReports()
        kb.idle()
        assertTrue(field.value, field.value.startsWith("😀"))
        assertNothingOffered("تهارن", 4)
    }

    @Test
    fun `X-1 O-3 a digit conversion after the corrected word keeps it restorable at its place, before it drops it`() {
        write("تهارن")
        kb.type("۱۲")
        kb.space()
        assertEquals("تهران ۱۲ ", field.value)
        later()
        field.setSelection(6, 8)
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, tr("عدد لاتین", "Latin digits"))
        assertEquals("تهران 12 ", field.value)
        // The engine takes the first cursor report after the conversion for its own and shows no strip; the next tap does.
        cursorAt(2)
        cursorAt(field.value.length)
        cursorAt(2)
        assertTrue("an edit after the word keeps it: ${strip()}", "تهارن" in strip())
        kb.pick("تهارن")
        assertEquals("only that word", "تهارن 12 ", field.value)
    }

    @Test
    fun `R11 a digit conversion before the corrected word drops it`() {
        kb.type("۱۲")
        kb.space()
        write("تهارن", "را")
        assertEquals("۱۲ تهران را ", field.value)
        later()
        field.setSelection(0, 2)
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, tr("عدد لاتین", "Latin digits"))
        assertEquals("12 تهران را ", field.value)
        assertNothingOffered("تهارن", 5)
        assertEquals("12 تهران را ", field.value)
    }

    // ---- R4: the writes that went around beforeKeyboardEdit ----

    @Test
    fun `R4 the engine's paste key ends the typed state and the records`() {
        write("تهارن", "را")
        kb.press(com.anysoftkeyboard.api.KeyCodes.CLIPBOARD_PASTE)
        kb.idle()
        assertNothingOffered("تهارن", 2)
    }

    @Test
    fun `R4 text from onText before the corrected word drops the record`() {
        twoWordsCursorAtStartUnreported()
        kb.service.onText(null, "تهران ")
        field.releaseReports()
        kb.idle()
        assertEquals("تهران تهران تهران ", field.value)
        assertNothingOffered("تهارن", 2)
    }

    @Test
    fun `R4 a dictation result that comes after going back to the keys drops the records`() {
        write("تهارن", "را")
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service)
        panel.javaClass.getDeclaredMethod("commit", String::class.java).apply { isAccessible = true }.invoke(panel, "سلام ")
        kb.idle()
        assertEquals("تهران را سلام ", field.value)
        assertNothingOffered("تهارن", 2)
    }

    @Test
    fun `X-1 voice mode drops the records`() {
        write("تهارن", "را")
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertNothingOffered("تهارن", 2)
    }

    @Test
    fun `X-1 «مرتب کن» and «برگردان» drop the records`() {
        val tidy = "تهران را دیدم."
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            ex.requestBody.readBytes()
            val answer = org.json.JSONObject().put("text", tidy).put("uid", "t1").toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, answer.size.toLong())
            ex.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            val prefs = app.getmirza.qalam.Prefs(context)
            prefs.apiBase = "http://127.0.0.1:${server.address.port}"
            fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
            prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)

            write("تهارن", "را", "دیدم")
            val typed = field.value
            val bar = kb.topBar.view
            kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
            kb.tap(bar, tr("مرتب کن", "Tidy"))
            kb.waitFor("the tidy text") { shadowOf(android.os.Looper.getMainLooper()).idle(); field.value == tidy }
            val ownWords = MirzaFullKeyboardService::class.java.getDeclaredField("ownWords").apply { isAccessible = true }.get(kb.service) as MirzaOwnWords
            // V2 (spec principle 3, owner: after the cleanup each changed word is restorable alone): the tidy text is
            // written again, so no typed correction is kept; the only records are the tidy's own word changes.
            @Suppress("UNCHECKED_CAST")
            val records = MirzaOwnWords::class.java.getDeclaredField("changes").apply { isAccessible = true }.get(ownWords) as List<MirzaOwnWords.Change>
            assertTrue("the tidy text is written again: no typed record: $records", records.all { it.tidy && it.typed != "تهارن" })
            kb.tap(bar, tr("برگردان", "Undo"))
            assertEquals(typed, field.value)
            assertNothingOffered("تهارن", 2)
            assertTrue(kb.views(bar).filterIsInstance<TextView>().isNotEmpty())
        } finally {
            server.stop(0)
        }
    }
}

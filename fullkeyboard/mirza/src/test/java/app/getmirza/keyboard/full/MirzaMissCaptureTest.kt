package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationPorts
import app.getmirza.qalam.TextOrigin
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The misses through the real keyboard (owner, 1 Jan 2027; keyboard/WORD_REPORTING.md): each of the kinds is caught
 * where the person meets it, nothing is caught without the misses notice accepted, in private mode or in a field
 * that is not ordinary text, and a build for the public (no misses reporter) does no work at all.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaMissCaptureTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** What reached the network: (address, body). */
    private val sent = mutableListOf<Pair<String, String>>()
    private val tasks = ArrayDeque<Runnable>()

    private fun reporter(path: String) = WordReporter("https://$path.example.test", { tasks.addLast(it) }, { url, body -> sent += url to body; true }, batch = 1, path = path).apply {
        consented = true
        reportId = "test"
    }

    @Before
    fun setUp() {
        MirzaWordReports.reporter = reporter("events")
        MirzaWordReports.misses = reporter("misses")
        kb.start(emptyMap())
        kb.attachWindow() // the first open is the voice screen
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaWordReports.reporter = null
        MirzaWordReports.misses = null
        MirzaWordReports.setOn(context, true)
    }

    private fun toKeys() {
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
        kb.idle(500)
    }

    /** The misses that reached the network, one JSON object each. */
    private fun misses(): List<JSONObject> {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        return sent.filter { it.first.endsWith("/misses") }.flatMap { (_, body) ->
            val events = JSONObject(body).getJSONArray("events")
            List(events.length()) { events.getJSONObject(it) }
        }
    }

    private fun deliver(text: String) {
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service)
        val controller = panel.javaClass.getDeclaredField("controller").apply { isAccessible = true }.get(panel)
        val ports = controller.javaClass.getDeclaredField("ports").apply { isAccessible = true }.get(controller) as DictationPorts
        ports.commit(text, TextOrigin.SERVER)
        kb.idle()
    }

    private fun open(info: EditorInfo.() -> Unit) {
        kb.im.restartInput(field, kb.textField().apply(info))
        kb.idle()
        if (!kb.service.keysShown()) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
    }

    // ---- no_offer ----

    @Test
    fun `a word typed to its end that the bar never offered is a miss, a word it offered is not`() {
        toKeys()
        kb.type("سلام") // in the test word list: the bar offers it while it is typed
        kb.space()
        assertEquals(emptyList<String>(), misses().map { it.toString() })
        kb.type("سیمان") // the bar offers «سیم», a shipped word, on the way
        kb.space()
        val miss = misses().single()
        assertEquals("no_offer", miss.getString("kind"))
        assertEquals("سیمان", miss.getString("word"))
        assertEquals(5, miss.getInt("letters"))
        assertTrue(miss.isNull("offered_at"))
        assertEquals("fa", miss.getString("lang"))
        assertTrue("the bar's words while it was typed: $miss", miss.getJSONArray("strips").length() > 0)
        assertTrue("the correction reports are not touched", sent.none { it.first.endsWith("/events") })
    }

    @Test
    fun `private mode, a password field, the switch off and a build without misses catch nothing`() {
        toKeys()
        kb.service.privateMode(true)
        kb.type("کیانی")
        kb.space()
        kb.service.privateMode(false)
        assertEquals("private mode", 0, misses().size)
        open { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD }
        kb.type("کیانی")
        kb.space()
        open { inputType = EditorInfo.TYPE_CLASS_TEXT; hintText = "شماره شبا" }
        kb.type("کیانی")
        kb.space()
        assertEquals("a password and an IBAN field", 0, misses().size)
        open { }
        MirzaWordReports.misses!!.consented = false
        kb.type("کیانی")
        kb.space()
        MirzaWordReports.misses!!.consented = true
        assertEquals("the switch off", 0, misses().size)
        val trial = MirzaWordReports.misses
        MirzaWordReports.misses = null
        kb.type("کیانی")
        kb.space()
        MirzaWordReports.misses = trial
        assertEquals("a build for the public", 0, misses().size)
        kb.type("کیانی")
        kb.space()
        assertEquals("an ordinary field, all on: caught", 1, misses().size)
    }

    // ---- swipe_fix ----

    @Test
    fun `a swiped word erased and typed again is a swipe read wrong, with the finger's way and the keys`() {
        toKeys()
        kb.swipeReady()
        kb.swipe("سلام")
        val written = field.value.trim()
        kb.backspace() // the whole swiped word goes
        kb.type("کیانی")
        kb.space()
        val fix = misses().single { it.getString("kind") == "swipe_fix" }
        assertEquals(written, fix.getString("written"))
        assertEquals("کیانی", fix.getString("chosen"))
        assertEquals("typed", fix.getString("via"))
        val path = fix.getJSONArray("path")
        assertTrue("points: ${path.length()}", path.length() in 2..64)
        for (i in 0 until path.length()) for (j in 0..1) assertTrue(path.getJSONArray(i).getInt(j) in 0..1000)
        val keys = fix.getJSONArray("keys")
        assertTrue("keys: ${keys.length()}", keys.length() in 20..60)
        val seen = (0 until keys.length()).associate { keys.getJSONArray(it).getString(0) to keys.getJSONArray(it) }
        // The way starts on the first letter's key: the finger and the keys are on one scale.
        val start = path.getJSONArray(0)
        assertTrue("start $start on ${seen["س"]}", kotlin.math.abs(start.getInt(0) - seen.getValue("س").getInt(1)) <= 60 && kotlin.math.abs(start.getInt(1) - seen.getValue("س").getInt(2)) <= 150)
    }

    @Test
    fun `a swiped word that is no shipped word, a contact's name say, sends nothing`() {
        toKeys()
        kb.service.missSendable = { false }
        kb.swipeReady()
        kb.swipe("سلام")
        kb.backspace()
        kb.type("کیانی")
        kb.space()
        assertTrue("no swipe_fix", misses().none { it.getString("kind") == "swipe_fix" })
        assertTrue("no word of the bar", misses().all { !it.has("strips") || it.getJSONArray("strips").length() == 0 })
    }

    @Test
    fun `a swiped word left as it is sends nothing`() {
        toKeys()
        kb.swipeReady()
        kb.swipe("سلام")
        kb.space()
        kb.swipe("سلام")
        kb.space()
        assertEquals(emptyList<String>(), misses().map { it.getString("kind") })
    }

    // ---- voice_fix ----

    @Test
    fun `a dictation changed with the keys is sent when the keyboard closes, digits masked, and not the text around it`() {
        field.appReplace("سلام. ")
        kb.idle()
        deliver("ساعت ۱۰ بیا")
        assertEquals("سلام. ساعت ۱۰ بیا", field.value)
        toKeys()
        kb.backspace()
        kb.type("ی")
        kb.idle(1_000) // a pause: the field is read
        kb.closeAndOpen()
        val fix = misses().single { it.getString("kind") == "voice_fix" }
        assertEquals("ساعت ## بیا", fix.getString("before"))
        assertEquals("ساعت ## بیی", fix.getString("after"))
        assertTrue(fix.getLong("ms") >= 0)
        assertTrue("nothing of the text before it", sent.none { it.second.contains("سلام") })
    }

    @Test
    fun `a dictation left as written, or only written after, sends no voice fix`() {
        deliver("ساعت ده بیا")
        toKeys()
        kb.space()
        kb.type("من")
        kb.space()
        kb.idle(1_000)
        kb.closeAndOpen()
        assertEquals(emptyList<String>(), misses().filter { it.getString("kind") == "voice_fix" }.map { it.toString() })
    }

    // ---- the notice ----

    @Test
    fun `the misses notice comes after the first one, names every item, and only its yes turns them on`() {
        val home = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertFalse("off until the notice is accepted", MirzaWordReports.missesOn(context))
        MirzaWordReports.setOn(context, true) // the first notice is answered
        assertFalse("the first answer does not turn the misses on", MirzaWordReports.misses!!.consented)
        var answered = false
        val card = MirzaWordReports.consentCard(home) { answered = true }!!
        val texts = kb.views(card).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("the misses card: $texts", MirzaWordReports.MISS_CARD_BODY in texts)
        kb.views(card).first { it.contentDescription == MirzaWordReports.MISS_READ }.performClick()
        assertFalse("the card alone turns nothing on", MirzaWordReports.missesOn(context) || answered)
        assertTrue(shadowOf(home).nextStartedActivity.getBooleanExtra(MirzaWordsConsentActivity.MISSES, false))
        kb.views(card).first { it.contentDescription == MirzaWordReports.MORE }.performClick()
        val started = shadowOf(home).nextStartedActivity
        assertTrue(started.getBooleanExtra(MirzaWordsConsentActivity.MISSES, false))
        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java, started).setup().get()
        val notice = kb.views(screen.window.decorView).filterIsInstance<TextView>().joinToString("\n") { it.text.toString() }
        for (item in listOf("هیچ‌وقت پیشنهادش نکرد", "دیر پیشنهاد کرد", "کشیدن انگشت", "مسیر انگشت", "متن دیکته", "چند جمله", "سرور میرزا", "۹۰ روز")) assertTrue(item, item in notice)
        assertFalse("«ـه‌ی», never «ـهٔ»", 'ٔ' in notice + MirzaWordReports.MISS_CARD_BODY + MirzaWordReports.MISS_TITLE)
        kb.views(screen.window.decorView).first { it.contentDescription == MirzaWordReports.DECLINE }.performClick()
        assertFalse(MirzaWordReports.missesOn(context))
        assertTrue("word reports stay as they were", MirzaWordReports.isOn(context) && MirzaWordReports.reporter!!.consented)
        assertFalse(MirzaWordReports.misses!!.consented)
        assertNull("asked once", MirzaWordReports.consentCard(home) {})

        // The switch in «حریم خصوصی» opens the notice again; its yes turns the misses on.
        val page = MirzaPrivacyPage.section(home).view!!
        val switch = kb.views(page).filterIsInstance<ToggleRow>().first { it.contentDescription == MirzaPrivacyPage.MISSES }
        assertFalse(switch.isChecked)
        switch.performClick()
        assertFalse("the switch alone turns nothing on", MirzaWordReports.missesOn(context))
        val again = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java, shadowOf(home).nextStartedActivity).setup().get()
        kb.views(again.window.decorView).first { it.contentDescription == MirzaWordReports.MISS_AGREE }.performClick()
        assertTrue(MirzaWordReports.missesOn(context) && MirzaWordReports.misses!!.consented)
        assertFalse(answered)

        // The word switch off turns the misses off with it; a delete request asks both servers and leaves the misses off.
        MirzaWordReports.setOn(context, false)
        assertFalse(MirzaWordReports.misses!!.consented)
        MirzaWordReports.setOn(context, true)
        assertTrue(MirzaWordReports.misses!!.consented)
        MirzaWordReports.requestDeletion(context)
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
        assertEquals(setOf("https://events.example.test/delete", "https://misses.example.test/delete"), sent.map { it.first }.toSet())
        assertEquals("both under the old id", 1, sent.map { it.second }.toSet().size)
        MirzaWordReports.setOn(context, true)
        assertFalse("after a delete request the misses wait for a new yes", MirzaWordReports.misses!!.consented)
    }

    @Test
    fun `a yes to the misses notice shows on, also for a person who had turned the word reports off`() {
        val home = Robolectric.buildActivity(Activity::class.java).setup().get()
        MirzaWordReports.setOn(context, false)
        val page = MirzaPrivacyPage.section(home).view!!
        val switch = kb.views(page).filterIsInstance<ToggleRow>().first { it.contentDescription == MirzaPrivacyPage.MISSES }
        switch.performClick()
        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java, shadowOf(home).nextStartedActivity).setup().get()
        val notice = kb.views(screen.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("the notice says it turns the word reports on", MirzaWordReports.MISS_NEEDS_WORDS in notice)
        kb.views(screen.window.decorView).first { it.contentDescription == MirzaWordReports.MISS_AGREE }.performClick()
        assertTrue(MirzaWordReports.isOn(context) && MirzaWordReports.missesOn(context))
        assertTrue(MirzaWordReports.misses!!.consented && MirzaWordReports.reporter!!.consented)
    }

    @Test
    fun `a no to the misses notice leaves the word reports off`() {
        val home = Robolectric.buildActivity(Activity::class.java).setup().get()
        MirzaWordReports.setOn(context, false)
        MirzaWordReports.missesSwitchTapped(home, true)
        val screen = Robolectric.buildActivity(MirzaWordsConsentActivity::class.java, shadowOf(home).nextStartedActivity).setup().get()
        kb.views(screen.window.decorView).first { it.contentDescription == MirzaWordReports.DECLINE }.performClick()
        assertFalse(MirzaWordReports.isOn(context) || MirzaWordReports.missesOn(context))
    }

    @Test
    fun `the privacy page has the misses line only where they can be recorded`() {
        assertEquals(1, MirzaPrivacy.lines(wordReports = true, misses = true).size - MirzaPrivacy.lines(wordReports = true).size)
        val line = MirzaPrivacy.lines(wordReports = true, misses = true).last()
        assertEquals(MirzaPrivacy.Where.SERVER, line.where)
        for (item in listOf("پیشنهاد نشد", "کشیدن انگشت", "متن دیکته", "چند جمله")) assertTrue(item, item in line.note)
    }
}

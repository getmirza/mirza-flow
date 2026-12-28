package app.getmirza.keyboard.full

import app.getmirza.qalam.showTail
import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Owner, 27 Nov (on 1.0.25), three reports, each with the real keyboard service on a fake field:
 * 1. "When I swipe the first word, the suggestion bar does not come."
 * 2. "The height still changes in voice mode, with bar and without bar." (rule of 24 Nov: one fixed height)
 * 3. "The buttons I said are not added (Enter, ...)": the voice screen's fixed bottom row.
 *
 * Owner, 27 Nov, second message (O27C): "Space and Enter (the bottom row) are NOT in the normal state. They appear only
 * in the detailed state, after «⋯» is opened. The keyboard key is in the normal state, not in the bottom row", and the
 * normal state has backspace. The tests of report 3 follow that: the row is checked with «⋯» open; its room is kept
 * while it is hidden, so the height and place checks of report 2 hold in every state. [MirzaOwner27cTest] has the
 * tests of the second message itself.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaVoiceFrameTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val keyboard get() = tr("صفحه‌کلید", "Keyboard")
    private val voiceMode get() = tr("حالت صوتی", "Voice mode")
    private val moreTools get() = tr("ابزارهای بیشتر", "More tools")
    private val space get() = tr("فاصله", "Space")
    private val delete get() = tr("پاک کردن", "Delete")
    private val enter get() = tr("اینتر", "Enter")

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaNumberRow.set(context, true)
        setHeight(100)
    }

    private fun setHeight(percent: Int) {
        AnyApplication.prefs(context).getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait).set(percent)
    }

    private fun root() = kb.keysView.parent as FrameLayout

    /** The whole keyboard measured and laid out as the system does it: the full width, as tall as it asks for. */
    private fun height(width: Int = 411, most: Int = 891): Int {
        val root = root()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, width, root.measuredHeight)
        return root.measuredHeight
    }

    /** Top and bottom of [view] inside the voice screen. */
    private fun span(view: View): IntRange {
        var top = view.top
        var p = view.parent as View
        while (p !== kb.voiceView) { top += p.top; p = p.parent as View }
        return top..(top + view.height)
    }

    /** The view of the voice screen with this name, shown or not (the row of space and Enter keeps its room hidden). */
    private fun rowKey(name: String): View =
        kb.views(kb.voiceView).lastOrNull { it.isClickable && kb.name(it) == name } ?: error("no «$name» in the voice screen")

    /** The button of the voice screen with this name. */
    private fun voiceButton(name: String): View =
        kb.buttons(kb.voiceView).lastOrNull { kb.name(it) == name } ?: error("no «$name» on the voice screen: ${kb.buttons(kb.voiceView).map(kb::name)}")

    // ---- 1. The first word swiped in an empty field ----

    @Test
    fun `the first word swiped in an empty field brings its candidates to the bar`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard) // the first open is voice
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("the swiped word is written", "سلام", kb.field.value)
        assertTrue("the strip has the swipe's candidates: ${kb.service.strip()}", "سلام" in kb.service.strip())
        val bar = kb.topBar.view
        assertEquals(
            "the bar shows the candidates, not its buttons: ${kb.buttons(bar).map(kb::name)}",
            android.graphics.Color.TRANSPARENT,
            (bar.background as? android.graphics.drawable.ColorDrawable)?.color,
        )
        assertTrue("no tool button covers them", tr("ایموجی", "Emoji") !in kb.buttons(bar).map(kb::name))
        // A second swiped word shows its candidates as before.
        kb.swipe("سلام")
        assertEquals("سلام سلام", kb.field.value)
        assertEquals(android.graphics.Color.TRANSPARENT, (bar.background as? android.graphics.drawable.ColorDrawable)?.color)
    }

    @Test
    fun `after the swiped first word is deleted the bar shows its buttons again`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        kb.swipeReady()
        val bar = kb.topBar.view
        val emoji = tr("ایموجی", "Emoji")
        assertTrue("empty field: the buttons: ${kb.buttons(bar).map(kb::name)}", emoji in kb.buttons(bar).map(kb::name))
        kb.swipe("سلام")
        assertEquals("سلام", kb.field.value)
        assertTrue("the swiped word's candidates cover the buttons", emoji !in kb.buttons(bar).map(kb::name))
        var presses = 0
        while (kb.field.value.isNotEmpty() && presses++ < 10) kb.backspace()
        assertEquals("the word is deleted", "", kb.field.value)
        assertTrue("the field is empty again: the buttons are back: ${kb.buttons(bar).map(kb::name)}", emoji in kb.buttons(bar).map(kb::name))
        assertTrue(
            "the bar is no longer see-through for candidates",
            (bar.background as? android.graphics.drawable.ColorDrawable)?.color != android.graphics.Color.TRANSPARENT,
        )
    }

    // ---- 2. One fixed height ----

    /** Every state of the voice screen in the field now open; each must have [keys], the height of the keys. */
    private fun assertVoiceStates(keys: Int, where: String) {
        fun same(state: String, open: Boolean) {
            assertEquals("$where, voice $state: the height of the keys", keys, height())
            assertEquals("$where, voice $state: the voice screen fills the frame", keys, kb.voiceView.height)
            // Nothing of the voice screen is cut: the microphone, the top keys and (with «⋯» open) the row are inside it.
            val mic = voiceButton(tr("شروع دیکته", "Start dictation"))
            val shown = listOf(mic, voiceButton(keyboard), voiceButton(moreTools), voiceButton(delete)) +
                if (open) listOf(voiceButton(space), voiceButton(enter)) else emptyList()
            for (view in shown) {
                val at = span(view)
                assertTrue("$where, voice $state: «${kb.name(view)}» at $at is inside 0..$keys", at.first >= 0 && at.last <= keys && view.height > 0)
            }
            // The row's room is kept while it is hidden: the microphone is above it in every state.
            assertTrue("$where, voice $state: the row's room is inside the frame", span(rowKey(enter)).last <= keys)
            assertTrue("$where, voice $state: the microphone is above the bottom row", span(mic).last <= span(rowKey(enter)).first)
        }
        same("as it opens", open = false)
        kb.tap(kb.voiceView, moreTools)
        same("with the tools bar", open = true)
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        assertEquals("$where, voice with a tools page: the height of the keys", keys, height())
        assertTrue("$where: the bottom row stays under a tools page", span(voiceButton(enter)).last <= keys)
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        kb.tap(kb.voiceView, moreTools)
        same("with the tools bar closed again", open = false)
    }

    @Test
    fun `voice has the height of the keys at every height setting, with and without the number row and the tools bar`() {
        for (numberRow in listOf(true, false)) for (percent in MirzaKeyboardHeight.PERCENTS) {
            val where = "number row ${if (numberRow) "on" else "off"}, height $percent%"
            MirzaNumberRow.set(context, numberRow)
            setHeight(percent)
            kb.start() // a new keyboard: the first open is voice, before the keys were ever shown
            val voiceFirst = height()
            kb.tap(kb.voiceView, keyboard)
            val keys = height()
            assertTrue("$where: the keys have a height: $keys", keys > 150)
            assertEquals("$where: voice opened first has the height of the keys", keys, voiceFirst)
            kb.tap(kb.topBar.view, voiceMode)
            assertVoiceStates(keys, where)
            // After a page of the keys (emoji), and with the tools over the suggestions.
            kb.tap(kb.voiceView, keyboard)
            kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
            assertEquals("$where: the emoji page", keys, height())
            kb.tap(kb.topBar.view, voiceMode)
            assertVoiceStates(keys, "$where, after the emoji page")
            kb.tap(kb.voiceView, keyboard)
            assertEquals("$where: the keys again", keys, height())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$where: the symbols", keys, height())
            kb.tap(kb.topBar.view, voiceMode) // left in voice: the next keyboard opens in voice
            kb.stop()
        }
    }

    @Test
    fun `voice has the height of the keys in a password field and a field with no suggestions`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        val keys = height()
        // A password field opens with the keys; the microphone is asked for.
        kb.open(EditorInfo().apply {
            packageName = "ir.bank.mobile"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        })
        assertEquals("password field, keys", keys, height())
        kb.tap(kb.topBar.view, voiceMode)
        assertVoiceStates(keys, "password field")
        // A field that asks for no suggestions, opened in voice.
        kb.open(EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        })
        assertVoiceStates(keys, "field with no suggestions")
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w891dp-h411dp-land-mdpi")
    fun `sideways the voice screen is one row, lower than the keys, and a tools page takes their height`() {
        // Signed in and with the microphone allowed: a notice with its button under the status line makes it taller.
        signIn()
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        kb.start()
        fun now() = height(891, 411)
        val voice = now() // the first open is voice
        kb.tap(kb.voiceView, keyboard)
        val keys = now()
        // The bar and five rows: 241 dp with the 35 dp rows before, 216 with 30 dp.
        assertTrue("sideways: short keys: $keys", keys in 190..225)
        kb.tap(kb.topBar.view, voiceMode)
        assertEquals("the same height as it opened", voice, now())
        assertTrue("voice is much lower than the keys: $voice of $keys", voice <= keys * 7 / 10)
        fun row(state: String) {
            now()
            // The microphone is «شروع دیکته» or, with a dictation under way, «پایان دیکته».
            val mic = kb.buttons(kb.voiceView).map(kb::name).first { it == tr("شروع دیکته", "Start dictation") || it == tr("پایان دیکته", "Stop dictation") }
            val names = listOf(moreTools, mic, space, delete, enter, keyboard)
            val tops = names.map { name ->
                val at = span(voiceButton(name))
                assertTrue("turned, $state: «$name» at $at is inside 0..$voice", at.first >= 0 && at.last <= kb.voiceView.height && at.last > at.first)
                at.first + (at.last - at.first) / 2
            }
            assertEquals("turned, $state: one row", 1, tops.distinct().size)
        }
        row("as it opens")
        kb.tap(kb.voiceView, moreTools)
        assertTrue("turned: the tools bar adds its own row only", now() in (voice + 1)..keys)
        row("with the tools bar")
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        assertEquals("turned: a tools page has the keys' height", keys, now())
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        kb.tap(kb.voiceView, moreTools)
        assertEquals("turned: low again", voice, now())
    }

    private fun signIn() {
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        app.getmirza.qalam.Prefs(context).accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
    }

    /** A system bar of [bottom] dp under the voice screen only: the worst case, the keys' frame does not grow for it. */
    private fun systemBar(bottom: Int) {
        val panel = (kb.voiceView as android.view.ViewGroup).getChildAt(0)
        androidx.core.view.ViewCompat.dispatchApplyWindowInsets(
            panel,
            androidx.core.view.WindowInsetsCompat.Builder()
                .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, bottom))
                .build(),
        )
    }

    /** Top and bottom of [view] as drawn inside the voice screen: a parent drawn smaller moves and shrinks it. */
    private fun drawn(view: View): ClosedFloatingPointRange<Float> {
        var top = 0f
        var bottom = view.height.toFloat()
        var v = view
        while (v !== kb.voiceView) {
            top = v.top + v.pivotY + (top - v.pivotY) * v.scaleY
            bottom = v.top + v.pivotY + (bottom - v.pivotY) * v.scaleY
            v = v.parent as View
        }
        return top..bottom
    }

    private fun status(): android.widget.TextView =
        kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>().first { it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE }

    private fun turn() {
        RuntimeEnvironment.setQualifiers("+w891dp-h411dp-land")
        kb.service.onConfigurationChanged(context.resources.configuration)
        kb.settle()
    }

    @Test
    fun `with a 48 dp system bar under a short keyboard the bottom row stays whole`() {
        MirzaNumberRow.set(context, false)
        setHeight(85)
        for (turned in listOf(false)) {
            val where = if (turned) "turned" else "upright"
            kb.start()
            if (turned) turn()
            val width = if (turned) 891 else 411
            val most = if (turned) 411 else 891
            kb.tap(kb.voiceView, keyboard)
            val keys = height(width, most)
            kb.tap(kb.topBar.view, voiceMode)
            systemBar(48)
            val mic = voiceButton(tr("شروع دیکته", "Start dictation"))
            fun row(state: String, names: List<String>) {
                assertEquals("$where, $state: the height of the keys", keys, height(width, most))
                for (name in names) {
                    val key = voiceButton(name)
                    val at = span(key)
                    assertEquals("$where, $state: «$name» keeps its 48 dp", 48, key.height)
                    assertTrue("$where, $state: «$name» at $at is whole and above the system bar (frame $keys)", at.first >= 0 && at.last <= keys - 48)
                }
            }
            /** The two top keys keep their size, and the row's room stays above the system bar while it is hidden. */
            fun frame(state: String) {
                assertEquals("$where, $state: the height of the keys", keys, height(width, most))
                for (name in listOf(keyboard, moreTools)) {
                    val key = voiceButton(name)
                    val at = span(key)
                    assertEquals("$where, $state: «$name» keeps its 40 dp", 40, key.height)
                    assertTrue("$where, $state: «$name» at $at is whole, at the top", at.first >= 0 && at.last <= span(mic).first)
                }
                assertTrue("$where, $state: the row's room is above the system bar", span(rowKey(enter)).last <= keys - 48)
            }
            fun middle(state: String) {
                val at = drawn(mic)
                val rowTop = span(rowKey(enter)).first
                assertTrue("$where, $state: the microphone at $at is whole, above the row at $rowTop", at.start >= 0f && at.endInclusive <= rowTop)
                assertTrue("$where, $state: the microphone can still be hit: $at", at.endInclusive - at.start >= 32f)
                val text = drawn(status())
                assertTrue("$where, $state: the status at $text (height ${status().height}, line ${status().lineHeight}) has room for a line, above the row at $rowTop", text.start >= 0f && text.endInclusive <= rowTop && status().height >= status().lineHeight)
            }
            frame("as it opens"); middle("as it opens")
            kb.tap(kb.voiceView, moreTools)
            frame("with the tools bar"); row("with the tools bar", listOf(space, enter)); middle("with the tools bar")
            kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
            row("with a tools page", listOf(space, delete, enter))
            kb.stop()
        }
    }

    // Review of alpha62, finding 4: the same, with a long message that comes the real way: a dictation's live words.
    @Test
    fun `a short frame shows the newest words of a long dictation through the real path`() {
        MirzaNumberRow.set(context, false)
        setHeight(85)
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        kb.tap(kb.topBar.view, voiceMode)
        systemBar(48)
        kb.tap(kb.voiceView, moreTools)
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        app.getmirza.qalam.Prefs(context).accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        app.getmirza.qalam.Prefs(context).useOfflineModel = false
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service) as app.getmirza.qalam.VoicePanel
        var link: app.getmirza.qalam.RealtimeListener? = null
        panel.openLink = { listener, _, _, _ -> link = listener; object : app.getmirza.qalam.RealtimeSession() {
            override fun sendAudio(buffer: ByteArray, length: Int) = Unit
            override fun queuedBytes(): Long = 0
            override fun end() = Unit
            override fun cancel() = Unit
        } }
        val audio = java.io.File.createTempFile("mic", ".pcm").apply { writeBytes(ByteArray(3_200)) }
        app.getmirza.qalam.MicRecorder.testInput = audio
        try {
            val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            org.robolectric.Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            org.robolectric.Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
            kb.tap(kb.voiceView, tr("شروع دیکته", "Start dictation"))
            link!!.onOpen()
            val said = "امروز صبح زود بیدار شدم و بعد از صبحانه به اداره رفتم و چند جلسه‌ی طولانی داشتم که تا عصر طول کشید و آخرش خسته شدم"
            link!!.onMessage(app.getmirza.qalam.ServerMessage.Partial(said))
            kb.idle()
            height()
            kb.idle()
            height()
            val status = status()
            val shown = status.text.toString()
            assertTrue("the newest words are the status's end: «$shown»", shown.endsWith("خسته شدم"))
            val layout = status.layout
            assertTrue("the words do not fit the short status (${layout.height} in ${status.height})", layout.height > status.height)
            assertEquals("its end is in view", layout.height - status.height, status.scrollY)
        } finally {
            kb.service.onFinishInputView(true)
            kb.waitFor("the microphone stopped") { Thread.getAllStackTraces().keys.none { it.name == "mirza-mic-test" && it.isAlive } }
            app.getmirza.qalam.MicRecorder.testInput = null
            audio.delete()
        }
    }

    @Test
    fun `a short frame leaves the status its three lines, and its newest words are in view`() {
        MirzaNumberRow.set(context, false)
        setHeight(85)
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        kb.tap(kb.topBar.view, voiceMode)
        systemBar(48)
        kb.tap(kb.voiceView, moreTools)
        val status = status()
        height()
        assertEquals("measuring changes no line setting of the status", 3, status.maxLines)
        assertEquals(3, status.minLines)
        assertTrue("the frame is too short for three lines here: ${status.height} of ${status.lineHeight * 3}", status.height < status.lineHeight * 3)
        // A message of several lines, set as the voice screen sets its status (failures now show a short line and a
        // button in its place, alpha62; long dictated text and notes still go here).
        val long = "یک متن بلند که در سه خط جا نمی‌شود و باید بالا برود تا آخرش دیده شود؛ ".repeat(3) + "پایان پیام."
        status.showTail(long, 3)
        kb.idle()
        height()
        kb.idle()
        height()
        val message = status.text.toString()
        assertTrue("the whole message is the status's text: «$message»", message.endsWith("پایان پیام."))
        val layout = status.layout
        assertTrue("the message does not fit the short status (${layout.height} in ${status.height}), or this test checks nothing", layout.height > status.height)
        assertEquals("its end is in view", layout.height - status.height, status.scrollY)
        assertTrue("and the lines above can be reached", status.canScrollVertically(-1) && status.movementMethod != null)
        assertTrue("the status is no button", status !in kb.buttons(kb.voiceView))
    }

    @Test
    fun `a status that grows in a short frame keeps its newest line in view`() {
        // O27B review 2, follow-up A: the status's size stays fixed while live words grow it from one line to three, so
        // the scroll must follow the text, not only a change of size.
        MirzaNumberRow.set(context, false)
        setHeight(85)
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        kb.tap(kb.topBar.view, voiceMode)
        systemBar(48)
        kb.tap(kb.voiceView, moreTools)
        val status = status()
        height()
        status.text = "یک"
        kb.idle()
        height()
        val size = status.height
        status.text = "سلام، این یک متن زنده است که آن‌قدر بلند می‌شود که در یک خط کوتاه جا نمی‌گیرد و باید به خط‌های پایین برود تا آخرش دیده شود"
        kb.idle()
        height()
        kb.idle()
        assertEquals("the status kept its size, or this test checks nothing", size, status.height)
        val layout = status.layout
        assertTrue("the text does not fit the short status (${layout.height} in ${status.height}), or this test checks nothing", layout.height > status.height)
        assertEquals("its newest line is in view", layout.height - status.height, status.scrollY)
    }

    // ---- 3. The fixed bottom row of the voice screen ----

    private fun field(options: Int, type: Int = EditorInfo.TYPE_CLASS_TEXT) = EditorInfo().apply {
        packageName = "com.example.chat"
        inputType = type
        imeOptions = options
    }

    @Test
    fun `with the three dots open the voice screen has a row of space and enter, and delete joins it under a tools page`() {
        kb.start()
        kb.tap(kb.voiceView, moreTools)
        height()
        val names = listOf(space, enter)
        val row = names.map(::voiceButton)
        assertEquals("one row: ${row.map(::span)}", 1, row.map { span(it).first }.toSet().size)
        assertTrue("under the microphone", span(voiceButton(tr("شروع دیکته", "Start dictation"))).last <= span(row[0]).first)
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        height()
        assertEquals("the same row under a tools page", row, names.map(::voiceButton))
        // The page covers the delete beside the microphone: the row has one.
        assertEquals("delete is in the row under a page", span(row[0]).first, span(voiceButton(delete)).first)
    }

    @Test
    fun `the full keyboard's voice screen has one keyboard key, at the top, and one delete, beside the microphone`() {
        // Owner, 27 Nov, second message: the keyboard key is at the top of the normal state, not in the bottom row, and
        // the normal state has backspace.
        kb.start()
        height()
        fun check(state: String) {
            val names = kb.buttons(kb.voiceView).map(kb::name)
            assertEquals("$state: one way to the keys: $names", 1, names.count { it == keyboard })
            assertEquals("$state: one delete: $names", 1, names.count { it == delete })
        }
        check("normal")
        val micSpan = span(voiceButton(tr("شروع دیکته", "Start dictation")))
        assertTrue("the keyboard key is above the microphone", span(voiceButton(keyboard)).last <= micSpan.first)
        val deleteSpan = span(voiceButton(delete))
        assertTrue("delete is beside the microphone", deleteSpan.first >= micSpan.first && deleteSpan.last <= micSpan.last)
        kb.tap(kb.voiceView, moreTools)
        check("with the tools")
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        check("with a tools page")
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        kb.tap(kb.voiceView, moreTools)
        // The microphone stays in the middle of the screen's width.
        val mic = voiceButton(tr("شروع دیکته", "Start dictation"))
        var left = mic.left
        var p = mic.parent as View
        while (p !== kb.voiceView) { left += p.left; p = p.parent as View }
        assertEquals("the microphone is centred", kb.voiceView.width / 2, left + mic.width / 2)
    }

    @Test
    fun `space and enter on the voice screen write, and enter does the field's action`() {
        kb.start()
        kb.tap(kb.voiceView, moreTools) // space and Enter show with «⋯» open (owner, 27 Nov, second message)
        kb.field.commitText("سلام", 1)
        kb.idle()
        kb.tap(kb.voiceView, space)
        assertEquals("سلام ", kb.field.value)
        // A chat field with «send»: the action, no new line.
        kb.open(field(EditorInfo.IME_ACTION_SEND))
        kb.tap(kb.voiceView, enter)
        assertEquals("send asked once", listOf(EditorInfo.IME_ACTION_SEND), kb.field.editorActions)
        // A note of many lines: a new line, no action.
        kb.field.editorActions.clear()
        val before = kb.field.value
        kb.open(field(EditorInfo.IME_FLAG_NO_ENTER_ACTION, EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE))
        kb.tap(kb.voiceView, enter)
        assertEquals(before + "\n", kb.field.value)
        assertEquals("no action", emptyList<Int>(), kb.field.editorActions)
    }

    /** [drawable] drawn alone, 48 x 48. */
    private fun picture(drawable: android.graphics.drawable.Drawable): List<Int> {
        val bitmap = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 48, 48)
        drawable.draw(android.graphics.Canvas(bitmap))
        return IntArray(48 * 48).also { bitmap.getPixels(it, 0, 48, 0, 0, 48, 48) }.toList()
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `enter on the voice screen shows the picture of the keys' enter for the field's action`() {
        val seen = mutableSetOf<List<Int>>()
        for (action in listOf(EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_GO)) {
            kb.start()
            kb.tap(kb.voiceView, moreTools) // Enter shows with «⋯» open (owner, 27 Nov, second message)
            kb.open(field(action))
            // What the keys' Enter draws in this field: its icon in the state the engine gave it.
            val keys = kb.service.keys().keys.first { it.primaryCode == KeyCodes.ENTER }.icon ?: error("action $action: the keys' enter has no icon")
            val wanted = picture(keys.current)
            assertTrue("action $action: the keys' enter draws something", wanted.any { it != 0 })
            val voice = (voiceButton(enter) as android.widget.ImageView)
            assertEquals("action $action: the same picture as the keys' enter", wanted, picture(voice.drawable))
            assertEquals("action $action: not recoloured", null, voice.colorFilter)
            seen += wanted
            kb.stop()
        }
        assertTrue("the picture follows the field's action (search is not the return arrow)", seen.size > 1)
    }

    @Test
    fun `delete on the voice screen deletes one letter and goes on while held`() {
        kb.start()
        kb.field.commitText("سلام دنیا", 1)
        kb.idle()
        val key = voiceButton(delete)
        fun touch(action: Int) {
            val t = android.os.SystemClock.uptimeMillis()
            val e = android.view.MotionEvent.obtain(t, t, action, 5f, 5f, 0)
            key.dispatchTouchEvent(e)
            e.recycle()
        }
        height()
        // Owner, 27 Nov, second message: backspace is in the normal state, beside the microphone.
        val micSpan = span(voiceButton(tr("شروع دیکته", "Start dictation")))
        assertTrue("beside the microphone", span(key).first >= micSpan.first && span(key).last <= micSpan.last)
        touch(android.view.MotionEvent.ACTION_DOWN)
        touch(android.view.MotionEvent.ACTION_UP)
        kb.idle()
        assertEquals("سلام دنی", kb.field.value)
        touch(android.view.MotionEvent.ACTION_DOWN)
        kb.idle(3000)
        touch(android.view.MotionEvent.ACTION_UP)
        kb.idle()
        assertTrue("held: more than one letter went: «${kb.field.value}»", kb.field.value.length < "سلام دن".length)
    }

    private val long = "یک دو سه چهار پنج شش هفت هشت نه ده ".repeat(8)

    /** Finger down on the row's delete; [then] happens while it is held; nothing more is deleted afterwards. */
    private fun heldDeleteStops(what: String, then: () -> Unit) {
        kb.start()
        kb.field.commitText(long, 1)
        kb.idle()
        val key = voiceButton(delete)
        val t = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, 5f, 5f, 0)
        key.dispatchTouchEvent(down)
        down.recycle()
        kb.idle(1500)
        assertTrue("held: deleting goes on: ${long.length - kb.field.value.length} gone", kb.field.value.length < long.length - 2)
        then()
        val left = kb.field.value
        assertTrue("something is left to delete", left.length > 20)
        kb.idle(5000)
        assertEquals("$what: nothing more is deleted", left, kb.field.value)
    }

    @Test
    fun `delete stops when the finger lifts`() = heldDeleteStops("the finger lifted") {
        val t = android.os.SystemClock.uptimeMillis()
        val up = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_UP, 5f, 5f, 0)
        voiceButton(delete).dispatchTouchEvent(up)
        up.recycle()
        kb.idle()
    }

    @Test
    fun `a held delete stops when the keys are shown with another finger`() = heldDeleteStops("the keys are shown") {
        kb.tap(kb.voiceView, keyboard)
        assertEquals(View.GONE, kb.voiceView.visibility)
    }

    @Test
    fun `a held delete stops when the keyboard closes`() = heldDeleteStops("the keyboard closed") {
        kb.service.onFinishInputView(true)
        kb.idle()
    }

    @Test
    fun `a held delete stops when the voice screen is hidden for a password field`() = heldDeleteStops("a password field opened") {
        kb.open(EditorInfo().apply {
            packageName = "ir.bank.mobile"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        })
        assertEquals("the keys are shown for the password", View.GONE, kb.voiceView.visibility)
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `enter on the open voice screen follows the field when its action changes`() {
        kb.start()
        kb.tap(kb.voiceView, moreTools) // Enter shows with «⋯» open (owner, 27 Nov, second message)
        fun keysPicture() = picture((kb.service.keys().keys.first { it.primaryCode == KeyCodes.ENTER }.icon ?: error("the keys' enter has no icon")).current)
        fun voicePicture() = picture((voiceButton(enter) as android.widget.ImageView).drawable)
        // The same field starts again with another action while the voice screen stays open (restarting).
        kb.service.onStartInputView(field(EditorInfo.IME_ACTION_NONE), true)
        kb.idle()
        val plain = voicePicture()
        assertEquals("no action: the keys' picture", keysPicture(), plain)
        kb.service.onStartInputView(field(EditorInfo.IME_ACTION_SEARCH), true)
        kb.idle()
        assertEquals(View.VISIBLE, kb.voiceView.visibility)
        assertEquals("search, same field restarted: the keys' picture", keysPicture(), voicePicture())
        assertTrue("and it changed", voicePicture() != plain)
        // The keys are shown, the field becomes «done» there, and voice opens again.
        kb.tap(kb.voiceView, keyboard)
        kb.open(field(EditorInfo.IME_ACTION_DONE))
        kb.tap(kb.topBar.view, voiceMode)
        kb.tap(kb.voiceView, moreTools) // back on voice the tools are closed again (owner, 28 Nov)
        assertEquals("done, voice shown again: the keys' picture", keysPicture(), voicePicture())
    }

    @Test
    fun `the letters key of the voice row shows the keys`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        assertEquals(View.GONE, kb.voiceView.visibility)
        assertEquals(View.VISIBLE, kb.keysView.visibility)
        kb.type("م")
        assertEquals("م", kb.field.value)
    }
}

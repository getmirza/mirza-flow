package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.DictationController
import app.getmirza.qalam.DictationState
import app.getmirza.qalam.RecentDictations
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Owner, 27 Nov (work package O27C), each test written from the owner's own words, with the real keyboard service on a
 * fake field:
 * 1. "The voice screen, normal state, shows only: «⋯» and the keyboard key, at the top right and top left; settings;
 *    the microphone; backspace." (Owner, 28 Nov: the two swapped, see MirzaOwner28Test.)
 * 2. "«⋯» opens a bar at the top. Today, when that bar shows, the elements on the screen move. They must not move."
 * 3. "Space and Enter are NOT in the normal state. They appear only in the detailed state, after «⋯» is opened."
 * 4. "The «FA→EN» button: I do not understand it. Remove it from the normal screen; put it inside the «⋯» bar with a
 *    clear Persian label and a one-line explanation the first time."
 * 5. "Make every status text plain and specific."
 * 6. "The system Back (also the side-swipe Back gesture) must close the keyboard."
 * 7. "On first setup only Persian and English are on; Arabic is offered but off."
 * 8. "Persian (and Arabic) letters: no automatic shift at the start of a word or sentence."
 * And owner, 24 Nov (audit F05): the last five dictations are one tap away in the «⋯» bar, under a clear name.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOwner27cTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val dots get() = tr("ابزارهای بیشتر", "More tools")
    private val keyboard get() = tr("صفحه‌کلید", "Keyboard")
    private val settings get() = tr("تنظیمات", "Settings")
    private val mic get() = tr("شروع دیکته", "Start dictation")
    private val delete get() = tr("پاک کردن", "Delete")
    private val space get() = tr("فاصله", "Space")
    private val enter get() = tr("اینتر", "Enter")
    private val voiceMode get() = tr("حالت صوتی", "Voice mode")
    private val english get() = tr("فارسی بگو، انگلیسی بنویس", "Speak Persian, write English")
    /** What the bar shows for it: the whole name does not fit on one line (O27C review 1). */
    private val englishShort get() = tr("انگلیسی بنویس", "Write English")
    private val recent get() = tr("دیکته‌های اخیر", "Recent dictations")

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

    /** The whole keyboard measured and laid out as the system does it; returns its height. */
    private fun layout(): Int {
        val root = kb.keysView.parent as FrameLayout
        root.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, 411, root.measuredHeight)
        return root.measuredHeight
    }

    private fun names() = kb.buttons(kb.voiceView).map(kb::name)

    private fun button(name: String): View =
        kb.buttons(kb.voiceView).lastOrNull { kb.name(it) == name } ?: error("no «$name» on the voice screen: ${names()}")

    /** Where [view] is drawn inside the voice screen: left, top, right, bottom, and how large it is drawn. */
    private fun box(view: View): List<Float> {
        var left = 0f
        var top = 0f
        var right = view.width.toFloat()
        var bottom = view.height.toFloat()
        var v = view
        while (v !== kb.voiceView) {
            left = v.left + v.pivotX + (left - v.pivotX) * v.scaleX
            right = v.left + v.pivotX + (right - v.pivotX) * v.scaleX
            top = v.top + v.pivotY + (top - v.pivotY) * v.scaleY
            bottom = v.top + v.pivotY + (bottom - v.pivotY) * v.scaleY
            v = v.parent as View
        }
        return listOf(left, top, right, bottom)
    }

    private fun status(): TextView =
        kb.views(kb.voiceView).filterIsInstance<TextView>().first { it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE }

    /** Every text a person can read on the voice screen now. */
    private fun shownTexts(): List<String> =
        kb.views(kb.voiceView).filterIsInstance<TextView>().filter { kb.shown(it, kb.voiceView) }.map { it.text.toString() }.filter { it.isNotBlank() }

    // ---- 1. The normal state ----

    @Test
    fun `the normal voice screen shows exactly the three dots, the keyboard key, settings, the microphone and backspace`() {
        kb.start() // the first open is voice
        layout()
        assertEquals(
            "nothing else can be tapped: ${names()}",
            listOf(delete, dots, keyboard, mic, settings).sorted(),
            names().sorted(),
        )
        val width = kb.voiceView.width
        val middle = kb.voiceView.height / 2
        val dotsAt = box(button(dots))
        val keyboardAt = box(button(keyboard))
        // Owner, 28 Nov: swapped. The keyboard key where the keys' microphone is (top right), «⋯» at the top left.
        assertTrue("«⋯» is at the top left: $dotsAt", dotsAt[2] < width / 2 && dotsAt[3] < middle)
        assertTrue("the keyboard key is at the top right: $keyboardAt", keyboardAt[0] > width / 2 && keyboardAt[3] < middle)
        assertEquals("«⋯» and the keyboard key are on one line", dotsAt[1], keyboardAt[1])
        val settingsAt = box(button(settings))
        val micAt = box(button(mic))
        val deleteAt = box(button(delete))
        assertTrue("settings, the microphone, backspace: one row from left to right", settingsAt[2] <= micAt[0] && micAt[2] <= deleteAt[0])
        // Half a pixel: an odd width has no whole middle.
        assertEquals("the microphone is in the middle of the width", width / 2f, (micAt[0] + micAt[2]) / 2, 0.5f)
        assertTrue("that row is below the top keys", micAt[1] >= dotsAt[3])
    }

    @Test
    fun `the microphone is the one button that is microphone, stop or cancel`() {
        kb.start()
        layout()
        // One button; its name follows the state ([VoicePanel.micLabel] is what the screen reader and the picture use).
        assertEquals(1, names().count { it == mic })
        assertEquals(tr("پایان دیکته", "Stop dictation"), VoicePanel.micLabel(DictationState.Recording("")))
        assertEquals(tr("لغو؛ چیزی نوشته نمی‌شود", "Cancel; nothing is written"), VoicePanel.micLabel(DictationState.Finishing("")))
        assertEquals(mic, VoicePanel.micLabel(DictationState.Idle))
    }

    // ---- 2. Opening «⋯» moves nothing ----

    @Test
    fun `opening the three dots does not move the microphone, settings or backspace by a single pixel`() {
        for (numberRow in listOf(true, false)) for (percent in MirzaKeyboardHeight.PERCENTS) {
            val where = "number row ${if (numberRow) "on" else "off"}, height $percent%"
            MirzaNumberRow.set(context, numberRow)
            setHeight(percent)
            kb.start()
            val height = layout()
            val fixed = listOf(mic, settings, delete, dots, keyboard)
            val before = fixed.associateWith { box(button(it)) }
            kb.tap(kb.voiceView, dots)
            assertEquals("$where: the keyboard keeps its height with the bar open", height, layout())
            assertTrue("$where: the bar is open: ${names()}", recent in names())
            for (name in fixed) assertEquals("$where: «$name» is where it was with the bar open", before[name], box(button(name)))
            kb.tap(kb.voiceView, dots)
            assertEquals("$where: the keyboard keeps its height with the bar closed again", height, layout())
            for (name in fixed) assertEquals("$where: «$name» is where it was with the bar closed again", before[name], box(button(name)))
            kb.stop()
        }
    }

    // ---- 3. Space and Enter only in the detailed state ----

    @Test
    fun `space and enter are not on the normal screen and appear when the three dots are opened`() {
        kb.start()
        layout()
        assertFalse("no space on the normal screen: ${names()}", space in names())
        assertFalse("no enter on the normal screen: ${names()}", enter in names())
        kb.tap(kb.voiceView, dots)
        layout()
        assertTrue("space with the bar open: ${names()}", space in names())
        assertTrue("enter with the bar open: ${names()}", enter in names())
        assertEquals("the keyboard key is not in that row: one keyboard key, at the top", 1, names().count { it == keyboard })
        assertTrue("the keyboard key stays at the top", box(button(keyboard))[3] <= box(button(mic))[1])
        // They work.
        kb.field.commitText("سلام", 1)
        kb.idle()
        kb.tap(kb.voiceView, space)
        assertEquals("سلام ", kb.field.value)
        kb.open(EditorInfo().apply {
            packageName = "com.example.chat"
            inputType = EditorInfo.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEND
        })
        kb.tap(kb.voiceView, enter)
        assertEquals("enter does the field's action", listOf(EditorInfo.IME_ACTION_SEND), kb.field.editorActions)
        // Closed again: gone again.
        kb.tap(kb.voiceView, dots)
        assertFalse("no space after the bar is closed: ${names()}", space in names())
        assertFalse("no enter after the bar is closed: ${names()}", enter in names())
    }

    // ---- 4. «فارسی بگو، انگلیسی بنویس» ----

    @Test
    fun `the persian-to-english key is not on the normal screen and sits left of space with the language sign`() {
        kb.start()
        layout()
        fun cryptic() = (shownTexts() + names()).filter { "EN" in it || "→" in it }
        assertEquals("no «FA→EN» on the normal screen", emptyList<String>(), cryptic())
        assertFalse("the button is not on the normal screen: ${names()}", english in names())
        kb.tap(kb.voiceView, dots)
        layout()
        assertEquals("no «FA→EN» in the bar either", emptyList<String>(), cryptic())
        // Owner, 28 Nov: no words in the bar; one key with the language sign, left of space. The screen reader names
        // it in full: «فارسی بگو، انگلیسی بنویس».
        assertFalse("no «$englishShort» written in the bar: ${shownTexts()}", englishShort in shownTexts())
        val key = button(english)
        assertTrue("a key with the language sign: $key", key is android.widget.ImageView)
        assertTrue("left of space: ${box(key)} and ${box(button(space))}", box(key)[2] <= box(button(space))[0])
    }

    @Test
    fun `the first time the three dots bar opens it explains persian-to-english in one sentence, and never again`() {
        kb.start()
        layout()
        kb.tap(kb.voiceView, dots)
        val first = status().text.toString()
        assertTrue("explained the first time: «$first»", "انگلیسی" in first && "فارسی" in first)
        assertFalse("one sentence, not a list", '\n' in first)
        kb.tap(kb.voiceView, dots)
        kb.tap(kb.voiceView, dots)
        assertFalse("not explained a second time: «${status().text}»", "انگلیسی" in status().text.toString())
        kb.start() // the keyboard starts again
        kb.tap(kb.voiceView, dots)
        assertFalse("not explained after a restart: «${status().text}»", "انگلیسی" in status().text.toString())
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `every tool in the three dots bar is a whole sign on a 360 dp phone`() {
        kb.start()
        val root = kb.keysView.parent as FrameLayout
        fun lay() {
            root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
            root.layout(0, 0, 360, root.measuredHeight)
        }
        lay()
        kb.tap(kb.voiceView, dots)
        lay()
        // Owner, 28 Nov: these two are signs now (the wave, the language sign), so no name can wrap or be cut.
        for (name in listOf(english, recent)) {
            val view = button(name)
            assertTrue("«$name» is a sign, not words: $view", view is android.widget.ImageView)
            assertTrue("«$name» is whole on the screen: ${box(view)}", box(view)[0] >= 0f && box(view)[2] <= 360f && view.width > 0)
        }
        for (text in shownTexts()) assertFalse("no tool written out: «$text»", text == recent || text == englishShort)
    }

    // ---- 5. Status texts ----

    @Test
    fun `before recording the idle status is the hint of the account state, signed out (owner 13 Dec)`() {
        kb.start()
        layout()
        assertEquals(app.getmirza.qalam.NoInternet.signedOut(), status().text.toString())
    }

    @Test
    fun `while recording the status says it is hearing, and while waiting that it prepares the text`() {
        for (offline in listOf(false, true)) {
            // Owner, 28 Nov: «صحبت کنید…», a call to action, in place of «دارم می‌شنوم…».
            assertEquals("صحبت کنید…", VoicePanel.statusText(DictationState.Recording(""), offline))
            assertEquals("صحبت کنید…", VoicePanel.statusText(DictationState.Connecting, offline))
            assertEquals("the words said so far replace it", "سلام دنیا", VoicePanel.statusText(DictationState.Recording("سلام دنیا"), offline))
            for (waiting in listOf(
                DictationState.Finishing(""),
                DictationState.Cleaning,
                DictationState.Finishing(DictationController.CONNECTING_AFTER_RELEASE),
                DictationState.Finishing(DictationController.SENDING_AUDIO),
            )) assertEquals("$waiting", "دارم متن را آماده می‌کنم…", VoicePanel.statusText(waiting, offline))
            assertEquals("the words heard stay while the rest comes", "سلام", VoicePanel.statusText(DictationState.Finishing("سلام"), offline))
        }
        // Owner, 28 Nov: no «تبدیل صدا به متن: سرور» from the start ("vague and geeky").
        for (offline in listOf(false, true)) {
            val said = VoicePanel.statusText(DictationState.Recording(""), offline)
            assertFalse("no server or phone named: «$said»", "سرور" in said || "گوشی" in said || "تبدیل" in said)
        }
    }

    @Test
    fun `no status of the voice screen is in the old vague wording`() {
        val every = listOf(
            DictationState.Idle, DictationState.Connecting, DictationState.Recording(""), DictationState.Finishing(""), DictationState.Cleaning,
            DictationState.Finishing(DictationController.CONNECTING_AFTER_RELEASE), DictationState.Finishing(DictationController.SENDING_AUDIO),
        ).flatMap { state -> listOf(false, true).map { VoicePanel.statusText(state, it) } }
        assertEquals("no «در حال …» left", emptyList<String>(), every.filter { "در حال" in it })
        assertEquals("every state says something", emptyList<String>(), every.filter { it.isBlank() })
    }

    @Test
    fun `with no account the microphone says exactly what to do`() {
        kb.start()
        layout()
        kb.tap(kb.voiceView, mic) // not signed in, no model on the phone
        // Hamidi, 2 Dec: one short line and one «ورود» that opens the sign-in, not "tap the settings button".
        val said = status().text.toString()
        assertTrue("names the account: «$said»", "حساب میرزا" in said)
        assertTrue(kb.buttons(kb.voiceView).map(kb::name).toString(), "ورود" in kb.buttons(kb.voiceView).map(kb::name))
        assertFalse("no settings detour: «$said»", "تنظیمات" in said)
    }

    // ---- Audit F05: the last five dictations, one tap away ----

    @Test
    fun `the three dots bar has the recent dictations with the wave, shows the last five, and a tap writes one`() {
        (1..7).forEach { RecentDictations.add(context, "دیکتهٔ شمارهٔ $it") }
        kb.start()
        layout()
        kb.tap(kb.voiceView, dots)
        layout()
        // Owner, 28 Nov: the wave again, as before («دیکته‌های اخیر هم همون نماد وویس قبلی بود؛ خوب بود»).
        assertTrue("«$recent» has the wave: ${button(recent)}", button(recent) is android.widget.ImageView)
        kb.tap(kb.voiceView, recent)
        layout()
        val listed = shownTexts().filter { it.startsWith("دیکتهٔ شمارهٔ") }
        assertEquals("the last five, newest first", (7 downTo 3).map { "دیکتهٔ شمارهٔ $it" }, listed)
        kb.tap(kb.voiceView, "دیکتهٔ شمارهٔ 6")
        assertEquals("the tapped dictation is written", "دیکتهٔ شمارهٔ 6", kb.field.value)
    }

    @Test
    fun `«همه‌ی دیکته‌ها» under the last five lists every kept dictation, so an older long one is still found (P0)`() {
        (1..7).forEach { RecentDictations.add(context, "دیکتهٔ شمارهٔ $it") }
        kb.start()
        layout()
        kb.tap(kb.voiceView, dots)
        layout()
        kb.tap(kb.voiceView, recent)
        layout()
        val all = tr("همه‌ی دیکته‌ها", "All dictations")
        assertTrue("«$all» under the five: ${shownTexts()}", all in shownTexts())
        kb.tap(kb.voiceView, all)
        layout()
        val listed = shownTexts().filter { it.startsWith("دیکتهٔ شمارهٔ") }
        assertEquals("every kept dictation, newest first", (7 downTo 1).map { "دیکتهٔ شمارهٔ $it" }, listed)
        assertFalse("the row goes once all are shown", all in shownTexts())
        kb.tap(kb.voiceView, "دیکتهٔ شمارهٔ 1")
        assertEquals("the oldest is written", "دیکتهٔ شمارهٔ 1", kb.field.value)
    }

    // ---- 6. Back ----

    @Test
    fun `the back gesture closes the keyboard in voice mode`() {
        kb.start()
        kb.backGesture()
        assertEquals("the system is asked to hide the keyboard, once: ${kb.service.hideCallers}", 1, kb.service.hideRequests)
    }

    @Test
    fun `the back gesture closes the keyboard in voice mode with the three dots bar and a page open`() {
        kb.start()
        kb.tap(kb.voiceView, dots)
        kb.tap(kb.voiceView, recent)
        kb.backGesture()
        assertEquals("asked to hide, once: ${kb.service.hideCallers}", 1, kb.service.hideRequests)
    }

    @Test
    fun `the back gesture closes the keyboard in keys mode, also with a page open, and the page is closed`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        kb.backGesture()
        assertEquals("keys: asked to hide, once: ${kb.service.hideCallers}", 1, kb.service.hideRequests)
        layout()
        kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
        assertTrue("page open", kb.emojiPanel.isShowing)
        kb.backGesture()
        assertEquals("with a page open: asked to hide again: ${kb.service.hideCallers}", 2, kb.service.hideRequests)
        assertFalse("the page is closed, so the next open shows the keys", kb.emojiPanel.isShowing)
    }

    @Test
    fun `the back key closes the keyboard in voice mode`() {
        kb.start()
        assertTrue(kb.back())
        assertEquals(1, kb.service.hideRequests)
    }

    @Test
    fun `on the voice screen the screen edges are free for the back gesture, and over the keys they stay the keys'`() {
        kb.start()
        kb.attachWindow()
        val decor = kb.service.window.window!!.decorView
        // What the system puts on every keyboard's window: both screen edges, so a swipe from the edge is no Back there.
        val edges = listOf(Rect(0, 0, 30, 300), Rect(381, 0, 411, 300))
        fun systemSetsEdges() {
            decor.systemGestureExclusionRects = edges
            decor.viewTreeObserver.dispatchOnPreDraw()
        }
        systemSetsEdges()
        assertEquals("voice: a swipe from the edge is Back", emptyList<Rect>(), decor.systemGestureExclusionRects)
        kb.tap(kb.voiceView, keyboard)
        systemSetsEdges()
        assertEquals("keys: the edge keys keep their touches (as on Gboard)", edges, decor.systemGestureExclusionRects)
        kb.tap(kb.topBar.view, voiceMode)
        systemSetsEdges()
        assertEquals("voice again", emptyList<Rect>(), decor.systemGestureExclusionRects)
    }

    // ---- 7. Default languages ----

    private val factory get() = AnyApplication.getKeyboardFactory(context)
    private val persian = MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID
    private val englishId = MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID
    private val arabic = MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID
    private fun languagePrefs() = DirectBootAwareSharedPreferences.create(context)

    private fun languagesPage(): View = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[0].view!!

    private fun languageRow(name: String) = kb.views(languagesPage()).filterIsInstance<ToggleRow>().first { it.contentDescription == name }

    /** An install of an older version: Persian, English and Arabic all switched on by that version's first start. */
    private fun olderInstall() {
        listOf(persian, englishId, arabic).forEach { factory.setAddOnEnabled(it, true) }
        languagePrefs().edit().clear().putBoolean(MirzaLanguageDefaults.PREF_FIRST_SETUP, true).commit()
        listOf(persian, englishId, arabic).forEach { factory.setAddOnEnabled(it, true) }
    }

    @Test
    fun `on first setup only persian and english are on, and arabic is offered but off`() {
        languagePrefs().edit().clear().commit() // never started
        MirzaLanguageDefaults.apply(context)
        assertEquals("on: Persian and English, Persian first", listOf(persian, englishId), factory.enabledIds)
        val row = languageRow("عربی")
        assertFalse("Arabic is offered in the settings, off", row.isChecked)
        row.performClick()
        kb.settle()
        assertTrue("and can be switched on", arabic in factory.enabledIds)
    }

    @Test
    fun `an older install whose languages were never touched gets arabic switched off once`() {
        olderInstall()
        MirzaLanguageDefaults.apply(context)
        assertEquals(listOf(persian, englishId), factory.enabledIds)
        // The person switches it on after that: the next start keeps it.
        languageRow("عربی").performClick()
        kb.settle()
        assertTrue(arabic in factory.enabledIds)
        MirzaLanguageDefaults.apply(context)
        assertTrue("switched on by the person: kept at the next start", arabic in factory.enabledIds)
    }

    @Test
    fun `an older install where the person changed the languages keeps arabic`() {
        olderInstall()
        // English off, Arabic kept on: the person's own choice.
        languageRow("انگلیسی").performClick()
        kb.settle()
        MirzaLanguageDefaults.apply(context)
        assertEquals("the person's languages stay", setOf(persian, arabic), factory.enabledIds.toSet())
    }

    // ---- 8. No automatic shift for Persian and Arabic ----

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-')

    /** A field that asks for a capital at the start of each sentence, as a chat or a note does, at its start. */
    private fun sentenceField() {
        kb.field.capsMode = android.text.TextUtils.CAP_MODE_SENTENCES
        kb.open(EditorInfo().apply {
            packageName = "com.example.chat"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        })
    }

    @Test
    fun `persian and arabic letters never open shifted at the start of a sentence, and english still does`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        sentenceField()
        assertEquals("fa", locale())
        assertFalse("Persian at the start of an empty field: not shifted", kb.service.keys().isShifted)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("en", locale())
        assertTrue("English at the start of a sentence: a capital", kb.service.keys().isShifted)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("ar", locale())
        assertFalse("Arabic at the start of a sentence: not shifted", kb.service.keys().isShifted)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("fa", locale())
        assertFalse("Persian after English and Arabic, still at the start: not shifted", kb.service.keys().isShifted)
        kb.type("س")
        assertEquals("the plain letter is written", "س", kb.field.value)
    }

    @Test
    fun `persian right after english at the start of a word is not shifted`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        sentenceField()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("en", locale())
        kb.type("H")
        kb.type("i")
        kb.field.capsMode = android.text.TextUtils.CAP_MODE_SENTENCES
        kb.press('.'.code)
        kb.space()
        assertTrue("English after a full stop: a capital", kb.service.keys().isShifted)
        // To Persian (through Arabic): the capital English asked for does not come along.
        while (locale() != "fa") kb.press(KeyCodes.MODE_ALPHABET)
        assertFalse("Persian: not shifted", kb.service.keys().isShifted)
        kb.type("م")
        assertTrue("the plain Persian letter: ${kb.field.value}", kb.field.value.endsWith("م"))
    }

    /** Caps lock as a person sets it: two quick taps on Shift. */
    private fun capsLock() {
        kb.press(KeyCodes.SHIFT, waitForApp = false)
        kb.press(KeyCodes.SHIFT)
        assertTrue("caps lock is on", kb.service.keys().isShiftLocked)
    }

    /** Taps the keys of these letters; each writes what the key gives in the page's shift state, as a finger does. */
    private fun tapLetters(letters: String) = letters.forEach { c ->
        val keys = kb.service.keys()
        kb.press(keys.keys.first { it.primaryCode == c.code }.getCodeAtIndex(0, keys.isShifted))
    }

    @Test
    fun `caps lock stays on through the symbols page and back`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        sentenceField()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("en", locale())
        kb.field.capsMode = 0 // after the first letter the field asks for no capital
        kb.type("Hi")
        assertFalse("the middle of a sentence: no capital", kb.service.keys().isShifted)
        capsLock()
        tapLetters("ab")
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('1'.code)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertEquals("back on the English letters", "en", locale())
        assertTrue("caps lock is still on after the symbols page", kb.service.keys().isShiftLocked)
        tapLetters("cd")
        assertEquals("HiAB1CD", kb.field.value)
    }

    @Test
    fun `caps lock stays on through a language change and back`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        sentenceField()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("en", locale())
        kb.field.capsMode = 0 // after the first letter the field asks for no capital
        kb.type("Hi")
        assertFalse("the middle of a sentence: no capital", kb.service.keys().isShifted)
        capsLock()
        tapLetters("ab")
        do {
            kb.press(KeyCodes.MODE_ALPHABET)
            if (locale() != "en") assertFalse("${locale()} has no capitals: its shifted page does not open by itself", kb.service.keys().isShifted)
        } while (locale() != "en")
        assertTrue("caps lock is still on after going round the languages", kb.service.keys().isShiftLocked)
        tapLetters("cd")
        assertEquals("HiABCD", kb.field.value)
    }
}

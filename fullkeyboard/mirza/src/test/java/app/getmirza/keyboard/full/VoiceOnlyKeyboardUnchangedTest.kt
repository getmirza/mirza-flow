package app.getmirza.keyboard.full

import android.app.Application
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import app.getmirza.qalam.DictationController
import app.getmirza.qalam.DictationState
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * O27C review 1, note 3: the owner's words of 27 Nov were about the full keyboard's voice screen. The voice-only
 * keyboard (the Qalam app) shares the code and must stay as it was: its status texts and its tools bar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h800dp-mdpi")
class VoiceOnlyKeyboardUnchangedTest {
    class Ims : InputMethodService()

    /** The voice keyboard's panel: no keys row. The English tool is offered, to see its label. */
    private fun panelView(): View {
        val ims = Robolectric.buildService(Ims::class.java).create().get()
        val panel = VoicePanel(ims, rebuild = {}).apply { onCreate() }
        panel.reviewEnglishTranscript = { true }
        return panel.createView().also {
            it.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            it.layout(0, 0, 360, it.measuredHeight)
        }
    }

    private fun all(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    private fun named(root: View, name: String): View = all(root).first { it.contentDescription?.toString() == name }

    private fun status(root: View): TextView =
        all(root).filterIsInstance<TextView>().first { it.accessibilityLiveRegion == View.ACCESSIBILITY_LIVE_REGION_POLITE }

    @Test
    fun `before recording the voice keyboard's status is empty, as before`() {
        assertEquals("", status(panelView()).text.toString())
    }

    @Test
    fun `the voice keyboard's status texts are the ones it had`() {
        fun text(state: DictationState, offline: Boolean = false) = VoicePanel.statusText(state, offline, fullKeyboard = false)
        assertEquals("", text(DictationState.Idle))
        assertEquals(tr("در حال اتصال…", "Connecting…"), text(DictationState.Connecting))
        assertEquals(tr("در حال شنیدن… · با سرور", "Listening… · With the server"), text(DictationState.Recording("")))
        assertEquals(tr("در حال شنیدن… · داخل گوشی", "Listening… · On the phone"), text(DictationState.Recording(""), offline = true))
        assertEquals("سلام", text(DictationState.Recording("سلام")))
        assertEquals(tr("در حال تکمیل…", "Finishing…"), text(DictationState.Finishing("")))
        assertEquals(DictationController.SENDING_AUDIO, text(DictationState.Finishing(DictationController.SENDING_AUDIO)))
        assertEquals(DictationController.CONNECTING_AFTER_RELEASE, text(DictationState.Finishing(DictationController.CONNECTING_AFTER_RELEASE)))
        assertEquals(tr("در حال پاک‌نویس…", "Cleaning up…"), text(DictationState.Cleaning))
        assertEquals("خطا", text(DictationState.Failed("خطا")))
    }

    @Test
    fun `the voice keyboard gets no line about a tidied text that was not written`() {
        assertEquals(null, VoicePanel.notWrittenNote(fullKeyboard = false, kept = true))
        assertEquals(null, VoicePanel.notWrittenNote(fullKeyboard = false, kept = false))
    }

    @Test
    fun `the voice keyboard's tools bar keeps its short english key and the recent dictations icon, and explains nothing`() {
        val root = panelView()
        named(root, tr("ابزارهای بیشتر", "More tools")).performClick()
        assertEquals("opening the tools writes nothing in the status", "", status(root).text.toString())
        val english = named(root, tr("فارسی بگو، انگلیسی بنویس", "Speak Persian, write English")) as TextView
        assertEquals(tr("فا→EN", "FA→EN"), english.text.toString())
        val recent = named(root, tr("دیکته‌های اخیر", "Recent dictations"))
        assertTrue("recent dictations is an icon: $recent", recent is ImageView)
        val bar = recent.parent as ViewGroup
        assertEquals("and the last one in the bar", bar.childCount - 1, bar.indexOfChild(recent))
        assertEquals("the bar has its five tools", 5, bar.childCount)
    }

    @Test
    fun `without an account the voice keyboard says what it said`() {
        val root = panelView()
        named(root, tr("شروع دیکته", "Start dictation")).performClick()
        // Hamidi, 2 Dec: the one keyboard product says the short line and offers «ورود» (no settings detour).
        assertEquals(tr("برای دیکته وارد حساب میرزا شوید.", "Sign in to Mirza to dictate."), status(root).text.toString())
    }
}

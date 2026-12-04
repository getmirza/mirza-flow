package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.AccountActivity
import app.getmirza.keyboard.KeyboardActivity
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.SignInPanel
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Owner, 4 Dec (alpha75): the sign-in had no link to the terms. Under the ways in, one small line: by signing in you
 * accept the terms and the privacy policy (each a link of its own, 48 dp tall, read by the screen reader). The keyboard
 * apps link their own privacy page. Owner, 4 Dec (after alpha75): no sentence about the server; on the welcome step the
 * line is at the bottom of the screen.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaSignInTermsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun setUp() {
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${context.packageName}/.Mirza")
        Prefs(context).accessToken = ""
    }

    @After fun tearDown() { KeyboardSettingsExtras.sections = null }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).mapNotNull { (it as? TextView)?.text?.toString() }
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    /** The one caption line (review of alpha75: one wrapping text, read as a sentence, its links as spans). */
    private fun caption(root: View): TextView =
        views(root).filterIsInstance<TextView>().single { it.text.toString().startsWith("با ورود،") }

    private fun assertCaption(root: View, opened: () -> Intent?) {
        val line = caption(root)
        assertEquals("با ورود، شرایط استفاده و حریم خصوصی را می‌پذیرید.", line.text.toString())
        // Owner, 4 Dec (after alpha75): the sentence about the voice going to the server is gone.
        val all = texts(root).joinToString(" ")
        assertTrue(all, !all.contains("صدا برای نوشتن به سرور"))
        assertTrue("a tall tap area", line.minHeight >= (48 * context.resources.displayMetrics.density).toInt())
        val spans = (line.text as android.text.Spanned).let { t -> t.getSpans(0, t.length, android.text.style.ClickableSpan::class.java).sortedBy { t.getSpanStart(it) } }
        val expected = listOf("شرایط استفاده" to "https://getmirza.ir/terms", "حریم خصوصی" to "https://getmirza.ir/privacy/keyboard")
        assertEquals(2, spans.size)
        val info = android.view.accessibility.AccessibilityNodeInfo.obtain()
        line.onInitializeAccessibilityNodeInfo(info)
        for ((k, pair) in expected.withIndex()) {
            val (label, url) = pair
            val t = line.text as android.text.Spanned
            assertEquals(label, t.subSequence(t.getSpanStart(spans[k]), t.getSpanEnd(spans[k])).toString())
            spans[k].onClick(line)
            val intent = opened()
            assertEquals(Intent.ACTION_VIEW, intent?.action)
            assertEquals(url, intent?.data.toString())
            // The screen reader reaches each link as an action of its own.
            val action = info.actionList.single { it.label?.toString()?.contains(label) == true }
            line.performAccessibilityAction(action.id, null)
            assertEquals(url, opened()?.data.toString())
        }
    }

    @Test fun `the sign-in panel says what signing in accepts, with both links`() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val panel = SignInPanel(activity, Prefs(activity), MirzaApi(Prefs(activity)), onSignedIn = {})
        activity.setContentView(panel.view)
        assertCaption(panel.view) { shadowOf(activity).nextStartedActivity }
    }

    @Test fun `settings' sign-in has the same line`() {
        // Settings signs in on its account page, opened as every «ورود» on Settings opens it.
        val activity = Robolectric.buildActivity(AccountActivity::class.java,
            Intent(context, AccountActivity::class.java).putExtra(AccountActivity.EXTRA_SIGN_IN, true)).setup().get()
        idle()
        assertCaption(activity.window.decorView) { shadowOf(activity).nextStartedActivity }
    }

    @Test fun `the welcome step has the same line, at the bottom of the screen`() {
        Prefs(context).onboardingCompleted = false
        Prefs(context).onboardingStep = "WELCOME"
        val activity = Robolectric.buildActivity(KeyboardActivity::class.java).setup().get()
        idle()
        assertCaption(activity.window.decorView) { shadowOf(activity).nextStartedActivity }
        // Owner, 4 Dec (after alpha75): the line is at the very bottom of the screen, under the offline card, not in
        // the online card.
        val root = activity.window.decorView
        val line = caption(root)
        val offline = views(root).filterIsInstance<TextView>().single { it.text.toString() == "ادامه‌ی آفلاین" }
        fun top(v: View) = IntArray(2).also { v.getLocationOnScreen(it) }[1]
        assertTrue("under the offline link", top(line) > top(offline))
        val google = views(root).first { it.contentDescription?.toString()?.contains("تلگرام") == true } // a way in of the online card
        assertTrue("not in the online card", generateSequence(line.parent) { it.parent }.none { p -> p is ViewGroup && views(p).contains(google) && views(p).contains(offline).not() })
    }

    // Owner, 4 Dec (after alpha75): «ادامه‌ی آفلاین» is a plain link, not a button, and the offline line is one line.
    @Test fun `the welcome step's offline way is a plain link with a one-line description`() {
        Prefs(context).onboardingCompleted = false
        Prefs(context).onboardingStep = "WELCOME"
        val activity = Robolectric.buildActivity(KeyboardActivity::class.java).setup().get()
        idle()
        val root = activity.window.decorView
        val link = views(root).filterIsInstance<TextView>().single { it.text.toString() == "ادامه‌ی آفلاین" }
        // Centred in its card (owner, 4 Dec).
        val card = link.parent as View
        assertEquals("centred", (card.width - link.width) / 2.0, link.left.toDouble(), 2.0)
        // A link: the accent colour (an outlined button writes in the text colour).
        assertEquals(app.getmirza.qalam.MirzaTokens.Accent.primary, link.currentTextColor)
        assertTrue("tall enough to tap", link.minHeight >= (48 * context.resources.displayMetrics.density).toInt())
        val line = views(root).filterIsInstance<TextView>().single { it.text.toString().startsWith("رایگان برای همیشه") }
        assertEquals("رایگان برای همیشه، بدون حساب، روی خود گوشی.", line.text.toString())
        assertEquals("one line, nothing cut", 1, line.lineCount)
        assertEquals("nothing cut", 0, line.layout.getEllipsisCount(0))
        // Not clicked here: the offline way starts the real model download (OnboardingFlowTest covers where it goes);
        // on CI that download held the suite until its time ran out.
        assertTrue("the link answers a tap", link.isClickable && link.hasOnClickListeners())
    }

    // Review: on a small phone with larger text the offline line wraps; it is never cut.
    @Test @Config(qualifiers = "w360dp-h640dp-mdpi") fun `the offline line is never cut on a small phone with large text`() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        Prefs(context).onboardingCompleted = false
        Prefs(context).onboardingStep = "WELCOME"
        val activity = Robolectric.buildActivity(KeyboardActivity::class.java).setup().get()
        idle()
        val line = views(activity.window.decorView).filterIsInstance<TextView>().single { it.text.toString().startsWith("رایگان برای همیشه") }
        assertTrue((0 until line.lineCount).all { line.layout.getEllipsisCount(it) == 0 })
        org.robolectric.RuntimeEnvironment.setFontScale(1f)
    }

    // Review of alpha75: the phone-number and code steps redraw the panel; the line stays.
    @Test fun `the line stays on the phone-number and the code steps`() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val panel = SignInPanel(activity, Prefs(activity), MirzaApi(Prefs(activity)), onSignedIn = {})
        activity.setContentView(panel.view)
        views(panel.view).first { it.contentDescription?.toString() == "ورود با شماره موبایل" }.performClick()
        assertTrue(texts(panel.view).toString(), texts(panel.view).any { it.contains("شماره موبایل خود را بنویسید") })
        caption(panel.view)
        SignInPanel::class.java.getDeclaredMethod("codeStep").apply { isAccessible = true }.invoke(panel)
        assertTrue(texts(panel.view).toString(), texts(panel.view).any { it.contains("کد ورود را که پیامک شد") })
        caption(panel.view)
    }

    // Review of alpha75: at 360 dp with large text the line wraps; nothing is cut.
    @Test @Config(qualifiers = "w360dp-h640dp-mdpi") fun `the line wraps on a small phone with large text`() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.5f)
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val panel = SignInPanel(activity, Prefs(activity), MirzaApi(Prefs(activity)), onSignedIn = {})
        val root = android.widget.FrameLayout(activity).apply { addView(panel.view) }
        val w = (360 * context.resources.displayMetrics.density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, w, root.measuredHeight)
        val line = caption(panel.view)
        assertTrue("within the screen: ${line.width} of $w", line.width <= w)
        assertTrue("wrapped, nothing cut: ${line.layout.lineCount} lines", line.height >= line.layout.height)
        assertEquals(line.text.length, line.layout.getLineEnd(line.layout.lineCount - 1))
        org.robolectric.RuntimeEnvironment.setFontScale(1.0f)
    }
}

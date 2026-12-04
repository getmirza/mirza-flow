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
 * accept the terms and the privacy policy (each a link of its own, 48 dp tall, read by the screen reader), and that
 * online dictation sends the voice to Mirza's server. The keyboard apps link their own privacy page.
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

    private fun assertCaption(root: View, opened: () -> Intent?) {
        val all = texts(root).joinToString(" ")
        assertTrue(all, all.contains("با ورود،") && all.contains("را می‌پذیرید."))
        assertTrue(all, all.contains("در دیکته‌ی آنلاین، صدا برای نوشتن به سرور میرزا فرستاده می‌شود."))
        for ((label, url) in listOf("شرایط استفاده" to "https://getmirza.ir/terms", "حریم خصوصی" to "https://getmirza.ir/privacy/keyboard")) {
            val link = views(root).single { it is TextView && it.text.toString() == label && it.isClickable }
            assertTrue("$label: 48 dp tap target", link.minimumHeight >= (48 * context.resources.displayMetrics.density).toInt())
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, link.importantForAccessibility)
            link.performClick()
            val intent = opened()
            assertEquals(Intent.ACTION_VIEW, intent?.action)
            assertEquals(url, intent?.data.toString())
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

    @Test fun `the welcome step has the same line under the ways in`() {
        Prefs(context).onboardingCompleted = false
        Prefs(context).onboardingStep = "WELCOME"
        val activity = Robolectric.buildActivity(KeyboardActivity::class.java).setup().get()
        idle()
        assertCaption(activity.window.decorView) { shadowOf(activity).nextStartedActivity }
    }
}

package app.getmirza.keyboard.full

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.AccountActivity
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.VoicePanel as app_VoicePanel
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The keyboard app's settings after the review of the first-run branch (1 Dec).
 * Finding 1: a person who skipped the try screen (or said no once) had no way in the app to allow the microphone.
 * Finding 7: signing out left the gift card showing the time left.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaSettingsReviewTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val app get() = shadowOf(context as android.app.Application)
    private val micLine = "کیبرد هنوز اجازه‌ی میکروفون ندارد. اینجا بزنید و اجازه بدهید."

    @Before
    fun setUp() {
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        // The Mirza keyboard is on and chosen: the keyboard line is not what is missing.
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${context.packageName}/.Mirza")
        Prefs(context).bubbleEnabled = false
    }

    @After
    fun tearDown() {
        KeyboardSettingsExtras.sections = null
        Prefs(context).accessToken = ""
        Prefs(context).userDisplayName = ""
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).mapNotNull { (it as? TextView)?.text?.toString() }
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    @Test
    fun `no microphone - the setup line says so and its tap asks Android`() {
        app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        val line = views(activity.window.decorView).first { it is TextView && it.text.toString() == micLine }
        // The line's card takes the tap.
        generateSequence(line) { it.parent as? View }.first { it.isClickable }.performClick()
        val asked = shadowOf(activity).lastRequestedPermission
        assertTrue("Android's microphone question", asked != null && Manifest.permission.RECORD_AUDIO in asked.requestedPermissions)
    }

    @Test
    fun `microphone allowed - no microphone line`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        assertFalse(texts(activity.window.decorView).contains(micLine))
    }

    @Test
    fun `microphone blocked for good - the answer opens the app's page in Android's settings`() {
        app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        // A real refusal came before (the rationale was shown then): «denied» with no rationale now means blocked.
        context.getSharedPreferences("mic_permission", android.content.Context.MODE_PRIVATE).edit().putBoolean("refused", true).commit()
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        activity.onRequestPermissionsResult(AccountActivity.REQ_MIC, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
    }

    @Test
    fun `a first microphone question closed without an answer does not open Android's settings`() {
        app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        activity.onRequestPermissionsResult(AccountActivity.REQ_MIC, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED))
        assertEquals(null, shadowOf(activity).nextStartedActivity)
    }

    // Owner, 1 Dec: the account moved behind the round icon at the top, where «بستن» was. Back closes Settings.
    private fun signIn() {
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        Prefs(context).accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        Prefs(context).userDisplayName = "مهدی"
    }

    private fun accountButton(activity: android.app.Activity) = views(activity.window.decorView).single { it.contentDescription == "حساب" }

    @Test
    fun `the account icon replaces «بستن», at least 48 dp, and opens the account page`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        signIn()
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        val list = texts(activity.window.decorView)
        assertFalse(list.toString(), list.contains("بستن"))
        assertFalse("the account is no longer on the list", list.contains("خروج"))
        val button = accountButton(activity)
        val d = context.resources.displayMetrics.density
        assertTrue("touch target ${button.width}x${button.height}", button.width >= 48 * d && button.height >= 48 * d)
        assertTrue("the first letter of the name", texts(button).contains("م"))
        button.performClick()
        idle()
        assertTrue(texts(activity.window.decorView).toString(), texts(activity.window.decorView).contains("خروج"))
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()
        assertFalse("Back goes to the list", texts(activity.window.decorView).contains("خروج"))
        assertFalse(activity.isFinishing)
        @Suppress("DEPRECATION") activity.onBackPressed()
        assertTrue("Back on the list closes Settings", activity.isFinishing)
    }

    @Test
    fun `signed out, the account icon opens the sign-in`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        accountButton(activity).performClick()
        idle()
        val t = texts(activity.window.decorView)
        assertTrue(t.toString(), t.any { it.startsWith("برای تبدیل صدا به متن وارد شوید") })
    }

    @Test
    fun `«اشتراک‌ها» comes after the keyboard rows, with the status under it, and signed out the page offers the sign-in`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        val t = texts(activity.window.decorView)
        val row = t.indexOf("اشتراک‌ها")
        assertTrue(t.toString(), row >= 0)
        assertEquals("signed out", "با ورود، یک هفته دیکته‌ی رایگان", t[row + 1])
        // Hamidi, 2 Dec: the status row first, with nothing to do, broke the path. The keyboard rows come first now.
        assertTrue("after the keyboard rows", row > t.indexOf("زبان‌ها"))
        assertEquals("one «اشتراک‌ها» row", 1, t.count { it == "اشتراک‌ها" })
        assertTrue("signed out: one clear sign-in", t.contains("ورود و گرفتن هدیه"))
    }

    @Test
    fun `signing out draws the status again, signed out`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        signIn()
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        accountButton(activity).performClick()
        idle()
        views(activity.window.decorView).first { it is TextView && it.text.toString() == "خروج" }.performClick()
        idle()
        @Suppress("DEPRECATION") activity.onBackPressed()
        idle()
        val t = texts(activity.window.decorView)
        assertEquals("با ورود، یک هفته دیکته‌ی رایگان", t[t.indexOf("اشتراک‌ها") + 1])
    }

    // Review of alpha62, finding 2, and alpha63, finding 2: one tap on the keyboard's «اجازه» always visibly does
    // something. First time with no rationale before or after (the question closed, or Android did not show it): a
    // line says so and the next tap asks again; the second such answer is permanent and opens the app's page.
    @Test
    fun `«اجازه» asks once, a closed question says so, and the next denial opens the app's settings page`() {
        app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        context.getSharedPreferences("mic_permission", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        fun tap(): android.content.Intent? {
            val intent = android.content.Intent(context, AccountActivity::class.java).putExtra(app_VoicePanel.EXTRA_ASK_MIC, true)
            val activity = Robolectric.buildActivity(AccountActivity::class.java, intent).setup().get()
            idle()
            val asked = shadowOf(activity).lastRequestedPermission ?: return shadowOf(activity).nextStartedActivity
            assertEquals(Manifest.permission.RECORD_AUDIO, asked.requestedPermissions.single())
            activity.onRequestPermissionsResult(asked.requestCode, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(PackageManager.PERMISSION_DENIED))
            idle()
            return generateSequence { shadowOf(activity).nextStartedActivity }.firstOrNull { it.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS }
        }
        assertEquals("first: no settings page, a line instead", null, tap())
        assertEquals(1, context.getSharedPreferences("mic_permission", android.content.Context.MODE_PRIVATE).getInt("unanswered", 0))
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, tap()?.action)
    }

    @Test
    fun `«اجازه» after a real refusal opens the app's settings page without asking`() {
        app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        context.getSharedPreferences("mic_permission", android.content.Context.MODE_PRIVATE).edit().putBoolean("refused", true).commit()
        val intent = android.content.Intent(context, AccountActivity::class.java).putExtra(app_VoicePanel.EXTRA_ASK_MIC, true)
        val activity = Robolectric.buildActivity(AccountActivity::class.java, intent).setup().get()
        idle()
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
    }
}

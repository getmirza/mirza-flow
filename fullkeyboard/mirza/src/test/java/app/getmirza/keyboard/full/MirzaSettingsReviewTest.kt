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

    @Test
    fun `signing out draws the gift card again, signed out`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        Prefs(context).accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        val gift = AccountActivity::class.java.getDeclaredField("gift").apply { isAccessible = true }.get(activity)
        val giftView = gift.javaClass.getDeclaredField("view").apply { isAccessible = true }.get(gift) as View
        assertFalse(texts(giftView).contains("ورود و گرفتن هدیه"))
        views(activity.window.decorView).first { it is TextView && it.text.toString() == "خروج" }.performClick()
        idle()
        assertTrue(texts(giftView).toString(), texts(giftView).contains("ورود و گرفتن هدیه"))
    }
}

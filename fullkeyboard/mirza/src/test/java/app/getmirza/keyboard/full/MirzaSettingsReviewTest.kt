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
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.SettingsSection
import app.getmirza.qalam.VoicePanel as app_VoicePanel
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import app.getmirza.qalam.OwnVoiceStore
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
    private val micLine = "کیبورد هنوز اجازه‌ی میکروفون ندارد. اینجا بزنید و اجازه بدهید."

    @Before
    fun setUp() {
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        // The Mirza keyboard is on and chosen: the keyboard line is not what is missing.
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${context.packageName}/.Mirza")
        Prefs(context).bubbleEnabled = false
    }

    @After
    fun tearDown() {
        OwnVoiceStore.forget(context)
        KeyboardSettingsExtras.sections = null
        Prefs(context).accessToken = ""
        Prefs(context).userDisplayName = ""
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun visibleViews(v: View): List<View> = if (v.visibility != View.VISIBLE) emptyList() else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { visibleViews(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = visibleViews(v).mapNotNull { (it as? TextView)?.text?.toString() }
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

    // Owner, 3 Dec (replaces the 1 Dec «اشتراک‌ها» row after the keyboard rows, with the status as its caption): one
    // Owner, 16 Dec: «هنوز صدای ضبطی شدم رو نفرستادم ... نمی‌گه که یه دونه اقدام دارم».
    @Test
    fun `with the voice not recorded the home names it as the step left, with a button to record it`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        OwnVoiceStore.forget(context)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        val t = texts(activity.window.decorView)
        assertFalse("not ready while the voice is missing: $t", t.contains("همه‌چیز روبه‌راه است"))
        assertTrue("the voice is the step left: $t", t.contains("صدای شما هنوز ثبت نشده"))
        assertTrue("with a button to record it: $t", t.contains("ضبط صدای من"))
    }

    // subscription card at the top of the main screen, then short headed groups.
    @Test
    fun `the status card is on top, before the headed groups, and signed out it offers the sign-in`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        // All setup includes «صدای من» (owner, 16 Dec).
        OwnVoiceStore.save(context, floatArrayOf(1f, 0f))
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        val t = texts(activity.window.decorView)
        assertTrue("ready hero card shown when all setup is complete: $t", t.contains("همه‌چیز روبه‌راه است"))
        assertTrue("ready body copy shown: $t", t.any { it.contains("برو در هر برنامه‌ای") && it.contains("حرف بزن تا تایپ شود") })
        val readyLabel = views(activity.window.decorView).first { it is TextView && it.text.toString() == "همه‌چیز روبه‌راه است" }
        assertTrue("ready hero card is not clickable", generateSequence(readyLabel) { it.parent as? View }.none { it.isClickable })
        val card = t.indexOf("یک ساعت دیکته‌ی آنلاین رایگان")
        assertTrue(t.toString(), card >= 0)
        val settingsTitle = t.indexOf("تنظیمات")
        assertTrue("«تنظیمات» accordion header sits below status card: $t", settingsTitle > card)
        assertTrue("collapsed summary derived from sections shown before expanding: $t", t.any { it.contains("زبان‌ها، تایپ") })
        assertFalse("settings groups start collapsed: $t", t.contains("زبان‌ها"))
        assertTrue("signed out: one clear sign-in", t.contains("ورود"))

        // Tap «تنظیمات» to expand the accordion and verify all groups appear in order.
        val header = views(activity.window.decorView).first { it.contentDescription?.toString()?.startsWith("تنظیمات") == true }
        assertTrue("collapsed contentDescription includes summary", header.contentDescription.toString().contains("زبان‌ها"))
        header.performClick()
        idle()
        val expanded = texts(activity.window.decorView)
        assertTrue("the card before the groups", expanded.indexOf("تنظیمات") < expanded.indexOf("کیبورد") && expanded.indexOf("کیبورد") < expanded.indexOf("زبان‌ها"))
        for (heading in listOf("کیبورد", "دیکته", "حساب و اشتراک", "حریم خصوصی و راهنما")) {
            assertTrue("heading $heading: $expanded", expanded.contains(heading))
        }
        // Tap again to collapse.
        header.performClick()
        idle()
        assertFalse("settings groups collapse again", texts(activity.window.decorView).contains("زبان‌ها"))
    }

    @Test
    fun `when setup is incomplete, hero card owns the primary CTA and status card becomes compact`() {
        app.denyPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        val t = texts(activity.window.decorView)
        assertTrue("hero CTA button shown: $t", t.contains("دادن اجازه‌ی میکروفون"))
        assertFalse("ready state not shown while setup is incomplete: $t", t.contains("همه‌چیز روبه‌راه است"))
        assertFalse("status card hides competing sign-in button while compact: $t", t.contains("ورود"))
    }

    @Test
    fun `every settings row has an icon, a one-line caption, a 48 dp target and a screen-reader name`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().visible().get()
        idle()
        views(activity.window.decorView).first { it.contentDescription?.toString()?.startsWith("تنظیمات") == true }.performClick()
        idle()
        val rows = views(activity.window.decorView).filter { it.tag is SettingsSection }
        assertTrue("the rows: ${rows.size}", rows.size >= 10)
        val d = context.resources.displayMetrics.density
        for (row in rows) {
            val section = row.tag as SettingsSection
            assertTrue("${section.title} has an icon", section.icon != null)
            assertTrue("${section.title} has a caption", section.caption.isNotBlank())
            assertTrue("${section.title} is ${row.height} px high", row.height >= 48 * d)
            assertTrue("${section.title} is named for the screen reader", row.contentDescription.toString().contains(section.title))
            val caption = views(row).filterIsInstance<TextView>().first { it.text.toString() == section.caption }
            assertEquals("${section.title}: the caption is one line", 1, caption.maxLines)
        }
        val titles = rows.map { (it.tag as SettingsSection).title }
        assertTrue("the keyboard's rows first: $titles", titles.indexOf("زبان‌ها") < titles.indexOf("تنظیمات دیکته"))
        // Review, 3 Dec: no heading over a single row of the same name.
        val headings = listOf("کیبورد", "دیکته", "حساب و اشتراک", "حریم خصوصی و راهنما")
        assertTrue("a row named like its heading: $titles", titles.none { it in headings })
    }

    @Test
    fun `signing out draws the status card again, signed out`() {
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
        assertTrue(texts(activity.window.decorView).contains("یک ساعت دیکته‌ی آنلاین رایگان"))
    }

    // Owner, 3 Dec: the account page showed only a name and a photo. Under them now: the status, the minutes of this
    // period, how the person signed in (masked), the offline models on the phone, and the ways on.
    @Test
    fun `the account page shows the status, the minutes, the masked sign-in and the ways on`() {
        app.grantPermissions(Manifest.permission.RECORD_AUDIO)
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        Prefs(context).accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","phone_number":"09121234567","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        Prefs(context).userDisplayName = "مهدی"
        Prefs(context).userId = "u"
        val gift = DictationSubscription(true, 2700, java.time.OffsetDateTime.now().plusDays(6).toString(), 0, 2, trial = true)
        Prefs(context).subscriptionCache = "u\n" + gift.toJson()
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        idle()
        accountButton(activity).performClick()
        idle()
        val t = texts(activity.window.decorView)
        assertTrue(t.toString(), t.contains("هدیه‌ی ثبت‌نام"))
        assertTrue(t.toString(), t.contains("دقیقه‌های مانده‌ی این دوره"))
        assertTrue(t.toString(), t.contains("دقیقه‌های مصرف‌شده‌ی این دوره"))
        assertTrue(t.toString(), t.contains("۱۵ دقیقه"))
        assertTrue(t.toString(), t.any { it.contains("۰۹۱۲×××۴۵۶۷") })
        assertTrue(t.toString(), t.contains("مدل‌های آفلاین روی این گوشی"))
        assertTrue(t.toString(), t.contains("اشتراک‌ها"))
        assertTrue(t.toString(), t.contains("پشتیبانی"))
        assertTrue(t.toString(), t.contains("خروج"))
        Prefs(context).subscriptionCache = ""
        Prefs(context).userId = ""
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

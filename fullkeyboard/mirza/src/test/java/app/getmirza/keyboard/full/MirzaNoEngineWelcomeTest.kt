package app.getmirza.keyboard.full

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.dictionaries.content.ContactsDictionary
import com.anysoftkeyboard.ui.settings.MainSettingsActivity
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Owner, 26 Nov 2026 (phone screenshot): the "Welcome to AnySoftKeyboard" page opened in Mirza's keyboard (purple bar,
 * "Latest changes for v1.14", the Google Play beta link, the engine's bottom tabs). That page and the engine's setup
 * wizard are not in the app at all, and every way that led to them opens Mirza's own settings. The app is read as
 * Android reads it: the merged manifest and resources.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaNoEngineWelcomeTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val before = MainSettingsActivity.sMirzaSettings

    @Before
    fun asTheAppSetsIt() {
        // MirzaFullKeyboardApp.onCreate (checked by `engine settings are never shown` in the regression test).
        MainSettingsActivity.sMirzaSettings = Intent(app.getmirza.qalam.VoicePanel.ACTION_SETTINGS).setPackage(context.packageName)
    }

    @After
    fun restore() {
        MainSettingsActivity.sMirzaSettings = before
    }

    private fun activities() =
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_ACTIVITIES).activities!!.toList()

    @Test
    fun `the engine's welcome page, launcher entry and setup wizard are not in the app`() {
        val names = activities().map { it.name }
        for (gone in listOf(
            "com.anysoftkeyboard.ui.settings.MainSettingsActivity",
            "com.menny.android.anysoftkeyboard.LauncherSettingsActivity",
            "com.anysoftkeyboard.ui.settings.setup.SetupWizardActivity",
        )) assertFalse("$gone is in the merged manifest", gone in names)
        val foreign = activities().filter { it.exported && !it.name.startsWith("app.getmirza.") }.map { it.name }
        assertEquals("only Mirza's own screens can be opened from outside the app", emptyList<String>(), foreign)
    }

    @Test
    fun `the launcher icon opens Mirza's own screen, and only one icon exists`() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.name }
        assertEquals(listOf("app.getmirza.keyboard.KeyboardActivity"), found)
    }

    /** Android's keyboard list («تنظیمات» beside the keyboard's name) and the settings key read this entry. */
    @Test
    fun `the system keyboard settings entry is Mirza's own screen`() {
        val ime = context.packageManager.getServiceInfo(
            android.content.ComponentName(context, app.getmirza.qalam.FlowKeyboardService::class.java), PackageManager.GET_META_DATA,
        )
        val parser = context.resources.getXml(ime.metaData.getInt("android.view.im"))
        var settings: String? = null
        while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "input-method") {
                settings = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "settingsActivity")
            }
        }
        assertTrue("settings entry: $settings", settings!!.startsWith("app.getmirza."))
        assertTrue("$settings is in the app", settings in activities().map { it.name })
    }

    /**
     * The ways in from the keyboard: the settings key and its menu, the language list's «تنظیمات», the emoji page's
     * settings button and the developer strip. Each asks [MainSettingsActivity.entryIntent], and gets Mirza's settings.
     */
    @Test
    fun `every way into the engine's settings from the keyboard opens Mirza's settings`() {
        val links = listOf(null, "language/layouts", "quick_text", "dev_tools").map { it?.let { l -> Uri.parse("anysoftkeyboard://settings/$l") } }
        for (link in links) {
            val intent = MainSettingsActivity.entryIntent(context, link)
            assertEquals("$link", app.getmirza.qalam.VoicePanel.ACTION_SETTINGS, intent.action)
            assertNull("$link: not the engine's screen", intent.component)
            assertNull("$link: no engine page address", intent.data)
            val opens = context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }
            assertEquals("$link: Mirza's settings", listOf("app.getmirza.keyboard.AccountActivity"), opens)
        }
        // Nothing else in the engine may open the removed screen by its class: Android would not find it.
        val main = File("../ime/app/src/main/java")
        val allowed = setOf(
            "MainSettingsActivity.java", // entryIntent itself
            "ContactsDictionary.java", // behind the host check, see the contacts test below
            "LauncherSettingsActivity.java", // removed from the manifest
        )
        val direct = main.walkTopDown().filter { it.isFile && it.name !in allowed && "/ui/settings/setup/" !in it.path }
            .filter { f -> f.readText().let { "MainSettingsActivity.class" in it || "MainSettingsActivity::class" in it || "SetupWizardActivity.class" in it || "SetupWizardActivity::class" in it } }
            .map { it.name }.toList()
        // MainFragment is a page of the removed screen itself (its «setup» link); nothing outside reaches it.
        assertEquals(listOf("MainFragment.java"), direct)
    }

    /**
     * The way the owner got there: the app has no contacts permission (removed on 24 Nov), so the engine's contacts
     * word list put up a «permission needed» notification whose tap opened the welcome page. Now it puts up nothing.
     */
    @Test
    fun `the contacts word list shows no notification into the engine's settings`() {
        Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS) // it could show one
        val contacts = object : ContactsDictionary(context) {
            fun read() = readWordsFromActualStorage { _, _ -> true }
        }
        val failed = runCatching { contacts.read() }.isFailure
        assertTrue("no permission: the list stays empty", failed)
        val shown = Shadows.shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications
        assertEquals(0, shown.size)
    }
}

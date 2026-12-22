package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.widget.RadioButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.KeyboardActivity
import app.getmirza.qalam.AccountSettingsOffer
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.ModelsPage
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.PreviousKeyboardPage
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
 * Owner, 22 Dec 2026: a person who signs in and whose account already keeps keyboard settings is not asked the setup
 * question; «استفاده از تنظیمات حسابم» is offered, chosen, with «تنظیم از نو» beside it. No account copy, no network or
 * a failure: the question is asked as before.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaOnboardingAccountSettingsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private class Offer(var has: Boolean, var works: Boolean = true) : AccountSettingsOffer {
        var asked = 0
        var used = 0
        var fresh = 0
        override fun prefetch(activity: Activity) = Unit
        override fun available(activity: Activity, done: (Boolean) -> Unit) { asked++; done(has) }
        override fun use(activity: Activity, done: (Boolean) -> Unit) { used++; done(works) }
        override fun fresh(activity: Activity) { fresh++ }
    }

    private object Question : PreviousKeyboardPage {
        var done = 0
        override fun answered(activity: Activity) = false
        override fun choices(activity: Activity): View = View(activity)
        override fun done(activity: Activity) { done++ }
    }

    private object Models : ModelsPage {
        override fun answered(activity: Activity) = false
        override fun view(activity: Activity, redraw: () -> Unit): View = View(activity)
        override fun download(activity: Activity, done: (() -> Unit)?) = Unit
        override fun later(activity: Activity) = Unit
        override fun detach() = Unit
    }

    private val question = "با کدام چیدمان کیبورد راحت‌ترید؟"
    private val useAccount = "استفاده از تنظیمات حسابم"
    private val fromScratch = "تنظیم از نو"

    @Before fun setUp() {
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        KeyboardSettingsExtras.previousKeyboard = Question
        KeyboardSettingsExtras.models = Models
        Question.done = 0
        // Mirza is on and is the phone's keyboard: the first run is past its keyboard step.
        val mirza = InputMethodInfo(context.packageName, "Ime", "Mirza", null)
        shadowOf(context.getSystemService(InputMethodManager::class.java)).setEnabledInputMethodInfoList(listOf(mirza))
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${context.packageName}/.Ime")
        Prefs(context).onboardingCompleted = false
        Prefs(context).onboardingStep = "KEYBOARD"
        Prefs(context).accessToken = "signed-in"
    }

    @After fun tearDown() {
        KeyboardSettingsExtras.sections = null
        KeyboardSettingsExtras.previousKeyboard = null
        KeyboardSettingsExtras.models = null
        KeyboardSettingsExtras.accountSettings = null
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun open(offer: Offer?): Activity {
        KeyboardSettingsExtras.accountSettings = offer
        return Robolectric.buildActivity(KeyboardActivity::class.java).setup().get().also { idle() }
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun texts(a: Activity) = views(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }
    private fun tap(a: Activity, text: String) {
        views(a.window.decorView).filterIsInstance<TextView>().last { it.isShown && it.text.toString() == text }.performClick()
        idle()
    }

    @Test fun `with settings on the account the question is not asked, and the account's are chosen by default`() {
        val offer = Offer(has = true)
        val a = open(offer)
        assertFalse(texts(a).toString(), question in texts(a))
        val choices = views(a.window.decorView).filterIsInstance<RadioButton>()
        assertEquals(listOf(useAccount, fromScratch), choices.map { it.text.toString() })
        assertEquals(listOf(true, false), choices.map { it.isChecked })
        tap(a, "ادامه")
        assertEquals(1, offer.used)
        assertEquals(0, offer.fresh)
        assertEquals("the layout question was never answered by hand", 0, Question.done)
        assertTrue("on to the next page", "مدل‌های میرزا" in texts(a))
        assertFalse(question in texts(a))
    }

    @Test fun `set up from scratch asks the question`() {
        val offer = Offer(has = true)
        val a = open(offer)
        tap(a, fromScratch)
        tap(a, "ادامه")
        assertEquals(0, offer.used)
        assertEquals(1, offer.fresh)
        assertTrue(question in texts(a))
        assertFalse(useAccount in texts(a))
    }

    @Test fun `no settings on the account, or it could not be read - the question is asked`() {
        val offer = Offer(has = false)
        val a = open(offer)
        assertEquals(1, offer.asked)
        assertTrue(question in texts(a))
        assertFalse(useAccount in texts(a))
    }

    @Test fun `settings that could not be applied do not block - the question is asked`() {
        val offer = Offer(has = true, works = false)
        val a = open(offer)
        tap(a, "ادامه")
        assertEquals(1, offer.used)
        assertTrue(question in texts(a))
        tap(a, "ادامه")
        assertEquals(1, Question.done)
    }

    @Test fun `signed out, the account is not asked`() {
        Prefs(context).accessToken = ""
        val offer = Offer(has = true)
        val a = open(offer)
        assertEquals(0, offer.asked)
        assertTrue(question in texts(a))
    }
}

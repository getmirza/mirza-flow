package app.getmirza.keyboard.full

import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.AccountActivity
import app.getmirza.keyboard.KeyboardUpdates
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.ProgressRing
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
 * The bottom of the full keyboard's Settings after the owner's alpha70 phone (3 Dec): the found version's download
 * shows right under the version line — an open ring with the percent — then «نصب», or a clear failure with «دوباره»;
 * and «حریم خصوصی» shows once (the row), with the policy's full text linked from its page.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaSettingsFooterTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private var progress = KeyboardUpdates.Progress(KeyboardUpdates.Phase.NONE)
    private var listener: (() -> Unit)? = null
    private var installs = 0
    private var retries = 0

    @Before fun setUp() {
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${context.packageName}/.Mirza")
        Prefs(context).bubbleEnabled = false
        KeyboardUpdates.manualCheck = { _, done -> done() }
        KeyboardUpdates.progress = { progress }
        KeyboardUpdates.watch = { l -> listener = l; { listener = null } }
        KeyboardUpdates.install = { installs++ }
        KeyboardUpdates.retry = { retries++ }
    }

    @After fun tearDown() {
        KeyboardSettingsExtras.sections = null
        KeyboardUpdates.manualCheck = null
        KeyboardUpdates.progress = null
        KeyboardUpdates.watch = null
        KeyboardUpdates.install = null
        KeyboardUpdates.retry = null
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup && v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun shown(v: View) = views(v).filter { it.visibility == View.VISIBLE }
    private fun texts(v: View) = shown(v).mapNotNull { (it as? TextView)?.text?.toString() }
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun page() = Robolectric.buildActivity(AccountActivity::class.java).setup().get().also { idle() }

    private fun change(p: KeyboardUpdates.Progress) {
        progress = p
        listener!!.invoke()
        idle()
    }

    @Test fun `nothing on offer - only the version line and «بررسی به‌روزرسانی»`() {
        val a = page()
        val t = texts(a.window.decorView)
        assertTrue(t.toString(), t.contains("بررسی به‌روزرسانی"))
        assertFalse(t.toString(), t.any { it.contains("در حال دریافت نسخه‌ی تازه") })
        assertFalse(shown(a.window.decorView).any { it is ProgressRing })
    }

    @Test fun `downloading - an open ring with the percent under the version line, then «نصب» when done`() {
        val a = page()
        change(KeyboardUpdates.Progress(KeyboardUpdates.Phase.DOWNLOADING, 45))
        val t = texts(a.window.decorView)
        assertTrue(t.toString(), t.contains("۴۵٪") && t.contains("در حال دریافت نسخه‌ی تازه…"))
        val ring = shown(a.window.decorView).filterIsInstance<ProgressRing>().single()
        assertEquals(45, ring.percent)
        // The ring alone, no bar under it (owner, 30 Dec 2026).
        assertFalse(views(ring.parent.parent as View).any { it is android.widget.ProgressBar })
        // Under the version line.
        val version = shown(a.window.decorView).first { it is TextView && it.text.toString().contains("، نسخه‌ی") }
        assertTrue(IntArray(2).also { ring.getLocationInWindow(it) }[1] >= IntArray(2).also { version.getLocationInWindow(it) }[1])

        change(KeyboardUpdates.Progress(KeyboardUpdates.Phase.READY))
        assertFalse(shown(a.window.decorView).any { it is ProgressRing })
        shown(a.window.decorView).first { it is TextView && it.text.toString() == "نصب" }.performClick()
        assertEquals(1, installs)
    }

    @Test fun `a failed download says so clearly, and «دوباره» starts it again`() {
        val a = page()
        change(KeyboardUpdates.Progress(KeyboardUpdates.Phase.FAILED))
        val t = texts(a.window.decorView)
        assertTrue(t.toString(), t.contains("دریافت نسخه‌ی تازه کامل نشد. اتصال اینترنت را بررسی کنید و دوباره امتحان کنید."))
        shown(a.window.decorView).first { it is TextView && it.text.toString() == "دوباره" }.performClick()
        assertEquals(1, retries)
    }

    @Test fun `«حریم خصوصی» shows once - the row, whose page links the full policy`() {
        val a = page()
        shown(a.window.decorView).first { it.contentDescription?.toString()?.startsWith("تنظیمات") == true }.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(texts(a.window.decorView).toString(), 1, texts(a.window.decorView).count { it == "حریم خصوصی" })
        val privacy = MirzaPrivacyPage.section(a)
        assertTrue(texts(privacy.view!!).contains("متن کامل سیاست حریم خصوصی"))
    }
}

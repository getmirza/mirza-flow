package app.getmirza.keyboard.full

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Owner, 1 Jan 2027: a tapped link is warned about only when there is a sign of risk; the rest go on untouched. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaLinkGuardTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `true addresses stay quiet`() {
        for (url in listOf(
            "https://shaparak.ir/pay", "https://bpm.shaparak.ir/pgwchannel", "https://adliran.ir", "https://www.adliran.ir/x",
            "https://getmirza.ir/app/keyboard.apk", "https://example.com/news/shaparak-eblagh", "http://example.com",
            "https://sep.shaparak.ir:443/OnlinePG", "https://my_site.example.com",
            "https://yaraneh10.ir", "http://192.168.1.1", "http://10.0.0.1/admin",
        )) assertNull(url, MirzaLinkGuard.reason(url))
    }

    @Test
    fun `copied names, hidden addresses and app files are told`() {
        val fake = MirzaLinkGuard.Reason.FAKE_NAME
        val hidden = MirzaLinkGuard.Reason.HIDDEN_ADDRESS
        for (url in listOf(
            "https://shaparak.ir.pay-bank.site/x", "https://sha-parak.com", "http://adliran-ir.top/a", "https://eblagh.xyz",
            "https://shaparak_ir.example.com", "https://notshaparak.ir",
        )) assertEquals(url, fake, MirzaLinkGuard.reason(url))
        assertEquals(hidden, MirzaLinkGuard.reason("https://shaparak.ir@evil.example/x"))
        assertEquals(hidden, MirzaLinkGuard.reason("http://185.10.20.30/pay"))
        assertEquals(MirzaLinkGuard.Reason.APP_FILE, MirzaLinkGuard.reason("http://files.example.com/Sana.APK?x=1"))
    }

    private fun browser(app: String) {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        shadowOf(context.packageManager).addResolveInfoForIntent(probe, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = app; name = "$app.Main" }
        })
    }

    private fun tap(url: String) = Robolectric.buildActivity(MirzaLinkActivity::class.java, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        .create().get()

    @Test
    fun `off until switched on`() {
        assertFalse(MirzaLinkGuard.isEnabled(context))
        MirzaLinkGuard.setOn(context, true)
        assertTrue(MirzaLinkGuard.isEnabled(context))
        MirzaLinkGuard.setOn(context, false)
        assertFalse(MirzaLinkGuard.isEnabled(context))
    }

    @Test
    fun `a clean link goes on to the other browser`() {
        browser("com.android.chrome")
        val activity = tap("https://example.com/a")
        val next = shadowOf(context).nextStartedActivity
        assertEquals("com.android.chrome", next.`package`)
        assertEquals("https://example.com/a", next.dataString)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `a suspicious link waits at the warning`() {
        browser("com.android.chrome")
        val activity = tap("https://eblagh.xyz")
        assertNull(shadowOf(context).nextStartedActivity)
        assertFalse(activity.isFinishing)
    }

    @Test
    fun `something that is not a web link is not handed on`() {
        browser("com.android.chrome")
        assertTrue(tap("intent://x#Intent;end").isFinishing)
        assertNull(shadowOf(context).nextStartedActivity)
    }
}

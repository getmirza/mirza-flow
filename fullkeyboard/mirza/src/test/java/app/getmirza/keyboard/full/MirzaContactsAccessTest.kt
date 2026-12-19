package app.getmirza.keyboard.full

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Contact names as suggestions (owner, 19 Dec 2026): Play Protect refused a side-loaded keyboard that can read contacts
 * (24 Nov), so the test/site build declares no READ_CONTACTS and shows no switch; only a store build does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaContactsAccessTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `a build that is not a store build declares no contacts permission and offers no switch`() {
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse("READ_CONTACTS is in the site/test manifest", "android.permission.READ_CONTACTS" in asked)
        assertFalse(MirzaContactsAccess.available)
        assertFalse(MirzaContactsAccess.isOn(context))
    }

    @Test
    fun `the explanation screen is registered and not open to other apps`() {
        val info = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, MirzaContactsAccessActivity::class.java), 0,
        )
        assertFalse(info.exported)
        assertTrue(info.excludeFromRecents())
    }

    private fun android.content.pm.ActivityInfo.excludeFromRecents() = (flags and android.content.pm.ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS) != 0
}

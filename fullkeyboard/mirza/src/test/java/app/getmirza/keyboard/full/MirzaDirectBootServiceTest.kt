package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.UserManager
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.anysoftkeyboard.saywhat.PublicNotice
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The phone right after a restart, before its first unlock: the keyboard service must start, make its first input view
 * and open its first field without touching the app's own (credential-protected) storage. Android throws
 * IllegalStateException from getSharedPreferences there; Robolectric does not, so the app and the service here throw it
 * the way Android does while the user is locked. Whatever reads storage on this path fails these tests.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaDirectBootServiceTest.LockedApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDirectBootServiceTest {
    companion object {
        fun lockedPrefs(context: Context): Boolean = context.getSystemService(UserManager::class.java)?.isUserUnlocked == false

        fun refuse(context: Context, name: String) {
            if (lockedPrefs(context)) {
                throw IllegalStateException("SharedPreferences in credential encrypted storage are not available until after user is unlocked ($name)")
            }
        }
    }

    /**
     * The engine's application as the other keyboard tests use it, started while the phone is locked.
     * (MirzaFullKeyboardApp itself is final and starts sign-in and updates; its onCreate is traced by reading.)
     */
    class LockedApp : AnyApplication() {
        override fun createPublicNotices(): List<PublicNotice> = emptyList()
        override fun onSharedPreferencesReady(sp: SharedPreferences) {}
        override fun onCreate() {
            shadowOf(getSystemService(UserManager::class.java)).setUserUnlocked(false)
            super.onCreate()
        }

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            refuse(this, name)
            return super.getSharedPreferences(name, mode)
        }
    }

    /** The real keyboard service; its own storage calls fail while locked, as Android's do. */
    class LockedService : MirzaFullKeyboardService() {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            refuse(this, name)
            return super.getSharedPreferences(name, mode)
        }
    }

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the keyboard starts, makes its view and opens a field while the phone is locked, and again after the unlock`() {
        assertTrue("the application started locked", lockedPrefs(context))
        val service = Robolectric.buildService(LockedService::class.java).create().get()
        assertNotNull("the first input view is made", service.onCreateInputView())
        val info = EditorInfo().apply { packageName = "com.example.lock"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD }
        service.onStartInputView(info, false)
        TestRxSchedulers.drainAllTasks()

        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        context.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        TestRxSchedulers.drainAllTasks()
        service.onFinishInputView(true)
        service.onStartInputView(info, false)
        assertNotNull("the view after the unlock", service.onCreateInputView())
    }

    /** A plain text field (an app that runs before the unlock) and a PIN pad: keys, space and delete are typed while locked. */
    @Test
    fun `typing in a plain field and a PIN pad while the phone is locked reads no storage`() {
        assertTrue(lockedPrefs(context))
        MirzaRatingStore.storeOverride = "bazaar" // a store build counts typing at the end of a field
        val service = Robolectric.buildService(LockedService::class.java).create().get()
        service.onCreateInputView()
        val fields = listOf(
            EditorInfo().apply { packageName = "com.example.notes"; inputType = EditorInfo.TYPE_CLASS_TEXT },
            EditorInfo().apply { packageName = "com.android.systemui"; inputType = EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD },
        )
        for (info in fields) {
            service.onStartInput(info, false)
            service.onStartInputView(info, false)
            for (code in intArrayOf('1'.code, '2'.code, 'a'.code, ' '.code, com.anysoftkeyboard.api.KeyCodes.DELETE)) {
                service.onPress(code)
                service.onKey(code, null, 0, intArrayOf(code), true)
                service.onRelease(code)
            }
            TestRxSchedulers.drainAllTasks()
            service.onFinishInputView(false)
            service.onFinishInput()
        }
        MirzaRatingStore.storeOverride = null
    }
}

package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.AccountActivity
import app.getmirza.keyboard.KeyboardUpdates
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Answer
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Phase
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Route
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.util.concurrent.Executor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The full keyboard's real updater (spec ر۳–ر۶, U1) against a local copy of the site: the list, the download with
 * its checks and resume, the install session, the state on disk, and the settings page's «بررسی به‌روزرسانی».
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaUpdatesTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: UpdateTestServer
    private val events = mutableListOf<String>()
    private val scheduled = mutableListOf<Boolean>()
    private val commits = mutableListOf<Int>()
    private var now = 1_800_000_000_000L
    private val fakeInstaller = MirzaUpdater.Installer { _, expected, _, _ -> commits += expected.versionCode; commits.size }

    @Before
    fun setUp() {
        server = UpdateTestServer()
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
        MirzaUpdater.clearForTests(context)
    }

    @After
    fun tearDown() {
        server.close()
        Monitoring.errors = null
        MirzaUpdates.instance = null
        KeyboardUpdates.manualCheck = null
    }

    private fun config(store: String = "", testUrl: String? = server.listUrl) =
        MirzaUpdateConfig.build(debug = true, channel = "stable", store = store, inAppUpdate = store.isEmpty(), testUrl = testUrl)

    private fun device(can: Boolean = true, sdk: Int = 36) =
        MirzaUpdatePolicy.Device(sdk, 36, can, true, null, context.packageName, false)

    private fun updater(
        config: MirzaUpdateConfig = config(),
        running: Int = 17,
        installer: MirzaUpdater.Installer = fakeInstaller,
        device: MirzaUpdatePolicy.Device = device(),
    ) = MirzaUpdater(
        context = context,
        config = config,
        running = running,
        runningName = "1.0.$running-alpha$running",
        http = OkHttpClient(),
        io = Executor { it.run() },
        main = { _, block -> block() },
        scheduleDownload = { any, _ -> scheduled += any },
        device = { device },
        installer = installer,
        clock = { now },
    ).also { it.onStart() }

    private fun check(u: MirzaUpdater, manual: Boolean = false): Answer? {
        var answer: Answer? = null
        u.check(manual) { a, _ -> answer = a }
        return answer
    }

    @Test
    fun `version N finds N+1 on the test address, downloads it in the background and checks size and fingerprint`() {
        server.publish(18)
        val u = updater()
        assertEquals(Answer.FOUND, check(u))
        assertEquals(18, u.offer?.versionCode)
        assertEquals("1.0.18-alpha18", u.offer?.versionName)
        assertEquals("a background download waits for Wi-Fi", listOf(false), scheduled)
        assertEquals(MirzaUpdater.Download.DONE, u.downloadNow())
        assertEquals(Phase.READY, u.phase)
        assertArrayEquals(server.apk, u.readyFile()!!.readBytes())
        assertTrue(events.toString(), events.any { it.startsWith("full_update_found") && "version_code=18" in it })
        assertTrue(events.toString(), events.any { it.startsWith("full_update_downloaded") && "version_code=18" in it })
        // The same version found again is not a second «found».
        check(u)
        assertEquals(1, events.count { it.startsWith("full_update_found") })
    }

    @Test
    fun `the account's alpha switch is kept from the server and goes with the account`() {
        val prefs = app.getmirza.qalam.Prefs(context)
        assertEquals(false, prefs.alphaUpdates)
        prefs.alphaUpdates = true
        app.getmirza.qalam.MirzaApi(prefs).auth.signOut()
        assertEquals(false, prefs.alphaUpdates)
    }

    @Test
    fun `a cut download resumes from where it stopped`() {
        server.publish(18)
        val u = updater()
        check(u)
        server.cutAfter = 50_000
        assertEquals(MirzaUpdater.Download.RETRY, u.downloadNow())
        assertEquals(Phase.DOWNLOADING, u.phase)
        server.cutAfter = -1
        assertEquals(MirzaUpdater.Download.DONE, u.downloadNow())
        val resumed = server.ranges.last()
        assertNotNull("the second request asks for the rest", resumed)
        assertTrue(resumed!!, resumed.startsWith("bytes=") && resumed != "bytes=0-")
        assertArrayEquals(server.apk, u.readyFile()!!.readBytes())
    }

    @Test
    fun `a damaged file is refused and reported with a short reason`() {
        server.publish(18, sha256 = "b".repeat(64))
        val u = updater()
        check(u)
        assertEquals(MirzaUpdater.Download.BAD, u.downloadNow())
        assertEquals(Phase.FAILED, u.phase)
        assertNull(u.readyFile())
        val failed = events.single { it.startsWith("full_update_failed") }
        assertTrue(failed, "stage=download" in failed && "reason=sha_mismatch" in failed)
        // Nothing is installed from a damaged file, also when the keyboard is hidden.
        u.onKeyboardShown(false)
        assertTrue(commits.isEmpty())
    }

    @Test
    fun `the install session asks for no user action and names this app`() {
        val params = MirzaUpdateInstaller.params("app.getmirza.keyboard.full", 1234)
        fun field(name: String) = PackageInstaller.SessionParams::class.java.getField(name).get(params)
        assertEquals(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED, field("requireUserAction"))
        assertEquals("app.getmirza.keyboard.full", field("appPackageName"))
        assertEquals(1234L, field("sizeBytes"))
        assertEquals(PackageInstaller.SessionParams.MODE_FULL_INSTALL, field("mode"))

        // The real commit, only once the keyboard is hidden.
        server.publish(18)
        // The test file is no real APK: Android's reading of it stands in as "this app, the listed version".
        val u = updater(installer = MirzaUpdater.Installer { file, expected, wanted, register ->
            MirzaUpdateInstaller.commit(context, file, expected, wanted, register) { MirzaUpdateInstaller.Archive(expected.packageName, expected.versionCode.toLong()) }
        })
        check(u)
        u.downloadNow()
        u.onKeyboardShown(true)
        val installer = context.packageManager.packageInstaller
        assertTrue("never while the keyboard shows", installer.allSessions.isEmpty())
        u.onKeyboardShown(false)
        assertEquals(1, installer.allSessions.size)
        assertEquals("app.getmirza.keyboard", installer.allSessions.single().appPackageName)
        assertTrue(events.toString(), events.any { it.startsWith("full_update_install_started") && "route=silent" in it })
    }

    @Test
    fun `what was found and downloaded survives a new process, and the next start reports the install`() {
        server.publish(18)
        val first = updater()
        check(first)
        first.downloadNow()
        val again = updater()
        assertEquals(18, again.offer?.versionCode)
        assertEquals(Phase.READY, again.phase)
        assertNotNull(again.readyFile())

        again.onKeyboardShown(false)
        assertEquals(listOf(18), commits)
        val after = updater(running = 18)
        assertTrue(events.toString(), events.any { it.startsWith("full_update_installed") && "to=18" in it && "route=silent" in it })
        assertNull("the installed version is no longer offered", after.offer)
        assertEquals(MirzaUpdatePolicy.ChipKind.UPDATED, after.chip(typing = false)?.kind)
        assertEquals("• نوار بالا نسخهٔ تازه را نشان می‌دهد", after.noticeNotes)
        after.noticeDone()
        assertNull(updater(running = 18).chip(typing = false))
    }

    @Test
    fun `a store build finds the version but never downloads or installs it`() {
        server.publish(18)
        val u = updater(config = config(store = "bazaar"))
        assertEquals(Answer.FOUND, check(u))
        assertTrue(scheduled.isEmpty())
        assertEquals(MirzaUpdater.Download.NOTHING, u.downloadNow())
        assertEquals(Route.STORE_PAGE, u.route())
        assertFalse(u.installNow(userTapped = true))
        u.onKeyboardShown(false)
        assertTrue(commits.isEmpty())
        assertEquals(MirzaUpdatePolicy.ChipKind.UPDATE, u.chip(typing = false)?.kind)
    }

    @Test
    fun `a silent install that android turns into a prompt waits for a tap from then on`() {
        server.publish(18)
        val u = updater()
        check(u)
        u.downloadNow()
        u.onKeyboardShown(false)
        assertEquals(listOf(18), commits)
        u.onInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("android.content.pm.action.CONFIRM_INSTALL"))
        assertNull("no screen pops up by itself", shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity)
        assertTrue(events.toString(), events.any { it.startsWith("full_update_failed") && "reason=needs_tap" in it })
        val next = updater()
        assertEquals(Route.PROMPT, next.route())
        next.onKeyboardShown(false)
        assertEquals("no second try without a tap", listOf(18), commits)
        assertTrue(next.installNow(userTapped = true))
        assertEquals(listOf(18, 18), commits)
    }

    @Test
    fun `the settings page checks the full keyboard's own lists and says plainly when no server answered`() {
        server.listStatus = 503
        val u = updater()
        MirzaUpdates.instance = u
        MirzaUpdates.installSettingsHook()
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        fun tapCheck() {
            val button = views(activity.window.decorView).first { it is TextView && it.text.toString() == "بررسی به‌روزرسانی" }
            button.performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        fun texts() = views(activity.window.decorView).mapNotNull { (it as? TextView)?.text?.toString() }
        tapCheck()
        assertTrue("the full keyboard's own list was asked", server.listRequests > 0)
        assertTrue(texts().toString(), texts().any { "اینترنت" in it })
        assertFalse(texts().toString(), texts().any { "تازه‌ترین" in it })

        server.listStatus = 200
        server.publish(17)
        tapCheck()
        assertTrue(texts().toString(), texts().any { "تازه‌ترین" in it })
    }

    @Test
    fun `tapping download immediately switches to downloading and shows a progress bar on settings`() {
        server.publish(18)
        val u = updater()
        MirzaUpdates.instance = u
        MirzaUpdates.installSettingsHook()
        var notified = 0
        val listener: () -> Unit = { notified++ }
        u.addListener(listener)
        assertEquals(Answer.FOUND, check(u))
        assertEquals(Phase.IDLE, u.phase)
        u.startDownload(userAsked = true)
        assertEquals(Phase.DOWNLOADING, u.phase)
        assertTrue("listener notified immediately on user tap", notified > 0)
        assertEquals(listOf(false, true), scheduled)
        val activity = Robolectric.buildActivity(AccountActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(
            "progress bar visible on AccountActivity while downloading",
            views(activity.window.decorView).any { it is android.widget.ProgressBar && it.visibility == View.VISIBLE },
        )
        u.removeListener(listener)
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
}

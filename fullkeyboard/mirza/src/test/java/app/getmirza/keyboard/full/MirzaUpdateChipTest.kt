package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import java.util.concurrent.Executor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Spec ر۷ in the real keyboard: the «به‌روزرسانی» chip in the real top bar of the real service, opened on a fake
 * field. A local copy of the site serves the newer version; the real updater finds and downloads it first.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaUpdateChipTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: UpdateTestServer
    private val commits = mutableListOf<Int>()
    private var now = 1_800_000_000_000L

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        server = UpdateTestServer()
        MirzaUpdater.clearForTests(context)
    }

    @After
    fun tearDown() {
        kb.stop()
        server.close()
        MirzaUpdates.instance = null
        Monitoring.errors = null
    }

    private fun updater(running: Int = 17, store: String = "") = MirzaUpdater(
        context = context,
        config = MirzaUpdateConfig.build(debug = true, channel = "stable", store = store, inAppUpdate = store.isEmpty(), testUrl = server.listUrl),
        running = running,
        runningName = "1.0.$running-alpha$running",
        http = OkHttpClient(),
        io = Executor { it.run() },
        main = { _, block -> block() },
        scheduleDownload = { _, _ -> },
        device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
        installer = MirzaUpdater.Installer { _, expected, _, _ -> commits += expected.versionCode; commits.size },
        clock = { now },
    ).also { it.onStart() }

    /** The site has version 18; the keyboard (17) found and downloaded it before this keyboard open. */
    private fun readyUpdate(forced: Boolean = false, store: String = ""): MirzaUpdater {
        server.publish(18, forced = forced)
        val u = updater(store = store)
        u.check(manual = false) { _, _ -> }
        u.downloadNow()
        MirzaUpdates.instance = u
        return u
    }

    /** The first open is voice; a later start opens in the last mode (keys). */
    private fun openKeys() {
        kb.start()
        if (kb.voiceView.visibility == android.view.View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        // The keyboard's window is on screen and draws frames: the notice counts as seen only from a drawn frame (R9).
        kb.putOnScreen()
    }

    private fun names() = kb.buttons(kb.topBar.view).map(kb::name)

    @Test
    fun `the update chip shows in the real top bar when the keyboard opens and goes when typing starts`() {
        readyUpdate()
        openKeys()
        assertTrue(names().toString(), "به‌روزرسانی" in names())
        assertTrue("it can be closed", "بستن" in names())
        kb.type("س")
        assertFalse(names().toString(), "به‌روزرسانی" in names())
        assertTrue(kb.field.value.endsWith("س"))
        kb.closeAndOpen()
        assertTrue("back at the next open", "به‌روزرسانی" in names())
    }

    @Test
    fun `a fresh copy's chip comes before the update chip, which comes back after the paste`() {
        readyUpdate()
        openKeys()
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "متن تازه"))
        kb.idle()
        kb.closeAndOpen()
        assertFalse(names().toString(), "به‌روزرسانی" in names())
        val paste = kb.buttons(kb.topBar.view).first { kb.name(it).startsWith("چسباندن") }
        paste.performClick()
        kb.idle()
        assertTrue(kb.field.value.endsWith("متن تازه"))
        assertTrue(names().toString(), "به‌روزرسانی" in names())
    }

    @Test
    fun `a dismissed update stays away on the next open, a forced one has no close button and the keys still type`() {
        readyUpdate()
        openKeys()
        kb.tap(kb.topBar.view, "بستن")
        assertFalse("به‌روزرسانی" in names())
        kb.closeAndOpen()
        assertFalse("not again", "به‌روزرسانی" in names())
        now += 24 * 60 * 60 * 1000L
        kb.closeAndOpen()
        // Spec ر۷ (owner, 3 Azar 1405): «کاربر بتواند ببندد و تا نسخهٔ بعد دوباره نیاید».
        assertFalse("still away after a day: until the next version", "به‌روزرسانی" in names())

        server.publish(19, forced = true)
        MirzaUpdates.instance!!.check(manual = true) { _, _ -> }
        kb.closeAndOpen()
        assertTrue(names().toString(), "به‌روزرسانی" in names())
        assertFalse("a forced update cannot be closed", "بستن" in names())
        kb.type("سلام")
        assertTrue("typing is never blocked", kb.field.value.endsWith("سلام"))
    }

    @Test
    fun `after a silent install the real top bar says «میرزا به‌روز شد» once and opens what is new`() {
        val before = readyUpdate()
        before.onKeyboardShown(false) // the keyboard was hidden: the silent install was committed
        assertEquals(listOf(18), commits)
        MirzaUpdates.instance = updater(running = 18) // the new version's first start
        openKeys()
        assertTrue(kb.views(kb.topBar.view).any { (it as? android.widget.TextView)?.text?.toString() == "میرزا به‌روز شد" && kb.shown(it, kb.topBar.view) })
        kb.tap(kb.topBar.view, "تازه‌ها")
        val started = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(MirzaWhatsNewActivity::class.java.name, started.component?.className)
        kb.closeAndOpen()
        assertFalse("once only", kb.views(kb.topBar.view).any { (it as? android.widget.TextView)?.text?.toString() == "میرزا به‌روز شد" && kb.shown(it, kb.topBar.view) })
    }

    @Test
    fun `an update from a store or a file says it too, a first install does not`() {
        fun notice() = kb.views(kb.topBar.view).any { (it as? android.widget.TextView)?.text?.toString() == "میرزا به‌روز شد" && kb.shown(it, kb.topBar.view) }
        MirzaUpdates.instance = updater(running = 17)
        openKeys()
        assertFalse(notice())
        kb.closeAndOpen()
        MirzaUpdates.instance = updater(running = 18)
        kb.closeAndOpen()
        assertTrue(notice())
    }

    /** Emulator, 25 Nov: a key pressed at once hid the notice before the keyboard closed, and it came back at the next open. */
    @Test
    fun `the notice seen once does not come back, also when typing started at once`() {
        readyUpdate().onKeyboardShown(false)
        MirzaUpdates.instance = updater(running = 18)
        openKeys()
        fun notice() = kb.views(kb.topBar.view).any { (it as? android.widget.TextView)?.text?.toString() == "میرزا به‌روز شد" && kb.shown(it, kb.topBar.view) }
        assertTrue(notice())
        kb.type("س")
        assertFalse(notice())
        kb.closeAndOpen()
        kb.press(com.anysoftkeyboard.api.KeyCodes.DELETE)
        kb.closeAndOpen()
        assertFalse("seen once is enough", notice())
    }

    @Test
    fun `a tap on the chip goes to the install, or to the store page in a store build`() {
        readyUpdate()
        openKeys()
        kb.tap(kb.topBar.view, "به‌روزرسانی")
        val started = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(MirzaUpdateActivity::class.java.name, started.component?.className)
        assertEquals(MirzaUpdateActivity.MODE_INSTALL, started.getStringExtra(MirzaUpdateActivity.EXTRA_MODE))
        kb.stop()

        MirzaUpdater.clearForTests(context)
        readyUpdate(store = "bazaar")
        openKeys()
        kb.tap(kb.topBar.view, "به‌روزرسانی")
        val store = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(Uri.parse("bazaar://details?id=${context.packageName}"), store.data)
        assertTrue(commits.isEmpty())
    }

    // ---- Wave 2b review (U-5, D-5) ----

    private fun notice() = kb.views(kb.topBar.view).any { (it as? android.widget.TextView)?.text?.toString() == "میرزا به‌روز شد" && kb.shown(it, kb.topBar.view) }

    @Test
    fun `U-5 a notice hidden behind a fresh clipboard chip is not counted as seen, and is once it shows`() {
        readyUpdate().onKeyboardShown(false)
        MirzaUpdates.instance = updater(running = 18)
        kb.start() // the first open is voice: no top bar on screen, the notice is not seen
        kb.attachWindow()
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "متن تازه"))
        kb.idle()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertFalse("the clipboard chip comes first", notice())
        assertEquals("not seen yet", MirzaUpdatePolicy.ChipKind.UPDATED, MirzaUpdates.instance!!.chip(false)?.kind)
        kb.closeAndOpen()
        assertEquals("not seen after the close", MirzaUpdatePolicy.ChipKind.UPDATED, MirzaUpdates.instance!!.chip(false)?.kind)
        assertFalse("the clipboard chip still comes first", notice())
        kb.buttons(kb.topBar.view).first { kb.name(it).startsWith("چسباندن") }.performClick()
        kb.idle()
        assertTrue("the clipboard chip went: the notice shows now: ${names()} field=${kb.field.value}", notice())
        kb.closeAndOpen()
        assertFalse("seen once is enough", notice())
    }

    @Test
    fun `U-5 D-5 a password field shows no update chip`() {
        readyUpdate()
        openKeys()
        assertTrue("به‌روزرسانی" in names())
        kb.open(kb.textField().apply { inputType = android.view.inputmethod.EditorInfo.TYPE_CLASS_TEXT or android.view.inputmethod.EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        assertFalse(names().toString(), "به‌روزرسانی" in names())
        kb.open(kb.textField())
        assertTrue("back in an ordinary field", "به‌روزرسانی" in names())
    }

    @Test
    fun `R9 a notice shown by switching from voice to keys counts as seen`() {
        readyUpdate().onKeyboardShown(false)
        MirzaUpdates.instance = updater(running = 18)
        kb.start() // voice first
        kb.attachWindow()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.idle()
        assertTrue("shown in the keys' bar", notice())
        kb.closeAndOpen()
        assertFalse("seen once is enough", notice())
    }
}

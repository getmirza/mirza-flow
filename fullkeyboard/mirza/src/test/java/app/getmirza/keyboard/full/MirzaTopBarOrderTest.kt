package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import java.util.concurrent.Executor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Wave 2b review X-2: with my own word, the digits and the updates merged, the real top bar shows one row at a time,
 * in this order: suggestions while typing, then «بیشتر» or the «میرزا» row when open, then the clipboard chip, then
 * the update chip, then the buttons.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTopBarOrderTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: UpdateTestServer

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
    }

    /** Which row the real bar shows now. */
    private fun row(): String {
        val names = kb.buttons(kb.topBar.view).map(kb::name)
        return when {
            kb.service.strip().isNotEmpty() && kb.topBar.view.background.let { (it as? android.graphics.drawable.ColorDrawable)?.color == android.graphics.Color.TRANSPARENT } -> "suggestions"
            tr("ویراستاری", "Proofread") in names || ServerActionState.Button.SIGN_IN.label in names -> "ai"
            tr("خصوصی", "Private") in names -> "more"
            names.any { it.startsWith("چسباندن") } -> "clip"
            "به‌روزرسانی" in names -> "update"
            tr("ایموجی", "Emoji") in names -> "buttons"
            else -> "? $names"
        }
    }

    @Test
    fun `X-2 one row at a time - suggestions, the open row, the clipboard chip, the update chip, the buttons`() {
        server.publish(18)
        val u = MirzaUpdater(
            context = context,
            config = MirzaUpdateConfig.build(debug = true, channel = "stable", store = "", inAppUpdate = true, testUrl = server.listUrl),
            running = 17, runningName = "1.0.17-alpha17", http = OkHttpClient(), io = Executor { it.run() },
            main = { _, block -> block() }, scheduleDownload = { _, _ -> },
            device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
            installer = MirzaUpdater.Installer { _, _, _, _ -> null },
        ).also { it.onStart() }
        u.check(manual = false) { _, _ -> }
        u.downloadNow()
        MirzaUpdates.instance = u
        kb.start(mapOf("تهارن" to "تهران"))
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertEquals("update", row())

        // «بیشتر» and the «میرزا» row are opened from the buttons: closing the update chip shows them; a copy made
        // while a row is open waits behind it.
        kb.tap(kb.topBar.view, tr("بستن", "Close"))
        assertEquals("buttons", row())
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        assertEquals("more", row())
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "متن تازه"))
        kb.idle()
        assertEquals("«بیشتر» open stays before a fresh copy", "more", row())
        kb.tap(kb.topBar.view, tr("بستن", "Close"))
        assertEquals("then the clipboard chip", "clip", row())
        kb.closeAndOpen()
        assertEquals("the copy is still fresh: the chip, not the closed update", "clip", row())

        kb.type("تها")
        assertEquals("typing: suggestions first", "suggestions", row())
        kb.space()
        kb.closeAndOpen()
        assertEquals("the copy was passed by typing and the update closed: the buttons", "buttons", row())
        kb.tap(kb.topBar.view, tr("هوش مصنوعی میرزا", "Mirza AI"))
        assertEquals("ai", row())
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "متن دیگر"))
        kb.idle()
        assertEquals("the «میرزا» row open stays before a fresh copy", "ai", row())
        server.publish(19)
        u.check(manual = true) { _, _ -> }
        kb.closeAndOpen()
        assertEquals("a newer version and a fresh copy: the copy first", "clip", row())
        kb.tap(kb.topBar.view, tr("بستن", "Close"))
        assertEquals("then the update chip", "update", row())
    }
}

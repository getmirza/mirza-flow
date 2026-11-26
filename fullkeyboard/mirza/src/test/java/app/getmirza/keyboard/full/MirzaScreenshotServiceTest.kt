package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputContentInfo
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Screenshots in the real full keyboard (spec ک۵, ک۶; B4): the real service on a fake field, its real top bar and
 * clipboard page; only the phone's image library is a fake ([MirzaScreenshotTest.FakeSource]).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaScreenshotServiceTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val source = MirzaScreenshotTest.FakeSource(null)
    private var nextId = 100L

    private val sendChip get() = tr("فرستادن عکس صفحه", "Send screenshot")
    private val clipButton get() = tr("کلیپ‌بورد", "Clipboard")

    private fun newScreenshot() { source.shot = Shot(++nextId, "content://media/external/images/media/$nextId", System.currentTimeMillis() - 5_000) }

    private fun start(granted: Boolean) {
        // FileProvider keeps each authority's folders in a static cache; every Robolectric test has new folders.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        if (granted) shadowOf(context as android.app.Application).grantPermissions(MirzaImageAccess.permission)
        else shadowOf(context as android.app.Application).denyPermissions(MirzaImageAccess.permission)
        MirzaShots.testSource = source
        MirzaShots.testIo = java.util.concurrent.Executor { it.run() }
        kb.start()
        MirzaImageAccess.setChipDone(context, -1)
        MirzaImageAccess.setDeclined(context, false)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaShots.testSource = null
        MirzaShots.testIo = null
    }

    private fun chipShown() = kb.buttons(kb.topBar.view).any { kb.name(it) == sendChip }
    private fun pageViews() = kb.views(kb.clipPanel.view).filter { kb.shown(it, kb.clipPanel.view) }

    @Test
    fun `ک۵ without image access the real clipboard pastes and the image library is never touched`() {
        start(granted = false)
        newScreenshot()
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "سلام"))
        kb.reopen()
        // The copied-text chip is in the bar: closing it brings the clipboard button back.
        kb.tap(kb.topBar.view, tr("بستن", "Close"))
        kb.tap(kb.topBar.view, clipButton)
        assertTrue(kb.clipPanel.isShowing)
        // The first card: the copied text (saved in the history, or the system clip before it is).
        kb.views(kb.clipPanel.view).first { it.tag is Long }.performClick()
        kb.idle()
        assertTrue(kb.field.value, kb.field.value.endsWith("سلام"))
        assertFalse(chipShown())
        assertTrue("the access offer is on the page", pageViews().any { it.tag == MirzaShotCard.TAG_ASK })
        assertEquals("no read, no watch, no open", 0, source.calls)
    }

    @Test
    fun `ک۶ the chip sends a screenshot by image commit into a field that takes images`() {
        start(granted = true)
        val field = ImageField()
        val info = EditorInfo().apply {
            packageName = "org.telegram.messenger"
            inputType = InputType.TYPE_CLASS_TEXT
            EditorInfoCompat.setContentMimeTypes(this, arrayOf("image/*", "image/png", "image/gif"))
        }
        newScreenshot()
        kb.im.restartInput(field, info)
        kb.settle()
        assertTrue("the chip shows: ${kb.buttons(kb.topBar.view).map(kb::name)}", chipShown())
        kb.tap(kb.topBar.view, sendChip)
        kb.settle()
        val sent = field.committed.single()
        assertEquals(kb.service.packageName, sent.contentUri.authority)
        assertEquals("image/png", sent.description.getMimeType(0))
        assertEquals("no share sheet", null, shadowOf(kb.service).nextStartedActivity)
        assertFalse("the chip went", chipShown())
    }

    @Test
    fun `ک۶ the chip opens the share sheet in a field that does not take images`() {
        start(granted = true)
        newScreenshot()
        kb.reopen()
        kb.settle()
        assertTrue(chipShown())
        kb.tap(kb.topBar.view, sendChip)
        kb.settle()
        val chooser = shadowOf(kb.service).nextStartedActivity ?: shadowOf(context as android.app.Application).nextStartedActivity
        assertNotNull("started: none; snack/log: " + org.robolectric.shadows.ShadowLog.getLogs().takeLast(15).joinToString("\n") { it.tag + ": " + it.msg + " " + it.throwable }, chooser)
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
    }

    @Test
    fun `ک۵ private mode shows no screenshot chip and no card`() {
        start(granted = true)
        kb.service.privateMode(true)
        newScreenshot()
        val before = source.calls
        kb.reopen()
        kb.settle()
        assertFalse(chipShown())
        kb.tap(kb.topBar.view, clipButton)
        assertTrue(kb.clipPanel.isShowing)
        assertTrue(pageViews().none { it.tag == MirzaShotCard.TAG || it.tag == MirzaShotCard.TAG_ASK })
        assertEquals("nothing read in private mode", before, source.calls)
    }

    @Test
    fun `ک۵ a password field shows no screenshot chip and no card`() {
        start(granted = true)
        newScreenshot()
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        kb.settle()
        assertFalse(chipShown())
        kb.tap(kb.topBar.view, clipButton)
        assertTrue(pageViews().none { it.tag == MirzaShotCard.TAG || it.tag == MirzaShotCard.TAG_ASK })
    }

    /** A messenger's field that takes images and records them. */
    private class ImageField : android.view.inputmethod.BaseInputConnection(View(ApplicationProvider.getApplicationContext()), true) {
        val committed = mutableListOf<InputContentInfo>()
        override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean {
            committed += inputContentInfo
            return true
        }
    }
}

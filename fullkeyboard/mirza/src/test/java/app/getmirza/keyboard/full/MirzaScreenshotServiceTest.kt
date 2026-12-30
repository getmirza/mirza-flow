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
import org.junit.Assert.assertNull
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
    /** The image worker waits: the test decides when a read or a send finishes. */
    private var holdIo = false
    private val held = ArrayDeque<Runnable>()
    private fun finishIo() { holdIo = false; while (held.isNotEmpty()) held.removeFirst().run(); kb.settle() }

    private val sendChip get() = tr("فرستادن عکس صفحه", "Send screenshot")
    private val clipButton get() = tr("کلیپ‌بورد", "Clipboard")

    private fun newScreenshot() { source.shot = Shot(++nextId, "content://media/external/images/media/$nextId", System.currentTimeMillis() - 5_000) }

    private fun start(granted: Boolean) {
        // FileProvider keeps each authority's folders in a static cache; every Robolectric test has new folders.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        if (granted) shadowOf(context as android.app.Application).grantPermissions(MirzaImageAccess.permission)
        else shadowOf(context as android.app.Application).denyPermissions(MirzaImageAccess.permission)
        KeyboardHarness.shotSource = source
        KeyboardHarness.shotIo = java.util.concurrent.Executor { if (holdIo) held += it else it.run() }
        kb.start()
        MirzaImageAccess.setChipDone(context, -1)
        MirzaImageAccess.setDeclined(context, false)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
    }

    @After
    fun tearDown() {
        kb.stop()
        KeyboardHarness.shotSource = null
        KeyboardHarness.shotIo = null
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

    /** Owner, 28 Nov (Samsung's bar beside ours): "a thin card with the picture looks much better; it shows a thumbnail". */
    @Test
    fun `ک۵ the screenshot chip shows the screenshot itself as a small picture`() {
        source.thumb = android.graphics.Bitmap.createBitmap(40, 80, android.graphics.Bitmap.Config.ARGB_8888)
        start(granted = true)
        newScreenshot()
        kb.reopen()
        kb.settle()
        assertTrue(chipShown())
        val chip = kb.views(kb.topBar.view).single { kb.name(it) == sendChip }
        val picture = kb.views(chip).filterIsInstance<android.widget.ImageView>().single { it.tag == "chip-thumb" }
        val drawn = picture.drawable as? android.graphics.drawable.BitmapDrawable
        assertTrue("the screenshot's own picture: ${picture.drawable}", drawn?.bitmap === source.thumb)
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
        kb.tap(kb.topBar.view, tr("ابزارها", "Tools"))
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

    // ---- review 1: field changes during a load or a send; sensitive kinds ----

    private val decor get() = kb.service.window.window!!.decorView
    private fun cropShown() = kb.views(decor).any { it is MirzaCropPanel.CropView && kb.shown(it, decor) }
    private fun password() = EditorInfo().apply { packageName = "com.example.bank"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
    private fun chat() = EditorInfo().apply {
        packageName = "org.telegram.messenger"
        fieldId = 7
        inputType = InputType.TYPE_CLASS_TEXT
        EditorInfoCompat.setContentMimeTypes(this, arrayOf("image/*"))
    }

    private fun chipThenCrop() {
        source.thumb = android.graphics.Bitmap.createBitmap(40, 80, android.graphics.Bitmap.Config.ARGB_8888)
        newScreenshot()
        kb.reopen()
        kb.settle()
        assertTrue(chipShown())
    }

    @Test
    fun `ک۷ the crop page opens from the chip, and private mode closes it`() {
        start(granted = true)
        chipThenCrop()
        kb.tap(kb.topBar.view, tr("بریدن و فرستادن", "Crop and send"))
        kb.settle()
        assertTrue("the crop page shows", cropShown())
        kb.service.privateMode(true)
        kb.settle()
        assertFalse("private mode closes the crop page", cropShown())
    }

    /** Owner, 28 Nov: "crop must be full screen; it is too small to edit". Back on the keys, the usual height again. */
    @Test
    fun `ک۷ the crop page takes most of the screen, and the keyboard is its usual height after it`() {
        start(granted = true)
        val root = kb.keysView.parent as android.widget.FrameLayout
        fun layout(): Int {
            root.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.AT_MOST))
            root.layout(0, 0, 411, root.measuredHeight)
            return root.measuredHeight
        }
        val keys = layout()
        chipThenCrop()
        kb.tap(kb.topBar.view, tr("بریدن و فرستادن", "Crop and send"))
        kb.settle()
        assertTrue(cropShown())
        val crop = kb.views(decor).filterIsInstance<MirzaCropPanel.CropView>().single()
        assertTrue("the crop page is most of the 891 px screen: ${layout()}", layout() >= 891 * 8 / 10)
        assertTrue("the picture has most of it: ${crop.height}", crop.height >= 891 * 7 / 10)
        kb.tap(decor, tr("بازگشت", "Back"))
        kb.settle()
        assertFalse(cropShown())
        assertEquals("the keyboard is its usual height again", keys, layout())
    }

    @Test
    fun `ک۷ a picture that loads after the field turned into a password field never opens the crop page`() {
        start(granted = true)
        chipThenCrop()
        holdIo = true
        kb.tap(kb.topBar.view, tr("بریدن و فرستادن", "Crop and send"))
        kb.open(password())
        finishIo()
        assertFalse(cropShown())
    }

    @Test
    fun `ک۷ a picture that loads after another field opened never opens the crop page`() {
        start(granted = true)
        chipThenCrop()
        holdIo = true
        kb.tap(kb.topBar.view, tr("بریدن و فرستادن", "Crop and send"))
        kb.reopen()
        finishIo()
        assertFalse(cropShown())
    }

    @Test
    fun `ک۵ private mode turned on with the clipboard page open removes the screenshot card`() {
        start(granted = true)
        newScreenshot()
        kb.reopen()
        kb.settle()
        kb.tap(kb.topBar.view, tr("بستن", "Close"))
        kb.tap(kb.topBar.view, clipButton)
        // Since 28 Nov the screenshot is a card in the history itself (owner: "a screenshot is a copy too").
        assertTrue("the card shows", pageViews().any { it.tag == "thumb" })
        kb.service.privateMode(true)
        kb.settle()
        assertTrue("no card in private mode", pageViews().none { it.tag == "thumb" || it.tag == MirzaShotCard.TAG })
    }

    @Test
    fun `ک۶ a send that finishes after another chat of the same app opened commits nothing there`() {
        start(granted = true)
        val chatA = ImageField()
        newScreenshot()
        kb.im.restartInput(chatA, chat())
        kb.settle()
        assertTrue(chipShown())
        holdIo = true
        kb.tap(kb.topBar.view, sendChip)
        val chatB = ImageField()
        kb.im.restartInput(chatB, chat()) // the same app and field id: another chat
        finishIo()
        assertTrue("nothing in chat A", chatA.committed.isEmpty())
        assertTrue("nothing in chat B", chatB.committed.isEmpty())
        val chooser = shadowOf(kb.service).nextStartedActivity ?: shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals("the share sheet lets the person choose", Intent.ACTION_CHOOSER, chooser?.action)
    }

    @Test
    fun `ک۶ a send that finishes after the keyboard closed commits nothing and opens no share sheet`() {
        start(granted = true)
        val chatA = ImageField()
        newScreenshot()
        kb.im.restartInput(chatA, chat())
        kb.settle()
        holdIo = true
        kb.tap(kb.topBar.view, sendChip)
        kb.service.onFinishInputView(true)
        finishIo()
        assertTrue(chatA.committed.isEmpty())
        assertNull(shadowOf(kb.service).nextStartedActivity ?: shadowOf(context as android.app.Application).nextStartedActivity)
    }

    /** In a field of [info]: no chip and no read of the phone's images. */
    private fun assertNoShots(info: EditorInfo) {
        start(granted = true)
        newScreenshot()
        val before = source.calls
        kb.open(info)
        kb.settle()
        assertFalse("no chip", chipShown())
        assertEquals("no read of the image library", before, source.calls)
    }

    private fun field(type: Int, hint: String? = null) = EditorInfo().apply { packageName = "com.example.form"; inputType = type; hintText = hint }

    @Test
    fun `ک۵ a phone number field shows no screenshot`() = assertNoShots(field(InputType.TYPE_CLASS_PHONE))

    @Test
    fun `ک۵ a number field shows no screenshot`() = assertNoShots(field(InputType.TYPE_CLASS_NUMBER))

    @Test
    fun `ک۵ a one-time code field shows no screenshot`() = assertNoShots(field(InputType.TYPE_CLASS_NUMBER, "کد تایید"))

    @Test
    fun `ک۵ a card number field shows no screenshot`() = assertNoShots(field(InputType.TYPE_CLASS_NUMBER, "شماره کارت"))

    @Test
    fun `ک۵ an e-mail field shows no screenshot`() = assertNoShots(field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))

    @Test
    fun `ک۵ an address field shows the screenshot chip`() {
        start(granted = true)
        newScreenshot()
        kb.open(field(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI))
        kb.settle()
        assertTrue(chipShown())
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

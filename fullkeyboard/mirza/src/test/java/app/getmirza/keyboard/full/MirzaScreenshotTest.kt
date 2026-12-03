package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputContentInfo
import android.widget.TextView
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots, image send and crop (spec ک۵–ک۷, work package B4), on the real clipboard, page, chip rules, sender and
 * crop writer. The phone's image library is a fake [ShotSource] that counts every read; the permission is Android's
 * own check (Robolectric denies it until a test grants it).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaScreenshotTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private var privateMode = false
    private var passwordField = false
    private val pasted = mutableListOf<String>()
    private val actions = mutableListOf<Pair<ShotAction, Shot?>>()
    private val started = mutableListOf<MirzaClipboard>()
    private var now = 1_800_000_000_000L

    /** The phone's image library: one picture, and every call counted. */
    class FakeSource(var shot: Shot?, var picture: ByteArray = png(40, 80)) : ShotSource {
        var calls = 0
        var watching = 0
        override fun newest(): Shot? { calls++; return shot }
        override fun open(shot: Shot): InputStream { calls++; return ByteArrayInputStream(picture) }
        var thumb: Bitmap? = null
        override fun thumbnail(shot: Shot, px: Int): Bitmap? { calls++; return thumb }
        override fun watch(onChange: () -> Unit): () -> Unit { calls++; watching++; return { watching-- } }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("shots").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        MirzaClipStore.setLastSeen(context, "")
        MirzaImageAccess.setDeclined(context, false)
        MirzaImageAccess.setChipDone(context, -1)
        shadowOf(context).denyPermissions(MirzaImageAccess.permission)
        // FileProvider keeps each authority's folders in a static cache; every Robolectric test has new folders.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
    }

    @After
    fun tearDown() = started.forEach { it.stop() }

    private fun grant() = shadowOf(context).grantPermissions(MirzaImageAccess.permission)
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun shots(source: ShotSource) = MirzaShots(
        context,
        blocked = { privateMode || passwordField },
        source = source,
        io = { it.run() },
        now = { now },
    )

    private fun clipboard() = MirzaClipboard(context, isPrivate = { privateMode }, store = MirzaClipStore(File(dir, "history.txt"), { it.run() }, { it.run() }))
        .also { it.start(); started += it }

    private fun page(clipboard: MirzaClipboard, shots: MirzaShots?) =
        MirzaClipboardPanel(context, TopBarPalette.LIGHT, clipboard, onPaste = { pasted += it }, onKeys = {}, shots = shots, onShot = { a, s -> actions += a to s }).apply {
            view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun tagged(v: View, tag: Any) = views(v).filter { it.tag == tag && it.visibility == View.VISIBLE }

    private fun fresh(id: Long = 7, ageMs: Long = 10_000) = Shot(id, "content://media/external/images/media/$id", now - ageMs)

    // ---- ک۵: access at first use; without it, the clipboard works and no image code runs ----

    @Test
    fun `ک۵ without image access the clipboard works and no image code runs`() {
        val source = FakeSource(fresh())
        val shots = shots(source)
        system.setPrimaryClip(ClipData.newPlainText("", "متن کپی شده"))
        val clipboard = clipboard()
        clipboard.onStartInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
        shots.onStartInput()
        shots.refresh()
        val page = page(clipboard, shots)
        page.show(800, 0)
        idle()

        assertEquals(listOf("متن کپی شده"), page.shownItems.map { it.text })
        // The copy is kept in the history at the keyboard's open (owner's phone, 1 Dec), so its tile is the saved item.
        page.view.findViewWithTag<View>(page.shownItems.single().id).performClick()
        assertEquals(listOf("متن کپی شده"), pasted)
        assertNull("no screenshot chip", shots.chip.shown)
        assertEquals("the image library is never read, watched or opened", 0, source.calls)
        assertEquals(0, shots.reads)
        // The first use: the page offers access in one sentence, and nothing more.
        assertEquals(1, tagged(page.view, MirzaShotCard.TAG_ASK).size)
        assertTrue(tagged(page.view, MirzaShotCard.TAG).isEmpty())
    }

    @Test
    fun `ک۵ «اجازه» opens the explanation, «نه، ممنون» is remembered and the page stops asking`() {
        val shots = shots(FakeSource(fresh()))
        val clipboard = clipboard()
        val page = page(clipboard, shots)
        page.show(800, 0)
        tagged(page.view, "allow").single().performClick()
        assertEquals(ShotAction.ALLOW to null, actions.last())

        tagged(page.view, "not-now").single().performClick()
        assertEquals(ShotAction.NOT_NOW, actions.last().first)
        assertTrue(tagged(page.view, MirzaShotCard.TAG_ASK).isEmpty())
        assertTrue(MirzaImageAccess.declined(context))
        page.hide(); page.show(800, 0)
        assertTrue("not asked again", tagged(page.view, MirzaShotCard.TAG_ASK).isEmpty())
        // Owner, 1 Dec: screenshots never showed and nothing said why. After «نه» one quiet line stays, and a tap on
        // it opens the explanation again.
        val line = tagged(page.view, MirzaShotCard.TAG_ASK_AGAIN).single()
        assertTrue(views(line).filterIsInstance<TextView>().any { it.text == "برای دیدن اسکرین‌شات‌ها اینجا بزنید و اجازه بدهید." })
        line.performClick()
        assertEquals(ShotAction.ALLOW to null, actions.last())
    }

    @Test
    fun `ک۵ when android no longer asks, «اجازه می‌دهم» opens the app's page in android settings`() {
        MirzaImageAccess.setDeclined(context, true)
        // Android refused for real before (it showed its question and the person said no): it no longer asks.
        MirzaImageAccess.setAndroidRefused(context, true)
        val activity = org.robolectric.Robolectric.buildActivity(MirzaImageAccessActivity::class.java).setup().get()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        views(dialog.window!!.decorView).filterIsInstance<TextView>().first { it.text == "اجازه می‌دهم" }.performClick()
        idle()
        // Denied at once, and Android would not explain again: it answers by itself from now on.
        activity.onRequestPermissionsResult(41, arrayOf(MirzaImageAccess.permission), intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED))
        val next = shadowOf(activity).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, next?.action)
        assertEquals("package:" + context.packageName, next?.dataString)
    }

    @Test
    fun `ک۵ screenshots are found in every usual screenshots folder and nowhere else`() {
        // Review of alpha53 (1 Dec), finding 5: a file named «Screenshot…» saved by a messenger is not one the person
        // took, and the explanation says «گرفته‌اید». Only a screenshots folder counts.
        val (selection, args) = MediaStoreShotSource.selection("relative_path")
        assertEquals("(relative_path LIKE ? OR bucket_display_name LIKE ?)", selection)
        assertEquals(listOf("%Screenshot%", "%Screenshot%"), args.toList())
        for ((path, bucket) in listOf(
            "Pictures/Screenshots/" to "Screenshots", // Pixel
            "DCIM/Screenshots/" to "Screenshots", // Samsung, Xiaomi, OnePlus
            "Pictures/Screenshot/" to "Screenshot",
            "DCIM/screenshots/" to "screenshots",
            null to "Screenshots", // Android 9: only the folder name
        )) assertTrue("$path $bucket", MediaStoreShotSource.isScreenshotFolder(path, bucket))
        for ((path, bucket) in listOf(
            "Pictures/Telegram/" to "Telegram",
            "Download/" to "Download",
            "DCIM/Camera/" to "Camera",
            null to null,
        )) assertFalse("$path $bucket", MediaStoreShotSource.isScreenshotFolder(path, bucket))
    }

    // Review of alpha53 (1 Dec), finding 7: Android 11+ answers «denied» with no explanation also when its question was
    // closed without an answer. That is not «blocked»: as for the microphone (MicPermission), only a real refusal
    // before, or a second unanswered question in a row, sends the person to Android's settings.
    @Test
    fun `ک۵ a closed android question after mirza's «نه» does not open android settings, a second one in a row does`() {
        MirzaImageAccess.setDeclined(context, true)
        /** Android's settings page, if the activity opened it (Robolectric also lists the permission request itself). */
        fun askAndClose(): android.content.Intent? {
            val activity = org.robolectric.Robolectric.buildActivity(MirzaImageAccessActivity::class.java).setup().get()
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            views(dialog.window!!.decorView).filterIsInstance<TextView>().first { it.text == "اجازه می‌دهم" }.performClick()
            idle()
            activity.onRequestPermissionsResult(41, arrayOf(MirzaImageAccess.permission), intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED))
            val started = generateSequence { shadowOf(activity).nextStartedActivity }.toList()
            return started.firstOrNull { it.action == android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS }
        }
        assertNull("one closed question: asked again next time", askAndClose())
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, askAndClose()?.action)
    }

    @Test
    fun `ک۵ the explanation screen says what the access is for in persian and asks android only after «اجازه می‌دهم»`() {
        val activity = org.robolectric.Robolectric.buildActivity(MirzaImageAccessActivity::class.java).setup().get()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertNotNull(dialog)
        val texts = views(dialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.toString(), texts.any { it.contains("عکس صفحه") && it.contains("از گوشی بیرون نمی‌روند") })
        assertNull("android is not asked before the person's tap", shadowOf(activity).lastRequestedPermission)
        views(dialog.window!!.decorView).filterIsInstance<TextView>().first { it.text == "اجازه می‌دهم" }.performClick()
        idle()
        assertEquals(MirzaImageAccess.permission, shadowOf(activity).lastRequestedPermission.requestedPermissions.first())
        // Android's «اجازه نمی‌دهم»: remembered.
        activity.onRequestPermissionsResult(41, arrayOf(MirzaImageAccess.permission), intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED))
        assertTrue(MirzaImageAccess.declined(context))
        assertTrue(activity.isFinishing)
    }

    // ---- ک۵: the newest screenshot on the page and, once and while fresh, as a chip ----

    @Test
    fun `ک۵ with access the newest screenshot is a card on the page and a chip once`() {
        grant()
        val source = FakeSource(fresh())
        val shots = shots(source)
        val changes = mutableListOf<Shot?>()
        shots.onChipChanged = { changes += it }
        shots.onStartInput()
        idle()
        assertEquals(7L, shots.chip.shown?.id)
        assertEquals(listOf<Shot?>(fresh()), changes)
        assertEquals("watching for new screenshots while open", 1, source.watching)

        val page = page(clipboard(), shots)
        page.show(800, 0)
        assertEquals(1, tagged(page.view, MirzaShotCard.TAG).size)
        // Owner, 27 Nov («مقایسه کنید», beside Samsung's page): the screenshot is a picture tile; a tap sends it and
        // a long press offers «بریدن».
        tagged(page.view, MirzaShotCard.TAG).single().performClick()
        assertEquals(ShotAction.SEND to fresh(), actions.last())
        tagged(page.view, MirzaShotCard.TAG).single().performLongClick()
        tagged(page.view, "crop").single().performClick()
        assertEquals(ShotAction.CROP to fresh(), actions.last())

        // Closed and opened again: the chip does not come back, also after a restart (kept on the phone).
        shots.onFinishInput()
        assertEquals(0, source.watching)
        assertNull(shots.chip.shown)
        shots.onStartInput(); idle()
        assertNull(shots.chip.shown)
        val restarted = shots(source)
        restarted.onStartInput(); idle()
        assertNull(restarted.chip.shown)
        // The page still shows it.
        assertTrue(restarted.pageRow() is MirzaShots.PageRow.Newest)
    }

    @Test
    fun `ک۵ a screenshot older than two minutes is on the page but never a chip`() {
        grant()
        val shots = shots(FakeSource(fresh(ageMs = MirzaShotChip.FRESH_MS + 1)))
        shots.onStartInput(); idle()
        assertNull(shots.chip.shown)
        assertTrue(shots.pageRow() is MirzaShots.PageRow.Newest)
    }

    @Test
    fun `ک۵ a new screenshot while the keyboard is open shows as a chip, typing hides it`() {
        grant()
        val source = FakeSource(null)
        val shots = shots(source)
        shots.onStartInput(); idle()
        assertNull(shots.chip.shown)
        source.shot = fresh(id = 9)
        shots.refresh(); idle()
        assertEquals(9L, shots.chip.shown?.id)
        shots.onTyping()
        assertNull(shots.chip.shown)
        shots.refresh(); idle()
        assertNull("once", shots.chip.shown)
    }

    @Test
    fun `ک۵ the chip goes when the screenshot turns two minutes old`() {
        grant()
        val shots = shots(FakeSource(fresh(ageMs = MirzaShotChip.FRESH_MS - 5_000)))
        shots.onStartInput(); idle()
        assertNotNull(shots.chip.shown)
        now += 6_000
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6))
        assertNull(shots.chip.shown)
    }

    // ---- private mode and sensitive fields ----

    @Test
    fun `ک۵ private mode and a password field show no screenshot chip and no card, and read nothing`() {
        grant()
        val source = FakeSource(fresh())
        val shots = shots(source)
        privateMode = true
        shots.onStartInput(); idle()
        assertNull(shots.chip.shown)
        assertEquals(MirzaShots.PageRow.None, shots.pageRow())
        assertEquals(0, source.calls)

        privateMode = false
        passwordField = true
        shots.onStartInput(); idle()
        assertNull(shots.chip.shown)
        assertEquals(MirzaShots.PageRow.None, shots.pageRow())
        val page = page(clipboard(), shots)
        page.show(800, 0)
        assertTrue(tagged(page.view, MirzaShotCard.TAG).isEmpty())
        assertTrue(tagged(page.view, MirzaShotCard.TAG_ASK).isEmpty())
        assertEquals(0, source.calls)
    }

    @Test
    fun `ک۵ turning private mode on hides a shown chip`() {
        grant()
        val shots = shots(FakeSource(fresh()))
        shots.onStartInput(); idle()
        assertNotNull(shots.chip.shown)
        privateMode = true
        shots.onPrivateMode(true)
        assertNull(shots.chip.shown)
        assertEquals(MirzaShots.PageRow.None, shots.pageRow())
    }

    // ---- ک۶: image commit where the field takes it, else the share sheet ----

    /** An app's field that records what the keyboard commits. */
    private class ImageField(private val accept: Boolean) : android.view.inputmethod.BaseInputConnection(View(ApplicationProvider.getApplicationContext()), false) {
        val committed = mutableListOf<InputContentInfo>()
        var flags = 0
        override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean {
            committed += inputContentInfo
            this.flags = flags
            return accept
        }
    }

    private fun field(vararg mime: String) = EditorInfo().apply {
        packageName = "org.telegram.messenger"
        inputType = InputType.TYPE_CLASS_TEXT
        EditorInfoCompat.setContentMimeTypes(this, arrayOf(*mime))
    }

    private val uri = Uri.parse("content://app.getmirza.keyboard.full/shared_media/mirza-shot-7.png")

    @Test
    fun `ک۶ a field that takes images gets the screenshot by image commit, no share sheet`() {
        for (declared in listOf("image/*", "image/png", "*/*")) {
            val ic = ImageField(accept = true)
            val shared = mutableListOf<Intent>()
            val result = MirzaImageSend.send(context, field(declared), ic, uri) { shared += it; true }
            assertEquals(declared, MirzaImageSend.Result.COMMITTED, result)
            assertEquals(uri, ic.committed.single().contentUri)
            assertEquals("image/png", ic.committed.single().description.getMimeType(0))
            assertTrue(shared.isEmpty())
        }
    }

    @Test
    fun `ک۶ a field that does not take images opens the share sheet with the picture`() {
        for (info in listOf(field(), field("image/gif"), field("video/mp4"))) {
            val ic = ImageField(accept = true)
            val shared = mutableListOf<Intent>()
            assertEquals(MirzaImageSend.Result.SHARED, MirzaImageSend.send(context, info, ic, uri) { shared += it; true })
            assertTrue("no commit", ic.committed.isEmpty())
            val chooser = shared.single()
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            assertTrue(chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
            @Suppress("DEPRECATION") val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("image/png", send.type)
            @Suppress("DEPRECATION") assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
    }

    @Test
    fun `ک۶ a field that declares images but refuses the commit gets the share sheet`() {
        val ic = ImageField(accept = false)
        val shared = mutableListOf<Intent>()
        assertEquals(MirzaImageSend.Result.SHARED, MirzaImageSend.send(context, field("image/*"), ic, uri) { shared += it; true })
        assertEquals(1, ic.committed.size)
        assertEquals(1, shared.size)
    }

    // ---- ک۷: crop ----

    @Test
    fun `ک۷ a corner moves inside the picture and the box never gets smaller than a tenth`() {
        val box = CropBox.FULL.move(CropBox.Corner.TOP_LEFT, 0.25f, 0.5f)
        assertEquals(CropBox(0.25f, 0.5f, 1f, 1f), box)
        val small = box.move(CropBox.Corner.BOTTOM_RIGHT, 0.1f, 2f)
        assertEquals("right stays a tenth past left", 0.35f, small.right, 0.0001f)
        assertEquals("bottom stays inside", 1f, small.bottom, 0f)
        assertEquals(CropBox(0f, 0f, 1f, 1f), CropBox.FULL.move(CropBox.Corner.TOP_LEFT, -3f, -3f))
        assertEquals(CropBox.Corner.BOTTOM_RIGHT, CropBox.FULL.nearest(0.9f, 0.8f))
        assertEquals(CropBox.Pixels(10, 40, 20, 40), CropBox(0.25f, 0.5f, 0.75f, 1f).pixels(40, 80))
    }

    @Test
    fun `ک۷ the picture sent after a crop has exactly the chosen bounds`() {
        grant()
        // A 40×80 picture: its top half red, its bottom half blue.
        val source = FakeSource(fresh(), png(40, 80))
        val shots = shots(source)
        val box = CropBox.FULL.move(CropBox.Corner.TOP_LEFT, 0.25f, 0.5f).move(CropBox.Corner.BOTTOM_RIGHT, 0.75f, 1f)
        var sent: Uri? = null
        shots.prepare(fresh(), box) { sent = it }
        idle()
        assertNotNull(sent)
        assertEquals(context.packageName, sent!!.authority)
        val file = File(context.filesDir, "media/" + sent!!.lastPathSegment)
        val out = BitmapFactory.decodeFile(file.path)
        assertEquals(20, out.width)
        assertEquals(40, out.height)
        assertEquals("only the blue half", Color.BLUE, out.getPixel(10, 0))

        // Uncropped: the whole picture.
        var whole: Uri? = null
        shots.prepare(fresh(), CropBox.FULL) { whole = it }
        idle()
        val full = BitmapFactory.decodeFile(File(context.filesDir, "media/" + whole!!.lastPathSegment).path)
        assertEquals(40 to 80, full.width to full.height)
    }

    @Test
    fun `ک۷ dragging the crop page's corners sends the box that is drawn`() {
        val sent = mutableListOf<CropBox>()
        val panel = MirzaCropPanel(context, TopBarPalette.LIGHT, onSend = { _, box -> sent += box }, onBack = {})
        panel.view.layoutParams = ViewGroup.LayoutParams(400, 800)
        panel.show(fresh(), Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888), 800, 0)
        panel.view.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
        panel.view.layout(0, 0, 400, 800)
        val r = panel.cropView.imageRect()
        assertTrue(r.width() > 0)
        // A real drag: down on the top-left handle, move to the middle, up.
        fun touch(action: Int, x: Float, y: Float) = panel.cropView.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, action, x, y, 0))
        touch(android.view.MotionEvent.ACTION_DOWN, r.left + 2, r.top + 2)
        touch(android.view.MotionEvent.ACTION_MOVE, r.left + r.width() / 2, r.top + r.height() / 4)
        touch(android.view.MotionEvent.ACTION_UP, r.left + r.width() / 2, r.top + r.height() / 4)
        tagged(panel.view, "send").single().performClick()
        val box = sent.single()
        assertEquals(0.5f, box.left, 0.01f)
        assertEquals(0.25f, box.top, 0.01f)
        assertEquals(1f, box.right, 0f)
        assertEquals(1f, box.bottom, 0f)
    }

    // ---- review 1: grants and files, partial photo access, large and rotated pictures ----

    @Test
    fun `ک۶ image commit gives the field only the commit's own read grant, no lasting one`() {
        val recording = GrantRecorder(context)
        val grants = recording.grants
        val ic = ImageField(accept = true)
        assertEquals(MirzaImageSend.Result.COMMITTED, MirzaImageSend.send(recording, field("image/*"), ic, uri) { true })
        assertTrue("the read grant goes with the commit", ic.flags and androidx.core.view.inputmethod.InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0)
        assertTrue("no grant that outlives the field: $grants", grants.isEmpty())
    }

    @Test
    fun `ک۶ a sent picture is deleted after an hour, and old ones go when the keyboard closes`() {
        grant()
        val shots = shots(FakeSource(fresh()))
        var sent: Uri? = null
        shots.prepare(fresh(), CropBox.FULL) { sent = it }
        idle()
        val file = File(context.filesDir, "media/" + sent!!.lastPathSegment)
        assertTrue(file.exists())
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(MirzaCrop.KEEP_MS))
        assertFalse("deleted after an hour", file.exists())

        // Left from an earlier run (the process ended before its delete): swept when the keyboard closes.
        val media = File(context.filesDir, "media").apply { mkdirs() }
        val old = File(media, "mirza-shot-1-1.png").apply { writeText("x"); setLastModified(System.currentTimeMillis() - MirzaCrop.KEEP_MS - 60_000) }
        val recent = File(media, "mirza-shot-2-2.png").apply { writeText("x") }
        val other = File(media, "sticker.png").apply { writeText("x"); setLastModified(System.currentTimeMillis() - MirzaCrop.KEEP_MS - 60_000) }
        shots.onFinishInput()
        idle()
        assertFalse(old.exists())
        assertTrue("a picture just sent stays", recent.exists())
        assertTrue("other files stay", other.exists())
    }

    @Test
    fun `ک۵ partial photo access counts as no access and the page offers only the quiet line`() {
        // Android 14: «فقط عکس‌های انتخاب‌شده» grants only READ_MEDIA_VISUAL_USER_SELECTED.
        shadowOf(context).grantPermissions(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        val source = FakeSource(fresh())
        val shots = shots(source)
        shots.onStartInput(); idle()
        assertEquals(0, source.calls)
        // Owner, 1 Dec: a quiet line says what to do instead of nothing (the explanation said what full access is for).
        assertEquals(MirzaShots.PageRow.AskAgain, shots.pageRow())
    }

    @Test
    fun `ک۵ android asks for full or selected photo access, and selected-only is remembered as declined`() {
        val activity = org.robolectric.Robolectric.buildActivity(MirzaImageAccessActivity::class.java).setup().get()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        views(dialog.window!!.decorView).filterIsInstance<TextView>().first { it.text == "اجازه می‌دهم" }.performClick()
        idle()
        assertEquals(
            listOf(android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            shadowOf(activity).lastRequestedPermission.requestedPermissions.toList(),
        )
        activity.onRequestPermissionsResult(
            41,
            arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            intArrayOf(android.content.pm.PackageManager.PERMISSION_DENIED, android.content.pm.PackageManager.PERMISSION_GRANTED),
        )
        assertTrue(MirzaImageAccess.declined(context))
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `ک۷ an uncropped png is sent as the same bytes`() {
        grant()
        val source = FakeSource(fresh(), png(40, 80))
        var sent: Uri? = null
        shots(source).prepare(fresh(), CropBox.FULL) { sent = it }
        idle()
        assertTrue(File(context.filesDir, "media/" + sent!!.lastPathSegment).readBytes().contentEquals(source.picture))
    }

    @Test
    fun `ک۷ a very large picture is made smaller before it is decoded whole`() {
        // Robolectric's region decoder gives a blank picture of the asked size: the size is checked here, the pixels of
        // a region decode only on a phone (keyboard/progress/B4.md).
        val source = FakeSource(fresh(), png(40, 80))
        val file = MirzaCrop.writeForSending(context, source, fresh(), CropBox(0f, 0f, 1f, 0.5f), maxPixels = 800)!!
        val out = BitmapFactory.decodeFile(file.path)
        assertTrue("${out.width}×${out.height}", out.width * out.height <= 800)
        assertEquals("the shape stays", out.width, out.height)
    }

    @Test
    fun `ک۷ a picture turned by its exif orientation is sent and cropped as it is seen`() {
        // A 40×80 photo, red on top: its EXIF says «turn 90° clockwise», so it is seen 80×40, red on the right.
        val tmp = File.createTempFile("rot", ".jpg").apply { deleteOnExit() }
        val raw = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888)
        for (y in 0 until 80) for (x in 0 until 40) raw.setPixel(x, y, if (y < 40) Color.RED else Color.BLUE)
        tmp.outputStream().use { raw.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        android.media.ExifInterface(tmp.path).apply { setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        val source = FakeSource(fresh(), tmp.readBytes())

        val whole = BitmapFactory.decodeFile(MirzaCrop.writeForSending(context, source, fresh(), CropBox.FULL)!!.path)
        assertEquals(80 to 40, whole.width to whole.height)
        assertTrue("red on the right", Color.red(whole.getPixel(70, 20)) > 200 && Color.blue(whole.getPixel(70, 20)) < 60)
        assertTrue("blue on the left", Color.blue(whole.getPixel(10, 20)) > 200 && Color.red(whole.getPixel(10, 20)) < 60)

        val left = BitmapFactory.decodeFile(MirzaCrop.writeForSending(context, source, fresh(), CropBox(0f, 0f, 0.5f, 1f))!!.path)
        assertEquals(40 to 40, left.width to left.height)
        assertTrue("only the blue half", Color.blue(left.getPixel(5, 20)) > 200 && Color.blue(left.getPixel(35, 20)) > 200)
    }

    /** A context that records every lasting URI grant. */
    private class GrantRecorder(base: Context) : android.content.ContextWrapper(base) {
        val grants = mutableListOf<String>()
        override fun grantUriPermission(toPackage: String, uri: Uri, modeFlags: Int) { grants += toPackage }
    }

    companion object {
        fun png(width: Int, height: Int): ByteArray {
            val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            for (y in 0 until height) for (x in 0 until width) b.setPixel(x, y, if (y < height / 2) Color.RED else Color.BLUE)
            return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
    }
}

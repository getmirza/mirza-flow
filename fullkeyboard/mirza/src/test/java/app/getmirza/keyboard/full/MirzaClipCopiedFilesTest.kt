package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Copied pictures and files in Mirza's clipboard (owner, 19 Dec 2026: a picture copied in another app never reached the
 * page; then files too): the bytes are copied into the app's private folders while the clip is the system clip, under
 * the rules of a copied text, and leave with their item. Text clips and screenshots stay as they were.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaClipCopiedFilesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private val dirs get() = MirzaClipFiles.dirs(context)
    private var privateMode = false
    private var now = System.currentTimeMillis()
    private val started = mutableListOf<MirzaClipboard>()
    private val pasted = mutableListOf<String>()
    private val sentFiles = mutableListOf<ClipItem>()
    private val actions = mutableListOf<Pair<ShotAction, Shot?>>()

    /** Another app's files, as a real provider: a name, a type and the bytes. */
    class OtherApp : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = types[uri.lastPathSegment]
        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(names[uri.lastPathSegment])) }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File.createTempFile("other", null).apply { writeBytes(bytes.getValue(uri.lastPathSegment!!)) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0

        companion object {
            val names = HashMap<String, String>()
            val types = HashMap<String, String>()
            val bytes = HashMap<String, ByteArray>()
        }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("copied").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).edit().clear().commit()
        system.clearPrimaryClip()
        shadowOf(context).denyPermissions(MirzaImageAccess.permission)
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        OtherApp.names.clear(); OtherApp.types.clear(); OtherApp.bytes.clear()
    }

    @After
    fun tearDown() = started.forEach { it.stop() }

    private val historyFile get() = File(dir, "history.txt")
    private fun store() = MirzaClipStore(historyFile, { it.run() }, { it.run() }, { now }, historyOn = { MirzaClipStore.isHistoryOn(context) }, ownFiles = dirs)
    private fun clipboard(store: MirzaClipStore = store()) =
        MirzaClipboard(context, isPrivate = { privateMode }, store = store).also { it.start(); started += it }
    private fun shots(blocked: () -> Boolean = { false }) =
        MirzaShots(context, blocked = blocked, source = MirzaClipboardTilesTest.FakeSource(null), io = { it.run() })

    private fun page(clipboard: MirzaClipboard, shots: MirzaShots? = shots()): MirzaClipboardPanel {
        val page = MirzaClipboardPanel(
            context, TopBarPalette.LIGHT, clipboard, onPaste = { pasted += it }, onKeys = {}, shots = shots,
            onShot = { a, s -> actions += a to s }, onFile = { sentFiles += it },
        )
        page.view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        page.show(508, 0)
        idle()
        val width = context.resources.displayMetrics.widthPixels
        page.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(508, View.MeasureSpec.EXACTLY))
        page.view.layout(0, 0, width, 508)
        return page
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun stored(folder: File) = folder.listFiles().orEmpty().toList()

    private val textField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
    private val passwordField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }

    /** Another app copies what is at [uri] (its bytes are [bytes]; null: it cannot be read), declared as [mime]. */
    private fun copy(uri: Uri, mime: String, bytes: ByteArray?, sensitive: Boolean = false) {
        if (bytes != null) shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        val description = ClipDescription("", arrayOf(mime))
        if (sensitive) description.extras = PersistableBundle().apply { putBoolean(MirzaClipboard.EXTRA_IS_SENSITIVE, true) }
        system.setPrimaryClip(ClipData(description, ClipData.Item(uri)))
        idle()
    }

    private val picture = Uri.parse("content://org.chromium.fileprovider/images/copied.png")
    private val pdf = Uri.parse("content://com.files.app/documents/گزارش ماهانه.pdf")
    private val png get() = MirzaScreenshotTest.png(40, 80)

    // ---- a copied picture ----

    @Test
    fun `a copied picture becomes a picture tile, read without image access, and is sent as a picture`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(picture, "image/png", png)

        val item = clipboard.store.items.single()
        assertEquals(ClipKind.IMAGE, item.kind)
        assertTrue(MirzaClipFiles.isImage(item.uri))
        assertFalse(item.pinned)
        val file = stored(dirs.images).single()
        assertEquals(file, MirzaClipFiles.fileOf(dirs, item.uri))
        assertTrue("the same bytes, in the private folder", file.readBytes().contentEquals(png))
        assertTrue(file.path.startsWith(context.filesDir.path))
        assertTrue(stored(dirs.files).isEmpty())

        val shots = shots()
        val page = page(clipboard, shots)
        val tile = views(page.view).single { it.tag == item.id }
        val thumb = views(tile).single { it.tag == "thumb" } as ImageView
        assertNotNull("the tile shows the picture", thumb.drawable)
        tile.performClick()
        assertEquals(ShotAction.SEND, actions.single().first)
        assertEquals(item.uri, actions.single().second?.uri)

        // The send path: a PNG under files/media for the app it goes to, by the existing FileProvider.
        var sent: Uri? = null
        shots.prepare(actions.single().second!!, CropBox.FULL) { sent = it }
        idle()
        assertEquals(context.packageName, sent!!.authority)
        assertTrue(File(context.filesDir, "media/" + sent!!.lastPathSegment).readBytes().contentEquals(png))
    }

    @Test
    fun `a screenshot's tile still needs image access, and a screenshot item is untouched by the copies' cleanup`() {
        val clipboard = clipboard()
        val shot = Shot(7, "content://media/external/images/media/7", now - 10_000)
        clipboard.store.addShot(shot.uri, "عکس صفحه", shot.takenAt)
        var got: Any? = "not called"
        shots().thumbnail(shot, 100) { got = it }
        idle()
        assertNull("no image access: a screenshot is not read", got)
        clipboard.onStartInput(textField)
        copy(picture, "image/png", png)
        assertEquals(listOf(MirzaClipFiles.IMAGE, "content://"), clipboard.store.items.map { it.uri!!.substringBefore("media").take(if (MirzaClipFiles.isImage(it.uri)) MirzaClipFiles.IMAGE.length else 10) })
        clipboard.store.delete(clipboard.store.items.first { it.uri == shot.uri }.id)
        assertEquals(1, stored(dirs.images).size)
    }

    @Test
    fun `the same picture copied twice is one item and one file`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(picture, "image/png", png)
        copy(Uri.parse("content://org.telegram.messenger.provider/media/other-name.png"), "image/png", png)
        assertEquals(1, clipboard.store.items.size)
        assertEquals(1, stored(dirs.images).size)
        // Pinned, then copied again: still one, still pinned.
        clipboard.store.pin(clipboard.store.items.single().id, true)
        copy(picture, "image/png", png)
        assertTrue(clipboard.store.items.single().pinned)
        assertEquals(1, stored(dirs.images).size)
    }

    @Test
    fun `nothing is kept in private mode, in a password field, for a marked clip, or with the history off`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(picture, "image/png", png, sensitive = true)
        copy(pdf, "application/pdf", "pdf".toByteArray(), sensitive = true)
        assertTrue("marked sensitive", clipboard.store.items.isEmpty())

        clipboard.onFinishInput()
        clipboard.onStartInput(passwordField)
        copy(Uri.parse("content://a/in-password.png"), "image/png", png)
        copy(Uri.parse("content://a/in-password.pdf"), "application/pdf", "pdf".toByteArray())
        assertTrue("password field", clipboard.store.items.isEmpty())
        clipboard.onFinishInput()

        privateMode = true
        clipboard.onPrivateMode(true)
        clipboard.onStartInput(textField)
        copy(Uri.parse("content://a/in-private.png"), "image/png", png)
        copy(Uri.parse("content://a/in-private.pdf"), "application/pdf", "pdf".toByteArray())
        assertTrue("private mode", clipboard.store.items.isEmpty())
        privateMode = false
        clipboard.onPrivateMode(false)
        clipboard.onFinishInput()

        MirzaClipStore.setHistoryOn(context, false)
        clipboard.onStartInput(textField)
        Thread.sleep(MirzaClipboard.GUARD_SLACK_MS + 100) // past the slack after private mode
        copy(Uri.parse("content://a/history-off.png"), "image/png", png)
        copy(Uri.parse("content://a/history-off.pdf"), "application/pdf", "pdf".toByteArray())
        assertTrue("history off", clipboard.store.items.isEmpty())

        assertTrue("no bytes were kept", stored(dirs.images).isEmpty() && stored(dirs.files).isEmpty())
        assertFalse(historyFile.exists())
    }

    @Test
    fun `a picture or file over its cap, unreadable, or not a picture is left out and leaves no file`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(Uri.parse("content://a/huge.png"), "image/png", png + ByteArray(MirzaClipFiles.MAX_IMAGE_BYTES.toInt()))
        copy(Uri.parse("content://a/huge.zip"), "application/zip", ByteArray(MirzaClipFiles.MAX_FILE_BYTES.toInt() + 1))
        copy(Uri.parse("content://a/unreadable.png"), "image/png", null)
        copy(Uri.parse("content://a/unreadable.pdf"), "application/pdf", null)
        copy(Uri.parse("content://a/not-a-picture.png"), "image/png", "these are not a picture's bytes".toByteArray())
        copy(Uri.parse("content://a/empty.pdf"), "application/pdf", ByteArray(0))
        assertTrue(clipboard.store.items.isEmpty())
        assertTrue(stored(dirs.images).isEmpty() && stored(dirs.files).isEmpty())
        // A file exactly at the cap is kept.
        copy(Uri.parse("content://a/at-cap.zip"), "application/zip", ByteArray(MirzaClipFiles.MAX_FILE_BYTES.toInt()))
        assertEquals(MirzaClipFiles.MAX_FILE_BYTES, clipboard.store.items.single().size)
    }

    @Test
    fun `an expired, deleted or cleared item takes its file with it`() {
        val store = store()
        val clipboard = clipboard(store)
        clipboard.onStartInput(textField)
        copy(picture, "image/png", png)
        copy(pdf, "application/pdf", "pdf".toByteArray())
        assertEquals(1 to 1, stored(dirs.images).size to stored(dirs.files).size)

        // Deleted by the person.
        store.delete(store.items.first { it.kind == ClipKind.IMAGE }.id)
        assertTrue(stored(dirs.images).isEmpty())
        assertEquals(1, stored(dirs.files).size)

        // «پاک کردن همه»: a pinned one stays, with its file.
        copy(picture, "image/png", png)
        store.pin(store.items.first { it.kind == ClipKind.IMAGE }.id, true)
        store.deleteUnpinned()
        assertEquals(1 to 0, stored(dirs.images).size to stored(dirs.files).size)

        // Expiry, as for a copied text: a pinned one stays, the others go with their files.
        copy(pdf, "application/pdf", "pdf".toByteArray())
        now += MirzaClipHistory.EXPIRY_MS - 1_000
        store.pruneNow()
        assertEquals(2, store.items.size)
        now += 2_000
        assertEquals(ClipKind.IMAGE, store.visible().single().kind)
        store.pruneNow()
        assertEquals(1 to 0, stored(dirs.images).size to stored(dirs.files).size)

        // The history switched off: everything goes, a pinned one too.
        store.clearAll()
        assertTrue(stored(dirs.images).isEmpty() && stored(dirs.files).isEmpty())
    }

    @Test
    fun `at start, files no item names are swept and expired items lose theirs`() {
        val first = store()
        val clipboard = clipboard(first)
        clipboard.onStartInput(textField)
        copy(picture, "image/png", png)
        copy(pdf, "application/pdf", "pdf".toByteArray())
        val orphan = File(dirs.files, "0".repeat(32)).apply { writeText("left by a process that ended") }
        val half = File(dirs.images, "copy123.tmp").apply { writeText("half") }

        // The keyboard's process starts again: the items and their files are still there, the others are gone.
        val again = store()
        assertEquals(2, again.items.size)
        assertFalse(orphan.exists() || half.exists())
        assertEquals(1 to 1, stored(dirs.images).size to stored(dirs.files).size)

        // It starts again a day later: the items expired, so their files go too.
        now += MirzaClipHistory.EXPIRY_MS + 1
        assertTrue(store().items.isEmpty())
        assertTrue(stored(dirs.images).isEmpty() && stored(dirs.files).isEmpty())
    }

    // ---- a copied file ----

    @Test
    fun `a copied file becomes a tile with its icon, name and size, and a tap sends it`() {
        val bytes = ByteArray(3 * 1024 * 1024) { it.toByte() }
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(pdf, "application/pdf", bytes)

        val item = clipboard.store.items.single()
        assertEquals(ClipKind.FILE, item.kind)
        assertEquals("گزارش ماهانه.pdf", item.text)
        assertEquals("application/pdf", item.mime)
        assertEquals(bytes.size.toLong(), item.size)
        assertTrue(stored(dirs.files).single().readBytes().contentEquals(bytes))
        assertTrue(stored(dirs.images).isEmpty())

        val page = page(clipboard)
        val tile = views(page.view).single { it.tag == item.id }
        assertNotNull(views(tile).single { it.tag == "file-icon" })
        val name = views(tile).single { it.tag == "file-name" } as TextView
        assertEquals("گزارش ماهانه.pdf", name.text.toString())
        assertEquals("a long name is cut in the middle", TextUtils.TruncateAt.MIDDLE, name.ellipsize)
        assertEquals(android.text.format.Formatter.formatShortFileSize(context, bytes.size.toLong()), (views(tile).single { it.tag == "file-size" } as TextView).text.toString())
        tile.performClick()
        assertEquals(item, sentFiles.single())
        assertTrue("a file is never pasted as text", pasted.isEmpty())

        // The send path: a copy under files/media with the file's own name, by the existing FileProvider.
        var sent: Uri? = null
        shots().prepareFile(item.uri!!, item.text) { sent = it }
        idle()
        assertEquals(context.packageName, sent!!.authority)
        assertEquals("گزارش ماهانه.pdf", sent!!.lastPathSegment)
        val copy = File(context.filesDir, "media/" + sent!!.pathSegments.drop(1).joinToString("/"))
        assertTrue(copy.readBytes().contentEquals(bytes))
        // Sent copies are swept after an hour, as sent pictures are.
        copy.parentFile!!.setLastModified(System.currentTimeMillis() - MirzaCrop.KEEP_MS - 60_000)
        MirzaCrop.sweep(context)
        assertFalse(copy.exists() || copy.parentFile!!.exists())
        assertEquals("the kept file stays", 1, stored(dirs.files).size)
    }

    @Test
    fun `the name and the type come from the app that copied, and a picture without a declared type is still a picture`() {
        Robolectric.buildContentProvider(OtherApp::class.java).create("other.app")
        OtherApp.names["41"] = "صورت‌جلسه.docx"; OtherApp.types["41"] = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; OtherApp.bytes["41"] = "docx".toByteArray()
        OtherApp.names["42"] = "../../evil/name.png"; OtherApp.types["42"] = "image/png"; OtherApp.bytes["42"] = png
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        system.setPrimaryClip(ClipData(ClipDescription("", arrayOf(ClipDescription.MIMETYPE_TEXT_URILIST)), ClipData.Item(Uri.parse("content://other.app/docs/41"))))
        idle()
        val doc = clipboard.store.items.single()
        assertEquals("صورت‌جلسه.docx", doc.text)
        assertEquals(OtherApp.types["41"], doc.mime)
        assertEquals(4L, doc.size)

        system.setPrimaryClip(ClipData(ClipDescription("", arrayOf(ClipDescription.MIMETYPE_TEXT_URILIST)), ClipData.Item(Uri.parse("content://other.app/docs/42"))))
        idle()
        assertEquals(ClipKind.IMAGE, clipboard.store.items.first().kind)
        assertEquals(1, stored(dirs.images).size)
        assertEquals("name.png", MirzaClipFiles.safeName(OtherApp.names["42"]))
    }

    @Test
    fun `the same file copied twice is one item and one file, and several files in one copy are all kept`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(pdf, "application/pdf", "pdf".toByteArray())
        copy(pdf, "application/pdf", "pdf".toByteArray())
        assertEquals(1, clipboard.store.items.size)
        assertEquals(1, stored(dirs.files).size)

        val a = Uri.parse("content://a/one.zip")
        val b = Uri.parse("content://a/two.mp3")
        shadowOf(context.contentResolver).registerInputStreamSupplier(a) { ByteArrayInputStream("one".toByteArray()) }
        shadowOf(context.contentResolver).registerInputStreamSupplier(b) { ByteArrayInputStream("two".toByteArray()) }
        system.setPrimaryClip(ClipData(ClipDescription("", arrayOf("application/zip", "audio/mpeg")), ClipData.Item(a)).apply { addItem(ClipData.Item(b)) })
        idle()
        assertEquals(setOf("گزارش ماهانه.pdf", "one.zip", "two.mp3"), clipboard.store.items.map { it.text }.toSet())
        assertEquals(3, stored(dirs.files).size)
    }

    @Test
    fun `files and pictures do not show in private mode or a field where pictures may not show, and are never searched or synced`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy(pdf, "application/pdf", "pdf".toByteArray())
        copy(picture, "image/png", png)
        assertEquals(2, page(clipboard).shownItems.size)
        assertTrue(page(clipboard, shots(blocked = { true })).shownItems.isEmpty())
        clipboard.store.pin(clipboard.store.items.first { it.kind == ClipKind.FILE }.id, true)
        assertTrue("a pinned file stays on the phone", MirzaClipHistory.pinnedTexts(clipboard.store.items).isEmpty())
    }

    // ---- what was there before ----

    @Test
    fun `a copied text and a copied link are kept as before, and bring no file`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        system.setPrimaryClip(ClipData.newPlainText("", "سلام دنیا"))
        idle()
        system.setPrimaryClip(ClipData(ClipDescription("", arrayOf(ClipDescription.MIMETYPE_TEXT_URILIST)), ClipData.Item(Uri.parse("https://getmirza.app/blog"))))
        idle()
        // A text that comes with an address of its own (some editors): the text only.
        system.setPrimaryClip(ClipData(ClipDescription("", arrayOf("text/plain")), ClipData.Item("متن با نشانی", null, Uri.parse("content://a/with-text"))))
        idle()
        assertEquals(listOf("متن با نشانی", "https://getmirza.app/blog", "سلام دنیا"), clipboard.store.items.map { it.text })
        assertTrue(clipboard.store.items.all { it.uri == null && it.mime == null && it.size == 0L })
        assertTrue(stored(dirs.images).isEmpty() && stored(dirs.files).isEmpty())
        assertEquals("متن با نشانی", clipboard.chip.shown?.label)
    }

    @Test
    fun `a history file written before files were kept still loads, and a file's line reads back`() {
        val old = listOf(
            ClipItem(1, "متن قدیمی", ClipKind.TEXT, now - 1_000, pinned = true, formatted = true),
            ClipItem(2, "عکس صفحه", ClipKind.IMAGE, now - 2_000, uri = "content://media/external/images/media/7"),
        )
        // The format as it was: seven fields a line.
        val enc = java.util.Base64.getEncoder()
        val written = old.joinToString("\n") {
            listOf(it.id, it.copiedAt, if (it.pinned) 1 else 0, it.kind.name, if (it.formatted) 1 else 0, enc.encodeToString(it.text.toByteArray()), it.uri?.let { u -> enc.encodeToString(u.toByteArray()) }.orEmpty()).joinToString("\t")
        }
        assertEquals("text and screenshot lines are written as before", written, MirzaClipCodec.encode(old))
        historyFile.writeText(written)
        assertEquals(old, store().items)

        val file = ClipItem(3, "report.pdf", ClipKind.FILE, now, uri = MirzaClipFiles.FILE + "a".repeat(32), mime = "application/pdf", size = 1234)
        assertEquals(old + file, MirzaClipCodec.decode(MirzaClipCodec.encode(old + file)))
    }

    @Test
    fun `an address this code did not make never names a file outside the two folders`() {
        assertNull(MirzaClipFiles.fileOf(dirs, MirzaClipFiles.FILE + "../../shared_prefs/x"))
        assertNull(MirzaClipFiles.fileOf(dirs, "content://media/external/images/media/7"))
        assertNull(MirzaClipFiles.fileOf(dirs, null))
        assertEquals("file", MirzaClipFiles.safeName(".."))
        assertEquals("a b.pdf", MirzaClipFiles.safeName("x/y\\a\u0000 b.pdf"))
    }
}

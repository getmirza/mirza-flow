package app.getmirza.qalam

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import app.getmirza.library.FileInfo
import app.getmirza.library.FileNotice
import app.getmirza.library.FileState
import app.getmirza.library.LibraryApi
import app.getmirza.library.LibraryFileActivity
import app.getmirza.library.LibraryHost
import app.getmirza.library.MoveResult
import app.getmirza.library.OutputsRow
import app.getmirza.library.SourceText
import app.getmirza.library.TextSegment
import app.getmirza.library.TextState
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress

/** The one page of a file: the same places for every kind of file. QALAM_RENDER_DIR keeps the pictures to look at. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w400dp-h800dp-xhdpi")
class FilePageTest {
    private val asked = ArrayList<String>()

    private inner class Host(val file: FileInfo) : LibraryHost {
        override fun info(key: String) = file
        override fun api() = MirzaApi(Prefs(RuntimeEnvironment.getApplication()))
        override fun openTool(activity: Activity, key: String, atMs: Long) { asked += "tool" }
        override fun editText(activity: Activity, key: String, summary: Boolean) { asked += if (summary) "edit summary" else "edit text" }
        override fun answerNotice(activity: Activity, key: String, notice: FileNotice, closed: Boolean, changed: () -> Unit) { asked += "${notice.id} ${if (closed) "closed" else "done"}" }
        override fun moved(key: String, libraryId: String) {}
        override fun removeFromLibrary(key: String) {}
        override fun exportText(activity: Activity, title: String, text: String) { asked += "share $text" }
        override fun jalali() = true
        override fun showMarkdown(view: TextView, markdown: String) = ReadingMarkdown.show(view, markdown)
        override fun outputsRow(activity: Activity, key: String, changed: () -> Unit) = object : OutputsRow {
            override val view = View(activity)
            override fun refresh() {}
            override fun rename() { asked += "rename" }
            override fun release() {}
        }
    }

    private val long = SourceText(TextState.READY, "fa", (1..60).map { TextSegment(null, null, "جمله‌ی شماره‌ی $it از متن این پرونده که درباره‌ی مهلت تحویل حرف می‌زند.") })

    private fun file(audio: Boolean = false, canEdit: Boolean = true, canDownload: Boolean = false, notices: List<FileNotice> = emptyList()) = FileInfo(
        key = "k", title = "جلسه‌ی قرارداد", icon = Icon.MIC, whenSec = 0, durationMs = 0, state = FileState.READY, serverId = null, clientRef = null, libraryId = "",
        audio = if (audio) Uri.parse("file:///sound.m4a") else null, localText = long, meta = "شنبه ۵ دی · ۱۲ دقیقه",
        toolLabel = if (audio) "موج صدا و نشانه‌ها" else null, canEdit = canEdit, canDownload = canDownload, summary = "خلاصه‌ی جلسه", notices = notices,
    )

    private fun open(file: FileInfo): LibraryFileActivity {
        LibraryHost.install(Host(file))
        val app = RuntimeEnvironment.getApplication()
        val page = Robolectric.buildActivity(LibraryFileActivity::class.java, LibraryFileActivity.intent(app, "k")).setup().get()
        settle { page.words().any { "جمله‌ی شماره‌ی 1 " in it } }
        return page
    }

    private fun settle(until: () -> Boolean) {
        repeat(200) { shadowOf(Looper.getMainLooper()).idle(); if (until()) return; Thread.sleep(20) }
        error("nothing came")
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun Activity.views() = window.decorView.all().filter { it.isShown }
    private fun Activity.words() = views().filterIsInstance<TextView>().map { it.text.toString() }
    private fun Activity.button(name: String) = views().first { it.contentDescription == name && it.isClickable }
    private fun View.top() = IntArray(2).also(::getLocationInWindow)[1]

    private fun draw(activity: Activity, name: String) {
        val dir = System.getenv("QALAM_RENDER_DIR") ?: return
        val root = activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `a document has its name and tabs on top and the actions at the bottom, however long the text is`() {
        val page = open(file())
        draw(page, "file-document")
        val edit = page.button("ویرایش")
        val height = page.window.decorView.height
        assertTrue(edit.top() in height * 3 / 4 until height)
        assertTrue(page.button("بپرس").top() < height / 4)
        edit.performClick()
        page.button("اشتراک").performClick()
        page.button("خلاصه").performClick()
        settle { "خلاصه‌ی جلسه" in page.words() }
        page.button("ویرایش").performClick()
        page.button("اشتراک").performClick()
        assertEquals("edit text", asked[0])
        assertTrue(asked[1].startsWith("share جمله"))
        assertEquals(listOf("edit summary", "share خلاصه‌ی جلسه"), asked.drop(2))
    }

    @Test fun `a file only in the account is brought to the phone before it is edited`() {
        val page = open(file(canEdit = false, canDownload = true))
        page.button("ویرایش").performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(asked.isEmpty())
    }

    @Test fun `what the app has to say about the file can be answered or put away`() {
        val page = open(file(notices = listOf(FileNotice("title", "عنوان از متن گذاشته شد", "بازگردانی", closable = true))))
        draw(page, "file-notice")
        page.views().filterIsInstance<TextView>().first { it.text.toString() == "بازگردانی" }.performClick()
        page.button("بستن").performClick()
        assertEquals(listOf("title done", "title closed"), asked)
    }

    @Test fun `bold put in by hand is bold in a recording too`() {
        val words = SourceText(TextState.READY, "fa", listOf(TextSegment(0, null, "جمله‌ی شماره‌ی 1 از متن"), TextSegment(5_000, null, "**مهم:** مهلت شنبه است")))
        val page = open(file(audio = true).copy(localText = words))
        assertTrue(page.words().any { it.trim() == "مهم: مهلت شنبه است" })
    }

    @Test fun `the name is the way to change the name`() {
        val page = open(file())
        fun tapName(page: Activity) = page.views().filterIsInstance<TextView>().first { it.text.toString() == "جلسه‌ی قرارداد" }.performClick()
        tapName(page)
        assertEquals(listOf("rename"), asked)
        // The account knows this one by no fixed id: it can't be renamed, so nothing is offered.
        tapName(open(file(canEdit = false, canDownload = true)))
        assertEquals(listOf("rename"), asked)
    }

    @Test fun `the text of a file is edited and saved, with what was made from it kept`() {
        val app = RuntimeEnvironment.getApplication()
        val id = RemoteDocs.id("u1")
        RemoteDocs.keep(app, id, "سند", "متن اول")
        TextFiles.update(app, RemoteDocs.uri(app, id)!!) { TranscriptDoc.withSummary(it, "خلاصه‌ی سند") }
        fun editor() = Robolectric.buildActivity(OutputActivity::class.java, OutputActivity.editIntent(app, id, OutputActivity.TEXT)).setup().get().also { page ->
            settle { page.views().any { it is EditText && it.text.toString() == TranscriptDoc.body(RemoteDocs.read(app, id)!!) } }
        }
        fun OutputActivity.type(words: String) = views().filterIsInstance<EditText>().first().setText(words)
        fun OutputActivity.done() = views().filterIsInstance<TextView>().first { it.text.toString() == "تمام" }.performClick()

        val first = editor()
        first.type("متن دوم")
        draw(first, "file-editor")
        first.done()
        settle { first.isFinishing }
        val saved = RemoteDocs.read(app, id)!!
        assertEquals("متن دوم", TranscriptDoc.body(saved))
        assertEquals("خلاصه‌ی سند", TranscriptDoc.summary(saved))
        assertTrue(File(app.filesDir, "text-backup/$id.md").readText().contains("متن اول"))

        // The file can no longer be written: leaving is still possible, by choice.
        val stuck = editor()
        stuck.type("متن سوم")
        val kept = RemoteDocs.read(app, id)!!
        File(app.filesDir, "remote-docs/$id.md").delete()
        stuck.done()
        settle { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.isShowing == true }
        assertFalse(stuck.isFinishing)
        org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView.all().filterIsInstance<TextView>().first { it.text.toString() == "خروج بدون ذخیره" }.performClick()
        settle { stuck.isFinishing }
        File(app.filesDir, "remote-docs/$id.md").writeText(kept)

        val second = editor()
        second.type("  ")
        second.done()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(second.isFinishing)
        assertEquals("متن دوم", TranscriptDoc.body(RemoteDocs.read(app, id)!!))
    }

    @Test fun `a new name goes to the account, and only the name`() {
        val seen = ArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                seen += "${x.requestMethod} ${x.requestURI.path.substringAfter("/library")} ${x.requestBody.readBytes().decodeToString()}"
                x.sendResponseHeaders(200, 2); x.responseBody.use { it.write("{}".toByteArray()) }
            }
            start()
        }
        try {
            val claims = Base64.encodeToString("""{"exp":${System.currentTimeMillis() / 1000 + 3600}}""".toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            val prefs = Prefs(RuntimeEnvironment.getApplication()).apply { accessToken = "h.$claims.s"; apiBase = "http://127.0.0.1:${server.address.port}" }
            assertEquals(MoveResult.Done, LibraryApi(MirzaApi(prefs)).rename("ref-1", "نام تازه"))
            assertEquals(MoveResult.NotMovable, LibraryApi(MirzaApi(prefs)).rename(null, "نام تازه"))
            assertEquals(listOf("""PUT /sources/by-ref/ref-1 {"title":"نام تازه"}"""), seen)
        } finally { server.stop(0) }
    }
}

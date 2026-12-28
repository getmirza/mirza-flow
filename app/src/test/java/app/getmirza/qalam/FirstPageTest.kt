package app.getmirza.qalam

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * The library page (owner, 28 Dec: people get lost, the keys are not where one looks, files are not found). The page is
 * really laid out; QALAM_RENDER_DIR keeps the pictures to look at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "fa-w411dp-h891dp-xhdpi")
class FirstPageTest {
    private val line = "میرزا قلم: ضبط جلسه و تبدیل به متن"

    @Before fun qalam() { AppIdentity.tagline = QALAM_TAGLINE }
    @After fun reset() { AppIdentity.tagline = null }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun View.texts() = all().filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }

    private inner class Page(widthDp: Int = 411, heightDp: Int = 891, signedIn: Boolean = false, index: TextIndex? = null) {
        var account = signedIn
        val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val asked = ArrayList<Pair<String, String>>()
        val opened = ArrayList<FileEntry>()
        val screen = FilesScreen(activity, onOpen = { opened += it }, onAsk = { question, _, _, from -> asked += question to from }, signedIn = { account }, texts = { index })
        private val w = activity.dp(widthDp)
        private val h = activity.dp(heightDp - BARS_DP)
        val root = FrameLayout(activity).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(MirzaTokens.background)
            addView(screen.view)
            addView(CaptureDock(activity, {}, {}, {}, {}), FrameLayout.LayoutParams(MATCH, WRAP, android.view.Gravity.BOTTOM))
        }

        init { activity.setContentView(root) }

        fun lay(name: String? = null): Page {
            repeat(3) {
                shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, w, h)
            }
            val dir = System.getenv("QALAM_RENDER_DIR")
            if (name != null && dir != null) {
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            return this
        }

        fun type(words: String) = apply { root.all().filterIsInstance<EditText>().single().setText(words) }.lay()
        fun tap(label: String) = apply { root.all().filterIsInstance<TextView>().last { it.isShown && it.text.toString() == label }.let { v -> generateSequence(v as View) { it.parent as? View }.first { it.isClickable }.performClick() } }.lay()
        fun bottomOf(label: String) = root.all().filterIsInstance<TextView>().first { it.text.toString() == label }.let { v -> Rect(0, 0, v.width, v.height).also { root.offsetDescendantRectToMyCoords(v, it) }.bottom }
        val scroll get() = root.all().filterIsInstance<ScrollView>().single()
        val height get() = h
    }

    private fun remote(id: Int, title: String = "پرونده‌ی $id", state: SyncState = SyncState.TEXT_READY) =
        SyncRow("u$id", "ref$id", null, serverId = "s$id", kind = "document", title = title, createdMs = MONTH_MS * 600 - id * 3_600_000L * 8, remoteState = state)
    private fun entry(row: SyncRow, opening: String? = null) = FileEntry(FileKind.DOCUMENT, TextIndexRules.title(row, opening, jalali = true), row.createdMs / 1000, FileStatus.READY, text = row.title, remote = row, sync = SyncState.SERVER_ONLY)

    @Test fun `a new user reads what the app does and can sign in, with no page before it`() {
        val page = Page().apply { screen.show(emptyList(), true) }.lay("home-empty")
        val texts = page.root.texts()
        assertTrue(line in texts)
        assertTrue("حساب میرزا دارید؟ وارد شوید" in texts)
        assertTrue(listOf("ضبط", "اسکن", "افزودن").all { it in texts })
        assertFalse("nothing to search yet", "بپرس" in texts)
    }

    @Config(qualifiers = "fa-w360dp-h640dp-xhdpi") @Test fun `on a short phone the ways in are above the buttons`() {
        val page = Page(360, 640).apply { screen.show(emptyList(), true) }.lay("home-empty-short")
        assertTrue(page.bottomOf("لینک") < page.height - page.activity.dp(CaptureDock.ROOM_DP))
    }

    @Test fun `signed in, the files on their way are not an empty library`() {
        val page = Page(signedIn = true).apply { screen.show(emptyList(), true, arriving = true) }.lay("home-arriving")
        assertTrue("در حال آوردن پرونده‌هایتان…" in page.root.texts())
        assertFalse("جلسه را ضبط کنید؛ صورت‌جلسه‌اش را بگیرید" in page.root.texts())
        page.screen.show(listOf(entry(remote(1))), true)
        assertTrue("پرونده‌ی 1" in page.lay().root.texts())
    }

    @Test fun `every file of a big library is reached by scrolling`() {
        val page = Page(signedIn = true).apply { screen.show((1..930).map { entry(remote(it)) }, true) }.lay("home-list")
        assertFalse("drawn in parts", "پرونده‌ی 930" in page.root.texts())
        var rounds = 0
        while ("پرونده‌ی 930" !in page.root.texts() && rounds++ < 40) { page.scroll.scrollTo(0, page.scroll.getChildAt(0).height); page.lay() }
        assertTrue("after $rounds rounds", "پرونده‌ی 930" in page.root.texts())
    }

    @Test fun `a list read again with nothing new leaves the page where it is`() {
        val files = (1..200).map { entry(remote(it)) }
        val page = Page(signedIn = true).apply { screen.show(files, true) }.lay()
        page.scroll.scrollTo(0, 3_000)
        page.screen.show(files.toList(), true)
        assertEquals(3_000, page.lay().scroll.scrollY)
        page.screen.show(files + entry(remote(201)), true)
        assertEquals("one more file", 3_000, page.lay().scroll.scrollY)
    }

    @Test fun `an upload that goes on changes its own row only`() {
        val files = (1..5).map { entry(remote(it)) }
        val page = Page(signedIn = true).apply { screen.show(files, true) }.lay()
        fun rows() = page.root.all().filterIsInstance<SwipeRow>()
        val before = rows()
        page.screen.show(files.mapIndexed { i, file -> if (i == 2) file.copy(status = FileStatus.FAILED) else file }, true)
        page.lay()
        assertEquals(listOf(true, true, false, true, true), rows().mapIndexed { i, row -> row === before[i] })
        assertTrue("ناموفق" in page.root.texts())
        page.screen.show(files.drop(1), true)
        page.lay()
        assertEquals("one is gone", 4, rows().size)
        assertFalse("پرونده‌ی 1" in page.root.texts())
    }

    @Test fun `signing out shows the way in again, though the files are the same`() {
        val page = Page(signedIn = true).apply { screen.show(emptyList(), true) }.lay()
        assertFalse("حساب میرزا دارید؟ وارد شوید" in page.root.texts())
        page.account = false
        page.screen.show(emptyList(), true)
        assertTrue("حساب میرزا دارید؟ وارد شوید" in page.lay().root.texts())
    }

    @Test fun `rows say only what is still to be done`() {
        val page = Page(signedIn = true).apply {
            screen.show(listOf(entry(remote(1)), entry(remote(2)).copy(status = FileStatus.FAILED), entry(remote(3)).copy(status = FileStatus.WORKING), entry(remote(4)).copy(status = FileStatus.NONE)), true)
        }.lay("home-states")
        val texts = page.root.texts()
        assertTrue("ناموفق" in texts && "در حال استخراج" in texts)
        assertTrue(texts.any { it.endsWith("بدون متن") })
        assertFalse(texts.any { it.contains("فقط روی سرور") || it.contains("متن آماده") })
    }

    @Test fun `the search finds words of a text that is only in the account, and shows where`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val index = TextIndex.get(activity).apply {
            clear()
            put("s1", "-", "در این جلسه درباره‌ی بودجه‌ی تبلیغات سال آینده حرف زدیم و قرار شد طرح تازه‌ای نوشته شود.")
            put("s2", "-", "چیز دیگری")
        }
        val rows = listOf(remote(1, "document"), remote(2))
        val page = Page(signedIn = true, index = index).apply { screen.show(rows.map { entry(it, index.opening(it.serverId!!)) }, true) }.lay()
        assertTrue("a file nobody named shows how it begins", page.root.texts().any { it.startsWith("در این جلسه درباره‌ی بودجه") })
        page.type("تبليغات").lay("home-search")
        assertTrue(page.root.texts().any { it.contains("بودجه‌ی تبلیغات سال آینده") })
        assertFalse("پرونده‌ی 2" in page.root.texts())
        page.type("")
        assertTrue("پرونده‌ی 2" in page.root.texts())
    }

    @Test fun `asking is always in sight, and offered when nothing is found`() {
        val page = Page(signedIn = true).apply { screen.show(listOf(entry(remote(1))), true, unread = 12) }.lay()
        page.tap("بپرس")
        assertEquals("" to "button", page.asked.last())
        page.type("ناموجود").lay("home-nothing")
        assertTrue(page.root.texts().any { it.startsWith("چیزی پیدا نشد. متن ۱۲ پرونده") })
        page.tap("همین را از میرزا بپرس")
        assertEquals("ناموجود" to "nothing_found", page.asked.last())
        assertTrue("the words are gone, the list is back", "پرونده‌ی 1" in page.root.texts())
    }

    @Test fun `the end of the settings says it, and the keyboard has none`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(QALAM_TAGLINE.fa in activity.versionBlock("0.30.0", null).all().filterIsInstance<TextView>().map { it.text.toString() })
        AppIdentity.tagline = null
        assertEquals(1, activity.versionBlock("0.30.0", null).all().filterIsInstance<TextView>().size)
    }

    private companion object {
        /** The status bar and three-button navigation. */
        const val BARS_DP = 72
        const val MONTH_MS = 30L * 24 * 3_600_000
    }
}

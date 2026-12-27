package app.getmirza.qalam

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Spanned
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.library.AgentChat
import app.getmirza.library.AgentFeed
import app.getmirza.library.AgentJob
import app.getmirza.library.AgentMessage
import app.getmirza.library.AgentMessage.Kind
import app.getmirza.library.AgentMessage.State
import app.getmirza.library.AgentPanel
import app.getmirza.library.AgentServer
import app.getmirza.library.FileInfo
import app.getmirza.library.LibraryHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The page of the talk with Mirza, drawn by the phone's own code. QALAM_RENDER_DIR keeps the picture to look at. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w400dp-h800dp-xhdpi")
class AgentPanelTest {
    private object Host : LibraryHost {
        override fun info(key: String): FileInfo? = null
        override fun api(): MirzaApi = error("not here")
        override fun openEditor(activity: Activity, key: String) {}
        override fun moved(key: String, libraryId: String) {}
        override fun removeFromLibrary(key: String) {}
        override fun exportText(activity: Activity, title: String, text: String) {}
        override fun jalali() = true
        override fun showMarkdown(view: TextView, markdown: String) = ReadingMarkdown.show(view, markdown)
    }

    private class Account(val feed: AgentFeed) : AgentServer {
        override fun feed(since: Long) = feed
        override fun say(message: AgentMessage) = message.copy(state = State.WORKING)
        override fun answer(ref: String, yes: Boolean) = feed.items.first { it.ref == ref }
        override fun file(ref: String, to: File) {}
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun View.words() = all().filterIsInstance<TextView>().map { it.text.toString() }

    private fun show(name: String, items: List<AgentMessage>, jobs: List<AgentJob> = emptyList(), opened: (String, Long?) -> Unit = { _, _ -> }): Pair<AgentChat, AgentPanel> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val chat = AgentChat(File.createTempFile("chat", ".json"), Account(AgentFeed(items, 1, false, jobs)))
        chat.sync()
        val panel = AgentPanel(activity, Host, chat, opened)
        panel.render()
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(MirzaTokens.background)
            setPadding(32, 32, 32, 32)
            addView(panel.messagesView); addView(panel.inputView)
        }
        // In the window, as on a phone: a table takes its place's width by a post, and a view outside one never runs it.
        activity.setContentView(android.widget.ScrollView(activity).apply { addView(page) })
        repeat(2) {
            page.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            page.layout(0, 0, page.measuredWidth, page.measuredHeight)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        System.getenv("QALAM_RENDER_DIR")?.let { dir ->
            val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
            page.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return chat to panel
    }

    private var at = 0L
    private fun mirza(kind: Kind, text: String, title: String = "", state: State = State.DONE, ref: String = "r${at + 1}") =
        AgentMessage(ref, false, kind, text, ++at, state, title, if (kind == Kind.FILE) "document" else "", 182_000)
    private fun user(text: String, state: State = State.DONE, reason: String? = null) = AgentMessage("u${at + 1}", true, Kind.TEXT, text, ++at, state, reason = reason)

    @Test fun `a talk with an answer, a file, a table and a question`() {
        val opened = ArrayList<Pair<String, Long?>>()
        val (_, panel) = show("agent-talk", listOf(
            user("در جلسه‌ی قرارداد درباره‌ی مهلت تحویل چه گفتیم؟"),
            mirza(Kind.TEXT, "مهلت تحویل **۱۵ بهمن** شد.\n\n- تحویل اول: نسخه‌ی آزمایشی\n- تحویل دوم: نسخه‌ی نهایی\n\nاز [جلسه‌ی قرارداد](file:0198-aa@754)"),
            user("صورت‌جلسه‌اش را پی‌دی‌اف کن"),
            mirza(Kind.TEXT, "دارم می‌سازم."),
            mirza(Kind.FILE, "صورت‌جلسه: جلسه‌ی قرارداد", "صورت‌جلسه - جلسه‌ی قرارداد.pdf"),
            mirza(Kind.RESULT, "## کارها\n\n| وظیفه | مسئول | مهلت |\n|---|---|---|\n| فرستادن پیش‌نویس | آقای جعفری | شنبه |\n| بررسی بودجه | خانم کریمی | مشخص نشده |\n", "کارهای جلسه"),
            user("ضبط آزمایشی را پاک کن"),
            mirza(Kind.CONFIRM, "این فایل از کتابخانه‌ات برداشته شود؟\n• ضبط آزمایشی (شنبه ۵ دی ۱۴۰۵)", state = State.OPEN),
        )) { id, ms -> opened += id to ms }
        val link = panel.messagesView.all().filterIsInstance<TextView>().first { "جلسه‌ی قرارداد (" in it.text }
        assertTrue(link.text.toString(), "(۱۲:۳۴)" in link.text)
        (link.text as Spanned).getSpans(0, link.text.length, ClickableSpan::class.java).single().onClick(link)
        assertEquals(listOf<Pair<String, Long?>>("0198-aa" to 754_000L), opened)
        panel.messagesView.all().filterIsInstance<TextView>().forEach { v ->
            val room = v.width - v.totalPaddingLeft - v.totalPaddingRight
            (v.text as? Spanned)?.getSpans(0, v.text.length, ReadingTables.RowSpan::class.java)?.forEach { row ->
                val width = row.getSize(v.paint, null, 0, 1, null)
                assertTrue("a table of $width in $room", width in room - 1..room)
            }
        }
        val words = panel.messagesView.words()
        assertTrue(words.containsAll(listOf("بله", "نه", "باز کن", "اشتراک")))
        assertTrue("۱۷۷ کیلوبایت — PDF" in words)
    }

    @Test fun `what is being made and what went wrong are said`() {
        val (_, panel) = show("agent-states", listOf(user("خلاصه کن", State.FAILED, "no_credit"), user("ویدئو بساز", State.WORKING)), listOf(AgentJob("ویدئوی زیرنویس‌دار", "درس اول")))
        val words = panel.messagesView.words()
        assertTrue(words.any { "سکه‌ی حسابتان" in it })
        assertTrue("دوباره بفرست" in words)
        assertTrue(words.any { "در حال ساخت ویدئوی زیرنویس‌دار از «درس اول»" in it && "دارد کار می‌کند" in it })
    }

    @Test fun `signed out, the page asks to sign in and says the message is kept`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val chat = AgentChat(File.createTempFile("chat", ".json"), Account(AgentFeed(emptyList(), 1, false, emptyList())))
        chat.ask("خلاصه کن")
        var out = true
        var asked = 0
        val panel = AgentPanel(activity, Host, chat, { _, _ -> }, signedOut = { out }, onSignIn = { asked++ })
        panel.render()
        assertTrue(panel.messagesView.words().any { "بعد از ورود فرستاده می‌شود" in it })
        panel.messagesView.all().first { it is TextView && it.text.toString() == "ورود" }.performClick()
        assertEquals(1, asked)
        out = false
        panel.render()
        assertTrue("ورود" !in panel.messagesView.words())
    }

    @Test fun `a file only the bot keeps is named without a link`() {
        val (_, panel) = show("agent-plain", listOf(mirza(Kind.TEXT, "از [قرارداد](file:doc-12) و [خلاصه](file:o3) و [لحظه](file:a-1@01:24)")))
        val view = panel.messagesView.all().filterIsInstance<TextView>().first { "قرارداد" in it.text }
        assertEquals("از قرارداد و خلاصه و لحظه", view.text.toString().trim())
        assertEquals(0, (view.text as? Spanned)?.getSpans(0, view.text.length, ClickableSpan::class.java)?.size ?: 0) // a tap on «file:» would stop the app
    }

    @Test fun `an empty talk shows what can be asked`() {
        val (_, panel) = show("agent-empty", emptyList())
        assertTrue(panel.messagesView.words().any { "صورت‌جلسه‌ی پی‌دی‌اف" in it })
    }
}

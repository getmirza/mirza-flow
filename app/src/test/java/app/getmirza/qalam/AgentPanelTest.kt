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
import app.getmirza.library.AgentOrder
import app.getmirza.library.AgentPanel
import app.getmirza.library.AgentServer
import app.getmirza.library.AgentStep
import app.getmirza.library.FileInfo
import app.getmirza.library.LibraryHost
import app.getmirza.library.OrdersPanel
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
        override fun switch(order: String, on: Boolean) = feed.orders.orEmpty()
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun View.words() = all().filterIsInstance<TextView>().map { it.text.toString() }

    private fun show(name: String, items: List<AgentMessage>, jobs: List<AgentJob> = emptyList(), now: List<AgentStep> = emptyList(), orders: List<AgentOrder>? = null, opened: (String, Long?) -> Unit = { _, _ -> }): Pair<AgentChat, AgentPanel> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val chat = AgentChat(File.createTempFile("chat", ".json"), Account(AgentFeed(items, 1, false, jobs, now, orders)))
        chat.sync()
        val panel = AgentPanel(activity, Host, chat, opened)
        panel.render()
        draw(activity, name, panel.ordersRow, panel.messagesView, panel.inputView)
        return chat to panel
    }

    private fun draw(activity: Activity, name: String, vararg views: View) {
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(MirzaTokens.background)
            setPadding(32, 32, 32, 32)
            views.forEach { addView(it) }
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

    private fun step(tool: String, about: String, state: AgentStep.State = AgentStep.State.DONE) = AgentStep(tool, about, state)
    private val each = AgentOrder("s1", "هر ضبط تازه، از ۵ دقیقه به بالا", "از متن آن صورت‌جلسه بساز و پی‌دی‌اف کن", on = true,
        last = AgentOrder.Run("2026-12-27T10:00:00.000Z", "جلسه‌ی بودجه", "done", null))
    private val nightly = AgentOrder("s2", "هر روز، ساعت ۲۱", "کارهای جلسه‌های امروز را بگو", on = false, inBot = true, why = "no_credit")

    @Test fun `what Mirza does and did is shown, and a standing order is not the user's words`() {
        val (_, panel) = show("agent-steps", listOf(
            user("درباره‌ی بودجه چه گفتیم؟").copy(steps = listOf(step("library_search", "بودجه"), step("library_read", "جلسه‌ی بودجه"), step("web_search", "نرخ تورم", AgentStep.State.FAILED))),
            mirza(Kind.TEXT, "سقف بودجه **۲ میلیارد** شد."),
            user("از متن آن صورت‌جلسه بساز و پی‌دی‌اف کن\n«جلسه‌ی فروش»").copy(order = "s1", steps = listOf(step("library_read", "جلسه‌ی فروش"))),
            mirza(Kind.FILE, "", "صورت‌جلسه - جلسه‌ی فروش.pdf"),
            user("از متن آن صورت‌جلسه بساز و پی‌دی‌اف کن\n«یادداشت صوتی»").copy(order = "s1", reason = "not_meant"),
            user("از متن آن صورت‌جلسه بساز\n«جلسه‌ی تیم»", State.FAILED, "no_credit").copy(order = "s1"),
            user("کارهای امروز را بگو").copy(order = "s2", reason = "not_meant"),
            user("از متن آن صورت‌جلسه بساز\n«جلسه‌ی انبار»").copy(order = "s1", reason = "switched_off"),
            user("[قرارداد](file:a-1)\nخلاصه کن"),
            user("ترجمه‌اش کن", State.WORKING),
        ), now = listOf(step("library_read", "جلسه‌ی فروش"), step("make_translation", "جلسه‌ی فروش", AgentStep.State.RUNNING)), orders = listOf(each, nightly))
        val words = panel.messagesView.words()
        assertTrue("سفارش ساخت ترجمه: «جلسه‌ی فروش»" in words)
        assertTrue("دستور همیشگی شما برای «جلسه‌ی فروش»" in words)
        assertTrue(words.any { "«یادداشت صوتی» به این دستور مربوط نبود" in it })
        assertTrue(words.any { "این دستور خاموش شد" in it })
        assertTrue("دستور همیشگی شما این بار کاری نداشت." in words)
        assertTrue(words.any { "«جلسه‌ی انبار»: پیش از اجرا خاموش شد" in it })
        assertTrue("«قرارداد»\nخلاصه کن" in words)
        assertTrue("۱ روشن" in panel.ordersRow.words())
        val fold = panel.messagesView.all().filterIsInstance<TextView>().first { it.text.toString() == "چه کرد؟ ۳ گام" }
        val failed = panel.messagesView.all().filterIsInstance<TextView>().first { it.text.toString() == "گشتن در وب: «نرخ تورم» — نشد" }
        assertTrue(!failed.isShown)
        fold.performClick()
        assertTrue(failed.isShown)
        assertEquals("بستن گام‌ها", fold.text.toString())
    }

    private fun orders(name: String, feed: AgentFeed, asked: (String) -> Unit = {}, switch: (AgentOrder, Boolean, (Boolean) -> Unit) -> Unit = { _, _, _ -> }): OrdersPanel {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val chat = AgentChat(File.createTempFile("chat", ".json"), Account(feed)).apply { sync() }
        return OrdersPanel(activity, true, chat, asked, switch = switch).apply { render(); draw(activity, name, view) }
    }

    @Test fun `each order has its switch, and one that did not arrive goes back`() {
        var answer: (Boolean) -> Unit = {}
        val taps = ArrayList<Pair<String, Boolean>>()
        val panel = orders("agent-orders", AgentFeed(emptyList(), 1, false, emptyList(), orders = listOf(each, nightly), ordersLeft = 7)) { o, on, done -> taps += o.id to on; answer = done }
        val words = panel.view.words()
        assertTrue(words.any { "«جلسه‌ی بودجه» — انجام شد" in it })
        assertTrue(words.any { "سکه‌ی حسابتان تمام شد" in it })
        assertTrue("نتیجه در بات می‌آید." in words)
        assertTrue(words.any { "تا ۷ بار دیگر" in it })
        fun first() = panel.view.all().filterIsInstance<ToggleRow>().first()
        first().performClick()
        assertEquals(listOf("s1" to false), taps)
        assertTrue(!first().isChecked)
        assertTrue("در حال فرستادن…" in panel.view.words())
        first().performClick() // again, before the first is known
        assertEquals(1, taps.size)
        assertTrue(!first().isChecked)
        answer(false)
        assertTrue("در حال فرستادن…" !in panel.view.words())
        assertTrue(first().isChecked)
    }

    @Test fun `signed out, the orders page asks to sign in`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val chat = AgentChat(File.createTempFile("chat", ".json"), Account(AgentFeed(emptyList(), 1, false, emptyList(), orders = listOf(each)))).apply { sync() }
        var asked = 0
        val panel = OrdersPanel(activity, true, chat, {}, signedOut = { true }, onSignIn = { asked++ }).apply { render() }
        assertEquals(0, panel.view.all().filterIsInstance<ToggleRow>().size)
        panel.view.all().first { it is TextView && it.text.toString() == "ورود" }.performClick()
        assertEquals(1, asked)
    }

    @Test fun `without orders the page says what can be asked`() {
        val asked = ArrayList<String>()
        val panel = orders("agent-orders-empty", AgentFeed(emptyList(), 1, false, emptyList(), orders = emptyList(), ordersLeft = 10), { asked += it })
        panel.view.all().filterIsInstance<TextView>().first { it.text.toString().startsWith("از این به بعد هر جلسه") }.performClick()
        assertEquals(listOf("از این به بعد هر جلسه‌ی تازه را صورت‌جلسه کن"), asked)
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

    @Test fun `only what the user says moves the page to its end`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        var items = listOf(user("یک"))
        val account = object : AgentServer {
            override fun feed(since: Long) = AgentFeed(items, 1, false, emptyList())
            override fun say(message: AgentMessage) = message
            override fun answer(ref: String, yes: Boolean) = items.first()
            override fun file(ref: String, to: File) {}
            override fun switch(order: String, on: Boolean) = emptyList<AgentOrder>()
        }
        val chat = AgentChat(File.createTempFile("chat", ".json"), account)
        var moved = 0
        val panel = AgentPanel(activity, Host, chat, { _, _ -> }, onAdded = { moved++ })
        fun comes(m: AgentMessage) { items = items + m; chat.sync(); panel.render() }
        chat.sync(); panel.render()
        assertEquals("the page opened", 1, moved)
        comes(mirza(Kind.TEXT, "جواب"))
        comes(user("صورت‌جلسه کن\n«جلسه»").copy(order = "s1"))
        assertEquals(1, moved)
        comes(user("دو"))
        assertEquals(2, moved)
    }

    @Test fun `an empty talk shows what can be asked`() {
        val (_, panel) = show("agent-empty", emptyList())
        assertTrue(panel.messagesView.words().any { "صورت‌جلسه‌ی پی‌دی‌اف" in it })
    }
}

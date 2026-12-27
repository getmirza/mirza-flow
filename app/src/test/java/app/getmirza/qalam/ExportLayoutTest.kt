package app.getmirza.qalam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.text.Spanned
import io.noties.markwon.core.spans.HeadingSpan
import io.noties.markwon.core.spans.OrderedListItemSpan
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The pages of a PDF or picture, with the phone's own text drawing. QALAM_RENDER_DIR keeps the pages to look at. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class ExportLayoutTest {
    private val page = TextExport.PageSpec(width = 1080, height = 1528, margin = 80, textPx = 30f, titlePx = 44f)
    private val room = page.height - 2 * page.margin

    private val minutes = """
        |## صورت جلسه
        |
        |### دستور جلسه
        |۱. تعیین ساختار اطلاعات پرونده‌ها.
        |۲. تطبیق اقلام فرم‌ها با اطلاعات بانک.
        |۳. تعیین فیلدهای الزامی و اختیاری.
        |
        |### وظایف (تسک‌ها)
        || وظیفه | مسئول | مهلت |
        ||---|---|---|
        || تطبیق فیلدهای فرم با اطلاعات بانکی و درج معادل‌ها | آقای جعفری | همان روز جلسه |
        || بررسی نوع داده‌ی لایحه | آقای میرباقری | مشخص نشده است |
    """.trimMargin()

    private fun layout(title: String, markdown: String, of: TextExport.PageSpec = page) =
        TextExport.layoutOf(RuntimeEnvironment.getApplication(), title, markdown, of)

    private fun rows(text: CharSequence) = (text as Spanned).getSpans(0, text.length, ReadingTables.RowSpan::class.java).sortedBy { text.getSpanStart(it) }

    /** Draws every page, checks that nothing touches the side margins, and returns the pages. */
    private fun pages(name: String, title: String, markdown: String, of: TextExport.PageSpec = page): List<TextExport.Companion.Slice> {
        val layout = layout(title, markdown, of)
        val slices = TextExport.slices(layout, of.height - 2 * of.margin)
        slices.forEachIndexed { i, slice ->
            val bitmap = Bitmap.createBitmap(of.width, of.height, Bitmap.Config.ARGB_8888)
            TextExport.draw(Canvas(bitmap), layout, slice, of, i, slices.size, ReadingMarkdown.isRtl(markdown))
            System.getenv("QALAM_RENDER_DIR")?.let { dir -> File(dir, "$name-${i + 1}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            for (x in listOf(of.margin / 2, of.width - of.margin / 2)) {
                val column = IntArray(of.height).also { bitmap.getPixels(it, 0, 1, x, 0, 1, of.height) }
                assertTrue("$name page ${i + 1}: ink in the margin at x=$x", column.all { it == android.graphics.Color.WHITE })
            }
            assertTrue(slice.bottom - slice.top + (slice.header?.heightAsHeader() ?: 0) <= of.height - 2 * of.margin)
        }
        return slices
    }

    @Test
    fun minutesHaveRealListsAndOneTitle() {
        val text = layout("صورت‌جلسه", minutes).text as Spanned
        assertFalse(text.toString(), text.contains("|"))
        assertEquals(3, text.getSpans(0, text.length, OrderedListItemSpan::class.java).size)
        assertEquals("the title is said once", 2, text.getSpans(0, text.length, HeadingSpan::class.java).size)
        assertEquals(3, rows(text).size)
        assertEquals(1, pages("minutes", "صورت‌جلسه", minutes).size)
        pages("minutes-pdf", "صورت‌جلسه", minutes, TextExport.PageSpec(595, 842, 48, 11f, 16f))
    }

    @Test
    fun everyKindOfBlock() {
        pages("blocks", "جزوه‌ی نمونه", """
            |این متن **پررنگ** و *کج* و `کد` دارد و کلمه‌ی English وسط آن است. این جمله آن‌قدر بلند است که به خط دوم برسد.
            |خط بعدی بدون سطر خالی آمده است.
            |
            |## فهرست‌ها
            |- مورد اول که آن‌قدر بلند است که به خط دوم می‌رسد و باید زیر متن خودش شروع شود، نه زیر نقطه.
            |  - زیرمورد یک
            |  - زیرمورد دو
            |- مورد دوم
            |
            |متن پیش از فهرست:
            |۱- قدم اول که آن‌قدر بلند است که به خط دوم می‌رسد و باید زیر متن خودش شروع شود، نه زیر عدد.
            |۲- قدم دوم
            |   - جزئیات قدم دوم
            |۱۲) قدم آخر
            |
            |### نقل قول
            |> این یک نقل قول است.
            |
            |---
            |
            || روش | دقت | English name | هزینه |
            ||:---|:---:|---:|---|
            || اول<br>دوم | ۹۵٪ | Whisper Large | ۱۲۰۰ |
            || سوم | ۸۰٪ | Tiny | رایگان |
        """.trimMargin())
        pages("english", "Meeting notes", "# Meeting notes\n\n## Tasks\n1. First\n2. Second\n\n| Task | Owner | Due |\n|---|---|---|\n| Write the report for the board and send it to everyone | Sara | Monday |\n| Call | Ali | – |")
    }

    @Test
    fun aWideTableOnANarrowPageBecomesBlocks() {
        val narrow = TextExport.PageSpec(width = 500, height = 1200, margin = 40, textPx = 30f, titlePx = 40f)
        val table = "| وظیفه | مسئول | مهلت | وضعیت | یادداشت |\n|---|---|---|---|---|\n" +
            "| تهیه‌ی گزارش ماهانه | آقای میرباقری | پنجشنبه | در حال انجام | با هماهنگی واحد مالی |\n| پیگیری نامه | خانم احمدی | شنبه | انجام‌نشده | |"
        val rows = rows(layout("کارها", table, narrow).text)
        assertEquals("the header is said in every block instead", 0, rows[0].height())
        assertTrue(rows[1].height() > rows[2].height())
        pages("narrow", "کارها", table, narrow)
    }

    @Test
    fun longTableRepeatsItsHeaderAndKeepsEveryRow() {
        val table = "| ردیف | کار |\n|---|---|\n" + (1..60).joinToString("\n") { "| $it | کار شماره‌ی $it |" }
        val slices = pages("long-table", "کارها", "### فهرست کارها\n$table")
        assertTrue(slices.size > 1)
        assertNull(slices[0].header)
        assertTrue(slices.drop(1).all { it.header != null })
        slices.zipWithNext { a, b -> assertEquals("no row is lost between pages", a.bottom, b.top) }
    }

    @Test
    fun aRowTallerThanThePageIsCutBetweenLines() {
        val slices = pages("tall-row", "شرح", "| موضوع | شرح |\n|---|---|\n| بودجه | ${"این شرح خیلی بلند است و ادامه دارد. ".repeat(150)} |")
        assertTrue(slices.size > 2)
        slices.zipWithNext { a, b -> assertEquals(a.bottom, b.top) }
        slices.dropLast(1).forEach { assertTrue("a page is left half empty", it.bottom - it.top > room / 2) }
    }

    @Test
    fun aTallHeaderIsNotRepeatedOverTheRows() {
        val table = "| ${"سرستون خیلی بلند. ".repeat(260)} |\n|---|\n" + (1..30).joinToString("\n") { "| ${"ردیف $it ادامه دارد. ".repeat(12)} |" }
        val slices = pages("tall-header", "شرح", table)
        slices.zipWithNext { a, b -> assertEquals("nothing is lost between pages", a.bottom, b.top) }
    }

    @Test
    fun aTableWithOnlyAHeaderIsDrawn() {
        val narrow = TextExport.PageSpec(width = 500, height = 1200, margin = 40, textPx = 30f, titlePx = 40f)
        assertTrue(rows(layout("کارها", "| وظیفه | مسئول | مهلت | وضعیت | یادداشت |\n|---|---|---|---|---|", narrow).text)[0].height() > 0)
    }

    @Test
    fun aHeadingNeverEndsAPage() {
        for (lines in 14..34) {
            val layout = layout("متن", (1..lines).joinToString("\n") { "خط $it" } + "\n\n## سرفصل\n" + (1..30).joinToString("\n") { "ادامه‌ی $it" })
            val text = layout.text as Spanned
            TextExport.slices(layout, room).dropLast(1).forEach { slice ->
                val last = layout.getLineForVertical(slice.bottom - 1)
                assertTrue("$lines lines", text.getSpans(layout.getLineStart(last), layout.getLineStart(last) + 1, HeadingSpan::class.java).isEmpty())
            }
        }
    }

    @Test
    fun aTableOnTheScreenTakesTheWidthOfItsView() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val view = android.widget.TextView(activity)
        activity.setContentView(android.widget.FrameLayout(activity).apply { addView(view) })
        ReadingMarkdown.show(view, minutes)
        for (width in listOf(300, 200)) {
            view.layoutParams = android.widget.FrameLayout.LayoutParams(width, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(width, rows(view.text)[0].getSize(view.paint, null, 0, 0, null))
        }
    }
}

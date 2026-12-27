package app.getmirza.qalam

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The PDF / picture of minutes: the table fits the page and each Persian-numbered item is on its own line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class ExportLayoutTest {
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

    @Test
    fun exportKeepsTableAndNumberedLines() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val page = TextExport.PageSpec(width = 595, height = 842, margin = 48, textPx = 11f, titlePx = 16f)
        val layout = TextExport.layoutOf(context, "صورت‌جلسه", minutes, page)
        val text = layout.text.toString()
        assertFalse(text, text.contains("|"))
        assertTrue(text, text.contains("پرونده‌ها.\n۲."))
    }
}

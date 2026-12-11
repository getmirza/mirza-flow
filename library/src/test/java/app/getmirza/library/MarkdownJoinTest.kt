package app.getmirza.library

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownJoinTest {
    @Test
    fun `table rows and list items stay together and no cell is lost to a short first row`() {
        val text = "# به نام خدا\n\n| | |\n|---|---|\n| تاریخ | تمرین | دبستان |\n\nسلام\n- یک\n- دو"
        assertEquals(
            "# به نام خدا\n\n| | | |\n|---|---|---|\n| تاریخ | تمرین | دبستان |\n\nسلام\n\n- یک\n- دو",
            TextLogic.markdown(TextLogic.fromPlain(text)),
        )
    }
}

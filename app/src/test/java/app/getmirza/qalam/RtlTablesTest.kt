package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/** A Persian table must start on the right (the table drawer always goes left to right). */
class RtlTablesTest {
    @Test
    fun `a persian table is written in reverse so its first column is on the right`() {
        val md = "## کارها\n| کار | مسئول |\n|:---|---|\n| گزارش | سارا |\nمتن بعد"
        assertEquals("## کارها\n| مسئول | کار |\n| --- | ---: |\n| سارا | گزارش |\nمتن بعد", RtlTables.mirror(md))
    }

    @Test
    fun `an english table stays as it is`() {
        val md = "| Task | Owner |\n|---|---|\n| Report | Sara |"
        assertEquals(md, RtlTables.mirror(md))
    }

    @Test
    fun `lines that are not table rows stay`() {
        val md = "متن با یک | خط عمودی\n| تنها |"
        assertEquals(md, RtlTables.mirror(md))
    }
}

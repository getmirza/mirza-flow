package app.getmirza.keyboard.full

import app.getmirza.qalam.DevReport
import app.getmirza.qalam.Prefs
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MirzaDevReportTest {
    private val prefs = Prefs(ApplicationProvider.getApplicationContext())

    @Test
    fun `only a developer account keeps link records, the last thirty of them`() {
        DevReport.record(prefs, mapOf("link_path" to "live"))
        assertEquals("", prefs.devLinks)
        prefs.developer = true
        DevReport.record(prefs, mapOf("ended_by" to "silence"))
        repeat(35) { DevReport.record(prefs, mapOf("link_path" to "file", "link_recorded_s" to it, "link_file_why" to null)) }
        val lines = prefs.devLinks.lines()
        assertEquals(30, lines.size)
        assertEquals("path=file recorded_s=34", lines.last().split(' ', limit = 3)[2])
    }

    @Test
    fun `the developer screen opens and lists the last dictations`() {
        prefs.developer = true
        DevReport.record(prefs, mapOf("link_path" to "live", "link_recorded_s" to 12))
        val activity = Robolectric.buildActivity(MirzaDevReportActivity::class.java).setup().get()
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        fun texts(v: View): List<String> = when (v) {
            is TextView -> listOf(v.text.toString())
            is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
            else -> emptyList()
        }
        assertTrue(texts(root).any { "recorded_s=12" in it })
    }
}

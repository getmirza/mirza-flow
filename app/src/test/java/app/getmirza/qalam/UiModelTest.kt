package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiModelTest {
    // ——— The bottom menu ———

    @Test
    fun `the pages have the owner names of 4 Nov, each with its own icon`() {
        assertEquals(listOf("خانه", "کتابخانه", "کیبرد و حباب", "تنظیمات"), Page.entries.map { it.label })
        assertEquals(Page.entries.size, Page.entries.map { it.icon }.toSet().size)
    }

    @Test
    fun `the keyboard page is opened from settings, so the menu marks settings`() {
        assertEquals(Page.ACCOUNT, menuPageOf(Page.KEYBOARD))
        assertEquals(Page.FILES, menuPageOf(Page.FILES))
        assertEquals(Page.HOME, menuPageOf(Page.HOME))
    }

    @Test
    fun `every file is in the main library until there are more`() {
        assertEquals("main", Library.MAIN.id)
        assertEquals("کتابخانهٔ اصلی", Library.MAIN.name)
    }

    @Test
    fun `the record button says what the recorder is doing`() {
        assertEquals(RecordButtonLook.READY, RecordButtonLook.of(RecorderHub.Phase.IDLE))
        assertEquals(RecordButtonLook.RECORDING, RecordButtonLook.of(RecorderHub.Phase.RECORDING))
        assertEquals(RecordButtonLook.PAUSED, RecordButtonLook.of(RecorderHub.Phase.PAUSED))
        assertEquals("ضبط", RecordButtonLook.READY.label)
        assertEquals("در حال ضبط", RecordButtonLook.RECORDING.label)
        assertEquals("مکث", RecordButtonLook.PAUSED.label)
    }

    // ——— Dictation status on the keyboard page ———

    @Test
    fun `dictation status is ready when idle and green`() {
        assertEquals(StudioStatus("آماده", Tone.OK, recording = false), studioStatus(DictationState.Idle))
    }

    @Test
    fun `listening states are active`() {
        for (s in listOf(DictationState.Connecting, DictationState.Recording(""), DictationState.AsyncRecording("x"))) {
            val st = studioStatus(s)
            assertTrue(st.recording)
            assertEquals(Tone.ACTIVE, st.tone)
        }
    }

    @Test
    fun `live text is appended to the listening label`() {
        assertEquals("در حال شنیدن…", studioStatus(DictationState.Recording("")).label)
        assertEquals("در حال شنیدن · سلام", studioStatus(DictationState.Recording("سلام")).label)
    }

    @Test
    fun `failure is the only red status`() {
        val failed = studioStatus(DictationState.Failed("اتصال برقرار نشد"))
        assertEquals(Tone.ERROR, failed.tone)
        assertEquals("اتصال برقرار نشد", failed.label)
        val others = listOf(
            DictationState.Idle, DictationState.Connecting, DictationState.Recording(""), DictationState.AsyncRecording("x"),
            DictationState.Finishing(""), DictationState.Cleaning,
        )
        assertTrue(others.none { studioStatus(it).tone == Tone.ERROR })
    }

    // ——— Icons: one set (Solar), solid black shapes on a 24 grid, tinted in code ———

    private val ns = "http://schemas.android.com/apk/res/android"

    private fun iconDoc(name: String) = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        .parse(java.io.File("../dictation/src/main/res/drawable/$name.xml"))

    @Test
    fun `every icon is a filled Solar shape on a 24 grid`() {
        val files = java.io.File("../dictation/src/main/res/drawable").listFiles { f -> f.name.startsWith("sol_") }!!.map { it.nameWithoutExtension }
        // Two files more than icons: the mirrored arrows for English screens (sol_chevron_end, sol_arrow_end).
        assertEquals(Icon.entries.size + 2, files.size)
        assertTrue(files.containsAll(listOf("sol_chevron_end", "sol_arrow_end")))
        for (name in files) {
            val doc = iconDoc(name)
            assertEquals(name, "vector", doc.documentElement.tagName)
            assertEquals(name, "24", doc.documentElement.getAttributeNS(ns, "viewportWidth"))
            assertEquals(name, "24", doc.documentElement.getAttributeNS(ns, "viewportHeight"))
            val paths = doc.getElementsByTagName("path")
            assertTrue(name, paths.length >= 1)
            for (i in 0 until paths.length) {
                val p = paths.item(i) as org.w3c.dom.Element
                // Black fill; the colour comes from the tint set in code (two-tone icons use a lower alpha for the second tone).
                assertEquals(name, "#FF000000", p.getAttributeNS(ns, "fillColor"))
            }
        }
    }

    @Test
    fun `no icon from another set is left`() {
        val other = java.io.File("../dictation/src/main/res/drawable").listFiles { f -> f.name.startsWith("ti_") || f.name.startsWith("ic_kb_") }!!
        assertTrue(other.joinToString { it.name }, other.isEmpty())
    }
}

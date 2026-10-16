package ir.getmirza.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiModelTest {
    @Test
    fun `tabs are dictation meeting history settings with short Persian labels`() {
        assertEquals(listOf("دیکته", "جلسه", "تاریخچه", "تنظیمات"), QalamTabs.labels)
        assertEquals(4, QalamTabs.labels.size)
        assertEquals(0, QalamTabs.DICTATION)
        assertEquals(1, QalamTabs.MEETINGS)
        assertEquals(2, QalamTabs.HISTORY)
        assertEquals(3, QalamTabs.SETTINGS)
    }

    @Test
    fun `exactly one tab is active`() {
        for (selected in QalamTabs.labels.indices) {
            val tones = QalamTabs.labels.indices.map { tabTone(it, selected) }
            assertEquals(1, tones.count { it == Tone.ACTIVE })
            assertEquals(Tone.ACTIVE, tones[selected])
            assertTrue(tones.filterIndexed { i, _ -> i != selected }.all { it == Tone.MUTED })
        }
    }

    @Test
    fun `dictation status is ready when idle and green`() {
        assertEquals(StudioStatus("آماده", Tone.OK, recording = false), studioStatus(DictationState.Idle))
    }

    @Test
    fun `recording states are active and keep the stop button`() {
        for (s in listOf(DictationState.Connecting, DictationState.Recording(""), DictationState.AsyncRecording("x"))) {
            val st = studioStatus(s)
            assertTrue(st.recording)
            assertEquals(Tone.ACTIVE, st.tone)
        }
        assertEquals("■ پایان", studioButtonLabel(recording = true))
        assertEquals("🎙  شروع دیکته", studioButtonLabel(recording = false))
    }

    @Test
    fun `live text is appended to the listening label`() {
        assertEquals("در حال شنیدن…", studioStatus(DictationState.Recording("")).label)
        assertEquals("در حال شنیدن · سلام", studioStatus(DictationState.Recording("سلام")).label)
    }

    @Test
    fun `async recording shows the honest message`() {
        assertEquals("ارتباط قطع شد؛ ضبط ادامه دارد", studioStatus(DictationState.AsyncRecording("ارتباط قطع شد؛ ضبط ادامه دارد")).label)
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

    @Test
    fun `processing states are not recording`() {
        assertEquals(false, studioStatus(DictationState.Finishing("")).recording)
        assertEquals(false, studioStatus(DictationState.Cleaning).recording)
    }

    @Test
    fun `every meeting template has a short chip label`() {
        val labels = MeetingTemplate.entries.map { templateChip(it) }
        assertEquals(MeetingTemplate.entries.size, labels.toSet().size)
        assertTrue(labels.all { it.length <= 12 })
    }

    // ——— Mirza mark tab icon ———

    private fun iconDoc() = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        .parse(java.io.File("src/main/res/drawable/ic_tab_mirza.xml"))

    @Test
    fun `tab icon resource exists and is wired`() {
        assertTrue(QalamTabs.icon != 0)
    }

    @Test
    fun `tab icon is a tintable vector with cut-out holes`() {
        val doc = iconDoc()
        assertEquals("vector", doc.documentElement.tagName)
        val ns = "http://schemas.android.com/apk/res/android"
        val paths = doc.getElementsByTagName("path")
        assertTrue(paths.length >= 2)
        for (i in 0 until paths.length) {
            val p = paths.item(i) as org.w3c.dom.Element
            // Single white colour, so the tab tint decides the final colour.
            assertEquals("#FFFFFFFF", p.getAttributeNS(ns, "fillColor"))
            assertEquals("evenOdd", p.getAttributeNS(ns, "fillType"))
            val data = p.getAttributeNS(ns, "pathData")
            assertTrue(data.startsWith("M") && data.trim().endsWith("Z"))
        }
        assertEquals(doc.documentElement.getAttributeNS(ns, "viewportWidth"), doc.documentElement.getAttributeNS(ns, "viewportHeight"))
    }

    @Test
    fun `tab icon keeps the mark cut-outs as separate sub-paths`() {
        val ns = "http://schemas.android.com/apk/res/android"
        val first = (iconDoc().getElementsByTagName("path").item(0) as org.w3c.dom.Element).getAttributeNS(ns, "pathData")
        // Left leg + right leg + the two bar cut-outs.
        assertTrue(first.count { it == 'M' } >= 4)
    }
}

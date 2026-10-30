package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UiModelTest {
    @Test
    fun `the bottom menu is home files account, named like the Mirza panel`() {
        assertEquals(listOf("خانه", "فایل‌ها", "تنظیمات"), QalamTabs.labels)
        assertEquals(0, QalamTabs.HOME)
        assertEquals(1, QalamTabs.FILES)
        assertEquals(2, QalamTabs.ACCOUNT)
    }

    @Test
    fun `old pages are sub pages that light the menu item they were opened from`() {
        for (menuPage in listOf(QalamTabs.HOME, QalamTabs.FILES, QalamTabs.ACCOUNT)) {
            assertEquals(false, QalamTabs.isSubPage(menuPage))
            assertEquals(menuPage, QalamTabs.menuItemFor(menuPage))
        }
        assertEquals(true, QalamTabs.isSubPage(QalamTabs.STUDIO))
        assertEquals(true, QalamTabs.isSubPage(QalamTabs.MEETINGS))
        assertEquals(true, QalamTabs.isSubPage(QalamTabs.DICTATION_HISTORY))
        assertEquals(QalamTabs.ACCOUNT, QalamTabs.menuItemFor(QalamTabs.STUDIO))
        assertEquals(QalamTabs.HOME, QalamTabs.menuItemFor(QalamTabs.MEETINGS))
        assertEquals(QalamTabs.FILES, QalamTabs.menuItemFor(QalamTabs.DICTATION_HISTORY))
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
        assertEquals("پایان", studioButtonLabel(recording = true))
        assertEquals("شروع دیکته", studioButtonLabel(recording = false))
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

    // ——— Icons (Tabler outline, the set the design uses) ———

    private fun iconDoc(name: String) = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        .parse(java.io.File("src/main/res/drawable/$name.xml"))

    @Test
    fun `every tab has its own icon`() {
        assertEquals(QalamTabs.labels.size, QalamTabs.icons.size)
        assertEquals(QalamTabs.icons.size, QalamTabs.icons.toSet().size)
        assertTrue(QalamTabs.icons.all { it != 0 })
    }

    @Test
    fun `set icons are tintable white outlines on a 24 grid`() {
        val ns = "http://schemas.android.com/apk/res/android"
        val files = java.io.File("src/main/res/drawable").listFiles { f -> f.name.startsWith("ti_") }!!.map { it.nameWithoutExtension }
        assertTrue(files.size >= 40)
        for (name in files) {
            val doc = iconDoc(name)
            assertEquals(name, "vector", doc.documentElement.tagName)
            assertEquals(name, "24", doc.documentElement.getAttributeNS(ns, "viewportWidth"))
            assertEquals(name, "24", doc.documentElement.getAttributeNS(ns, "viewportHeight"))
            val paths = doc.getElementsByTagName("path")
            assertTrue(name, paths.length >= 1)
            for (i in 0 until paths.length) {
                val p = paths.item(i) as org.w3c.dom.Element
                // White strokes, no fill: the tint set in code decides the final colour.
                assertEquals(name, "#FFFFFFFF", p.getAttributeNS(ns, "strokeColor"))
                assertEquals(name, "#00000000", p.getAttributeNS(ns, "fillColor"))
            }
        }
    }

}

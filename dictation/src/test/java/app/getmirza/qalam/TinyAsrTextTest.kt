package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class TinyAsrTextTest {
    private fun words(vararg w: String) = w.joinToString(",", "[", "]") { """{"text":"$it","start":0.0,"end":0.1}""" }

    @Test fun `committed words stay and the partial is replaced by the next one`() {
        val t = TinyAsrText()
        t.apply("""[{"type":"partial","open":${words("سلام")},"tail":${words("دنیا")}}]""")
        assertEquals("سلام دنیا", t.text())
        t.apply("""[{"type":"partial","open":${words("سلام","دنیا")},"tail":[]}]""")
        assertEquals("سلام دنیا", t.text())
        t.apply("""[{"type":"commit","words":${words("سلام","دنیا.")}},{"type":"partial","open":${words("خوبی؟")},"tail":[]}]""")
        assertEquals("سلام دنیا. خوبی؟", t.text())
    }

    @Test fun `settling at the end keeps the open words as final text`() {
        val t = TinyAsrText()
        t.apply("""[{"type":"partial","open":${words("آخر")},"tail":[]}]""")
        t.settle()
        t.apply("[]")
        assertEquals("آخر", t.text())
    }

    @Test fun `events of other kinds and an empty list change nothing`() {
        val t = TinyAsrText()
        t.apply("""[{"type":"eou","at":3.1,"p":0.93},{"type":"language","lang":"fa"}]""")
        assertEquals("", t.text())
    }

    @Test fun `a joined word is written without a space before it`() {
        val t = TinyAsrText()
        t.apply("""[{"type":"commit","words":[{"text":"你","start":0.0,"end":0.1},{"text":"好","start":0.1,"end":0.2,"join":true}]}]""")
        assertEquals("你好", t.text())
    }
}

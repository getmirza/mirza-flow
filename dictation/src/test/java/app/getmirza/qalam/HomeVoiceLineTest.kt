package app.getmirza.qalam

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The home names «صدای من» as a step left until the voice is recorded (owner, 16 Dec). */
class HomeVoiceLineTest {
    @Test fun `a recorded voice leaves no step`() = assertNull(voiceLine(enrolled = true, pending = false))

    @Test fun `a voice never recorded is a step left`() = assertNotNull(voiceLine(enrolled = false, pending = false))

    @Test fun `a recording waiting for its download is still a step left, with its own words`() {
        val waiting = voiceLine(enrolled = false, pending = true)
        assertNotNull(waiting)
        assertNotEquals(voiceLine(enrolled = false, pending = false), waiting)
    }
}

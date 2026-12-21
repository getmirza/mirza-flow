package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IngressNameTest {
    @Test
    fun `a plain route name is kept, lower case`() {
        assertEquals("uln", ingressName("uln"))
        assertEquals("mobin", ingressName(" Mobin "))
    }

    @Test
    fun `a missing or odd header gives no name`() {
        assertNull(ingressName(null))
        assertNull(ingressName(""))
        assertNull(ingressName("uln; drop"))
        assertNull(ingressName("x".repeat(33)))
    }
}

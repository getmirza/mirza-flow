package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A server answer without a title must never become the name «null» (owner's screenshot, 10 Dec). */
class NoTitleTest {
    @Test fun `no title from the server is no title`() {
        val api = JSONObject("""{"title": null}""")
        assertTrue(api.isNull("title"))
        assertNull(serverTitle(api))
        assertNull(serverTitle(JSONObject("{}")))
        assertEquals("جلسه‌ی فروش", serverTitle(JSONObject("""{"title": " جلسه‌ی فروش "}""")))
    }

    @Test fun `the name null is not a title, so it is shown as a date and replaced`() {
        for (name in listOf("null", "null (1)", "null.m4a", "null (12).m4a")) {
            assertTrue(name, FileNames.isNoTitle(name))
            assertFalse(name, FileNames.isMeaningful(name))
        }
        assertFalse(FileNames.isNoTitle("Null hypothesis"))
        assertTrue(FileNames.isMeaningful("Null hypothesis"))
    }
}

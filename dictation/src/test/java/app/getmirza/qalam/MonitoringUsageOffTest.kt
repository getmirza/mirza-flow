package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review of alpha61, finding 1: with the usage switch off nothing of an event is recorded, not even the error
 * reports' breadcrumb (it was written before the check).
 */
class MonitoringUsageOffTest {
    private val crumbs = ArrayList<String>()

    @After fun tearDown() {
        Monitoring.errors = null
        Monitoring.usageAllowed = { true }
    }

    @Test
    fun `usage off - an event leaves no breadcrumb, usage on - it does`() {
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { crumbs += "$category:$message" }
        }
        Monitoring.usageAllowed = { false }
        Monitoring.event("full_typing_daily", mapOf("chars_typed" to 3))
        assertTrue(crumbs.toString(), crumbs.isEmpty())
        Monitoring.usageAllowed = { true }
        Monitoring.event("full_typing_daily", mapOf("chars_typed" to 3))
        assertEquals(1, crumbs.size)
    }
}

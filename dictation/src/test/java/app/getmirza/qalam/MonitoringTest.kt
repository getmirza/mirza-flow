package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringTest {
    @Test
    fun `a usage event has the shape Rybbit's track endpoint accepts`() {
        val body = UsageEvent.custom("record_start", "home", mapOf("kind" to "in_person", "minutes" to 3, "online" to false))
            .body(siteId = "3", userId = "u-1", anonymousId = "install-1", appVersion = "0.9.51", language = "fa-IR")
        assertEquals("custom_event", body.getString("type"))
        assertEquals("3", body.getString("site_id"))
        assertEquals("record_start", body.getString("event_name"))
        assertEquals("/home", body.getString("pathname"))
        assertEquals(UsageEvent.HOST, body.getString("hostname"))
        assertEquals("u-1", body.getString("user_id"))
        assertEquals("install-1", body.getString("anonymous_id"))
        // Rybbit takes the properties as a JSON string.
        val props = JSONObject(body.getString("properties"))
        assertEquals("in_person", props.getString("kind"))
        assertEquals(3, props.getInt("minutes"))
        assertFalse(props.getBoolean("online"))
        assertEquals("0.9.51", props.getString("app_version"))
    }

    @Test
    fun `a screen is a pageview and has no event name`() {
        val body = UsageEvent.pageview("files").body("3", null, "a", "1", "fa")
        assertEquals("pageview", body.getString("type"))
        assertEquals("/files", body.getString("pathname"))
        assertFalse(body.has("event_name"))
        assertFalse(body.has("user_id"))
    }

    @Test
    fun `long values are cut, so no text the user wrote can ride along`() {
        val body = UsageEvent.custom("x", "home", mapOf("v" to "a".repeat(500))).body("3", null, "a", "1", "fa")
        assertTrue(JSONObject(body.getString("properties")).getString("v").length <= 64)
    }

    @Test
    fun `nothing is sent when usage events are not configured`() {
        var sent = 0
        UsageSender("", "", "a", "1", "fa", "ua") { _, _, _ -> sent++ }.send(UsageEvent.pageview("home"))
        Thread.sleep(50)
        assertEquals(0, sent)
    }
}

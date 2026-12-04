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

    // alpha74 (owner: "these events must work"): a caller learns whether the event reached the server, so a once-a-day
    // or once-per-install event is not counted as done when it was dropped.
    @Test
    fun `a send says whether it reached the server`() {
        val results = java.util.concurrent.LinkedBlockingQueue<Boolean>()
        val ok = UsageSender("https://u.test", "6", "a", "1", "fa", "ua") { _, _, _ -> }
        ok.send(UsageEvent.custom("x", "home", emptyMap())) { results.put(it) }
        assertEquals(true, results.poll(2, java.util.concurrent.TimeUnit.SECONDS))
        val down = UsageSender("https://u.test", "6", "a", "1", "fa", "ua") { _, _, _ -> throw java.io.IOException("no network") }
        down.send(UsageEvent.custom("x", "home", emptyMap())) { results.put(it) }
        assertEquals(false, results.poll(2, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test
    fun `an event the usage gate stops is reported as not sent`() {
        val before = Monitoring.usageAllowed
        val sentBefore = Monitoring.usage
        try {
            var posted = 0
            Monitoring.usage = UsageSender("https://u.test", "6", "a", "1", "fa", "ua") { _, _, _ -> posted++ }
            Monitoring.usageAllowed = { false }
            var result: Boolean? = null
            Monitoring.event("x", emptyMap()) { result = it }
            assertEquals(false, result)
            assertEquals(0, posted)
        } finally {
            Monitoring.usageAllowed = before
            Monitoring.usage = sentBefore
        }
    }
}

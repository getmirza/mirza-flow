package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaSettingsSync.Result
import app.getmirza.qalam.ApiException
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.IOException
import java.util.concurrent.Future
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The keyboard's settings kept on the account (owner, 22 Dec 2026): a new install is offered the account's copy, an
 * install that already has its own settings is never overwritten without a choice, and a change here is saved.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
class MirzaSettingsSyncTest {
    // The account's copy as the server sends it

    @Test fun `the account's settings are switches, numbers, names and lists of names`() {
        val copy = MirzaAccountSettings.parse("""{"settings":{"key_borders":false,"height":115,"digits":"auto","languages":["a","b"]},"version":4}""")!!
        assertEquals(mapOf("key_borders" to false, "height" to 115, "digits" to "auto", "languages" to listOf("a", "b")), copy.settings)
        assertEquals(4, copy.version)
        assertTrue(copy.known)
    }

    @Test fun `odd values are dropped, and an account with none has none`() {
        val odd = MirzaAccountSettings.parse("""{"settings":{"a":1.5,"b":null,"c":{"x":1},"d":[1,"ok"],"e":"${"x".repeat(65)}","f":true}}""")!!
        assertEquals(mapOf("d" to listOf("ok"), "f" to true), odd.settings)
        assertNull(MirzaAccountSettings.parse("""{"settings":null,"version":2}""")!!.settings)
        assertNull("nothing kept is nothing to offer", MirzaAccountSettings.parse("""{"settings":{}}""")!!.settings)
        assertNull(MirzaAccountSettings.parse("<html>proxy error</html>"))
    }

    @Test fun `a server that does not know settings yet is told apart from an account with none`() {
        assertFalse(MirzaAccountSettings.parse("""{"clip_pins":[],"version":3}""")!!.known)
        assertTrue(MirzaAccountSettings.parse("""{"clip_pins":[],"settings":null}""")!!.known)
    }

    @Test fun `what is sent is the settings only`() {
        val sent = JSONObject(MirzaAccountSettings.body(mapOf("key_borders" to true, "languages" to listOf("a"))))
        assertEquals(setOf("settings"), sent.keys().asSequence().toSet())
        assertEquals(true, sent.getJSONObject("settings").getBoolean("key_borders"))
        assertEquals("a", sent.getJSONObject("settings").getJSONArray("languages").getString(0))
    }

    // The sync

    private companion object {
        const val NONE = """{"clip_pins":[],"emoji_pins":[],"settings":null,"version":0}"""
    }

    private class FakeServer(var answer: String = NONE) : MirzaPinSync.Server {
        var gets = 0
        val puts = mutableListOf<JSONObject>()
        var getError: IOException? = null
        val putErrors = ArrayDeque<IOException>()
        /** A server that knows settings keeps what was put; one that does not ([old]) answers without them. */
        var old = false
        override fun get(): String {
            gets++
            getError?.let { throw it }
            return answer
        }
        override fun put(body: String): String {
            puts += JSONObject(body)
            putErrors.removeFirstOrNull()?.let { throw it }
            if (old) return """{"clip_pins":[],"version":9}"""
            answer = JSONObject().put("settings", puts.last().getJSONObject("settings")).put("version", 9).toString()
            return answer
        }
        override fun delete() = Unit
    }

    private class FakeLocal(var settings: Map<String, Any>) : MirzaSettingsSync.Local {
        var applied = 0
        var applyError: RuntimeException? = null
        override fun read() = settings
        override fun apply(settings: Map<String, Any>): Int {
            applyError?.let { throw it }
            applied++
            val changed = settings.count { (k, v) -> k in this.settings && this.settings[k] != v }
            this.settings = this.settings + settings.filterKeys { it in this.settings }
            return changed
        }
    }

    private lateinit var context: Context
    private val scheduled = mutableListOf<Runnable>()
    private val events = mutableListOf<Pair<String, Map<String, Any?>>>()
    private var signedIn = true
    private var who = "user-1"
    private var now = 1_000_000L

    @Before fun clean() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(MirzaSettingsSync.STATE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun sync(server: FakeServer, local: FakeLocal) = MirzaSettingsSync(
        state = context.getSharedPreferences(MirzaSettingsSync.STATE, Context.MODE_PRIVATE),
        run = { it.run() },
        main = { it.run() },
        later = { _, task -> scheduled += task; null as Future<*>? },
        signedIn = { signedIn },
        account = { who },
        server = server,
        local = local,
        clock = { now },
        onEvent = { name, props -> events += name to props },
    )

    @Test fun `an offer the first run no longer waited for is not counted as made`() {
        val s = sync(FakeServer(there), FakeLocal(here))
        s.available("onboarding") { false }
        assertTrue(events.isEmpty())
    }

    private fun runScheduled() = scheduled.toList().also { scheduled.clear() }.forEach { it.run() }
    private fun names() = events.map { it.first }

    private val here = mapOf<String, Any>("key_borders" to true, "height" to 100, "languages" to listOf("fa", "en"))
    private val there = """{"settings":{"key_borders":false,"height":115,"languages":["fa"],"from_a_newer_app":"x"},"version":5}"""

    @Test fun `one change here does not undo what another phone saved`() {
        val server = FakeServer()
        val local = FakeLocal(mapOf("key_borders" to true, "height" to 100))
        val s = sync(server, local)
        s.maybeSync() // first save: this phone and the account are in step
        server.answer = """{"settings":{"key_borders":true,"height":130},"version":10}""" // the other phone
        now += 7 * 60 * 60 * 1000L
        local.settings = local.settings + ("key_borders" to false)
        s.changed(); runScheduled()
        val saved = server.puts.last().getJSONObject("settings")
        assertEquals(false, saved.getBoolean("key_borders"))
        assertEquals(130, saved.getInt("height"))
    }

    @Test fun `signed out, nothing is read, sent or offered`() {
        signedIn = false
        val server = FakeServer(there)
        val s = sync(server, FakeLocal(here))
        s.maybeSync()
        s.changed()
        runScheduled()
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(false, offered)
        assertEquals(0, server.gets)
        assertTrue(server.puts.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun `an account with no settings takes this phone's, once`() {
        val server = FakeServer()
        val s = sync(server, FakeLocal(here))
        s.maybeSync()
        val sent = server.puts.single()
        assertEquals(setOf("settings"), sent.keys().asSequence().toSet())
        assertEquals(100, sent.getJSONObject("settings").getInt("height"))
        assertEquals(listOf(MirzaSettingsSync.SAVED), names())
        assertEquals(mapOf("n" to 3, "first" to true), events.single().second)
        s.maybeSync()
        assertEquals("nothing changed: no second read or write", 1 to 1, server.gets to server.puts.size)
    }

    @Test fun `an install with its own settings is not overwritten by the account, and does not overwrite it`() {
        val server = FakeServer(there)
        val local = FakeLocal(here)
        val s = sync(server, local)
        s.maybeSync()
        s.maybeSync()
        assertEquals(here, local.settings)
        assertEquals(0, local.applied)
        assertTrue(server.puts.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test fun `a setting changed here is saved, and what a newer app keeps on the account stays`() {
        val server = FakeServer(there)
        val local = FakeLocal(here)
        val s = sync(server, local)
        s.maybeSync()
        local.settings = here + ("height" to 85)
        s.changed()
        assertTrue("not at once: a row of taps is one save", server.puts.isEmpty())
        runScheduled()
        val sent = server.puts.single().getJSONObject("settings")
        assertEquals(85, sent.getInt("height"))
        assertEquals("an unchanged value here does not replace the account's", false, sent.getBoolean("key_borders"))
        assertEquals("x", sent.getString("from_a_newer_app"))
        assertEquals(mapOf("n" to 3, "first" to false), events.single { it.first == MirzaSettingsSync.SAVED }.second)
    }

    @Test fun `a setting this version adds is not a change by the person`() {
        val server = FakeServer(there)
        val local = FakeLocal(here)
        val s = sync(server, local)
        s.maybeSync()
        local.settings = here + ("new_in_this_version" to true)
        s.maybeSync()
        assertTrue(server.puts.isEmpty())
    }

    @Test fun `the account's settings are offered, and used only when chosen`() {
        val server = FakeServer(there)
        val local = FakeLocal(here)
        val s = sync(server, local)
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(true, offered)
        assertEquals(here, local.settings)
        var result: Result? = null
        s.use("onboarding") { result = it }
        assertEquals(Result.APPLIED, result)
        assertEquals(mapOf("key_borders" to false, "height" to 115, "languages" to listOf("fa")), local.settings)
        assertTrue("the account is not written by taking its copy", server.puts.isEmpty())
        assertEquals("read once for the offer and its use", 1, server.gets)
        assertEquals(listOf(MirzaSettingsSync.OFFERED, MirzaSettingsSync.APPLIED), names())
        assertEquals(mapOf("where" to "onboarding", "n" to 3), events.last().second)
        // Afterwards a change here is saved.
        local.settings = local.settings + ("height" to 100)
        s.changed()
        runScheduled()
        assertEquals(100, server.puts.single().getJSONObject("settings").getInt("height"))
    }

    @Test fun `once answered, the offer is not made again`() {
        val s = sync(FakeServer(there), FakeLocal(here))
        s.use("onboarding") {}
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(false, offered)
    }

    @Test fun `set up fresh - nothing is applied, and the new setup is saved to the account`() {
        val server = FakeServer(there)
        val local = FakeLocal(here)
        val s = sync(server, local)
        s.available("onboarding") { true }
        s.fresh("onboarding")
        assertEquals(0, local.applied)
        assertEquals(listOf(MirzaSettingsSync.OFFERED, MirzaSettingsSync.DECLINED), names())
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(false, offered)
        s.changed() // the setup questions were answered
        runScheduled()
        assertEquals(true, server.puts.single().getJSONObject("settings").getBoolean("key_borders"))
    }

    @Test fun `an account with no settings has nothing to offer`() {
        val s = sync(FakeServer(), FakeLocal(here))
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(false, offered)
        var result: Result? = null
        s.use("settings") { result = it }
        assertEquals(Result.NONE, result)
        assertFalse(MirzaSettingsSync.OFFERED in names())
        assertFalse(MirzaSettingsSync.FAILED in names())
    }

    @Test fun `offline or a server error - no offer, setup goes on, the failure is counted without content`() {
        val server = FakeServer(there).apply { getError = IOException("no route to host 10.1.2.3") }
        val local = FakeLocal(here)
        val s = sync(server, local)
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(false, offered)
        assertEquals(MirzaSettingsSync.FAILED to mapOf("op" to "read", "reason" to "IOException"), events.single())
        server.getError = ApiException(503, "busy")
        var result: Result? = null
        s.use("settings") { result = it }
        assertEquals(Result.FAILED, result)
        assertEquals(mapOf("op" to "read", "reason" to "503"), events.last().second)
        assertEquals(here, local.settings)
    }

    @Test fun `settings that cannot be applied are a counted failure`() {
        val local = FakeLocal(here).apply { applyError = IllegalStateException("boom") }
        val s = sync(FakeServer(there), local)
        var result: Result? = null
        s.use("onboarding") { result = it }
        assertEquals(Result.FAILED, result)
        assertEquals(mapOf("op" to "apply", "reason" to "IllegalStateException"), events.last().second)
        assertFalse(MirzaSettingsSync.APPLIED in names())
    }

    @Test fun `a server that does not know settings yet is not written, and offers nothing`() {
        val server = FakeServer("""{"clip_pins":[],"emoji_pins":[],"version":3}""").apply { old = true }
        val s = sync(server, FakeLocal(here))
        s.maybeSync()
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals(false, offered)
        assertTrue(server.puts.isEmpty())
        assertEquals(mapOf("op" to "save", "reason" to "unsupported"), events.single().second)
        s.maybeSync()
        assertEquals("not asked again at every start", 1, events.size)
    }

    @Test fun `a save that failed is counted and tried again`() {
        val server = FakeServer().apply { putErrors += IOException("timeout") }
        val s = sync(server, FakeLocal(here))
        s.maybeSync()
        assertEquals(MirzaSettingsSync.FAILED to mapOf("op" to "save", "reason" to "IOException"), events.single())
        runScheduled()
        assertEquals(2, server.puts.size)
        assertEquals(MirzaSettingsSync.SAVED, names().last())
    }

    @Test fun `a refused save waits and is not repeated at every start`() {
        val server = FakeServer().apply { putErrors += ApiException(422, "bad") }
        val s = sync(server, FakeLocal(here))
        s.maybeSync()
        s.maybeSync()
        runScheduled()
        assertEquals(1, server.puts.size)
        now += MirzaSettingsSync.EVERY_MS
        s.maybeSync()
        assertEquals(2, server.puts.size)
    }

    @Test fun `another account - its copy is not overwritten by what this phone had`() {
        val server = FakeServer()
        val local = FakeLocal(here)
        val s = sync(server, local)
        s.maybeSync() // user-1 takes this phone's settings
        who = "user-2"
        server.answer = there
        server.puts.clear()
        s.maybeSync()
        assertTrue(server.puts.isEmpty())
        assertEquals(here, local.settings)
        var offered: Boolean? = null
        s.available("onboarding") { offered = it; true }
        assertEquals("the other account's copy can still be chosen", true, offered)
    }

    @Test fun `no event carries a setting's value`() {
        val server = FakeServer(there)
        val local = FakeLocal(here)
        val s = sync(server, local)
        s.available("onboarding") { true }
        s.use("onboarding") {}
        local.settings = local.settings + ("height" to 85)
        s.changed()
        runScheduled()
        val allowed = setOf("where", "n", "first", "op", "reason")
        events.forEach { (name, props) ->
            assertTrue(name, props.keys.all { it in allowed })
            assertTrue(name, props.values.all { it is Int || it is Boolean || it in setOf("onboarding", "settings", "read", "save", "apply") })
        }
        assertEquals(listOf(MirzaSettingsSync.OFFERED, MirzaSettingsSync.APPLIED, MirzaSettingsSync.SAVED), names())
    }
}

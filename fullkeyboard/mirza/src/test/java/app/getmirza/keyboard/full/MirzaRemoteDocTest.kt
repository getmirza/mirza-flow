package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.GiftStatus
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.RemoteWords
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Signed remote documents (keyboard/REMOTE_CONFIG.md): the signature and header rules ([MirzaRemoteDoc]), and what the
 * store does with them on disk: the last good settings stay whenever a document is refused, the kill list stands
 * above them, and settings that never bring a keyboard up are taken back. A new [store] is a new start of the app.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaRemoteDocTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var site: PackTestServer
    private lateinit var root: File
    private val events = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var now = Instant.parse("2026-12-20T00:00:00Z").toEpochMilli()
    private var who = TestRemote.WHO
    private val settings = MirzaRemoteDoc.SETTINGS

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "remote-test").apply { deleteRecursively() }
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
    }

    @After
    fun tearDown() {
        site.close()
        Monitoring.errors = null
        MirzaPacks.resetForTests()
    }

    /** A new start of the app, wired to [RemoteFlags] as the app wires it. */
    private fun store() = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report, { now }, keys = TestRemote.KEYS, who = { who }) { s, texts, words ->
        RemoteFlags.values = s.values
        RemoteFlags.texts = texts
        RemoteWords.words = words
    }

    private fun sync(s: MirzaPackStore) = MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report, onNeedsApp = {})

    /** This start came up: a keyboard was shown and was still there a moment later. */
    private fun MirzaPackStore.cameUp() = apply { boot(); shown(); settled() }

    /** The state as it is written down. */
    private fun state() = java.util.Properties().apply { File(root, "state.properties").reader(Charsets.UTF_8).use(::load) }

    /** A start whose keyboard showed and died at once. */
    private fun crashed() = store().also { it.boot(); it.shown() }

    private fun open(file: String, have: Long = 0, name: String = settings, keys: List<String> = TestRemote.KEYS) =
        MirzaRemoteDoc.open(file, name, keys, who, now, have)

    private fun doc(body: String = """{"format":1}""", serial: Long = TestRemote.next(), expires: String = "2099-01-01T00:00:00Z", more: String = "") =
        TestRemote.header(settings, body, serial, expires, more)

    private val swipeOff = """{"format":1,"switches":{"swipe":false},"numbers":{"low_minutes":30}}"""

    // ---- the signature and the header ----

    @Test
    fun `a good document is opened, with its serial and body`() {
        val v = open(TestRemote.file(doc(swipeOff, serial = 7)))
        assertEquals(MirzaRemoteDoc.OK, v.reason)
        assertEquals(7L, v.doc!!.serial)
        assertEquals(false, v.doc!!.body.getJSONObject("switches").get("swipe"))
        assertEquals("the serial the phone has is nothing new", MirzaRemoteDoc.SAME, open(TestRemote.file(doc(serial = 7)), have = 7).reason)
    }

    @Test
    fun `a changed text, a missing signature and another key's signature are refused`() {
        val good = TestRemote.file(doc(swipeOff, serial = 7))
        assertEquals(MirzaRemoteDoc.SIGNATURE, open(good.replace("low_minutes", "low_minutez")).reason)
        assertEquals("one byte of the body", MirzaRemoteDoc.SIGNATURE, open(good.replace(":30}", ":31}")).reason)
        assertEquals(MirzaRemoteDoc.MALFORMED, open("""{"format":2,"docs":[{"signed":${org.json.JSONObject.quote(doc())}}]}""").reason)
        assertEquals("the unsigned file of the versions before", MirzaRemoteDoc.MALFORMED, open("""{"format":1,"switches":{"swipe":false}}""").reason)
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private
        assertEquals("signed by a key the app does not pin", MirzaRemoteDoc.SIGNATURE, open(TestRemote.file(doc(), by = other)).reason)
        assertEquals("the tests' key is not one of the app's", MirzaRemoteDoc.SIGNATURE, open(good, keys = MirzaRemoteDoc.KEYS).reason)
        assertEquals("the app pins two keys: the one in use and a spare", 2, MirzaRemoteDoc.KEYS.distinct().size)
        assertFalse(MirzaRemoteDoc.TEST_KEY in MirzaRemoteDoc.KEYS)
    }

    @Test
    fun `an old, expired, misnamed or misshapen document is refused`() {
        assertEquals(MirzaRemoteDoc.STALE, open(TestRemote.file(doc(serial = 6)), have = 7).reason)
        assertEquals(MirzaRemoteDoc.EXPIRED, open(TestRemote.file(doc(expires = "2026-12-19T23:59:59Z"))).reason)
        assertEquals(MirzaRemoteDoc.OK, open(TestRemote.file(doc(expires = "2026-12-20T00:00:01Z"))).reason)
        assertEquals("a signed manifest is not the settings", MirzaRemoteDoc.WRONG_DOC, open(TestRemote.file(TestRemote.header(MirzaRemoteDoc.PACKS, """{"format":1}"""))).reason)
        for (bad in listOf(
            """{"doc":"settings","serial":0,"issued_at":"2026-12-16T00:00:00Z","expires_at":"2099-01-01T00:00:00Z","body":{}}""",
            """{"doc":"settings","serial":"8","issued_at":"2026-12-16T00:00:00Z","expires_at":"2099-01-01T00:00:00Z","body":{}}""",
            """{"doc":"settings","serial":8,"issued_at":"2026-12-16T00:00:00Z","body":{}}""",
            """{"doc":"settings","serial":8,"issued_at":"2026-12-16T00:00:00Z","expires_at":"tomorrow","body":{}}""",
            """{"doc":"settings","serial":8,"issued_at":"2026-12-16T00:00:00Z","expires_at":"2099-01-01T00:00:00Z","body":[]}""",
            """{"doc":"settings","serial":8,"issued_at":"2026-12-16T00:00:00Z","expires_at":"2099-01-01T00:00:00Z","rollout":{"percent":101},"body":{}}""",
            """{"doc":"settings","serial":8,"issued_at":"2026-12-16T00:00:00Z","expires_at":"2099-01-01T00:00:00Z","variants":{"a":50,"b":40},"body":{}}""",
            """not json""",
        )) assertEquals(bad, MirzaRemoteDoc.MALFORMED, open(TestRemote.file(bad)).reason)
        assertEquals(MirzaRemoteDoc.MALFORMED, open("<html>").reason)
        assertEquals("no entry", MirzaRemoteDoc.MALFORMED, open("""{"format":2,"docs":[]}""").reason)
    }

    @Test
    fun `a document for another app version, language or plan is not for this phone`() {
        assertEquals(MirzaRemoteDoc.APP, open(TestRemote.file(doc(more = """"app":{"min_code":20,"max_code":null},"""))).reason)
        assertEquals(MirzaRemoteDoc.APP, open(TestRemote.file(doc(more = """"app":{"min_code":1,"max_code":18},"""))).reason)
        assertEquals(MirzaRemoteDoc.OK, open(TestRemote.file(doc(more = """"app":{"min_code":19,"max_code":19},"""))).reason)
        assertEquals(MirzaRemoteDoc.WHEN, open(TestRemote.file(doc(more = """"when":{"lang":"en"},"""))).reason)
        assertEquals(MirzaRemoteDoc.WHEN, open(TestRemote.file(doc(more = """"when":{"plan":"paid"},"""))).reason)
        assertEquals(MirzaRemoteDoc.OK, open(TestRemote.file(doc(more = """"when":{"lang":"fa","plan":"free"},"""))).reason)
        assertEquals("a condition this app does not know is never met", MirzaRemoteDoc.WHEN, open(TestRemote.file(doc(more = """"when":{"country":"ir"},"""))).reason)
        assertFalse("not for this phone is not a refusal", open(TestRemote.file(doc(more = """"when":{"lang":"en"},"""))).refused)
        who = MirzaRemoteDoc.Who("test-install", 19, "en", true)
        assertEquals(MirzaRemoteDoc.OK, open(TestRemote.file(doc(more = """"when":{"lang":"en","plan":"paid"},"""))).reason)
    }

    // ---- rollout and A/B groups ----

    @Test
    fun `an install keeps its rollout share, and a wider share keeps every install of the narrower one`() {
        val ids = (1..2000).map { "install-$it" }
        for (id in ids.take(50)) assertEquals(MirzaRemoteDoc.bucket(id, "emoji-v3"), MirzaRemoteDoc.bucket(id, "emoji-v3"))
        assertTrue(ids.all { MirzaRemoteDoc.bucket(it, "emoji-v3") in 0..99 })
        val in10 = ids.count { MirzaRemoteDoc.bucket(it, "emoji-v3") < 10 }
        assertTrue("about a tenth: $in10", in10 in 140..260)
        assertTrue("another salt, another split", ids.any { MirzaRemoteDoc.bucket(it, "emoji-v3") != MirzaRemoteDoc.bucket(it, "other") })
        fun taken(id: String, percent: Int): Boolean {
            who = MirzaRemoteDoc.Who(id, 19, "fa", false)
            return open(TestRemote.file(doc(more = """"rollout":{"percent":$percent,"salt":"emoji-v3"},"""))).reason == MirzaRemoteDoc.OK
        }
        val at10 = ids.take(300).filter { taken(it, 10) }
        assertTrue(at10.isNotEmpty() && at10.size < 300)
        assertTrue("1 to 10 to 50 to 100 only ever adds installs", at10.all { taken(it, 50) } && ids.take(300).all { taken(it, 100) })
        assertTrue(ids.take(300).none { taken(it, 0) })
    }

    @Test
    fun `an install outside the new document's share takes the one after it`() {
        val inside = (1..500).map { "install-$it" }.first { MirzaRemoteDoc.bucket(it, "s") < 10 }
        val outside = (1..500).map { "install-$it" }.first { MirzaRemoteDoc.bucket(it, "s") >= 10 }
        val file = TestRemote.file(doc(swipeOff, serial = 8, more = """"rollout":{"percent":10,"salt":"s"},"""), doc(serial = 6))
        who = MirzaRemoteDoc.Who(inside, 19, "fa", false)
        assertEquals(8L, open(file).doc!!.serial)
        who = MirzaRemoteDoc.Who(outside, 19, "fa", false)
        assertEquals(6L, open(file).doc!!.serial)
        assertEquals("and has nothing new when it already has it", MirzaRemoteDoc.SAME, open(file, have = 6).reason)
        assertEquals("alone, the new document is just not for it", MirzaRemoteDoc.ROLLOUT, open(TestRemote.file(doc(serial = 8, more = """"rollout":{"percent":10,"salt":"s"},"""))).reason)
    }

    @Test
    fun `an install keeps its group of an A-B test, and the group's values lie over the document's`() {
        val more = """"rollout":{"percent":100,"salt":"t"},"variants":{"a":50,"b":50},"""
        val groups = (1..400).map { id ->
            who = MirzaRemoteDoc.Who("install-$id", 19, "fa", false)
            val first = open(TestRemote.file(doc(more = more))).doc!!.variant
            assertEquals(first, open(TestRemote.file(doc(more = more))).doc!!.variant)
            first
        }
        assertEquals(setOf("a", "b"), groups.toSet())
        assertTrue("about half each: ${groups.count { it == "a" }}", groups.count { it == "a" } in 150..250)
        who = TestRemote.WHO
        val group = open(TestRemote.file(doc(more = more))).doc!!.variant
        val s = store()
        val body = """{"format":1,"numbers":{"low_minutes":15},"variants":{"$group":{"numbers":{"low_minutes":25},"switches":{"swipe":false}}}}"""
        assertTrue(s.acceptSettings(TestRemote.file(doc(body, more = more))))
        assertEquals(25, s.settings.number("low_minutes"))
        assertFalse(s.settings.switch("swipe"))
        assertEquals(group, s.remote["remote_variant"])
    }

    // ---- the script and the app agree ----

    @Test
    fun `a document signed by sign-remote py is taken, with the script's rollout share and group`() {
        val file = javaClass.getResource("/remote/vector-settings.json")!!.readText()
        val v = open(file)
        assertEquals(MirzaRemoteDoc.OK, v.reason)
        assertEquals(42L, v.doc!!.serial)
        // The script's `verify --install test-install` says: bucket 62, variant 'b'.
        assertEquals(62, MirzaRemoteDoc.bucket("test-install", "vector"))
        assertEquals("b", v.doc!!.variant)
        assertEquals(MirzaRemoteDoc.SIGNATURE, open(file.replace("«آنلاین»", "«آفلاین»")).reason)
        who = MirzaRemoteDoc.Who("test-install", 9, "fa", false)
        assertEquals("the script's app.min_code", MirzaRemoteDoc.APP, open(file).reason)
        who = TestRemote.WHO
        val s = store()
        assertTrue(s.acceptSettings(file))
        assertFalse(RemoteFlags.on(RemoteFlags.SWIPE))
        assertEquals("the group's number", 20, RemoteFlags.number(RemoteFlags.LOW_MINUTES))
        assertEquals("زمان دیکته‌ی «آنلاین» تمام شد.\nاشتراک بگیرید: \"میرزا\" \\ ۱۰۰٪", RemoteFlags.texts.getValue("no_credit").first)
        assertEquals("Online time is used up — subscribe.", RemoteFlags.texts.getValue("no_credit").second)
    }

    // ---- the store: defaults, the last good settings, offline ----

    @Test
    fun `with no document every flag has its built-in default`() {
        val s = store().cameUp()
        assertEquals(MirzaPackPolicy.Settings.DEFAULTS, s.settings)
        for (f in RemoteFlags.ALL) when (f) {
            is RemoteFlags.Switch -> assertTrue(f.key, RemoteFlags.on(f) && s.settings.switch(f.key))
            is RemoteFlags.Number -> assertEquals(f.key, f.default, RemoteFlags.number(f))
        }
        assertEquals("ten minutes", 600L, GiftStatus.LOW_SECONDS)
        assertEquals(3, RemoteFlags.number(RemoteFlags.PLAN_LOW_DAYS))
        assertEquals("the app's own text", "فا", tr("no_credit", "فا", "en"))
        assertEquals(0L, s.remote["remote_serial"])
    }

    @Test
    fun `a good document changes the flags, and every refused one leaves the last good settings`() {
        var s = store()
        assertTrue(s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 100))))
        assertFalse(RemoteFlags.on(RemoteFlags.SWIPE))
        assertEquals(30 * 60L, GiftStatus.LOW_SECONDS)
        assertEquals(100L, s.remote["remote_serial"])
        val on = """{"format":1,"switches":{"swipe":true}}"""
        val good = TestRemote.file(doc(on, serial = 200))
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private
        val refused = mapOf(
            "bad signature" to good.replace("true", "true "),
            "wrong key" to TestRemote.file(doc(on, serial = 200), by = other),
            "unsigned" to on,
            "stale serial" to TestRemote.file(doc(on, serial = 99)),
            "expired" to TestRemote.file(doc(on, serial = 200, expires = "2026-12-19T00:00:00Z")),
            "malformed JSON" to """{"format":2,"docs":[{"signed":"{","sig":""}]}""",
            "not JSON" to "<html>",
            "another body format" to TestRemote.file(doc("""{"format":9,"switches":{"swipe":true}}""", serial = 200)),
            "switches of the wrong type" to TestRemote.file(doc("""{"format":1,"switches":[true]}""", serial = 200)),
        )
        for ((what, file) in refused) {
            val before = events.count { it.startsWith(MirzaPackPolicy.SETTINGS_REJECTED) }
            assertFalse(what, s.acceptSettings(file))
            assertFalse(what, RemoteFlags.on(RemoteFlags.SWIPE))
            assertEquals(what, 30, s.settings.number("low_minutes"))
            assertEquals(what, 100L, s.remote["remote_serial"])
            assertEquals("$what is reported: $events", before + 1, events.count { it.startsWith(MirzaPackPolicy.SETTINGS_REJECTED) })
        }
        // Not for this phone: nothing changes, and nothing is reported.
        val quiet = events.size
        assertFalse(s.acceptSettings(TestRemote.file(doc(on, serial = 200, more = """"app":{"min_code":20},"""))))
        assertFalse(s.acceptSettings(TestRemote.file(doc(on, serial = 200, more = """"rollout":{"percent":0,"salt":""},"""))))
        assertFalse("no answer", s.acceptSettings(null))
        assertEquals(quiet, events.size)
        // The last good settings outlive the process.
        s = store().cameUp()
        assertFalse(RemoteFlags.on(RemoteFlags.SWIPE))
        assertEquals(30, s.settings.number("low_minutes"))
        // The way back is a later serial with the content before.
        assertTrue(s.acceptSettings(good))
        assertTrue(RemoteFlags.on(RemoteFlags.SWIPE))
        assertEquals("a key the document no longer names is back at its default", 10, s.settings.number("low_minutes"))
        assertTrue("the same serial again is an answer that changes nothing", s.acceptSettings(good))
        assertFalse("the older one is not taken again", s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 100))))
        assertTrue(RemoteFlags.on(RemoteFlags.SWIPE))
    }

    @Test
    fun `a key of the wrong type or out of range is refused by itself`() {
        val s = store()
        val body = """{"format":1,"switches":{"swipe":"off","rewrite":false,"new_feature":true},"numbers":{"low_minutes":0,"plan_low_days":5,"check_hours":1.5}}"""
        assertTrue(s.acceptSettings(TestRemote.file(doc(body))))
        assertTrue("the default of the bad switch", s.settings.switch("swipe"))
        assertFalse("the good switch counts", s.settings.switch("rewrite"))
        assertEquals("the default of the number out of range", 10, s.settings.number("low_minutes"))
        assertEquals(5, s.settings.number("plan_low_days"))
        assertEquals(6, s.settings.number("check_hours"))
        for (key in listOf("swipe", "low_minutes", "check_hours")) assertTrue("$key: $events", events.any { it.startsWith(MirzaPackPolicy.SETTINGS_REJECTED) && "reason=key:$key" in it })
    }

    @Test
    fun `the server rewords any text of the app, it stays over a start, and a later document takes it back`() {
        val s = store()
        val body = """{"format":1,"words":{"متن مرتب بود":"همه چیز درست بود","{1} مگابایت دانلود شد":"دانلود {1} تمام شد","{1}":"هر چیزی"},"switches":{"swipe":false}}"""
        assertTrue(s.acceptSettings(TestRemote.file(doc(body))))
        assertEquals("همه چیز درست بود", tr("متن مرتب بود"))
        assertEquals("دانلود ۱۲ تمام شد", tr("۱۲ مگابایت دانلود شد"))
        assertEquals("a line that would take every text is left out", "متن دیگر", tr("متن دیگر"))
        assertTrue(events.toString(), events.any { "reason=key:words" in it })
        assertFalse("the words are not in the report", events.any { "مرتب" in it })
        assertFalse("the rest of the document counts", RemoteFlags.on(RemoteFlags.SWIPE))
        RemoteWords.words = emptyMap()
        store().cameUp()
        assertEquals("read again at the next start", "همه چیز درست بود", tr("متن مرتب بود"))
        assertTrue(s.acceptSettings(TestRemote.file(doc())))
        assertEquals("متن مرتب بود", tr("متن مرتب بود"))
    }

    @Test
    fun `the kill list takes every reworded text back`() {
        val words = mapOf("متن مرتب بود" to "بد")
        MirzaPacks.settingsChanged(MirzaPackPolicy.Settings(emptyMap()), emptyMap(), words)
        assertEquals("بد", tr("متن مرتب بود"))
        MirzaPacks.settingsChanged(MirzaPackPolicy.Settings(mapOf("remote_words" to false)), emptyMap(), words)
        assertEquals("متن مرتب بود", tr("متن مرتب بود"))
    }

    @Test
    fun `words whose keyboard dies at every start are taken back with their document`() {
        assertTrue(store().cameUp().acceptSettings(TestRemote.file(doc("""{"format":1,"words":{"متن مرتب بود":"بد"}}"""))))
        repeat(MirzaPackPolicy.MAX_ATTEMPTS) { crashed() }
        crashed()
        assertEquals("متن مرتب بود", tr("متن مرتب بود"))
    }

    @Test
    fun `a words part that is not an object refuses the body`() {
        val s = store()
        assertFalse(s.acceptSettings(TestRemote.file(doc("""{"format":1,"words":["متن"]}"""))))
    }

    @Test
    fun `the server words only the texts the app names, in both languages`() {
        val s = store()
        val long = "ب".repeat(RemoteFlags.MAX_TEXT + 1)
        val body = """{"format":1,"texts":{"no_credit":{"fa":"زمان شما تمام شد.","en":"Your time is used up."},"signed_out":{"fa":"فقط فارسی"},""" +
            """"dictation_off":{"fa":"$long","en":"x"},"unknown_text":{"fa":"الف","en":"a"}}}"""
        assertTrue(s.acceptSettings(TestRemote.file(doc(body))))
        assertEquals(setOf("no_credit"), RemoteFlags.texts.keys)
        assertEquals(tr("زمان شما تمام شد.", "Your time is used up."), tr("no_credit", "فا", "en"))
        assertEquals("one language only: the app's own text", tr("فا", "en"), tr("signed_out", "فا", "en"))
        assertEquals(tr("فا", "en"), tr("dictation_off", "فا", "en"))
        assertEquals(setOf("no_credit"), store().cameUp().let { RemoteFlags.texts.keys })
        assertTrue(s.acceptSettings(TestRemote.file(doc())))
        assertTrue("a later document without it: the app's own text again", RemoteFlags.texts.isEmpty())
    }

    @Test
    fun `offline the phone keeps the settings it has`() {
        site.settings = swipeOff
        var s = store()
        assertEquals(true, sync(s).fetchSettings())
        assertFalse(RemoteFlags.on(RemoteFlags.SWIPE))
        s.cameUp()
        site.close()
        assertNull("no answer", sync(s).fetchSettings())
        assertNull(sync(s).fetchKill())
        assertEquals(-1, sync(s).syncPacks())
        assertFalse(RemoteFlags.on(RemoteFlags.SWIPE))
        MirzaPacks.resetForTests()
        assertTrue("a process that has not read the disk yet: the default", RemoteFlags.on(RemoteFlags.SWIPE))
        s = store()
        assertTrue("the disk is read without counting a start", s.load())
        assertFalse(RemoteFlags.on(RemoteFlags.SWIPE))
        assertEquals(30, s.settings.number("low_minutes"))
        assertNull(sync(s).fetchSettings())
        assertFalse("still, after a look with no answer", store().cameUp().settings.switch("swipe"))
    }

    @Test
    fun `a signed file over the size limit is no answer`() {
        val s = store()
        site.settings = """{"format":1,"switches":{"swipe":false},"pad":"${"x".repeat(MirzaPackPolicy.MAX_DOC_BYTES)}"}"""
        assertNull(sync(s).fetchSettings())
        assertTrue(s.settings.switch("swipe"))
        site.settings = swipeOff
        assertEquals(true, sync(s).fetchSettings())
        assertFalse(s.settings.switch("swipe"))
    }

    // ---- the crash guard ----

    @Test
    fun `settings that never bring a keyboard up are taken back after two starts`() {
        var s = store()
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"numbers":{"low_minutes":20}}""", serial = 100))))
        s = store().cameUp()
        assertEquals(20, s.settings.number("low_minutes"))
        // A new document, then two starts whose keyboard shows and dies at once.
        assertTrue(s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 200))))
        assertFalse("used at once", RemoteFlags.on(RemoteFlags.SWIPE))
        s = crashed()
        assertFalse("the first start reads it", s.settings.switch("swipe"))
        s = crashed()
        assertFalse("the second start reads it", s.settings.switch("swipe"))
        assertFalse(events.any { it.startsWith(MirzaPackPolicy.SETTINGS_ROLLED_BACK) })
        // The third start: the settings before it, from its first input view on.
        s = store().also { it.boot() }
        assertFalse(s.settings.switch("swipe"))
        s.shown()
        assertTrue(RemoteFlags.on(RemoteFlags.SWIPE))
        assertEquals("the last good number, not the default", 20, s.settings.number("low_minutes"))
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.SETTINGS_ROLLED_BACK) })
        assertEquals(true, s.remote["remote_reverted"])
        assertEquals("the serial stays, so the server sees which document was taken back", 200L, s.remote["remote_serial"])
        // The document that was taken back is not taken again; a later one is.
        assertTrue("an answer that changes nothing", s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 200))))
        assertTrue(s.settings.switch("swipe"))
        s = store().cameUp()
        assertTrue("and it stays back over the next starts", store().cameUp().settings.switch("swipe"))
        assertTrue(s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 300))))
        assertFalse(s.settings.switch("swipe"))
        assertEquals(false, s.remote["remote_reverted"])
    }

    @Test
    fun `settings a keyboard came up with stay over any number of starts`() {
        var s = store().also { it.boot(); it.shown() }
        assertTrue(s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 100))))
        s.settled()
        assertEquals(30, s.settings.number("low_minutes"))
        assertEquals("accepted while the keyboard shows: not confirmed without a start of its own", "0", state().getProperty("trial"))
        s = store().cameUp()
        repeat(5) { s = crashed() }
        assertFalse(s.settings.switch("swipe"))
        assertFalse(events.any { it.startsWith(MirzaPackPolicy.SETTINGS_ROLLED_BACK) })
        // Two documents in a row with no good start between them: the way back is the last confirmed one.
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"numbers":{"low_minutes":40}}""", serial = 200))))
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"numbers":{"low_minutes":50}}""", serial = 300))))
        repeat(3) { s = crashed() }
        assertEquals(30, s.settings.number("low_minutes"))
        assertFalse(s.settings.switch("swipe"))
    }

    @Test
    fun `a start that shows no keyboard is no failed start - the models page, a worker, a bound service`() {
        var s = store()
        assertTrue(s.acceptSettings(TestRemote.file(doc(swipeOff, serial = 100))))
        // The state is read and the packs are started any number of times, with no input view.
        repeat(6) { s = store().also { it.load(); it.boot(); it.inUse(MirzaPackKind.entries.first()); it.activateFirstModel() } }
        assertFalse("still the new settings", s.settings.switch("swipe"))
        assertFalse(events.toString(), events.any { it.startsWith(MirzaPackPolicy.SETTINGS_ROLLED_BACK) })
        // A keyboard that shows more than once in one process is one start.
        s = store().also { it.boot() }
        assertTrue("the first input view of the process", s.shown())
        repeat(5) { assertFalse(s.shown()) }
        assertEquals("1", state().getProperty("trial"))
        // The next start comes up well: the trial ends for good.
        s = store().cameUp()
        repeat(4) { s = crashed() }
        assertFalse(s.settings.switch("swipe"))
        assertFalse(events.any { it.startsWith(MirzaPackPolicy.SETTINGS_ROLLED_BACK) })
    }

    // ---- keys a later version of the app knows ----

    @Test
    fun `a kill for a feature this version does not know is kept for the version that knows it`() {
        var s = store().cameUp()
        site.kill = """{"off":["later_feature","rewrite","Not A Name"]}"""
        assertEquals(true, sync(s).fetchKill())
        assertFalse(s.settings.switch("rewrite"))
        val kept = state().getProperty("kill")
        assertEquals("every good name, known or not", "later_feature,rewrite", kept)
        // The same list again (the phone has its serial) changes nothing and loses nothing.
        assertEquals(true, sync(store()).fetchKill())
        assertEquals(kept, state().getProperty("kill"))
    }

    @Test
    fun `the settings the phone has are read again by another version of the app, not by the same one`() {
        var s = store().cameUp()
        val file = TestRemote.file(doc("""{"format":1,"switches":{"swipe":false},"numbers":{"low_minutes":20}}""", serial = 100))
        assertTrue(s.acceptSettings(file))
        s = store().cameUp()
        // What an older version wrote down: it did not know "swipe" and left it out.
        val old = state().apply { remove("setting.swipe"); setProperty("applied_code", "18") }
        File(root, "state.properties").writer().use { old.store(it, null) }
        s = store().cameUp()
        assertTrue("as the older version left it", s.settings.switch("swipe"))
        // The same serial from the site: this version reads the document again.
        assertTrue(s.acceptSettings(file))
        assertFalse("the key that is new to this version", s.settings.switch("swipe"))
        assertEquals("19", state().getProperty("applied_code"))
        assertEquals("on trial again, as any new settings", "0", state().getProperty("trial"))
        // And once only: the same version takes the same serial as an answer that changes nothing.
        s = store().cameUp()
        assertNull(state().getProperty("trial"))
        assertTrue(s.acceptSettings(file))
        assertNull("not read again", state().getProperty("trial"))
        // A document the crash guard took back is not read again by a new version either.
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"numbers":{"low_minutes":40}}""", serial = 200))))
        repeat(3) { s = crashed() }
        assertEquals(20, s.settings.number("low_minutes"))
        who = MirzaRemoteDoc.Who("test-install", 20, "fa", false)
        s = store().cameUp()
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"numbers":{"low_minutes":40}}""", serial = 200))))
        assertEquals(20, s.settings.number("low_minutes"))
    }

    // ---- the kill list ----

    @Test
    fun `the kill list switches a feature off above the settings and is not taken back by the crash guard`() {
        var s = store()
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"switches":{"rewrite":true}}"""))))
        s = store().cameUp()
        site.kill = """{"off":["rewrite","stickers","no_such_feature"]}"""
        assertTrue("due at the first keyboard open", s.killLookDue())
        assertEquals(true, sync(s).fetchKill())
        assertFalse(RemoteFlags.on(RemoteFlags.REWRITE))
        assertFalse(RemoteFlags.on(RemoteFlags.STICKERS))
        assertTrue(RemoteFlags.on(RemoteFlags.SWIPE))
        // Starts whose keyboard dies at once do not bring the feature back.
        repeat(4) { s = crashed() }
        assertFalse(RemoteFlags.on(RemoteFlags.REWRITE))
        // A later settings document that says "on" does not either.
        assertTrue(s.acceptSettings(TestRemote.file(doc("""{"format":1,"switches":{"rewrite":true}}"""))))
        assertFalse(s.settings.switch("rewrite"))
        // An old or unsigned list changes nothing.
        assertFalse(s.acceptKill("""{"off":[]}"""))
        assertFalse(s.acceptKill(TestRemote.file(TestRemote.header(MirzaRemoteDoc.KILL, """{"off":[]}""", serial = 1))))
        assertFalse("a signed settings file is not a kill list", s.acceptKill(TestRemote.file(doc("""{"off":[]}"""))))
        assertFalse(s.settings.switch("rewrite"))
        // At most hourly.
        assertFalse(s.killLookDue())
        now += 59 * 60 * 1000L
        assertFalse(s.killLookDue())
        now += 60 * 1000L
        assertTrue(s.killLookDue())
        // The list without the feature: it is back on.
        site.kill = """{"off":["stickers"]}"""
        assertEquals(true, sync(s).fetchKill())
        assertTrue(RemoteFlags.on(RemoteFlags.REWRITE))
        assertFalse(store().cameUp().settings.switch("stickers"))
    }

    // ---- the pack manifest ----

    @Test
    fun `an unsigned or older pack manifest is no answer - nothing is downloaded or taken back on its word`() {
        val half = MirzaPackKind.HALF_SPACE
        var s = store()
        site.publish(half, 2, "زززها\tززز‌ها\n".toByteArray())
        assertEquals(1, sync(s).syncPacks())
        s = store()
        assertTrue(s.boot().active.containsKey(half))
        // The unsigned manifest of the versions before, listing nothing: it would take the pack back.
        site.manifestFile = """{"format":1,"packs":[]}"""
        assertEquals(-1, sync(s).syncPacks())
        // Signed by another key, and an older serial than the phone has seen.
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private
        site.manifestFile = TestRemote.file(TestRemote.header(MirzaRemoteDoc.PACKS, """{"format":1,"packs":[]}"""), by = other)
        assertEquals(-1, sync(s).syncPacks())
        site.manifestFile = TestRemote.file(TestRemote.header(MirzaRemoteDoc.PACKS, """{"format":1,"packs":[]}""", serial = 1))
        assertEquals(-1, sync(s).syncPacks())
        assertTrue(store().boot().active.containsKey(half))
        assertTrue(events.toString(), events.count { it.startsWith(MirzaPackPolicy.REMOTE_REJECTED) } >= 3)
        // The signed one that lists nothing does take it back.
        site.manifestFile = TestRemote.file(TestRemote.header(MirzaRemoteDoc.PACKS, """{"format":1,"packs":[]}"""))
        assertEquals(0, sync(s).syncPacks())
        assertFalse(store().boot().active.containsKey(half))
    }
}

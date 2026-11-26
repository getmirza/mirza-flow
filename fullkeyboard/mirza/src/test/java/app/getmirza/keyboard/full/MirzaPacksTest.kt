package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Content packs and remote settings (spec ر۱, ر۲; work packages U2, U3) with the real store on disk, the real
 * download against a local copy of the site, and the real table loaders reading what the store hands them.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaPacksTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var site: PackTestServer
    private val events = mutableListOf<String>()
    private var needsApp = 0
    private lateinit var root: File

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "packs-test").apply { deleteRecursively() }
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

    private fun store(running: Int = 19) = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report)

    private fun sync(store: MirzaPackStore, running: Int = 19) =
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), store, OkHttpClient(), running, MirzaPacks::report) { needsApp++ }

    private val halfSpacePack = "زززها\tززز‌ها\n".toByteArray()

    @Test
    fun `a good pack waits for the next keyboard open, then the real half-space loader reads it`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        assertEquals(1, sync(s).syncPacks())
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.READY) && "kind=half_space" in it && "version=2" in it })
        assertNull("not used before the next open", s.read(MirzaPackKind.HALF_SPACE))
        assertEquals(listOf(MirzaPackKind.HALF_SPACE), s.switchPending())
        assertArrayEquals(halfSpacePack, s.read(MirzaPackKind.HALF_SPACE))

        MirzaPacks.useForTests(context, s)
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaHalfSpace.install(context)
        val rewriter = waitFor { AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter }
        val list = mutableListOf<CharSequence>("زززها")
        rewriter.rewrite("زززها", list, 0, true)
        assertEquals("the pack's pair, not the built-in table", "ززز‌ها", list[1].toString())
        // The same version is not downloaded again.
        assertEquals(0, sync(s).syncPacks())
        assertEquals(1, site.packRequests)
    }

    @Test
    fun `the dictionary pack reaches the real typo fixer`() {
        val s = store()
        site.publish(MirzaPackKind.DICTIONARY, 2, "زژزژ\t200\n".toByteArray())
        sync(s).syncPacks()
        s.switchPending()
        MirzaPacks.useForTests(context, s)
        val before = MirzaTypoFix.fixer
        MirzaTypoFix.install(context)
        val fixer = waitFor { MirzaTypoFix.fixer?.takeIf { it !== before } }
        assertTrue(fixer.known("زژزژ"))
        assertFalse("only the pack's words", fixer.known("سلام"))
    }

    @Test
    fun `a corrupt pack is rejected and the built-in copy stays`() {
        val s = store()
        // The right size and SHA-256 of bytes that are no table: what a wrong file on the site looks like.
        site.publish(MirzaPackKind.HALF_SPACE, 2, byteArrayOf(0xC3.toByte(), 0x28, 0x0A, 0xFF.toByte()))
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.FAILED) && "reason=corrupt" in it })
        assertTrue(s.switchPending().isEmpty())
        MirzaPacks.useForTests(context, s)
        assertArrayEquals(builtin(MirzaPackKind.HALF_SPACE), MirzaPacks.open(context, MirzaPackKind.HALF_SPACE).readBytes())
        sync(s).syncPacks()
        assertEquals("a refused pack is not downloaded again", 1, site.packRequests)
    }

    @Test
    fun `a pack with the wrong sha256 is rejected and never downloaded again`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack, sha256 = "b".repeat(64))
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.FAILED) && "reason=sha_mismatch" in it })
        assertTrue(s.switchPending().isEmpty())
        assertNull(s.read(MirzaPackKind.HALF_SPACE))
        sync(s).syncPacks()
        assertEquals(1, site.packRequests)
        // A longer answer than the manifest says is cut and refused too.
        site.publish(MirzaPackKind.HALF_SPACE, 3, halfSpacePack, size = 5)
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.FAILED) && "reason=size_mismatch" in it })
    }

    @Test
    fun `a crash after the switch rolls back to the previous pack at the next start`() {
        var s = store()
        val v2 = "زززها\tززز‌ها\n".toByteArray()
        val v3 = "زززها\tززز‌های\n".toByteArray()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks()
        s.switchPending()
        s.confirm() // version 2 came up and the keyboard closed normally: it is the good one
        site.publish(MirzaPackKind.HALF_SPACE, 3, v3)
        sync(s).syncPacks()
        assertEquals(listOf(MirzaPackKind.HALF_SPACE), s.switchPending())
        assertArrayEquals(v3, s.read(MirzaPackKind.HALF_SPACE))
        // The process dies before the keyboard closed with version 3 (no confirm): a new process, a new store.
        s = store()
        assertArrayEquals("back to the previous pack", v2, s.read(MirzaPackKind.HALF_SPACE))
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.ROLLED_BACK) && "version=3" in it && "reason=crash" in it })
        assertEquals("version 3 is not tried again", 0, sync(s).syncPacks())
        // A rollback is final across starts, and the good pack stays.
        s = store()
        assertArrayEquals(v2, s.read(MirzaPackKind.HALF_SPACE))
    }

    @Test
    fun `a crash with the first pack goes back to the built-in copy`() {
        var s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks()
        s.switchPending()
        s = store()
        assertNull(s.read(MirzaPackKind.HALF_SPACE))
        MirzaPacks.useForTests(context, s)
        assertArrayEquals(builtin(MirzaPackKind.HALF_SPACE), MirzaPacks.open(context, MirzaPackKind.HALF_SPACE).readBytes())
    }

    @Test
    fun `a pack that needs a newer app is skipped and the app update is asked to look`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack, minVersionCode = 20)
        assertEquals(0, sync(s, running = 19).syncPacks())
        assertEquals(0, site.packRequests)
        assertEquals(1, needsApp)
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.SKIPPED) && "reason=needs_app" in it })
        assertTrue(s.switchPending().isEmpty())
        // The newer app takes it.
        assertEquals(1, sync(s, running = 20).syncPacks())
    }

    @Test
    fun `offline the built-in copy is used`() {
        val s = store()
        site.close()
        assertEquals(-1, sync(s).syncPacks())
        MirzaPacks.useForTests(context, s)
        for (k in listOf(MirzaPackKind.DICTIONARY, MirzaPackKind.HALF_SPACE, MirzaPackKind.NEXT_WORDS)) {
            assertArrayEquals(k.id, builtin(k), MirzaPacks.open(context, k).readBytes())
        }
    }

    @Test
    fun `a pack file damaged on the phone is not used`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks()
        s.switchPending()
        s.confirm()
        root.walk().filter { it.name.endsWith(".pack") }.forEach { it.writeText("x\ty\n") }
        assertNull(store().read(MirzaPackKind.HALF_SPACE))
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.ROLLED_BACK) && "reason=damaged" in it })
    }

    @Test
    fun `bad remote settings keep the last good ones, and before any good ones the defaults`() {
        val file = File(root, "settings.json")
        var r = MirzaRemoteSettings(file, MirzaPacks::report).also { it.load() }
        assertEquals(MirzaPackPolicy.Settings.DEFAULTS, r.current)
        assertFalse("a bad first document", r.accept("""{"format":1,"switches":{"packs":"off"}}"""))
        assertTrue(r.current.switch("packs"))
        assertTrue(r.accept("""{"format":1,"switches":{"packs":false},"numbers":{"check_hours":12}}"""))
        assertFalse(r.current.switch("packs"))
        assertFalse("not JSON", r.accept("<html>"))
        assertFalse("out of range", r.accept("""{"format":1,"numbers":{"check_hours":100000}}"""))
        assertFalse("no answer", r.accept(null))
        assertEquals(12, r.current.number("check_hours"))
        assertTrue(events.toString(), events.count { it.startsWith(MirzaPackPolicy.SETTINGS_REJECTED) } >= 3)
        // The last good document outlives the process.
        r = MirzaRemoteSettings(file, MirzaPacks::report).also { it.load() }
        assertFalse(r.current.switch("packs"))
        assertEquals(12, r.current.number("check_hours"))
        // A cache file damaged on the phone: the defaults.
        file.writeText("{")
        r = MirzaRemoteSettings(file, MirzaPacks::report).also { it.load() }
        assertEquals(MirzaPackPolicy.Settings.DEFAULTS, r.current)
    }

    @Test
    fun `settings from the site are read with the same safety rules`() {
        site.settings = """{"format":1,"switches":{"update_check":false}}"""
        val s = store()
        val r = MirzaRemoteSettings(File(root, "settings.json"), MirzaPacks::report)
        assertTrue(r.accept(sync(s).fetchSettings()))
        assertFalse(r.current.switch("update_check"))
        site.settingsStatus = 302
        assertNull("a redirect is no answer", sync(s).fetchSettings())
        site.settingsStatus = 200
        site.settings = "x".repeat(MirzaPackPolicy.MAX_DOC_BYTES + 1)
        assertNull("too long", sync(s).fetchSettings())
    }

    @Test
    fun `the packs switch off uses the built-in copies and downloads nothing`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks()
        s.switchPending()
        MirzaPacks.useForTests(context, s)
        assertArrayEquals(halfSpacePack, MirzaPacks.open(context, MirzaPackKind.HALF_SPACE).readBytes())
        assertTrue(MirzaPacks.remote.accept("""{"format":1,"switches":{"packs":false}}"""))
        assertArrayEquals(builtin(MirzaPackKind.HALF_SPACE), MirzaPacks.open(context, MirzaPackKind.HALF_SPACE).readBytes())
        site.publish(MirzaPackKind.HALF_SPACE, 3, "a\tb\n".toByteArray())
        assertEquals(0, MirzaPacks.syncPacks(sync(s)))
        assertEquals(1, site.packRequests)
    }

    @Test
    fun `the server's update_check off stops the background update look, the default keeps it`() {
        UpdateTestServer().use { updates ->
            updates.publish(18)
            MirzaUpdater.clearForTests(context)
            val u = MirzaUpdater(
                context = context,
                config = MirzaUpdateConfig.build(debug = true, channel = "stable", store = "", inAppUpdate = true, testUrl = updates.listUrl),
                running = 17, runningName = "1.0.17", http = OkHttpClient(), io = java.util.concurrent.Executor { it.run() },
                main = { _, block -> block() }, scheduleDownload = { _, _ -> },
                device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
                installer = { _, _, _, _ -> null },
            )
            MirzaPacks.useForTests(context, store())
            assertTrue(MirzaPacks.remote.accept("""{"format":1,"switches":{"update_check":false}}"""))
            u.maybeCheck()
            assertEquals(0, updates.listRequests)
            assertTrue(MirzaPacks.remote.accept("""{"format":1}"""))
            u.maybeCheck()
            assertEquals(1, updates.listRequests)
            MirzaUpdater.clearForTests(context)
        }
    }

    private fun builtin(k: MirzaPackKind) = context.assets.open(k.asset).use { it.readBytes() }

    private fun <T : Any> waitFor(get: () -> T?): T {
        val until = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < until) { get()?.let { return it }; Thread.sleep(20) }
        return get() ?: throw AssertionError("timed out")
    }
}

/** A small web server on 127.0.0.1 that plays getmirza.ir's packs folder and settings file. */
class PackTestServer : Closeable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = java.util.concurrent.Executors.newCachedThreadPool()
    }
    private val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val entries = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile var settings = """{"format":1}"""
    @Volatile var settingsStatus = 200
    @Volatile var packRequests = 0
    val base get() = "http://127.0.0.1:${server.address.port}/"

    init {
        server.createContext("/packs/") { ex ->
            val name = ex.requestURI.path.removePrefix("/packs/")
            val body = if (name == "manifest.json") """{"format":1,"packs":[${entries.values.joinToString(",")}]}""".toByteArray()
            else files[name]?.also { packRequests++ }
            if (body == null) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/settings.json") { ex ->
            val body = settings.toByteArray()
            if (settingsStatus == 302) ex.responseHeaders.add("Location", "/elsewhere.json")
            ex.sendResponseHeaders(settingsStatus, if (settingsStatus == 302) -1 else body.size.toLong())
            if (settingsStatus != 302) ex.responseBody.use { it.write(body) } else ex.close()
        }
        server.start()
    }

    fun publish(kind: MirzaPackKind, version: Int, bytes: ByteArray, sha256: String? = null, size: Long? = null, minVersionCode: Int = 0) {
        val name = "${kind.id}-$version.tsv"
        files[name] = bytes
        val sha = sha256 ?: MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        entries[kind.id] = """{"name":"${kind.id}","version":$version,"url":"${base}packs/$name","size_bytes":${size ?: bytes.size},"sha256":"$sha","min_version_code":$minVersionCode}"""
    }

    override fun close() = server.stop(0)
}

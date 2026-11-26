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

    /** How the last process ended, as Android 11+ tells the next one (ApplicationExitInfo). */
    private var exit = MirzaPackStore.Exit.UNKNOWN

    private fun store(running: Int = 19) = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report) { exit }

    private fun sync(store: MirzaPackStore, running: Int = 19) =
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), store, OkHttpClient(), running, MirzaPacks::report, onNeedsApp = { needsApp++ })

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
        // (A half-space pack may only add half-spaces: version 3 adds a pair.)
        val v3 = "زززها\tززز‌ها\nمیروم\tمی‌روم\n".toByteArray()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks()
        s.switchPending()
        s.confirm() // version 2 came up and the keyboard closed normally: it is the good one
        site.publish(MirzaPackKind.HALF_SPACE, 3, v3)
        sync(s).syncPacks()
        assertEquals(listOf(MirzaPackKind.HALF_SPACE), s.switchPending())
        assertArrayEquals(v3, s.read(MirzaPackKind.HALF_SPACE))
        // The process crashes before the keyboard closed with version 3 (no confirm): a new process, a new store.
        exit = MirzaPackStore.Exit.CRASH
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
        exit = MirzaPackStore.Exit.CRASH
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
        assertEquals(true, sync(s).fetchSettings(r::accept))
        assertFalse(r.current.switch("update_check"))
        site.settingsStatus = 302
        assertNull("a redirect is no answer", sync(s).fetchSettings(r::accept))
        // Review 1, finding 7: the redirect's target is never asked.
        assertEquals(0, site.elsewhereRequests)
        site.settingsStatus = 200
        site.settings = "x".repeat(MirzaPackPolicy.MAX_DOC_BYTES + 1)
        assertNull("too long", sync(s).fetchSettings(r::accept))
        site.chunked = true
        assertNull("too long, with no length given", sync(s).fetchSettings(r::accept))
        assertFalse(r.current.switch("update_check"))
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
            var now = System.currentTimeMillis()
            MirzaUpdater.clearForTests(context)
            val u = MirzaUpdater(
                context = context,
                config = MirzaUpdateConfig.build(debug = true, channel = "stable", store = "", inAppUpdate = true, testUrl = updates.listUrl),
                running = 17, runningName = "1.0.17", http = OkHttpClient(), io = java.util.concurrent.Executor { it.run() },
                main = { _, block -> block() }, scheduleDownload = { _, _ -> },
                device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
                installer = { _, _, _, _ -> null }, clock = { now },
            )
            MirzaPacks.useForTests(context, store())
            assertTrue(MirzaPacks.remote.accept("""{"format":1,"switches":{"update_check":false}}"""))
            now = System.currentTimeMillis()
            u.maybeCheck()
            // Review 1, finding 5: only the look for a forced update runs; the normal version 18 is not taken in.
            assertEquals(1, updates.listRequests)
            assertNull(u.offer)
            assertTrue(MirzaPacks.remote.accept("""{"format":1}"""))
            now += MirzaUpdatePolicy.CHECK_EVERY_MS
            u.maybeCheck()
            assertEquals(2, updates.listRequests)
            assertEquals(18, u.offer?.versionCode)
            MirzaUpdater.clearForTests(context)
        }
    }

    // ---- Review 1 (PR #79) ----

    @Test
    fun `the shipped tables fit their kinds' pack limits`() {
        for (k in MirzaPackKind.entries.filter { it.readable }) assertTrue(k.id, MirzaPacks.valid(k, builtin(k)))
    }

    @Test
    fun `finding 1 - a half-space pack that rewrites a word into another one is refused`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, "سلام\tخداحافظ\n".toByteArray())
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.FAILED) && "reason=corrupt" in it })
        assertTrue(s.switchPending().isEmpty())
    }

    @Test
    fun `finding 1 - kinds with no reader download nothing`() {
        val s = store()
        site.publish(MirzaPackKind.EMOJI, 2, "😀\tsmile\n".toByteArray())
        site.publish(MirzaPackKind.THEMES, 1, "x".toByteArray())
        assertEquals(0, sync(s).syncPacks())
        assertEquals(0, site.packRequests)
    }

    @Test
    fun `finding 2 - a quick close while the tables load confirms nothing, a close after they loaded does`() {
        val s = store()
        val loads = mutableListOf<Int>()
        MirzaPacks.useForTests(context, s, mapOf(MirzaPackKind.HALF_SPACE to { _ -> loads += MirzaPacks.beginLoad(MirzaPackKind.HALF_SPACE) }))
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks()
        MirzaPacks.onKeyboardOpen()
        MirzaPacks.onKeyboardClose()
        MirzaPacks.drainForTests()
        assertEquals(1, loads.size)
        assertTrue("closed before the table loaded: not confirmed", s.hasTrial())
        assertTrue(MirzaPacks.publish(MirzaPackKind.HALF_SPACE, loads[0]) {})
        MirzaPacks.drainForTests()
        assertTrue("loaded, but no session closed after that", s.hasTrial())
        MirzaPacks.onKeyboardOpen()
        MirzaPacks.onKeyboardClose()
        MirzaPacks.drainForTests()
        assertFalse(s.hasTrial())
    }

    @Test
    fun `finding 2 - a table that fails to load confirms nothing`() {
        val s = store()
        val loads = mutableListOf<Int>()
        MirzaPacks.useForTests(context, s, mapOf(MirzaPackKind.HALF_SPACE to { _ -> loads += MirzaPacks.beginLoad(MirzaPackKind.HALF_SPACE) }))
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks()
        MirzaPacks.onKeyboardOpen()
        MirzaPacks.drainForTests()
        assertFalse(MirzaPacks.publish(MirzaPackKind.HALF_SPACE, loads[0], ok = false) {})
        MirzaPacks.onKeyboardClose()
        MirzaPacks.drainForTests()
        assertTrue(s.hasTrial())
    }

    @Test
    fun `finding 2 - a normal kill keeps a healthy pack for a few starts, a crash rolls it back at once`() {
        var s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks()
        s.switchPending()
        // Force stop or low memory, twice: the pack is tried again.
        exit = MirzaPackStore.Exit.OTHER
        repeat(MirzaPackPolicy.MAX_TRIAL_STARTS - 1) {
            s = store()
            assertArrayEquals("start ${it + 1}", halfSpacePack, s.read(MirzaPackKind.HALF_SPACE))
        }
        // A healthy session confirms it: later kills no longer count.
        s.confirm()
        repeat(MirzaPackPolicy.MAX_TRIAL_STARTS + 1) { s = store(); assertArrayEquals(halfSpacePack, s.read(MirzaPackKind.HALF_SPACE)) }
        assertFalse(events.toString(), events.any { it.startsWith(MirzaPackPolicy.ROLLED_BACK) })
        // Unknown ends with no healthy session: refused after MAX_TRIAL_STARTS starts.
        site.publish(MirzaPackKind.HALF_SPACE, 3, "زززها\tززز‌ها\nمیروم\tمی‌روم\n".toByteArray())
        sync(s).syncPacks()
        s.switchPending()
        exit = MirzaPackStore.Exit.UNKNOWN
        repeat(MirzaPackPolicy.MAX_TRIAL_STARTS) { s = store(); s.read(MirzaPackKind.HALF_SPACE) }
        assertArrayEquals("back to the confirmed version 2", halfSpacePack, s.read(MirzaPackKind.HALF_SPACE))
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.ROLLED_BACK) && "version=3" in it && "reason=unconfirmed" in it })
    }

    @Test
    fun `finding 2 - the rollback target is the last confirmed pack, not one never confirmed`() {
        var s = store()
        val v2 = halfSpacePack
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks(); s.switchPending(); s.confirm()
        site.publish(MirzaPackKind.HALF_SPACE, 3, "زززها\tززز‌ها\nمیروم\tمی‌روم\n".toByteArray())
        sync(s).syncPacks(); s.switchPending() // version 3: never confirmed
        site.publish(MirzaPackKind.HALF_SPACE, 4, "زززها\tززز‌ها\nکتابها\tکتاب‌ها\n".toByteArray())
        sync(s).syncPacks(); s.switchPending()
        val old = s.generation - 1
        s.confirm(old)
        assertTrue("an earlier switch's session confirms no later one", s.hasTrial())
        exit = MirzaPackStore.Exit.CRASH
        s = store()
        assertArrayEquals(v2, s.read(MirzaPackKind.HALF_SPACE))
        assertEquals("only the pack in use and nothing else on disk", 1, File(root, "half_space").listFiles()!!.size)
    }

    @Test
    fun `finding 3 - files a killed process left behind are removed at the next start, the ones in use stay`() {
        var s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks(); s.switchPending(); s.confirm()
        val dir = File(root, "half_space")
        val kept = dir.listFiles()!!.toSet()
        File(dir, "9-${"c".repeat(64)}.pack").writeText("left")
        File(dir, "3-x.pack.tmp").writeText("half")
        File(root, "emoji").apply { mkdirs() }.resolve("2-x.pack").writeText("old kind")
        File(root, "state.tmp").writeText("half")
        s = store()
        assertArrayEquals(halfSpacePack, s.read(MirzaPackKind.HALF_SPACE))
        assertEquals(kept, dir.listFiles()!!.toSet())
        assertFalse(File(root, "emoji/2-x.pack").exists())
        assertFalse(File(root, "state.tmp").exists())
    }

    @Test
    fun `finding 4 - a load of a pack switched off meanwhile never lands after the built-in table`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync(s).syncPacks(); s.switchPending()
        MirzaPacks.useForTests(context, s)
        // A slow load of the pack is under way...
        val slow = MirzaPacks.beginLoad(MirzaPackKind.HALF_SPACE)
        val slowTable = MirzaHalfSpace.parse(String(MirzaPacks.open(context, MirzaPackKind.HALF_SPACE).readBytes()))
        // ...when the server's kill switch arrives: the built-in table is read again (the real loader).
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        assertTrue(MirzaPacks.applySettings(context, """{"format":1,"switches":{"packs":false}}"""))
        val rewriter = waitFor { AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter }
        var landed = false
        assertFalse("the stale load is dropped", MirzaPacks.publish(MirzaPackKind.HALF_SPACE, slow) { landed = true })
        assertFalse(landed)
        assertTrue(slowTable.containsKey("زززها"))
        val list = mutableListOf<CharSequence>("زززها")
        rewriter.rewrite("زززها", list, 0, true)
        assertFalse("the pack's pair is gone", list.any { it.toString() == "ززز‌ها" })
    }

    @Test
    fun `finding 4 - a pack the site takes back is dropped, the confirmed one before it comes back`() {
        var s = store()
        val revoked = mutableListOf<MirzaPackKind>()
        fun sync2() = MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report, {}) { revoked += it }
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync2().syncPacks(); s.switchPending(); s.confirm()
        val v3 = "زززها\tززز‌ها\nمیروم\tمی‌روم\n".toByteArray()
        site.publish(MirzaPackKind.HALF_SPACE, 3, v3)
        sync2().syncPacks(); s.switchPending(); s.confirm()
        // A broken manifest takes nothing back.
        site.manifest = """{"format":1,"packs":"x"}"""
        sync2().syncPacks()
        assertArrayEquals(v3, s.read(MirzaPackKind.HALF_SPACE))
        // The owner restores the manifest that lists version 2.
        site.manifest = null
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack)
        sync2().syncPacks()
        assertEquals(listOf(MirzaPackKind.HALF_SPACE), revoked)
        assertArrayEquals(halfSpacePack, s.read(MirzaPackKind.HALF_SPACE))
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.ROLLED_BACK) && "version=3" in it && "reason=revoked" in it })
        // The manifest lists none: the built-in copy.
        site.unpublish(MirzaPackKind.HALF_SPACE)
        sync2().syncPacks()
        assertNull(s.read(MirzaPackKind.HALF_SPACE))
        // Taken back for good, also after a new start.
        s = store()
        assertNull(s.read(MirzaPackKind.HALF_SPACE))
    }

    @Test
    fun `finding 6 - settings with a container of the wrong type are refused, the next document is read`() {
        val r = MirzaRemoteSettings(File(root, "settings.json"), MirzaPacks::report)
        assertTrue(r.accept("""{"format":1,"switches":{"packs":false}}"""))
        assertFalse("switches as a list", r.accept("""{"format":1,"switches":[true]}"""))
        assertFalse("numbers as text", r.accept("""{"format":1,"numbers":"6"}"""))
        assertFalse("switches null", r.accept("""{"format":1,"switches":null}"""))
        assertFalse(r.current.switch("packs"))
        // A bad beta document does not hide a good public one.
        site.betaSettings = """{"format":1,"switches":[]}"""
        site.settings = """{"format":1,"numbers":{"check_hours":24}}"""
        val s = store()
        val beta = MirzaPackSync(site.betaConfig, s, OkHttpClient(), 19, MirzaPacks::report, onNeedsApp = {})
        assertEquals(true, beta.fetchSettings(r::accept))
        assertEquals(24, r.current.number("check_hours"))
    }

    @Test
    fun `finding 7 - a pack answer longer than listed and sent with no length is cut and refused`() {
        val s = store()
        site.chunked = true
        site.publish(MirzaPackKind.HALF_SPACE, 2, halfSpacePack + "میروم\tمی‌روم\n".repeat(5_000).toByteArray(), size = halfSpacePack.size.toLong())
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), events.any { it.startsWith(MirzaPackPolicy.FAILED) && "reason=size_mismatch" in it })
    }

    @Test
    fun `finding 5 - a pause still finds a forced update once a day, and ends by itself after 7 days`() {
        UpdateTestServer().use { updates ->
            var now = 100L * 24 * 60 * 60 * 1000
            MirzaUpdater.clearForTests(context)
            val u = MirzaUpdater(
                context = context,
                config = MirzaUpdateConfig.build(debug = true, channel = "stable", store = "", inAppUpdate = true, testUrl = updates.listUrl),
                running = 17, runningName = "1.0.17", http = OkHttpClient(), io = java.util.concurrent.Executor { it.run() },
                main = { _, block -> block() }, scheduleDownload = { _, _ -> },
                device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
                installer = { _, _, _, _ -> null }, clock = { now },
            )
            MirzaPacks.useForTests(context, store())
            val settingsFile = File(context.filesDir, "packs-test/settings.json")
            assertTrue(MirzaPacks.remote.accept("""{"format":1,"switches":{"update_check":false}}"""))
            settingsFile.setLastModified(now)
            MirzaPacks.remote.load()
            // Paused: a normal update is not taken in.
            updates.publish(18)
            u.maybeCheck()
            assertEquals(1, updates.listRequests)
            assertNull(u.offer)
            // A forced one is, at the next daily look (not earlier).
            updates.publish(19, forced = true)
            now += 5 * 60 * 60 * 1000
            u.maybeCheck()
            assertEquals(1, updates.listRequests)
            now += MirzaPackPolicy.FORCED_LOOK_MS
            u.maybeCheck()
            assertEquals(2, updates.listRequests)
            assertEquals(19, u.offer?.versionCode)
            // Seven days on, the cached pause is over: the normal look is back.
            now += MirzaPackPolicy.PAUSE_MAX_MS
            assertFalse(MirzaPacks.remote.updateLookPaused(now))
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
    /** The beta settings file (`beta-settings.json`, read before the public one in [betaConfig]). */
    @Volatile var betaSettings = """{"format":1}"""
    @Volatile var packRequests = 0
    /** Requests to where the redirect points: a client that follows no redirect never comes. */
    @Volatile var elsewhereRequests = 0
    /** Answers with no length (chunked), so only the client's own cap stops a long one. */
    @Volatile var chunked = false
    /** The manifest as the site serves it, instead of the published entries. */
    @Volatile var manifest: String? = null
    val base get() = "http://127.0.0.1:${server.address.port}/"

    /** A beta build's order: the beta settings first, then the public ones. */
    val betaConfig get() = MirzaPackConfig(listOf("${base}packs/manifest.json" to MirzaUpdateFeed.TEST), listOf("${base}beta-settings.json", "${base}settings.json"), base.trimEnd('/'))

    private fun send(ex: com.sun.net.httpserver.HttpExchange, status: Int, body: ByteArray) {
        ex.sendResponseHeaders(status, if (chunked) 0 else body.size.toLong())
        ex.responseBody.use { it.write(body) }
    }

    init {
        server.createContext("/packs/") { ex ->
            val name = ex.requestURI.path.removePrefix("/packs/")
            val body = if (name == "manifest.json") (manifest ?: """{"format":1,"packs":[${entries.values.joinToString(",")}]}""").toByteArray()
            else files[name]?.also { packRequests++ }
            if (body == null) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
            send(ex, 200, body)
        }
        server.createContext("/settings.json") { ex ->
            if (settingsStatus == 302) {
                ex.responseHeaders.add("Location", "/elsewhere.json")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            } else send(ex, settingsStatus, settings.toByteArray())
        }
        server.createContext("/beta-settings.json") { ex -> send(ex, 200, betaSettings.toByteArray()) }
        server.createContext("/elsewhere.json") { ex ->
            elsewhereRequests++
            send(ex, 200, """{"format":1,"switches":{"packs":false}}""".toByteArray())
        }
        server.start()
    }

    fun unpublish(kind: MirzaPackKind) { entries.remove(kind.id) }

    /** The manifest entry of [kind] as published. */
    fun entry(kind: MirzaPackKind): String = entries.getValue(kind.id)

    fun publish(kind: MirzaPackKind, version: Int, bytes: ByteArray, sha256: String? = null, size: Long? = null, minVersionCode: Int = 0) {
        val name = "${kind.id}-$version.tsv"
        files[name] = bytes
        val sha = sha256 ?: MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        entries[kind.id] = """{"name":"${kind.id}","version":$version,"url":"${base}packs/$name","size_bytes":${size ?: bytes.size},"sha256":"$sha","min_version_code":$minVersionCode}"""
    }

    override fun close() = server.stop(0)
}

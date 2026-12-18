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
 * A new [store] is a new start of the app: packs are used only from the app's next start (PR #79, 26 Nov redesign).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaPacksTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var site: PackTestServer
    private val events = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var needsApp = 0
    private lateinit var root: File
    private var now = 100L * 24 * 60 * 60 * 1000
    private val half = MirzaPackKind.HALF_SPACE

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

    /** A new start of the app. */
    private fun store(validate: (MirzaPackKind, ByteArray) -> Boolean = MirzaPacks::valid) = MirzaPackStore(root, validate, MirzaPacks::report, { now }, keys = TestRemote.KEYS, who = { TestRemote.WHO })

    /** A new start, wired as in the app: a pack switched off or taken back is replaced in the running tables. */
    private fun liveStore() = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report, { now }, MirzaPacks::switchedOff, TestRemote.KEYS, { TestRemote.WHO })

    private fun sync(store: MirzaPackStore, running: Int = 19) =
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), store, OkHttpClient(), running, MirzaPacks::report, onNeedsApp = { needsApp++ })

    /** The pack this start reads for [k]: its bytes, or null for the built-in copy. */
    private fun MirzaPackStore.pack(k: MirzaPackKind = half): ByteArray? = boot().active[k]?.let { read(k, it) }

    /** This start came up: the table of [k] loaded and an input view was shown. */
    private fun MirzaPackStore.healthy(k: MirzaPackKind = half) = apply { boot().active[k]?.let { loaded(k, it) }; shown() }

    /** What the table reader of [k] gets (the app's real way to its text). */
    private fun text(s: MirzaPackStore, k: MirzaPackKind = half): String {
        MirzaPacks.useForTests(context, s)
        var got = ""
        MirzaPacks.load(context, k) { got = it }
        return got
    }

    private fun has(name: String, vararg parts: String) = events.any { e -> e.startsWith(name) && parts.all { it in e } }

    private val v2 = "زززها\tززز‌ها\n".toByteArray()
    // (A half-space pack may only add half-spaces: each version adds a pair.)
    private val v3 = "زززها\tززز‌ها\nمیروم\tمی‌روم\n".toByteArray()
    private val v4 = "زززها\tززز‌ها\nکتابها\tکتاب‌ها\n".toByteArray()

    /** Publishes [bytes] as [version], downloads it in this start and returns the next start. */
    private fun MirzaPackStore.take(version: Int, bytes: ByteArray): MirzaPackStore {
        site.publish(half, version, bytes)
        assertEquals(1, sync(this).syncPacks())
        return store()
    }

    @Test
    fun `a good pack waits for the app's next start, then the real half-space loader reads it`() {
        var s = store()
        assertNull(s.pack())
        site.publish(half, 2, v2)
        assertEquals(1, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.READY, "kind=half_space", "version=2"))
        assertNull("not used in the start that downloaded it", s.pack())
        assertEquals(builtin(half), text(s))

        s = store()
        assertArrayEquals(v2, s.pack())
        assertTrue(events.toString(), has(MirzaPackPolicy.SWITCHED, "version=2"))
        MirzaPacks.useForTests(context, s)
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaHalfSpace.install(context)
        val rewriter = waitFor { AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter }
        val list = mutableListOf<CharSequence>("زززها")
        rewriter.rewrite("زززها", list, 0, true)
        assertEquals("the pack's pair, not the built-in table", "ززز‌ها", list[1].toString())
        // The real loader said its table loaded; the keyboard's open hook does the rest.
        assertEquals(setOf(half), s.boot().trial)
        MirzaPacks.onKeyboardOpen()
        s.have(half) // waits for the packs thread
        assertTrue("confirmed", store().boot().trial.isEmpty())
        // The same version is not downloaded again.
        assertEquals(0, sync(s).syncPacks())
        assertEquals(1, site.packRequests)
    }

    @Test
    fun `the dictionary pack reaches the real typo fixer`() {
        var s = store()
        site.publish(MirzaPackKind.DICTIONARY, 2, "زژزژ\t200\n".toByteArray())
        sync(s).syncPacks()
        s = store()
        MirzaPacks.useForTests(context, s)
        val before = MirzaTypoFix.fixer
        MirzaTypoFix.install(context)
        val fixer = waitFor { MirzaTypoFix.fixer?.takeIf { it !== before } }
        assertTrue(fixer.known("زژزژ"))
        assertFalse("only the pack's words", fixer.known("سلام"))
    }

    @Test
    fun `the next-word pack reaches the engine's table`() {
        var s = store()
        site.publish(MirzaPackKind.NEXT_WORDS, 2, "زژزژ\tیک دو\n".toByteArray())
        sync(s).syncPacks()
        s = store()
        MirzaPacks.useForTests(context, s)
        com.anysoftkeyboard.dictionaries.SuggestionsProvider.sMirzaPrebuiltNextWords = null
        MirzaNextWords.install(context)
        val table = waitFor { com.anysoftkeyboard.dictionaries.SuggestionsProvider.sMirzaPrebuiltNextWords }
        assertEquals(listOf("یک", "دو"), table.getNextWords("زژزژ", 5, 0).toList())
        assertEquals("only the pack's words", emptyList<String>(), table.getNextWords("سلام", 5, 0).toList())
    }

    @Test
    fun `a corrupt pack is rejected and the built-in copy stays`() {
        val s = store()
        // The right size and SHA-256 of bytes that are no table: what a wrong file on the site looks like.
        site.publish(half, 2, byteArrayOf(0xC3.toByte(), 0x28, 0x0A, 0xFF.toByte()))
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "reason=corrupt"))
        assertNull(store().pack())
        assertEquals(builtin(half), text(store()))
        sync(s).syncPacks()
        assertEquals("a refused pack is not downloaded again", 1, site.packRequests)
    }

    @Test
    fun `a pack with the wrong sha256 is rejected and never downloaded again`() {
        val s = store()
        site.publish(half, 2, v2, sha256 = "b".repeat(64))
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "reason=sha_mismatch"))
        assertNull(store().pack())
        sync(s).syncPacks()
        assertEquals(1, site.packRequests)
        // A longer answer than the manifest says is cut and refused too.
        site.publish(half, 3, v2, size = 5)
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "reason=size_mismatch"))
    }

    @Test
    fun `a new pack whose starts crash twice is dropped at the next start, the confirmed pack comes back`() {
        var s = store().take(2, v2).healthy() // version 2 came up: it is the good one
        s = s.take(3, v3)
        // Two starts read version 3 and end before an input view was shown (a crash while it loads or is first used).
        assertArrayEquals(v3, s.pack())
        s = store()
        assertArrayEquals("one start that did not come up is forgiven", v3, s.pack())
        assertFalse(events.toString(), has(MirzaPackPolicy.ROLLED_BACK))
        s = store()
        assertArrayEquals("back to the confirmed pack", v2, s.pack())
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=3", "reason=unconfirmed"))
        assertEquals("version 3 is not tried again", 0, sync(s).syncPacks())
        // A rollback is final across starts, and the good pack stays.
        assertArrayEquals(v2, store().pack())
        assertEquals("only the good pack's file is left", 1, File(root, "half_space").listFiles()!!.size)
    }

    @Test
    fun `a first pack whose starts crash twice goes back to the built-in copy`() {
        var s = store().take(2, v2)
        assertArrayEquals(v2, s.pack())
        assertArrayEquals(v2, store().pack())
        s = store()
        assertNull(s.pack())
        assertEquals(builtin(half), text(s))
    }

    @Test
    fun `a new pack kept over a restart is confirmed by the next start that comes up`() {
        // PR #79 review 2, finding 2: the first start ends normally before any input view (the phone restarts).
        var s = store().take(2, v2)
        assertEquals(setOf(half), s.boot().trial)
        s = store().healthy()
        // Confirmed: any number of later starts that end early keep it.
        repeat(MirzaPackPolicy.MAX_ATTEMPTS + 2) { s = store(); assertArrayEquals("start $it", v2, s.pack()); assertTrue(s.boot().trial.isEmpty()) }
        assertFalse(events.toString(), has(MirzaPackPolicy.ROLLED_BACK))
    }

    @Test
    fun `a new pack is confirmed only after its table loaded and an input view was shown`() {
        var s = store().take(2, v2)
        val ref = s.boot().active.getValue(half)
        s.shown()
        s = store()
        assertEquals("shown while the table still loaded: not confirmed", setOf(half), s.boot().trial)
        s.loaded(half, ref)
        s = store()
        assertNull("loaded, but no input view: not confirmed, and dropped at the third start", s.pack())
        s = s.take(3, v3)
        s.boot()
        s.loaded(half, ref)
        s.shown()
        s = store()
        assertEquals("another pack's table confirms nothing", setOf(half), s.boot().trial)
        s.healthy()
        assertTrue(store().boot().trial.isEmpty())
        assertArrayEquals(v3, store().pack())
    }

    @Test
    fun `a pack whose table cannot be built is dropped and the built-in copy is read in the same start`() {
        val s = store().take(2, v2)
        MirzaPacks.useForTests(context, s)
        val texts = mutableListOf<String>()
        MirzaPacks.load(context, half) { texts += it; if (texts.size == 1) throw IllegalStateException("the pack's table") }
        assertEquals(listOf(String(v2), builtin(half)), texts)
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=2", "reason=unreadable"))
        assertNull(store().pack())
        assertEquals("not downloaded again", 0, sync(store()).syncPacks())
    }

    @Test
    fun `a pack whose table runs out of memory is dropped like a damaged file - not refused`() {
        // PR #79 review 3: memory at that moment is the phone's state, not the pack's fault (it passed its limits).
        val s = store().take(2, v2)
        MirzaPacks.useForTests(context, s)
        val texts = mutableListOf<String>()
        MirzaPacks.load(context, half) { texts += it; if (texts.size == 1) throw OutOfMemoryError("the pack's table") }
        assertEquals(listOf(String(v2), builtin(half)), texts)
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=2", "reason=memory"))
        assertNull(store().pack())
        assertEquals("downloaded again", 1, sync(store()).syncPacks())
    }

    @Test
    fun `the way back is the last confirmed pack, not one no start confirmed`() {
        var s = store().take(2, v2).healthy()
        s = s.take(3, v3) // version 3: read once, never confirmed
        assertArrayEquals(v3, s.pack())
        s = s.take(4, v4)
        assertArrayEquals(v4, s.pack())
        assertEquals("version 3 is replaced, version 2 is kept as the way back", 2, File(root, "half_space").listFiles()!!.size)
        store().pack()
        s = store()
        assertArrayEquals(v2, s.pack())
        assertEquals("only the pack in use and nothing else on disk", 1, File(root, "half_space").listFiles()!!.size)
    }

    @Test
    fun `a pack that needs a newer app is skipped and the app update is asked to look`() {
        val s = store()
        site.publish(half, 2, v2, minVersionCode = 20)
        assertEquals(0, sync(s, running = 19).syncPacks())
        assertEquals(0, site.packRequests)
        assertEquals(1, needsApp)
        assertTrue(events.toString(), has(MirzaPackPolicy.SKIPPED, "reason=needs_app"))
        assertNull(store().pack())
        // The newer app takes it.
        assertEquals(1, sync(s, running = 20).syncPacks())
    }

    @Test
    fun `offline the built-in copy is used`() {
        val s = store()
        site.close()
        assertEquals(-1, sync(s).syncPacks())
        for (k in listOf(MirzaPackKind.DICTIONARY, MirzaPackKind.HALF_SPACE, MirzaPackKind.NEXT_WORDS)) assertEquals(k.id, builtin(k), text(store(), k))
    }

    @Test
    fun `a pack file damaged on the phone is not used`() {
        store().take(2, v2).healthy()
        root.walk().filter { it.name.endsWith(".pack") }.forEach { it.writeText("x\ty\n") }
        assertEquals(builtin(half), text(store()))
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "reason=damaged"))
        val s = store()
        assertNull(s.pack())
        assertEquals("a damaged file is not the pack's fault: it is downloaded again", 1, sync(s).syncPacks())
    }

    @Test
    fun `bad remote settings keep the last good ones, and before any good ones the defaults`() {
        var s = store()
        assertEquals(MirzaPackPolicy.Settings.DEFAULTS, s.settings)
        assertFalse("a bad first document", s.acceptSettings(signed("""{"format":9,"switches":{"packs":false}}""")))
        assertTrue(s.settings.switch("packs"))
        assertTrue(s.acceptSettings(signed("""{"format":1,"switches":{"packs":false},"numbers":{"check_hours":12}}""")))
        assertFalse(s.settings.switch("packs"))
        assertFalse("not JSON", s.acceptSettings(signed("<html>")))
        assertFalse("numbers of the wrong type", s.acceptSettings(signed("""{"format":1,"numbers":[100000]}""")))
        assertFalse("no answer", s.acceptSettings(signed(null)))
        assertEquals(12, s.settings.number("check_hours"))
        assertTrue(events.toString(), events.count { it.startsWith(MirzaPackPolicy.SETTINGS_REJECTED) } >= 3)
        // The last good document outlives the process.
        s = store().also { it.boot() }
        assertFalse(s.settings.switch("packs"))
        assertEquals(12, s.settings.number("check_hours"))
        // A key the document no longer names is back at its default.
        assertTrue(s.acceptSettings(signed("""{"format":1,"switches":{"packs":false}}""")))
        assertEquals(6, store().also { it.boot() }.settings.number("check_hours"))
        // A value damaged on the phone: the defaults.
        File(root, "state.properties").writeText("setting.packs=perhaps\n")
        assertEquals(MirzaPackPolicy.Settings.DEFAULTS, store().also { it.boot() }.settings)
    }

    @Test
    fun `settings from the site are read with the same safety rules`() {
        site.settings = """{"format":1,"switches":{"update_check":false}}"""
        val s = store()
        assertEquals(true, sync(s).fetchSettings())
        assertFalse(s.settings.switch("update_check"))
        site.settings = """{"format":1}"""
        site.settingsStatus = 302
        assertNull("a redirect is no answer", sync(s).fetchSettings())
        // Review 1, finding 7: the redirect's target is never asked.
        assertEquals(0, site.elsewhereRequests)
        site.settingsStatus = 200
        site.settings = "x".repeat(MirzaPackPolicy.MAX_DOC_BYTES + 1)
        assertNull("too long", sync(s).fetchSettings())
        site.chunked = true
        assertNull("too long, with no length given", sync(s).fetchSettings())
        assertFalse(s.settings.switch("update_check"))
    }

    @Test
    fun `the packs switch off uses the built-in copies from the next start and downloads nothing`() {
        var s = store().take(2, v2).healthy()
        assertTrue(s.acceptSettings(signed("""{"format":1,"switches":{"packs":false}}""")))
        s = store()
        assertNull(s.pack())
        assertEquals(builtin(half), text(s))
        site.publish(half, 3, v3)
        assertEquals(0, sync(s).syncPacks())
        assertEquals(1, site.packRequests)
        // Switched on again: the pack the phone kept is read again, with no download.
        assertTrue(s.acceptSettings(signed("""{"format":1,"switches":{"packs":true}}""")))
        s = store()
        assertArrayEquals(v2, s.pack())
        assertTrue("switched off is no failed start", s.boot().trial.isEmpty())
    }

    private fun updater(config: MirzaUpdateConfig) = MirzaUpdater(
        context = context, config = config, running = 17, runningName = "1.0.17", http = OkHttpClient(),
        io = java.util.concurrent.Executor { it.run() }, main = { _, block -> block() }, scheduleDownload = { _, _ -> },
        device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
        installer = { _, _, _, _ -> null }, clock = { now },
    )

    private fun updater(updates: UpdateTestServer) =
        updater(MirzaUpdateConfig.build(debug = true, channel = "stable", store = "", inAppUpdate = true, testUrl = updates.listUrl))

    @Test
    fun `the server's update_check off leaves only the look for a forced update, the default keeps the normal look`() {
        UpdateTestServer().use { updates ->
            updates.publish(18)
            MirzaUpdater.clearForTests(context)
            val u = updater(updates)
            val s = store()
            MirzaPacks.useForTests(context, s)
            // The settings are not read yet (the app just started): no look, so a pause is never missed.
            u.maybeCheck()
            assertEquals(0, updates.listRequests)
            s.boot()
            assertTrue(s.acceptSettings(signed("""{"format":1,"switches":{"update_check":false}}""")))
            u.maybeCheck()
            // Review 1, finding 5: only the look for a forced update runs; the normal version 18 is not taken in.
            assertEquals(1, updates.listRequests)
            assertNull(u.offer)
            assertTrue(s.acceptSettings(signed("""{"format":1}""")))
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
        for (k in MirzaPackKind.entries.filter { it.readable && it.asset.isNotEmpty() }) assertTrue(k.id, MirzaPacks.valid(k, context.assets.open(k.asset).use { it.readBytes() }))
    }

    @Test
    fun `finding 1 - a half-space pack that rewrites a word into another one is refused`() {
        val s = store()
        site.publish(half, 2, "سلام\tخداحافظ\n".toByteArray())
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "reason=corrupt"))
        assertNull(store().pack())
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
    fun `finding 3 - files a killed process left behind are removed at the next start, the ones in use stay`() {
        store().take(2, v2).healthy()
        val dir = File(root, "half_space")
        val kept = dir.listFiles()!!.toSet()
        File(dir, "9-${"c".repeat(64)}.pack").writeText("left")
        File(dir, "3-x.pack.tmp").writeText("half")
        File(root, "emoji").apply { mkdirs() }.resolve("2-x.pack").writeText("old kind")
        File(root, "state.tmp").writeText("half")
        assertArrayEquals(v2, store().pack())
        assertEquals(kept, dir.listFiles()!!.toSet())
        assertFalse(File(root, "emoji/2-x.pack").exists())
        assertFalse(File(root, "state.tmp").exists())
    }

    @Test
    fun `finding 4 - a pack the site takes back is dropped from the next start`() {
        var s = store().take(2, v2).healthy()
        s = s.take(3, v3).healthy()
        // A broken manifest takes nothing back.
        site.manifest = """{"format":1,"packs":"x"}"""
        assertEquals(-1, sync(s).syncPacks())
        assertArrayEquals(v3, store().pack())
        // The owner restores the manifest that lists version 2: version 3 goes, version 2 is downloaded again.
        site.manifest = null
        site.publish(half, 2, v2)
        assertEquals(1, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=3", "reason=revoked"))
        s = store()
        assertArrayEquals(v2, s.pack())
        // The manifest lists none: the built-in copy, also when version 3 is listed again.
        site.unpublish(half)
        sync(s).syncPacks()
        assertNull(store().pack())
        site.publish(half, 3, v3)
        assertEquals("taken back for good", 0, sync(store()).syncPacks())
        assertNull(store().pack())
    }

    @Test
    fun `finding 6 - settings with a container of the wrong type are refused, the next document is read`() {
        val s = store()
        assertTrue(s.acceptSettings(signed("""{"format":1,"switches":{"packs":false}}""")))
        assertFalse("switches as a list", s.acceptSettings(signed("""{"format":1,"switches":[true]}""")))
        assertFalse("numbers as text", s.acceptSettings(signed("""{"format":1,"numbers":"6"}""")))
        assertFalse("switches null", s.acceptSettings(signed("""{"format":1,"switches":null}""")))
        assertFalse(s.settings.switch("packs"))
        // A bad beta document does not hide a good public one.
        site.betaSettings = """{"format":1,"switches":[]}"""
        site.settings = """{"format":1,"numbers":{"check_hours":24}}"""
        val beta = MirzaPackSync(site.betaConfig, s, OkHttpClient(), 19, MirzaPacks::report, onNeedsApp = {})
        assertEquals(true, beta.fetchSettings())
        assertEquals(24, s.settings.number("check_hours"))
    }

    @Test
    fun `finding 7 - a pack answer longer than listed and sent with no length is cut and refused`() {
        val s = store()
        site.chunked = true
        site.publish(half, 2, v2 + "میروم\tمی‌روم\n".repeat(5_000).toByteArray(), size = v2.size.toLong())
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "reason=size_mismatch"))
    }

    @Test
    fun `finding 5 - a pause still finds a forced update once a day, and ends 7 days after its first document`() {
        UpdateTestServer().use { updates ->
            MirzaUpdater.clearForTests(context)
            val u = updater(updates)
            var s = store().also { it.boot() }
            MirzaPacks.useForTests(context, s)
            val pause = """{"format":1,"switches":{"update_check":false}}"""
            val start = now
            assertTrue(s.acceptSettings(signed(pause)))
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
            // Review 2: the same document read again, every few hours and in a new start, does not move the end.
            now = start + MirzaPackPolicy.PAUSE_MAX_MS - 1000
            assertTrue(s.acceptSettings(signed(pause)))
            assertTrue(s.updateLookPaused())
            s = store().also { it.boot() }
            assertTrue(s.acceptSettings(signed(pause)))
            now = start + MirzaPackPolicy.PAUSE_MAX_MS
            assertFalse(s.updateLookPaused())
            assertFalse(store().also { it.boot() }.updateLookPaused())
            // The server ends the pause and asks for a new one: seven days from that document.
            assertTrue(s.acceptSettings(signed("""{"format":1}""")))
            assertTrue(s.acceptSettings(signed(pause)))
            assertTrue(s.updateLookPaused())
            MirzaUpdater.clearForTests(context)
        }
    }

    // ---- Review 2 (PR #79) and the redesign of 26 Nov ----

    @Test
    fun `finding 3 - a manifest with a null entry takes nothing back`() {
        val s = store().take(2, v2).healthy()
        site.manifest = """{"format":1,"packs":[null]}"""
        assertEquals(-1, sync(s).syncPacks())
        assertArrayEquals(v2, store().pack())
        assertFalse(events.toString(), has(MirzaPackPolicy.ROLLED_BACK))
    }

    @Test
    fun `finding 3 - one malformed entry refuses the whole manifest`() {
        val s = store()
        site.publish(half, 2, v2)
        val good = site.entry(half)
        for (bad in listOf(
            """{"name":"dictionary","version":"x"}""",
            """{"name":"dictionary","version":2,"url":"${site.base}packs/d.tsv","size_bytes":10}""",
            """{"name":"dictionary","version":2,"url":"${site.base}packs/d.tsv","size_bytes":"10","sha256":"${"a".repeat(64)}"}""",
            """{"name":"dictionary","version":0,"url":"${site.base}packs/d.tsv","size_bytes":10,"sha256":"${"a".repeat(64)}"}""",
            """{"name":"dictionary","version":2,"url":"${site.base}packs/d.tsv","size_bytes":10,"sha256":"${"a".repeat(64)}","min_version_code":null}""",
            """{"version":2,"url":"${site.base}packs/d.tsv","size_bytes":10,"sha256":"${"a".repeat(64)}"}""",
            """"half_space"""",
        )) {
            site.manifest = """{"format":1,"packs":[$good,$bad]}"""
            assertEquals(bad, -1, sync(s).syncPacks())
        }
        assertEquals(0, site.packRequests)
        // A kind of a newer server is no mistake: it is left out and the rest is read.
        site.manifest = """{"format":1,"packs":[$good,{"name":"fonts","version":2,"url":"${site.base}packs/f.bin","size_bytes":10,"sha256":"${"a".repeat(64)}"}]}"""
        assertEquals(1, sync(s).syncPacks())
    }

    @Test
    fun `finding 3 - the old manifest restored while packs are off, then on again - the bad pack is not read`() {
        var s = store().take(2, v2).healthy()
        s = s.take(3, v3).healthy()
        // keyboard/UPDATES.md section 9, step 6: packs off, the old manifest back, packs on.
        site.settings = """{"format":1,"switches":{"packs":false}}"""
        assertEquals(true, sync(s).fetchSettings())
        site.publish(half, 2, v2)
        // The settings look (any network) reads the manifest while packs are off, and downloads nothing.
        assertEquals(0, sync(s).syncPacks(download = false))
        assertEquals(0, sync(s).syncPacks())
        assertEquals("nothing downloaded while off", 2, site.packRequests)
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=3", "reason=revoked"))
        site.settings = """{"format":1,"switches":{"packs":true}}"""
        assertEquals(true, sync(s).fetchSettings())
        s = store()
        assertNull("version 3 was taken back: the built-in copy until version 2 is here again", s.pack())
        assertEquals(1, sync(s).syncPacks())
        assertArrayEquals(v2, store().pack())
    }

    @Test
    fun `finding 4 - a forced public version is found behind a newer optional test version`() {
        UpdateTestServer().use { stable ->
            UpdateTestServer().use { beta ->
                MirzaUpdater.clearForTests(context)
                stable.publish(20, forced = true)
                beta.publish(21, url = stable.apkUrl, sha256 = stable.sha)
                val u = updater(MirzaUpdateConfig(listOf(stable.listUrl to MirzaUpdateFeed.STABLE, beta.listUrl to MirzaUpdateFeed.BETA), stable.origin, "", true))
                u.check(manual = false, forcedOnly = true)
                assertEquals(20, u.offer?.versionCode)
                assertTrue(u.offer!!.forced)
                MirzaUpdater.clearForTests(context)
            }
        }
    }

    @Test
    fun `finding 4 - a forced version the site took back is no longer on offer, one that could not be asked about stays`() {
        UpdateTestServer().use { updates ->
            MirzaUpdater.clearForTests(context)
            updates.publish(20, forced = true)
            val u = updater(updates)
            u.check(manual = false, forcedOnly = true)
            assertEquals(20, u.offer?.versionCode)
            // The site does not answer: nothing is known, the offer stays.
            updates.listStatus = 500
            u.check(manual = false, forcedOnly = true)
            assertEquals(20, u.offer?.versionCode)
            // The site answers with a version that is not forced: the forced one was taken back.
            updates.listStatus = 200
            updates.publish(21)
            u.check(manual = false, forcedOnly = true)
            assertNull(u.offer)
            MirzaUpdater.clearForTests(context)
        }
    }

    @Test
    fun `finding 4 - a kept offer that is not forced stays through the forced-only look`() {
        UpdateTestServer().use { updates ->
            MirzaUpdater.clearForTests(context)
            updates.publish(18)
            val u = updater(updates)
            u.check(manual = false)
            u.check(manual = false, forcedOnly = true)
            assertEquals(18, u.offer?.versionCode)
            MirzaUpdater.clearForTests(context)
        }
    }

    /** The state file cannot be written: its temporary name is taken by a folder that is not empty. */
    private fun blockState(block: Boolean) {
        val tmp = File(root, "state.tmp")
        if (block) File(tmp, "x").apply { parentFile!!.mkdirs(); writeText("x") } else tmp.deleteRecursively()
    }

    @Test
    fun `finding 5 - a start that cannot be written down reads no new pack and deletes no file`() {
        var s = store().take(2, v2).healthy()
        s = s.take(3, v3)
        s.pack(); store().pack() // version 3: two starts that did not come up; the next start drops it
        val files = File(root, "half_space").listFiles()!!.map { it.name }.toSet()
        val state = File(root, "state.properties").readText()
        assertEquals(2, files.size)
        blockState(true)
        s = store()
        assertArrayEquals("only the confirmed pack is read", v2, s.pack())
        assertTrue(s.boot().trial.isEmpty())
        assertEquals("the saved state still names both files", files, File(root, "half_space").listFiles()!!.map { it.name }.toSet())
        assertEquals(state, File(root, "state.properties").readText())
        assertFalse(events.toString(), has(MirzaPackPolicy.ROLLED_BACK))
        // A download in that state is not kept either.
        site.publish(half, 4, v4)
        assertEquals(0, sync(s).syncPacks())
        assertFalse(has(MirzaPackPolicy.READY, "version=4"))
        assertFalse(s.acceptSettings(signed("""{"format":1,"switches":{"packs":false}}""")))
        assertTrue("settings that could not be kept are not used", s.settings.switch("packs"))
        // The disk works again: the drop is written first, then the file goes.
        blockState(false)
        s = store()
        assertArrayEquals(v2, s.pack())
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=3", "reason=unconfirmed"))
        assertEquals(1, File(root, "half_space").listFiles()!!.size)
    }

    @Test
    fun `finding 5 - a new pack whose first start cannot be written down is not read`() {
        store().take(2, v2)
        blockState(true)
        val s = store()
        assertNull("its start could not be counted, so it is not read", s.pack())
        assertEquals(1, File(root, "half_space").listFiles()!!.size)
        blockState(false)
        assertArrayEquals(v2, store().pack())
    }

    @Test
    fun `finding 5 - a state that cannot be read deletes nothing and uses the built-in copies`() {
        store().take(2, v2).healthy()
        val files = File(root, "half_space").listFiles()!!.toSet()
        val state = File(root, "state.properties")
        val good = state.readText()
        state.writeText(good + "half_space.pending=\\uZZZZ\n")
        File(root, "half_space/9-${"c".repeat(64)}.pack").writeText("left")
        val s = store()
        assertNull(s.pack())
        assertEquals(builtin(half), text(s))
        assertEquals(files.size + 1, File(root, "half_space").listFiles()!!.size)
        site.publish(half, 3, v3)
        assertEquals(0, sync(s).syncPacks())
        assertEquals("nothing is downloaded into a state that cannot be read", 1, site.packRequests)
        assertFalse(s.acceptSettings(signed("""{"format":1}""")))
        // Readable again: everything is as it was, and the left-over file goes.
        state.writeText(good)
        assertArrayEquals(v2, store().pack())
        assertEquals(files, File(root, "half_space").listFiles()!!.toSet())
    }

    @Test
    fun `finding 6 - a next-word pack of many different words is refused before its table is built`() {
        val text = StringBuilder()
        var n = 0
        repeat(30_000) { text.append("k").append(it).append('\t'); repeat(16) { text.append("w").append(n++).append(' ') }; text.append('\n') }
        val bytes = text.toString().toByteArray()
        val k = MirzaPackKind.NEXT_WORDS
        assertTrue("within the size, line and word limits", bytes.size <= k.maxBytes && 30_000 <= k.maxRows && 30_000 * 17 <= k.maxWords)
        assertTrue(MirzaPackPolicy.fits(k, text.toString()))
        assertFalse(MirzaPacks.valid(k, bytes))
        val failure = runCatching { MirzaNextWords.Compact.parse(text.toString()) }.exceptionOrNull()
        assertTrue("$failure", failure is IllegalArgumentException)
        val s = store()
        site.publish(k, 2, bytes)
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "kind=next_words", "reason=corrupt"))
    }

    @Test
    fun `finding 6 - the largest next-word table the limits allow stays under 16 MB`() {
        val k = MirzaPackKind.NEXT_WORDS
        assertTrue(k.maxMemory < 16L shl 20)
        // As many different long words as allowed, then lines until a limit stops the reader.
        val text = StringBuilder()
        var rows = 0
        var largest = 0L
        while (rows < k.maxRows) {
            text.append("کلیدواژهٔ-بلند-").append(rows).append('\t')
            repeat(4) { text.append("واژهٔ-بلند-بعدی-").append((rows * 4 + it) % (k.maxDistinct - k.maxRows)).append(' ') }
            text.append('\n')
            rows++
            if (rows % 10_000 == 0) {
                val table = runCatching { MirzaNextWords.Compact.parse(text.toString()) }.getOrNull() ?: break
                largest = table.memoryBytes
                assertTrue("$rows lines: $largest", largest <= k.maxMemory + (1 shl 16))
            }
        }
        assertTrue("a table near the limit was built: $largest", largest > k.maxMemory / 2)
    }

    @Test
    fun `the compact next-word table answers as the plain one for every word of the shipped table`() {
        val text = builtin(MirzaPackKind.NEXT_WORDS)
        val plain = MirzaNextWords.parse(text)
        val compact = MirzaNextWords.Compact.parse(text)
        assertEquals(plain.size, compact.rows)
        for ((word, next) in plain) assertEquals(word, next, compact.getNextWords(word, 99, 0).toList())
        assertEquals(plain.getValue("سلام").take(2), compact.getNextWords("سلام", 2, 0).toList())
        assertEquals(emptyList<String>(), compact.getNextWords("زژزژزژ", 5, 0).toList())
        assertEquals(emptyList<String>(), compact.getNextWords("", 5, 0).toList())
        assertTrue("${compact.memoryBytes}", compact.memoryBytes < 4L shl 20)
    }

    @Test
    fun `a pack is checked off the packs thread - the keyboard's hooks do not wait for it`() {
        val checking = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val s = store { k, b -> checking.countDown(); release.await(20, java.util.concurrent.TimeUnit.SECONDS); MirzaPacks.valid(k, b) }
        site.publish(half, 2, v2)
        val download = Thread { sync(s).syncPacks() }.apply { start() }
        assertTrue(checking.await(20, java.util.concurrent.TimeUnit.SECONDS))
        val started = System.nanoTime()
        s.shown()
        assertEquals(1, s.have(half))
        assertTrue("the packs thread was free while the pack was checked", System.nanoTime() - started < 2_000_000_000L)
        release.countDown()
        download.join(20_000)
        assertArrayEquals(v2, store().pack())
    }

    @Test
    fun `an answer that never ends is cut at its limit and not waited for`() {
        val s = store()
        site.chunked = true
        site.withholdEnd = true
        val started = System.nanoTime()
        site.settings = "x".repeat(MirzaPackPolicy.MAX_DOC_BYTES + 1)
        assertNull("a settings document with no end", sync(s).fetchSettings())
        site.manifest = """{"format":1,"packs":[]}""" + " ".repeat(MirzaPackPolicy.MAX_DOC_BYTES)
        assertEquals("a manifest with no end", -1, sync(s).syncPacks())
        site.manifest = null
        site.withholdEnd = false
        site.publish(half, 2, v2 + "میروم\tمی‌روم\n".repeat(5_000).toByteArray(), size = v2.size.toLong())
        site.withholdEndOfPacks = true
        assertEquals(0, sync(s).syncPacks())
        assertTrue(events.toString(), has(MirzaPackPolicy.FAILED, "reason=size_mismatch"))
        assertTrue("not waited for", System.nanoTime() - started < 10_000_000_000L)
    }

    @Test
    fun `pack download reports progress percentages up to 100 and clears on completion`() {
        val s = store()
        val bigPack = buildString {
            repeat(2_000) { append("واژه$it\tواژه‌$it\n") }
        }.toByteArray()
        site.publish(half, 2, bigPack)
        val reported = mutableListOf<Int?>()
        val progressSync = MirzaPackSync(
            MirzaPackConfig.build(true, "stable", site.base),
            s,
            OkHttpClient(),
            19,
            MirzaPacks::report,
            onNeedsApp = { needsApp++ },
            onProgress = { kind, pct -> if (kind == half) reported += pct },
        )
        assertEquals(1, progressSync.syncPacks())
        assertTrue("reported progress: $reported", reported.any { it != null && it in 1..100 })
        assertEquals("reaches 100%", 100, reported.filterNotNull().lastOrNull())
        assertNull("cleared on completion", reported.lastOrNull())
    }

    // ---- Review 3 (PR #79) ----

    @Test
    fun `review 3 - the packs switch off stops a dictionary pack in the same process, and on again does not bring it back`() {
        var s = store()
        site.publish(MirzaPackKind.DICTIONARY, 2, "زژزژ\t200\n".toByteArray())
        sync(s).syncPacks()
        s = liveStore()
        MirzaPacks.useForTests(context, s)
        val before = MirzaTypoFix.fixer
        MirzaTypoFix.install(context)
        waitFor { MirzaTypoFix.fixer?.takeIf { it !== before && it.known("زژزژ") } }
        // The kill switch arrives from the site while the keyboard runs.
        site.settings = """{"format":1,"switches":{"packs":false}}"""
        assertEquals(true, sync(s).fetchSettings())
        val builtIn = waitFor { MirzaTypoFix.fixer?.takeIf { !it.known("زژزژ") } }
        assertTrue("the built-in word list is back", builtIn.known("سلام"))
        // One way: the switch back on works from the next start only.
        site.settings = """{"format":1,"switches":{"packs":true}}"""
        assertEquals(true, sync(s).fetchSettings())
        MirzaTypoFix.install(context)
        assertFalse(waitFor { MirzaTypoFix.fixer?.takeIf { it !== builtIn } }.known("زژزژ"))
        assertTrue(store().also { MirzaPacks.useForTests(context, it) }.boot().active.containsKey(MirzaPackKind.DICTIONARY))
    }

    @Test
    fun `review 3 - a half-space pack the site takes back stops rewriting in the same process`() {
        store().take(2, v2)
        val s = liveStore()
        MirzaPacks.useForTests(context, s)
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaHalfSpace.install(context)
        val rewriter = waitFor { AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter }
        fun rewritten(): Boolean = mutableListOf<CharSequence>("زززها").also { rewriter.rewrite("زززها", it, 0, true) }.any { it.toString() == "ززز‌ها" }
        assertTrue(rewritten())
        site.unpublish(half)
        assertEquals(0, sync(s).syncPacks(download = false))
        waitFor { true.takeIf { !rewritten() } }
        assertTrue(events.toString(), has(MirzaPackPolicy.ROLLED_BACK, "version=2", "reason=revoked"))
    }

    @Test
    fun `review 3 - starts of the app without the keyboard read no pack and count nothing`() {
        store().take(2, v2)
        // The app starts for a settings look, an update download or its settings page: no keyboard service.
        repeat(MirzaPackPolicy.MAX_ATTEMPTS + 2) {
            val s = store()
            MirzaPacks.useForTests(context, s)
            sync(s).syncPacks()
            sync(s).fetchSettings()
            s.lookDue()
            assertTrue(MirzaPacks.work(packs = false))
            MirzaPacks.resetForTests()
        }
        val state = File(root, "state.properties").readText()
        assertTrue("still waiting, no start counted: $state", "half_space.pending=2" in state && "attempts" !in state && "half_space.active" !in state)
        assertFalse(events.toString(), has(MirzaPackPolicy.SWITCHED) || has(MirzaPackPolicy.ROLLED_BACK))
        // The keyboard service starts: its tables are read (the app class itself reads none).
        val s = store()
        MirzaPacks.useForTests(context, s)
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaPacks.installTables()
        waitFor { AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter }
        assertEquals(setOf(half), s.boot().trial)
        val app = File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardApp.kt").readText()
        val service = File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardService.kt").readText()
        // As strict as the first rule (no `.install(this)` at all): every install the app class makes is listed here, and
        // each listed one reads no file at the start (MirzaLanguageDicts only sets where a word list would be found).
        val installs = Regex("""(\w+)\.install\(this""").findAll(app).map { it.groupValues[1] }.toSet()
        assertEquals("the app class installs only what reads no table: $installs", emptySet<String>(), installs - setOf("MirzaLanguageDicts", "QualityHub"))
        assertFalse("the app class reads no pack table", "installTables()" in app)
        assertTrue("the keyboard service does", "MirzaPacks.installTables()" in service)
    }

    @Test
    fun `review 3 - the next-word reader stops at the limit of different words`() {
        val k = MirzaPackKind.NEXT_WORDS
        fun table(different: Int): String {
            // Short words, at most 16 next words a line: far below the size, line, word and memory limits.
            val text = StringBuilder()
            var n = 0
            while (n < different) {
                text.append(Integer.toString(n++, 36)).append('\t')
                repeat(15) { if (n < different) text.append(Integer.toString(n++, 36)).append(' ') }
                text.append("0\n")
            }
            return text.toString()
        }
        val most = table(k.maxDistinct)
        assertTrue(MirzaPackPolicy.fits(k, most) && most.length < k.maxBytes)
        val parsed = MirzaNextWords.Compact.parse(most)
        assertTrue("${parsed.memoryBytes}", parsed.memoryBytes < k.maxMemory * 3 / 4)
        val over = table(k.maxDistinct + 1)
        assertTrue(MirzaPackPolicy.fits(k, over))
        val failure = runCatching { MirzaNextWords.Compact.parse(over) }.exceptionOrNull()
        assertEquals("too many different words", (failure as? IllegalArgumentException)?.message)
        assertFalse(MirzaPacks.valid(k, over.toByteArray()))
    }

    private fun builtin(k: MirzaPackKind) = String(context.assets.open(k.asset).use { it.readBytes() })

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
    /** The settings body; the site serves it signed, with a new serial whenever it is set. */
    var settings = """{"format":1}"""
        set(value) { field = value; settingsFile = TestRemote.signed(MirzaRemoteDoc.SETTINGS, value) }
    @Volatile private var settingsFile = TestRemote.signed(MirzaRemoteDoc.SETTINGS, settings)
    /** The kill list body, served signed; null: the site has none (404). */
    var kill: String? = null
        set(value) { field = value; killFile = value?.let { TestRemote.signed(MirzaRemoteDoc.KILL, it) } }
    @Volatile private var killFile: String? = null
    @Volatile var settingsStatus = 200
    /** The beta settings file (`beta-settings.json`, read before the public one in [betaConfig]). */
    var betaSettings = """{"format":1}"""
        set(value) { field = value; betaSettingsFile = TestRemote.signed(MirzaRemoteDoc.SETTINGS, value) }
    @Volatile private var betaSettingsFile = TestRemote.signed(MirzaRemoteDoc.SETTINGS, betaSettings)
    @Volatile var packRequests = 0
    /** Requests to where the redirect points: a client that follows no redirect never comes. */
    @Volatile var elsewhereRequests = 0
    /** Answers with no length (chunked), so only the client's own cap stops a long one. */
    @Volatile var chunked = false
    /** The manifest's body as the site signs and serves it, instead of the published entries. */
    @Volatile var manifest: String? = null
    /** The whole manifest file as the site serves it (signed or not), instead of [manifest]. */
    @Volatile var manifestFile: String? = null
    val base get() = "http://127.0.0.1:${server.address.port}/"

    /** A beta build's order: the beta settings first, then the public ones. */
    val betaConfig get() = MirzaPackConfig(listOf("${base}remote/packs.json" to MirzaUpdateFeed.TEST), listOf("${base}beta-settings.json", "${base}remote/settings.json"), base.trimEnd('/'))

    /** The answer's bytes are sent but its end is not, until the server closes (a connection that never finishes). */
    @Volatile var withholdEnd = false
    /** The same, for pack files only. */
    @Volatile var withholdEndOfPacks = false
    private val closed = java.util.concurrent.CountDownLatch(1)

    private fun send(ex: com.sun.net.httpserver.HttpExchange, status: Int, body: ByteArray, hold: Boolean = withholdEnd) {
        ex.sendResponseHeaders(status, if (chunked) 0 else body.size.toLong())
        ex.responseBody.write(body)
        ex.responseBody.flush()
        if (hold) closed.await()
        runCatching { ex.responseBody.close() }
    }

    init {
        server.createContext("/packs/") { ex ->
            val body = files[ex.requestURI.path.removePrefix("/packs/")]?.also { packRequests++ }
            if (body == null) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
            send(ex, 200, body, withholdEnd || withholdEndOfPacks)
        }
        // The manifest is signed anew at every request: the same serial, or a later one, is always taken.
        server.createContext("/remote/packs.json") { ex ->
            send(ex, 200, (manifestFile ?: TestRemote.signed(MirzaRemoteDoc.PACKS, manifest ?: """{"format":1,"packs":[${entries.values.joinToString(",")}]}""")).toByteArray())
        }
        server.createContext("/remote/kill.json") { ex ->
            val body = killFile
            if (body == null) { ex.sendResponseHeaders(404, -1); ex.close() } else send(ex, 200, body.toByteArray())
        }
        server.createContext("/remote/settings.json") { ex ->
            if (settingsStatus == 302) {
                ex.responseHeaders.add("Location", "/elsewhere.json")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            } else send(ex, settingsStatus, settingsFile.toByteArray())
        }
        server.createContext("/beta-settings.json") { ex -> send(ex, 200, betaSettingsFile.toByteArray()) }
        server.createContext("/elsewhere.json") { ex ->
            elsewhereRequests++
            send(ex, 200, TestRemote.signed(MirzaRemoteDoc.SETTINGS, """{"format":1,"switches":{"packs":false}}""").toByteArray())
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

    /** Lists the sticker pack [id] (a zip of `stickers.json` and its images) in the manifest; [zip] null takes it off the list. */
    fun publishSticker(id: String, version: Int, zip: ByteArray?, sha256: String? = null, minVersionCode: Int = 0) {
        if (zip == null) { entries.remove("stickers:$id"); return }
        val name = "stickers-$id-$version.zip"
        files[name] = zip
        val sha = sha256 ?: MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }
        entries["stickers:$id"] = """{"name":"stickers","id":"$id","version":$version,"url":"${base}packs/$name","size_bytes":${zip.size},"sha256":"$sha","min_version_code":$minVersionCode}"""
    }

    override fun close() {
        closed.countDown()
        server.stop(0)
    }
}

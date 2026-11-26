package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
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

/** Review 2 of PR #79, against the code before the redesign: each test here must fail there. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaPacksReview2Test {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var site: PackTestServer
    private lateinit var root: File
    private var exit = MirzaPackStore.Exit.UNKNOWN
    private val v2 = "زززها\tززز‌ها\n".toByteArray()
    private val v3 = "زززها\tززز‌ها\nمیروم\tمی‌روم\n".toByteArray()

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "packs-test").apply { setWritable(true); deleteRecursively() }
    }

    @After
    fun tearDown() {
        site.close()
        root.setWritable(true)
        MirzaPacks.resetForTests()
    }

    private fun store() = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report) { exit }
    private fun sync(s: MirzaPackStore) = MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report, onNeedsApp = {})

    @Test
    fun `finding 2 - a trial kept over a normal restart is confirmed by the next healthy session`() {
        var s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks(); s.switchPending()
        s = store()
        MirzaPacks.useForTests(context, s, mapOf(MirzaPackKind.HALF_SPACE to { _ -> MirzaPacks.publish(MirzaPackKind.HALF_SPACE, MirzaPacks.beginLoad(MirzaPackKind.HALF_SPACE)) {} }))
        MirzaPacks.onKeyboardOpen(); MirzaPacks.onKeyboardClose(); MirzaPacks.drainForTests()
        assertFalse(s.hasTrial())
    }

    @Test
    fun `finding 3 - a manifest with a null entry takes nothing back`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks(); s.switchPending(); s.confirm()
        site.manifest = """{"format":1,"packs":[null]}"""
        sync(s).syncPacks()
        assertArrayEquals(v2, s.read(MirzaPackKind.HALF_SPACE))
    }

    @Test
    fun `finding 3 - one malformed entry refuses the whole manifest`() {
        val s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        val good = site.entry(MirzaPackKind.HALF_SPACE)
        site.manifest = """{"format":1,"packs":[$good,{"name":"dictionary","version":"x"}]}"""
        assertEquals(-1, sync(s).syncPacks())
        assertEquals(0, site.packRequests)
    }

    @Test
    fun `finding 3 - the old manifest restored while packs are off, then on again - the bad pack is not read`() {
        var s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks(); s.switchPending(); s.confirm()
        site.publish(MirzaPackKind.HALF_SPACE, 3, v3)
        sync(s).syncPacks(); s.switchPending(); s.confirm()
        MirzaPacks.useForTests(context, s)
        assertTrue(MirzaPacks.remote.accept("""{"format":1,"switches":{"packs":false}}"""))
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        MirzaPacks.syncPacks(sync(s))
        assertTrue(MirzaPacks.remote.accept("""{"format":1,"switches":{"packs":true}}"""))
        s = store()
        assertFalse("version 3 was taken back", v3.contentEquals(s.read(MirzaPackKind.HALF_SPACE)))
    }

    private fun updater(config: MirzaUpdateConfig, now: () -> Long) = MirzaUpdater(
        context = context, config = config, running = 17, runningName = "1.0.17", http = OkHttpClient(),
        io = java.util.concurrent.Executor { it.run() }, main = { _, block -> block() }, scheduleDownload = { _, _ -> },
        device = { MirzaUpdatePolicy.Device(36, 36, true, true, null, context.packageName, false) },
        installer = { _, _, _, _ -> null }, clock = now,
    )

    @Test
    fun `finding 4 - a forced public version is found behind a newer optional test version`() {
        UpdateTestServer().use { stable ->
            UpdateTestServer().use { beta ->
                MirzaUpdater.clearForTests(context)
                stable.publish(20, forced = true)
                beta.publish(21, url = stable.apkUrl, sha256 = stable.sha)
                val config = MirzaUpdateConfig(listOf(stable.listUrl to MirzaUpdateFeed.STABLE, beta.listUrl to MirzaUpdateFeed.BETA), stable.origin, "", true)
                val u = updater(config) { 1_800_000_000_000L }
                u.check(manual = false, forcedOnly = true)
                assertEquals(20, u.offer?.versionCode)
                MirzaUpdater.clearForTests(context)
            }
        }
    }

    @Test
    fun `finding 4 - a forced version the site took back is no longer on offer`() {
        UpdateTestServer().use { updates ->
            MirzaUpdater.clearForTests(context)
            updates.publish(20, forced = true)
            val u = updater(MirzaUpdateConfig.build(true, "stable", "", true, updates.listUrl)) { 1_800_000_000_000L }
            u.check(manual = false, forcedOnly = true)
            assertEquals(20, u.offer?.versionCode)
            updates.publish(21)
            u.check(manual = false, forcedOnly = true)
            assertNull(u.offer)
            MirzaUpdater.clearForTests(context)
        }
    }

    @Test
    fun `finding 5 - a state that could not be saved deletes no file`() {
        var s = store()
        site.publish(MirzaPackKind.HALF_SPACE, 2, v2)
        sync(s).syncPacks(); s.switchPending()
        val file = File(root, "half_space").listFiles()!!.single()
        root.setWritable(false)
        exit = MirzaPackStore.Exit.CRASH
        s = store()
        s.read(MirzaPackKind.HALF_SPACE)
        assertTrue("the saved state still names it", file.isFile)
    }

    @Test
    fun `finding 6 - a next-word pack of many different words is refused`() {
        val text = StringBuilder()
        var n = 0
        repeat(40_000) { text.append("k").append(it).append('\t'); repeat(16) { text.append("w").append(n++).append(' ') }; text.append('\n') }
        val bytes = text.toString().toByteArray()
        assertTrue(bytes.size <= MirzaPackKind.NEXT_WORDS.maxBytes)
        assertFalse(MirzaPacks.valid(MirzaPackKind.NEXT_WORDS, bytes))
    }

    @Test
    fun `a pause is not renewed by reading the same document again`() {
        val file = File(root, "settings.json")
        val r = MirzaRemoteSettings(file, MirzaPacks::report)
        assertTrue(r.accept("""{"format":1,"switches":{"update_check":false}}"""))
        file.setLastModified(System.currentTimeMillis() - MirzaPackPolicy.PAUSE_MAX_MS - 1000)
        r.load()
        assertFalse(r.updateLookPaused())
        assertTrue(r.accept("""{"format":1,"switches":{"update_check":false}}"""))
        assertFalse(r.updateLookPaused())
    }
}

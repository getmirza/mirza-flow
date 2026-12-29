package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.RemoteFlags
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Downloaded sticker packs (keyboard/REMOTE_CONFIG.md): the strict reader of a pack's zip, its place on the phone
 * (`files/packs/sticker/<id>/`, the layout of a built-in pack), and the download through the signed manifest.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaStickerPacksTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var site: PackTestServer
    private lateinit var stateRoot: File
    private val root get() = MirzaStickerPacks.root(context)

    @Before
    fun setUp() {
        site = PackTestServer()
        stateRoot = File(context.filesDir, "packs").apply { deleteRecursively() }
    }

    @After
    fun tearDown() {
        site.close()
        MirzaPacks.resetForTests()
    }

    /** The app's own store (its files are in `files/packs/`), wired to [RemoteFlags] and [MirzaPacks] as in the app. */
    private fun store() = MirzaPackStore(stateRoot, MirzaPacks::valid, MirzaPacks::report, keys = TestRemote.KEYS, who = { TestRemote.WHO }) { s, texts, _ ->
        RemoteFlags.values = s.values
        RemoteFlags.texts = texts
    }.also { MirzaPacks.useForTests(context, it) }

    private fun sync(s: MirzaPackStore) =
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report, root, onNeedsApp = {})

    private fun png(w: Int, h: Int, size: Int = 64): ByteArray {
        fun be(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        val head = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) + be(13) + "IHDR".toByteArray() + be(w) + be(h)
        return head + ByteArray(size - head.size)
    }

    private fun le(v: Int, bytes: Int) = ByteArray(bytes) { (v ushr (8 * it)).toByte() }
    private fun webp(chunk: String, data: ByteArray) = "RIFF".toByteArray() + le(data.size + 12, 4) + "WEBP".toByteArray() + chunk.toByteArray() + le(data.size, 4) + data
    private fun webpExtended(w: Int, h: Int) = webp("VP8X", ByteArray(4) + le(w - 1, 3) + le(h - 1, 3))
    private fun webpLossless(w: Int, h: Int) = webp("VP8L", byteArrayOf(0x2f) + le((w - 1) or ((h - 1) shl 14), 4) + ByteArray(8))
    private fun webpLossy(w: Int, h: Int) = webp("VP8 ", ByteArray(3) + byteArrayOf(0x9d.toByte(), 0x01, 0x2a) + le(w, 2) + le(h, 2) + ByteArray(8))

    private fun json(id: String = "nowruz", version: Int = 2, items: String = """{"id":"haft-sin","file":"haft-sin.webp","fa":"هفت‌سین","en":"Haft-sin","tags":["عید","نوروز"]},{"id":"gol","file":"gol.png","fa":"گل","en":"Flower","tags":[]}""") =
        """{"id":"$id","version":$version,"title":{"fa":"نوروز","en":"Nowruz"},"items":[$items]}"""

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((name, bytes) in files) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() } }
    }.toByteArray()

    private fun pack(id: String = "nowruz", version: Int = 2) =
        zip("stickers.json" to json(id, version).toByteArray(), "haft-sin.webp" to webpExtended(512, 512), "gol.png" to png(256, 128))

    @Test
    fun `the size of a png and of each kind of webp is read from its header`() {
        assertEquals(256 to 128, MirzaStickerPacks.size(png(256, 128), "png"))
        assertEquals(512 to 300, MirzaStickerPacks.size(webpExtended(512, 300), "webp"))
        assertEquals(100 to 512, MirzaStickerPacks.size(webpLossless(100, 512), "webp"))
        assertEquals(320 to 240, MirzaStickerPacks.size(webpLossy(320, 240), "webp"))
        assertNull("a png named webp", MirzaStickerPacks.size(png(10, 10), "webp"))
        assertNull("a webp named png", MirzaStickerPacks.size(webpExtended(10, 10), "png"))
        assertNull("not an image", MirzaStickerPacks.size("<svg onload=x>".toByteArray() + ByteArray(40), "png"))
        assertNull("cut short", MirzaStickerPacks.size(png(10, 10).copyOf(20), "png"))
        assertNull(MirzaStickerPacks.size(png(10, 10), "gif"))
    }

    @Test
    fun `a good pack is read, and a pack that breaks any rule is refused whole`() {
        val good = MirzaStickerPacks.read(pack(), "nowruz", 2)
        assertEquals(setOf("stickers.json", "haft-sin.webp", "gol.png"), good!!.keys)
        val meta = json().toByteArray()
        val a = "haft-sin.webp" to webpExtended(512, 512)
        val b = "gol.png" to png(256, 128)
        fun refused(what: String, zip: ByteArray, id: String = "nowruz", version: Int = 2) = assertNull(what, MirzaStickerPacks.read(zip, id, version))
        refused("another id than the manifest's", pack(), id = "yalda")
        refused("another version than the manifest's", pack(), version = 3)
        refused("no stickers.json", zip(a, b))
        refused("an image no item names", zip("stickers.json" to meta, a, b, "extra.png" to png(10, 10)))
        refused("an item's image is missing", zip("stickers.json" to meta, a))
        refused("a file in a folder", zip("stickers.json" to meta, a, b, "x/y.png" to png(10, 10)))
        refused("a path out of the pack", zip("stickers.json" to meta, a, "../gol.png" to png(256, 128)))
        refused("another kind of file", zip("stickers.json" to meta, a, b, "run.sh" to "x".toByteArray()))
        refused("wider than 512", zip("stickers.json" to meta, "haft-sin.webp" to webpExtended(513, 512), b))
        refused("taller than 512", zip("stickers.json" to meta, a, "gol.png" to png(256, 513)))
        refused("not the image its name says", zip("stickers.json" to meta, a, "gol.png" to webpExtended(10, 10)))
        refused("an image over 200 KB", zip("stickers.json" to meta, a, "gol.png" to png(256, 128, MirzaStickerPacks.MAX_IMAGE_BYTES + 1)))
        assertNotNull("200 KB is allowed", MirzaStickerPacks.read(zip("stickers.json" to meta, a, "gol.png" to png(256, 128, MirzaStickerPacks.MAX_IMAGE_BYTES)), "nowruz", 2))
        refused("not a zip", "stickers".toByteArray())
        refused("not JSON", zip("stickers.json" to "{".toByteArray(), a, b))
        fun meta(items: String) = zip("stickers.json" to json(items = items).toByteArray(), a, b)
        refused("no items", meta(""))
        refused("an item id twice", meta("""{"id":"x","file":"haft-sin.webp","fa":"","en":""},{"id":"x","file":"gol.png","fa":"","en":""}"""))
        refused("one image for two items", meta("""{"id":"x","file":"gol.png","fa":"","en":""},{"id":"y","file":"gol.png","fa":"","en":""}"""))
        refused("no label", meta("""{"id":"x","file":"haft-sin.webp","en":""},{"id":"y","file":"gol.png","fa":"","en":""}"""))
        refused("tags that are not a list", meta("""{"id":"x","file":"haft-sin.webp","fa":"","en":"","tags":"a"},{"id":"y","file":"gol.png","fa":"","en":""}"""))
        refused("no title", zip("stickers.json" to """{"id":"nowruz","version":2,"items":[{"id":"x","file":"gol.png","fa":"","en":""}]}""".toByteArray(), b))
        val many = (0..MirzaStickerPacks.MAX_ITEMS).map { "s$it.png" to png(8, 8) }
        refused("more than 200 items", zip("stickers.json" to json(items = many.joinToString(",") { (n, _) -> """{"id":"${n.removeSuffix(".png")}","file":"$n","fa":"","en":""}""" }).toByteArray(), *many.toTypedArray()))
        // 41 images of 200 KB: over the 8 MB of one pack.
        val heavy = (0..40).map { "s$it.png" to png(8, 8, MirzaStickerPacks.MAX_IMAGE_BYTES) }
        refused("over 8 MB in all", zip("stickers.json" to json(items = heavy.joinToString(",") { (n, _) -> """{"id":"${n.removeSuffix(".png")}","file":"$n","fa":"","en":""}""" }).toByteArray(), *heavy.toTypedArray()))
    }

    @Test
    fun `a listed pack is downloaded into its folder with the built-in layout, and the panel's call finds it`() {
        val s = store()
        assertTrue(MirzaStickerPacks.installedDirs(context).isEmpty())
        site.publishSticker("nowruz", 2, pack())
        assertEquals(1, sync(s).syncPacks())
        val dir = File(context.filesDir, "packs/sticker/nowruz")
        assertEquals(listOf(dir), MirzaStickerPacks.installedDirs(context))
        assertEquals(setOf("stickers.json", "haft-sin.webp", "gol.png"), dir.list()!!.toSet())
        val meta = JSONObject(File(dir, "stickers.json").readText())
        assertEquals("nowruz", meta.getString("id"))
        assertEquals("هفت‌سین", meta.getJSONArray("items").getJSONObject(0).getString("fa"))
        assertEquals("nothing else is left beside it", listOf("nowruz"), root.list()!!.toList())
        // The same version is not downloaded again; a second pack and a newer version are.
        assertEquals(0, sync(s).syncPacks())
        assertEquals(1, site.packRequests)
        site.publishSticker("yalda", 1, zip("stickers.json" to json("yalda", 1, """{"id":"anar","file":"anar.png","fa":"انار","en":"Pomegranate"}""").toByteArray(), "anar.png" to png(64, 64)))
        site.publishSticker("nowruz", 3, zip("stickers.json" to json("nowruz", 3, """{"id":"gol","file":"gol.png","fa":"گل","en":"Flower"}""").toByteArray(), "gol.png" to png(32, 32)))
        assertEquals(2, sync(s).syncPacks())
        assertEquals(listOf("nowruz", "yalda"), MirzaStickerPacks.installedDirs(context).map { it.name })
        assertEquals("the new version took the old one's place whole", setOf("stickers.json", "gol.png"), dir.list()!!.toSet())
        assertEquals(3, MirzaStickerPacks.version(root, "nowruz"))
        // The table packs' start and sweep leave the stickers alone.
        store().also { it.boot(); it.shown() }
        assertEquals(2, MirzaStickerPacks.installedDirs(context).size)
    }

    @Test
    fun `a pack that is not what the signed manifest says, or not a good pack, is never put in place or asked for again`() {
        val s = store()
        site.publishSticker("nowruz", 2, pack(), sha256 = "a".repeat(64))
        assertEquals(0, sync(s).syncPacks())
        assertFalse("the digest of the signed manifest decides", File(root, "nowruz").exists())
        site.publishSticker("yalda", 1, zip("stickers.json" to json("yalda", 1).toByteArray(), "haft-sin.webp" to webpExtended(600, 600), "gol.png" to png(8, 8)))
        assertEquals(0, sync(s).syncPacks())
        assertTrue(MirzaStickerPacks.installedDirs(context).isEmpty())
        val asked = site.packRequests
        assertEquals(0, sync(s).syncPacks())
        assertEquals("refused for good", asked, site.packRequests)
        // An id that is not a plain name refuses the whole manifest.
        site.publishSticker("../evil", 1, pack())
        assertEquals(-1, sync(s).syncPacks())
        // A pack for a newer app waits.
        site.publishSticker("../evil", 1, null)
        site.publishSticker("mehr", 1, pack("mehr", 1), minVersionCode = 20)
        assertEquals(0, sync(s).syncPacks())
        assertFalse(File(root, "mehr").exists())
    }

    @Test
    fun `a pack the site no longer lists, or lists lower, leaves the phone, and the server's switches stop the stickers`() {
        val s = store()
        site.publishSticker("nowruz", 2, pack())
        site.publishSticker("yalda", 1, pack("yalda", 1))
        assertEquals(2, sync(s).syncPacks())
        site.publishSticker("yalda", 1, null)
        assertEquals(0, sync(s).syncPacks())
        assertEquals(listOf("nowruz"), MirzaStickerPacks.installedDirs(context).map { it.name })
        // Taken back to a lower version: the newer one goes, and the listed one comes.
        site.publishSticker("nowruz", 1, pack("nowruz", 1))
        assertEquals(1, sync(s).syncPacks())
        assertEquals(1, MirzaStickerPacks.version(root, "nowruz"))
        // The stickers switch off (the kill list): the panel's call finds nothing and nothing is downloaded.
        site.kill = """{"off":["stickers"]}"""
        assertEquals(true, sync(s).fetchKill())
        assertTrue(MirzaStickerPacks.installedDirs(context).isEmpty())
        site.publishSticker("yalda", 2, pack("yalda", 2))
        assertEquals(0, sync(s).syncPacks())
        assertFalse(File(root, "yalda").exists())
        site.kill = """{"off":[]}"""
        assertEquals(true, sync(s).fetchKill())
        assertEquals(listOf("nowruz"), MirzaStickerPacks.installedDirs(context).map { it.name })
        // An unsigned manifest that lists nothing takes nothing back.
        site.manifestFile = """{"format":1,"packs":[]}"""
        assertEquals(-1, sync(s).syncPacks())
        assertEquals(1, MirzaStickerPacks.installedDirs(context).size)
    }
}

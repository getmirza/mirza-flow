package app.getmirza.keyboard.full

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputContentInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Owner, 16 Dec 2026: the «ایرانی» image stickers, sent as pictures from the emoji page's «ایرانی» tab. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaStickersTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val bundledDir = File("src/main/assets/stickers/iran")

    @After
    fun tearDown() {
        setLoaded(null)
        MirzaPacks.resetForTests()
    }

    private fun setLoaded(packs: List<MirzaStickers.Pack>?) =
        MirzaStickers::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(MirzaStickers, packs)

    private fun item(id: String, file: String = "$id.webp", fa: String = "نام $id", tags: String = "\"food\"") =
        """{"id":"$id","file":"$file","fa":"$fa","en":"$id","tags":[$tags]}"""

    private fun pack(version: Int, vararg items: String, id: String = "iran") =
        """{"id":"$id","version":$version,"title":{"fa":"ایرانی","en":"Iranian"},"items":[${items.joinToString(",")}]}"""

    /** The first bytes of a WebP of [w] by [h] (the extended form), filled up to [size] bytes. */
    private fun webp(w: Int, h: Int, size: Int = 64): ByteArray {
        fun le(v: Int, bytes: Int) = ByteArray(bytes) { (v ushr (8 * it)).toByte() }
        val head = "RIFF".toByteArray() + le(size - 8, 4) + "WEBP".toByteArray() + "VP8X".toByteArray() + le(10, 4) + ByteArray(4) + le(w - 1, 3) + le(h - 1, 3)
        return head + ByteArray(size - head.size)
    }

    private fun png(w: Int, h: Int): ByteArray {
        fun be(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        return byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) + be(13) + "IHDR".toByteArray() + be(w) + be(h) + ByteArray(40)
    }

    private val pictures = mapOf(
        "a.webp" to webp(256, 256), "b.webp" to webp(512, 512, MirzaStickerPacks.MAX_IMAGE_BYTES), "a.png" to png(512, 100),
        "big.webp" to webp(256, 256, MirzaStickerPacks.MAX_IMAGE_BYTES + 1), "wide.webp" to webp(513, 10), "empty.webp" to ByteArray(0),
        "fake.webp" to png(10, 10), "A.webp" to webp(10, 10),
    )

    private fun parse(json: String, dir: String = "stickers/iran") = MirzaStickers.parse(json, dir, fromAssets = true) { pictures.getValue(it).inputStream() }

    // ---- The reader ----

    @Test
    fun `a good pack reads whole, in order`() {
        val p = parse(pack(3, item("a", tags = "\"food\",\"کباب\""), item("b", tags = "\"place\"")))!!
        assertEquals("iran", p.id)
        assertEquals(3, p.version)
        assertEquals("ایرانی", p.titleFa)
        assertEquals(listOf("a", "b"), p.items.map { it.id })
        assertEquals(listOf("food", "کباب"), p.items[0].tags)
    }

    @Test
    fun `bad entries, missing files and pictures that break the one rule are left out, the rest stays`() {
        val p = parse(pack(1,
            item("a"),
            item("missing"), // no such file
            item("big"), // over 200 KB
            item("wide"), // over 512 a side
            item("empty"), // zero bytes
            item("fake"), // a PNG named .webp
            item("upper", file = "A.webp"), // not a plain name
            item("png", file = "a.png"), // PNG is good too
            item("b"), // 512 a side and 200 KB: the limit itself
            item("escape", file = "../a.webp"), // outside the pack
            item("nofa", file = "b.webp", fa = ""), // no Persian name
            """{"id":"noFile","fa":"x"}""",
            "42",
            item("a", file = "b.webp"), // the same id again
        ))!!
        assertEquals(listOf("a", "png", "b"), p.items.map { it.id })
        assertEquals(listOf("image/webp", "image/png", "image/webp"), p.items.map(MirzaStickers::mime))
    }

    @Test
    fun `the page's reader and the download's reader take the same pictures`() {
        for ((name, bytes) in pictures) {
            val page = parse(pack(1, item("x", file = name))) != null
            assertEquals(name, MirzaStickerPacks.image(name, bytes), page)
        }
        assertTrue(MirzaStickerPacks.image("a.webp", pictures.getValue("a.webp")))
        assertTrue(!MirzaStickerPacks.image("big.webp", pictures.getValue("big.webp")))
    }

    @Test
    fun `a picture is made smaller only by halves that keep it at the cell's size or more`() {
        assertEquals(1, MirzaStickers.sample(256, 270))
        assertEquals(1, MirzaStickers.sample(512, 270))
        assertEquals(2, MirzaStickers.sample(512, 256))
        assertEquals(4, MirzaStickers.sample(512, 120))
        assertEquals(1, MirzaStickers.sample(512, 0))
    }

    // ---- The packs on the phone are read again when they change ----

    @Test
    fun `a pack that is installed or removed, or a switch that changes, is seen at the next read`() {
        val root = MirzaStickerPacks.root(context).apply { deleteRecursively() }
        fun ids() = MirzaStickers.packs(context).map { it.id }
        val before = ids()
        assertTrue("extra" !in before)
        val json = pack(1, item("a"), id = "extra")
        assertTrue(MirzaStickerPacks.install(root, "extra", mapOf("stickers.json" to json.toByteArray(), "a.webp" to webp(256, 256))))
        assertEquals("the new pack, without a new start", before + "extra", ids())
        assertEquals("/extra", MirzaStickers.packs(context).last().dir.removePrefix(root.path))
        // The server's switch: nothing while it is off, and all of it again after.
        MirzaPacks.settingsChanged(MirzaPackPolicy.Settings(MirzaPackPolicy.Settings.DEFAULTS.values + ("stickers" to false)), emptyMap())
        assertEquals(emptyList<String>(), ids())
        MirzaPacks.settingsChanged(MirzaPackPolicy.Settings.DEFAULTS, emptyMap())
        assertEquals(before + "extra", ids())
        // What was read stays as it was until something changes.
        setLoaded(emptyList())
        MirzaPacks.settingsChanged(MirzaPackPolicy.Settings.DEFAULTS, emptyMap())
        assertEquals("the same settings again: not read again", emptyList<String>(), ids())
        MirzaPacks.settingsChanged(MirzaPackPolicy.Settings(MirzaPackPolicy.Settings.DEFAULTS.values + ("swipe" to false)), emptyMap())
        assertEquals(before + "extra", ids())
        // The site took the pack back.
        MirzaStickerPacks.keepOnly(root, emptyMap())
        assertEquals(before, ids())
    }

    @Test
    fun `a pack that is not usable reads as nothing`() {
        assertNull(parse("not json"))
        assertNull(parse("""{"version":1,"items":[${item("a")}]}"""))
        assertNull(parse(pack(1, item("missing"))))
        assertNull(parse(pack(1, item("a"), id = "../x")))
    }

    @Test
    fun `a downloaded pack with a higher version replaces the bundled one, a lower or equal one does not`() {
        val bundled = parse(pack(2, item("a")))!!
        val newer = parse(pack(3, item("b")), dir = "/data/packs/sticker/iran")!!
        val older = parse(pack(1, item("b")), dir = "/data/packs/sticker/iran")!!
        val same = parse(pack(2, item("b")), dir = "/data/packs/sticker/iran")!!
        val other = parse(pack(1, item("b"), id = "more"), dir = "/data/packs/sticker/more")!!
        assertEquals(listOf(newer, other), MirzaStickers.merge(listOf(bundled), listOf(newer, other)))
        assertEquals(listOf(bundled), MirzaStickers.merge(listOf(bundled), listOf(older)))
        assertEquals(listOf(bundled), MirzaStickers.merge(listOf(bundled), listOf(same)))
    }

    @Test
    fun `groups come in the order food, place, art, culture, music`() {
        val p = parse(pack(1, item("a", tags = "\"music\""), item("b", tags = "\"x\",\"food\"")))!!
        assertEquals(listOf("خوراکی", "موسیقی"), MirzaStickers.grouped(listOf(p)).map { it.first })
    }

    // ---- The bundled pack ----

    private fun bundled(): MirzaStickers.Pack {
        val json = File(bundledDir, MirzaStickers.INDEX).readText()
        val raw = JSONObject(json).getJSONArray("items")
        val p = MirzaStickers.parse(json, bundledDir.path, fromAssets = false) { File(bundledDir, it).inputStream() }!!
        assertEquals("every entry is usable", raw.length(), p.items.size)
        return p
    }

    @Test
    fun `every bundled sticker has its picture, WebP, at most 60 KB, in a known group`() {
        val p = bundled()
        assertEquals("iran", p.id)
        assertTrue("50 to 70 stickers: ${p.items.size}", p.items.size in 50..70)
        val groups = MirzaStickers.GROUPS.map { it.first }
        for (item in p.items) {
            val file = File(bundledDir, item.file)
            // The app's own pictures are held to less than the rule allows: they are in every download of the app.
            assertTrue(item.file, file.isFile && file.length() in 1..60 * 1024L)
            assertEquals(item.file, "RIFF", file.readBytes().copyOfRange(0, 4).toString(Charsets.US_ASCII))
            assertTrue(item.id, item.tags.firstOrNull() in groups)
            assertTrue(item.fa, "\u0654" !in item.fa) // «ـه‌ی», never «ـهٔ»
        }
        // Nothing in the folder that the list does not name.
        assertEquals(p.items.map { it.file }.toSet() + MirzaStickers.INDEX, bundledDir.list()!!.toSet())
    }

    @Test
    fun `the owner's list is all there`() {
        val names = bundled().items.map { it.fa }.toSet()
        val required = listOf(
            "کباب کوبیده", "جوجه‌کباب", "کباب بختیاری", "قورمه‌سبزی", "قیمه", "فسنجان", "آبگوشت (دیزی)", "سبزی‌پلو با ماهی",
            "برج آزادی", "برج میلاد", "مجسمه‌ی میدان حر", "مجسمه‌ی مادر", "حرم امام رضا", "عالی‌قاپو", "سی‌وسه‌پل", "پل خواجو",
            "تخت جمشید", "زیگورات چغازنبیل", "بته‌جقه", "مقرنس", "خاتم‌کاری", "میناکاری", "فرش", "فرش‌بافی",
        )
        assertEquals(emptyList<String>(), required - names)
        assertTrue("a mosque", names.any { it.startsWith("مسجد") })
    }

    // ---- Sending ----

    private class ImageField(private val accept: Boolean) : android.view.inputmethod.BaseInputConnection(View(ApplicationProvider.getApplicationContext()), false) {
        val committed = mutableListOf<InputContentInfo>()
        val texts = mutableListOf<CharSequence>()
        override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean {
            committed += inputContentInfo
            return accept
        }
        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean { texts += text; return true }
    }

    private fun field(vararg mime: String) = EditorInfo().apply {
        packageName = "org.telegram.messenger"
        inputType = InputType.TYPE_CLASS_TEXT
        EditorInfoCompat.setContentMimeTypes(this, arrayOf(*mime))
    }

    @Test
    fun `a sticker goes in as a WebP picture where the field takes images, else to the share sheet, never as text`() {
        val p = bundled()
        val item = p.items.first()
        val made = mutableListOf<File>()
        val uriFor = { f: File -> made += f; Uri.parse("content://app.getmirza.keyboard.full/shared_media/${f.name}") }

        val takes = ImageField(accept = true)
        val shared = mutableListOf<Intent>()
        assertEquals(MirzaImageSend.Result.COMMITTED, MirzaStickers.send(context, field("image/*"), takes, p, item, uriFor) { shared += it; true })
        assertEquals("image/webp", takes.committed.single().description.getMimeType(0))
        assertTrue(shared.isEmpty())
        assertTrue(made.single().readBytes().contentEquals(File(bundledDir, item.file).readBytes()))
        assertEquals(File(context.filesDir, "media"), made.single().parentFile)

        val refuses = ImageField(accept = true)
        assertEquals(MirzaImageSend.Result.SHARED, MirzaStickers.send(context, field("image/png"), refuses, p, item, uriFor) { shared += it; true })
        assertTrue(refuses.committed.isEmpty())
        assertEquals(1, shared.size)
        assertTrue(takes.texts.isEmpty() && refuses.texts.isEmpty())
    }

    // ---- The page ----

    @Test
    fun `the Iranian tab shows its emoji, then the stickers by group, and a tap sends the sticker`() {
        MirzaEmoji::class.java.getDeclaredField("groups").apply { isAccessible = true }
            .set(MirzaEmoji, MirzaEmoji.parse(File("src/main/assets/emoji.tsv").readText()))
        val p = bundled()
        setLoaded(listOf(p))
        val picked = mutableListOf<String>()
        val picks = mutableListOf<String>()
        val panel = MirzaEmojiPanel(context, TopBarPalette.LIGHT, onEmoji = { picks += it }, onDelete = {}, onKeys = {}, onSticker = { _, item -> picked += item.id })
        FrameLayout(context).addView(panel.view)
        panel.show(800, 0)
        val list = findList(panel.view)
        // The lists load off the UI thread; then the Iranian tab is opened.
        repeat(300) {
            if (list.visibility != View.VISIBLE) {
                Thread.sleep(10)
                shadowOf(Looper.getMainLooper()).idle()
                findTab(panel.view, MirzaEmoji.IRANIAN).performClick()
            }
        }
        assertEquals(View.VISIBLE, list.visibility)

        val adapter = list.adapter
        val rows = (0 until adapter.count).map { adapter.getItem(it) }
        val emojiRows = rows.takeWhile { it is MirzaEmojiPanel.Row.Emoji }
        assertTrue("standard emoji first", emojiRows.isNotEmpty())
        assertEquals(MirzaStickers.GROUPS.map { it.second }, rows.filterIsInstance<MirzaEmojiPanel.Row.Heading>().map { it.label })

        val firstStickers = rows.indexOfFirst { it is MirzaEmojiPanel.Row.Stickers }
        val line = adapter.getView(firstStickers, null, list) as LinearLayout
        assertEquals(MirzaEmojiPanel.STICKER_COLUMNS, line.childCount)
        val cell = line.getChildAt(0) as ImageView
        // The picture is read off the UI thread: the cell is empty at first, and has it soon after.
        assertNull("not read on the UI thread", cell.drawable)
        repeat(300) { if (cell.drawable == null) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() } }
        assertNotNull(cell.drawable)
        // A cell that is given another sticker and then the first one again, before the other's picture is read,
        // keeps the first one's picture: the late one is not put in it.
        val first = (cell.drawable as android.graphics.drawable.BitmapDrawable).bitmap
        assertTrue(rows[firstStickers + 1] is MirzaEmojiPanel.Row.Stickers)
        adapter.getView(firstStickers + 1, line, list)
        assertNull("the other sticker's picture is not read yet", cell.drawable)
        adapter.getView(firstStickers, line, list)
        repeat(50) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
        assertSame(first, (cell.drawable as android.graphics.drawable.BitmapDrawable).bitmap)
        assertTrue(cell.performClick())
        assertEquals(listOf((rows[firstStickers] as MirzaEmojiPanel.Row.Stickers).items[0].second.id), picked)
        assertEquals((rows[firstStickers] as MirzaEmojiPanel.Row.Stickers).items[0].second.fa, cell.contentDescription)
        assertTrue("no text from a sticker", picks.isEmpty())
    }

    private fun findList(v: View): ListView = all(v).filterIsInstance<ListView>().single()
    private fun findTab(v: View, key: String): View = all(v).single { it.tag == key }
    private fun all(v: View): List<View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
}

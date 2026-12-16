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
    }

    private fun setLoaded(packs: List<MirzaStickers.Pack>?) =
        MirzaStickers::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(MirzaStickers, packs)

    private fun item(id: String, file: String = "$id.webp", fa: String = "نام $id", tags: String = "\"food\"") =
        """{"id":"$id","file":"$file","fa":"$fa","en":"$id","tags":[$tags]}"""

    private fun pack(version: Int, vararg items: String, id: String = "iran") =
        """{"id":"$id","version":$version,"title":{"fa":"ایرانی","en":"Iranian"},"items":[${items.joinToString(",")}]}"""

    private val sizes = mapOf("a.webp" to 1000L, "b.webp" to 2000L, "big.webp" to MirzaStickers.MAX_BYTES + 1, "empty.webp" to 0L)

    private fun parse(json: String, dir: String = "stickers/iran") = MirzaStickers.parse(json, dir, fromAssets = true) { sizes[it] }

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
    fun `bad entries, missing files and oversized files are left out, the rest stays`() {
        val p = parse(pack(1,
            item("a"),
            item("missing"), // no such file
            item("big"), // over 60 KB
            item("empty"), // zero bytes
            item("png", file = "a.png"), // not WebP
            item("escape", file = "../a.webp"), // outside the pack
            item("nofa", file = "b.webp", fa = ""), // no Persian name
            """{"id":"noFile","fa":"x"}""",
            "42",
            item("a", file = "b.webp"), // the same id again
        ))!!
        assertEquals(listOf("a"), p.items.map { it.id })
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
        val p = MirzaStickers.parse(json, bundledDir.path, fromAssets = false) { File(bundledDir, it).takeIf(File::isFile)?.length() }!!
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
            assertTrue(item.file, file.isFile && file.length() in 1..MirzaStickers.MAX_BYTES)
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
        assertNotNull(cell.drawable)
        assertTrue(cell.performClick())
        assertEquals(listOf((rows[firstStickers] as MirzaEmojiPanel.Row.Stickers).items[0].second.id), picked)
        assertEquals((rows[firstStickers] as MirzaEmojiPanel.Row.Stickers).items[0].second.fa, cell.contentDescription)
        assertTrue("no text from a sticker", picks.isEmpty())
    }

    private fun findList(v: View): ListView = all(v).filterIsInstance<ListView>().single()
    private fun findTab(v: View, key: String): View = all(v).single { it.tag == key }
    private fun all(v: View): List<View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
}

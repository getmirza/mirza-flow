package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.content.FileProvider
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.tr
import java.io.File
import java.io.InputStream
import org.json.JSONObject

/**
 * Image stickers (owner, 16 Dec 2026: an «ایرانی» set of Iranian food, places, crafts and music that Unicode has no
 * emoji for). A pack is a folder with `stickers.json` and its pictures: the bundled ones under assets/stickers/<id>/,
 * the downloaded ones from [MirzaStickerPacks]. A downloaded pack with the same id and a higher version replaces the
 * bundled one. The reader is strict: a bad entry, or one whose picture is missing or breaks the one rule for a
 * sticker's picture ([MirzaStickerPacks.image]: webp or png, at most 200 KB and 512 a side), is left out.
 */
object MirzaStickers {
    const val ASSET_DIR = "stickers"
    const val INDEX = "stickers.json"

    /** The picture's type, by its name ([MirzaStickerPacks.image] made sure the name is true). */
    fun mime(item: Item) = if (item.file.endsWith(".png")) "image/png" else "image/webp"

    /** The groups in the page's order, with their Persian headings. */
    val GROUPS = listOf("food" to "خوراکی", "place" to "جاها", "art" to "هنر", "culture" to "آیین‌ها", "music" to "موسیقی")

    private val GROUP_NAMES_EN = mapOf("food" to "Food", "place" to "Places", "art" to "Art", "culture" to "Customs", "music" to "Music")

    data class Item(val id: String, val file: String, val fa: String, val en: String, val tags: List<String>)

    /** [dir] is the pack's folder: an asset path when [fromAssets], else a file path. */
    data class Pack(val id: String, val version: Int, val titleFa: String, val items: List<Item>, val dir: String, val fromAssets: Boolean)

    /** Reads [json]; [open] opens a picture by its name (it throws when there is none). Null for a pack that is not usable. */
    fun parse(json: String, dir: String, fromAssets: Boolean, open: (String) -> InputStream): Pack? = runCatching {
        val root = JSONObject(json)
        val id = root.getString("id").takeIf(MirzaStickerPacks.id::matches) ?: return null
        val version = root.getInt("version")
        val titleFa = root.optJSONObject("title")?.optString("fa").orEmpty()
        val list = root.getJSONArray("items")
        val seen = HashSet<String>()
        val items = (0 until list.length()).mapNotNull { i ->
            runCatching {
                val o = list.getJSONObject(i)
                val tags = o.optJSONArray("tags")?.let { t -> (0 until t.length()).map { t.getString(it) } }.orEmpty()
                Item(o.getString("id"), o.getString("file"), o.getString("fa"), o.optString("en"), tags)
            }.getOrNull()?.takeIf { item ->
                item.fa.isNotBlank() && MirzaStickerPacks.image(item.file) { open(item.file) } && seen.add(item.id)
            }
        }
        Pack(id, version, titleFa, items, dir, fromAssets).takeIf { items.isNotEmpty() }
    }.getOrNull()

    /** One pack per id: a downloaded one wins over the bundled one when its version is higher. */
    fun merge(bundled: List<Pack>, downloaded: List<Pack>): List<Pack> {
        val byId = LinkedHashMap<String, Pack>()
        for (p in bundled) byId.merge(p.id, p) { a, b -> if (b.version > a.version) b else a }
        for (p in downloaded) byId.merge(p.id, p) { a, b -> if (b.version > a.version) b else a }
        return byId.values.toList()
    }

    /** The items of [packs] in the page's order of [GROUPS] (by their first known tag); an item in no group comes last. */
    fun grouped(packs: List<Pack>): List<Pair<String, List<Pair<Pack, Item>>>> {
        val all = packs.flatMap { p -> p.items.map { p to it } }
        val names = GROUPS.map { it.first }
        val groupOf = all.associateWith { (_, item) -> item.tags.firstOrNull { it in names } }
        return GROUPS.mapNotNull { (key, label) -> all.filter { groupOf[it] == key }.takeIf { it.isNotEmpty() }?.let { tr(label, GROUP_NAMES_EN.getValue(key)) to it } } +
            listOfNotNull(all.filter { groupOf[it] == null }.takeIf { it.isNotEmpty() }?.let { "" to it })
    }

    @Volatile private var loaded: List<Pack>? = null

    /** A sticker pack came or went, or the server's switches changed: the next [packs] reads the phone again. */
    fun changed() { loaded = null }

    /** The packs on the phone. Slow: not on the UI thread. */
    fun packs(context: Context): List<Pack> {
        // The server's emergency switch hides the stickers, bundled ones too.
        if (!RemoteFlags.on(RemoteFlags.STICKERS)) return emptyList()
        loaded?.let { return it }
        val assets = context.assets
        val bundled = runCatching { assets.list(ASSET_DIR).orEmpty().toList() }.getOrDefault(emptyList()).mapNotNull { name ->
            val dir = "$ASSET_DIR/$name"
            val json = runCatching { assets.open("$dir/$INDEX").bufferedReader().use { it.readText() } }.getOrNull() ?: return@mapNotNull null
            parse(json, dir, fromAssets = true) { file -> assets.open("$dir/$file") }
        }
        val downloaded = runCatching { MirzaStickerPacks.installedDirs(context) }.getOrDefault(emptyList()).mapNotNull { dir ->
            val json = runCatching { File(dir, INDEX).readText() }.getOrNull() ?: return@mapNotNull null
            parse(json, dir.path, fromAssets = false) { file -> File(dir, file).inputStream() }
        }
        return merge(bundled, downloaded).also { loaded = it }
    }

    fun open(context: Context, pack: Pack, item: Item): InputStream =
        if (pack.fromAssets) context.assets.open("${pack.dir}/${item.file}") else File(pack.dir, item.file).inputStream()

    /**
     * The picture for the page, made smaller while it is read so that it is not much more than [side] pixels a side;
     * null when it cannot be read. Slow: not on the UI thread.
     */
    fun bitmap(context: Context, pack: Pack, item: Item, side: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(context, pack, item).use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply { inSampleSize = sample(maxOf(bounds.outWidth, bounds.outHeight), side) }
        open(context, pack, item).use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()

    /** The largest halving (1, 2, 4, ...) that keeps a picture of [size] pixels at [side] pixels or more. */
    fun sample(size: Int, side: Int): Int {
        var n = 1
        while (side > 0 && size / (n * 2) >= side) n *= 2
        return n
    }

    /**
     * Sends the sticker the way a screenshot is sent ([MirzaImageSend]): image commit where the field takes WebP,
     * else the share sheet. Never text. The picture is copied once into the shared media folder (the FileProvider's).
     */
    fun send(
        context: Context,
        info: EditorInfo?,
        ic: InputConnection?,
        pack: Pack,
        item: Item,
        uriFor: (File) -> Uri? = { runCatching { FileProvider.getUriForFile(context, context.packageName, it) }.getOrNull() },
        share: ((android.content.Intent) -> Boolean)? = null,
    ): MirzaImageSend.Result {
        val file = File(File(context.filesDir, "media").apply { mkdirs() }, "sticker-${pack.id}-v${pack.version}-${item.file}")
        val ready = file.isFile || runCatching {
            val tmp = File(file.path + ".tmp")
            open(context, pack, item).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(file)
        }.getOrDefault(false)
        val uri = if (ready) uriFor(file) else null
        if (uri == null) return MirzaImageSend.Result.FAILED
        val label = tr("استیکر", "Sticker")
        val title = tr("فرستادن استیکر", "Send sticker")
        return if (share != null) MirzaImageSend.send(context, info, ic, uri, mime(item), label, title, share)
        else MirzaImageSend.send(context, info, ic, uri, mime(item), label, title)
    }
}

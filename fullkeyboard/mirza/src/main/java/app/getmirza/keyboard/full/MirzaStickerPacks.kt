package app.getmirza.keyboard.full

import android.content.Context
import app.getmirza.qalam.RemoteFlags
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Sticker packs that came from the site (keyboard/REMOTE_CONFIG.md). A pack is a folder, the same as a built-in one
 * in `assets/stickers/<id>/`:
 *
 *     stickers.json   {"id", "version", "title": {"fa", "en"}, "items": [{"id", "file", "fa", "en", "tags": [..]}]}
 *     <file>          one image per item: webp or png, at most 512x512 and 200 KB ([image], the one rule)
 *
 * It travels as one zip of these files (no folders), listed in the signed pack manifest with its size and SHA-256
 * ([MirzaPackSync]). The zip is read whole and checked before anything is written; a good pack is written beside its
 * place and renamed into `files/packs/sticker/<id>/`, so the panel never sees half a pack.
 */
object MirzaStickerPacks {
    const val MAX_PACK_BYTES = 8L shl 20
    const val MAX_IMAGE_BYTES = 200 * 1024
    const val MAX_SIDE = 512
    const val MAX_ITEMS = 200
    private const val MAX_JSON_BYTES = 64 * 1024
    private const val MAX_LABEL = 60
    private const val JSON = "stickers.json"
    val id = Regex("^[a-z0-9][a-z0-9_-]{0,39}$")
    private val image = Regex("^[a-z0-9][a-z0-9_-]{0,39}\\.(webp|png)$")

    fun root(context: Context) = File(context.filesDir, "packs/sticker")

    /**
     * The folders of the downloaded sticker packs, by name; each holds a checked `stickers.json` and its images. None
     * while the server's switch for stickers or for packs is off. Reads the folder list: not for the key path.
     */
    fun installedDirs(context: Context): List<File> =
        if (!RemoteFlags.on(RemoteFlags.STICKERS) || !MirzaPacks.settings.switch("packs")) emptyList() else dirs(root(context))

    internal fun dirs(root: File): List<File> =
        root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && File(it, JSON).isFile }?.sortedBy { it.name }.orEmpty()

    /** The version of the pack [id] on the phone; 0 when it is not there. */
    internal fun version(root: File, id: String): Int =
        runCatching { JSONObject(File(File(root, id), JSON).readText()).getInt("version") }.getOrDefault(0)

    /**
     * The files of the pack [id], [version] in [zip], by name, or null when it is not a good pack: a file that is not
     * `stickers.json` or an item's image, a name twice, an image no item names, a missing image, an image that is not
     * the webp or png its name says or is over the limits, or a `stickers.json` of another shape, id or version.
     */
    internal fun read(zip: ByteArray, id: String, version: Int): Map<String, ByteArray>? = runCatching {
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(zip.inputStream()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory || (name != JSON && !image.matches(name)) || name in files || files.size > MAX_ITEMS) return null
                val limit = if (name == JSON) MAX_JSON_BYTES else MAX_IMAGE_BYTES
                // One byte more than the limit is asked for: a longer file is refused, whatever the zip says its size is.
                val buffer = ByteArray(limit + 1)
                var size = 0
                while (size < buffer.size) {
                    val n = input.read(buffer, size, buffer.size - size)
                    if (n < 0) break
                    size += n
                }
                total += size
                if (size > limit || total > MAX_PACK_BYTES) return null
                files[name] = buffer.copyOf(size)
            }
        }
        val json = JSONObject(String(files[JSON] ?: return null, Charsets.UTF_8))
        fun label(o: JSONObject, key: String, empty: Boolean) = (o.get(key) as String).also { check(it.length <= MAX_LABEL && (empty || it.isNotBlank())) }
        check(json.get("id") == id && json.get("version") == version)
        val title = json.get("title") as JSONObject
        label(title, "fa", false); label(title, "en", false)
        val items = json.get("items") as JSONArray
        check(items.length() in 1..MAX_ITEMS)
        val ids = HashSet<String>()
        val named = HashSet<String>()
        for (i in 0 until items.length()) {
            val item = items.get(i) as JSONObject
            check(ids.add((item.get("id") as String).also { check(MirzaStickerPacks.id.matches(it)) }))
            val file = item.get("file") as String
            check(named.add(file))
            check(image(file, files[file] ?: return null))
            label(item, "fa", true); label(item, "en", true)
            if (item.has("tags")) (item.get("tags") as JSONArray).let { tags ->
                check(tags.length() <= 16)
                for (t in 0 until tags.length()) check((tags.get(t) as String).length <= MAX_LABEL)
            }
        }
        if (named != files.keys - JSON) return null
        files
    }.getOrNull()

    /**
     * The one rule for a sticker's picture, bundled or downloaded: [name] is a plain `.webp` or `.png` name, and
     * [bytes] are an image of that kind, at most [MAX_IMAGE_BYTES] and [MAX_SIDE] a side.
     */
    fun image(name: String, bytes: ByteArray): Boolean {
        if (!image.matches(name) || bytes.size > MAX_IMAGE_BYTES) return false
        val (w, h) = size(bytes, name.substringAfterLast('.')) ?: return false
        return w in 1..MAX_SIDE && h in 1..MAX_SIDE
    }

    /** [image] for a picture that is read now: no more of it than the rule allows is read. False too when there is none. */
    fun image(name: String, open: () -> InputStream): Boolean = runCatching {
        val buffer = ByteArray(MAX_IMAGE_BYTES + 1)
        var size = 0
        open().use { input ->
            while (size < buffer.size) {
                val n = input.read(buffer, size, buffer.size - size)
                if (n < 0) break
                size += n
            }
        }
        image(name, buffer.copyOf(size))
    }.getOrDefault(false)

    /**
     * Width and height of a png or webp image as its header says, or null when [bytes] are not an image of [type].
     * Read from the first bytes only: nothing is decoded here.
     */
    internal fun size(bytes: ByteArray, type: String): Pair<Int, Int>? {
        fun u(i: Int) = bytes[i].toInt() and 0xff
        fun tag(at: Int, s: String) = bytes.size >= at + s.length && s.indices.all { u(at + it) == s[it].code }
        if (type == "png") {
            if (bytes.size < 24 || u(0) != 0x89 || !tag(1, "PNG\r\n\u001a\n") || !tag(12, "IHDR")) return null
            fun be(at: Int) = (u(at) shl 24) or (u(at + 1) shl 16) or (u(at + 2) shl 8) or u(at + 3)
            return be(16) to be(20)
        }
        if (type != "webp" || bytes.size < 30 || !tag(0, "RIFF") || !tag(8, "WEBP")) return null
        return when {
            // Lossy: a 3-byte frame tag, the start code 9d 01 2a, then 14 bits of width and of height.
            tag(12, "VP8 ") -> if (u(23) != 0x9d || u(24) != 0x01 || u(25) != 0x2a) null else
                ((u(26) or (u(27) shl 8)) and 0x3fff) to ((u(28) or (u(29) shl 8)) and 0x3fff)
            // Lossless: the byte 2f, then 14 bits of width - 1 and 14 of height - 1.
            tag(12, "VP8L") -> if (u(20) != 0x2f) null else {
                val b = u(21) or (u(22) shl 8) or (u(23) shl 16) or (u(24) shl 24)
                ((b and 0x3fff) + 1) to (((b ushr 14) and 0x3fff) + 1)
            }
            // Extended: 4 bytes of flags, then 24 bits of width - 1 and 24 of height - 1.
            tag(12, "VP8X") -> ((u(24) or (u(25) shl 8) or (u(26) shl 16)) + 1) to ((u(27) or (u(28) shl 8) or (u(29) shl 16)) + 1)
            else -> null
        }
    }

    /**
     * Puts the checked [files] of the pack [id] ([read]) in its place under [root]. False (and the pack that was
     * there stays) when they cannot be written: tried again at the next look.
     */
    @Synchronized internal fun install(root: File, id: String, files: Map<String, ByteArray>): Boolean {
        if (!this.id.matches(id)) return false
        val tmp = File(root, ".new-$id")
        val old = File(root, ".old-$id")
        val place = File(root, id)
        return runCatching {
            tmp.deleteRecursively()
            old.deleteRecursively()
            if (!tmp.mkdirs()) throw IOException("sticker folder")
            for ((name, bytes) in files) FileOutputStream(File(tmp, name)).use { it.write(bytes); it.fd.sync() }
            if (place.exists() && !place.renameTo(old)) throw IOException("sticker rename")
            if (!tmp.renameTo(place)) { old.renameTo(place); throw IOException("sticker rename") }
            old.deleteRecursively()
        }.onFailure { tmp.deleteRecursively() }.isSuccess.also { if (it) MirzaStickers.changed() }
    }

    /**
     * The site lists only [listed] now (version by id): a downloaded pack it no longer lists, or lists in a lower
     * version (taken back), is removed, and so is what an unfinished install left.
     */
    @Synchronized internal fun keepOnly(root: File, listed: Map<String, Int>) {
        val gone = root.listFiles()?.filter { (listed[it.name] ?: 0) < version(root, it.name).coerceAtLeast(1) }.orEmpty()
        gone.forEach { it.deleteRecursively() }
        if (gone.isNotEmpty()) MirzaStickers.changed()
    }
}

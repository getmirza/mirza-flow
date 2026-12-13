package app.getmirza.qalam

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * One captured page: the photo exactly as taken, and what the user decided about it.
 * [corners] are the page's corners now (null: none found); [autoCorners] what the finder found,
 * for «خودکار» in the corner screen; [rotation] turns the flat page clockwise (0, 90, 180, 270).
 */
class ScanPage(
    val name: String,
    val photo: File,
    val corners: List<PagePoint>?,
    val autoCorners: List<PagePoint>?,
    val rotation: Int,
    val fromGallery: Boolean,
    /** The bow of the top and bottom edges, in the same pixels as [corners]; the user sets it. */
    val bend: PageCorners.Bend = PageCorners.Bend.NONE,
    /** «صاف‌کردن خودکار خمیدگی» for this page ([PageUnwarp]); on until the user switches it off. */
    val unwarp: Boolean = true,
)

/** How the pages look on screen and in the PDF. Text reading always gets the colour page. */
enum class ScanFilter(private val fa: String, private val en: String) {
    ORIGINAL("اصلی", "Original"), CLEAN("رنگی تمیز", "Clean colour"), GRAY("خاکستری", "Grey"), BLACK_WHITE("سیاه‌وسفید", "Black & white");

    /** The name in the app's language. */
    val label: String get() = tr(fa, en)
}

/**
 * The pages of one scan, kept on disk from the moment each photo is taken, so a closed app, a crash or
 * a phone restart never loses them. Folder `files/scan/<id>/`: `page-01.jpg` + `page-01.json`, …, and
 * `scan.json` with the page order and the filter.
 *
 * Corners are in the pixels of the photo turned upright (its EXIF rotation applied). Pages are only
 * deleted by [deletePage], [replacePage] and [discard], which the screens call after the user says so.
 */
class ScanSession private constructor(val dir: File) {
    val id: String get() = dir.name

    /** Pages in the user's order. */
    fun pages(): List<ScanPage> {
        val all = dir.listFiles { f -> f.name.matches(PAGE_JSON) }.orEmpty().sortedBy { it.name }.mapNotNull(::readPage)
        val order = readState().optJSONArray("order")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
        val byName = all.associateBy { it.name }
        val ordered = order.mapNotNull { byName[it] }
        return ordered + all.filter { it.name !in order } // a page added since the order was saved goes last
    }

    var filter: ScanFilter
        get() = runCatching { ScanFilter.valueOf(readState().optString("filter")) }.getOrDefault(ScanFilter.CLEAN)
        set(value) = writeState(readState().put("filter", value.name))

    /** Where the next photo goes; call [addPage] once it is written there. */
    fun nextPhotoFile(): File = File(dir, "page-%02d.jpg".format(nextNumber()))

    /** Records a photo already written to [photo] (inside this session) with the corners found on it. */
    fun addPage(photo: File, corners: List<PagePoint>?, fromGallery: Boolean = false): ScanPage {
        require(photo.parentFile == dir) { "the photo must live in the session folder" }
        val o = JSONObject().put("photo", photo.name).put("gallery", fromGallery).put("taken_ms", System.currentTimeMillis())
        if (corners != null) {
            o.put("corners", cornersJson(corners))
            o.put("auto_corners", cornersJson(corners))
        }
        val name = photo.name.removeSuffix(".jpg")
        atomicWrite(File(dir, "$name.json"), o.toString())
        return readPage(File(dir, "$name.json"))!!
    }

    fun setCorners(name: String, corners: List<PagePoint>, bend: PageCorners.Bend = PageCorners.Bend.NONE) = updatePage(name) {
        it.put("corners", cornersJson(corners))
        it.put("bend", JSONArray().apply { listOf(bend.top.x, bend.top.y, bend.bottom.x, bend.bottom.y).forEach { v -> put(v.toDouble()) } })
    }

    fun setUnwarp(name: String, on: Boolean) = updatePage(name) { it.put("unwarp", on) }

    /** Turns the page a quarter clockwise. */
    fun rotate(name: String) = updatePage(name) { it.put("rotation", (it.optInt("rotation") + 90) % 360) }

    /** Puts the pages in this order (names from [pages]). */
    fun setOrder(names: List<String>) = writeState(readState().put("order", JSONArray(names)))

    /** Deletes one page (after the user confirmed). */
    fun deletePage(name: String) {
        val page = pages().firstOrNull { it.name == name } ?: return
        setOrder(pages().map { it.name } - name)
        File(dir, "$name.json").delete()
        page.photo.delete()
    }

    /** «عکس دوباره»: [fresh] takes the place of [old]; the old photo goes only once the new one is recorded. */
    fun replacePage(old: String, fresh: ScanPage) {
        val names = pages().map { it.name }.filter { it != fresh.name }
        val at = names.indexOf(old)
        if (at < 0) return
        setOrder(names.toMutableList().apply { set(at, fresh.name) })
        val oldPhoto = File(dir, "$old.jpg")
        File(dir, "$old.json").delete()
        oldPhoto.delete()
    }

    /** Throws the pages away. Only after the user confirmed. */
    fun discard() {
        dir.deleteRecursively()
    }

    private fun readPage(json: File): ScanPage? = runCatching {
        val o = JSONObject(json.readText())
        val photo = File(dir, o.getString("photo"))
        if (!photo.isFile) return@runCatching null
        ScanPage(
            name = json.name.removeSuffix(".json"),
            photo = photo,
            corners = o.optJSONArray("corners")?.let(::readCorners),
            autoCorners = o.optJSONArray("auto_corners")?.let(::readCorners),
            rotation = o.optInt("rotation"),
            fromGallery = o.optBoolean("gallery"),
            bend = o.optJSONArray("bend")?.takeIf { it.length() == 4 }?.let { a ->
                PageCorners.Bend(PagePoint(a.getDouble(0).toFloat(), a.getDouble(1).toFloat()), PagePoint(a.getDouble(2).toFloat(), a.getDouble(3).toFloat()))
            } ?: PageCorners.Bend.NONE,
            unwarp = o.optBoolean("unwarp", true),
        )
    }.getOrNull()

    private fun updatePage(name: String, change: (JSONObject) -> Unit) {
        val file = File(dir, "$name.json")
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        change(o)
        atomicWrite(file, o.toString())
    }

    private fun readState(): JSONObject = runCatching { JSONObject(File(dir, STATE).readText()) }.getOrDefault(JSONObject())

    private fun writeState(o: JSONObject) = atomicWrite(File(dir, STATE), o.toString())

    /** Write next to it, then rename: a half-written file never exists. */
    private fun atomicWrite(file: File, text: String) {
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(text)
        check(tmp.renameTo(file)) { "could not save ${file.name}" }
    }

    private fun nextNumber(): Int {
        val used = dir.listFiles().orEmpty().mapNotNull { PAGE_NUMBER.find(it.name)?.groupValues?.get(1)?.toInt() }
        return (used.maxOrNull() ?: 0) + 1
    }

    companion object {
        private const val STATE = "scan.json"
        private val PAGE_JSON = Regex("""page-\d+\.json""")
        private val PAGE_NUMBER = Regex("""^page-(\d+)\.""")

        /** The unfinished scan if there is one (so its pages come back), else a new one. */
        fun openOrContinue(root: File, now: Long = System.currentTimeMillis()): ScanSession {
            // Scans closed before any photo leave an empty folder; only completely empty ones go.
            root.listFiles { f -> f.isDirectory && f.name.startsWith("scan-") && f.list().isNullOrEmpty() }.orEmpty().forEach { it.delete() }
            unfinished(root)?.let { return it }
            val dir = File(root, "scan-$now")
            dir.mkdirs()
            return ScanSession(dir)
        }

        /** The scan in [dir] (from another screen). */
        fun at(dir: File): ScanSession = ScanSession(dir)

        /** The newest scan that still has pages, or null. */
        fun unfinished(root: File): ScanSession? =
            root.listFiles { f -> f.isDirectory && f.name.startsWith("scan-") }.orEmpty()
                .sortedByDescending { it.name }
                .map { ScanSession(it) }
                .firstOrNull { it.pages().isNotEmpty() }

        private fun cornersJson(corners: List<PagePoint>) = JSONArray().apply { corners.forEach { put(it.x.toDouble()); put(it.y.toDouble()) } }

        private fun readCorners(a: JSONArray): List<PagePoint>? =
            if (a.length() != 8) null else List(4) { PagePoint(a.getDouble(2 * it).toFloat(), a.getDouble(2 * it + 1).toFloat()) }
    }
}

package app.getmirza.qalam

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** One captured page: the photo exactly as taken, and the page's corners on it (null: none found). */
class ScanPage(val photo: File, val corners: List<PagePoint>?, val fromGallery: Boolean)

/**
 * The pages of one scan, kept on disk from the moment each photo is taken, so a closed app, a crash or
 * a phone restart never loses them. Folder `files/scan/<id>/`: `page-01.jpg` + `page-01.json`, …
 *
 * Corners are in the pixels of the photo turned upright (its EXIF rotation applied). Pages are only
 * deleted by [discard], which the screen calls after the user says so.
 */
class ScanSession private constructor(val dir: File) {
    val id: String get() = dir.name

    fun pages(): List<ScanPage> = dir.listFiles { f -> f.name.matches(PAGE_JSON) }.orEmpty().sortedBy { it.name }.mapNotNull { json ->
        runCatching {
            val o = JSONObject(json.readText())
            val photo = File(dir, o.getString("photo"))
            if (!photo.isFile) return@runCatching null
            ScanPage(photo, o.optJSONArray("corners")?.let(::readCorners), o.optBoolean("gallery"))
        }.getOrNull()
    }

    /** Where the next photo goes; call [addPage] once it is written there. */
    fun nextPhotoFile(): File = File(dir, "page-%02d.jpg".format(nextNumber()))

    /** Records a photo already written to [photo] (inside this session) with the corners found on it. */
    fun addPage(photo: File, corners: List<PagePoint>?, fromGallery: Boolean = false): ScanPage {
        require(photo.parentFile == dir) { "the photo must live in the session folder" }
        val o = JSONObject().put("photo", photo.name).put("gallery", fromGallery).put("taken_ms", System.currentTimeMillis())
        if (corners != null) o.put("corners", JSONArray().apply { corners.forEach { put(it.x.toDouble()); put(it.y.toDouble()) } })
        // Write next to it, then rename: a half-written page file never exists.
        val json = File(dir, photo.name.removeSuffix(".jpg") + ".json")
        val tmp = File(dir, json.name + ".tmp")
        tmp.writeText(o.toString())
        check(tmp.renameTo(json)) { "could not save page ${json.name}" }
        return ScanPage(photo, corners, fromGallery)
    }

    /** Throws the pages away. Only after the user confirmed. */
    fun discard() {
        dir.deleteRecursively()
    }

    private fun nextNumber(): Int {
        val used = dir.listFiles().orEmpty().mapNotNull { PAGE_NUMBER.find(it.name)?.groupValues?.get(1)?.toInt() }
        return (used.maxOrNull() ?: 0) + 1
    }

    companion object {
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

        /** The newest scan that still has pages, or null. */
        fun unfinished(root: File): ScanSession? =
            root.listFiles { f -> f.isDirectory && f.name.startsWith("scan-") }.orEmpty()
                .sortedByDescending { it.name }
                .map { ScanSession(it) }
                .firstOrNull { it.pages().isNotEmpty() }

        private fun readCorners(a: JSONArray): List<PagePoint>? =
            if (a.length() != 8) null else List(4) { PagePoint(a.getDouble(2 * it).toFloat(), a.getDouble(2 * it + 1).toFloat()) }
    }
}

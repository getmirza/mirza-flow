package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * «ذخیره» of a scan (plan §5.12 step 3–4): one document in Files, beside the recordings.
 *
 * - `Documents/میرزا قلم/<title>.pdf`: the pages with the chosen filter.
 * - `Documents/میرزا قلم/<title>/صفحه N.jpg`: every page flat, in colour, at full quality.
 * - The colour pages (never the filtered ones: a filter throws away detail) go to the server for their
 *   Markdown text through the same path as a picked PDF ([Sources.addScan]); offline or signed out, it waits.
 *
 * The scan's raw photos are thrown away only after all of this is saved. If anything fails, what was
 * already written is removed again and the scan stays as it was, so the user can simply try again.
 */
object ScanSaver {
    /** Pages are kept at most this many pixels on the long side: sharp for reading, not huge. */
    private const val MAX_SIDE = 3200

    /** The saved document, and how many pages the bend model failed on just now (they were saved with the plain cut). */
    class Saved(val item: SourceItem, val notUnbent: Int)

    /** Blocks for a few seconds per page: call off the main thread. */
    fun save(context: Context, session: ScanSession, jalali: Boolean): Saved {
        val pages = session.pages()
        require(pages.isNotEmpty()) { "nothing to save" }
        val filter = session.filter
        val title = Dates.documentName(Dates.now(), jalali)
        val fileBase = TranscriptDoc.safeName(title)
        val written = ArrayList<Uri>()
        try {
            val colour = ArrayList<PdfImagePage>()
            val shown = ArrayList<PdfImagePage>()
            var notUnbent = 0
            pages.forEachIndexed { i, page ->
                val flat = flatPage(context, page) { notUnbent++ } ?: throw IOException("page ${i + 1} could not be read")
                val colourJpeg = jpeg(flat, 90)
                colour += PdfImagePage(colourJpeg, flat.width, flat.height)
                written += publish(context, "${RecordingLibrary.APP_FOLDER}/$fileBase/", tr("صفحه ${i + 1}.jpg", "Page ${i + 1}.jpg"), "image/jpeg", colourJpeg)
                shown += if (filter == ScanFilter.ORIGINAL) colour.last() else {
                    val look = filtered(flat, filter)
                    PdfImagePage(jpeg(look, 85), look.width, look.height).also { look.recycle() }
                }
                flat.recycle()
            }
            val pdf = publish(context, "${RecordingLibrary.APP_FOLDER}/", "$fileBase.pdf", "application/pdf", PdfPages.bytes(shown))
            written += pdf

            // For reading: one page goes as a picture, more pages as one PDF.
            val sources = Sources.get(context)
            val single = colour.size == 1
            val readFile = sources.scanReadFile(if (single) "jpg" else "pdf")
            readFile.writeBytes(if (single) colour[0].jpeg else PdfPages.bytes(colour))
            val item = sources.addScan(title, readFile, if (single) "image/jpeg" else "application/pdf",
                pdf.toString(), written.dropLast(1).map { it.toString() }, pages.size)
            Monitoring.event("scan_saved", mapOf("pages" to pages.size, "filter" to filter.name.lowercase(), "pdf_kb" to shown.sumOf { it.jpeg.size } / 1024, "not_unbent" to notUnbent))
            session.discard()
            return Saved(item, notUnbent)
        } catch (e: Exception) {
            written.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
            Report.problem("scan_save_failed", e.message ?: e::class.java.simpleName, e, mapOf("pages" to pages.size.toString()))
            throw e
        }
    }

    /** The page cut out, flat and turned, from the full photo. */
    private fun flatPage(context: Context, page: ScanPage, unbendFailed: () -> Unit): Bitmap? {
        // A page the bend model draws is at most [PageUnwarp.MAX_SIDE] long: its photo is read no larger than that needs.
        val unbend = PageUnwarp.applies(context, page, unbendFailed)
        val upright = ScanPhotos.loadUpright(page.photo, if (unbend) PageUnwarp.MAX_SIDE else MAX_SIDE) ?: return null
        val scale = upright.bitmap.width.toFloat() / upright.fullWidth
        val corners = page.corners?.map { PagePoint(it.x * scale, it.y * scale) }
        val cut = if (corners != null) {
            (PageUnwarp.flatten(context, page, upright.bitmap, scale, unbendFailed) ?: PageFlattener.flatten(upright.bitmap, corners, page.bend.scaled(scale)))
                .also { upright.bitmap.recycle() }
        } else upright.bitmap
        if (page.rotation == 0) return cut
        return Bitmap.createBitmap(cut, 0, 0, cut.width, cut.height, Matrix().apply { postRotate(page.rotation.toFloat()) }, true)
            .also { if (it !== cut) cut.recycle() }
    }

    /** The page with its filter painted in, for the PDF. */
    private fun filtered(page: Bitmap, filter: ScanFilter): Bitmap {
        val out = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ScanFilters.matrix(filter, ScanPhotos.paperColour(page)))
        }
        Canvas(out).drawBitmap(page, 0f, 0f, paint)
        return out
    }

    private fun jpeg(bitmap: Bitmap, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    /**
     * Writes a file into `Documents/<folder>` through MediaStore (no storage permission), hidden from other apps
     * until it is complete. Returns its Uri.
     */
    private fun publish(context: Context, folder: String, name: String, mime: String, bytes: ByteArray): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
            put(MediaStore.Files.FileColumns.MIME_TYPE, mime)
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/$folder")
            put(MediaStore.Files.FileColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("could not create $name")
        try {
            resolver.openOutputStream(uri, "w")?.use { it.write(bytes) } ?: throw IOException("could not write $name")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Files.FileColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }
}

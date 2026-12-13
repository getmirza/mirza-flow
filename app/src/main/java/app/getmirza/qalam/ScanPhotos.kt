package app.getmirza.qalam

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File

/** Reading scan photos from disk: turned upright, shrunk for work, and small previews. */
object ScanPhotos {
    /** A photo turned upright and shrunk, plus the size of the full upright photo. */
    class Upright(val bitmap: Bitmap, val fullWidth: Int, val fullHeight: Int)

    /** Decodes [file] with its EXIF rotation applied and its long side at most about [maxSide] pixels. */
    fun loadUpright(file: File, maxSide: Int): Upright? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val raw = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val degrees = runCatching {
            ExifInterface(file.path).rotationDegrees
        }.getOrDefault(0)
        val upright = if (degrees == 0) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        if (upright !== raw) raw.recycle() // a 24 MP photo is 96 MB; not twice
        val turned = degrees == 90 || degrees == 270
        return Upright(
            upright,
            if (turned) bounds.outHeight else bounds.outWidth,
            if (turned) bounds.outWidth else bounds.outHeight,
        )
    }

    /** A small preview of the page: cut out and flat when its corners are known, else the whole photo. */
    fun thumbnail(photo: Bitmap, corners: List<PagePoint>?, heightPx: Int): Bitmap {
        val page = if (corners != null) PageFlattener.flatten(photo, corners) else photo
        val width = (page.width * heightPx.toFloat() / page.height).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(page, width, heightPx, true)
    }

    /** The paper's colour on a flat page, from a grid of samples away from its edges (see [ScanFilters.paperColour]). */
    fun paperColour(page: Bitmap): FloatArray {
        val n = 24
        val r = IntArray(n * n)
        val g = IntArray(n * n)
        val b = IntArray(n * n)
        for (y in 0 until n) for (x in 0 until n) {
            val c = page.getPixel((page.width * (0.05f + 0.9f * x / (n - 1))).toInt().coerceIn(0, page.width - 1),
                (page.height * (0.05f + 0.9f * y / (n - 1))).toInt().coerceIn(0, page.height - 1))
            r[y * n + x] = android.graphics.Color.red(c)
            g[y * n + x] = android.graphics.Color.green(c)
            b[y * n + x] = android.graphics.Color.blue(c)
        }
        return ScanFilters.paperColour(r, g, b)
    }

    /** Copies a picked picture into [dest] byte for byte (its EXIF rotation stays with it). */
    fun copy(resolver: ContentResolver, uri: Uri, dest: File): Boolean = runCatching {
        val tmp = File(dest.parentFile, dest.name + ".part")
        resolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(dest)
    }.getOrDefault(false)

    private val ExifInterface.rotationDegrees: Int
        get() = when (getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
}

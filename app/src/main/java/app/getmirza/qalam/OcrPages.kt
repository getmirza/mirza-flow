package app.getmirza.qalam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.ParcelFileDescriptor
import java.io.File
import kotlin.math.max

/** The pages of a picture or a PDF as pixels for [BinaOcr], and when the phone should read instead of the server. */
object OcrPages {
    private const val MAX_SIDE = 2600

    fun canRead(mime: String?): Boolean = mime != null && (mime.startsWith("image/") || mime == "application/pdf")

    /** Whether the phone is on a network at all. Not Android's "validated": that check can fail where Mirza is reachable. */
    fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    /** Calls [page] for each page in turn, from [from]; one page's picture is in memory at a time. Returns the page count. */
    fun forEach(file: File, mime: String, from: (Int) -> Boolean, page: (index: Int, count: Int, pixels: () -> Pixels) -> Unit): Int {
        if (mime != "application/pdf") {
            if (from(0)) page(0, 1) { picture(file) }
            return 1
        }
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pdf ->
                for (i in 0 until pdf.pageCount) {
                    if (!from(i)) continue
                    page(i, pdf.pageCount) {
                        pdf.openPage(i).use { p ->
                            // 200 dots per inch, as the reference code renders, within the size limit.
                            val scale = minOf(200f / 72f, MAX_SIDE.toFloat() / max(p.width, p.height))
                            val bitmap = Bitmap.createBitmap(max(1, (p.width * scale).toInt()), max(1, (p.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            pixels(bitmap)
                        }
                    }
                }
                return pdf.pageCount
            }
        }
    }

    private fun picture(file: File): Pixels = pixels(bitmap(file, MAX_SIDE))

    /** The whole of a picture's sampling: halves while the longest side still reaches [maxSide]. */
    fun sample(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** A picture file upright, on white, its longest side at most [maxSide]; the page viewer shows the same. */
    fun bitmap(file: File, maxSide: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight, maxSide) })
            ?: throw java.io.IOException("not a readable picture")
        // Sampling halves only: bring what is left down to the limit, or a large scan runs out of memory every time.
        val longest = max(bitmap.width, bitmap.height)
        if (longest > maxSide) {
            val k = maxSide.toFloat() / longest
            val smaller = Bitmap.createScaledBitmap(bitmap, max(1, (bitmap.width * k).toInt()), max(1, (bitmap.height * k).toInt()), true)
            if (smaller !== bitmap) bitmap.recycle()
            bitmap = smaller
        }
        // A camera photo is often stored sideways with a note of how to turn it.
        val degrees = runCatching {
            when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (degrees != 0f) {
            val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
            if (turned !== bitmap) bitmap.recycle()
            bitmap = turned
        }
        // See-through parts read as white paper.
        if (bitmap.hasAlpha()) {
            val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
            bitmap.recycle()
            bitmap = flat
        }
        return bitmap
    }

    private fun pixels(bitmap: Bitmap): Pixels {
        val out = Pixels(bitmap.width, bitmap.height, 3)
        val row = IntArray(bitmap.width)
        var n = 0
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (p in row) {
                out.data[n++] = (p shr 16).toByte()
                out.data[n++] = (p shr 8).toByte()
                out.data[n++] = p.toByte()
            }
        }
        bitmap.recycle()
        return out
    }
}

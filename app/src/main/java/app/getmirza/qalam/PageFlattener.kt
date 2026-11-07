package app.getmirza.qalam

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint

/** Cuts the page out of a photo and makes it a straight rectangle, with Android's own drawing tools. */
object PageFlattener {
    /** [corners] are top-left, top-right, bottom-right, bottom-left in [photo]'s pixels. */
    fun flatten(photo: Bitmap, corners: List<PagePoint>): Bitmap {
        val (width, height) = PageCorners.flatSize(corners)
        val from = FloatArray(8) { if (it % 2 == 0) corners[it / 2].x else corners[it / 2].y }
        val w = (width - 1).toFloat()
        val h = (height - 1).toFloat()
        val to = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
        // The matrix that moves each corner of the page to a corner of the rectangle.
        val matrix = Matrix().apply { setPolyToPoly(from, 0, to, 0, 4) }
        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(page).drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return page
    }
}

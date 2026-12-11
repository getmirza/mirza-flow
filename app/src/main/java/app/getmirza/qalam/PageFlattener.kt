package app.getmirza.qalam

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader

/** Cuts the page out of a photo and makes it a straight rectangle, with Android's own drawing tools. */
object PageFlattener {
    /** [corners] are top-left, top-right, bottom-right, bottom-left in [photo]'s pixels. */
    fun flatten(photo: Bitmap, corners: List<PagePoint>, bend: PageCorners.Bend = PageCorners.Bend.NONE): Bitmap {
        if (!bend.isFlat) return unbend(photo, corners, bend)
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

    /** Bent paper: the page is a fine grid, each knot of it taken from its place on the photo. */
    private fun unbend(photo: Bitmap, corners: List<PagePoint>, bend: PageCorners.Bend): Bitmap {
        val columns = 48
        val rows = 32
        val (size, us) = PageCorners.bentColumns(corners, bend, columns)
        val (width, height) = size
        val count = (columns + 1) * (rows + 1)
        val to = FloatArray(count * 2)
        val from = FloatArray(count * 2)
        var at = 0
        for (r in 0..rows) for (c in 0..columns) {
            val source = PageCorners.bentPoint(corners, bend, us[c], r.toFloat() / rows)
            to[at] = width * c.toFloat() / columns
            to[at + 1] = height * r.toFloat() / rows
            from[at] = source.x
            from[at + 1] = source.y
            at += 2
        }
        val triangles = ShortArray(columns * rows * 6)
        var t = 0
        for (r in 0 until rows) for (c in 0 until columns) {
            val a = r * (columns + 1) + c
            val b = a + columns + 1
            intArrayOf(a, a + 1, b, a + 1, b + 1, b).forEach { triangles[t++] = it.toShort() }
        }
        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(page).drawVertices(Canvas.VertexMode.TRIANGLES, to.size, to, 0, from, 0, null, 0, triangles, 0, triangles.size, paint)
        return page
    }
}

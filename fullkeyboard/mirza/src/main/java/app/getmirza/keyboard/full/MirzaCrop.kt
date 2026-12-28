package app.getmirza.keyboard.full

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr
import java.io.File

/**
 * The crop box (spec ک۷): four corners, each a fraction of the picture's width and height (0..1). Plain Kotlin:
 * MirzaCropTest. A corner moves within the picture and never closer than [MIN] to the opposite side.
 */
data class CropBox(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    enum class Corner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

    /** The pixels of a [width]×[height] picture inside the box: left, top, width, height (at least 1×1). */
    data class Pixels(val x: Int, val y: Int, val width: Int, val height: Int)

    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f

    /** The corner nearest to the point ([x], [y]), as fractions; the point is scaled by [aspect] (width / height). */
    fun nearest(x: Float, y: Float, aspect: Float = 1f): Corner = Corner.values().minBy {
        val (cx, cy) = point(it)
        val dx = (cx - x) * aspect
        val dy = cy - y
        dx * dx + dy * dy
    }

    fun point(corner: Corner): Pair<Float, Float> = when (corner) {
        Corner.TOP_LEFT -> left to top
        Corner.TOP_RIGHT -> right to top
        Corner.BOTTOM_LEFT -> left to bottom
        Corner.BOTTOM_RIGHT -> right to bottom
    }

    /** [corner] moved to ([x], [y]), kept inside the picture and at least [MIN] from the opposite sides. */
    fun move(corner: Corner, x: Float, y: Float): CropBox {
        val cx = x.coerceIn(0f, 1f)
        val cy = y.coerceIn(0f, 1f)
        return when (corner) {
            Corner.TOP_LEFT -> copy(left = minOf(cx, right - MIN), top = minOf(cy, bottom - MIN))
            Corner.TOP_RIGHT -> copy(right = maxOf(cx, left + MIN), top = minOf(cy, bottom - MIN))
            Corner.BOTTOM_LEFT -> copy(left = minOf(cx, right - MIN), bottom = maxOf(cy, top + MIN))
            Corner.BOTTOM_RIGHT -> copy(right = maxOf(cx, left + MIN), bottom = maxOf(cy, top + MIN))
        }
    }

    fun pixels(width: Int, height: Int): Pixels {
        val x = (left * width).toInt().coerceIn(0, width - 1)
        val y = (top * height).toInt().coerceIn(0, height - 1)
        val r = Math.round(right * width).coerceIn(x + 1, width)
        val b = Math.round(bottom * height).coerceIn(y + 1, height)
        return Pixels(x, y, r - x, b - y)
    }

    companion object {
        val FULL = CropBox()
        /** The smallest box side: a tenth of the picture. */
        const val MIN = 0.1f
    }
}

/** Crops a screenshot and writes it where the app it goes to can read it (the engine's media FileProvider, F1). */
object MirzaCrop {
    const val MIME = "image/png"
    private const val PREFIX = "mirza-shot-"
    private const val FILE_PREFIX = "mirza-file-"
    const val KEEP_MS = 60 * 60 * 1000L
    /** The most pixels decoded for one send (16 MB): a 1080×20000 page is made smaller first. */
    const val MAX_PIXELS = 4 * 1024 * 1024

    /**
     * Off the main thread: reads [shot], crops it to [box] and writes a PNG under files/media for sending. An uncropped
     * PNG is copied as it is (no decode). Otherwise the picture is decoded whole when it has at most [maxPixels] pixels,
     * else only the box's part ([BitmapRegionDecoder]), made smaller to fit [maxPixels]; then it is turned as its EXIF
     * orientation says (the box is in what is seen).
     */
    fun writeForSending(context: Context, source: ShotSource, shot: Shot, box: CropBox, maxPixels: Int = MAX_PIXELS): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        source.open(shot)?.use { BitmapFactory.decodeStream(it, null, bounds) } // fills [bounds] only
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val degrees = source.open(shot)?.use { rotation(it) } ?: 0
        val dir = File(context.filesDir, "media").apply { mkdirs() }
        val file = File(dir, "$PREFIX${shot.id}-${System.currentTimeMillis()}.png")
        if (box.isFull && degrees == 0 && bounds.outMimeType == MIME) {
            source.open(shot)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: return null
            return file
        }
        val p = rawBox(box, degrees).pixels(bounds.outWidth, bounds.outHeight)
        val region = if (bounds.outWidth.toLong() * bounds.outHeight <= maxPixels) {
            // A usual screenshot: decoded whole, then cut.
            val whole = source.open(shot)?.use { BitmapFactory.decodeStream(it) } ?: return null
            if (p.width == whole.width && p.height == whole.height) whole
            else Bitmap.createBitmap(whole, p.x, p.y, p.width, p.height).also { whole.recycle() }
        } else {
            // A very long picture: only the box's part is decoded, made smaller until it fits [maxPixels].
            var sample = 1
            while ((p.width / sample).toLong() * (p.height / sample) > maxPixels) sample *= 2
            val part = source.open(shot)?.use { input ->
                @Suppress("DEPRECATION") val decoder = BitmapRegionDecoder.newInstance(input, false) ?: return null
                try {
                    decoder.decodeRegion(Rect(p.x, p.y, p.x + p.width, p.y + p.height), BitmapFactory.Options().apply { inSampleSize = sample })
                } finally { decoder.recycle() }
            } ?: return null
            fit(part, maxPixels)
        }
        val out = if (degrees == 0) region else Bitmap.createBitmap(region, 0, 0, region.width, region.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        if (out !== region) region.recycle()
        try {
            file.outputStream().use { if (!out.compress(Bitmap.CompressFormat.PNG, 100, it)) { file.delete(); return null } }
        } finally { out.recycle() }
        return file
    }

    /**
     * Off the main thread: a copy of the copied file [from] under files/media for sending, in a folder of its own, so
     * the app it goes to sees its [name].
     */
    fun copyForSending(context: Context, from: File, name: String): File? {
        if (!from.isFile) return null
        val dir = File(File(context.filesDir, "media"), "$FILE_PREFIX${System.nanoTime()}").apply { mkdirs() }
        return runCatching { from.copyTo(File(dir, MirzaClipFiles.safeName(name)), overwrite = true) }.onFailure { dir.deleteRecursively() }.getOrNull()
    }

    /** Deletes sent pictures and files older than [keepMs]: an app reads one soon after it gets it. */
    fun sweep(context: Context, keepMs: Long = KEEP_MS) {
        val now = System.currentTimeMillis()
        File(context.filesDir, "media").listFiles { f -> (f.name.startsWith(PREFIX) || f.name.startsWith(FILE_PREFIX)) && now - f.lastModified() >= keepMs }
            ?.forEach { it.deleteRecursively() }
    }

    /** [bitmap], scaled down when a decoder gave more than [maxPixels] pixels. */
    private fun fit(bitmap: Bitmap, maxPixels: Int): Bitmap {
        val pixels = bitmap.width.toLong() * bitmap.height
        if (pixels <= maxPixels) return bitmap
        val scale = Math.sqrt(maxPixels.toDouble() / pixels)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true).also { if (it !== bitmap) bitmap.recycle() }
    }

    /** Clockwise degrees the picture is turned when seen (EXIF orientation; 0 when it has none). */
    internal fun rotation(input: java.io.InputStream): Int = runCatching {
        when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }.getOrDefault(0)

    /** [box], drawn on the picture as seen, on the stored (unturned) picture. */
    private fun rawBox(box: CropBox, degrees: Int): CropBox = with(box) {
        when (degrees) {
            90 -> CropBox(top, 1 - right, bottom, 1 - left)
            180 -> CropBox(1 - right, 1 - bottom, 1 - left, 1 - top)
            270 -> CropBox(1 - bottom, left, 1 - top, right)
            else -> box
        }
    }
}

/**
 * The crop page (spec ک۷) in the keys' frame, like the clipboard page: the screenshot with a box and four corner
 * handles; drag a corner to cut. «فرستادن» sends the part inside the box; «بازگشت» goes back without sending.
 */
@SuppressLint("ViewConstructor")
class MirzaCropPanel(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onSend: (Shot, CropBox) -> Unit,
    private val onBack: () -> Unit,
) {
    private var shot: Shot? = null
    val cropView = CropView(context, palette)
    val box: CropBox get() = cropView.box

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        isClickable = true
        visibility = View.GONE
        addView(cropView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(View(context).apply { setBackgroundColor(palette.border) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1)))
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(button(tr("فرستادن", "Send"), palette.accent) { shot?.let { onSend(it, cropView.box) } }.apply { tag = "send" }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
                addView(View(context), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                addView(button(tr("بازگشت", "Back"), palette.icon) { onBack() }.apply { tag = "back" }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(46)),
        )
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    fun show(shot: Shot, picture: Bitmap?, height: Int, bottomInset: Int) {
        this.shot = shot
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(0, 0, 0, bottomInset)
        cropView.set(picture)
        view.visibility = View.VISIBLE
    }

    fun hide() {
        view.visibility = View.GONE
        cropView.set(null)
        shot = null
    }

    private fun button(label: String, color: Int, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(color)
        setPadding(context.dp(16), 0, context.dp(16), 0)
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** The picture, fitted in the view, with the box and its four handles. */
    @SuppressLint("ViewConstructor")
    class CropView(context: Context, private val palette: TopBarPalette) : View(context) {
        var box = CropBox.FULL
            private set
        private var picture: Bitmap? = null
        private var dragging: CropBox.Corner? = null
        private val image = RectF()
        private val shade = Paint().apply { color = Color.argb(140, 0, 0, 0) }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(2).toFloat(); color = palette.accent }
        private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.accent }
        private val reach = context.dp(40).toFloat()

        init { contentDescription = tr("بریدن: گوشه‌ها را بکشید", "Crop: drag the corners") }

        fun set(bitmap: Bitmap?) {
            picture = bitmap
            box = CropBox.FULL
            invalidate()
        }

        /** The picture's place in the view (fit inside, centred). */
        fun imageRect(): RectF {
            val p = picture
            val pad = context.dp(16).toFloat()
            val w = width - 2 * pad
            val h = height - 2 * pad
            if (p == null || w <= 0 || h <= 0) return image.apply { set(0f, 0f, 0f, 0f) }
            val scale = minOf(w / p.width, h / p.height)
            val iw = p.width * scale
            val ih = p.height * scale
            return image.apply { set((width - iw) / 2, (height - ih) / 2, (width + iw) / 2, (height + ih) / 2) }
        }

        override fun onDraw(canvas: Canvas) {
            val p = picture ?: return
            val r = imageRect()
            canvas.drawBitmap(p, null, r, null)
            val l = r.left + box.left * r.width()
            val t = r.top + box.top * r.height()
            val rr = r.left + box.right * r.width()
            val b = r.top + box.bottom * r.height()
            canvas.drawRect(r.left, r.top, r.right, t, shade)
            canvas.drawRect(r.left, b, r.right, r.bottom, shade)
            canvas.drawRect(r.left, t, l, b, shade)
            canvas.drawRect(rr, t, r.right, b, shade)
            canvas.drawRect(l, t, rr, b, line)
            val radius = context.dp(8).toFloat()
            for ((x, y) in listOf(l to t, rr to t, l to b, rr to b)) canvas.drawCircle(x, y, radius, handle)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val r = imageRect()
            if (r.width() <= 0f) return false
            val x = (event.x - r.left) / r.width()
            val y = (event.y - r.top) / r.height()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val corner = box.nearest(x, y, r.width() / r.height())
                    val (cx, cy) = box.point(corner)
                    val dx = (cx - x) * r.width()
                    val dy = (cy - y) * r.height()
                    dragging = corner.takeIf { dx * dx + dy * dy <= reach * reach }
                    return dragging != null
                }
                MotionEvent.ACTION_MOVE -> dragging?.let { box = box.move(it, x, y); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = null
            }
            return dragging != null
        }

        /** Moves [corner] to the view point ([x], [y]), as a drag would (tests, accessibility). */
        fun drag(corner: CropBox.Corner, x: Float, y: Float) {
            val r = imageRect()
            box = box.move(corner, (x - r.left) / r.width(), (y - r.top) / r.height())
            invalidate()
        }
    }
}

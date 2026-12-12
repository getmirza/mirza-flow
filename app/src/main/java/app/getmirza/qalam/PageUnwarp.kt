package app.getmirza.qalam

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * «صاف‌کردن خودکار خمیدگی»: UVDoc ([UvDocModel]) looks at the page and says, for a sheet of places on the flat page,
 * where each is on the photo; the page is then drawn from the photo along that sheet ([UnwarpMath]).
 *
 * Measured on bent pages with their flat originals (`tools/uvdoc`): the model does best when it sees the page cut
 * straight along its corners with a little room around it. Given the whole photo it loses a page that is small in the
 * frame; given the page cut exactly at its corners it cuts into the text. On flat paper it only adds a slight wobble,
 * so a page it finds flat is left to the plain cut ([PageFlattener]), as is every page when anything here fails.
 *
 * One page at a time; the model is opened at the first page and let go by [close]. Blocking: off the main thread.
 */
object PageUnwarp {
    /** The flat page's long side, at most. */
    const val MAX_SIDE = 2600
    private const val WIDEN = 1.1f
    /** The model's picture and its sheet of knots (IMG_SIZE and GRID_SIZE of the UVDoc code). */
    private const val IN_WIDTH = 488
    private const val IN_HEIGHT = 712
    private const val KNOT_COLUMNS = 31
    private const val KNOT_ROWS = 45
    /** A photo smaller than this is too coarse to show the model the page; the photo is read again for it. */
    private const val LOOK_SIDE = 1200
    private const val BAND = 64

    private var session: OrtSession? = null
    /** The model's answer per page (null: flat paper), so the small preview, the big one and the saved page agree. */
    private val answers = object : LinkedHashMap<String, Knots?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Knots?>?) = size > 64
    }

    /** The user's choice for this page. A bend set by hand, or a page with no corners, is the user's own shaping. */
    fun isWanted(page: ScanPage): Boolean = page.unwarp && page.corners != null && page.bend.isFlat

    /** What the corner screen shows for it. */
    enum class Choice { HIDDEN, OFFER, DOWNLOADING, ON, OFF }

    /** [on]: the page's own switch. It only counts once the model is on the phone; until then the model is offered. */
    fun choice(supported: Boolean, ready: Boolean, downloading: Boolean, on: Boolean): Choice = when {
        !supported -> Choice.HIDDEN
        ready -> if (on) Choice.ON else Choice.OFF
        downloading -> Choice.DOWNLOADING
        else -> Choice.OFFER
    }

    /**
     * The page flat, drawn from [photo] (the page's photo upright, [scale] times its full size). Null when the plain
     * cut should be used: the user switched it off, the model is not on the phone, the paper is flat, or it failed.
     */
    @Synchronized fun flatten(context: Context, page: ScanPage, photo: Bitmap, scale: Float): Bitmap? {
        val corners = page.corners ?: return null
        if (!isWanted(page) || !UvDocModel.isReady(context)) return null
        return try {
            val wide = UnwarpMath.widened(corners, WIDEN)
            val key = "${page.photo.path}:${page.photo.lastModified()}:$corners"
            val knots = if (answers.containsKey(key)) answers[key] else look(context, page, photo, scale, wide).also { answers[key] = it }
            if (knots == null) return null
            val started = SystemClock.elapsedRealtime()
            draw(photo, knots, wide.map { PagePoint(it.x * scale, it.y * scale) }).also {
                AppLog.d("scan", "unwarp ${page.name}: drawn ${it.width}x${it.height} in ${SystemClock.elapsedRealtime() - started} ms")
            }
        } catch (e: Throwable) { // also too little memory: the plain cut still works
            Report.problem("scan_unwarp_failed", e.message ?: e::class.java.simpleName, e)
            null
        }
    }

    @Synchronized fun close() {
        runCatching { session?.close() }
        session = null
        answers.clear()
    }

    /** Runs the model on the page cut along [wide] (full-photo pixels). Null: the paper is flat. */
    private fun look(context: Context, page: ScanPage, photo: Bitmap, scale: Float, wide: List<PagePoint>): Knots? {
        val started = SystemClock.elapsedRealtime()
        val sharp = maxOf(photo.width, photo.height) >= LOOK_SIDE || scale >= 1f
        val source = if (sharp) photo else ScanPhotos.loadUpright(page.photo, LOOK_SIDE)?.bitmap ?: photo
        val sourceScale = scale * source.width / photo.width
        val grid = try {
            run(context, picture(source, wide.map { PagePoint(it.x * sourceScale, it.y * sourceScale) }))
        } finally {
            if (source !== photo) source.recycle()
        }
        val knots = UnwarpMath.knots(grid, KNOT_COLUMNS, KNOT_ROWS)
        val (width, height) = PageCorners.flatSize(wide)
        val bow = UnwarpMath.bow(knots.scaled(width - 1f, height - 1f))
        val bent = bow >= UnwarpMath.BENT_FROM
        val ms = SystemClock.elapsedRealtime() - started
        AppLog.d("scan", "unwarp ${page.name}: model $ms ms, bow ${(bow * 1000).toInt()}/1000, ${if (bent) "bent" else "flat"}")
        Monitoring.event("scan_unwarp", mapOf("ms" to ms, "bent" to bent, "bow_permille" to (bow * 1000).toInt()))
        return knots.takeIf { bent }
    }

    /** The model's picture: the page cut straight along [corners], first at twice the size and then halved, so fine print does not flicker. */
    private fun picture(photo: Bitmap, corners: List<PagePoint>): FloatArray {
        // Corners name pixels by their middle; the canvas counts from a pixel's edge, half a pixel earlier.
        val from = FloatArray(8) { (if (it % 2 == 0) corners[it / 2].x else corners[it / 2].y) + 0.5f }
        val w = IN_WIDTH * 2 - 0.5f
        val h = IN_HEIGHT * 2 - 0.5f
        val matrix = Matrix().apply { setPolyToPoly(from, 0, floatArrayOf(0.5f, 0.5f, w, 0.5f, w, h, 0.5f, h), 0, 4) }
        val double = Bitmap.createBitmap(IN_WIDTH * 2, IN_HEIGHT * 2, Bitmap.Config.ARGB_8888)
        Canvas(double).drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        val small = Bitmap.createScaledBitmap(double, IN_WIDTH, IN_HEIGHT, true)
        double.recycle()
        val pixels = IntArray(IN_WIDTH * IN_HEIGHT)
        small.getPixels(pixels, 0, IN_WIDTH, 0, 0, IN_WIDTH, IN_HEIGHT)
        small.recycle()
        // Red, green and blue planes, 0..1.
        val n = pixels.size
        return FloatArray(3 * n) { i -> (pixels[i % n] shr (16 - 8 * (i / n)) and 255) / 255f }
    }

    private fun run(context: Context, picture: FloatArray): FloatArray {
        val env = OrtEnvironment.getEnvironment().apply { setTelemetry(false) } // nothing about the user leaves the phone
        val model = session ?: OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            // A phone gets the working memory back after each page instead of the engine keeping it.
            options.setCPUArenaAllocator(false)
            env.createSession(File(UvDocModel.dir(context), UvDocModel.FILE).path, options)
        }.also { session = it }
        val input = ByteBuffer.allocateDirect(picture.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        input.put(picture).rewind()
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, IN_HEIGHT.toLong(), IN_WIDTH.toLong())).use { x ->
            model.run(mapOf("image" to x)).use { out ->
                return FloatArray(2 * KNOT_COLUMNS * KNOT_ROWS).also { (out.get(0) as OnnxTensor).floatBuffer.get(it) }
            }
        }
    }

    /** Draws the flat page from [photo] in bands, so only a strip of the photo is held as numbers at a time. */
    private fun draw(photo: Bitmap, knots: Knots, wide: List<PagePoint>): Bitmap {
        val (cutWidth, cutHeight) = PageCorners.flatSize(wide)
        val (width, height) = UnwarpMath.flatSize(knots.scaled(cutWidth - 1f, cutHeight - 1f), MAX_SIDE)
        val onPhoto = UnwarpMath.onPhoto(UnwarpMath.finer(knots, 4), wide)
        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val band = IntArray(width * BAND)
        var strip = IntArray(0)
        var top = 0
        while (top < height) {
            val count = minOf(BAND, height - top)
            val window = UnwarpMath.window(onPhoto, height, top, count, photo.width, photo.height)
            val stripWidth = window[2] - window[0]
            val stripHeight = window[3] - window[1]
            if (strip.size < stripWidth * stripHeight) strip = IntArray(stripWidth * stripHeight)
            photo.getPixels(strip, 0, stripWidth, window[0], window[1], stripWidth, stripHeight)
            UnwarpMath.remapRows(onPhoto, width, height, top, count, strip, window, photo.width, photo.height, band)
            page.setPixels(band, 0, width, 0, top, width, count)
            top += count
        }
        return page
    }
}

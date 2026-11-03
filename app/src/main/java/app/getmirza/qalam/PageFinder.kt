package app.getmirza.qalam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.Interpreter

/**
 * Finds the four corners of a page on a photo, on the phone, without internet.
 *
 * A small trained model (DocAligner "lcnet100", Apache-2.0) looks at a 256 x 256 copy of the photo
 * and draws one heat map per corner; the hot patch is the corner. It runs on LiteRT, Google's
 * small on-device engine. Step 10a measured it: `docs/design/APP_STEP10A_READING_GUIDE.md`.
 *
 * One finder is meant to stay open while the camera is; it is not safe to share between threads.
 */
class PageFinder(context: Context, threads: Int = 4) : Closeable {
    private val interpreter = Interpreter(loadModel(context), Interpreter.Options().setNumThreads(threads))
    private val input = ByteBuffer.allocateDirect(4 * SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val heatShape = interpreter.getOutputTensor(0).shape() // 1 x height x width x 4
    private val heatHeight = heatShape[1]
    private val heatWidth = heatShape[2]
    private val output = ByteBuffer.allocateDirect(4 * heatHeight * heatWidth * 4).order(ByteOrder.nativeOrder())
    private val square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(SIZE * SIZE)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /**
     * Corners (top-left, top-right, bottom-right, bottom-left) in [photo]'s pixels, or null when
     * no page is seen. If a corner sits on the photo's edge the model often sees nothing; then it
     * tries once more with a black border around the photo, so that corner lands inside.
     */
    fun find(photo: Bitmap): List<PagePoint>? = findWithBorder(photo, 0f) ?: findWithBorder(photo, RETRY_BORDER)

    private fun findWithBorder(photo: Bitmap, border: Float): List<PagePoint>? {
        // The photo plus a border of [border] x its size on every side, stretched to SIZE x SIZE.
        // Drawn straight into the small square, so a 12 MP photo never needs a bigger copy.
        val inner = RectF(
            SIZE * border / (1 + 2 * border), SIZE * border / (1 + 2 * border),
            SIZE * (1 + border) / (1 + 2 * border), SIZE * (1 + border) / (1 + 2 * border),
        )
        square.eraseColor(Color.BLACK)
        Canvas(square).drawBitmap(photo, null, inner, paint)
        val heat = run(square)
        val points = ArrayList<PagePoint>(4)
        for (corner in 0 until 4) {
            val spot = PageCorners.hottestPatchCentre(heat[corner], heatWidth, heatHeight) ?: return null
            // heat-map pixel -> square pixel -> photo pixel
            val sx = (spot.x + 0.5f) * SIZE / heatWidth
            val sy = (spot.y + 0.5f) * SIZE / heatHeight
            points += PagePoint(
                (sx - inner.left) * photo.width / inner.width(),
                (sy - inner.top) * photo.height / inner.height(),
            )
        }
        return PageCorners.order(points)
    }

    /** Runs the model on a SIZE x SIZE picture; returns one heat map per corner. */
    private fun run(picture: Bitmap): Array<FloatArray> {
        picture.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        input.rewind()
        for (argb in pixels) {
            // The model was trained on blue-green-red order, each 0..1.
            input.putFloat((argb and 0xFF) / 255f)
            input.putFloat((argb shr 8 and 0xFF) / 255f)
            input.putFloat((argb shr 16 and 0xFF) / 255f)
        }
        input.rewind()
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val floats = output.asFloatBuffer()
        val maps = Array(4) { FloatArray(heatWidth * heatHeight) }
        for (i in 0 until heatWidth * heatHeight) for (corner in 0 until 4) maps[corner][i] = floats.get()
        return maps
    }

    override fun close() = interpreter.close()

    companion object {
        const val MODEL_ASSET = "scanner/page_corners.tflite"
        private const val SIZE = 256
        private const val RETRY_BORDER = 0.10f

        private fun loadModel(context: Context): ByteBuffer {
            val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
            return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.rewind() }
        }
    }
}

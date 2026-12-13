package app.getmirza.qalam

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.LongBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * Reads one page picture on the phone with Bina 0.4 Microscopy (Reza2kn, CC BY-NC 4.0; free offline mode only):
 * a line detector, then a line reader. As in the reference code, two detectors (one better at handwriting, one at
 * print) each get a go and the reading with more confident text is kept; they run one after the other, so only one
 * page's working memory is held. [dir] holds the files of [OcrModel]. Blocking.
 */
class BinaOcr(dir: File, threads: Int = 4, private val batch: Int = 8) : Closeable {
    private class Detector(val session: OrtSession, val threshold: Float, val heightFactor: Double)

    private val env = OrtEnvironment.getEnvironment().apply { setTelemetry(false) } // nothing about the user leaves the phone
    private val alphabet = alphabet(File(dir, "vocab.json").readText())
    private val opened = ArrayList<OrtSession>()
    private val detectors: List<Detector>
    private val reader: OrtSession

    init {
        try {
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(threads)
                // Line widths vary, so the memory pool would only grow; a phone gets it back instead.
                options.setCPUArenaAllocator(false)
                options.setMemoryPatternOptimization(false)
                fun open(name: String) = env.createSession(File(dir, name).path, options).also { opened += it }
                detectors = listOf(Detector(open("det_main.onnx"), 0.3f, 1.6), Detector(open("det_print.onnx"), 0.2f, 1.9))
                reader = open("reader.int8.onnx")
            }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override fun close() {
        opened.forEach { runCatching { it.close() } }
        opened.clear()
    }

    /** The page's text, lines in right-to-left reading order. [page] is RGB. */
    fun read(page: Pixels, checkStop: () -> Unit = {}): String {
        require(page.channels == 3)
        val gray = page.toGray()
        var best: List<OcrLine> = emptyList()
        var bestScore = -1.0
        for (detector in detectors) {
            checkStop()
            val boxes = OcrMath.readingOrder(detect(page, detector))
            val lines = OcrText.clean(readLines(gray, boxes, checkStop).filter { it.text.isNotBlank() && it.confidence >= 0.5 })
            val score = lines.filter { it.confidence >= 0.8 }.sumOf { it.text.length * it.confidence }
            if (score > bestScore) { best = lines; bestScore = score }
        }
        return best.joinToString("\n") { it.text }
    }

    private fun floats(count: Int) = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    /** The detector draws a half-size map of line cores; each patch of it becomes a line box. */
    private fun detect(page: Pixels, detector: Detector): List<Box> {
        val scale = min(1.0, 1024.0 / max(page.height, page.width))
        val h = max(32, round(page.height * scale / 32).toInt() * 32)
        val w = max(32, round(page.width * scale / 32).toInt() * 32)
        val small = OcrMath.resize(page, w, h, area = true)
        val input = floats(3 * w * h)
        for (c in 0 until 3) for (i in 0 until w * h) input.put((small.data[3 * i + c].toInt() and 255) / 127.5f - 1)
        input.rewind()
        var mapW = 0
        var mapH = 0
        lateinit var on: BooleanArray
        OnnxTensor.createTensor(env, input, longArrayOf(1, 3, h.toLong(), w.toLong())).use { x ->
            detector.session.run(mapOf("x" to x)).use { out ->
                val prob = out.get(0) as OnnxTensor
                mapH = prob.info.shape[2].toInt()
                mapW = prob.info.shape[3].toInt()
                val values = prob.floatBuffer
                on = BooleanArray(mapW * mapH) { values.get(it) > detector.threshold }
            }
        }
        val fx = page.width.toDouble() / mapW
        val fy = page.height.toDouble() / mapH
        return OcrMath.patches(on, mapW, mapH).mapNotNull { patch ->
            if (patch.area < 4) return@mapNotNull null
            val r = OcrMath.minAreaRect(patch.outline)
            val lineHeight = r.down * detector.heightFactor
            val lineWidth = r.across + 0.6 * lineHeight
            val box = Box(
                max(0.0, (r.cx - lineWidth / 2) * fx), max(0.0, (r.cy - lineHeight / 2) * fy),
                min(page.width.toDouble(), (r.cx + lineWidth / 2) * fx), min(page.height.toDouble(), (r.cy + lineHeight / 2) * fy),
            )
            box.takeIf { it.width >= 2 && it.height >= 2 }
        }
    }

    private fun readLines(gray: Pixels, boxes: List<Box>, checkStop: () -> Unit): List<OcrLine> {
        val crops = boxes.map { OcrMath.lineCrop(gray, it) }
        val lines = arrayOfNulls<OcrLine>(boxes.size)
        // Lines of like width go together, so little of a batch is padding.
        for (ids in crops.indices.sortedBy { crops[it].width }.chunked(batch)) {
            checkStop()
            val padded = (ids.maxOf { crops[it].width } + 7) / 8 * 8
            val input = floats(ids.size * 64 * padded)
            ids.forEachIndexed { j, i ->
                val crop = crops[i]
                for (y in 0 until 64) {
                    input.position((j * 64 + y) * padded)
                    input.put(crop.values, y * crop.width, crop.width)
                }
            }
            input.rewind()
            val widths = LongArray(ids.size) { crops[ids[it]].width.toLong() }
            OnnxTensor.createTensor(env, input, longArrayOf(ids.size.toLong(), 1, 64, padded.toLong())).use { x ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(widths), longArrayOf(ids.size.toLong())).use { w ->
                    reader.run(mapOf("x" to x, "widths" to w)).use { out ->
                        val logProbs = out.get(0) as OnnxTensor
                        val steps = logProbs.info.shape[1].toInt()
                        val classes = logProbs.info.shape[2].toInt()
                        val values = logProbs.floatBuffer
                        val lengths = (out.get(1) as OnnxTensor).longBuffer
                        val row = FloatArray(classes)
                        ids.forEachIndexed { j, i ->
                            // Best symbol of each step; repeats and blanks (0) go away (CTC).
                            val text = StringBuilder()
                            var sum = 0.0
                            var kept = 0
                            var previous = -1
                            for (t in 0 until min(steps, lengths.get(j).toInt())) {
                                values.position((j * steps + t) * classes)
                                values.get(row)
                                var top = 0
                                for (k in 1 until classes) if (row[k] > row[top]) top = k
                                if (top != 0 && top != previous) {
                                    text.append(alphabet[top - 1])
                                    sum += exp(row[top].toDouble())
                                    kept++
                                }
                                previous = top
                            }
                            lines[i] = OcrLine(boxes[i], OcrText.fromVisual(text.toString()), if (kept == 0) 0.0 else sum / kept)
                        }
                    }
                }
            }
        }
        return lines.map { it!! }
    }

    private fun alphabet(json: String): List<String> {
        val chars = org.json.JSONObject(json).getJSONArray("chars")
        return List(chars.length()) { chars.getString(it) }
    }
}

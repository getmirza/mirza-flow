package app.getmirza.qalam

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Every offered offline model, loaded and run by the app's own engine code (the same class loader and bridges a
 * dictation uses) on a real Android: a short clip must come out right, a 45 s Persian clip is timed, memory is read.
 *
 * Opt-in: it runs only when the files are on the device, else it is skipped. Push them to the app's external folder
 * (`/sdcard/Android/data/app.getmirza.qalam/files/`):
 * - `device-test/engine/engine.jar` and `libsherpa-onnx-jni.so` for the device's processor type,
 * - `device-test/seg-0001.f32`, `fa-long-45s.f32`, `en-0001.f32` (16 kHz mono float32, little endian),
 * - each model's files in `models/<its dir>/` (the place a download puts them).
 * Results go to logcat under "OfflineModelsOnDevice" and to `device-test/results.txt`.
 */
@RunWith(AndroidJUnit4::class)
class OfflineModelsOnDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.getExternalFilesDir(null), "device-test")

    private fun clip(name: String): FloatArray {
        val bytes = File(root, "$name.f32").readBytes()
        val out = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
        return out
    }

    /** Always the pushed engine: one left from a download may be for another processor type (e.g. ARM on an x86 emulator). */
    private fun installEngine() {
        EnginePack.delete(context)
        val dir = EnginePack.dir(context).apply { mkdirs() }
        for (name in listOf(EnginePack.JAR, EnginePack.LIB)) {
            File(root, "engine/$name").copyTo(File(dir, name), overwrite = true).setReadOnly()
        }
    }

    @Test
    fun everyOfferedModelRunsOnTheDevice() {
        assumeTrue("device-test files not pushed", File(root, "engine/${EnginePack.JAR}").isFile)
        installEngine()
        val report = StringBuilder()
        val failures = mutableListOf<String>()
        for (language in OfflineModels.languages) {
            for (spec in OfflineModels.forLanguage(language)) {
                if (!OfflineModel.isReady(context, spec)) {
                    failures += "${spec.id}: files not on the device"
                    continue
                }
                OfflineModels.setLanguage(context, language)
                OfflineModels.setCurrent(context, spec)
                val engine = OfflineEngine.get(context)
                engine.release()
                val t0 = System.currentTimeMillis()
                engine.prepare()
                val loadMs = System.currentTimeMillis() - t0
                val (shortClip, expected) = if (language == "fa") "seg-0001" to "دانشکده" else "en-0001" to "manner"
                val t1 = System.currentTimeMillis()
                val text = engine.decode(clip(shortClip))
                val shortMs = System.currentTimeMillis() - t1
                var longMs = -1L
                if (language == "fa") {
                    val t2 = System.currentTimeMillis()
                    engine.decode(clip("fa-long-45s"))
                    longMs = System.currentTimeMillis() - t2
                }
                val pssMb = Debug.getPss() / 1024
                engine.release()
                val ok = text.lowercase().contains(expected)
                if (!ok) failures += "${spec.id}: \"$text\" lacks \"$expected\""
                val line = "${spec.id}\tok=$ok\tload=${loadMs}ms\tshort=${shortMs}ms\tlong45s=${longMs}ms\tpss=${pssMb}MB\ttext=$text"
                Log.i(TAG, line)
                report.appendLine(line)
            }
        }
        File(root, "results.txt").writeText(report.toString())
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * Live text, as a user sees it: 20 s of Persian speech fed at speaking pace (100 ms pieces) through the same
     * session a dictation opens. Records when the first words show, how often the text moves, and how long the last
     * words take after the user stops. The light Persian model goes through [LiveOfflineSession], the others through
     * [OfflineSession]'s phrase previews.
     */
    @Test
    fun liveTextKeepsUpWithSpeech() {
        assumeTrue("device-test files not pushed", File(root, "engine/${EnginePack.JAR}").isFile)
        installEngine()
        val speech = clip("fa-long-45s").copyOf(16_000 * 20)
        val pcm = ByteArray(speech.size * 2).also { out ->
            speech.forEachIndexed { i, f ->
                val v = (f.coerceIn(-1f, 1f) * 32767).toInt()
                out[2 * i] = (v and 0xFF).toByte(); out[2 * i + 1] = (v shr 8).toByte()
            }
        }
        val report = StringBuilder()
        for (id in listOf("shenava-stream-32m", "koochik")) {
            val spec = OfflineModels.byId(id)!!
            OfflineModels.setLanguage(context, spec.language)
            OfflineModels.setCurrent(context, spec)
            val engine = OfflineEngine.get(context)
            engine.release()
            engine.prepare()
            val opened = java.util.concurrent.CountDownLatch(1)
            val done = java.util.concurrent.CountDownLatch(1)
            val start = System.currentTimeMillis()
            var firstTextMs = -1L
            var updates = 0
            val text = StringBuilder()
            val listener = object : RealtimeListener {
                override fun onOpen() = opened.countDown()
                override fun onMessage(message: ServerMessage) {
                    when (message) {
                        is ServerMessage.Partial -> if (message.text.isNotEmpty()) updates++
                        is ServerMessage.Final -> { updates++; text.append(message.text) }
                        is ServerMessage.Finished -> done.countDown()
                        else -> Unit
                    }
                    val hasText = (message as? ServerMessage.Partial)?.text?.isNotEmpty() == true || message is ServerMessage.Final
                    if (firstTextMs < 0 && hasText) firstTextMs = System.currentTimeMillis() - start
                }
                override fun onFailure(error: Throwable) { Log.e(TAG, "$id failed", error); done.countDown() }
            }
            val session = if (engine.isLive()) LiveOfflineSession(engine, listener) else OfflineSession(engine, listener)
            opened.await(30, java.util.concurrent.TimeUnit.SECONDS)
            val step = 3200 // 100 ms
            var i = 0
            while (i < pcm.size) {
                session.sendAudio(pcm.copyOfRange(i, minOf(i + step, pcm.size)), minOf(step, pcm.size - i))
                i += step
                Thread.sleep(100)
            }
            val stoppedAt = System.currentTimeMillis()
            session.end()
            done.await(60, java.util.concurrent.TimeUnit.SECONDS)
            val tailMs = System.currentTimeMillis() - stoppedAt
            engine.release()
            val line = "$id\tlive=${engine.isLive()}\tfirstText=${firstTextMs}ms\tupdates=$updates\tafterStop=${tailMs}ms\ttext=${text.toString().trim()}"
            Log.i(TAG, line)
            report.appendLine(line)
            assertTrue("$id wrote nothing", text.isNotBlank())
        }
        File(root, "live-results.txt").writeText(report.toString())
    }

    /**
     * The models that run on the engine inside the app (no engine pack): each hears a clip of its own language. Push the
     * models to `models/<their dir>/` and a clip of each language to `device-test/<language>-short.f32`; a language without a clip is left out.
     */
    @Test
    fun tinyAsrModelsHearTheirLanguage() {
        assumeTrue("device-test files not pushed", File(root, "en-short.f32").isFile)
        // The bridge itself, not the saved choice: an x86_64 emulator runs the arm64 app by translation, but is not offered these models.
        val lines = OfflineModels.languages.filter { File(root, "$it-short.f32").isFile }.map { OfflineModels.resolve(it, saved = null, legacyReady = false, abis = listOf("arm64-v8a")) }
            // No longer offered, but it stays on the phones that have it, and it runs on the same engine.
            .plus(listOfNotNull(OfflineModels.byId("rizeh-v15").takeIf { File(root, "fa-short.f32").isFile })).map { spec ->
            val dir = OfflineModel.find(context, spec) ?: error("${spec.id}: files not on the device")
            val speech = clip("${spec.language}-short")
            val t = System.currentTimeMillis()
            TinyAsrBridge(File(dir, OfflineModel.MODEL_TZF).path, File(dir, OfflineModel.VAD_ONNX).path, spec.languagePrompt ?: spec.language).use { bridge ->
                val text = bridge.decode(speech)
                "${spec.id}\taudio=${speech.size / 16}ms\tloadAndDecode=${System.currentTimeMillis() - t}ms\ttext=$text".also { Log.i(TAG, it) }
            }
        }
        File(root, "tiny-results.txt").writeText(lines.joinToString("\n"))
        assertTrue(lines.toString(), lines.all { it.substringAfter("text=").count(Char::isLetter) > 10 })
    }

    private companion object {
        const val TAG = "OfflineModelsOnDevice"
    }
}

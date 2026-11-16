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

    private companion object {
        const val TAG = "OfflineModelsOnDevice"
    }
}

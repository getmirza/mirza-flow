package app.getmirza.qalam

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Rizeh v1.5 on a real Android, the way the keyboard uses it: the catalog offers it first for Persian, the download
 * comes from getmirza.ir with its pinned checksums, then with the network off a whole clip and a live stream
 * (100 ms pieces) turn into text. Clips are pushed to `<external files>/device-test/` as `.f32` files (16 kHz mono float32 LE).
 */
@RunWith(AndroidJUnit4::class)
class RizehOnDeviceTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val context = instr.targetContext
    private val root = File(context.getExternalFilesDir(null), "device-test")

    private fun clip(name: String): FloatArray {
        val bytes = instr.context.assets.open("device-test/$name.f32").use { it.readBytes() }
        val out = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(out)
        return out
    }

    private fun shell(cmd: String) = instr.uiAutomation.executeShellCommand(cmd).close()

    private fun log(line: String) = Log.i(TAG, line)

    @Test
    fun rizehDownloadsAndTypesPersianOffline() {
        val offered = OfflineModels.forLanguage("fa").map { it.id }
        log("offered_fa=$offered abis=${android.os.Build.SUPPORTED_ABIS.toList()}")
        assertEquals("rizeh-v15", offered.first())
        val spec = OfflineModels.byId("rizeh-v15")!!

        OfflineModel.delete(context, spec)
        val t0 = System.currentTimeMillis()
        OfflineSetup.download(context, { false }, spec) { }
        log("download_ms=${System.currentTimeMillis() - t0} ready=${OfflineSetup.isReady(context)} current=${OfflineModels.current(context).id}")
        assertTrue(OfflineSetup.isReady(context))
        assertEquals("rizeh-v15", OfflineModels.current(context).id)

        shell("svc wifi disable"); shell("svc data disable")
        try {
            Thread.sleep(3000)
            log("online_after_disable=${OfflineEngine.isOnline(context)}")
            val engine = OfflineEngine.get(context)
            engine.release()
            val t1 = System.currentTimeMillis(); engine.prepare(); val loadMs = System.currentTimeMillis() - t1
            for (name in instr.context.assets.list("device-test")!!.filter { it.endsWith(".f32") }.map { it.removeSuffix(".f32") }.sorted()) {
                val pcm = clip(name)
                val t2 = System.currentTimeMillis()
                val text = engine.decode(pcm)
                log("whole\t$name\taudio_ms=${pcm.size / 16}\tdecode_ms=${System.currentTimeMillis() - t2}\tload_ms=$loadMs\ttext=$text")
                assertTrue("$name gave no text", text.isNotBlank())
            }
            val speech = clip(instr.context.assets.list("device-test")!!.filter { it.endsWith(".f32") }.sorted().first().removeSuffix(".f32"))
            val stream = engine.openLive()
            val t3 = System.currentTimeMillis()
            var firstMs = -1L
            var i = 0
            while (i < speech.size) {
                val end = minOf(i + 1600, speech.size)
                stream.accept(speech.copyOfRange(i, end)); i = end
                if (firstMs < 0 && stream.text().isNotBlank()) firstMs = System.currentTimeMillis() - t3
            }
            val tf = System.currentTimeMillis()
            val final = stream.finish()
            log("live\tfirst_text_ms=$firstMs\tfeed_ms=${tf - t3}\tfinish_ms=${System.currentTimeMillis() - tf}\tpss_mb=${Debug.getPss() / 1024}\ttext=$final")
            stream.close()
            assertTrue(final.isNotBlank())
        } finally {
            shell("svc wifi enable"); shell("svc data enable")
        }
    }

    companion object { const val TAG = "RizehOnDevice" }
}

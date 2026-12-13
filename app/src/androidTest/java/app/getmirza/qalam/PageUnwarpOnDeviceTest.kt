package app.getmirza.qalam

import android.graphics.Bitmap
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real UVDoc model on the device, on a scan put there by hand: the model in [UvDocModel]'s folder and the
 * pages (`page-NN.jpg` + `page-NN.json`) in `files/scan/unwarp-test`. Each page is made as «ذخیره» makes it and
 * written to `cache/unwarp-test/<page>.png` (a page left to the plain cut: no file), to be compared with `tools/uvdoc/reference.py page`.
 * Times go to logcat under the tag "PageUnwarpTest". Skipped when the model or the pages are not there.
 */
@RunWith(AndroidJUnit4::class)
class PageUnwarpOnDeviceTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun pagesOfTheTestScanAreFlattened() {
        val pages = ScanSession.at(File(target.filesDir, "scan/unwarp-test")).pages()
        assumeTrue(UvDocModel.isReady(target) && pages.isNotEmpty())
        val out = File(target.cacheDir, "unwarp-test").apply { deleteRecursively(); mkdirs() }
        try {
            for (page in pages) {
                val upright = ScanPhotos.loadUpright(page.photo, 3200)!!
                val scale = upright.bitmap.width.toFloat() / upright.fullWidth
                val start = System.nanoTime()
                val flat = PageUnwarp.flatten(target, page, upright.bitmap, scale)
                val first = (System.nanoTime() - start) / 1_000_000
                val again = System.nanoTime()
                PageUnwarp.flatten(target, page, upright.bitmap, scale)?.recycle()
                Log.i(TAG, "${page.name}: ${upright.bitmap.width}x${upright.bitmap.height} -> ${flat?.let { "${it.width}x${it.height}" } ?: "plain cut (flat paper, or not the page the corners say)"}, " +
                    "$first ms with the model, ${(System.nanoTime() - again) / 1_000_000} ms drawing only")
                flat?.let { File(out, "${page.name}.png").outputStream().use { stream -> it.compress(Bitmap.CompressFormat.PNG, 100, stream) } }
            }
        } finally {
            PageUnwarp.close()
        }
    }

    private companion object {
        const val TAG = "PageUnwarpTest"
    }
}

package app.getmirza.keyboard.full

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.ImportOfflinePackActivity
import app.getmirza.qalam.OfflinePackSharing
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Owner, 2 Dec: the receiving phone. A file opened from Telegram, Bluetooth or a file manager reaches the import screen
 * (the app answers a .zip), and a file that is not a Mirza pack is refused with a clear line; with no network.
 * The checks on a real pack (good, tampered, other phone type) are OfflinePackShareTest's.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaOfflinePackImportTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun `the app answers a shared zip and its own import action`() {
        assertTrue(OfflinePackSharing.canImport(context))
        assertTrue(OfflinePackSharing.canShare(context))
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/y.zip"), "application/zip").setPackage(context.packageName)
        assertEquals(ImportOfflinePackActivity::class.java.name, context.packageManager.resolveActivity(view, 0)?.activityInfo?.name)
    }

    @Test
    fun `a file that is not a pack is refused with a clear line`() {
        ImportOfflinePackActivity.resetForTests()
        val junk = File(context.cacheDir, "junk.zip").apply { writeText("not a pack") }
        val intent = Intent(context, ImportOfflinePackActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(junk), "application/zip")
        val activity = Robolectric.buildActivity(ImportOfflinePackActivity::class.java, intent).setup().get()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && texts(activity.window.decorView).none { it.contains("بسته‌ی دیکته‌ی آفلاین میرزا نیست") }) {
            Thread.sleep(20)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertTrue(texts(activity.window.decorView).toString(), texts(activity.window.decorView).any { it.contains("بسته‌ی دیکته‌ی آفلاین میرزا نیست") })
    }

    // Review of alpha64, finding 3, and re-check of alpha65, finding 3: a turned screen does not start the import
    // again, and a second file during a job is told so.
    @Test
    fun `a turned screen does not start a second import, and a second file is told one is running`() {
        ImportOfflinePackActivity.resetForTests()
        val junk = File(context.cacheDir, "junk2.zip").apply { writeText("not a pack") }
        val intent = Intent(context, ImportOfflinePackActivity::class.java).setAction(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(junk), "application/zip")
        val held = ArrayList<Runnable>()
        ImportOfflinePackActivity.io = java.util.concurrent.Executor { held += it }
        val controller = Robolectric.buildActivity(ImportOfflinePackActivity::class.java, intent).setup()
        // A second file arrives while the first is being checked.
        val second = Robolectric.buildActivity(ImportOfflinePackActivity::class.java, intent).setup().get()
        assertTrue(texts(second.window.decorView).toString(), texts(second.window.decorView).any { it.contains("یک نصب در جریان است") })
        assertEquals("only the first file is being checked", 1, held.size)
        val state = android.os.Bundle()
        controller.saveInstanceState(state)
        val again = Robolectric.buildActivity(ImportOfflinePackActivity::class.java, intent).setup(state).get()
        held.forEach { it.run() } // the first check ends
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && texts(again.window.decorView).none { it.contains("میرزا نیست") }) {
            Thread.sleep(20)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertTrue(texts(again.window.decorView).toString(), texts(again.window.decorView).any { it.contains("میرزا نیست") })
        assertTrue("no picker opened by the new screen", shadowOf(again).nextStartedActivity == null)
        ImportOfflinePackActivity.resetForTests()
    }

    // Review of alpha64, finding 5: leftovers of a share or an import go at the next start.
    @Test
    fun `leftover share and import files are removed`() {
        File(context.cacheDir, "offline-share").apply { mkdirs(); File(this, "x.zip").writeText("x") }
        File(context.cacheDir, "offline-import.zip").writeText("x")
        OfflinePackSharing.cleanUp(context)
        assertTrue(!File(context.cacheDir, "offline-share").exists() && !File(context.cacheDir, "offline-import.zip").exists())
    }
}

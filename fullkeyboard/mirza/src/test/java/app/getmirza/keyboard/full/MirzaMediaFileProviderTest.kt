package app.getmirza.keyboard.full

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.fileprovider.LocalProxy
import com.anysoftkeyboard.rx.TestRxSchedulers
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.util.concurrent.PausedExecutorService
import org.robolectric.annotation.Config

/**
 * F1 (plan §3, first trap): the engine's image insert copies the picked image into files/media and shares it through
 * a FileProvider under the app's own id (LocalProxy uses context.packageName). The full keyboard's manifest had renamed
 * the only FileProvider to "<app id>.logs", so that lookup threw and no image reached the app. These tests read the
 * real merged manifest of this app, so a manifest change that breaks either provider fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaMediaFileProviderTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        TestRxSchedulers.setSchedulers(Looper.getMainLooper(), PausedExecutorService())
    }

    @Test
    fun `engine image insert gets a content uri under the app's own authority`() {
        val picked = Uri.parse("content://com.example.gallery/images/42")
        Shadows.shadowOf(app.contentResolver).registerInputStream(picked, ByteArrayInputStream(byteArrayOf(1, 2, 3)))

        // TestRxSchedulers.blockingGet spins forever on an error, so collect the result or the error ourselves.
        var local: Uri? = null
        var error: Throwable? = null
        LocalProxy.proxy(app, picked).subscribe({ local = it }, { error = it })
        repeat(5) { TestRxSchedulers.drainAllTasks() }
        error?.let { throw AssertionError("LocalProxy failed: $it", it) }

        assertEquals("content", local!!.scheme)
        assertEquals(app.packageName, local!!.authority)
        assertTrue("copied file exists", File(app.filesDir, "media/42").isFile)
    }

    @Test
    fun `diagnostic log can still be shared under the logs authority`() {
        val log = File(app.filesDir, "logs/mirza.log").apply { parentFile!!.mkdirs(); writeText("x") }

        val uri = FileProvider.getUriForFile(app, "${app.packageName}.logs", log)

        assertEquals("${app.packageName}.logs", uri.authority)
    }
}

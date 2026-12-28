package app.getmirza.keyboard.full

import app.getmirza.qalam.DeviceReport
import app.getmirza.qalam.Prefs
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.robolectric.RobolectricTestRunner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(RobolectricTestRunner::class)
class MirzaDeviceReportTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(context)

    @Test
    fun carriesThePhoneAndTheAppButNoHardwareNumber() {
        val body = DeviceReport.body(context, prefs)
        for (key in listOf("install_id", "app_id", "version", "model", "android", "screen")) {
            assertTrue(key, body.getString(key).isNotEmpty())
        }
        assertTrue(body.keys().asSequence().none { it.contains("imei") || it.contains("serial") })
    }

    @Test
    fun sentOncePerAccountAndAgainAfterAFailure() {
        val sent = mutableListOf<String>()
        prefs.userId = "a"
        DeviceReport.sendIfChanged(context, prefs) { sent += it; false }
        DeviceReport.sendIfChanged(context, prefs) { sent += it; true }
        DeviceReport.sendIfChanged(context, prefs) { sent += it; true }
        assertEquals(2, sent.size)
        prefs.userId = "b"
        DeviceReport.sendIfChanged(context, prefs) { sent += it; true }
        assertEquals(3, sent.size)
        assertEquals(prefs.installId, JSONObject(sent.last()).getString("install_id"))
    }
}

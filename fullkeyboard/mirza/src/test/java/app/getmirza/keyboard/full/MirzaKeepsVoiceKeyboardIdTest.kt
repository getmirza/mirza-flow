package app.getmirza.keyboard.full

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Owner, 27 Nov: one keyboard app, installed over the voice keyboard. Android keeps a keyboard enabled and selected
 * across an update only when its id (package/class) stays the same, so the full keyboard is declared under the voice
 * keyboard's class name, app.getmirza.qalam.FlowKeyboardService. The app is read as Android reads it: the merged
 * manifest. Qalam's own keyboard keeps its id too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaKeepsVoiceKeyboardIdTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `the app declares exactly one keyboard, with the voice keyboard's id, and it is the full keyboard`() {
        val imes = context.packageManager.queryIntentServices(
            Intent("android.view.InputMethod").setPackage(context.packageName), PackageManager.GET_META_DATA)
        assertEquals(imes.joinToString { it.serviceInfo.name }, 1, imes.size)
        val ime = imes.single().serviceInfo
        assertEquals("app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService", "${ime.packageName}/${ime.name}")
        assertTrue("runs the full keyboard", MirzaFullKeyboardService::class.java.isAssignableFrom(Class.forName(ime.name)))
        assertEquals(ime.name, ComponentNameOf.ime(context).substringAfter('/').let { if (it.startsWith(".")) context.packageName + it else it })
    }

    @Test
    fun `the voice keyboard app keeps its own id too`() {
        val voice = File("../../keyboard/src/main/AndroidManifest.xml").readText()
        assertTrue(Regex("""<service\s+android:name="app\.getmirza\.qalam\.FlowKeyboardService"""").containsMatchIn(voice))
        val stub = File("../../keyboard/src/voiceOnly/java/app/getmirza/qalam/FlowKeyboardService.kt").readText()
        assertTrue("the voice app's FlowKeyboardService is the voice keyboard", stub.contains(": VoiceKeyboardService()"))
        assertTrue("built only into the voice app", File("../../keyboard/build.gradle.kts").readText().contains("src/voiceOnly/java"))
    }

    // Owner, 24 Nov (merged from main, 3 Dec): Qalam has no keyboard any more; its manifest declares no input method,
    // so only the keyboard apps own a keyboard id.
    @Test
    fun `qalam declares no keyboard`() {
        val qalam = File("../../app/src/main/AndroidManifest.xml").readText()
        assertTrue("Qalam declares no input method", !qalam.contains("android.view.InputMethod"))
        assertTrue(!Regex("""<service\s+android:name="\.FlowKeyboardService"""").containsMatchIn(qalam))
        assertTrue(File("../../app/build.gradle.kts").readText().contains("applicationId = \"app.getmirza.qalam\""))
    }
}

private object ComponentNameOf {
    fun ime(context: android.content.Context) = MirzaOneSystemEntry.imeId(context)
}

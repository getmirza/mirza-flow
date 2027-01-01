package app.getmirza.keyboard.full

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Owner, 26 Dec 2026: something real against phishing. The keyboard warns when a card number goes into a risky place. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaCardGuardTest {
    private val kb = KeyboardHarness()
    private val card = "6037991234567893"

    @Before fun setUp() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions("app.getmirza.keyboard.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        kb.start()
    }
    @After fun tearDown() = kb.stop()

    @Test
    fun `a card number is told from other numbers`() {
        assertTrue(MirzaCardGuard.endsWithCard("کارت: 6037-9912-3456-7893"))
        assertTrue(MirzaCardGuard.endsWithCard("۶۰۳۷ ۹۹۱۲ ۳۴۵۶ ۷۸۹۳"))
        assertFalse("a wrong last digit", MirzaCardGuard.endsWithCard("6037991234567890"))
        assertFalse("fifteen digits", MirzaCardGuard.endsWithCard(card.dropLast(1)))
        assertFalse("a longer number", MirzaCardGuard.endsWithCard("12$card"))
    }

    private fun writeIn(app: String, text: String) {
        val info = EditorInfo().apply { packageName = app; inputType = InputType.TYPE_CLASS_NUMBER }
        kb.field.appReplace("")
        kb.im.restartInput(kb.field, info)
        kb.idle()
        kb.field.appReplace(text)
        kb.service.onUpdateSelection(0, 0, text.length, text.length, -1, -1)
        // Typing pauses, then the field is read on the reading worker.
        repeat(20) { kb.idle(100); Thread.sleep(10) }
    }

    @Test
    fun `a card number in a browser stays quiet, there is no sign of risk`() {
        writeIn("com.android.chrome", card)
        assertNull(kb.service.cardWarning)
    }

    @Test
    fun `the server can switch the warning off`() {
        app.getmirza.qalam.RemoteFlags.values = mapOf("risk_warning" to false)
        install("com.example.sana", "com.google.android.packageinstaller")
        try {
            writeIn("com.example.sana", card)
            assertNull(kb.service.cardWarning)
        } finally { app.getmirza.qalam.RemoteFlags.values = emptyMap() }
    }

    @Test
    fun `other numbers stay quiet`() {
        install("com.example.sana", "com.google.android.packageinstaller")
        writeIn("com.example.sana", "1234567812345678")
        assertNull(kb.service.cardWarning)
    }

    private fun install(app: String, installer: String) {
        val pm = shadowOf(RuntimeEnvironment.getApplication().packageManager)
        pm.installPackage(android.content.pm.PackageInfo().apply {
            packageName = app
            applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = app }
        })
        pm.setInstallSourceInfo(app, installer, installer)
    }

    @Test
    fun `an app that no store installed warns, a store app does not`() {
        install("com.example.sana", "com.google.android.packageinstaller")
        install("com.example.shop", "com.farsitel.bazaar")
        writeIn("com.example.shop", card)
        assertNull(kb.service.cardWarning)
        writeIn("com.example.sana", card)
        assertEquals(MirzaCardGuard.message(MirzaCardGuard.Reason.OUTSIDE_STORE), kb.service.cardWarning)
    }

    @Test
    fun `a warning closed once stays closed, after a restart of the keyboard too`() {
        install("com.example.sana", "com.google.android.packageinstaller")
        writeIn("com.example.sana", card)
        kb.service.cardWarningClose()
        assertNull(kb.service.cardWarning)
        kb.stop()
        kb.start()
        writeIn("com.example.sana", card)
        assertNull(kb.service.cardWarning)
        install("com.example.other", "com.google.android.packageinstaller")
        writeIn("com.example.other", card)
        assertEquals("closed for one app only", MirzaCardGuard.message(MirzaCardGuard.Reason.OUTSIDE_STORE), kb.service.cardWarning)
    }
}

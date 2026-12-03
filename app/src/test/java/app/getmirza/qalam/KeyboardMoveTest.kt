package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardMoveTest {
    @Test fun `someone who finished the old first run set up the keyboard, so sees the notice`() {
        assertEquals(KeyboardMove.SHOW, KeyboardMove.onStart(stored = null, firstRunDone = true))
    }

    @Test fun `a new install never sees it, even after its first run`() {
        assertEquals(KeyboardMove.NONE, KeyboardMove.onStart(stored = null, firstRunDone = false))
        assertEquals(KeyboardMove.NONE, KeyboardMove.onStart(stored = KeyboardMove.NONE, firstRunDone = true))
    }

    @Test fun `the answer is kept once given, so closing it is for good`() {
        assertEquals(KeyboardMove.CLOSED, KeyboardMove.onStart(stored = KeyboardMove.CLOSED, firstRunDone = true))
        assertEquals(KeyboardMove.SHOW, KeyboardMove.onStart(stored = KeyboardMove.SHOW, firstRunDone = true))
    }

    @Test fun `the link is the keyboard app's download`() {
        assertEquals("app.getmirza.keyboard", KeyboardMove.KEYBOARD_PACKAGE)
        assertEquals("https://getmirza.ir/app/beta/keyboard/mirza-keyboard.apk", KeyboardMove.DOWNLOAD_URL)
    }

    @Test fun `qalam declares no keyboard, no bubble and no accessibility service`() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("android.view.InputMethod"))
        assertFalse(manifest.contains("FlowKeyboardService"))
        assertFalse(manifest.contains("FlowBubbleService"))
        assertFalse(manifest.contains("SYSTEM_ALERT_WINDOW"))
        assertFalse(manifest.contains("AccessibilityService"))
        assertFalse(manifest.contains("BIND_ACCESSIBILITY_SERVICE"))
        // Without it Android 11+ hides the keyboard app and the notice always offers the download.
        assertTrue(manifest.contains("<package android:name=\"${KeyboardMove.KEYBOARD_PACKAGE}\" />"))
    }
}

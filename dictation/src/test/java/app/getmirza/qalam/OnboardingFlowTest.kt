package app.getmirza.qalam

import app.getmirza.qalam.OnboardingStep.BUBBLE
import app.getmirza.qalam.OnboardingStep.DOWNLOAD
import app.getmirza.qalam.OnboardingStep.KEYBOARD
import app.getmirza.qalam.OnboardingStep.MODE
import app.getmirza.qalam.OnboardingStep.READY
import app.getmirza.qalam.OnboardingStep.SIGN_IN
import app.getmirza.qalam.OnboardingStep.TRY
import app.getmirza.qalam.OnboardingStep.WELCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test

class OnboardingFlowTest {
    // ---- Order of the steps -------------------------------------------------------------------------

    @Test fun `welcome leads to the mode choice`() {
        assertEquals(MODE, OnboardingFlow.afterWelcome())
    }

    @Test fun `offline without the engine goes to the download`() {
        assertEquals(DOWNLOAD, OnboardingFlow.afterMode(ProcessingMode.OFFLINE, signedIn = false, offlineReady = false))
    }

    @Test fun `offline with the engine already there skips the download`() {
        assertEquals(KEYBOARD, OnboardingFlow.afterMode(ProcessingMode.OFFLINE, signedIn = false, offlineReady = true))
    }

    @Test fun `online without an account goes to sign in`() {
        assertEquals(SIGN_IN, OnboardingFlow.afterMode(ProcessingMode.ONLINE, signedIn = false, offlineReady = false))
    }

    @Test fun `online with an account skips sign in`() {
        assertEquals(KEYBOARD, OnboardingFlow.afterMode(ProcessingMode.ONLINE, signedIn = true, offlineReady = false))
    }

    @Test fun `signing in goes to the keyboard`() {
        assertEquals(KEYBOARD, OnboardingFlow.afterSignIn())
    }

    @Test fun `download stays on the step until the engine is ready`() {
        assertEquals(DOWNLOAD, OnboardingFlow.afterDownload(ready = false))
        assertEquals(KEYBOARD, OnboardingFlow.afterDownload(ready = true))
    }

    @Test fun `keyboard cannot advance while anything is missing`() {
        for (on in listOf(false, true)) for (inUse in listOf(false, true)) for (mic in listOf(false, true)) {
            val complete = on && inUse && mic
            val expected = if (complete) BUBBLE else KEYBOARD
            assertEquals("on=$on inUse=$inUse mic=$mic", expected, OnboardingFlow.afterKeyboard(on, inUse, mic))
        }
    }

    @Test fun `bubble step always leads to the try-out`() {
        assertEquals(TRY, OnboardingFlow.afterBubble())
    }

    @Test fun `try-out leads to ready`() {
        assertEquals(READY, OnboardingFlow.afterTry())
    }

    // ---- Back ---------------------------------------------------------------------------------------

    @Test fun `sign in and download go back to the mode choice`() {
        assertEquals(MODE, OnboardingFlow.backFrom(SIGN_IN))
        assertEquals(MODE, OnboardingFlow.backFrom(DOWNLOAD))
    }

    @Test fun `other steps have no back`() {
        for (s in listOf(WELCOME, MODE, KEYBOARD, BUBBLE, TRY, READY)) assertNull(s.name, OnboardingFlow.backFrom(s))
    }

    // ---- Restoring a saved step ---------------------------------------------------------------------

    @Test fun `unknown or empty saved step starts at welcome`() {
        assertEquals(WELCOME, OnboardingFlow.restore("", signedIn = false, offlineReady = false))
        assertEquals(WELCOME, OnboardingFlow.restore("SOMETHING_OLD", signedIn = true, offlineReady = true))
    }

    @Test fun `the old step name EVERYWHERE restores to ready`() {
        assertEquals(READY, OnboardingFlow.restore("EVERYWHERE", signedIn = false, offlineReady = false))
    }

    @Test fun `a saved step keeps its place`() {
        assertEquals(MODE, OnboardingFlow.restore("MODE", signedIn = false, offlineReady = false))
        assertEquals(BUBBLE, OnboardingFlow.restore("BUBBLE", signedIn = false, offlineReady = false))
        assertEquals(TRY, OnboardingFlow.restore("TRY", signedIn = false, offlineReady = false))
        assertEquals(READY, OnboardingFlow.restore("READY", signedIn = false, offlineReady = false))
    }

    @Test fun `saved sign in is skipped once signed in`() {
        assertEquals(SIGN_IN, OnboardingFlow.restore("SIGN_IN", signedIn = false, offlineReady = false))
        assertEquals(KEYBOARD, OnboardingFlow.restore("SIGN_IN", signedIn = true, offlineReady = false))
    }

    @Test fun `saved download is skipped once the engine is ready`() {
        assertEquals(DOWNLOAD, OnboardingFlow.restore("DOWNLOAD", signedIn = false, offlineReady = false))
        assertEquals(KEYBOARD, OnboardingFlow.restore("DOWNLOAD", signedIn = false, offlineReady = true))
    }

    // ---- The keyboard-only path (card «راه‌اندازی کیبرد صوتی»: no accessibility or overlay question) ------

    /** Walks the first run as a user who only wants the keyboard: every answer the shortest, the bubble declined. */
    private fun keyboardOnlyPath(mode: ProcessingMode): List<OnboardingStep> {
        val path = mutableListOf(WELCOME)
        path += OnboardingFlow.afterWelcome()
        path += OnboardingFlow.afterMode(mode, signedIn = false, offlineReady = false)
        path += if (mode == ProcessingMode.ONLINE) OnboardingFlow.afterSignIn() else OnboardingFlow.afterDownload(ready = true)
        path += OnboardingFlow.afterKeyboard(on = true, inUse = true, mic = true)
        path += OnboardingFlow.afterBubble() // «فعلاً نمی‌خواهم»
        path += OnboardingFlow.afterTry()
        return path
    }

    @Test fun `offline keyboard-only path reaches the try-out without signing in`() {
        assertEquals(listOf(WELCOME, MODE, DOWNLOAD, KEYBOARD, BUBBLE, TRY, READY), keyboardOnlyPath(ProcessingMode.OFFLINE))
    }

    @Test fun `online keyboard-only path signs in and reaches the try-out`() {
        assertEquals(listOf(WELCOME, MODE, SIGN_IN, KEYBOARD, BUBBLE, TRY, READY), keyboardOnlyPath(ProcessingMode.ONLINE))
    }

    @Test fun `the try-out comes after the keyboard step and never before it`() {
        for (mode in ProcessingMode.entries) {
            val path = keyboardOnlyPath(mode)
            assertTrue(mode.name, path.indexOf(KEYBOARD) < path.indexOf(TRY))
        }
    }

    /**
     * The overlay («نمایش روی برنامه‌ها») and accessibility permissions belong to the floating bubble only. The first
     * run must not ask for them, on either answer of the bubble step: the Activity sets the bubble up after the end.
     * A guard on the source, because these questions are Android calls the JVM tests cannot see.
     */
    @Test fun `the first run never asks for the overlay or accessibility permission`() {
        val forbidden = listOf(
            "ACTION_MANAGE_OVERLAY_PERMISSION", "canDrawOverlays", "SYSTEM_ALERT_WINDOW",
            "ACTION_ACCESSIBILITY_SETTINGS", "AccessibilityManager", "enabled_accessibility_services",
            "FlowBubbleService", "KeyboardScreen",
        )
        for (name in listOf("OnboardingScreen.kt", "OnboardingFlow.kt")) {
            val source = File("src/main/java/app/getmirza/qalam/$name")
            assertTrue("missing ${source.absolutePath}", source.isFile)
            val text = source.readText()
            for (word in forbidden) assertFalse("$name mentions $word", text.contains(word))
        }
    }

    // ---- Changing the processing mode later, from settings («شیوهٔ پردازش») ------------------------------

    @Test fun `choosing the same mode changes nothing`() {
        for (mode in ProcessingMode.entries) for (ready in listOf(false, true)) {
            assertEquals(ModeChange.NONE, OnboardingFlow.modeChange(current = mode, chosen = mode, engineReady = ready))
        }
    }

    @Test fun `switching to offline without the engine starts the download`() {
        assertEquals(ModeChange.SWITCH_AND_DOWNLOAD, OnboardingFlow.modeChange(ProcessingMode.ONLINE, ProcessingMode.OFFLINE, engineReady = false))
    }

    @Test fun `switching to offline with the engine on the phone only switches`() {
        assertEquals(ModeChange.SWITCH, OnboardingFlow.modeChange(ProcessingMode.ONLINE, ProcessingMode.OFFLINE, engineReady = true))
    }

    @Test fun `switching to online never downloads`() {
        for (ready in listOf(false, true)) {
            assertEquals(ModeChange.SWITCH, OnboardingFlow.modeChange(ProcessingMode.OFFLINE, ProcessingMode.ONLINE, engineReady = ready))
        }
    }

    @Test fun `the saved setting maps to the mode both ways`() {
        for (mode in ProcessingMode.entries) assertEquals(mode, ProcessingMode.of(useOfflineModel = mode.useOfflineModel))
    }
}

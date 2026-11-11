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
import org.junit.Assert.assertNull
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
}

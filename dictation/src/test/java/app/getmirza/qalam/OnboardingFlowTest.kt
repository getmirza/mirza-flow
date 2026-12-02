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

    @Test fun `qalam shows welcome, download and keyboard`() {
        assertEquals(listOf(WELCOME, DOWNLOAD, KEYBOARD), OnboardingFlow.shown(tryScreen = false))
    }

    @Test fun `the keyboard app ends with the try screen, with no success page after it`() {
        assertEquals(listOf(WELCOME, DOWNLOAD, KEYBOARD, TRY), OnboardingFlow.shown(tryScreen = true))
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
            for (tryScreen in listOf(false, true)) {
                // The keyboard app asks for the microphone on its try screen (owner, 1 Dec: no page of its own).
                val complete = on && inUse && (mic || tryScreen)
                val expected = if (!complete) KEYBOARD else if (tryScreen) TRY else READY
                assertEquals("on=$on inUse=$inUse mic=$mic try=$tryScreen", expected,
                    OnboardingFlow.afterKeyboard(on, inUse, mic, tryScreen))
            }
        }
    }

    @Test fun `the keyboard app goes to its try screen once the keyboard is ready`() {
        assertEquals(TRY, OnboardingFlow.afterKeyboard(on = true, inUse = true, mic = true, tryScreen = true))
    }

    @Test fun `the keyboard app needs no microphone step before its try screen`() {
        // Owner, 1 Dec: the separate microphone page added a tap; Android asks on the first tap of the keyboard's mic.
        assertEquals(TRY, OnboardingFlow.afterKeyboard(on = true, inUse = true, mic = false, tryScreen = true))
    }

    @Test fun `qalam still waits for the microphone`() {
        assertEquals(KEYBOARD, OnboardingFlow.afterKeyboard(on = true, inUse = true, mic = false, tryScreen = false))
    }

    // Owner, 1 Dec (phone test of alpha52): the «عالی شد!» page added nothing. The try screen says it worked, and
    // «تمام» there ends the run.
    @Test fun `a try ends the run, with text or skipped`() {
        assertEquals(READY, OnboardingFlow.afterTry("سلام، فردا جلسه داریم."))
        assertEquals(READY, OnboardingFlow.afterTry("  "))
    }

    @Test fun `a saved success page from an older version ends the run`() {
        assertEquals(READY, OnboardingFlow.restore("DONE", signedIn = false, offlineReady = false))
    }


    // ---- Back ---------------------------------------------------------------------------------------

    @Test fun `sign in and download go back to the welcome page`() {
        assertEquals(WELCOME, OnboardingFlow.backFrom(SIGN_IN))
        assertEquals(WELCOME, OnboardingFlow.backFrom(DOWNLOAD))
    }

    @Test fun `other steps have no back`() {
        for (s in listOf(WELCOME, MODE, KEYBOARD, BUBBLE, TRY, OnboardingStep.DONE, READY)) assertNull(s.name, OnboardingFlow.backFrom(s))
    }

    // ---- Restoring a saved step ---------------------------------------------------------------------

    @Test fun `unknown or empty saved step starts at welcome`() {
        assertEquals(WELCOME, OnboardingFlow.restore("", signedIn = false, offlineReady = false))
        assertEquals(WELCOME, OnboardingFlow.restore("SOMETHING_OLD", signedIn = true, offlineReady = true))
    }

    @Test fun `a turn of the phone on the try screen does not end the first run`() {
        // Owner, 30 Nov (Hamidi's «Friction»): the try screen is where the user first sees Mirza write. Restoring it
        // to READY ended the run and opened Settings with the prices. It goes back through the keyboard check, which
        // passes straight on to the try screen when the keyboard is still on and chosen (the keyboard app asks for the
        // microphone on the try screen itself, owner 1 Dec).
        assertEquals(KEYBOARD, OnboardingFlow.restore("TRY", signedIn = false, offlineReady = false))
        assertEquals(TRY, OnboardingFlow.afterKeyboard(on = true, inUse = true, mic = true, tryScreen = true))
    }

    @Test fun `the try is done only when dictated text reached the field`() {
        assertEquals(false, OnboardingFlow.tried(""))
        assertEquals(false, OnboardingFlow.tried("   \n"))
        assertEquals(true, OnboardingFlow.tried("سلام"))
    }

    @Test fun `the old step name EVERYWHERE restores to ready`() {
        assertEquals(READY, OnboardingFlow.restore("EVERYWHERE", signedIn = false, offlineReady = false))
    }

    @Test fun `a saved step keeps its place`() {
        // Screens no longer shown restore to where their work is done now.
        assertEquals(WELCOME, OnboardingFlow.restore("MODE", signedIn = false, offlineReady = false))
        assertEquals(KEYBOARD, OnboardingFlow.restore("SIGN_IN", signedIn = true, offlineReady = false))
        assertEquals(READY, OnboardingFlow.restore("BUBBLE", signedIn = false, offlineReady = false))
        assertEquals(READY, OnboardingFlow.restore("READY", signedIn = false, offlineReady = false))
    }

    @Test fun `a saved sign in goes to the welcome page, or on once signed in`() {
        assertEquals(WELCOME, OnboardingFlow.restore("SIGN_IN", signedIn = false, offlineReady = false))
        assertEquals(KEYBOARD, OnboardingFlow.restore("SIGN_IN", signedIn = true, offlineReady = false))
    }

    @Test fun `saved download is skipped once the engine is ready`() {
        assertEquals(DOWNLOAD, OnboardingFlow.restore("DOWNLOAD", signedIn = false, offlineReady = false))
        assertEquals(KEYBOARD, OnboardingFlow.restore("DOWNLOAD", signedIn = false, offlineReady = true))
    }

    // Review of alpha62, finding 5: on mobile data the button says so, with the real size, before the download starts.
    @Test fun `the download button names mobile data and the size when the network is metered`() {
        assertEquals("ادامه", OnboardingFlow.downloadLabel(metered = false, downloadMb = 43))
        assertEquals("دانلود با اینترنت همراه (۴۳ مگابایت)", OnboardingFlow.downloadLabel(metered = true, downloadMb = 43))
        assertEquals("ادامه", OnboardingFlow.downloadLabel(metered = true, downloadMb = null))
        // Coordinator, 2 Dec: with no network the button never offers a download.
        assertEquals("اینترنت وصل نیست", OnboardingFlow.downloadLabel(metered = true, downloadMb = 43, online = false))
        assertEquals("اینترنت وصل نیست", OnboardingFlow.downloadLabel(metered = false, downloadMb = 43, online = false))
    }

    // Review of alpha62, finding 7: a failed download ends the wait, so a later download does not jump on by itself.
    @Test fun `after one tap the step goes on when the download is done, and stops waiting when it failed`() {
        assertEquals(OnboardingFlow.DownloadWait.GO_ON, OnboardingFlow.downloadWait(waiting = true, ready = true, downloading = false))
        assertEquals(OnboardingFlow.DownloadWait.WAIT, OnboardingFlow.downloadWait(waiting = true, ready = false, downloading = true))
        assertEquals(OnboardingFlow.DownloadWait.STOP, OnboardingFlow.downloadWait(waiting = true, ready = false, downloading = false))
        assertEquals(OnboardingFlow.DownloadWait.STOP, OnboardingFlow.downloadWait(waiting = false, ready = true, downloading = false))
    }

    // Alpha66 emulator check: back from «مدل را از گوشی دیگری داری؟» with the model installed, the download step goes on
    // by itself; it stays while nothing is on the phone.
    @Test fun `back on the download step with the model on the phone goes on`() {
        assertEquals(OnboardingStep.KEYBOARD, OnboardingFlow.onReturn(OnboardingStep.DOWNLOAD, offlineReady = true))
        assertEquals(OnboardingStep.DOWNLOAD, OnboardingFlow.onReturn(OnboardingStep.DOWNLOAD, offlineReady = false))
        assertEquals(OnboardingStep.TRY, OnboardingFlow.onReturn(OnboardingStep.TRY, offlineReady = true))
    }
}

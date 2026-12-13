package app.getmirza.qalam

import app.getmirza.qalam.OnboardingStep.BUBBLE
import app.getmirza.qalam.OnboardingStep.CLOSING
import app.getmirza.qalam.OnboardingStep.DOWNLOAD
import app.getmirza.qalam.OnboardingStep.KEYBOARD
import app.getmirza.qalam.OnboardingStep.MODE
import app.getmirza.qalam.OnboardingStep.READY
import app.getmirza.qalam.OnboardingStep.SIGN_IN
import app.getmirza.qalam.OnboardingStep.TRY
import app.getmirza.qalam.OnboardingStep.WELCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingFlowTest {
    // ---- Order of the steps -------------------------------------------------------------------------

    @Test fun `qalam shows welcome, download and keyboard`() {
        assertEquals(listOf(WELCOME, DOWNLOAD, KEYBOARD), OnboardingFlow.shown(tryScreen = false))
    }

    @Test fun `qalam without the keyboard shows welcome and download only`() {
        assertEquals(listOf(WELCOME, DOWNLOAD), OnboardingFlow.shown(tryScreen = false, keyboardStep = false))
    }

    @Test fun `without the keyboard step the run ends where the keyboard would come`() {
        assertEquals(READY, OnboardingFlow.afterKeyboard(on = false, inUse = false, mic = false, tryScreen = false, keyboardStep = false))
    }

    // Owner, 3 Dec (replaces 1 Dec «no page after the try»): the run ends with a closing screen after the try.
    @Test fun `the keyboard app ends with the try screen and then the closing screen`() {
        assertEquals(listOf(WELCOME, DOWNLOAD, KEYBOARD, TRY, CLOSING), OnboardingFlow.shown(tryScreen = true))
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

    // Owner, 3 Dec: the try (with text or skipped) leads to the closing screen; its one button ends the run. Before
    // (1 Dec) the try ended the run, with no page after it.
    @Test fun `a try leads to the closing screen, with text or skipped, and the closing screen ends the run`() {
        assertEquals(CLOSING, OnboardingFlow.afterTry("سلام، فردا جلسه داریم."))
        assertEquals(CLOSING, OnboardingFlow.afterTry("  "))
        assertEquals(READY, OnboardingFlow.afterClosing())
    }

    @Test fun `the closing screen shows once - a turn of the phone keeps it, and once done the run stays done`() {
        assertEquals(CLOSING, OnboardingFlow.restore("CLOSING", signedIn = false, offlineReady = false))
        assertEquals(READY, OnboardingFlow.restore(OnboardingFlow.afterClosing().name, signedIn = true, offlineReady = true))
    }

    // Owner, 3 Dec: one full-width button at the bottom of the try screen: «رد شدن» before text came, «ادامه» (main
    // style) after.
    @Test fun `the try screen's button reads «رد شدن» before a try and «ادامه» after it`() {
        assertEquals(OnboardingFlow.TryButton("رد شدن", primary = false), OnboardingFlow.tryButton("", dictated = true))
        assertEquals(OnboardingFlow.TryButton("رد شدن", primary = false), OnboardingFlow.tryButton("  \n", dictated = true))
        assertEquals(OnboardingFlow.TryButton("رد شدن", primary = false), OnboardingFlow.tryButton("سلام", dictated = false))
        assertEquals(OnboardingFlow.TryButton("ادامه", primary = true), OnboardingFlow.tryButton("سلام", dictated = true))
    }

    // The funnel keeps its order: the try's step, then the closing step.
    @Test fun `leaving the try and then the closing screen sends their steps in that order`() {
        val sent = ArrayList<String>()
        val run = FirstRun(object : FirstRun.Store {
            override val installId = "i"
            override val installedAtMs = 0L
            private val keys = HashSet<String>()
            override fun sent(key: String) = key in keys
            override fun markSent(key: String) { keys += key }
        }, now = { 1L }, send = { _, props, done -> sent += "${props["step"]}:${props["result"]}"; done(true) })
        OnboardingFlow.leaveTry(run, "سلام", dictated = true)
        OnboardingFlow.leaveClosing(run)
        assertEquals(listOf("try_it:done", "closing:done"), sent)
        assertTrue("the closing step comes after the try in the funnel",
            FirstRun.Step.CLOSING.ordinal == FirstRun.Step.TRY_IT.ordinal + 1)
    }

    @Test fun `the closing screen's status line says the gift or plan when it is known`() {
        val gift = DictationSubscription(true, 2700, "2099-01-01T00:00:00", 0, 2, trial = true)
        assertEquals("هدیه‌ی ثبت‌نام: ۴۵ دقیقه مانده", OnboardingFlow.statusLine(gift, signedIn = true, nowMs = 0L))
        // A plan shows no amount (owner, 3 Dec).
        val plan = DictationSubscription(true, 5 * 3600, "2099-01-01T00:00:00", 0, 2, trial = false)
        assertEquals("دیکته‌ی آنلاین: فعال", OnboardingFlow.statusLine(plan, signedIn = true, nowMs = 0L))
        assertEquals(null, OnboardingFlow.statusLine(null, signedIn = true, nowMs = 0L))
        assertTrue(OnboardingFlow.statusLine(null, signedIn = false, nowMs = 0L)!!.contains("آفلاین"))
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
        assertEquals(false, OnboardingFlow.tried("", dictated = true))
        assertEquals(false, OnboardingFlow.tried("   \n", dictated = true))
        assertEquals(true, OnboardingFlow.tried("سلام", dictated = true))
        // Review, 3 Dec: typed text is no try (the field took keys, not the voice).
        assertEquals(false, OnboardingFlow.tried("سلام", dictated = false))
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

    @Test fun `the try's mark is set only by dictated text written into a field, and leaving the try clears it`() {
        TryMark.reset()
        var told = 0
        TryMark.onWritten = { told++ }
        try {
        assertEquals(false, TryMark.dictated)
        TryMark.listening = false // the try screen is behind another app: a dictation there is not the try
        TryMark.written(true)
        assertEquals(false, TryMark.dictated)
        assertEquals(0, told)
        TryMark.listening = true
        TryMark.written(false) // the dictation found no place in the field
        assertEquals(false, TryMark.dictated)
        assertEquals(0, told)
        TryMark.written(true)
        assertEquals(true, TryMark.dictated)
        assertEquals(1, told) // the try screen is told at once, no guessing at a delay
        TryMark.reset()
        assertEquals(false, TryMark.dictated) // a later visit starts again, typed text does not count
        } finally { TryMark.onWritten = null; TryMark.listening = true; TryMark.reset() }
    }

    // Owner, 3 Dec (alpha72 phone): the welcome did not say offline is free and also turns speech into text, and had
    // no clear main action. Two choices, said plainly; owner, 4 Dec: the offline one in one line.
    @Test fun `the welcome offers two choices - online with the free week, offline free for ever in one line`() {
        val c = OnboardingFlow.welcomeChoices()
        assertEquals("آنلاین", c.onlineTitle)
        assertEquals("بهترین کیفیت و متن مرتب. با ورود، یک هفته رایگان.", c.onlineLine)
        assertEquals("آفلاین", c.offlineTitle)
        assertEquals("رایگان برای همیشه، بدون حساب، روی خود گوشی.", c.offlineLine)
        assertEquals("ادامه‌ی آفلاین", c.offlineAction)
    }

    // Owner, 3 Dec: "the descriptions are useless to the user; if we introduce 3 features, think about which". The
    // three that bring the most, as benefits; the rewrite named as it is in the bar.
    @Test fun `the closing screen names three features as benefits - dictation, one-tap rewrite, swipe typing`() {
        val full = OnboardingFlow.closingTips(fullKeyboard = true)
        assertEquals(listOf(OnboardingFlow.Tip.DICTATION, OnboardingFlow.Tip.REWRITE, OnboardingFlow.Tip.SWIPE), full.map { it.kind })
        assertEquals(listOf("حرف بزنید، می‌نویسد", "بازنویسی با یک لمس", "تایپ با کشیدن انگشت"), full.map { it.title })
        assertTrue(full[1].line, full[1].line.contains("هوش مصنوعی میرزا"))
        assertTrue(full.none { it.line.contains("فاصله") || it.line.contains("«…»") })
        // The voice keyboard has no rewrite bar and no swipe: only dictation.
        assertEquals(listOf(OnboardingFlow.Tip.DICTATION), OnboardingFlow.closingTips(fullKeyboard = false).map { it.kind })
    }

    // Owner, 13 Dec: users tapped the picture of Android's next screen as if it were the setting. The picture now does
    // what the button does, and says it is only an example.
    @Test fun `the keyboard step action follows the state of the keyboard`() {
        assertEquals(OnboardingFlow.KeyboardAction.OPEN_LIST, OnboardingFlow.keyboardAction(on = false, inUse = false))
        assertEquals(OnboardingFlow.KeyboardAction.OPEN_PICKER, OnboardingFlow.keyboardAction(on = true, inUse = false))
        assertEquals(OnboardingFlow.KeyboardAction.ASK_MICROPHONE, OnboardingFlow.keyboardAction(on = true, inUse = true))
    }

    @Test fun `a tap on the picture runs the same action as the button in each of the three cases`() {
        for (action in OnboardingFlow.KeyboardAction.values()) {
            val ranByButton = mutableListOf<OnboardingFlow.KeyboardAction>()
            val buttonEvents = mutableListOf<String>()
            OnboardingFlow.keyboardTaps(action, { ranByButton += it }) { name, _ -> buttonEvents += name }.onButton()
            val ranByPicture = mutableListOf<OnboardingFlow.KeyboardAction>()
            val pictureEvents = mutableListOf<Pair<String, Map<String, Any?>>>()
            OnboardingFlow.keyboardTaps(action, { ranByPicture += it }) { name, props -> pictureEvents += name to props }.onPicture()
            assertEquals(listOf(action), ranByButton)
            assertEquals(ranByButton, ranByPicture)
            // The button records nothing of its own here (its event is part of the action); the picture records one hint event.
            assertTrue(buttonEvents.isEmpty())
            assertEquals(listOf("onboarding_keyboard_hint_tapped" to mapOf<String, Any?>("step" to action.step)), pictureEvents)
        }
    }

    @Test fun `the picture is marked as an example in the two picture cases only`() {
        val list = OnboardingFlow.keyboardPreview(OnboardingFlow.KeyboardAction.OPEN_LIST)
        val picker = OnboardingFlow.keyboardPreview(OnboardingFlow.KeyboardAction.OPEN_PICKER)
        assertEquals(list, picker)
        assertEquals("نمونه‌ی صفحه‌ی بعد", list?.caption)
        assertEquals("با دکمه‌ی پایین به آنجا بروید", list?.pointer)
        assertTrue(list?.description, list?.description?.contains("دکمه‌ی پایین") == true)
        assertNull(OnboardingFlow.keyboardPreview(OnboardingFlow.KeyboardAction.ASK_MICROPHONE))
        // Persian rules: no Latin letters, no «هٔ».
        val fa = listOfNotNull(list?.caption, list?.pointer, list?.description).joinToString(" ")
        assertTrue(fa, !Regex("[A-Za-z]").containsMatchIn(fa) && !fa.contains("هٔ"))
    }
}

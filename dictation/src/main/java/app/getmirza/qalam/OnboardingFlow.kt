package app.getmirza.qalam

/** The first-run steps, in the order the user meets them. Saved by name in prefs (see [OnboardingFlow.restore]). */
enum class OnboardingStep { WELCOME, MODE, SIGN_IN, DOWNLOAD, KEYBOARD, FROM, MODELS, BUBBLE, TRY, DONE, READY, CLOSING }

/** How dictation is processed, chosen once in the first run. [OFFLINE] is `Prefs.useOfflineModel = true`. */
enum class ProcessingMode { OFFLINE, ONLINE }

/**
 * The first run's decisions, with no Android in them, so they can be tested on the JVM. [OnboardingScreen] asks
 * these questions and shows whatever step comes back.
 */
object OnboardingFlow {
    /** Back on [step] from another screen: the download step goes on once the model is on the phone (a pack import). */
    fun onReturn(step: OnboardingStep, offlineReady: Boolean): OnboardingStep =
        if (step == OnboardingStep.DOWNLOAD && offlineReady) afterDownload(ready = true) else step

    /** After one tap on «ادامه» started the download: go on when it is done; a failed one ends the wait (review of alpha62). */
    enum class DownloadWait { GO_ON, WAIT, STOP }

    fun downloadWait(waiting: Boolean, ready: Boolean, downloading: Boolean): DownloadWait = when {
        !waiting -> DownloadWait.STOP
        ready -> DownloadWait.GO_ON
        downloading -> DownloadWait.WAIT
        else -> DownloadWait.STOP
    }

    /**
     * The download step's button (review of alpha62): on mobile data it says so, with what is still to download in
     * megabytes (the engine and the model; [OfflineModels.downloadMb]), before anything starts; otherwise «ادامه».
     */
    fun downloadLabel(metered: Boolean, downloadMb: Int?, online: Boolean = true): String {
        // No network: never offer a download (coordinator, 2 Dec); the link to a file from another phone stands out.
        if (!online) return tr("اینترنت وصل نیست", "No internet connection")
        if (!metered || downloadMb == null) return tr("ادامه", "Continue")
        return tr("دانلود با اینترنت همراه (${Dates.persianDigits(downloadMb.toString())} مگابایت)", "Download on mobile data ($downloadMb MB)")
    }

    /**
     * Owner, 21 Nov: "the first run is far too complicated; fewer taps". The run is now three screens: welcome (sign
     * in right there, or «بدون حساب» for offline), the download for offline, the keyboard; then the home page. The
     * mode, sign-in, floating button, try-out and ready screens are no longer shown; their names stay so a saved step
     * still restores (see [restore]). The floating button is offered on the home page; trying is done there too.
     */
    fun shown(tryScreen: Boolean, keyboardStep: Boolean = true, fromStep: Boolean = false, modelsStep: Boolean = false): List<OnboardingStep> =
        listOf(OnboardingStep.WELCOME, OnboardingStep.DOWNLOAD) +
            (if (keyboardStep) listOf(OnboardingStep.KEYBOARD) else emptyList()) +
            (if (tryScreen && fromStep) listOf(OnboardingStep.FROM) else emptyList()) +
            (if (tryScreen && modelsStep) listOf(OnboardingStep.MODELS) else emptyList()) +
            if (tryScreen) listOf(OnboardingStep.TRY, OnboardingStep.CLOSING) else emptyList()

    /** Offline needs the engine on the phone (skipped when it is already there); online needs an account. */
    fun afterMode(mode: ProcessingMode, signedIn: Boolean, offlineReady: Boolean): OnboardingStep = when (mode) {
        ProcessingMode.OFFLINE -> if (offlineReady) OnboardingStep.KEYBOARD else OnboardingStep.DOWNLOAD
        ProcessingMode.ONLINE -> if (signedIn) OnboardingStep.KEYBOARD else OnboardingStep.SIGN_IN
    }

    fun afterSignIn(): OnboardingStep = OnboardingStep.KEYBOARD

    /**
     * What the funnel learns from a step change: the step, the one left, and the seconds spent on that one. Only
     * kinds and numbers, never text. [from] is null on the first screen of a run.
     */
    fun stepProps(step: OnboardingStep, from: OnboardingStep?, spentMs: Long): Map<String, Any?> = buildMap {
        put("step", step.name.lowercase())
        if (from != null) {
            put("from", from.name.lowercase())
            put("prev_s", (spentMs.coerceAtLeast(0) / 1000).toInt())
        }
    }

    /** The user left the app (home, another app) while [step] showed: where, and after how many seconds on it. */
    fun leaveProps(step: OnboardingStep, spentMs: Long): Map<String, Any?> =
        mapOf("step" to step.name.lowercase(), "s" to (spentMs.coerceAtLeast(0) / 1000).toInt())

    fun afterDownload(ready: Boolean): OnboardingStep = if (ready) OnboardingStep.KEYBOARD else OnboardingStep.DOWNLOAD

    /**
     * The keyboard step is done when the keyboard is on in Android's list and in use. Qalam also waits for the
     * microphone; the keyboard app ([tryScreen]) asks for it on its try screen, at the first tap of the keyboard's
     * microphone (owner, 1 Dec: a page of its own was one tap too many). Without [keyboardStep] (Qalam, which has no
     * keyboard since owner, 24 Nov) the run ends where the keyboard would come.
     */
    fun afterKeyboard(on: Boolean, inUse: Boolean, mic: Boolean, tryScreen: Boolean, keyboardStep: Boolean = true, askFrom: Boolean = false, askModels: Boolean = false): OnboardingStep = when {
        !keyboardStep -> OnboardingStep.READY
        !(on && inUse && (mic || tryScreen)) -> OnboardingStep.KEYBOARD
        tryScreen && askFrom -> OnboardingStep.FROM
        tryScreen && askModels -> OnboardingStep.MODELS
        tryScreen -> OnboardingStep.TRY
        else -> OnboardingStep.READY
    }

    /**
     * «قبلاً با کدام کیبورد تایپ می‌کردید؟» (owner, 15 Dec 2026): the full keyboard asks once, after it is on and before
     * the try screen, so the person tries it already laid out like the keyboard their hands know.
     */
    fun afterFrom(askModels: Boolean = false): OnboardingStep = if (askModels) OnboardingStep.MODELS else OnboardingStep.TRY

    /**
     * «مدل‌های میرزا» (owner, 15 Dec 2026): after the layout question and before the try screen, so the swipe the
     * person tries already has its model when they chose to download it.
     */
    fun afterModels(): OnboardingStep = OnboardingStep.TRY


    /** The step the «برگشت» button goes to, or null when the step has none. */
    fun backFrom(step: OnboardingStep): OnboardingStep? = when (step) {
        OnboardingStep.SIGN_IN, OnboardingStep.DOWNLOAD -> OnboardingStep.WELCOME
        else -> null
    }

    /**
     * The step to show for a saved name (a turn of the phone, or the app coming back). Names from older versions:
     * «EVERYWHERE» (before 0.13.1) is the end; anything unknown starts again. A step whose work is already done
     * (signed in, engine on the phone) moves on.
     */
    fun restore(saved: String, signedIn: Boolean, offlineReady: Boolean, onePage: Boolean = false): OnboardingStep {
        val step = if (saved == "EVERYWHERE") OnboardingStep.READY
        else OnboardingStep.entries.firstOrNull { it.name == saved } ?: OnboardingStep.WELCOME
        return when (step) {
            // Screens that are no longer shown: the welcome page does their work now, or the run is done.
            OnboardingStep.MODE, OnboardingStep.SIGN_IN -> if (signedIn) OnboardingStep.KEYBOARD else OnboardingStep.WELCOME
            OnboardingStep.BUBBLE -> OnboardingStep.READY
            // «عالی شد!» is no longer shown (owner, 1 Dec): the try screen ends the run.
            OnboardingStep.DONE -> OnboardingStep.READY
            // The try screen goes back through the keyboard check, which passes on to it again when all is still on
            // (owner, 30 Nov: a turn of the phone must not skip the moment the user first sees Mirza write).
            OnboardingStep.TRY -> OnboardingStep.KEYBOARD
            // The question of the keyboard before comes again through the keyboard check, only while unanswered.
            OnboardingStep.FROM -> OnboardingStep.KEYBOARD
            // The models page likewise, only while unanswered.
            OnboardingStep.MODELS -> OnboardingStep.KEYBOARD
            // One page only: a run an older version left on the download goes back to that page.
            OnboardingStep.DOWNLOAD -> if (offlineReady) OnboardingStep.KEYBOARD else if (onePage) OnboardingStep.WELCOME else step
            else -> step
        }
    }

    /**
     * The try screen is done once dictated text reached its field: a dictation wrote text ([dictated], the first
     * dictation's mark) and the field holds it. Typed text alone is no try (review, 3 Dec).
     */
    fun tried(text: String, dictated: Boolean): Boolean = dictated && text.isNotBlank()

    /**
     * Leaving the try screen, with text or skipped, goes to the closing screen (owner, 3 Dec: the run needs a good
     * ending; replaces 1 Dec, when the try ended the run). Its one button ends the run ([afterClosing]).
     */
    @Suppress("UNUSED_PARAMETER")
    fun afterTry(text: String): OnboardingStep = OnboardingStep.CLOSING

    fun afterClosing(): OnboardingStep = OnboardingStep.READY

    /** The try screen's one button (owner, 3 Dec): «رد شدن» until dictated text came, then «ادامه» in the main style. */
    data class TryButton(val label: String, val primary: Boolean)

    fun tryButton(text: String, dictated: Boolean): TryButton =
        if (tried(text, dictated)) TryButton(tr("ادامه", "Continue"), primary = true) else TryButton(tr("رد شدن", "Skip"), primary = false)

    /** The funnel step for leaving the try screen: done with dictated text, skipped without. */
    fun leaveTry(run: FirstRun, text: String, dictated: Boolean) =
        run.step(FirstRun.Step.TRY_IT, if (tried(text, dictated)) FirstRun.Result.DONE else FirstRun.Result.SKIPPED)

    /** The funnel step for the closing screen's «شروع کنید». */
    fun leaveClosing(run: FirstRun) = run.step(FirstRun.Step.CLOSING, FirstRun.Result.DONE)

    /**
     * The closing screen's line about time: the gift or plan and what is left, when the last status is known; signed
     * out, that offline dictation needs no account; else nothing.
     */
    fun statusLine(sub: DictationSubscription?, signedIn: Boolean, nowMs: Long): String? {
        if (!signedIn) return tr("دیکته‌ی آفلاین بدون ورود هم کار می‌کند.", "Offline dictation works without signing in.")
        sub ?: return null
        if (GiftStatus.level(sub, nowMs) == GiftLevel.NONE) return sub.card?.title ?: tr("اشتراک ندارید؛ دیکته‌ی آفلاین رایگان است.", "No plan; offline dictation is free.")
        val name = if (sub.trial) tr("هدیه‌ی ثبت‌نام", "Sign-up gift") else tr("دیکته‌ی آنلاین", "Online dictation")
        // A plan shows no amount (owner, 3 Dec); the gift keeps its minutes.
        if (!sub.trial) return tr("$name: فعال", "$name: active")
        return Dates.persianDigits(tr("$name: ${hoursLeftText(sub.secondsLeft)} مانده", "$name: ${hoursLeftText(sub.secondsLeft)} left"))
    }

    /** The keyboard app's welcome: the two ways to dictate, said plainly (owner, 3 Dec). */
    data class WelcomeChoices(val onlineTitle: String, val onlineLine: String, val offlineTitle: String, val offlineLine: String, val offlineAction: String)

    /** The welcome's two choices; the offline download's size is said on the download step (owner, 4 Dec). */
    fun welcomeChoices(): WelcomeChoices = WelcomeChoices(
        onlineTitle = tr("آنلاین", "Online"),
        onlineLine = tr("بهترین کیفیت و متن مرتب. با ورود، یک هفته رایگان.", "Best quality and tidy text. Sign in for a free week."),
        offlineTitle = tr("آفلاین", "Offline"),
        // Owner, 4 Dec (after alpha75): one line; the download size is said on the download step.
        offlineLine = tr("رایگان برای همیشه، بدون حساب، روی خود گوشی.", "Free for ever, no account, on the phone itself."),
        offlineAction = tr("ادامه‌ی آفلاین", "Continue offline"),
    )

    enum class Tip { DICTATION, REWRITE, SWIPE }
    data class ClosingTip(val kind: Tip, val title: String, val line: String)

    /**
     * The closing screen's features (owner, 3 Dec): the three that bring the most, as benefits. The rewrite is named
     * as its button is in the keyboard's bar («هوش مصنوعی میرزا», the stars). The voice keyboard has dictation only.
     */
    fun closingTips(fullKeyboard: Boolean): List<ClosingTip> = listOfNotNull(
        ClosingTip(Tip.DICTATION, tr("حرف بزنید، می‌نویسد", "Speak, it writes"),
            tr("در هر برنامه، میکروفون آبی را بزنید. آنلاین، با نقطه‌گذاری و متن مرتب.", "In any app, tap the blue microphone. Online, with punctuation and tidy text.")),
        if (fullKeyboard) ClosingTip(Tip.REWRITE, tr("بازنویسی با یک لمس", "Rewrite with one tap"),
            tr("ستاره‌ها (هوش مصنوعی میرزا) را در نوار بالای کیبورد بزنید؛ متن مرتب می‌شود یا لحنش عوض می‌شود.", "Tap the stars (Mirza AI) in the keyboard's top bar; the text is tidied or its tone changed.")) else null,
        if (fullKeyboard) ClosingTip(Tip.SWIPE, tr("تایپ با کشیدن انگشت", "Type by sliding your finger"),
            tr("انگشت را روی حرف‌های واژه بکشید و بردارید؛ واژه نوشته می‌شود.", "Slide your finger over the word's letters and lift it; the word is written.")) else null,
    )
}

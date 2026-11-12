package app.getmirza.qalam

/** The first-run steps, in the order the user meets them. Saved by name in prefs (see [OnboardingFlow.restore]). */
enum class OnboardingStep { WELCOME, MODE, SIGN_IN, DOWNLOAD, KEYBOARD, BUBBLE, TRY, READY }

/** How dictation is processed, chosen once in the first run. [OFFLINE] is `Prefs.useOfflineModel = true`. */
enum class ProcessingMode {
    OFFLINE, ONLINE;

    val useOfflineModel: Boolean get() = this == OFFLINE

    companion object {
        fun of(useOfflineModel: Boolean): ProcessingMode = if (useOfflineModel) OFFLINE else ONLINE
    }
}

/** What a later change of the mode in settings («شیوهٔ پردازش») does. See [OnboardingFlow.modeChange]. */
enum class ModeChange { NONE, SWITCH, SWITCH_AND_DOWNLOAD }

/**
 * The first run's decisions, with no Android in them, so they can be tested on the JVM. [OnboardingScreen] asks
 * these questions and shows whatever step comes back.
 */
object OnboardingFlow {
    fun afterWelcome(): OnboardingStep = OnboardingStep.MODE

    /** Offline needs the engine on the phone (skipped when it is already there); online needs an account. */
    fun afterMode(mode: ProcessingMode, signedIn: Boolean, offlineReady: Boolean): OnboardingStep = when (mode) {
        ProcessingMode.OFFLINE -> if (offlineReady) OnboardingStep.KEYBOARD else OnboardingStep.DOWNLOAD
        ProcessingMode.ONLINE -> if (signedIn) OnboardingStep.KEYBOARD else OnboardingStep.SIGN_IN
    }

    /**
     * The mode chosen again in settings. Offline without the engine on the phone also starts its download (dictation
     * stays online until it is ready); online never downloads.
     */
    fun modeChange(current: ProcessingMode, chosen: ProcessingMode, engineReady: Boolean): ModeChange = when {
        chosen == current -> ModeChange.NONE
        chosen == ProcessingMode.OFFLINE && !engineReady -> ModeChange.SWITCH_AND_DOWNLOAD
        else -> ModeChange.SWITCH
    }

    fun afterSignIn(): OnboardingStep = OnboardingStep.KEYBOARD

    fun afterDownload(ready: Boolean): OnboardingStep = if (ready) OnboardingStep.KEYBOARD else OnboardingStep.DOWNLOAD

    /** The keyboard step is done only when all three are: on in Android's list, in use, microphone allowed. */
    fun afterKeyboard(on: Boolean, inUse: Boolean, mic: Boolean): OnboardingStep =
        if (on && inUse && mic) OnboardingStep.BUBBLE else OnboardingStep.KEYBOARD

    /** Both answers of the bubble step (keep the own keyboard, or not now) lead to the try-out. */
    fun afterBubble(): OnboardingStep = OnboardingStep.TRY

    fun afterTry(): OnboardingStep = OnboardingStep.READY

    /** The step the «برگشت» button goes to, or null when the step has none. */
    fun backFrom(step: OnboardingStep): OnboardingStep? = when (step) {
        OnboardingStep.SIGN_IN, OnboardingStep.DOWNLOAD -> OnboardingStep.MODE
        else -> null
    }

    /**
     * The step to show for a saved name (a turn of the phone, or the app coming back). Names from older versions:
     * «EVERYWHERE» (before 0.13.1) is the end; anything unknown starts again. A step whose work is already done
     * (signed in, engine on the phone) moves on.
     */
    fun restore(saved: String, signedIn: Boolean, offlineReady: Boolean): OnboardingStep {
        val step = if (saved == "EVERYWHERE") OnboardingStep.READY
        else OnboardingStep.entries.firstOrNull { it.name == saved } ?: OnboardingStep.WELCOME
        return when (step) {
            OnboardingStep.SIGN_IN -> if (signedIn) OnboardingStep.KEYBOARD else step
            OnboardingStep.DOWNLOAD -> if (offlineReady) OnboardingStep.KEYBOARD else step
            else -> step
        }
    }
}

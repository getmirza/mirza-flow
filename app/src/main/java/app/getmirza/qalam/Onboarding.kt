package app.getmirza.qalam

/**
 * Guided onboarding step; the wizard always shows the first step whose requirement is unmet.
 * Keyboard-first: step 3 needs only the standard input-method toggle, no overlay or accessibility.
 */
enum class OnboardingStep(val number: Int) {
    SIGN_IN(1),
    MIC(2),
    ENABLE_KEYBOARD(3),
    SELECT_KEYBOARD(3),
    READY(3),
}

fun onboardingStep(signedIn: Boolean, micOk: Boolean, imeEnabled: Boolean, imeSelected: Boolean): OnboardingStep = when {
    !signedIn -> OnboardingStep.SIGN_IN
    !micOk -> OnboardingStep.MIC
    !imeEnabled -> OnboardingStep.ENABLE_KEYBOARD
    !imeSelected -> OnboardingStep.SELECT_KEYBOARD
    else -> OnboardingStep.READY
}

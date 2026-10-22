package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingTest {
    @Test
    fun advancesToFirstUnmetRequirement() {
        assertEquals(OnboardingStep.SIGN_IN, onboardingStep(false, true, true, true))
        assertEquals(OnboardingStep.MIC, onboardingStep(true, false, true, true))
        assertEquals(OnboardingStep.ENABLE_KEYBOARD, onboardingStep(true, true, false, false))
        assertEquals(OnboardingStep.SELECT_KEYBOARD, onboardingStep(true, true, true, false))
        assertEquals(OnboardingStep.READY, onboardingStep(true, true, true, true))
    }

    @Test
    fun stepNumbersMatchThreeStepProgress() {
        assertEquals(1, OnboardingStep.SIGN_IN.number)
        assertEquals(2, OnboardingStep.MIC.number)
        assertEquals(3, OnboardingStep.READY.number)
    }
}

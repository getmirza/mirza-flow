package app.getmirza.qalam

/**
 * Permission and lifecycle steps for "record call / meeting" (microphone + playback capture).
 *
 * Pure state machine; the Activity performs the returned [Action]. Every callback that
 * arrives in the wrong phase (stale dialog result, late service report) yields [Action.NONE].
 *
 * OFF → AWAITING_MIC → AWAITING_CONSENT → STARTING_SERVICE → READY → OFF
 */
class SystemAudioFlow {
    enum class Phase { OFF, AWAITING_MIC, AWAITING_CONSENT, STARTING_SERVICE, READY }

    enum class Action {
        NONE,
        REQUEST_MIC,
        REQUEST_CONSENT,
        START_SERVICE,
        START_RECORDING,
        ABORT_MIC_DENIED,
        ABORT_CONSENT_DENIED,
        ABORT_SERVICE_FAILED,
        NOTIFY_STOPPED,
    }

    var phase = Phase.OFF
        private set

    fun begin(micGranted: Boolean): Action {
        if (phase != Phase.OFF) return Action.NONE
        return if (micGranted) {
            phase = Phase.AWAITING_CONSENT
            Action.REQUEST_CONSENT
        } else {
            phase = Phase.AWAITING_MIC
            Action.REQUEST_MIC
        }
    }

    fun onMicResult(granted: Boolean): Action {
        if (phase != Phase.AWAITING_MIC) return Action.NONE
        return if (granted) {
            phase = Phase.AWAITING_CONSENT
            Action.REQUEST_CONSENT
        } else {
            phase = Phase.OFF
            Action.ABORT_MIC_DENIED
        }
    }

    fun onConsentResult(granted: Boolean): Action {
        if (phase != Phase.AWAITING_CONSENT) return Action.NONE
        return if (granted) {
            phase = Phase.STARTING_SERVICE
            Action.START_SERVICE
        } else {
            phase = Phase.OFF
            Action.ABORT_CONSENT_DENIED
        }
    }

    fun onServiceReady(ok: Boolean): Action {
        if (phase != Phase.STARTING_SERVICE) return Action.NONE
        return if (ok) {
            phase = Phase.READY
            Action.START_RECORDING
        } else {
            phase = Phase.OFF
            Action.ABORT_SERVICE_FAILED
        }
    }

    /** The system ended the projection (user tapped "stop sharing", or the service died). */
    fun onProjectionStopped(): Action {
        if (phase != Phase.READY) return Action.NONE
        phase = Phase.OFF
        return Action.NOTIFY_STOPPED
    }

    fun reset() {
        phase = Phase.OFF
    }
}

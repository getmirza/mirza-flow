package app.getmirza.qalam

import android.media.AudioManager

/**
 * When the bubble asks "ضبط این تماس؟".
 *
 * The signal is the phone's own sound mode: during a phone call it is IN_CALL, and during a voice or
 * video call in Bale, WhatsApp, Meet, Skype and the like it is IN_COMMUNICATION. Just opening one of
 * those apps does not change it, so the offer no longer appears when no call is running.
 *
 * Rules: once per call; never while a recording runs; never when the setting is off. The offer leaves
 * by itself when the call ends or a recording starts.
 */
class CallOffer {
    private var wasInCall = false
    private var offeredThisCall = false

    /** True exactly once per call: the moment to show the offer. */
    fun shouldOffer(inCall: Boolean, recording: Boolean, enabled: Boolean): Boolean {
        if (inCall && !wasInCall) offeredThisCall = false // a new call
        wasInCall = inCall
        if (!inCall || recording || !enabled || offeredThisCall) return false
        offeredThisCall = true
        return true
    }

    /** The offer on screen must go: the call ended or a recording started. */
    fun shouldHide(inCall: Boolean, recording: Boolean): Boolean = !inCall || recording

    companion object {
        /** How long a call must last before the offer shows, so a short sound-mode blip never triggers it. */
        const val SETTLE_MS = 3_000L

        /** How long the offer stays if the user does nothing. */
        const val SHOW_MS = 10_000L

        fun isCallMode(mode: Int) = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }
}

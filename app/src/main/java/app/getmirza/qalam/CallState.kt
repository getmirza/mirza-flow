package app.getmirza.qalam

import android.content.Context
import android.media.AudioManager

/**
 * Whether a meeting or a call is going on, and what Android allows a recorder then.
 *
 * Android's rule (developer.android.com/media/platform/sharing-audio-input): while a call or a meeting app
 * (Meet, WhatsApp, Skype…) is in "communication" mode, the call app always gets the microphone, and an ordinary
 * app gets silence (only an app with an accessibility service may record then; Qalam has none since 26 Nov). The meeting's
 * own sound (the other side) cannot be taken from the meeting app at all; it reaches the recording only through the
 * phone's loudspeaker and the microphone.
 */
object CallState {
    enum class Kind { NONE, PHONE_CALL, MEETING }

    fun kind(context: Context): Kind = when (runCatching { context.getSystemService(AudioManager::class.java).mode }.getOrDefault(AudioManager.MODE_NORMAL)) {
        AudioManager.MODE_IN_CALL, AudioManager.MODE_CALL_SCREENING -> Kind.PHONE_CALL
        AudioManager.MODE_IN_COMMUNICATION -> Kind.MEETING
        else -> Kind.NONE
    }

    fun active(context: Context) = kind(context) != Kind.NONE
}

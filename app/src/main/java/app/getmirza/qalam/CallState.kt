package app.getmirza.qalam

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings

/**
 * Whether a meeting or a call is going on, and what Android allows a recorder then.
 *
 * Android's rule (developer.android.com/media/platform/sharing-audio-input): while a call or a meeting app
 * (Meet, WhatsApp, Skype…) is in "communication" mode, the call app always gets the microphone, and an ordinary
 * app gets silence. Only an app whose accessibility service is turned on may record at the same time. The meeting's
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

    /** Opens Android's accessibility settings, where «میرزا قلم» is turned on. */
    fun openAccessibilitySettings(context: Context) {
        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Snack.show(context, tr("تنظیمات باز نشد؛ از تنظیمات گوشی › دسترس‌پذیری، «میرزا قلم» را روشن کنید.", "Settings didn't open; turn on “Mirza Qalam” in your phone's Settings › Accessibility."), long = true) }
    }
}

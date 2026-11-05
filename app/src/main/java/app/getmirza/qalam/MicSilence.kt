package app.getmirza.qalam

import android.app.ActivityManager
import android.content.Context
import android.media.AudioManager
import android.os.Build

/**
 * What Android itself says when our recording goes silent during a call (owner's test, 3 Nov: the other side was
 * never recorded, and our microphone went silent every few seconds). Logged with each «mic_silenced» / «mic_back»,
 * so the next test shows whether Android silenced us, and how Android ranked the app at that moment.
 */
object MicSilence {
    /** "yes" / "no" when Android reports on our capture (Android 10+), "unknown" otherwise. */
    fun androidSilenced(context: Context, sessionId: Int): String {
        if (Build.VERSION.SDK_INT < 29 || sessionId == 0) return "unknown"
        val ours = runCatching {
            context.getSystemService(AudioManager::class.java).activeRecordingConfigurations
                .firstOrNull { it.clientAudioSessionId == sessionId }
        }.getOrNull() ?: return "unknown"
        return if (ours.isClientSilenced) "yes" else "no"
    }

    /** Android's ranking of this app right now (100 = on screen, 125 = foreground service, higher = further back). */
    fun importance(): Int = runCatching {
        ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }.importance
    }.getOrDefault(-1)
}

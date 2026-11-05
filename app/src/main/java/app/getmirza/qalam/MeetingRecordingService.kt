package app.getmirza.qalam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.IntentCompat

/**
 * Keeps the process alive while a meeting is being recorded.
 *
 * A microphone foreground service plus a partial wake lock stop Android from freezing or
 * killing the app (and the realtime socket) when the screen turns off or the user switches
 * to another app. Started when recording begins, stopped when the meeting ends.
 */
class MeetingRecordingService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SystemAudioHub.clear()
            release()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        val resultData = intent?.let {
            IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java)
        }
        val wantsProjection = resultData != null || SystemAudioHub.projection != null
        val isSystemAudio = wantsProjection && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val serviceType = if (isSystemAudio) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        try {
            val notification = buildNotification(isSystemAudio)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, serviceType)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: SecurityException) {
            // The mediaProjection type is rejected without a fresh user grant; never leave the Activity waiting.
            if (resultData != null) SystemAudioHub.fail()
            stopSelf()
            return START_NOT_STICKY
        }
        acquire()
        // Android requires the projection to be created only after the foreground service is running.
        if (resultData != null) startProjection(intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0, resultData)
        return START_NOT_STICKY
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        SystemAudioHub.clear()
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            manager.getMediaProjection(resultCode, data)
        } catch (_: Exception) {
            null
        }
        if (projection == null) {
            SystemAudioHub.fail()
            return
        }
        // Android 14+ requires a callback to be registered before any capture starts.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = SystemAudioHub.projectionEnded(projection)
        }, Handler(Looper.getMainLooper()))
        SystemAudioHub.publish(projection)
    }

    private fun acquire() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mirza-flow:meeting").apply {
            setReferenceCounted(false)
            acquire(MAX_HOLD_MS) // safety net so a leaked lock cannot drain the battery forever
        }
    }

    private fun release() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    override fun onDestroy() {
        SystemAudioHub.clear()
        release()
        super.onDestroy()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, tr("ضبط جلسه", "Meeting recording"), NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun buildNotification(isSystemAudio: Boolean = false): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (isSystemAudio) tr("میرزا قلم در حال ضبط تماس و میتینگ…", "Mirza Qalam is recording the call and meeting…") else tr("میرزا قلم در حال ضبط جلسه…", "Mirza Qalam is recording a meeting…")
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.sol_mic)
            .setContentTitle(title)
            .setContentText(tr("برای پایان ضبط و تبدیل به متن، ضربه بزنید", "Tap to stop recording and turn it into text"))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "app.getmirza.qalam.STOP_MEETING_RECORDING"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "meeting_recorder"
        private const val NOTIFICATION_ID = 2048
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L // 6h safety net

        /** Microphone-only, or keeps the current projection when one is already published. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, MeetingRecordingService::class.java))
        }

        /** Starts the service with the user's MediaProjection consent; the result arrives via [SystemAudioHub]. */
        fun startWithProjection(context: Context, resultCode: Int, data: Intent) {
            val i = Intent(context, MeetingRecordingService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            context.startForegroundService(i)
        }

        /** Lets go of the share and stops the service. stopService works from the background; its onDestroy releases everything. */
        fun stop(context: Context) {
            SystemAudioHub.clear()
            runCatching { context.stopService(Intent(context, MeetingRecordingService::class.java)) }
        }
    }
}

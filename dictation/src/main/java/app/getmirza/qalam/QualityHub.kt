package app.getmirza.qalam

import android.content.Context
import java.io.File

/**
 * The keyboards' quality telemetry (keyboard/QUALITY_TELEMETRY.md), one per keyboard app. A keyboard app calls [install]
 * in its Application class; the Qalam app never does, so [telemetry] stays null there and every hook is a no-op.
 * [consent] is the person's `mirza_quality_stats` switch, read once and kept in memory (hooks run on every key).
 */
object QualityHub {
    /** Null in the Qalam app and in any build that did not [install]; tests set it directly. */
    @Volatile
    var telemetry: QualityTelemetry? = null

    @Volatile
    private var consentOn = false

    /** [flagEnabled] is the build flag (BuildConfig.QUALITY_TELEMETRY, default false). */
    fun install(context: Context, keyboard: String, flagEnabled: Boolean, appVersion: String) {
        // Build flag off: no object at all, so no worker thread and no file are touched (the hooks are no-ops).
        if (!flagEnabled) {
            telemetry = null
            return
        }
        val app = context.applicationContext
        val api = MirzaApi(Prefs(app))
        val sender = QualitySender(api)
        // Before the first unlock the switch cannot be read: consent stays off, so nothing is counted or sent.
        DirectBoot.whenUnlocked(app) { consentOn = Prefs(app).qualityStats }
        telemetry = QualityTelemetry(
            flagEnabled = { true },
            consent = { consentOn },
            signedIn = { api.auth.isSignedIn },
            keyboard = keyboard,
            appVersion = appVersion,
            clock = SystemQualityClock,
            store = FileQualityStore(File(app.filesDir, "quality-outbox.json")),
            send = sender::send,
        )
    }

    fun consentOn(context: Context): Boolean = Prefs(context.applicationContext).qualityStats

    /** The settings switch: saves it, and when off the unsent data is deleted at once. */
    fun setConsent(context: Context, on: Boolean) {
        Prefs(context.applicationContext).qualityStats = on
        consentOn = on
        telemetry?.setConsent(on)
    }
}

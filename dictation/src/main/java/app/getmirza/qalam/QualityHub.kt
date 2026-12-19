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

    @Volatile
    private var detailOn = false

    /** [flagEnabled] is the build flag (BuildConfig.QUALITY_TELEMETRY, default false). */
    @Volatile
    private var keeperRef: TraceIdKeeper? = null

    /**
     * [settings] reads the keyboard's own settings as the allow-listed snapshot ([TraceEnvRules.SETTINGS]); it runs only
     * when a detailed item is built, never when the box is off.
     */
    fun install(
        context: Context,
        keyboard: String,
        flagEnabled: Boolean,
        appVersion: String,
        settings: (Context) -> Map<String, Any> = { emptyMap() },
    ) {
        // On by default in every build, with the choice shown on the first screen (owner, 19 Dec 2026); a stored choice wins.
        Prefs.detailDefault = true
        val app = context.applicationContext
        val file = File(app.filesDir, "quality-outbox.json")
        // Build flag off: no object, and a queue saved by an earlier build is deleted, not kept.
        if (!flagEnabled) {
            telemetry = null
            FileQualityStore(file).delete()
            return
        }
        // Lazy: the account store (encrypted prefs) is opened by the first hook that needs it, never in Application.onCreate,
        // which can run before the first unlock (services are direct-boot aware).
        val api by lazy { MirzaApi(Prefs(app)) }
        // Before the first unlock the switch cannot be read: consent stays off, so nothing is counted or sent.
        DirectBoot.whenUnlocked(app) {
            // An «-alpha» test build turns the detailed trace on once, over a «no» stored by an earlier test build (owner, 19 Dec 2026:
            // «still not on by default»); a later choice in the privacy page stays. A release never does this.
            if (Prefs.detailDefault) Prefs(app).let { if (!it.detailAlphaApplied) { it.qualityDetail = true; it.detailAlphaApplied = true } }
            Prefs(app).let { consentOn = it.qualityStats; detailOn = it.qualityDetail }
            tagSentry()
        }
        val keeper = TraceIdKeeper(object : TraceIdStorage {
            override var id: String?
                get() = Prefs(app).qualityTraceId
                set(value) { Prefs(app).qualityTraceId = value }
            override var createdAtMs: Long
                get() = Prefs(app).qualityTraceIdAt
                set(value) { Prefs(app).qualityTraceIdAt = value }
        })
        keeperRef = keeper
        tagSentry()
        val envCache = TraceEnvCache { TraceEnvCollector.collect(app, appVersion, settings(app)) }
        telemetry = QualityTelemetry(
            flagEnabled = { true },
            consent = { consentOn },
            signedIn = { api.auth.isSignedIn },
            keyboard = keyboard,
            appVersion = appVersion,
            clock = SystemQualityClock,
            store = FileQualityStore(file),
            send = { json -> QualitySender(api).send(json) },
            detailConsent = { detailOn },
            traceId = { if (detailOn) keeper.current() else null },
            envProvider = { if (detailOn) envCache.get() else null },
        )
    }

    /** Signed out: the queued and open summaries belong to that account and are dropped (a later sign-in sends none). */
    fun signedOut() {
        telemetry?.signedOut()
    }

    fun detailConsentOn(context: Context): Boolean = Prefs(context.applicationContext).qualityDetail

    /**
     * The detail box in the privacy text. Ticked: from now on the detailed trace may be recorded and sent. Unticked:
     * the trace in memory and the unsent detailed items are deleted and the random id is deleted (a later tick makes
     * a new one).
     */
    fun setDetailConsent(context: Context, on: Boolean) {
        val prefs = Prefs(context.applicationContext)
        prefs.qualityDetail = on
        detailOn = on
        if (!on) {
            prefs.qualityTraceId = null
            prefs.qualityTraceIdAt = 0L
        }
        telemetry?.setDetailConsent(on)
        tagSentry()
    }

    const val SENTRY_TAG = "kb_trace_session"

    /**
     * The crash reporter gets the trace's random session id while the box is ticked, so a crash and the session story
     * (docs/KEYBOARD_TRACE_V2_2026-12.md, section j) can be read together. Unticked: the tag is cleared.
     */
    private fun tagSentry() {
        val id = if (detailOn) keeperRef?.current() else null
        Monitoring.errors?.setTag(SENTRY_TAG, id ?: "")
    }

    fun consentOn(context: Context): Boolean = Prefs(context.applicationContext).qualityStats

    /** The settings switch: saves it, and when off the unsent data is deleted at once. */
    fun setConsent(context: Context, on: Boolean) {
        Prefs(context.applicationContext).qualityStats = on
        consentOn = on
        telemetry?.setConsent(on)
    }
}

/**
 * Contract gate 3 (keyboard/QUALITY_TELEMETRY.md): a field counts only when the app declares a known text, number, phone
 * or date field. No EditorInfo (null), TYPE_NULL (a terminal that takes raw keys) or an unknown class counts nothing.
 */
object QualityFieldGate {
    private const val CLASS_MASK = 0x0000000f
    private val KNOWN_CLASSES = setOf(1, 2, 3, 4) // TYPE_CLASS_TEXT, NUMBER, PHONE, DATETIME

    fun countsAllowed(inputType: Int?): Boolean = inputType != null && (inputType and CLASS_MASK) in KNOWN_CLASSES
}

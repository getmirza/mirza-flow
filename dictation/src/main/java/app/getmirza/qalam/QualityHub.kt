package app.getmirza.qalam

import android.content.Context
import java.io.File

/**
 * The keyboards' quality telemetry (keyboard/QUALITY_TELEMETRY.md), one per keyboard app. A keyboard app calls [install]
 * in its Application class; the Qalam app never does, so [telemetry] stays null there and every hook is a no-op.
 * [consent] is the person's `mirza_quality_stats_v3_actions` switch, read once and kept in memory (hooks run on every key).
 */
object QualityHub {
    /** Null in the Qalam app and in any build that did not [install]; tests set it directly. */
    @Volatile
    var telemetry: QualityTelemetry? = null

    @Volatile
    private var consentOn = false

    fun install(
        context: Context,
        keyboard: String,
        flagEnabled: Boolean,
        appVersion: String,
    ) {
        // Aggregate summaries only. Never reactivate legacy key logging on an upgrade.
        Prefs.detailDefault = false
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
            refresh(app)
        }
        telemetry = QualityTelemetry(
            aggregateOnly = true,
            model = android.os.Build.MODEL.orEmpty(),
            network = {
                val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                val caps = manager.getNetworkCapabilities(manager.activeNetwork)
                when {
                    caps == null -> "unknown"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    else -> "other"
                }
            },
            os = android.os.Build.VERSION.RELEASE.substringBefore('.').toIntOrNull()?.takeIf { it in 1..50 } ?: 0,
            device = if (app.resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone",
            flagEnabled = { true },
            consent = { consentOn },
            signedIn = { api.auth.isSignedIn },
            keyboard = keyboard,
            appVersion = appVersion,
            clock = SystemQualityClock,
            store = FileQualityStore(file),
            send = { json -> QualitySender(api).send(json) },
        )
    }

    /** Signed out: the queued and open summaries belong to that account and are dropped (a later sign-in sends none). */
    fun signedOut() {
        telemetry?.signedOut()
    }

    val detailActive: Boolean get() = false

    fun refresh(context: Context) {
        val prefs = Prefs(context.applicationContext)
        consentOn = prefs.qualityStats
        if (prefs.qualityTraceId != null) {
            prefs.qualityTraceId = null
            prefs.qualityTraceIdAt = 0L
        }
        Monitoring.errors?.setTag("kb_trace_session", "")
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
    private val secret = Regex("captcha|pass(word|code)|otp|verification|one.time|\\bpin\\b|security code|یکبار مصرف|یک‌بارمصرف|رمز|کپچا|کد تأیید|کد تایید|کد امنیتی", RegexOption.IGNORE_CASE)
    fun safeText(inputType: Int?, hint: CharSequence?): Boolean =
        inputType != null && (inputType and 0xfff) in setOf(1, 0x31, 0x41, 0x51, 0xa1) &&
            (hint == null || !secret.containsMatchIn(hint))

    private const val CLASS_MASK = 0x0000000f
    private val KNOWN_CLASSES = setOf(1, 2, 3, 4) // TYPE_CLASS_TEXT, NUMBER, PHONE, DATETIME

    fun countsAllowed(inputType: Int?): Boolean = inputType != null && (inputType and CLASS_MASK) in KNOWN_CLASSES
}

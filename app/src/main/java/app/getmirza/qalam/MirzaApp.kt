package app.getmirza.qalam

import android.app.Application
import io.sentry.Sentry
import io.sentry.SentryLevel
import io.sentry.android.core.SentryAndroid

/**
 * Starts crash and ANR reporting to the self-hosted GlitchTip (project mirza-qalam).
 * Only crashes, ANRs and app sessions are sent: no screenshots, no view tree, no tap
 * breadcrumbs, no IP or user identity, and never dictated text.
 */
class MirzaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this, Prefs(this).debugLog)
        initReporting()
        // What the app did just before a crash or a reported problem shows up on that report (already scrubbed).
        AppLog.breadcrumb = { Sentry.addBreadcrumb(it) }
        AppLog.d("app", "started ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), android ${android.os.Build.VERSION.SDK_INT}, abi ${android.os.Build.SUPPORTED_ABIS.firstOrNull()}")
        recoverInterruptedDictations()
    }

    /** Dictation audio left on disk by a killed app or a failed upload becomes text again. */
    private fun recoverInterruptedDictations() {
        val prefs = Prefs(this)
        if (prefs.accessToken.isBlank() && prefs.refreshToken.isBlank()) return
        Thread({ runCatching { DictationRecovery.run(this, MirzaApi(prefs)) } }, "mirza-dictation-recovery").start()
    }

    private fun initReporting() {
        val dsn = BuildConfig.SENTRY_DSN
        if (dsn.isBlank()) return
        SentryAndroid.init(this) { o ->
            o.dsn = dsn
            o.environment = if (BuildConfig.DEBUG) "debug" else "production"
            o.release = "${BuildConfig.APPLICATION_ID}@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
            o.isSendDefaultPii = false
            o.isAttachScreenshot = false
            o.isAttachViewHierarchy = false
            o.isEnableUserInteractionBreadcrumbs = false
            o.isAnrEnabled = true
            o.setBeforeSend { event, _ ->
                event.message?.let {
                    it.formatted = CrashScrub.scrub(it.formatted)
                    it.message = CrashScrub.scrub(it.message)
                }
                event.exceptions?.forEach { it.value = CrashScrub.scrub(it.value) }
                event
            }
            o.setBeforeBreadcrumb { crumb, _ ->
                crumb.message = CrashScrub.scrub(crumb.message)
                crumb
            }
        }
        Report.sink = Report.Sink { kind, detail, error, tags ->
            Sentry.withScope { scope ->
                scope.setTag("problem", kind)
                tags.forEach { (k, v) -> scope.setTag(k, v) }
                scope.level = SentryLevel.WARNING
                // One issue per kind, whatever the wording, so the list stays readable.
                scope.fingerprint = listOf("problem", kind)
                Sentry.captureMessage("$kind: $detail".take(300))
                if (error != null) Sentry.captureException(error)
            }
        }
    }
}

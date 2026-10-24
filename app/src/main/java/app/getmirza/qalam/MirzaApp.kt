package app.getmirza.qalam

import android.app.Application
import io.sentry.android.core.SentryAndroid

/**
 * Starts crash and ANR reporting to the self-hosted GlitchTip (project mirza-qalam).
 * Only crashes, ANRs and app sessions are sent: no screenshots, no view tree, no tap
 * breadcrumbs, no IP or user identity, and never dictated text.
 */
class MirzaApp : Application() {
    override fun onCreate() {
        super.onCreate()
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
    }
}

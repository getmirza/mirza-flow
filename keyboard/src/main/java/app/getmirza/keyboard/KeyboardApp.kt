package app.getmirza.keyboard

import android.app.Application
import app.getmirza.qalam.AppStart

/** Starts what the keyboard, the bubble and the app's page rely on: the same start as the full app ([AppStart]). */
class KeyboardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppStart.begin(this, AppStart.Config(
            appId = BuildConfig.APPLICATION_ID,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            debug = BuildConfig.DEBUG,
            source = "mirza-keyboard",
            sentryDsn = BuildConfig.SENTRY_DSN,
            usageUrl = BuildConfig.USAGE_URL,
            usageSiteId = BuildConfig.USAGE_SITE_ID,
            userAgentName = "MirzaKeyboard",
            logAttachmentName = "keyboard-log.txt",
        ))
    }
}

package app.getmirza.qalam

import android.app.Activity
import android.app.Application
import android.os.Bundle

/**
 * Starts what every screen relies on. The common part (who this app is, the font, the diagnostic log, error
 * reports, usage events, recovering cut dictations) is shared with the keyboard app: [AppStart]. After it, what only
 * the full app has: moving old recordings, and text for recordings continuing by itself.
 */
class MirzaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        OfflineModels.tinyAsrBundled = BuildConfig.TINY_ASR
        val prefs = AppStart.begin(this, AppStart.Config(
            appId = BuildConfig.APPLICATION_ID,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            debug = BuildConfig.DEBUG,
            source = "mirza-qalam",
            sentryDsn = BuildConfig.SENTRY_DSN,
            usageUrl = BuildConfig.USAGE_URL,
            usageSiteId = BuildConfig.USAGE_SITE_ID,
            userAgentName = "MirzaQalam",
            logAttachmentName = "qalam-log.txt",
            updateChannel = BuildConfig.UPDATE_CHANNEL,
            betaUpdateUrl = "https://getmirza.ir/app/beta/latest.json",
            hasPublicRelease = true,
            telegramLoginHost = BuildConfig.TELEGRAM_LOGIN_HOST,
        ))
        AppIdentity.agentUrl = BuildConfig.AGENT_URL
        AppIdentity.alphaUpdateUrl = "https://getmirza.ir/app/beta/alpha.json"
        // Owner, 27 Dec: the name stays, and says what the app does.
        AppIdentity.tagline = QALAM_TAGLINE
        SignIn.signedInTasks = { SignedInTasks.run(it) }
        ProcessCatalogStore.start(this)
        LegacyRecordings.moveInBackground(this)
        val libraryHost = AppLibraryHost(this)
        app.getmirza.library.LibraryHost.install(libraryHost)
        Thread({
            // First the account check (it can wait for a sync run), then «بپرس» questions asked without internet
            // before the app was closed are asked now.
            runCatching { AccountData.claim(this) }
            app.getmirza.library.AskSyncRunner.resume(this, libraryHost.api())
            app.getmirza.library.AgentRunner.resume(this, libraryHost.api())
        }, "mirza-account-start").start()
        startAutomaticText(prefs)
        registerActivityLifecycleCallbacks(BackInApp())
    }

    /** Back in the app from another one (not its first screen after a start: [startAutomaticText] did that). */
    private inner class BackInApp : ActivityLifecycleCallbacks {
        private var visible = 0
        private var wasAway = false

        override fun onActivityStarted(activity: Activity) {
            if (visible++ == 0 && wasAway) {
                Thread({ runCatching { FileOutputs.get(this@MirzaApp).appOpened() } }, "mirza-outputs-resume").start()
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (--visible == 0) wasAway = true
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Recordings from now on get their text by themselves (step 2); text an older version left half done continues. */
    private fun startAutomaticText(prefs: Prefs) {
        if (prefs.autoTextSinceSec == 0L) prefs.autoTextSinceSec = System.currentTimeMillis() / 1000
        Thread({
            runCatching { LibraryTranscriber.get(this).resumeUnfinished() }
            runCatching { FileOutputs.get(this).resumeUnfinished() }
            runCatching { Sources.get(this).resumeUnfinished() }
        }, "mirza-text-resume").start()
        LibrarySyncing.schedulePeriodic(this)
        LibrarySyncing.kick(this)
        // The speech model arrived (either way of downloading it): texts that waited without internet are written on the phone.
        val arrived = { model: OfflineModelSpec? ->
            if (model != null) Thread({ runCatching { LibraryTranscriber.get(this).recheckWaiting() } }, "mirza-text-on-phone").start()
        }
        ModelDownloads.listen { arrived(it) }
        OfflineFallbackDownloads.listen(arrived)
    }
}

internal val QALAM_TAGLINE = AppName("ضبط جلسه و تبدیل به متن", "Record meetings, get the text")

package app.getmirza.keyboard

import android.app.Application
import app.getmirza.qalam.AppStart
import app.getmirza.qalam.QualityHub

/** Starts what the keyboard, the bubble and the app's page rely on: the same start as the full app ([AppStart]). */
class KeyboardApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Keyboard quality counters (keyboard/QUALITY_TELEMETRY.md): off unless the build flag and the person's switch are on.
        QualityHub.install(this, "voice", BuildConfig.QUALITY_TELEMETRY, BuildConfig.VERSION_NAME)
        // The keyboard may start before the first unlock after a restart; the app's storage opens only then.
        app.getmirza.qalam.DirectBoot.whenUnlocked(this) { startMirzaKeyboard(this) }
    }
}

/**
 * Mirza's start for a keyboard app: this one, and the full keyboard (fullkeyboard/mirza), which passes its own
 * [betaUpdateUrl] so nothing that reads [app.getmirza.qalam.AppIdentity] ever offers it the voice keyboard's builds.
 */
fun startMirzaKeyboard(application: Application, betaUpdateUrl: String = "https://getmirza.ir/app/beta/keyboard/latest.json") = with(application) {
    // The emulator's recorded-file microphone is debug-only and compiled out of release (MirzaDebugMicInput, src/debugMic).
    // A shared or half-imported offline pack left from the last run (tens of MB) goes now (review of alpha64).
    // A stopped pack install's folders are put right first, before anything checks the engine or a model (re-check of
    // alpha65): a few renames at most.
    runCatching { app.getmirza.qalam.OfflinePackSharing.recover(this) }
    Thread({ app.getmirza.qalam.OfflinePackSharing.cleanUp(this) }, "mirza-pack-cleanup").start()
    AppStart.begin(this, AppStart.Config(
        // The sign-in identity (redirect app.getmirza.keyboard:/oauth, registered at USSO), not the install id: the full
        // keyboard test app (app.getmirza.keyboard.full) signs in as this app; with its own id the server refused it.
        appId = "app.getmirza.keyboard",
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        debug = BuildConfig.DEBUG,
        source = "mirza-keyboard",
        sentryDsn = BuildConfig.SENTRY_DSN,
        usageUrl = BuildConfig.USAGE_URL,
        usageSiteId = BuildConfig.USAGE_SITE_ID,
        userAgentName = "MirzaKeyboard",
        logAttachmentName = "keyboard-log.txt",
        updateChannel = BuildConfig.UPDATE_CHANNEL,
        // Test versions of this app are listed apart from the full app's.
        betaUpdateUrl = betaUpdateUrl,
        hasPublicRelease = false,
        storeBuild = !BuildConfig.IN_APP_UPDATE,
        clientId = "mirza-keyboard",
        telegramLoginHost = BuildConfig.TELEGRAM_LOGIN_HOST,
        english = BuildConfig.ENGLISH,
        followsPhone = false,
        liveTextInField = true,
    ))
    app.getmirza.qalam.AppIdentity.displayName = app.getmirza.qalam.AppName("کیبورد صوتی فارسی میرزا", "Mirza Persian Voice Keyboard")
}

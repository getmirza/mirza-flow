package app.getmirza.qalam

import android.app.Application
import io.sentry.Attachment
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryLevel
import io.sentry.android.core.SentryAndroid
import io.sentry.protocol.User
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * What every Mirza app does first when it starts, the same in the full app and the keyboard app: say who it is
 * ([AppIdentity]), the font, the diagnostic log, error reports (GlitchTip), usage events (Rybbit), and dictations a
 * killed app left behind. See [Monitoring] for what is sent; never screenshots, the view tree, text or audio.
 *
 * Each app passes its own build settings in [Config]; the shared code cannot read them itself.
 */
object AppStart {
    class Config(
        /** The app's package, e.g. app.getmirza.qalam; error reports are filed under it. */
        val appId: String,
        val versionName: String,
        val versionCode: Int,
        val debug: Boolean,
        /** Sent to the server with each request, so it can tell the apps apart. */
        val source: String,
        /** Empty turns error reports off. */
        val sentryDsn: String,
        /** Empty turns usage events off. */
        val usageUrl: String,
        val usageSiteId: String,
        /** The app's name in the usage events' browser line, e.g. MirzaQalam. */
        val userAgentName: String,
        /** File name of the diagnostic log when it rides along with an error report. */
        val logAttachmentName: String,
        /** "beta" for test builds. */
        val updateChannel: String,
        /** Where this app's test versions are listed (latest.json). */
        val betaUpdateUrl: String,
        /** The server announces a public release of this app. */
        val hasPublicRelease: Boolean,
        /** A store build (see [AppIdentity.storeBuild]). */
        val storeBuild: Boolean = false,
        /** The app's name at the sign-in server (see [AppIdentity.clientId]). */
        val clientId: String = "mirza-flow",
        /** The App Link host of Telegram's sign-in (see [AppIdentity.telegramLoginHost]); empty = not set up yet. */
        val telegramLoginHost: String = "",
        /** False in a Persian-only app (see [AppLanguage.englishEnabled]). */
        val english: Boolean = true,
        /** See [AppLanguage.followsPhone]. */
        val followsPhone: Boolean = true,
        /** See [AppIdentity.liveTextInField]. */
        val liveTextInField: Boolean = false,
    )

    /** Call first thing in [Application.onCreate]. Returns the settings, for what the app starts next. */
    fun begin(app: Application, config: Config): Prefs {
        // The app's language first: every text after this point is in it ([AppLanguage]).
        AppLanguage.englishEnabled = config.english
        AppLanguage.followsPhone = config.followsPhone
        AppLanguage.init(app)
        AppLanguage.applyTo(app)
        AppIdentity.appId = config.appId
        AppIdentity.source = config.source
        AppIdentity.clientId = config.clientId
        AppIdentity.versionName = config.versionName
        AppIdentity.versionCode = config.versionCode
        AppIdentity.debug = config.debug
        AppIdentity.updateChannel = config.updateChannel
        AppIdentity.betaUpdateUrl = config.betaUpdateUrl
        AppIdentity.hasPublicRelease = config.hasPublicRelease
        AppIdentity.storeBuild = config.storeBuild
        AppIdentity.telegramLoginHost = config.telegramLoginHost
        AppIdentity.liveTextInField = config.liveTextInField
        val prefs = Prefs(app)
        AppLog.init(app, prefs.debugLog)
        UiStyle.loadFonts(app)
        initErrorReports(app, config)
        initUsageEvents(prefs, config)
        // What the app did just before a crash or a reported problem shows up on that report (already scrubbed).
        AppLog.breadcrumb = { Sentry.addBreadcrumb(it) }
        AppLog.d("app", "started ${config.versionName} (${config.versionCode}), android ${android.os.Build.VERSION.SDK_INT}, abi ${android.os.Build.SUPPORTED_ABIS.firstOrNull()}")
        prefs.userId.takeIf { it.isNotBlank() }?.let { Monitoring.setUser(it) }
        Monitoring.event("app_open")
        recoverInterruptedDictations(app, prefs)
        OfflineFallbackDownloads.recoverQueued(app)
        return prefs
    }

    /** Dictation audio left on disk by a killed app or a failed upload becomes text again. */
    private fun recoverInterruptedDictations(app: Application, prefs: Prefs) {
        if (prefs.accessToken.isBlank() && prefs.refreshToken.isBlank()) return
        DictationRecoveryWorker.enqueue(app, delayMs = 0)
    }

    private fun initErrorReports(app: Application, config: Config) {
        val dsn = config.sentryDsn
        // Unit tests (Robolectric) sent their failures into the real project.
        if (dsn.isBlank() || android.os.Build.FINGERPRINT == "robolectric") return
        SentryAndroid.init(app) { o ->
            o.dsn = dsn
            o.environment = if (config.debug) "debug" else "production"
            o.release = "${config.appId}@${config.versionName}+${config.versionCode}"
            o.isSendDefaultPii = false
            o.isAttachScreenshot = false
            o.isAttachViewHierarchy = false
            o.isEnableUserInteractionBreadcrumbs = false
            o.isAnrEnabled = true
            o.setBeforeSend { event, hint ->
                event.message?.let {
                    it.formatted = CrashScrub.scrub(it.formatted)
                    it.message = CrashScrub.scrub(it.message)
                }
                event.exceptions?.forEach { it.value = CrashScrub.scrub(it.value) }
                // With "گزارش عیب‌یابی" on, the (already scrubbed) diagnostic log rides along with the report.
                if (Prefs(app).debugLog) {
                    runCatching { AppLog.file()?.readBytes()?.takeLast(LOG_ATTACHMENT_BYTES) }.getOrNull()?.let {
                        hint.addAttachment(Attachment(it.toByteArray(), config.logAttachmentName, "text/plain"))
                    }
                }
                event
            }
            o.setBeforeBreadcrumb { crumb, _ ->
                crumb.message = CrashScrub.scrub(crumb.message)
                crumb
            }
        }
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) = Sentry.setUser(id?.let { User().apply { this.id = it } })
            override fun setTag(key: String, value: String) = Sentry.setTag(key, value)
            override fun breadcrumb(category: String, message: String) =
                Sentry.addBreadcrumb(Breadcrumb().apply { this.category = category; this.message = message; level = SentryLevel.INFO })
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

    private fun initUsageEvents(prefs: Prefs, config: Config) {
        // Test builds (emulator, development) never send: they would mix into the real usage numbers.
        if (config.debug || config.usageUrl.isBlank() || config.usageSiteId.isBlank()) return
        val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
        val json = "application/json".toMediaType()
        Monitoring.usage = UsageSender(
            url = config.usageUrl,
            siteId = config.usageSiteId,
            anonymousId = prefs.installId,
            appVersion = config.versionName,
            language = Locale.getDefault().toLanguageTag(),
            userAgent = "Mozilla/5.0 (Linux; Android ${android.os.Build.VERSION.RELEASE}; Mobile) ${config.userAgentName}/${config.versionName}",
        ) { url, body, userAgent ->
            // A refused event is not a sent one (alpha74): the caller keeps a once-a-day or once-per-install event.
            http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).post(body.toRequestBody(json)).build()).execute().use { res ->
                if (!res.isSuccessful) throw java.io.IOException("usage http ${res.code}")
            }
        }
    }

    private const val LOG_ATTACHMENT_BYTES = 200_000
}

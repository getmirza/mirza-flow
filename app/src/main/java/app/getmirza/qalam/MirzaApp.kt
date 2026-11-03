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
 * Starts what every screen relies on: the font, the diagnostic log, error reports (GlitchTip) and usage
 * events (Rybbit). See [Monitoring] for what is sent; never screenshots, the view tree, text or audio.
 */
class MirzaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The shared dictation code reads who and which version it is from here (it cannot see this app's build settings).
        AppIdentity.source = "mirza-qalam"
        AppIdentity.versionName = BuildConfig.VERSION_NAME
        AppIdentity.versionCode = BuildConfig.VERSION_CODE
        AppIdentity.debug = BuildConfig.DEBUG
        val prefs = Prefs(this)
        AppLog.init(this, prefs.debugLog)
        UiStyle.loadFonts(this)
        initErrorReports(prefs)
        initUsageEvents(prefs)
        // What the app did just before a crash or a reported problem shows up on that report (already scrubbed).
        AppLog.breadcrumb = { Sentry.addBreadcrumb(it) }
        AppLog.d("app", "started ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), android ${android.os.Build.VERSION.SDK_INT}, abi ${android.os.Build.SUPPORTED_ABIS.firstOrNull()}")
        prefs.userId.takeIf { it.isNotBlank() }?.let { Monitoring.setUser(it) }
        Monitoring.event("app_open")
        recoverInterruptedDictations(prefs)
        LegacyRecordings.moveInBackground(this)
        startAutomaticText(prefs)
    }

    /** Recordings from now on get their text by themselves (step 2); text an older version left half done continues. */
    private fun startAutomaticText(prefs: Prefs) {
        if (prefs.autoTextSinceSec == 0L) prefs.autoTextSinceSec = System.currentTimeMillis() / 1000
        Thread({
            runCatching { LibraryTranscriber.get(this).resumeUnfinished() }
            runCatching { FileOutputs.get(this).resumeUnfinished() }
            runCatching { Sources.get(this).resumeUnfinished() }
        }, "mirza-text-resume").start()
    }

    /** Dictation audio left on disk by a killed app or a failed upload becomes text again. */
    private fun recoverInterruptedDictations(prefs: Prefs) {
        if (prefs.accessToken.isBlank() && prefs.refreshToken.isBlank()) return
        DictationRecoveryWorker.enqueue(this, delayMs = 0)
    }

    private fun initErrorReports(prefs: Prefs) {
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
            o.setBeforeSend { event, hint ->
                event.message?.let {
                    it.formatted = CrashScrub.scrub(it.formatted)
                    it.message = CrashScrub.scrub(it.message)
                }
                event.exceptions?.forEach { it.value = CrashScrub.scrub(it.value) }
                // With "گزارش عیب‌یابی" on, the (already scrubbed) diagnostic log rides along with the report.
                if (Prefs(this).debugLog) {
                    runCatching { AppLog.file()?.readBytes()?.takeLast(LOG_ATTACHMENT_BYTES) }.getOrNull()?.let {
                        hint.addAttachment(Attachment(it.toByteArray(), "qalam-log.txt", "text/plain"))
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

    private fun initUsageEvents(prefs: Prefs) {
        // Test builds (emulator, development) never send: they would mix into the real usage numbers.
        if (BuildConfig.DEBUG || BuildConfig.USAGE_URL.isBlank() || BuildConfig.USAGE_SITE_ID.isBlank()) return
        val http = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
        val json = "application/json".toMediaType()
        Monitoring.usage = UsageSender(
            url = BuildConfig.USAGE_URL,
            siteId = BuildConfig.USAGE_SITE_ID,
            anonymousId = prefs.installId,
            appVersion = BuildConfig.VERSION_NAME,
            language = Locale.getDefault().toLanguageTag(),
            userAgent = "Mozilla/5.0 (Linux; Android ${android.os.Build.VERSION.RELEASE}; Mobile) MirzaQalam/${BuildConfig.VERSION_NAME}",
        ) { url, body, userAgent ->
            http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).post(body.toRequestBody(json)).build()).execute().close()
        }
    }

    private companion object {
        const val LOG_ATTACHMENT_BYTES = 200_000
    }
}

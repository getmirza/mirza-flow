package app.getmirza.qalam

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout

/**
 * «شیوهٔ پردازش»: online (Mirza account) or offline (the on-device engine, about 42 MB, downloaded when chosen);
 * delete the engine. Shared by the full app's account page and the keyboard app
 * (docs/APP_SPLIT_PLAN_2026-11.md). Call [refresh] when the page shows, and [destroy] when it closes.
 */
class OfflineCard(private val activity: Activity, private val prefs: Prefs) {
    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val offlineState = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val offlineBar = GradientBar(activity).apply { visibility = View.GONE }
    private val offlineActions = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    @Volatile private var downloading = false

    val view: View = context.card {
        addView(context.cardTitle(tr("شیوهٔ پردازش", "Processing")))
        addView(offlineState)
        addView(offlineBar, LinearLayout.LayoutParams(MATCH, context.dp(4)).apply { topMargin = context.dp(8) })
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    }

    fun refresh() = renderOffline()

    /** Stops a download in progress (the page is closing). */
    fun destroy() {
        downloading = false
    }

    /**
     * The processing mode, the same choice as the first run's (owner, 10 Nov): «آنلاین» or «آفلاین». Choosing offline
     * without the engine on the phone starts its download; dictation stays online until the engine is ready.
     */
    private fun renderOffline() {
        offlineActions.removeAllViews()
        if (downloading) return
        offlineState.setTextColor(MirzaTokens.textSecondary)
        if (!OfflineSetup.isSupported()) {
            offlineState.text = tr("این گوشی از پردازش آفلاین پشتیبانی نمی‌کند. دیکته با حساب میرزا و آنلاین انجام می‌شود.", "This phone doesn't support offline processing. Dictation runs online with your Mirza account.")
            return
        }
        val ready = prefs.isOfflineModelDownloaded()
        val offline = prefs.useOfflineModel
        offlineActions.addView(segmented(context, listOf(tr("آنلاین", "Online"), tr("آفلاین", "Offline")), if (offline) 1 else 0) { i ->
            val chosen = if (i == 1) ProcessingMode.OFFLINE else ProcessingMode.ONLINE
            val engineReady = prefs.isOfflineModelDownloaded()
            val change = OnboardingFlow.modeChange(ProcessingMode.of(prefs.useOfflineModel), chosen, engineReady)
            if (change == ModeChange.NONE) return@segmented
            prefs.useOfflineModel = chosen.useOfflineModel
            Monitoring.event("processing_mode_changed", mapOf("mode" to chosen.name.lowercase(), "engine_ready" to engineReady))
            if (change == ModeChange.SWITCH_AND_DOWNLOAD) startOfflineDownload() else renderOffline()
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = context.dp(8) })
        offlineState.text = when {
            offline && ready -> tr("روی خود گوشی، بدون اینترنت و بدون حساب. دقتش از آنلاین کمتر است و متن مرتب نمی‌شود.", "On the phone itself, without internet or an account. It's less accurate than online and doesn't tidy the text.")
            offline -> tr("موتور آفلاین (حدود ۴۲ مگابایت) هنوز روی گوشی نیست. تا آماده شود، دیکته آنلاین انجام می‌شود.", "The offline engine (about 42 MB) isn't on the phone yet. Until it is, dictation runs online.")
            ready -> tr("با حساب میرزا: دقیق‌تر و با متن مرتب. موتور آفلاین هم روی گوشی هست و وقتی اینترنت یا حساب نباشد خودکار به کار می‌رود.", "With your Mirza account: more accurate, with tidy text. The offline engine is on the phone too and is used automatically when there's no internet or account.")
            else -> tr("با حساب میرزا: دقیق‌تر و با متن مرتب. برای آفلاین، موتوری حدود ۴۲ مگابایت دانلود می‌شود.", "With your Mirza account: more accurate, with tidy text. Offline downloads an engine of about 42 MB.")
        }
        if (offline && !ready) {
            offlineActions.addView(context.primaryButton(tr("دانلود موتور", "Download engine"), Icon.CLOUD_DOWNLOAD) { startOfflineDownload() })
        }
        if (ready) {
            offlineActions.addView(context.secondaryButton(tr("حذف موتور", "Delete engine"), Icon.TRASH) {
                OfflineSetup.delete(activity)
                prefs.useOfflineModel = false
                renderOffline()
            })
        }
    }

    private fun startOfflineDownload() {
        if (downloading) return
        downloading = true
        offlineBar.visibility = View.VISIBLE
        offlineBar.fraction = null
        offlineState.text = tr("در حال دانلود…", "Downloading…")
        offlineActions.removeAllViews()
        Monitoring.event("offline_download_start")
        Thread({
            val error = try {
                OfflineSetup.download(activity, isCancelled = { !downloading }) { p ->
                    main.post {
                        if (p >= 0f) {
                            offlineBar.fraction = p
                            offlineState.text = Dates.persianDigits(tr("در حال دانلود… ٪${(p * 100).toInt()}", "Downloading… ${(p * 100).toInt()}%"))
                        }
                    }
                }
                null
            } catch (e: Exception) {
                Report.problem("offline_download_failed", e.message ?: e::class.java.simpleName, e)
                UserErrors.text(e, tr("دانلود نشد", "Download failed"))
            }
            main.post {
                if (activity.isDestroyed) return@post
                downloading = false
                offlineBar.visibility = View.GONE
                renderOffline()
                if (error != null) { offlineState.text = tr("دانلود نشد: $error", "Download failed: $error"); offlineState.setTextColor(MirzaTokens.Accent.error) }
                else Snack.show(activity, tr("موتور بدون اینترنت آماده است", "The offline engine is ready"))
            }
        }, "mirza-offline-download").start()
    }
}

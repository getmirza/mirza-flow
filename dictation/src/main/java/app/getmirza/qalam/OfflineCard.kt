package app.getmirza.qalam

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout

/**
 * «دیکتهٔ بدون اینترنت»: download the on-device engine (about 42 MB, only when asked), use it always or only when
 * offline, or delete it. Shared by the full app's account page and the keyboard app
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
        addView(context.cardTitle(tr("دیکتهٔ بدون اینترنت", "Offline dictation")))
        addView(offlineState)
        addView(offlineBar, LinearLayout.LayoutParams(MATCH, context.dp(4)).apply { topMargin = context.dp(8) })
        addView(offlineActions, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    }

    fun refresh() = renderOffline()

    /** Stops a download in progress (the page is closing). */
    fun destroy() {
        downloading = false
    }

    private fun renderOffline() {
        offlineActions.removeAllViews()
        val ready = prefs.isOfflineModelDownloaded()
        when {
            downloading -> Unit
            ready -> {
                offlineState.text = tr("موتور روی گوشی است. دقتش از موتور آنلاین کمتر است و متن مرتب نمی‌شود؛ وقتی اینترنت یا حساب نباشد خودکار به کار می‌رود.", "The engine is on the phone. It's less accurate than the online engine and doesn't tidy the text; it's used automatically when there's no internet or account.")
                offlineActions.addView(ToggleRow(context, tr("همیشه روی گوشی", "Always on the phone"), tr("دیکته حتی با اینترنت هم روی خود گوشی انجام شود", "Dictate on the phone even when online")).apply {
                    isChecked = prefs.useOfflineModel
                    onChange = { on -> prefs.useOfflineModel = on }
                })
                offlineActions.addView(context.secondaryButton(tr("حذف موتور", "Delete engine"), Icon.TRASH) {
                    OfflineSetup.delete(activity)
                    prefs.useOfflineModel = false
                    renderOffline()
                })
            }
            OfflineSetup.isSupported() -> {
                offlineState.text = tr("برای دیکته بدون اینترنت، موتوری حدود ۴۲ مگابایت فقط وقتی بخواهید دانلود می‌شود.", "For offline dictation, an engine of about 42 MB is downloaded, only when you ask.")
                offlineActions.addView(context.primaryButton(tr("دانلود موتور", "Download engine"), Icon.CLOUD_DOWNLOAD) { startOfflineDownload() })
            }
            else -> offlineState.text = tr("این گوشی از موتور بدون اینترنت پشتیبانی نمی‌کند.", "This phone doesn't support the offline engine.")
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

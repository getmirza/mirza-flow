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
        addView(context.cardTitle("دیکتهٔ بدون اینترنت"))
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
                offlineState.text = "موتور روی گوشی است. دقتش از موتور آنلاین کمتر است و متن مرتب نمی‌شود؛ وقتی اینترنت یا حساب نباشد خودکار به کار می‌رود."
                offlineActions.addView(ToggleRow(context, "همیشه روی گوشی", "دیکته حتی با اینترنت هم روی خود گوشی انجام شود").apply {
                    isChecked = prefs.useOfflineModel
                    onChange = { on -> prefs.useOfflineModel = on }
                })
                offlineActions.addView(context.secondaryButton("حذف موتور", Icon.TRASH) {
                    OfflineSetup.delete(activity)
                    prefs.useOfflineModel = false
                    renderOffline()
                })
            }
            OfflineSetup.isSupported() -> {
                offlineState.text = "برای دیکته بدون اینترنت، موتوری حدود ۴۲ مگابایت فقط وقتی بخواهید دانلود می‌شود."
                offlineActions.addView(context.primaryButton("دانلود موتور", Icon.CLOUD_DOWNLOAD) { startOfflineDownload() })
            }
            else -> offlineState.text = "این گوشی از موتور بدون اینترنت پشتیبانی نمی‌کند."
        }
    }

    private fun startOfflineDownload() {
        if (downloading) return
        downloading = true
        offlineBar.visibility = View.VISIBLE
        offlineBar.fraction = null
        offlineState.text = "در حال دانلود…"
        offlineActions.removeAllViews()
        Monitoring.event("offline_download_start")
        Thread({
            val error = try {
                OfflineSetup.download(activity, isCancelled = { !downloading }) { p ->
                    main.post {
                        if (p >= 0f) {
                            offlineBar.fraction = p
                            offlineState.text = Dates.persianDigits("در حال دانلود… ٪${(p * 100).toInt()}")
                        }
                    }
                }
                null
            } catch (e: Exception) {
                Report.problem("offline_download_failed", e.message ?: e::class.java.simpleName, e)
                UserErrors.text(e, "دانلود نشد")
            }
            main.post {
                if (activity.isDestroyed) return@post
                downloading = false
                offlineBar.visibility = View.GONE
                renderOffline()
                if (error != null) { offlineState.text = "دانلود نشد: $error"; offlineState.setTextColor(MirzaTokens.Accent.error) }
                else Snack.show(activity, "موتور بدون اینترنت آماده است")
            }
        }, "mirza-offline-download").start()
    }
}

package app.getmirza.qalam

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar

/**
 * «پشتیبان بدون اینترنت» as a card: in Settings (always, with «حذف» once it is on the phone) and, with [library], the
 * offer on the library page after the first online text. It only draws what [OfflineBackup.look] says and hands the
 * taps to [OfflineBackup]. Call [refresh] when the page shows and [destroy] when it closes.
 */
class BackupCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val library: Boolean,
) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view: LinearLayout = activity.card {
        addView(activity.cardTitle(OfflineBackup.TITLE))
        addView(body)
        visibility = View.GONE
    }
    private val surface = if (library) "library" else "settings"
    private var drawn: OfflineBackup.Look? = null
    private var bar: ProgressBar? = null

    private val onChange: () -> Unit = { if (!activity.isDestroyed) refresh() }
    private val onFallback: (OfflineModelSpec?) -> Unit = { onChange() }
    private val onSpeech = ModelDownloads.Listener { onChange() }

    init {
        OfflineBackup.listen(onChange)
        OcrModel.listen(onChange)
        OfflineFallbackDownloads.listen(onFallback)
        ModelDownloads.listen(onSpeech)
    }

    fun destroy() {
        OfflineBackup.unlisten(onChange)
        OcrModel.unlisten(onChange)
        OfflineFallbackDownloads.unlisten(onFallback)
        ModelDownloads.unlisten(onSpeech)
    }

    fun refresh() {
        // The library page is drawn often: nothing is read from the disk while there is no offer to show.
        val look = if (library && (!OfflineBackup.hadOnlineResult(activity) || OfflineBackup.isDismissed(activity))) null
            else OfflineBackup.look(OfflineBackup.state(activity, prefs, api), library)
        view.visibility = if (look == null) View.GONE else View.VISIBLE
        if (look == drawn) return
        // Only the bar moved: the buttons stay where they are, under the finger.
        val before = drawn
        drawn = look
        if (look != null && before != null && bar != null && look.percent != null && before.copy(percent = look.percent) == look) {
            showPercent(look.percent)
            return
        }
        body.removeAllViews()
        bar = null
        if (look == null) return
        if (library && before == null) Monitoring.event("offline_backup_shown", mapOf("surface" to surface))
        body.addView(activity.text(look.body, MirzaTokens.Type.body2, if (look.errorTone) MirzaTokens.Accent.error else MirzaTokens.textSecondary))
        look.percent?.let { percent ->
            bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; styleMirza() }
            body.addView(bar, LinearLayout.LayoutParams(MATCH, activity.dp(8)).apply { topMargin = activity.dp(12) })
            showPercent(percent)
        }
        look.primary?.let { b -> body.addView(activity.primaryButton(b.label) { tapped(b.action) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) }) }
        look.link?.let { b -> body.addView(activity.textButton(b.label) { tapped(b.action) }.apply { minHeight = activity.dp(48) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }) }
        look.secondary?.let { b -> body.addView(activity.secondaryButton(b.label) { tapped(b.action) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) }) }
    }

    private fun showPercent(percent: Int) = bar?.apply {
        isIndeterminate = percent < 0
        if (percent >= 0) progress = percent
    }

    private fun tapped(action: OfflineBackup.Action) {
        when (action) {
            OfflineBackup.Action.WIFI -> OfflineBackup.download(activity, prefs, api, wifiOnly = true, surface = surface)
            OfflineBackup.Action.NOW -> OfflineBackup.download(activity, prefs, api, wifiOnly = false, surface = surface)
            OfflineBackup.Action.STOP -> OfflineBackup.stop(activity)
            OfflineBackup.Action.DISMISS -> OfflineBackup.dismiss(activity)
            OfflineBackup.Action.DELETE -> MirzaDialog.show(
                activity, tr("حذف پشتیبان", "Delete the backup"),
                tr("مدل‌های گفتار و خواندن عکس از گوشی پاک می‌شوند. بدون اینترنت دیگر متنی نوشته نمی‌شود تا دوباره دانلود کنید.", "The speech and photo-reading models are removed from the phone. Without internet no text is written until you download them again."),
                listOf(DialogButton(tr("بماند", "Keep")), DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
                    Thread({ OfflineBackup.delete(activity.applicationContext) }, "mirza-backup-delete").start()
                }),
            )
        }
        refresh()
    }
}

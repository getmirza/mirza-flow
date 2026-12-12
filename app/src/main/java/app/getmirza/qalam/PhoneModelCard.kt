package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.widget.LinearLayout

/** Settings: one [PhoneModel], beside the offline speech models. What it is for, size, download, progress, delete. */
class PhoneModelCard(
    private val activity: Activity,
    private val model: PhoneModel,
    title: String,
    private val about: String,
    private val unsupported: String,
    private val credit: String,
) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view = activity.card {
        addView(activity.cardTitle(title))
        addView(body)
    }
    private val onChange: () -> Unit = { if (!activity.isDestroyed) refresh() }

    init {
        view.layoutParams = activity.cardParams()
        model.listen(onChange)
    }

    fun destroy() { model.unlisten(onChange) }

    fun refresh() = with(activity) {
        body.removeAllViews()
        fun line(value: String, color: Int = MirzaTokens.textSecondary) =
            body.addView(text(value, MirzaTokens.Type.caption, color), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4) })
        if (!model.isSupported()) {
            line(unsupported)
            return@with
        }
        line(about)
        val size = Dates.persianDigits(tr("${model.megabytes} مگابایت", "${model.megabytes} MB"))
        val busy = model.state
        val ready = model.isReady(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val status = when {
            busy != null -> Dates.persianDigits(tr("در حال دانلود: ${(busy.fraction * 100).toInt()}٪ از $size", "Downloading: ${(busy.fraction * 100).toInt()}% of $size"))
            ready -> tr("روی گوشی است، $size", "On this phone, $size")
            else -> size
        }
        row.addView(text(status, MirzaTokens.Type.body2), LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(when {
            busy != null -> iconButton(Icon.STOP, tr("توقف دانلود", "Stop download"), MirzaTokens.textSecondary) { model.stop() }
            ready -> iconButton(Icon.TRASH, tr("حذف", "Delete"), MirzaTokens.textSecondary) { model.delete(this) }
            else -> iconButton(Icon.CLOUD_DOWNLOAD, tr("دانلود", "Download"), MirzaTokens.Accent.primary) { model.download(this) }
        })
        body.addView(row)
        model.error?.let { line(it, MirzaTokens.Accent.error) }
        // The licence asks for the author's name beside the model.
        line(credit)
    }
}

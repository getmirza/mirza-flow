package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.widget.LinearLayout

/** Settings: «خواندن متن عکس بدون اینترنت», beside the offline speech models. Size, download, progress, delete. */
class OcrCard(private val activity: Activity) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view = activity.card {
        addView(activity.cardTitle(tr("خواندن متن عکس بدون اینترنت", "Read text from photos offline")))
        addView(body)
    }
    private val onChange: () -> Unit = { if (!activity.isDestroyed) refresh() }

    init {
        view.layoutParams = activity.cardParams()
        OcrModel.listen(onChange)
    }

    fun destroy() { OcrModel.unlisten(onChange) }

    fun refresh() = with(activity) {
        body.removeAllViews()
        fun line(value: String, color: Int = MirzaTokens.textSecondary) =
            body.addView(text(value, MirzaTokens.Type.caption, color), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4) })
        if (!OcrModel.isSupported()) {
            line(tr("این گوشی از خواندن عکس بدون اینترنت پشتیبانی نمی‌کند.", "This phone can't read photos without internet."))
            return@with
        }
        line(tr("وقتی وارد حساب نیستید یا اینترنت ندارید، متن عکس و PDF روی همین گوشی خوانده می‌شود. رایگان است؛ دقت خواندن با اینترنت بیشتر است.", "When you are signed out or have no internet, text in photos and PDFs is read on this phone. It's free; reading online is more accurate."))
        val size = Dates.persianDigits(tr("${OcrModel.megabytes} مگابایت", "${OcrModel.megabytes} MB"))
        val busy = OcrModel.state
        val ready = OcrModel.isReady(this)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val status = when {
            busy != null -> Dates.persianDigits(tr("در حال دانلود: ${(busy.fraction * 100).toInt()}٪ از $size", "Downloading: ${(busy.fraction * 100).toInt()}% of $size"))
            ready -> tr("روی گوشی است، $size", "On this phone, $size")
            else -> size
        }
        row.addView(text(status, MirzaTokens.Type.body2), LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(when {
            busy != null -> iconButton(Icon.STOP, tr("توقف دانلود", "Stop download"), MirzaTokens.textSecondary) { OcrModel.stop() }
            ready -> iconButton(Icon.TRASH, tr("حذف", "Delete"), MirzaTokens.textSecondary) { OcrModel.delete(this) }
            else -> iconButton(Icon.CLOUD_DOWNLOAD, tr("دانلود", "Download"), MirzaTokens.Accent.primary) { OcrModel.download(this) }
        })
        body.addView(row)
        OcrModel.error?.let { line(it, MirzaTokens.Accent.error) }
        // The licence asks for the author's name beside the model.
        line(OcrModel.CREDIT)
    }
}

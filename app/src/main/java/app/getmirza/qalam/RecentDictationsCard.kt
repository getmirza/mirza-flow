package app.getmirza.qalam

import android.app.Activity
import android.view.View
import android.widget.LinearLayout

/**
 * «دیکته‌های اخیر» at the bottom of the keyboard page: the last three dictations and a line of numbers about them.
 * It lives in the full app because dictations are files in the app's library; the keyboard page itself
 * ([KeyboardScreen]) is shared with the keyboard app, which has no library (docs/APP_SPLIT_PLAN_2026-11.md).
 */
class RecentDictationsCard(
    private val activity: Activity,
    private val openFile: (FileEntry) -> Unit,
    private val showAll: () -> Unit,
) {
    private val context get() = activity
    private val recentRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val statsLine = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)

    val view: View = context.card(padV = 8) {
        addView(context.cardTitle("دیکته‌های اخیر", "همه") { showAll() })
        addView(recentRows)
        addView(statsLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(8) })
    }

    /** The account's dictations, newest first. */
    fun show(entries: List<FileEntry>, jalali: Boolean) {
        recentRows.removeAllViews()
        if (entries.isEmpty()) {
            recentRows.addView(context.text("هنوز دیکته‌ای نیست. حباب یا کیبرد را روشن کنید و در هر برنامه‌ای حرف بزنید.", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
                .apply { setPadding(0, context.dp(8), 0, context.dp(8)) })
            statsLine.visibility = View.GONE
            return
        }
        entries.take(3).forEachIndexed { i, entry ->
            if (i > 0) recentRows.addView(rowDivider(context))
            recentRows.addView(fileRow(context, entry, jalali, withTile = false) { openFile(entry) })
        }
        val weekAgo = System.currentTimeMillis() / 1000 - 7 * 24 * 3600
        val words = entries.filter { it.whenSec >= weekAgo }.sumOf { dictationStats(it.text).first }
        statsLine.visibility = if (words > 0) View.VISIBLE else View.GONE
        statsLine.text = Dates.persianDigits("این هفته ${"%,d".format(java.util.Locale.US, words).replace(',', '٬')} کلمه گفتید · حدود ${Math.round(words / 40.0)} دقیقه صرفه‌جویی در تایپ")
    }
}

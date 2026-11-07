package app.getmirza.qalam

import android.app.Activity
import android.view.View
import android.widget.LinearLayout

/**
 * «دیکته‌های اخیر» at the bottom of the keyboard page: the last three dictations and a line of numbers about them;
 * «همه» opens the whole list here. Dictations are not library files (owner, 7 Nov), so this is their only list.
 * It lives in the full app because the keyboard page itself
 * ([KeyboardScreen]) is shared with the keyboard app, which has no library (docs/APP_SPLIT_PLAN_2026-11.md).
 */
class RecentDictationsCard(
    private val activity: Activity,
    private val openFile: (FileEntry) -> Unit,
) {
    private var expanded = false
    private var last: List<FileEntry> = emptyList()
    private var lastJalali = true
    private val context get() = activity
    private val recentRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val statsLine = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)

    val view: View = context.card(padV = 8) {
        addView(context.cardTitle(tr("دیکته‌های اخیر", "Recent dictations"), tr("همه", "All")) { expanded = !expanded; show(last, lastJalali) })
        addView(recentRows)
        addView(statsLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(8) })
    }

    /** The account's dictations, newest first. */
    fun show(entries: List<FileEntry>, jalali: Boolean) {
        last = entries
        lastJalali = jalali
        recentRows.removeAllViews()
        if (entries.isEmpty()) {
            recentRows.addView(context.text(tr("هنوز دیکته‌ای نیست. حباب یا کیبرد را روشن کنید و در هر برنامه‌ای حرف بزنید.", "No dictations yet. Turn on the bubble or the keyboard and speak in any app."), MirzaTokens.Type.body2, MirzaTokens.textSecondary)
                .apply { setPadding(0, context.dp(8), 0, context.dp(8)) })
            statsLine.visibility = View.GONE
            return
        }
        entries.take(if (expanded) entries.size else 3).forEachIndexed { i, entry ->
            if (i > 0) recentRows.addView(rowDivider(context))
            recentRows.addView(fileRow(context, entry, jalali, withTile = false) { openFile(entry) })
        }
        val weekAgo = System.currentTimeMillis() / 1000 - 7 * 24 * 3600
        val words = entries.filter { it.whenSec >= weekAgo }.sumOf { dictationStats(it.text).first }
        statsLine.visibility = if (words > 0) View.VISIBLE else View.GONE
        val count = "%,d".format(java.util.Locale.US, words).let { if (AppLanguage.isFa) it.replace(',', '٬') else it }
        val saved = Math.round(words / 40.0)
        statsLine.text = Dates.persianDigits(tr("این هفته $count کلمه گفتید · حدود $saved دقیقه صرفه‌جویی در تایپ", "This week you said $count words · about $saved min of typing saved"))
    }
}

package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import app.getmirza.qalam.DictationItem
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Report
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.util.concurrent.ExecutorService

/**
 * «نوشته‌های اخیر» on the keyboard app's home (card #43, part 5: the home is where past writing is): the account's
 * last dictations from `GET /dictation/history?scope=dictation`. A tap copies the text. Offline dictations never
 * reach the server, so they are not here. Call [refresh] when the page shows.
 */
class RecentWritingsCard(
    private val activity: Activity,
    private val api: MirzaApi,
    private val io: ExecutorService,
) {
    private val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    @Volatile private var loading = false

    val view: View = activity.card(padV = 8) {
        addView(activity.cardTitle(tr("نوشته‌های اخیر", "Recent writing"), tr("همه", "All")) {
            activity.startActivity(Intent(activity, WritingsActivity::class.java))
        })
        addView(rows)
    }

    fun refresh() {
        if (!api.auth.isSignedIn) return note(tr("بعد از ورود به حساب، متن‌هایی که با صدا نوشته‌اید اینجا می‌آید.", "After you sign in, what you wrote by voice shows here."))
        if (loading) return
        loading = true
        if (rows.childCount == 0) note(tr("در حال دریافت…", "Loading…"))
        io.execute {
            val result = runCatching { api.fetchHistory(scope = "dictation", limit = SHOWN) }
            activity.runOnUiThread {
                loading = false
                if (activity.isDestroyed) return@runOnUiThread
                // Signed out while this was loading: the old account's texts must not show.
                if (!api.auth.isSignedIn) return@runOnUiThread refresh()
                result.onSuccess { show(it) }.onFailure {
                    if (it !is java.io.IOException) Report.problem("keyboard_history_failed", it.message ?: it::class.java.simpleName, it)
                    note(tr("نوشته‌ها دریافت نشد. بعداً دوباره سر بزنید.", "Couldn't load your writing. Check again later."))
                }
            }
        }
    }

    private fun show(items: List<DictationItem>) {
        rows.removeAllViews()
        if (items.isEmpty()) return note(tr("هنوز نوشته‌ای نیست. در هر برنامه‌ای میکروفون آبی کیبورد میرزا را بزنید و حرف بزنید.", "Nothing yet. In any app, tap the Mirza keyboard's blue microphone and speak."))
        items.take(SHOWN).forEachIndexed { i, item ->
            if (i > 0) rows.addView(rowDivider(activity))
            rows.addView(activity.writingRow(item, maxLines = 2))
        }
    }

    private fun note(message: String) {
        rows.removeAllViews()
        rows.addView(activity.text(message, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { setPadding(0, activity.dp(8), 0, activity.dp(8)) })
    }

    private companion object {
        const val SHOWN = 3
    }
}

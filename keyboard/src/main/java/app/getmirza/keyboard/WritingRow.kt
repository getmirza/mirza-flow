package app.getmirza.keyboard

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import app.getmirza.qalam.DictationItem
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineDictations
import app.getmirza.qalam.Snack
import app.getmirza.qalam.Tone
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.chip
import app.getmirza.qalam.dp
import app.getmirza.qalam.formatTimestamp
import app.getmirza.qalam.pressable
import app.getmirza.qalam.text
import app.getmirza.qalam.tr

/** One past dictation: its text (cut after [maxLines]) and time. A tap copies the whole text. */
fun Activity.writingRow(item: DictationItem, maxLines: Int) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(0, dp(8), 0, dp(8))
    isClickable = true
    background = pressable(this@writingRow)
    contentDescription = tr("کپی متن", "Copy text")
    addView(text(item.text, MirzaTokens.Type.body2).apply { this.maxLines = maxLines; ellipsize = TextUtils.TruncateAt.END })
    val time = text(formatTimestamp(item.createdAt), MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    if (!OfflineDictations.isOffline(item)) addView(time, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })
    else addView(LinearLayout(this@writingRow).apply {
        // Made on the phone, never on the server (owner, 4 Dec): a small «آفلاین» beside its time.
        gravity = Gravity.CENTER_VERTICAL
        addView(time)
        addView(chip(tr("آفلاین", "Offline"), Tone.MUTED), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
    }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(2) })
    setOnClickListener {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mirza", item.text))
        Monitoring.event("keyboard_history_copied")
        Snack.show(this@writingRow, tr("متن کپی شد", "Text copied"))
    }
}

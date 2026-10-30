package app.getmirza.qalam

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * The first page. It does two things: start a recording, and show the last three files.
 * Everything else lives in the other menu pages.
 *
 * The page only draws; the Activity decides what a tap does and hands the files in with [showFiles].
 */
class HomeScreen(
    private val context: Context,
    /** One tap on the red button: start recording, or go back to the recording that is running. */
    private val onRecord: () -> Unit,
    /** Long press on the red button: choose what to record (meeting in the room, online meeting, phone call). */
    private val onRecordChoices: () -> Unit,
    /** "همه": the Files page. */
    private val onShowAllFiles: () -> Unit,
    private val onOpenFile: (FileEntry) -> Unit,
) {
    private val buttonTitle = text("ضبط جلسه", MirzaTokens.Type.h6, MirzaTokens.textPrimary)
    private val buttonHint = text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
    private val lastFiles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(MirzaTokens.Size.SCREEN_PADDING)
        setPadding(pad, pad, pad, pad)
        addView(header())
        addView(recordButtonArea(), LinearLayout.LayoutParams(MATCH, 0, 1f))
        addView(lastFilesCard(), LinearLayout.LayoutParams(MATCH, WRAP))
    }

    init {
        showRecordingState(active = false)
    }

    /** The newest files, newest first. Only the first three are shown. */
    fun showFiles(entries: List<FileEntry>) {
        lastFiles.removeAllViews()
        if (entries.isEmpty()) {
            lastFiles.addView(
                text(
                    "اولین جلسه را ضبط کنید یا یک ویس را با میرزا به اشتراک بگذارید.",
                    MirzaTokens.Type.body2,
                    MirzaTokens.textSecondary,
                ),
            )
            return
        }
        entries.take(SHOWN_FILES).forEachIndexed { i, entry ->
            if (i > 0) lastFiles.addView(divider(context))
            lastFiles.addView(fileRow(context, entry) { onOpenFile(entry) })
        }
    }

    /** While a recording runs, the button takes the user back to it instead of starting another. */
    fun showRecordingState(active: Boolean) {
        buttonTitle.text = if (active) "در حال ضبط" else "ضبط جلسه"
        buttonHint.text = if (active) "برای برگشتن به ضبط بزنید" else "یک ضربه برای شروع · نگه دارید تا نوع ضبط را انتخاب کنید"
    }

    // ---- Pieces -----------------------------------------------------------------------------

    private fun header() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // The app icon, from the same drawable the launcher uses.
        addView(ImageView(context).apply { setImageResource(R.drawable.ic_app_icon) }, LinearLayout.LayoutParams(dp(32), dp(32)))
        addView(
            text("میرزا", MirzaTokens.Type.h5, MirzaTokens.Accent.primary),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) },
        )
    }

    /** The big red microphone with its two lines of text, centred in the free space. */
    private fun recordButtonArea() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(redMicrophone(), LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP)))
        addView(buttonTitle, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(16) })
        addView(buttonHint, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
    }

    private fun redMicrophone() = FrameLayout(context).apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(MirzaTokens.error.main)
        }
        elevation = dp(8).toFloat()
        isClickable = true
        contentDescription = "ضبط جلسه"
        setOnClickListener { onRecord() }
        setOnLongClickListener { onRecordChoices(); true }
        addView(
            ImageView(context).apply { setImageResource(R.drawable.ic_kb_mic) },
            FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER),
        )
    }

    private fun lastFilesCard() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
        val pad = dp(MirzaTokens.Size.CARD_PADDING)
        setPadding(pad, dp(8), pad, dp(8))
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(40)
                addView(text("آخرین فایل‌ها", MirzaTokens.Type.subtitle2, MirzaTokens.textPrimary), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(
                    text("همه", MirzaTokens.Type.subtitle2, MirzaTokens.Accent.primary).apply {
                        gravity = Gravity.CENTER
                        minimumHeight = dp(40)
                        minimumWidth = dp(48)
                        setOnClickListener { onShowAllFiles() }
                    },
                )
            },
        )
        addView(divider(context))
        addView(lastFiles)
    }

    private fun text(value: String, style: MirzaTokens.TextStyle, color: Int) = TextView(context).apply {
        text = value
        applyType(style)
        setTextColor(color)
    }

    private fun dp(value: Int) = UiStyle.px(context, value)

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val BUTTON_DP = 128
        const val SHOWN_FILES = 3
    }
}

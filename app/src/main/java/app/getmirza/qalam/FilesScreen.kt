package app.getmirza.qalam

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** One row of a file list: the title, and when the file was made. Used on Home and on the Files page. */
fun fileRow(context: Context, item: LibraryItem, onClick: () -> Unit): View {
    val title = TextView(context).apply {
        text = RecorderActivity.isolateDigits(FileMeta.title(item.name))
        applyType(MirzaTokens.Type.subtitle2)
        setTextColor(MirzaTokens.textPrimary)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    val whenMade = TextView(context).apply {
        text = RecorderActivity.isolateDigits(FileMeta.whenLabel(item.modifiedSec))
        applyType(MirzaTokens.Type.caption)
        setTextColor(MirzaTokens.textSecondary)
    }
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = UiStyle.px(context, 56)
        isClickable = true
        setOnClickListener { onClick() }
        addView(title)
        addView(whenMade)
    }
}

/** A thin line between two rows. */
fun divider(context: Context) = View(context).apply {
    setBackgroundColor(MirzaTokens.divider)
    layoutParams = LinearLayout.LayoutParams(MATCH, 1)
}

/**
 * The Files page. For now: every recording on the phone, newest first.
 * Search, filters and the other kinds of files (dictations, links, PDFs) come in the next step.
 */
class FilesScreen(
    private val context: Context,
    private val onOpenFile: (LibraryItem) -> Unit,
    private val onOpenDictationHistory: () -> Unit,
) {
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val view: View = ScrollView(context).apply {
        isFillViewport = true
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val pad = UiStyle.px(context, MirzaTokens.Size.SCREEN_PADDING)
                setPadding(pad, pad, pad, pad)
                addView(title("فایل‌ها"))
                addView(card(list), cardParams())
                addView(card(historyRow()), cardParams())
            },
        )
    }

    /** Shows [items] (already newest first). */
    fun showFiles(items: List<LibraryItem>) {
        list.removeAllViews()
        if (items.isEmpty()) {
            list.addView(emptyMessage())
            return
        }
        items.forEachIndexed { i, item ->
            if (i > 0) list.addView(divider(context))
            list.addView(fileRow(context, item) { onOpenFile(item) })
        }
    }

    private fun historyRow() = fileLikeRow("تاریخچهٔ دیکته", "متن‌هایی که با کیبرد و حباب گفته‌اید") { onOpenDictationHistory() }

    private fun fileLikeRow(titleText: String, subtitle: String, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = UiStyle.px(context, 56)
        isClickable = true
        setOnClickListener { onClick() }
        addView(TextView(context).apply {
            text = titleText
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(MirzaTokens.textPrimary)
        })
        addView(TextView(context).apply {
            text = subtitle
            applyType(MirzaTokens.Type.caption)
            setTextColor(MirzaTokens.textSecondary)
        })
    }

    private fun emptyMessage() = TextView(context).apply {
        text = "هنوز فایلی ندارید. از صفحهٔ خانه یک جلسه ضبط کنید یا یک ویس را با میرزا به اشتراک بگذارید."
        applyType(MirzaTokens.Type.body2)
        setTextColor(MirzaTokens.textSecondary)
    }

    private fun title(text: String) = TextView(context).apply {
        this.text = text
        applyType(MirzaTokens.Type.h4)
        setTextColor(MirzaTokens.textPrimary)
        setPadding(0, 0, 0, UiStyle.px(context, MirzaTokens.Size.SCREEN_PADDING))
    }

    private fun card(inner: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = UiStyle.rect(MirzaTokens.paper, UiStyle.px(context, MirzaTokens.Radius.CARD))
        val pad = UiStyle.px(context, MirzaTokens.Size.CARD_PADDING)
        setPadding(pad, UiStyle.px(context, 8), pad, UiStyle.px(context, 8))
        addView(inner)
    }

    private fun cardParams() = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = UiStyle.px(context, 12) }
}

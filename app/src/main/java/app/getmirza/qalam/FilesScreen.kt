package app.getmirza.qalam

import android.content.Context
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyTone
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.UiStyle.styleOutlined

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/**
 * One row of a file list: the title, then "what it is · when", and for a recording a small label
 * that says where its text stands. Used on Home and on the Files page.
 */
fun fileRow(context: Context, entry: FileEntry, onClick: () -> Unit): View {
    val title = TextView(context).apply {
        text = RecorderActivity.isolateDigits(entry.title)
        applyType(MirzaTokens.Type.subtitle2)
        setTextColor(MirzaTokens.textPrimary)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    val details = TextView(context).apply {
        text = RecorderActivity.isolateDigits("${entry.kind.label} · ${FileMeta.whenLabel(entry.whenSec)}")
        applyType(MirzaTokens.Type.caption)
        setTextColor(MirzaTokens.textSecondary)
    }
    val words = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(title)
        addView(details)
    }
    // The design's small tile: a microphone for a recording, a keyboard for a dictation.
    val tile = android.widget.FrameLayout(context).apply {
        background = UiStyle.rect(MirzaTokens.neutral, UiStyle.px(context, MirzaTokens.Radius.SHAPE))
        addView(
            IconView(context, if (entry.kind == FileKind.RECORDING) Icon.MIC else Icon.KEYBOARD, MirzaTokens.textSecondary).apply { isClickable = false },
            android.widget.FrameLayout.LayoutParams(UiStyle.px(context, 20), UiStyle.px(context, 20), Gravity.CENTER),
        )
    }
    return LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = UiStyle.px(context, 64)
        isClickable = true
        background = pressable(context)
        setOnClickListener { onClick() }
        addView(tile, LinearLayout.LayoutParams(UiStyle.px(context, 40), UiStyle.px(context, 40)).apply { marginEnd = UiStyle.px(context, 12) })
        addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        statusLabel(context, entry.status)?.let { addView(it) }
    }
}

/** The small coloured label of a recording's text: ready, being made, or failed. No label when nothing was asked for. */
private fun statusLabel(context: Context, status: FileStatus): TextView? {
    val (text, tone) = when (status) {
        FileStatus.READY -> "متن آماده" to Tone.OK
        FileStatus.WORKING -> "در حال آماده شدن" to Tone.ACTIVE
        FileStatus.FAILED -> "خطا" to Tone.ERROR
        FileStatus.NONE -> return null
    }
    return TextView(context).apply {
        this.text = text
        applyTone(tone)
    }
}

/** A thin line between two rows. */
fun divider(context: Context) = View(context).apply {
    setBackgroundColor(MirzaTokens.divider)
    layoutParams = LinearLayout.LayoutParams(MATCH, 1)
}

/**
 * The Files page: a search box, three filters (all, recordings, dictations) and the list.
 * It only draws; the Activity gives it the entries with [show] and decides what a tap opens.
 */
class FilesScreen(
    private val context: Context,
    private val onOpen: (FileEntry) -> Unit,
    private val onOpenAccountHistory: () -> Unit,
) {
    private var all: List<FileEntry> = emptyList()
    private var kind: FileKind? = null
    private var query = ""

    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    val view: View = ScrollView(context).apply {
        isFillViewport = true
        isFocusableInTouchMode = true // so the search box does not grab the keyboard when the page opens
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val pad = dp(MirzaTokens.Size.SCREEN_PADDING)
                setPadding(pad, pad, pad, pad)
                addView(title("فایل‌ها"))
                addView(searchBox(), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
                addView(chips, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
                addView(card(list), cardParams())
                addView(card(accountHistoryRow()), cardParams())
            },
        )
    }

    init {
        drawChips()
    }

    /** Gives the page everything it can show; the page filters it itself. */
    fun show(entries: List<FileEntry>) {
        all = FileEntries.newestFirst(entries)
        drawList()
    }

    // ---- Drawing ----------------------------------------------------------------------------

    private fun drawList() {
        list.removeAllViews()
        val shown = FileEntries.filter(all, kind, query).take(MAX_ROWS)
        if (shown.isEmpty()) {
            list.addView(message(if (all.isEmpty()) EMPTY else NO_MATCH))
            return
        }
        shown.forEachIndexed { i, entry ->
            if (i > 0) list.addView(divider(context))
            list.addView(fileRow(context, entry) { onOpen(entry) })
        }
    }

    private fun drawChips() {
        chips.removeAllViews()
        listOf<Pair<String, FileKind?>>("همه" to null, FileKind.RECORDING.label to FileKind.RECORDING, FileKind.DICTATION.label to FileKind.DICTATION)
            .forEach { (label, value) ->
                chips.addView(
                    chip(label, selected = kind == value) {
                        kind = value
                        drawChips()
                        drawList()
                    },
                    LinearLayout.LayoutParams(WRAP, dp(32)).apply { marginEnd = dp(8) },
                )
            }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit) = TextView(context).apply {
        text = label
        applyType(MirzaTokens.Type.subtitle2)
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        setTextColor(if (selected) MirzaTokens.textPrimary else MirzaTokens.textSecondary)
        background = UiStyle.rect(
            color = if (selected) MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG) else android.graphics.Color.TRANSPARENT,
            radiusPx = dp(MirzaTokens.Radius.SHAPE),
            strokeColor = if (selected) MirzaTokens.primary.main else MirzaTokens.buttonOutlined,
            strokeWidthPx = dp(1),
        )
        setOnClickListener { onClick() }
    }

    private fun searchBox() = EditText(context).apply {
        hint = "جستجو در متن فایل‌ها"
        styleOutlined()
        maxLines = 1
        isSingleLine = true
        startIcon(Icon.SEARCH, MirzaTokens.textSecondary)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                drawList()
            }
        })
    }

    private fun accountHistoryRow() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(56)
        isClickable = true
        background = pressable(context)
        setOnClickListener { onOpenAccountHistory() }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("تاریخچهٔ حساب", MirzaTokens.Type.subtitle2, MirzaTokens.textPrimary))
            addView(text("همهٔ متن‌هایی که میرزا برای حساب شما ساخته (نمای قدیمی)", MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(20), dp(20)))
    }

    private fun message(value: String) = text(value, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply {
        setPadding(0, dp(12), 0, dp(12))
    }

    private fun title(value: String) = text(value, MirzaTokens.Type.h4, MirzaTokens.textPrimary).apply {
        setPadding(0, 0, 0, dp(MirzaTokens.Size.SCREEN_PADDING))
    }

    private fun text(value: String, style: MirzaTokens.TextStyle, color: Int) = TextView(context).apply {
        text = value
        applyType(style)
        setTextColor(color)
    }

    private fun card(inner: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
        val pad = dp(MirzaTokens.Size.CARD_PADDING)
        setPadding(pad, dp(8), pad, dp(8))
        addView(inner)
    }

    private fun cardParams() = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }

    private fun dp(value: Int) = UiStyle.px(context, value)

    private companion object {
        const val MAX_ROWS = 200
        const val EMPTY = "هنوز فایلی ندارید. از صفحهٔ خانه یک جلسه ضبط کنید یا یک ویس را با میرزا به اشتراک بگذارید."
        const val NO_MATCH = "موردی پیدا نشد."
    }
}

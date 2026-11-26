package app.getmirza.keyboard.full

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr
import com.anysoftkeyboard.api.KeyCodes

/**
 * Clipboard search (spec ک۱): which text items match what the person typed. Plain Kotlin, no Android.
 * One plain form for both sides: lower case, Persian letters for the Arabic «ي ك», Latin digits for Persian and
 * Arabic-Indic ones, no half-space or vowel marks, runs of spaces as one. Image items never match a query.
 * Nothing of the query is kept or sent: it lives in [MirzaClipSearchBar] while the search is open.
 */
object MirzaClipSearch {
    fun plain(text: CharSequence): String {
        val out = StringBuilder(text.length)
        var space = false
        for (c in text) {
            val ch = when (c) {
                'ي', 'ى' -> 'ی'
                'ك' -> 'ک'
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            }
            when {
                ch == '‌' || ch == '‎' || ch == '‏' || Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                ch.isWhitespace() -> space = out.isNotEmpty()
                else -> {
                    if (space) out.append(' ')
                    space = false
                    out.append(ch.lowercaseChar())
                }
            }
        }
        return out.toString()
    }

    fun index(items: List<ClipItem>): List<Pair<ClipItem, String>> = items.asSequence()
        .filter { it.uri == null && it.kind != ClipKind.IMAGE }
        .map { it to plain(it.text) }
        .toList()

    fun filter(index: List<Pair<ClipItem, String>>, query: CharSequence): List<ClipItem> {
        val normalized = plain(query)
        return index.asSequence().filter { (_, text) -> normalized in text }.map { it.first }.take(MAX_RESULTS).toList()
    }

    /** The strip shows at most this many results. */
    const val MAX_RESULTS = 50
    val SPACES = Regex("\\s+")
}

/**
 * The clipboard search strip (spec ک۱): it takes the top bar's place while the person types the query on the keys
 * under it (as Gboard's emoji search). Close («بستن») on the start edge, the query, then the matching items; a tap on
 * one pastes it. The keyboard service sends the key presses here while it [isOpen] ([onKey], [onText]), so nothing is
 * written into the app's field. The query is in memory only and goes when the strip closes.
 */
@SuppressLint("ViewConstructor")
class MirzaClipSearchBar(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onPick: (ClipItem) -> Unit,
    private val onClose: () -> Unit,
) {
    private var readItems: (() -> List<ClipItem>)? = null
    private var items: List<Pair<ClipItem, String>> = emptyList()
    private val query = StringBuilder()

    /** The items that match the query now (for tests too). */
    var results: List<ClipItem> = emptyList()
        private set

    val queryText: String get() = query.toString()

    private val queryView = TextView(context).apply {
        textSize = 14f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.START
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(palette.icon)
        setHintTextColor(palette.icon and 0x00FFFFFF or 0x99000000.toInt())
        hint = tr("جست‌وجو در کلیپ‌بورد", "Search the clipboard")
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_RTL
        tag = "query"
        setPadding(context.dp(10), 0, context.dp(10), 0)
        background = GradientDrawable().apply { cornerRadius = context.dp(16).toFloat(); setStroke(context.dp(1), palette.accent) }
    }
    private val resultRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }
    private val none = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(palette.icon)
        alpha = 0.7f
        text = tr("چیزی پیدا نشد", "Nothing found")
        setPadding(context.dp(8), 0, context.dp(8), 0)
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(palette.background)
        isClickable = true
        visibility = View.GONE
        setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
        addView(
            ImageView(context).apply {
                setImageResource(DictR.drawable.sol_close)
                setColorFilter(palette.icon)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = tr("بستن جست‌وجو", "Close search")
                isClickable = true
                setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onClose() }
            },
            LinearLayout.LayoutParams(context.dp(36), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        addView(queryView, LinearLayout.LayoutParams(context.dp(120), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(6) })
        addView(
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(resultRow)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )
    }

    val isOpen: Boolean get() = view.visibility == View.VISIBLE

    /** Opens with an empty query over the page's live items, pinned first. */
    fun open(readItems: () -> List<ClipItem>) {
        this.readItems = readItems
        view.visibility = View.VISIBLE
        refreshItems()
    }

    fun refreshItems() {
        val current = readItems?.invoke() ?: return
        items = MirzaClipSearch.index(current)
        render()
    }

    /** Closes and forgets the query. */
    fun close() {
        if (!isOpen) return
        readItems = null
        query.setLength(0)
        queryView.text = ""
        items = emptyList()
        results = emptyList()
        resultRow.removeAllViews()
        view.visibility = View.GONE
    }

    /**
     * A key while the strip is open: a character goes into the query, [DELETE] takes one out, [ENTER] closes. Returns
     * false for the other keys (shift, symbols, language), which the keyboard handles as usual.
     */
    fun onKey(code: Int): Boolean {
        when {
            code == DELETE -> { if (query.isNotEmpty()) query.setLength(query.length - Character.charCount(query.codePointBefore(query.length))) }
            code == ENTER -> { onClose(); return true }
            code > 0 -> { if (query.length < MAX_QUERY) query.appendCodePoint(code) }
            else -> return false
        }
        render()
        return true
    }

    /** Text from a long press or a key with several letters. */
    fun onText(text: CharSequence) {
        if (query.length + text.length <= MAX_QUERY) query.append(text)
        render()
    }

    private fun render() {
        queryView.text = query
        results = MirzaClipSearch.filter(items, query)
        resultRow.removeAllViews()
        if (results.isEmpty()) { resultRow.addView(none, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)); return }
        for (item in results) resultRow.addView(
            TextView(context).apply {
                text = item.text.trim().replace(MirzaClipSearch.SPACES, " ")
                textSize = 13f
                maxLines = 1
                maxWidth = context.dp(180)
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setTextColor(palette.icon)
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
                setPadding(context.dp(10), 0, context.dp(10), 0)
                background = GradientDrawable().apply {
                    cornerRadius = context.dp(14).toFloat()
                    setStroke(context.dp(1), if (item.pinned) palette.accent else palette.border)
                }
                contentDescription = tr("چسباندن ", "Paste ") + text
                tag = item.id
                isClickable = true
                setOnClickListener {
                    // Deletion or expiry can beat the queued view refresh.
                    if (readItems?.invoke()?.any { it.id == item.id && it.text == item.text } != true) {
                        refreshItems()
                        return@setOnClickListener
                    }
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onPick(item)
                }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(6) },
        )
    }

    companion object {
        const val DELETE = KeyCodes.DELETE
        const val ENTER = KeyCodes.ENTER
        const val MAX_QUERY = 64
    }
}

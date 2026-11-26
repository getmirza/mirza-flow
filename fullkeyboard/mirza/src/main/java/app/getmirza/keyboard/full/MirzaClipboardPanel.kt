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
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * Mirza's clipboard page (spec ک۱, ک۲, ک۴): it sits in the keys' frame like the emoji page, so the keyboard keeps its
 * height. A grid of cards (owner, 26 Nov: "cards, not rows"; two columns on a phone, [columnsFor]), read from the right,
 * pinned first, then newest first; long texts cut to three lines; each card with its kind's icon, pin and delete, and
 * its other shapes (smart paste) under the text; a filter row by kind; a bottom row with «اب» (back to the keys) and «پاک کردن همه»
 * (asks first; pinned items stay). A tap on an item pastes it.
 */
@SuppressLint("ViewConstructor")
class MirzaClipboardPanel(
    private val context: Context,
    private val palette: TopBarPalette,
    private val clipboard: MirzaClipboard,
    private val onPaste: (String) -> Unit,
    private val onKeys: () -> Unit,
    /** Screenshots (spec ک۵, B4): the newest one, or the first-use access offer, as a card at the top; null: none. */
    private val shots: MirzaShots? = null,
    private val onShot: (ShotAction, Shot?) -> Unit = { _, _ -> },
    private val search: MirzaClipSearchBar? = null,
) {
    /** The items on the page now (the system clip first when it is not in the history yet), for tests too. */
    var shownItems: List<ClipItem> = emptyList()
        private set
    private var filter: ClipKind? = null
    private var confirming = false
    private val refresh: () -> Unit = {
        if (isShowing) render() else search?.refreshItems()
    }
    private val shotRow = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private val filterRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(context.dp(8), 0, context.dp(8), 0)
    }
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(8))
    }
    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(list)
    }
    private val empty = TextView(context).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(palette.icon)
        alpha = 0.7f
        setPadding(context.dp(24), 0, context.dp(24), 0)
        visibility = View.GONE
    }
    private val bottom = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        isClickable = true // touches never fall through to the keys underneath
        visibility = View.GONE
    }

    init {
        view.addView(
            HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(filterRow)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(44)),
        )
        view.addView(
            android.widget.FrameLayout(context).apply {
                addView(scroll)
                addView(empty, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        view.addView(
            View(context).apply { setBackgroundColor(palette.border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1)),
        )
        view.addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(46)))
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    fun show(height: Int, bottomInset: Int) {
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(0, 0, 0, bottomInset)
        view.visibility = View.VISIBLE
        filter = null
        confirming = false
        clipboard.store.addListener(refresh)
        clipboard.onSystemClipChanged = refresh
        shots?.onNewest = refresh
        shots?.refresh()
        render()
        scroll.scrollTo(0, 0)
        clipboard.report("open")
    }

    fun hide() {
        view.visibility = View.GONE
        detach()
    }

    /** The page is hidden or replaced (a rebuilt keyboard view): it stops listening to the shared store (C5). */
    fun detach() {
        clipboard.store.removeListener(refresh)
        if (clipboard.onSystemClipChanged === refresh) clipboard.onSystemClipChanged = {}
        if (shots?.onNewest === refresh) shots.onNewest = {}
    }

    private fun items(): List<ClipItem> {
        val saved = clipboard.store.visible()
        val current = clipboard.shownSystemClip()?.takeIf { c -> saved.none { it.text.trim() == c.text.trim() } }
        // The system clip is on the page also before the history has it (history off, copied while the keyboard was
        // not running); never a clip excluded for privacy ([MirzaClipboard.shownSystemClip]).
        val head = current?.let { ClipItem(SYSTEM_ID, it.text, MirzaClipClassifier.classify(it.text.trim()), it.copiedAt, formatted = it.formatted) }
        return listOfNotNull(head) + saved
    }

    private fun render() {
        val all = items()
        if (filter != null && all.none { it.kind == filter }) filter = null
        shownItems = MirzaClipHistory.pinnedFirst(MirzaClipHistory.filter(all, filter))
        renderFilters(all)
        list.removeAllViews()
        list.addView(shotRow)
        renderShot()
        val columns = columnsFor(context.resources.configuration.screenWidthDp)
        for (cards in shownItems.chunked(columns)) list.addView(gridRow(cards, columns))
        empty.text = when {
            all.isNotEmpty() -> ""
            !MirzaClipStore.isHistoryOn(context) -> tr("سابقهٔ کلیپ‌بورد در تنظیمات خاموش است.", "Clipboard history is off in settings.")
            else -> tr("هر چه کپی کنید، این‌جا می‌آید.", "What you copy shows up here.")
        }
        empty.visibility = if (all.isEmpty() && shotRow.childCount == 0) View.VISIBLE else View.GONE
        renderBottom(all.any { !it.pinned && it.id != SYSTEM_ID })
    }

    /** The screenshot card, or the access offer at first use; nothing in private mode or a password field. */
    private fun renderShot() {
        shotRow.removeAllViews()
        val shots = shots ?: return
        MirzaShotCard.build(context, palette, shots, shots.pageRow()) { action, shot ->
            // «نه، ممنون»: remembered, and the page never asks again.
            if (action == ShotAction.NOT_NOW) { MirzaImageAccess.setDeclined(context, true); render() }
            onShot(action, shot)
        }?.let(shotRow::addView)
    }

    private fun renderFilters(all: List<ClipItem>) {
        filterRow.removeAllViews()
        // Spec ک۱: search when there is a text item to find (images are never searched).
        if (search != null && all.any { it.uri == null && it.kind != ClipKind.IMAGE }) {
            filterRow.addView(filterChip(tr("جست‌وجو", "Search"), null, false, DictR.drawable.sol_search) {
                view.visibility = View.GONE
                search.open { MirzaClipHistory.pinnedFirst(items()) }
            }.apply { tag = "search" })
        }
        val kinds = MirzaClipHistory.kindsPresent(all)
        if (kinds.size < 2) return
        filterRow.addView(filterChip(tr("همه", "All"), null, filter == null) { filter = null; render() })
        for (kind in kinds) filterRow.addView(filterChip(MirzaClipboard.nameOf(kind), kind, filter == kind) { filter = kind; render() })
    }

    private fun filterChip(label: String, kind: ClipKind?, selected: Boolean, iconRes: Int? = kind?.let { MirzaClipboard.iconFor(it) }, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(context.dp(10), 0, context.dp(10), 0)
        background = rounded(if (selected) palette.accent else palette.border, filled = selected)
        isClickable = true
        contentDescription = label
        setOnClickListener { onClick() }
        val color = if (selected) palette.background else palette.icon
        if (iconRes != null) addView(icon(iconRes, color, 14), LinearLayout.LayoutParams(context.dp(14), context.dp(14)).apply { marginEnd = context.dp(4) })
        addView(TextView(context).apply { text = label; textSize = 12f; setTextColor(color) })
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(30)).apply { marginEnd = context.dp(6) }
    }

    /** One line of the grid: its cards from the right, all as tall as the tallest; a short last line keeps the card width. */
    private fun gridRow(cards: List<ClipItem>, columns: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        tag = "row"
        for (i in 0 until columns) {
            val cell = cards.getOrNull(i)?.let(::card) ?: View(context)
            addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                if (i > 0) marginStart = context.dp(6)
            })
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.dp(6)
        }
    }

    private fun card(item: ClipItem): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // A pinned card has the accent border, so the pinned ones stand out at the top (owner, 26 Nov).
            background = rounded(if (item.pinned) palette.accent else palette.border, filled = false)
            setPaddingRelative(context.dp(10), context.dp(2), context.dp(4), context.dp(8))
            isClickable = true
            tag = item.id
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                paste(item.text, "page")
            }
            // Owner, 26 Nov: pin inside the card. A long press pins or unpins it; the pin icon does the same.
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                togglePin(item)
                true
            }
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        top.addView(
            icon(MirzaClipboard.iconFor(item.kind), palette.accent, 18).apply { contentDescription = MirzaClipboard.nameOf(item.kind) },
            LinearLayout.LayoutParams(context.dp(20), context.dp(20)),
        )
        top.addView(View(context), LinearLayout.LayoutParams(0, context.dp(36), 1f))
        if (item.id != SYSTEM_ID || clipboard.canPinSystemClip()) {
            top.addView(
                button(DictR.drawable.sol_mark, if (item.pinned) palette.accent else palette.icon, if (item.pinned) tr("برداشتن سنجاق", "Unpin") else tr("سنجاق", "Pin")) {
                    togglePin(item)
                }.apply { alpha = if (item.pinned) 1f else 0.55f; tag = "pin" },
                LinearLayout.LayoutParams(context.dp(36), context.dp(36)),
            )
        }
        if (item.id != SYSTEM_ID) {
            top.addView(
                button(DictR.drawable.sol_close, palette.icon, tr("پاک کردن", "Delete")) {
                    clipboard.forgetSystemClip(listOf(item.text))
                    clipboard.store.delete(item.id)
                    clipboard.report("delete")
                }.apply { alpha = 0.55f; tag = "delete" },
                LinearLayout.LayoutParams(context.dp(36), context.dp(36)),
            )
        }
        card.addView(top)
        card.addView(
            TextView(context).apply {
                text = item.text
                textSize = 14f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(palette.icon)
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR // digits only (a phone, a card) stay in order
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(context.dp(6), 0, 0, 0)
            },
        )
        // A password field: the item pastes as it is, without other shapes (D-5).
        val variants = if (clipboard.inPasswordField) emptyList() else MirzaClipVariants.of(item.text, item.kind, item.formatted)
        if (variants.isNotEmpty()) {
            val shapes = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            for (v in variants) shapes.addView(
                TextView(context).apply {
                    text = v.label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(palette.accent)
                    setPadding(context.dp(10), 0, context.dp(10), 0)
                    background = rounded(palette.border, filled = false)
                    contentDescription = tr("چسباندن ", "Paste ") + v.label
                    tag = "variant"
                    setOnClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        paste(v.text, "variant")
                    }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(28)).apply { marginEnd = context.dp(6) },
            )
            // A card is half the page: more shapes than fit are reached by sliding them sideways.
            card.addView(
                HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    setPadding(0, context.dp(6), 0, 0)
                    addView(shapes)
                },
            )
        }
        return card
    }

    private fun togglePin(item: ClipItem) {
        if (item.id == SYSTEM_ID) {
            // The system clip is not in the history yet: keep it, pinned, if it may be kept (checked again there).
            if (!clipboard.pinSystemClip()) return render()
        } else {
            clipboard.store.pin(item.id, !item.pinned)
        }
        clipboard.report(if (item.pinned) "unpin" else "pin")
    }

    private fun renderBottom(canClear: Boolean) {
        bottom.removeAllViews()
        bottom.addView(
            TextView(context).apply {
                text = "اب"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(palette.icon)
                contentDescription = tr("صفحه‌کلید", "Keyboard")
                setOnClickListener { onKeys() }
            },
            LinearLayout.LayoutParams(context.dp(48), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        if (confirming) {
            bottom.addView(textButton(tr("همه جز سنجاق‌شده‌ها پاک شود؟", "Delete all but pinned?"), palette.icon, null), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            bottom.addView(textButton(tr("نه", "No"), palette.icon) { confirming = false; render() }, LinearLayout.LayoutParams(context.dp(52), LinearLayout.LayoutParams.MATCH_PARENT))
            bottom.addView(textButton(tr("پاک کن", "Delete"), palette.accent) {
                confirming = false
                clipboard.forgetSystemClip(clipboard.store.visible().filter { !it.pinned }.map { it.text })
                clipboard.store.deleteUnpinned()
                clipboard.report("clear")
                render()
            }, LinearLayout.LayoutParams(context.dp(72), LinearLayout.LayoutParams.MATCH_PARENT))
            return
        }
        bottom.addView(View(context), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        if (canClear) {
            bottom.addView(
                textButton(tr("پاک کردن همه", "Delete all"), palette.icon) { confirming = true; render() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT),
            )
        }
    }

    private fun paste(text: String, source: String) {
        onPaste(text)
        clipboard.report("paste", source)
    }

    private fun textButton(label: String, color: Int, onClick: (() -> Unit)?) = TextView(context).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(color)
        setPadding(context.dp(12), 0, context.dp(12), 0)
        if (onClick != null) {
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    private fun button(res: Int, tint: Int, description: String, onClick: () -> Unit) = icon(res, tint, 20).apply {
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = description
        isClickable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
    }

    private fun icon(res: Int, tint: Int, sizeDp: Int) = ImageView(context).apply {
        setImageResource(res)
        setColorFilter(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        maxWidth = context.dp(sizeDp)
        maxHeight = context.dp(sizeDp)
        adjustViewBounds = true
    }

    private fun rounded(color: Int, filled: Boolean) = GradientDrawable().apply {
        cornerRadius = context.dp(12).toFloat()
        if (filled) setColor(color) else setStroke(context.dp(1), color)
    }

    companion object {
        /** The id of the system clip shown before the history has it. */
        const val SYSTEM_ID = -1L

        /** Cards side by side for a keyboard this wide: two on a phone held upright, up to four on a wide screen. */
        fun columnsFor(widthDp: Int): Int = (widthDp / 200).coerceIn(2, 4)
    }
}

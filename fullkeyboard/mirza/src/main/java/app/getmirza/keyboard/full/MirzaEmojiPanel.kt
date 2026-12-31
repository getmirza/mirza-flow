package app.getmirza.keyboard.full

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * The emoji list (owner, 24 Nov: "the emoji need work"): Unicode's groups in keyboard order, from assets/emoji.tsv
 * (written by mirza/tools/emoji.py), and the person's recent emoji, newest first.
 */
object MirzaEmoji {
    const val ASSET = "emoji.tsv"
    const val RECENT = "recent"
    const val IRANIAN = "iranian"
    const val MAX_RECENT = 40
    /** Preference key of the pinned list; the pinned emoji sit in one row at the bottom of the page, above the tabs. */
    const val PINNED = "pinned"
    const val MAX_PINNED = 24

    /** Tab glyph and Persian name of each group, in the tab bar's order. */
    val TABS = listOf(
        Triple(RECENT, "🕘", "اخیر"),
        // Owner, 14 Dec 2026: Iranian culture (Nowruz, food, religious, everyday), standard Unicode only.
        Triple(IRANIAN, "🌷", "ایرانی"),
        Triple("smileys", "😀", "چهره‌ها"),
        Triple("people", "👋", "آدم‌ها"),
        Triple("nature", "🐻", "حیوان و طبیعت"),
        Triple("food", "🍔", "خوراکی"),
        Triple("activities", "⚽", "سرگرمی"),
        Triple("travel", "🚗", "سفر و جا"),
        Triple("objects", "💡", "اشیا"),
        Triple("symbols", "❤️", "نشانه‌ها"),
        Triple("flags", "🏳️", "پرچم‌ها"),
    )

    /** The English name of each group, by its key. */
    val TAB_NAMES_EN = mapOf(
        RECENT to "Recent", IRANIAN to "Iranian", "smileys" to "Faces", "people" to "People", "nature" to "Animals and nature",
        "food" to "Food", "activities" to "Activities", "travel" to "Travel and places", "objects" to "Objects",
        "symbols" to "Symbols", "flags" to "Flags",
    )

    fun parse(text: String): Map<String, List<String>> =
        text.lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1).split(' ').filter { it.isNotEmpty() }
        }.toMap()

    /** [emoji] moves to the front of [recent]; the list keeps at most [MAX_RECENT]. */
    fun remember(recent: List<String>, emoji: String): List<String> =
        (listOf(emoji) + recent.filter { it != emoji }).take(MAX_RECENT)

    /** [recent] without [emoji] (owner, 13 Dec: a long press removes one); an emoji that is not there changes nothing. */
    fun forget(recent: List<String>, emoji: String): List<String> = recent.filter { it != emoji }

    fun loadRecent(prefs: SharedPreferences): List<String> =
        prefs.getString(RECENT, "").orEmpty().split(' ').filter { it.isNotEmpty() }

    /** Writes the recent list. [emoji] used: the front. */
    fun saveRecent(prefs: SharedPreferences, recent: List<String>) {
        prefs.edit().putString(RECENT, recent.joinToString(" ")).apply()
    }

    /** Takes [emoji] out of the stored recent list and returns the list now stored. */
    fun forgetRecent(prefs: SharedPreferences, emoji: String): List<String> {
        val before = loadRecent(prefs)
        val after = forget(before, emoji)
        if (after != before) saveRecent(prefs, after)
        return after
    }

    /**
     * A long press pins [emoji] (owner, 13 Dec 2026: ten to twenty favourites at hand) or unpins it. A new pin goes to
     * the end; the list keeps at most [MAX_PINNED], and a full list refuses a new one (the person unpins first).
     */
    fun togglePin(pinned: List<String>, emoji: String): List<String> = when {
        emoji in pinned -> pinned - emoji
        pinned.size >= MAX_PINNED -> pinned
        else -> pinned + emoji
    }

    @Volatile private var groups: Map<String, List<String>>? = null

    /** The groups without the emoji this phone cannot draw (an empty box instead of a picture). Slow: not on the UI thread. */
    fun groups(context: Context): Map<String, List<String>> {
        groups?.let { return it }
        val paint = Paint()
        val all = runCatching { context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }.getOrDefault(emptyMap())
        return all.mapValues { (_, list) -> list.filter { paint.hasGlyph(it) } }.also { groups = it }
    }
}

/**
 * Mirza's emoji page (owner, 24 Nov): replaces the keyboard engine's emoji popup (English tabs, big grey keys, its own
 * settings menu, taller than the keyboard). It sits in the keys' frame, so the keyboard keeps its height: emoji in an
 * eight-column grid, and a bottom row with the keyboard icon (back to the keys, [MirzaKeysButton]), the group tabs and delete.
 */
@SuppressLint("ViewConstructor")
class MirzaEmojiPanel(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onEmoji: (String) -> Unit,
    private val onDelete: () -> Unit,
    private val onKeys: () -> Unit,
    /** UI action names for the struggle trace (emoji_tab, emoji_scroll); names only, never what was picked. */
    private val onUi: (String) -> Unit = {},
    /** A tap on an image sticker in the «ایرانی» tab (owner, 16 Dec 2026); the keyboard sends it as a picture. */
    private val onSticker: (MirzaStickers.Pack, MirzaStickers.Item) -> Unit = { _, _ -> },
) {
    private val prefs = app.getmirza.qalam.DirectBoot.prefs(context, "mirza_emoji") // before the first unlock the app's own storage is closed
    private val main = Handler(Looper.getMainLooper())
    private var groups: Map<String, List<String>> = emptyMap()
    private var stickerGroups: List<Pair<String, List<Pair<MirzaStickers.Pack, MirzaStickers.Item>>>> = emptyList()
    private var rows: List<Row> = emptyList()
    /** The stickers' pictures at the size of a cell, by their bytes: a sixteenth of the app's memory, 4 to 16 MB. */
    private val pictures = object : android.util.LruCache<String, android.graphics.Bitmap>(
        (Runtime.getRuntime().maxMemory() / 16).coerceIn(4L shl 20, 16L shl 20).toInt(),
    ) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
    }
    private var shown: List<String> = emptyList()
    private var tab = ""
    private var pinnedSet: Set<String> = emptySet()
    private val tabViews = mutableListOf<TextView>()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val cell = (convertView as? TextView) ?: TextView(context).apply {
                gravity = Gravity.CENTER
                textSize = 27f
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(50))
            }
            cell.text = shown[position]
            // A pinned emoji has a box round it (owner, 13 Dec 2026).
            cell.background = if (shown[position] in pinnedSet) GradientDrawable().apply {
                setStroke(context.dp(2), palette.icon)
                cornerRadius = context.dp(10).toFloat()
                setColor(Color.TRANSPARENT)
            } else null
            return cell
        }
    }

    private val grid = GridView(context).apply {
        numColumns = COLUMNS
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        adapter = this@MirzaEmojiPanel.adapter
        isVerticalScrollBarEnabled = false
        setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: android.widget.AbsListView?, scrollState: Int) {
                if (scrollState == android.widget.AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) onUi("emoji_scroll")
            }
            override fun onScroll(view: android.widget.AbsListView?, first: Int, visible: Int, total: Int) {}
        })
        setOnItemClickListener { view, _, position, _ ->
            val emoji = shown.getOrNull(position) ?: return@setOnItemClickListener
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onEmoji(emoji)
            MirzaEmoji.saveRecent(prefs, MirzaEmoji.remember(recent(), emoji))
        }
        // Owner, 13 Dec: a long press pins an emoji (or unpins it); on a recent one that is not pinned it also offers to
        // drop it from the recent list.
        setOnItemLongClickListener { _, cell, position, _ ->
            val emoji = shown.getOrNull(position) ?: return@setOnItemLongClickListener false
            cell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showMenu(cell, emoji, offerRemove = tab == MirzaEmoji.RECENT)
            true
        }
    }

    /** One line of the «ایرانی» tab: emoji (eight a line), a group's heading, or stickers (four a line). */
    internal sealed class Row {
        data class Emoji(val emoji: List<String>) : Row()
        data class Heading(val label: String) : Row()
        data class Stickers(val items: List<Pair<MirzaStickers.Pack, MirzaStickers.Item>>) : Row()
    }

    private val rowsAdapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = when (rows[position]) { is Row.Emoji -> 0; is Row.Heading -> 1; is Row.Stickers -> 2 }
        override fun isEnabled(position: Int) = false // each cell takes its own taps
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View = when (val row = rows[position]) {
            is Row.Heading -> ((convertView as? TextView) ?: TextView(context).apply {
                textSize = 14f
                setTextColor(palette.icon)
                textDirection = View.TEXT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL or Gravity.END
                setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(4))
            }).apply { text = row.label }
            is Row.Emoji -> line(convertView, COLUMNS, context.dp(50)).also { line ->
                for (i in 0 until COLUMNS) emojiCell(line.getChildAt(i) as TextView, row.emoji.getOrNull(i))
            }
            is Row.Stickers -> line(convertView, STICKER_COLUMNS, context.dp(86)).also { line ->
                for (i in 0 until STICKER_COLUMNS) stickerCell(line.getChildAt(i) as ImageView, row.items.getOrNull(i))
            }
        }
    }

    private fun line(convertView: View?, cells: Int, height: Int): LinearLayout =
        (convertView as? LinearLayout)?.takeIf { it.childCount == cells } ?: LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
            repeat(cells) {
                val cell = if (cells == COLUMNS) TextView(context).apply { gravity = Gravity.CENTER; textSize = 27f }
                else ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
                }
                addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }

    private fun emojiCell(cell: TextView, emoji: String?) {
        cell.text = emoji.orEmpty()
        cell.setOnClickListener(emoji?.let { e -> View.OnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onEmoji(e)
            MirzaEmoji.saveRecent(prefs, MirzaEmoji.remember(recent(), e))
        } })
        cell.setOnLongClickListener(emoji?.let { e -> View.OnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showMenu(it, e, offerRemove = false)
            true
        } })
        if (emoji == null) { cell.isClickable = false; cell.isLongClickable = false }
    }

    private fun stickerCell(cell: ImageView, entry: Pair<MirzaStickers.Pack, MirzaStickers.Item>?) {
        val (pack, item) = entry ?: run {
            cell.setImageDrawable(null); cell.tag = null; cell.contentDescription = null
            cell.setOnClickListener(null); cell.setOnLongClickListener(null); cell.isClickable = false; cell.isLongClickable = false
            return
        }
        val key = "${pack.id}/${pack.version}/${item.id}"
        cell.tag = key
        cell.contentDescription = item.fa
        val ready = pictures.get(key)
        if (ready != null) cell.setImageBitmap(ready) else cell.setImageDrawable(null)
        // Read and made small off the UI thread; a cell that was given another sticker meanwhile does not take it.
        if (ready == null) {
            val side = (view.width / STICKER_COLUMNS).takeIf { it > 0 } ?: context.dp(86)
            DECODER.execute {
                val picture = MirzaStickers.bitmap(context, pack, item, side) ?: return@execute
                main.post {
                    pictures.put(key, picture)
                    if (cell.tag == key) cell.setImageBitmap(picture)
                }
            }
        }
        cell.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onUi("sticker_pick")
            onSticker(pack, item)
        }
        // Owner, 16 Dec 2026: a long press shows the sticker's Persian name.
        cell.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showLabel(it, item.fa)
            true
        }
    }

    private val stickerList = ListView(context).apply {
        adapter = rowsAdapter
        divider = null
        isVerticalScrollBarEnabled = false
        visibility = View.GONE
    }

    private fun togglePinned(emoji: String) {
        val now = MirzaEmoji.togglePin(pinned(), emoji)
        prefs.edit().putString(MirzaEmoji.PINNED, now.joinToString(" ")).apply()
        MirzaPinSync.peek()?.changed()
        select(tab)
    }

    /** Owner, 14 Dec 2026: the pinned emoji in one row at the bottom (it scrolls sideways when full); hidden when none. */
    internal val pinnedRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val pinnedScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(pinnedRow)
    }

    private fun fillPinnedRow() {
        pinnedRow.removeAllViews()
        val list = pinned()
        // Owner, 15 Dec 2026: the pinned emoji belong to the recent page only, not to every group.
        pinnedScroll.visibility = if (list.isEmpty() || tab != MirzaEmoji.RECENT) View.GONE else View.VISIBLE
        for (emoji in list) {
            pinnedRow.addView(TextView(context).apply {
                text = emoji
                textSize = 24f
                gravity = Gravity.CENTER
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onEmoji(emoji)
                    MirzaEmoji.saveRecent(prefs, MirzaEmoji.remember(recent(), emoji))
                }
                // A long press here opens the same menu as in the grid.
                setOnLongClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    showMenu(it, emoji, offerRemove = false)
                    true
                }
            }, LinearLayout.LayoutParams(context.dp(44), LinearLayout.LayoutParams.MATCH_PARENT))
        }
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        isClickable = true // touches never fall through to the keys underneath
        visibility = View.GONE
    }

    init {
        view.addView(stickerList, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        view.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        view.addView(pinnedScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(44)))
        view.addView(
            View(context).apply { setBackgroundColor(palette.border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1)),
        )
        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bottom.addView(
            MirzaKeysButton.make(context, palette) { onKeys() },
            LinearLayout.LayoutParams(context.dp(48), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        for ((key, glyph, fa) in MirzaEmoji.TABS) {
            val name = tr(fa, MirzaEmoji.TAB_NAMES_EN.getValue(key))
            val tabView = TextView(context).apply {
                text = glyph
                textSize = 18f
                gravity = Gravity.CENTER
                contentDescription = name
                tag = key
                setOnClickListener { onUi("emoji_tab"); select(key) }
            }
            tabViews += tabView
            bottom.addView(tabView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        bottom.addView(
            ImageView(context).apply {
                setImageResource(DictR.drawable.sol_backspace)
                setColorFilter(palette.icon)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = tr("پاک کردن", "Delete")
                setOnTouchListener(RepeatDelete())
            },
            LinearLayout.LayoutParams(context.dp(52), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        view.addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(46)))
    }

    /** Shows the page: the recent emoji when there are some, else the faces. The list is read off the UI thread once. */
    fun show(height: Int, bottomInset: Int) {
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(0, 0, 0, bottomInset)
        view.visibility = View.VISIBLE
        val start = if (recent().isNotEmpty()) MirzaEmoji.RECENT else "smileys"
        if (groups.isNotEmpty()) {
            select(start)
            return
        }
        Thread({
            val loaded = MirzaEmoji.groups(context)
            main.post {
                groups = loaded
                select(start)
            }
            // The stickers after the emoji, so the page never waits for them.
            val stickers = runCatching { MirzaStickers.grouped(MirzaStickers.packs(context)) }.getOrDefault(emptyList())
            main.post {
                stickerGroups = stickers
                if (tab == MirzaEmoji.IRANIAN) select(tab)
            }
        }, "mirza-emoji").start()
    }

    fun hide() {
        dismissRemoveAction()
        view.visibility = View.GONE
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    private fun recent(): List<String> = MirzaEmoji.loadRecent(prefs)

    /** The open long-press menu's pin item and its «remove from recent» item (null when not offered), or null. */
    internal var pinAction: TextView? = null
        private set
    internal var removeAction: TextView? = null
        private set
    private var menuPopup: PopupWindow? = null

    /**
     * The one long-press menu (owner, 14 Dec 2026: the long-press menus were not designed right; before, the recent tab
     * opened a menu and every other place pinned at once with no sign). Above the pressed emoji, kept on screen, right to
     * left, every item at least 48dp tall: «سنجاق کردن» or «برداشتن سنجاق», and in the recent tab «حذف از پرکاربردها».
     * A tap elsewhere closes it; it inserts nothing.
     */
    private fun showMenu(cell: View, emoji: String, offerRemove: Boolean) {
        dismissRemoveAction()
        fun item(label: String, onTap: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 16f
            setTextColor(palette.background)
            minHeight = context.dp(48)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(context.dp(18), 0, context.dp(18), 0)
            textDirection = View.TEXT_DIRECTION_RTL
            isClickable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
                dismissRemoveAction()
            }
        }
        val isPinned = emoji in pinned()
        val pin = item(if (isPinned) tr("برداشتن سنجاق", "Unpin") else tr("سنجاق کردن", "Pin")) { togglePinned(emoji) }
        val remove = if (offerRemove) item(tr("حذف از پرکاربردها", "Remove from frequently used")) {
            MirzaEmoji.forgetRecent(prefs, emoji)
            if (tab == MirzaEmoji.RECENT) {
                shown = recent()
                adapter.notifyDataSetChanged()
            }
        } else null
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply { setColor(palette.icon); cornerRadius = context.dp(12).toFloat() }
            elevation = context.dp(4).toFloat()
            addView(pin, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            if (remove != null) addView(remove, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        pinAction = pin
        removeAction = remove
        if (cell.windowToken == null) return
        menu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popup = PopupWindow(menu, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)) // outside taps close it
            setOnDismissListener { if (menuPopup === this) { menuPopup = null; pinAction = null; removeAction = null } }
        }
        val at = IntArray(2).also { cell.getLocationInWindow(it) }
        val x = (at[0] + cell.width / 2 - menu.measuredWidth / 2).coerceIn(0, (cell.rootView.width - menu.measuredWidth).coerceAtLeast(0))
        val y = (at[1] - menu.measuredHeight - context.dp(4)).coerceAtLeast(0)
        runCatching { popup.showAtLocation(cell, Gravity.TOP or Gravity.START, x, y) }.onSuccess { menuPopup = popup }
    }

    /** The sticker's name above it; a tap elsewhere closes it. */
    private fun showLabel(cell: View, label: String) {
        dismissRemoveAction()
        if (cell.windowToken == null) return
        val text = TextView(context).apply {
            text = label
            textSize = 15f
            setTextColor(palette.background)
            textDirection = View.TEXT_DIRECTION_RTL
            setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
            background = GradientDrawable().apply { setColor(palette.icon); cornerRadius = context.dp(12).toFloat() }
        }
        text.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popup = PopupWindow(text, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setOnDismissListener { if (menuPopup === this) menuPopup = null }
        }
        val at = IntArray(2).also { cell.getLocationInWindow(it) }
        val x = (at[0] + cell.width / 2 - text.measuredWidth / 2).coerceIn(0, (cell.rootView.width - text.measuredWidth).coerceAtLeast(0))
        val y = (at[1] - text.measuredHeight - context.dp(4)).coerceAtLeast(0)
        runCatching { popup.showAtLocation(cell, Gravity.TOP or Gravity.START, x, y) }.onSuccess { menuPopup = popup }
    }

    internal fun dismissRemoveAction() {
        val popup = menuPopup
        menuPopup = null
        pinAction = null
        removeAction = null
        runCatching { if (popup?.isShowing == true) popup.dismiss() }
    }

    private fun pinned(): List<String> =
        prefs.getString(MirzaEmoji.PINNED, "").orEmpty().split(' ').filter { it.isNotEmpty() }


    private fun select(key: String) {
        dismissRemoveAction()
        tab = key
        pinnedSet = if (key == MirzaEmoji.RECENT) pinned().toSet() else emptySet()
        shown = if (key == MirzaEmoji.RECENT) recent() else groups[key].orEmpty()
        fillPinnedRow()
        // The «ایرانی» tab: its emoji first, then the image stickers by group (owner, 16 Dec 2026).
        val iranian = key == MirzaEmoji.IRANIAN && stickerGroups.isNotEmpty()
        grid.visibility = if (iranian) View.GONE else View.VISIBLE
        stickerList.visibility = if (iranian) View.VISIBLE else View.GONE
        rows = if (iranian) iranianRows(shown, stickerGroups) else emptyList()
        rowsAdapter.notifyDataSetChanged()
        if (iranian) stickerList.setSelection(0)
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        for (t in tabViews) t.alpha = if (t.tag == key) 1f else 0.45f
    }

    /** Delete repeats while held, like the keyboard's delete key. */
    private inner class RepeatDelete : View.OnTouchListener {
        private val repeat = object : Runnable {
            override fun run() {
                onDelete()
                main.postDelayed(this, 60)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onDelete()
                    main.postDelayed(repeat, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> main.removeCallbacks(repeat)
            }
            return true
        }
    }

    companion object {
        const val COLUMNS = 8
        const val STICKER_COLUMNS = 4
        private val DECODER = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "mirza-stickers").apply { isDaemon = true } }

        internal fun iranianRows(emoji: List<String>, stickers: List<Pair<String, List<Pair<MirzaStickers.Pack, MirzaStickers.Item>>>>): List<Row> =
            emoji.chunked(COLUMNS).map { Row.Emoji(it) } +
                stickers.flatMap { (label, items) -> listOf(Row.Heading(label)) + items.chunked(STICKER_COLUMNS).map { Row.Stickers(it) } }
    }
}

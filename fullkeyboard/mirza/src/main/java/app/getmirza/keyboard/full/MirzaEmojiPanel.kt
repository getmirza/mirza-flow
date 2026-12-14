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
import android.widget.ImageView
import android.widget.LinearLayout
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
    const val MAX_RECENT = 40
    /** Preference key of the pinned list; the pinned emoji are listed under the recent ones in the «اخیر» tab. */
    const val PINNED = "pinned"
    const val MAX_PINNED = 24

    /** Tab glyph and Persian name of each group, in the tab bar's order. */
    val TABS = listOf(
        Triple(RECENT, "🕘", "اخیر"),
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
 * eight-column grid, and a bottom row with «اب» (back to the keys), the group tabs and delete.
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
) {
    private val prefs = context.getSharedPreferences("mirza_emoji", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var groups: Map<String, List<String>> = emptyMap()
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
            val isPinned = emoji in pinned()
            if (tab == MirzaEmoji.RECENT && !isPinned) {
                askRemove(cell, emoji)
            } else {
                togglePinned(emoji)
            }
            true
        }
    }

    private fun togglePinned(emoji: String) {
        val now = MirzaEmoji.togglePin(pinned(), emoji)
        prefs.edit().putString(MirzaEmoji.PINNED, now.joinToString(" ")).apply()
        select(tab)
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        isClickable = true // touches never fall through to the keys underneath
        visibility = View.GONE
    }

    init {
        view.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        view.addView(
            View(context).apply { setBackgroundColor(palette.border) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1)),
        )
        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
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
        for ((key, glyph, name) in MirzaEmoji.TABS) {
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
        val start = if (recent().isNotEmpty() || pinned().isNotEmpty()) MirzaEmoji.RECENT else "smileys"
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
        }, "mirza-emoji").start()
    }

    fun hide() {
        dismissRemoveAction()
        view.visibility = View.GONE
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    private fun recent(): List<String> = MirzaEmoji.loadRecent(prefs)

    /** The small popup of a long press on a recent emoji (its one action), or null. */
    internal var removeAction: TextView? = null
        private set
    private var removePopup: PopupWindow? = null

    /** The two actions of a long press on a recent emoji, above [cell]: pin it, or drop it; a touch elsewhere closes them. */
    private fun askRemove(cell: View, emoji: String) {
        dismissRemoveAction()
        fun item(label: String, onTap: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 14f
            setTextColor(palette.background)
            setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
            textDirection = View.TEXT_DIRECTION_RTL
            isClickable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
                dismissRemoveAction()
            }
        }
        val remove = item(tr("حذف از پرکاربردها", "Remove from frequently used")) {
            MirzaEmoji.forgetRecent(prefs, emoji)
            if (tab == MirzaEmoji.RECENT) {
                shown = recent() + pinned()
                adapter.notifyDataSetChanged()
            }
        }
        val pin = item(tr("سنجاق کردن", "Pin")) { togglePinned(emoji) }
        val action = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(palette.icon); cornerRadius = context.dp(12).toFloat() }
            elevation = context.dp(4).toFloat()
            addView(pin)
            addView(remove)
        }
        removeAction = remove
        if (cell.windowToken == null) return
        action.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popup = PopupWindow(action, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            setOnDismissListener { if (removePopup === this) { removePopup = null; removeAction = null } }
        }
        val at = IntArray(2).also { cell.getLocationInWindow(it) }
        val x = (at[0] + cell.width / 2 - action.measuredWidth / 2).coerceIn(0, (cell.rootView.width - action.measuredWidth).coerceAtLeast(0))
        val y = (at[1] - action.measuredHeight - context.dp(4)).coerceAtLeast(0)
        runCatching { popup.showAtLocation(cell, Gravity.TOP or Gravity.START, x, y) }.onSuccess { removePopup = popup }
    }

    internal fun dismissRemoveAction() {
        val popup = removePopup
        removePopup = null
        removeAction = null
        runCatching { if (popup?.isShowing == true) popup.dismiss() }
    }

    private fun pinned(): List<String> =
        prefs.getString(MirzaEmoji.PINNED, "").orEmpty().split(' ').filter { it.isNotEmpty() }


    private fun select(key: String) {
        dismissRemoveAction()
        tab = key
        pinnedSet = pinned().toSet()
        // The recent tab: the recent emoji, then the pinned list under them.
        shown = if (key == MirzaEmoji.RECENT) recent() + pinned() else groups[key].orEmpty()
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
    }
}

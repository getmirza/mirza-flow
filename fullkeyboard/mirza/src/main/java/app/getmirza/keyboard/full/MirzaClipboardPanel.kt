package app.getmirza.keyboard.full

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import app.getmirza.dictation.R as DictR
import app.getmirza.keyboard.R as KbR
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.ProgressRing
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * Mirza's clipboard page (spec ک۱, ک۲, ک۴, ک۵, ن۵): it sits in the keys' frame like the emoji page, so the keyboard keeps
 * its height, and the tiles scroll. Owner, 27 Nov ("compare" with Samsung's page): one thin header (the keyboard icon
 * back to the keys, «کلیپ‌بورد», search, delete all) and under it only tiles, three side by side on a phone
 * ([columnsFor]), read from the right: recent unpinned items first (newest first, the newest screenshot among
 * them by time), then pinned items in their own separate row(s) at the end of the list (owner, 5 Dec);
 * every tile one size (owner, 28 Nov). A tap on a tile pastes it; a text's other shapes (digits,
 * a card number with or without spaces) are buttons on its tile. A screenshot: a tap sends it, its pencil crops it,
 * its bookmark keeps it. A long press selects it: the header then pins or deletes the selected tiles, and one selected tile
 * shows its other shapes (smart paste). The kind filter opens from the title. «پاک کردن همه» asks first; pinned stay.
 */
@SuppressLint("ViewConstructor")
class MirzaClipboardPanel(
    private val context: Context,
    private val palette: TopBarPalette,
    private val clipboard: MirzaClipboard,
    private val onPaste: (String) -> Unit,
    private val onKeys: () -> Unit,
    /** Screenshots (spec ک۵, B4): the newest one, or the first-use access offer, as the first tile; null: none. */
    private val shots: MirzaShots? = null,
    private val onShot: (ShotAction, Shot?) -> Unit = { _, _ -> },
    private val search: MirzaClipSearchBar? = null,
    /** A tap on a copied file's tile: the keyboard sends it. */
    private val onFile: (ClipItem) -> Unit = {},
    /** «خاموش کن» on the private mode line. */
    private val onPrivateOff: () -> Unit = {},
) {
    /** The items on the page now (the system clip first when it is not in the history yet), for tests too. */
    var shownItems: List<ClipItem> = emptyList()
        private set
    private var filter: ClipKind? = null
    private var filtersOpen = false
    private var confirming = false
    /** The selected tiles' ids; the page is in select mode while it is not empty. */
    private val selected = LinkedHashSet<Long>()
    /** The screenshot whose long-press choices («بریدن», «فرستادن») are in the header. */
    private var shotMenu: Shot? = null
    private val refresh: () -> Unit = {
        if (isShowing) render() else search?.refreshItems()
    }

    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        tag = "header"
        setPadding(context.dp(4), 0, context.dp(4), 0)
    }
    /** Not there by default: the kind filters (from the title), or the other shapes of the one selected tile. */
    private val extraRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(context.dp(8), 0, context.dp(8), 0)
    }
    private val extra = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        tag = "extra"
        visibility = View.GONE
        addView(extraRow)
    }
    /** Why a copy does not come here now ([MirzaClipboard.notKept]); gone while copies are kept. */
    private val notKept = FrameLayout(context).apply { visibility = View.GONE; setPadding(context.dp(10), 0, 0, 0) }
    private var notKeptShown: Boolean? = null
    /** A fresh code or secret on the page ([MirzaClipboard.heldClip]): its card ticks away by itself. */
    private var heldCode: Boolean? = null
    private val heldEnds = Runnable { if (isShowing) render() }
    private var heldRing: ProgressRing? = null
    private var heldUntil = 0L
    private val heldTick: Runnable = object : Runnable {
        override fun run() {
            val ring = heldRing?.takeIf { isShowing } ?: return
            ring.percent = percentLeft()
            list.postDelayed(this, HELD_TICK_MS)
        }
    }
    private fun percentLeft() = ((heldUntil - SystemClock.uptimeMillis()) * 100 / MirzaClipChip.FRESH_MS).toInt()
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(8))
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

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        isClickable = true // touches never fall through to the keys underneath
        visibility = View.GONE
    }

    init {
        view.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(HEADER_DP)))
        view.addView(notKept, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(44)))
        view.addView(extra, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(36)))
        view.addView(
            FrameLayout(context).apply {
                addView(scroll)
                addView(empty, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    fun show(height: Int, bottomInset: Int) {
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(0, 0, 0, bottomInset)
        view.visibility = View.VISIBLE
        filter = null
        filtersOpen = false
        confirming = false
        selected.clear()
        shotMenu = null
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
        list.removeCallbacks(heldEnds)
        list.removeCallbacks(heldTick)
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
        // Kept screenshots show only where screenshots may show (not in private mode or a password field).
        val pictures = shots != null && !shots.isBlocked
        val all = items().filter { it.uri == null || pictures }
        if (filter != null && all.none { it.kind == filter }) filter = null
        shownItems = MirzaClipHistory.pinnedLast(MirzaClipHistory.filter(all, filter))
        selected.retainAll(shownItems.map { it.id }.toSet())
        // The screenshot tile, or the access offer at first use; nothing in private mode or a password field, and not
        // among the items of one kind. A screenshot already kept (its bookmark) shows once, as the kept item.
        val shotRow = (shots?.takeIf { filter == null }?.pageRow() ?: MirzaShots.PageRow.None).let { row ->
            if (row is MirzaShots.PageRow.Newest && all.any { it.uri == row.shot.uri }) MirzaShots.PageRow.None else row
        }
        if ((shotRow as? MirzaShots.PageRow.Newest)?.shot != shotMenu) shotMenu = null
        val shotTile = shots?.let { shots ->
            MirzaShotCard.build(context, palette, shots, shotRow, onMenu = { confirming = false; selected.clear(); shotMenu = it; render() }) { action, shot ->
                // «نه، ممنون»: remembered, and the page never asks again.
                if (action == ShotAction.NOT_NOW) { MirzaImageAccess.setDeclined(context, true); render() }
                // In select mode a tap selects; the screenshot is no history item, so it is not sent by mistake.
                if (selected.isNotEmpty() && action != ShotAction.ALLOW && action != ShotAction.NOT_NOW) return@build
                if (action == ShotAction.PIN && shot != null) return@build keepShot(shot)
                onShot(action, shot)
            }
        }
        renderHeader(all)
        renderNotKept()
        val heldTile = heldTile()
        renderExtra(all)
        list.removeAllViews()
        val columns = columnsFor(context.resources.configuration.screenWidthDp)
        // Equal tiles (owner, 5 Dec): recent unpinned items + newest screenshot first, then pinned items on their own
        // separate row(s) at the end of the list.
        val (pinnedItems, unpinnedItems) = shownItems.partition { it.pinned }
        val unpinnedTiles = unpinnedItems.map(::tile).toMutableList()
        if (shotTile != null) {
            val taken = (shotRow as? MirzaShots.PageRow.Newest)?.shot?.takenAt
            val at = if (taken == null) 0 else unpinnedItems.indexOfFirst { it.copiedAt < taken }.let { if (it < 0) unpinnedItems.size else it }
            unpinnedTiles.add(at, shotTile)
        }
        // First, and unlike the others: it is new and will not stay (owner, 30 Dec 2026: a plain line was not seen).
        heldTile?.let { unpinnedTiles.add(0, it) }
        for (row in unpinnedTiles.chunked(columns)) list.addView(gridRow(row, columns))
        if (pinnedItems.isNotEmpty()) {
            if (unpinnedTiles.isNotEmpty()) list.addView(pinnedSectionHeader())
            for (row in pinnedItems.map(::tile).chunked(columns)) list.addView(gridRow(row, columns))
        }
        empty.text = when {
            all.isNotEmpty() -> ""
            // A direct way on, not "in settings" (alpha62): a tap turns the history on here; never in private mode or a
            // private field (review of alpha62).
            !MirzaClipStore.isHistoryOn(context) && clipboard.isPrivateNow() -> tr("سابقه‌ی کلیپ‌بورد خاموش است.", "Clipboard history is off.")
            !MirzaClipStore.isHistoryOn(context) -> HISTORY_OFF_TAP
            notKeptShown != null || heldCode != null -> "" // the line above says it
            else -> tr("هر چه کپی کنید، این‌جا می‌آید.", "What you copy shows up here.")
        }
        val off = all.isEmpty() && !MirzaClipStore.isHistoryOn(context) && !clipboard.isPrivateNow()
        empty.isClickable = off
        empty.setOnClickListener(if (off) View.OnClickListener {
            MirzaClipStore.setHistoryOn(context, true)
            app.getmirza.qalam.Monitoring.event("keyboard_clipboard_history_on_from_page")
            render()
        } else null)
        empty.visibility = if (all.isEmpty() && shotTile == null && heldTile == null) View.VISIBLE else View.GONE
    }

    private fun renderNotKept() {
        val why = clipboard.notKept()?.takeIf { RemoteFlags.on(RemoteFlags.PRIVATE_NOTICE) }
        if (why == notKeptShown) return
        notKeptShown = why
        notKept.removeAllViews()
        notKept.visibility = if (why == null) View.GONE else View.VISIBLE
        if (why == null) return
        val text = if (why) MirzaPrivateBar.TEXT else MirzaPrivateBar.FIELD_TEXT
        notKept.addView(MirzaPrivateBar.row(context, palette, text, MirzaPrivateBar.PAGE_TAG, onOff = if (why) onPrivateOff else null))
    }

    /** The fresh code's card: the size of the others, with an accent frame and «تازه»; its text is not on it. */
    private fun heldTile(): View? {
        list.removeCallbacks(heldEnds)
        list.removeCallbacks(heldTick)
        heldRing = null
        val clip = clipboard.heldClip()
        heldCode = clip?.code
        if (clip == null) return null
        list.postDelayed(heldEnds, clip.remainingMs)
        // How long the card stays, as a circle that empties (owner, 31 Dec 2026).
        heldUntil = SystemClock.uptimeMillis() + clip.remainingMs
        val ring = ProgressRing(context).apply {
            colors(palette.accent, palette.accent and 0x00FFFFFF or 0x40000000)
            percent = percentLeft()
        }
        heldRing = ring
        list.postDelayed(heldTick, HELD_TICK_MS)
        val paste = { clipboard.takeHeld()?.let(onPaste); if (isShowing) render() }
        fun line(value: String, size: Float, color: Int) = TextView(context).apply {
            text = value
            textSize = size
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(color)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            tag = HELD_TAG
            minimumHeight = context.dp(TILE_DP)
            setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(8))
            background = GradientDrawable().apply {
                cornerRadius = context.dp(12).toFloat()
                setColor(palette.accent and 0x00FFFFFF or 0x26000000)
                setStroke(context.dp(2), palette.accent)
            }
            isClickable = true
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); paste() }
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                addView(ring, LinearLayout.LayoutParams(context.dp(16), context.dp(16)).apply { marginEnd = context.dp(6) })
                addView(line(if (clip.code) HELD_CODE else HELD_SECRET, 14f, palette.accent).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD })
            })
            addView(line("••••••", 20f, palette.icon))
            addView(line(PASTE, 13f, palette.background).apply {
                setPadding(context.dp(16), context.dp(5), context.dp(16), context.dp(5))
                background = rounded(palette.accent, true)
                isClickable = true
                setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); paste() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    /** Private mode went on or off while the page is open. */
    fun onPrivateMode() { if (isShowing) render() }

    /** The one thin row at the top: the page's buttons, or the choices of what is selected, or the delete-all question. */
    private fun renderHeader(all: List<ClipItem>) {
        header.removeAllViews()
        val side = context.dp(40)
        fun add(v: View, width: Int = side) = header.addView(v, LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.MATCH_PARENT))
        fun label(text: String, tag: String) = header.addView(
            textButton(text, palette.icon, null).apply { this.tag = tag; textSize = 15f; gravity = Gravity.CENTER_VERTICAL or Gravity.START },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )
        val shot = shotMenu
        val picked = shownItems.filter { it.id in selected }
        when {
            confirming -> {
                label(tr("همه جز سنجاق‌شده‌ها پاک شود؟", "Delete all but pinned?"), "question")
                add(textButton(tr("نه", "No"), palette.icon) { confirming = false; render() }, context.dp(52))
                add(textButton(tr("پاک کن", "Delete"), palette.accent) {
                    confirming = false
                    clipboard.forgetSystemClip(clipboard.store.visible().filter { !it.pinned }.map { it.text })
                    clipboard.store.deleteUnpinned()
                    clipboard.report("clear")
                    render()
                }, context.dp(72))
            }
            shot != null -> {
                add(button(DictR.drawable.sol_close, tr("بستن", "Close"), "menu-close") { shotMenu = null; render() })
                label(tr("عکس صفحه", "Screenshot"), "title")
                add(textButton(tr("بریدن", "Crop"), palette.accent) { shotMenu = null; render(); onShot(ShotAction.CROP, shot) }.apply { tag = "crop" }, LinearLayout.LayoutParams.WRAP_CONTENT)
                add(textButton(tr("فرستادن", "Send"), palette.accent) { shotMenu = null; render(); onShot(ShotAction.SEND, shot) }.apply { tag = "send" }, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            picked.isNotEmpty() -> {
                add(button(DictR.drawable.sol_close, tr("بستن انتخاب", "Close selection"), "select-close") { selected.clear(); render() })
                label(tr(Digits.toPersian("${picked.size}") + " مورد", "${picked.size} selected"), "select-count")
                val saved = picked.filter { it.id != SYSTEM_ID }
                // Always offered: a refused pin says why (alpha74, owner 4 Dec: nothing happened and nothing was said).
                val unpin = picked.all { it.pinned }
                // Unpin is a word, pin the icon: the two are told apart at a glance (alpha74).
                if (unpin) add(textButton(tr("برداشتن سنجاق", "Unpin"), palette.accent) { pin(picked, false) }.apply {
                    tag = "select-pin"
                    contentDescription = tr("برداشتن سنجاق", "Unpin")
                }, LinearLayout.LayoutParams.WRAP_CONTENT)
                else add(button(KbR.drawable.mirza_pushpin, tr("سنجاق", "Pin"), "select-pin") { pin(picked, true) })
                if (saved.isNotEmpty()) {
                    add(button(DictR.drawable.sol_trash, tr("پاک کردن", "Delete"), "select-delete") {
                        clipboard.forgetSystemClip(saved.map { it.text })
                        saved.forEach { clipboard.store.delete(it.id) }
                        clipboard.report("delete")
                        selected.clear()
                        render()
                    })
                }
            }
            else -> {
                add(button(DictR.drawable.sol_keyboard, tr("صفحه‌کلید", "Keyboard"), "keys") { onKeys() })
                header.addView(title(all), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                // Spec ک۱: search when there is a text item to find (images are never searched).
                if (search != null && all.any { it.uri == null && it.kind != ClipKind.IMAGE }) {
                    add(button(DictR.drawable.sol_search, tr("جست‌وجو", "Search"), "search") {
                        view.visibility = View.GONE
                        search.open { MirzaClipHistory.pinnedLast(items()) }
                    })
                }
                if (all.any { !it.pinned && it.id != SYSTEM_ID }) {
                    add(button(DictR.drawable.sol_trash, tr("پاک کردن همه", "Delete all"), "clear") { confirming = true; render() })
                }
            }
        }
    }

    /** «کلیپ‌بورد», or the kind shown now. With two kinds or more on the page, a tap opens and closes the kind filters. */
    private fun title(all: List<ClipItem>) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        tag = "title"
        setPadding(context.dp(4), 0, context.dp(4), 0)
        val name = filter?.let { MirzaClipboard.nameOf(it) } ?: tr("کلیپ‌بورد", "Clipboard")
        addView(TextView(context).apply { text = name; textSize = 15f; maxLines = 1; setTextColor(if (filter != null) palette.accent else palette.icon) })
        if (MirzaClipHistory.kindsPresent(all).size < 2) return@apply
        addView(
            icon(if (filtersOpen) DictR.drawable.sol_chevron_up else DictR.drawable.sol_chevron_down, palette.icon, 16),
            LinearLayout.LayoutParams(context.dp(16), context.dp(16)).apply { marginStart = context.dp(4) },
        )
        contentDescription = tr("صافی نوع‌ها، ", "Filter by kind, ") + (filter?.let { MirzaClipboard.nameOf(it) } ?: tr("همه", "All"))
        isClickable = true
        setOnClickListener { filtersOpen = !filtersOpen; render() }
    }

    private fun renderExtra(all: List<ClipItem>) {
        extraRow.removeAllViews()
        val one = selected.singleOrNull()?.let { id -> shownItems.firstOrNull { it.id == id } }
        val kinds = MirzaClipHistory.kindsPresent(all)
        when {
            // A password field: the item pastes as it is, without other shapes (D-5).
            one != null -> if (!clipboard.inPasswordField) for (v in MirzaClipVariants.of(one.text, one.kind, one.formatted)) extraRow.addView(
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
                        selected.clear()
                        render()
                        paste(v.text, "variant")
                    }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(28)).apply { marginEnd = context.dp(6) },
            )
            selected.isEmpty() && filtersOpen && kinds.size >= 2 -> {
                extraRow.addView(filterChip(tr("همه", "All"), null, filter == null) { filter = null; render() })
                for (kind in kinds) extraRow.addView(filterChip(MirzaClipboard.nameOf(kind), kind, filter == kind) { filter = kind; render() })
            }
        }
        extra.visibility = if (extraRow.childCount > 0) View.VISIBLE else View.GONE
    }

    private fun filterChip(label: String, kind: ClipKind?, selected: Boolean, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(context.dp(10), 0, context.dp(10), 0)
        background = rounded(if (selected) palette.accent else palette.border, filled = selected)
        isClickable = true
        contentDescription = label
        setOnClickListener { onClick() }
        val color = if (selected) palette.background else palette.icon
        if (kind != null) addView(icon(MirzaClipboard.iconFor(kind), color, 14), LinearLayout.LayoutParams(context.dp(14), context.dp(14)).apply { marginEnd = context.dp(4) })
        addView(TextView(context).apply { text = label; textSize = 12f; setTextColor(color) })
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(28)).apply { marginEnd = context.dp(6) }
    }

    /** One line of the grid: its tiles from the right, all [TILE_DP] tall; a short last line keeps the tile width. */
    private fun gridRow(tiles: List<View>, columns: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        tag = "row"
        for (i in 0 until columns) {
            addView(tiles.getOrNull(i) ?: View(context), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                if (i > 0) marginStart = context.dp(6)
            })
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(TILE_DP)).apply {
            bottomMargin = context.dp(6)
        }
    }

    /** A screenshot in the history: its picture, with the pencil and the bookmark (pins it, or lets the pin go). */
    private fun pictureTile(item: ClipItem, shots: MirzaShots): View {
        val shot = Shot(item.id, item.uri.orEmpty(), item.copiedAt)
        val picked = item.id in selected
        // In select mode a tap only selects: the tile's own buttons are not shown (alpha74, owner 4 Dec).
        return MirzaShotCard.picture(context, palette, shots, shot, pinned = item.pinned, buttons = selected.isEmpty(), onLong = { select(item, true) }) { action ->
            when {
                selected.isNotEmpty() -> select(item, !picked)
                action == ShotAction.PIN && !item.pinned -> keepShot(shot)
                action == ShotAction.PIN -> {
                    clipboard.store.pin(item.id, false) // it stays, and expires like the others
                    clipboard.report("unpin")
                }
                else -> onShot(action, shot)
            }
        }.apply {
            tag = item.id
            isSelected = picked
            if (picked) (background as? GradientDrawable)?.setStroke(context.dp(2), palette.accent)
        }
    }

    /** The bookmark of the newest screenshot: the page keeps it, pinned, among the pinned items. */
    private fun keepShot(shot: Shot) {
        // Refused (review TOPROW 1, F2): say why, and count no pin.
        val refusal = when {
            !MirzaClipStore.isHistoryOn(context) -> tr("سابقه‌ی کلیپ‌بورد خاموش است.", "Clipboard history is off.")
            !MirzaClipHistory.canPin(clipboard.store.visible()) -> tr("جای سنجاق تازه نیست؛ یکی را بردارید.", "No room for another pin; unpin one first.")
            else -> null
        }
        if (refusal != null) return app.getmirza.qalam.Snack.show(context, refusal)
        clipboard.store.addImage(shot.uri, tr("عکس صفحه", "Screenshot"), shot.takenAt)
        clipboard.report("pin")
    }

    /**
     * A copied file (owner, 19 Dec 2026): the file icon, its name (cut in the middle, so its ending shows) and its
     * size. A tap sends it; a long press selects it, as any tile.
     */
    private fun fileTile(item: ClipItem): View {
        val picked = item.id in selected
        val size = android.text.format.Formatter.formatShortFileSize(context, item.size)
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply {
                cornerRadius = context.dp(12).toFloat()
                setColor(palette.pill and 0x00FFFFFF or 0x55000000)
                setStroke(context.dp(if (picked) 2 else 1), if (picked || item.pinned) palette.accent else palette.border)
            }
            setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
            minimumHeight = context.dp(TILE_DP)
            isClickable = true
            isSelected = picked
            tag = item.id
            contentDescription = listOfNotNull(
                tr("فرستادن فایل", "Send file") + " " + item.text,
                size,
                tr("سنجاق‌شده", "pinned").takeIf { item.pinned },
                tr("انتخاب‌شده", "selected").takeIf { picked },
            ).joinToString(tr("، ", ", "))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (selected.isNotEmpty()) select(item, !picked) else onFile(item)
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                select(item, true)
                true
            }
        }
        if (!picked) ViewCompat.addAccessibilityAction(tile, tr("انتخاب", "Select")) { _, _ -> select(item, true); true }
        tile.addView(icon(DictR.drawable.sol_files, palette.accent, 22).apply { tag = "file-icon" }, LinearLayout.LayoutParams(context.dp(22), context.dp(22)))
        tile.addView(
            TextView(context).apply {
                text = item.text
                textSize = 14f
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.MIDDLE
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(palette.icon)
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                tag = "file-name"
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        val marks = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        marks.addView(
            TextView(context).apply {
                text = size
                textSize = 11f
                maxLines = 1
                setTextColor(palette.icon)
                tag = "file-size"
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        marks.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        if (item.pinned) marks.addView(icon(KbR.drawable.mirza_pushpin, palette.accent, 14).apply { tag = "pin" }, LinearLayout.LayoutParams(context.dp(14), context.dp(14)))
        tile.addView(marks, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(18)))
        return tile
    }

    private fun tile(item: ClipItem): View {
        if (item.kind == ClipKind.FILE) return fileTile(item)
        if (item.uri != null && shots != null) return pictureTile(item, shots)
        val picked = item.id in selected
        // The other shapes of this text, on the tile itself (owner, 28 Nov): one tap, no selecting first. Not in a
        // password field, where the item pastes as it is (D-5).
        val shapes = if (clipboard.inPasswordField) emptyList() else MirzaClipVariants.of(item.text, item.kind, item.formatted).take(TILE_SHAPES)
        val marked = item.pinned || item.kind != ClipKind.TEXT
        val kindName = MirzaClipboard.nameOf(item.kind)
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            // A selected tile has a thick accent border; a pinned one a thin accent border (owner, 26 Nov).
            background = GradientDrawable().apply {
                cornerRadius = context.dp(12).toFloat()
                setColor(palette.pill and 0x00FFFFFF or 0x55000000)
                setStroke(context.dp(if (picked) 2 else 1), if (picked || item.pinned) palette.accent else palette.border)
            }
            setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
            minimumHeight = context.dp(TILE_DP)
            isClickable = true
            isSelected = picked
            tag = item.id
            contentDescription = listOfNotNull(
                (if (item.kind == ClipKind.TEXT) "" else "$kindName: ") + item.text.trim().take(120),
                tr("سنجاق‌شده", "pinned").takeIf { item.pinned },
                tr("انتخاب‌شده", "selected").takeIf { picked },
            ).joinToString(tr("، ", ", "))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (selected.isNotEmpty()) select(item, !picked) else paste(item.text, "page")
            }
            // Owner, 27 Nov (as Samsung's page): a long press selects the tile; pin and delete are then in the header.
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                select(item, true)
                true
            }
        }
        // The screen reader's own way into select mode, without a long press.
        if (!picked) ViewCompat.addAccessibilityAction(tile, tr("انتخاب", "Select")) { _, _ -> select(item, true); true }
        tile.addView(
            TextView(context).apply {
                text = item.text
                textSize = 14f
                maxLines = when {
                    shapes.isNotEmpty() -> MAX_LINES - 2
                    marked -> MAX_LINES - 1
                    else -> MAX_LINES
                }
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(palette.icon)
                // Decided here from the text itself (alpha74: a pasted Latin link was drawn right to left), digits only
                // (a phone, a card) included: left to right unless its first strong letter is right to left.
                textDirection = if (android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(item.text, 0, item.text.length)) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        if (marked) {
            // The last line of the tile: the kind's icon (not for plain text) and a small pin mark.
            val marks = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            if (item.kind != ClipKind.TEXT) marks.addView(
                icon(MirzaClipboard.iconFor(item.kind), palette.accent, 14).apply { contentDescription = kindName },
                LinearLayout.LayoutParams(context.dp(14), context.dp(14)),
            )
            marks.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            if (item.pinned) marks.addView(
                icon(KbR.drawable.mirza_pushpin, palette.accent, 14).apply { tag = "pin" },
                LinearLayout.LayoutParams(context.dp(14), context.dp(14)),
            )
            tile.addView(marks, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(18)))
        }
        if (shapes.isNotEmpty()) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            shapes.forEachIndexed { i, v ->
                row.addView(
                    TextView(context).apply {
                        text = shapeLabel(v)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(palette.accent)
                        background = rounded(palette.border, filled = false)
                        contentDescription = tr("چسباندن ", "Paste ") + v.label
                        tag = "shape"
                        isClickable = true
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            if (selected.isNotEmpty()) select(item, !picked) else paste(v.text, "variant")
                        }
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = context.dp(4) },
                )
            }
            tile.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(26)).apply { topMargin = context.dp(4) })
        }
        return tile
    }

    /** A shape's name on a tile: its short name («۱۲۳», «123» for the digit shapes), or its own short name. */
    private fun shapeLabel(v: MirzaClipVariants.Variant): String = v.short ?: v.label

    private fun select(item: ClipItem, on: Boolean) {
        confirming = false
        shotMenu = null
        if (on) selected += item.id else selected -= item.id
        render()
    }

    /** Pins or unpins the selected tiles and leaves select mode. */
    private fun pin(items: List<ClipItem>, on: Boolean) {
        var refusal: String? = null
        for (item in items) when {
            item.pinned == on -> Unit
            // The system clip is not in the history yet: keep it, pinned, if it may be kept (checked again there).
            item.id == SYSTEM_ID -> if (!clipboard.pinSystemClip()) refusal = clipboard.systemPinRefusal() ?: tr("این مورد نگه داشته نمی‌شود.", "This item is not kept.")
            on && !MirzaClipHistory.canPin(clipboard.store.visible()) -> refusal = tr("جای سنجاق تازه نیست؛ یکی را بردارید.", "No room for another pin; unpin one first.")
            else -> clipboard.store.pin(item.id, on)
        }
        refusal?.let { app.getmirza.qalam.Snack.show(context, it) }
        clipboard.report(if (on) "pin" else "unpin")
        selected.clear()
        render()
    }

    private fun paste(text: String, source: String) {
        onPaste(text)
        clipboard.report("paste", source)
    }

    /** Subtle label separating the pinned row(s) at the end of the list from the recent copies above. */
    private fun pinnedSectionHeader(): View = TextView(context).apply {
        tag = PINNED_SECTION_TAG
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        text = tr("سنجاق‌شده‌ها", "Pinned")
        textSize = 12f
        setTextColor(palette.icon)
        alpha = 0.7f
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setPadding(context.dp(4), context.dp(6), context.dp(4), context.dp(4))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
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

    private fun button(res: Int, description: String, tag: String, onClick: () -> Unit) = icon(res, palette.icon, 20).apply {
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = description
        this.tag = tag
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
        /** The empty page with the history off: what is off and the tap that turns it on (alpha62). */
        val HISTORY_OFF_TAP: String get() = tr("سابقه‌ی کلیپ‌بورد خاموش است؛ برای روشن کردن بزنید.", "Clipboard history is off; tap to turn it on.")
        /** The tag of the section label above pinned rows at the end of the list. */
        const val PINNED_SECTION_TAG = "pinned-section"

        const val HELD_TAG = "held"
        private const val HELD_TICK_MS = 1_000L
        val HELD_CODE get() = tr("کد تازه", "New code")
        val HELD_SECRET get() = tr("رمز تازه", "New secret")
        val PASTE get() = tr("چسباندن", "Paste")
        /** The id of the system clip shown before the history has it. */
        const val SYSTEM_ID = -1L

        /** The header's height: one thin row. */
        const val HEADER_DP = 40

        /** A tile is at least this tall (five lines of text), so a short text and a picture make an even grid. */
        const val TILE_DP = 116
        const val MAX_LINES = 5

        /** At most this many other shapes on a tile; all of them show above the tiles when it is selected. */
        const val TILE_SHAPES = 2

        /**
         * Tiles side by side for a keyboard this wide: three on a phone held upright (owner, 27 Nov, as Samsung's
         * page), two on a narrow one (under 340 dp), up to six on a wide screen.
         */
        fun columnsFor(widthDp: Int): Int = if (widthDp < 340) 2 else (widthDp / 130).coerceIn(3, 6)
    }
}

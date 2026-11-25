package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.keyboard.full.MirzaUpdatePolicy.ChipKind
import app.getmirza.qalam.dp

/**
 * The update's place in the keyboard (spec ر۷): the «به‌روزرسانی» chip row in the top bar when the keyboard opens,
 * gone at the first key; «میرزا به‌روز شد» once after a silent install. It tells the updater when the keyboard is on
 * screen, so a silent install only happens while it is not. The service calls [onOpen], [onClose] and [onTyping].
 */
class MirzaUpdateBar(
    private val context: Context,
    /** The keyboard window's root view: a row counts as on screen only inside it (not a bar still being built). */
    private val windowRoot: () -> View? = { null },
) {
    private var chipView: MirzaUpdateChipView? = null
    private var bar: MirzaTopBar? = null
    private var typing = false
    /** «میرزا به‌روز شد» was on screen in this opening: typing hides it, but it counts as said. */
    private var noticeSeen = false
    private var listening: MirzaUpdater? = null
    private val listener: () -> Unit = { refresh() }
    /** A password field: no update chip there (D-5). */
    private var secureField = false

    fun attach(bar: MirzaTopBar, palette: TopBarPalette) {
        this.bar = bar
        chipView = MirzaUpdateChipView(context, palette, onTap = ::tap, onClose = ::close).also {
            bar.setUpdateRow(it.view)
            // The notice counts as seen only from a frame about to be drawn with it on screen (U-5, R9): a clipboard
            // chip in front hides it, and a switch from voice to keys can show it without any row change.
            it.view.viewTreeObserver.addOnPreDrawListener { markNoticeIfShown(); true }
        }
        refresh()
    }

    fun onOpen(passwordField: Boolean = false) {
        typing = false
        secureField = passwordField
        val updater = MirzaUpdates.instance
        if (updater != null) {
            if (listening !== updater) {
                listening?.removeListener(listener)
                updater.addListener(listener)
                listening = updater
            }
            updater.onKeyboardShown(true)
            updater.maybeCheck()
        }
        refresh()
    }

    fun onClose() {
        val updater = MirzaUpdates.instance ?: return
        // «میرزا به‌روز شد» is said once: when it was on screen in this opening, it does not come back.
        if (noticeSeen) updater.noticeDone()
        noticeSeen = false
        updater.onKeyboardShown(false)
    }

    fun onTyping() {
        if (typing) return
        typing = true
        refresh()
    }

    private fun refresh() {
        val chip = if (secureField) null else MirzaUpdates.instance?.chip(typing)
        chip?.let { chipView?.bind(it) }
        shownKind = chip?.kind
        bar?.showUpdate(chip != null)
    }

    private var shownKind: ChipKind? = null

    private fun markNoticeIfShown() {
        val v = chipView?.view ?: return
        // isShown: attached and every parent up to the window visible (a hidden keyboard window hides its decor).
        if (shownKind == ChipKind.UPDATED && v.isShown && onScreen(v)) noticeSeen = true
    }

    private fun tap(kind: ChipKind) {
        val updater = MirzaUpdates.instance ?: return
        when (kind) {
            ChipKind.UPDATED -> {
                val notes = MirzaUpdateActivity.intent(context, MirzaUpdateActivity.MODE_NOTES)
                    .putExtra(MirzaUpdateActivity.EXTRA_NOTES, updater.noticeNotes).putExtra(MirzaUpdateActivity.EXTRA_VERSION, updater.runningName)
                updater.noticeDone()
                start(notes)
            }
            ChipKind.UPDATE -> if (updater.config.store.isNotEmpty()) MirzaUpdates.openStore(context, updater.config.store)
            else start(MirzaUpdateActivity.intent(context, MirzaUpdateActivity.MODE_INSTALL))
            ChipKind.DOWNLOADING -> Unit
        }
        refresh()
    }

    private fun close(kind: ChipKind) {
        val updater = MirzaUpdates.instance ?: return
        if (kind == ChipKind.UPDATED) updater.noticeDone() else updater.dismiss()
        refresh()
    }

    private fun start(intent: Intent) {
        runCatching { context.startActivity(intent) }
    }

    /** [v] and its parents are visible (the voice screen hides the keys and their bar). */
    private fun onScreen(v: View): Boolean {
        var at: View = v
        while (true) {
            if (at.visibility != View.VISIBLE) return false
            at = at.parent as? View ?: break
        }
        return at === windowRoot()
    }
}

/** The chip row: a short line, one button («به‌روزرسانی» or «تازه‌ها»), and «بستن» unless the update is forced. */
class MirzaUpdateChipView(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onTap: (ChipKind) -> Unit,
    private val onClose: (ChipKind) -> Unit,
) {
    private var kind = ChipKind.UPDATE

    private val label = TextView(context).apply {
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(palette.icon)
        setPadding(context.dp(10), 0, context.dp(6), 0)
    }

    private val pill = TextView(context).apply {
        textSize = 14f
        maxLines = 1
        gravity = Gravity.CENTER
        setTextColor(palette.accent)
        setPadding(context.dp(14), 0, context.dp(14), 0)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setStroke(context.dp(1), palette.accent)
            setColor(palette.background)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onTap(kind)
        }
    }

    private val close = ImageView(context).apply {
        setImageResource(DictR.drawable.sol_close)
        setColorFilter(palette.icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = MirzaUpdateText.close
        isClickable = true
        isFocusable = true
        setOnClickListener { onClose(kind) }
    }

    /** Right to left: the line by the microphone, then the button, then «بستن». */
    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
        addView(close, LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT))
    }

    fun bind(chip: MirzaUpdatePolicy.Chip) {
        kind = chip.kind
        val (line, button) = when (chip.kind) {
            ChipKind.UPDATE -> (if (chip.dismissible) MirzaUpdateText.chipReady else MirzaUpdateText.chipForced) to MirzaUpdateText.chipUpdate
            ChipKind.DOWNLOADING -> MirzaUpdateText.chipDownloading(chip.percent) to null
            ChipKind.UPDATED -> MirzaUpdateText.chipUpdated to MirzaUpdateText.chipNotes
        }
        label.text = line
        pill.text = button.orEmpty()
        pill.contentDescription = button
        pill.visibility = if (button == null) View.GONE else View.VISIBLE
        close.visibility = if (chip.dismissible) View.VISIBLE else View.GONE
    }
}

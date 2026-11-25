package app.getmirza.keyboard.full

import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Spanned
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * Mirza's clipboard (spec ک۱–ک۴, ک۸), replacing the keyboard engine's clipboard dialog.
 *
 * Owner, 25 Nov (build 1.0.14-alpha15): "it does not show the clipboard at all". Cause: the engine's list lived only
 * in memory and only held what was copied since the keyboard's process started. After a restart (Android ends the
 * keyboard's process often) the list was empty, so the clipboard button only asked for an English "Clipboard is empty"
 * toast, and Android does not show toasts from an app whose notifications are off. Here the page always lists the
 * current system clip, and the history is kept on the phone ([MirzaClipStore]).
 *
 * Android lets only the active keyboard read the clipboard: the history holds what was copied while this keyboard was
 * the phone's keyboard, plus the system clip each time the keyboard opens.
 *
 * Privacy: nothing from the clipboard is sent, logged or put in a usage event (events carry counts only). Nothing is
 * saved from a password field, from a clip the copying app marked sensitive, in private mode, or with the history
 * switched off; in private mode no chip shows.
 */
class MirzaClipboard(
    private val context: Context,
    private val isPrivate: () -> Boolean,
    val store: MirzaClipStore = MirzaClipStore.get(context),
) {
    /** The current system clip. [copiedAt] is wall-clock time; [sensitive]: a password, never shown or saved. */
    data class SystemClip(val text: String, val copiedAt: Long, val sensitive: Boolean, val formatted: Boolean, val key: String = "")

    val chip = MirzaClipChip()
    /** The top bar's chip changed (null: hide it). */
    var onChipChanged: (MirzaClipChip.Shown?) -> Unit = {}

    private val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val main = Handler(Looper.getMainLooper())
    private val expire: Runnable = Runnable {
        val now = System.currentTimeMillis()
        if (chip.onTick(now) == null) onChipChanged(null) else main.postDelayed(expire, chip.remainingMs(now).coerceAtLeast(1_000))
    }
    private var inputShown = false
    private var passwordField = false
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { onSystemClipChanged() }

    fun start() { manager?.addPrimaryClipChangedListener(listener) }
    fun stop() {
        manager?.removePrimaryClipChangedListener(listener)
        main.removeCallbacks(expire)
    }

    /** The keyboard opened in a field: take the system clip into the history and offer it as a chip when fresh. */
    fun onStartInput(info: EditorInfo?) {
        inputShown = true
        passwordField = isPassword(info)
        val clip = readSystemClip()
        clip?.let(::keep)
        showChip(chip.onOpen(clip?.toChip(), System.currentTimeMillis(), isPrivate()))
    }

    fun onFinishInput() {
        inputShown = false
        passwordField = false
        main.removeCallbacks(expire)
    }

    /** A key was pressed: suggestions come first, the chip goes. */
    fun onTyping() {
        if (chip.shown == null) return
        chip.onTyping()
        showChip(null)
    }

    fun isPrivateNow() = isPrivate()

    fun onPrivateMode(on: Boolean) {
        if (on) { chip.clear(); showChip(null) }
    }

    /** The chip's text to paste, and the chip goes away. */
    fun takeChip(): String? = chip.pasteText().also {
        chip.onUsed()
        showChip(null)
        if (it != null) report("paste", "chip")
    }

    fun dismissChip() { chip.onUsed(); showChip(null) }

    /**
     * The person deleted [texts] from the page: when one of them is also in the system clipboard, it leaves there too,
     * else the page would list it again at once.
     */
    fun forgetSystemClip(texts: Collection<String>) {
        val current = readSystemClip()?.text?.trim() ?: return
        if (current !in texts) return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) manager?.clearPrimaryClip()
            else manager?.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
        }
    }

    /** The system clip, when it can be shown on the page (not a password). */
    fun shownSystemClip(): SystemClip? = readSystemClip()?.takeIf { !it.sensitive }

    fun report(action: String, source: String? = null) {
        val props = linkedMapOf<String, Any?>("action" to action, "items" to store.visible().size)
        if (source != null) props["source"] = source
        Monitoring.event(EVENT, props)
    }

    private fun onSystemClipChanged() {
        val clip = readSystemClip() ?: return
        keep(clip)
        if (inputShown) showChip(chip.onCopied(clip.toChip(), System.currentTimeMillis(), isPrivate()))
    }

    /** Saves [clip] in the history unless it is private, a password, or the history is off (spec ک۸). */
    private fun keep(clip: SystemClip) {
        if (clip.key == MirzaClipStore.lastSeen(context)) return
        // Marked as seen also when skipped: a clip copied in private mode is not saved later, when private mode ends.
        MirzaClipStore.setLastSeen(context, clip.key)
        if (clip.sensitive || isPrivate() || !MirzaClipStore.isHistoryOn(context)) return
        store.add(clip.text, clip.copiedAt, clip.formatted)
    }

    private fun showChip(shown: MirzaClipChip.Shown?) {
        main.removeCallbacks(expire)
        if (shown != null) main.postDelayed(expire, chip.remainingMs(System.currentTimeMillis()).coerceAtLeast(1_000))
        onChipChanged(shown)
    }

    private fun SystemClip.toChip() = MirzaClipChip.Clip(text, copiedAt, sensitive)

    private fun readSystemClip(): SystemClip? {
        val clip = runCatching { manager?.primaryClip }.getOrNull() ?: return null
        if (clip.itemCount == 0) return null
        val item = clip.getItemAt(0)
        val text = item.text ?: return null // an image or a file: work package B4
        if (text.isBlank()) return null
        val description = clip.description
        val sensitive = description?.extras?.getBoolean(EXTRA_IS_SENSITIVE) == true || (inputShown && passwordField)
        val formatted = item.htmlText != null || (text is Spanned && text.getSpans(0, text.length, Any::class.java).isNotEmpty())
        val stamp = description?.timestamp ?: 0
        val key = "$stamp:${text.toString().hashCode()}"
        return SystemClip(text.toString(), wallTime(stamp, System.currentTimeMillis(), SystemClock.elapsedRealtime()), sensitive, formatted, key)
    }

    companion object {
        const val EVENT = "keyboard_clipboard"
        /** ClipDescription.EXTRA_IS_SENSITIVE (Android 13); password managers set it on what they copy. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

        /** The copy time as wall-clock time: Android gives wall time; a small value is read as time since boot. */
        fun wallTime(stamp: Long, now: Long, sinceBoot: Long): Long = when {
            stamp <= 0 -> now
            stamp > 1_000_000_000_000L -> stamp
            else -> now - (sinceBoot - stamp).coerceAtLeast(0)
        }

        fun isPassword(info: EditorInfo?): Boolean {
            if (info == null) return false
            val variation = info.inputType and EditorInfo.TYPE_MASK_VARIATION
            return when (info.inputType and EditorInfo.TYPE_MASK_CLASS) {
                EditorInfo.TYPE_CLASS_TEXT -> variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                EditorInfo.TYPE_CLASS_NUMBER -> variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
        }

        fun iconFor(kind: ClipKind): Int = when (kind) {
            ClipKind.CODE -> DictR.drawable.sol_lock
            ClipKind.PHONE -> DictR.drawable.sol_phone
            ClipKind.CARD -> DictR.drawable.sol_credit
            ClipKind.IBAN -> DictR.drawable.sol_home
            ClipKind.URL -> DictR.drawable.sol_globe
            ClipKind.EMAIL -> DictR.drawable.sol_mail
            ClipKind.TEXT -> DictR.drawable.sol_text
            ClipKind.IMAGE -> DictR.drawable.sol_gallery
        }

        fun nameOf(kind: ClipKind): String = when (kind) {
            ClipKind.CODE -> tr("کد", "Code")
            ClipKind.PHONE -> tr("تلفن", "Phone")
            ClipKind.CARD -> tr("کارت", "Card")
            ClipKind.IBAN -> tr("شبا", "IBAN")
            ClipKind.URL -> tr("وب", "Web")
            ClipKind.EMAIL -> tr("ایمیل", "Email")
            ClipKind.TEXT -> tr("متن", "Text")
            ClipKind.IMAGE -> tr("تصویر", "Image")
        }
    }
}

/**
 * The «ready» chip's row in the top bar (spec ک۳): close on the left, then the copied item as a pill with its kind's
 * icon. A tap on the pill pastes. A password clip shows dots only.
 */
class MirzaClipChipView(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onPaste: () -> Unit,
    private val onClose: () -> Unit,
) {
    private val icon = ImageView(context).apply {
        setColorFilter(palette.accent)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
    }
    private val label = TextView(context).apply {
        textSize = 14f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(palette.icon)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR // digits only (a phone, a card) stay in order
    }
    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setStroke(context.dp(1), palette.border)
            setColor(palette.background)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onPaste()
        }
        addView(icon, LinearLayout.LayoutParams(context.dp(18), context.dp(18)).apply { marginEnd = context.dp(8) })
        addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(
            ImageView(context).apply {
                setImageResource(DictR.drawable.sol_close)
                setColorFilter(palette.icon)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = tr("بستن", "Close")
                setOnClickListener { onClose() }
            },
            LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER
                addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )
    }

    val labelText: CharSequence get() = label.text

    fun bind(shown: MirzaClipChip.Shown) {
        label.text = shown.label
        icon.setImageResource(if (shown.masked) DictR.drawable.sol_lock else MirzaClipboard.iconFor(shown.kind))
        pill.contentDescription = if (shown.masked) tr("چسباندن رمز", "Paste password") else tr("چسباندن", "Paste") + " " + shown.label
    }

    /** Performs the pill's tap (tests). */
    fun tapPill() = pill.performClick()
}

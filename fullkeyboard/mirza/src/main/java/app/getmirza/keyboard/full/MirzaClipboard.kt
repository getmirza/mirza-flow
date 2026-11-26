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
 * the phone's keyboard.
 *
 * Privacy (wave 2a review, C1/C2): each clip generation the keyboard sees gets a verdict, kept in memory only:
 * - copied while private mode was on, or while a password field had the input session: excluded. An excluded clip is
 *   never on the page, never pinned or saved, and its chip shows dots only (none in private mode).
 * - marked sensitive by the copying app (a password manager): excluded the same way.
 * - first seen when the keyboard opens (copied while the keyboard's process was not running, so its source is not
 *   known): shown as the current clip and pinnable by hand, but not saved by itself.
 * - Android ends the keyboard's process often, and the verdicts go with it. So the COPY TIME of an excluded clip (a
 *   number from Android, nothing from its text) is kept on the phone ([MirzaClipStore.excludedStamps]): after a
 *   restart the same clip is still excluded (second review, 25 Nov). Nothing derived from a clip's text is written
 *   for a clip that was not saved.
 * - heard while copied in an ordinary field or another app: saved (history on, not private).
 * No usage event in private mode or in a password field; events carry counts only. Nothing is sent or logged.
 */
class MirzaClipboard(
    private val context: Context,
    private val isPrivate: () -> Boolean,
    val store: MirzaClipStore = MirzaClipStore.get(context),
) {
    /** The current system clip. [copiedAt] is wall-clock time; [key] its generation (copy time and a hash). */
    data class SystemClip(val text: String, val copiedAt: Long, val sensitive: Boolean, val formatted: Boolean, val key: String = "", val stamp: Long = 0)

    /** What the keyboard decided about one clip generation (memory only). */
    enum class Verdict { SAVE, UNKNOWN_SOURCE, EXCLUDED, EXCLUDED_PRIVATE }

    val chip = MirzaClipChip().apply { doneKey = MirzaClipStore.chipDone(context) }
    /** The top bar's chip changed (null: hide it). */
    var onChipChanged: (MirzaClipChip.Shown?) -> Unit = {}
    /** The system clip changed or went away: the page shows the new state. */
    var onSystemClipChanged: () -> Unit = {}

    private val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val main = Handler(Looper.getMainLooper())
    private val expire: Runnable = Runnable {
        val now = System.currentTimeMillis()
        if (chip.onTick(now) == null) onChipChanged(null) else main.postDelayed(expire, chip.remainingMs(now).coerceAtLeast(1_000))
    }
    private var inputShown = false
    /** The input session's field is a password field (from the session, not from whether the keys are shown). */
    private var secureSession = false
    /** The input session is a password field: no smart-paste shapes there (D-5). */
    val inPasswordField: Boolean get() = secureSession
    private val verdicts = LinkedHashMap<String, Verdict>()
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { onSystemClipChanged() }

    fun start() { manager?.addPrimaryClipChangedListener(listener) }
    fun stop() {
        manager?.removePrimaryClipChangedListener(listener)
        main.removeCallbacks(expire)
    }

    /**
     * The input session's field is sensitive ([FieldKind.sensitive]: a password, a code, a card or IBAN, a phone, an
     * e-mail): a copy made while it has the session is not kept (C2 review 1, finding 1).
     */
    private var sensitiveSession = false

    /** A field got the input session (shown or not): copies made now are judged by it. */
    fun onInputSession(info: EditorInfo?) {
        secureSession = isPassword(info)
        sensitiveSession = secureSession || (info != null && MirzaFieldDigits.contextOf(info).kind.sensitive)
    }

    /** The keyboard opened in a field: take the system clip into the history and offer it as a chip when fresh. */
    fun onStartInput(info: EditorInfo?) {
        onInputSession(info)
        inputShown = true
        store.pruneNow()
        val clip = readSystemClip()
        if (clip == null) { chip.clear(); showChip(null); return }
        val verdict = verdictFor(clip, heard = false)
        keep(clip, verdict)
        showChip(chip.onOpen(clip.toChip(verdict), System.currentTimeMillis(), isPrivate() || verdict == Verdict.EXCLUDED_PRIVATE))
    }

    fun onFinishInput() {
        inputShown = false
        main.removeCallbacks(expire)
    }

    /** A key was pressed: suggestions come first, the chip goes. */
    fun onTyping() {
        if (chip.shown == null) return
        chip.current?.let(::markChipDone)
        chip.onTyping()
        showChip(null)
    }

    fun isPrivateNow() = isPrivate()

    fun onPrivateMode(on: Boolean) {
        if (on) { chip.clear(); showChip(null) }
    }

    /**
     * The chip's text to paste, and the chip goes away. Checked again at the tap (C3): the system clip must still be
     * the one the chip shows, and still fresh; else nothing is pasted.
     */
    fun takeChip(): String? {
        val offered = chip.current
        val now = readSystemClip()
        val text = if (offered != null && now != null && now.key == offered.key && chip.onTick(System.currentTimeMillis()) != null) chip.pasteText() else null
        offered?.let(::markChipDone)
        chip.onUsed()
        showChip(null)
        if (text != null) report("paste", "chip")
        return text
    }

    fun dismissChip() {
        chip.current?.let(::markChipDone)
        chip.onUsed()
        showChip(null)
    }

    /**
     * The person deleted [texts] from the page: when one of them is also in the system clipboard, it leaves there too,
     * else the page would list it again at once.
     */
    fun forgetSystemClip(texts: Collection<String>) {
        val current = readSystemClip()?.text?.trim() ?: return
        if (texts.none { it.trim() == current }) return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 28) manager?.clearPrimaryClip()
            else manager?.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
        }
    }

    /** The system clip, when it may be shown on the page: never an excluded or sensitive clip, nothing in private mode. */
    fun shownSystemClip(): SystemClip? {
        if (isPrivate()) return null
        val clip = readSystemClip() ?: return null
        val verdict = verdictFor(clip, heard = false)
        return clip.takeIf { verdict == Verdict.SAVE || verdict == Verdict.UNKNOWN_SOURCE }
    }

    /** The page may offer a pin for the current system clip. */
    fun canPinSystemClip(): Boolean = MirzaClipStore.isHistoryOn(context) && shownSystemClip() != null

    /** Pins the current system clip (a tap on its pin): checked again here, so an excluded clip is never kept (C1). */
    fun pinSystemClip(): Boolean {
        if (isPrivate() || !MirzaClipStore.isHistoryOn(context)) return false
        // One read: the clip that is checked is the clip that is saved, also when another app copies in between.
        val clip = readSystemClip() ?: return false
        val verdict = verdictFor(clip, heard = false)
        if (verdict != Verdict.SAVE && verdict != Verdict.UNKNOWN_SOURCE) return false
        store.addPinned(clip.text, clip.copiedAt, clip.formatted)
        MirzaClipStore.setLastSeen(context, clip.key)
        return true
    }

    /** One usage event: counts only, and none in private mode or in a password field (C2). */
    fun report(action: String, source: String? = null) {
        if (isPrivate() || secureSession) return
        val props = linkedMapOf<String, Any?>("action" to action, "items" to store.visible().size)
        if (source != null) props["source"] = source
        Monitoring.event(EVENT, props)
    }

    private fun onSystemClipChanged() {
        val clip = readSystemClip()
        if (clip == null) {
            // Cleared, or a clip without text (a file, an image): the chip and its paste go (C3).
            chip.clear()
            showChip(null)
            onSystemClipChanged.invoke()
            return
        }
        val verdict = verdictFor(clip, heard = true)
        keep(clip, verdict)
        if (inputShown) showChip(chip.onCopied(clip.toChip(verdict), System.currentTimeMillis(), isPrivate() || verdict == Verdict.EXCLUDED_PRIVATE))
        onSystemClipChanged.invoke()
    }

    /**
     * The verdict for [clip]'s generation, decided once, when the keyboard first sees it: [heard] by the listener at
     * copy time (the copying field is known), else at a keyboard open (the source is not known).
     */
    private fun verdictFor(clip: SystemClip, heard: Boolean): Verdict {
        verdicts[clip.key]?.let { return it }
        val verdict = when {
            // Excluded before the keyboard's process restarted: still excluded, whatever the field is now.
            clip.stamp > 0 && clip.stamp in MirzaClipStore.excludedStamps(context) -> Verdict.EXCLUDED
            isPrivate() -> Verdict.EXCLUDED_PRIVATE
            clip.sensitive || secureSession || sensitiveSession -> Verdict.EXCLUDED
            heard -> Verdict.SAVE
            clip.key == MirzaClipStore.lastSeen(context) -> Verdict.SAVE
            else -> Verdict.UNKNOWN_SOURCE
        }
        verdicts[clip.key] = verdict
        if ((verdict == Verdict.EXCLUDED || verdict == Verdict.EXCLUDED_PRIVATE) && clip.stamp > 0) MirzaClipStore.addExcludedStamp(context, clip.stamp)
        while (verdicts.size > MAX_VERDICTS) verdicts.remove(verdicts.keys.first())
        return verdict
    }

    /** Saves [clip] in the history when its verdict allows it, the history is on and private mode is off (spec ک۸). */
    private fun keep(clip: SystemClip, verdict: Verdict) {
        if (verdict != Verdict.SAVE || isPrivate() || !MirzaClipStore.isHistoryOn(context)) return
        if (clip.key == MirzaClipStore.lastSeen(context)) return
        MirzaClipStore.setLastSeen(context, clip.key)
        store.add(clip.text, clip.copiedAt, clip.formatted)
    }

    /** A used or dismissed chip stays gone after a restart; only for a clip that may be kept on disk (C2, C3). */
    private fun markChipDone(c: MirzaClipChip.Clip) {
        val verdict = verdicts[c.key]
        if (c.key.isEmpty() || verdict == Verdict.EXCLUDED || verdict == Verdict.EXCLUDED_PRIVATE) return
        chip.doneKey = c.key
        // On disk only for a clip that was saved: the key holds a hash of the text (second review, 25 Nov).
        if (verdict == Verdict.SAVE) MirzaClipStore.setChipDone(context, c.key)
    }

    private fun showChip(shown: MirzaClipChip.Shown?) {
        main.removeCallbacks(expire)
        if (shown != null) main.postDelayed(expire, chip.remainingMs(System.currentTimeMillis()).coerceAtLeast(1_000))
        onChipChanged(shown)
    }

    private fun SystemClip.toChip(verdict: Verdict) = MirzaClipChip.Clip(text, copiedAt, sensitive || verdict == Verdict.EXCLUDED, key)

    /** The system clip's text: every text item, joined by line breaks (C5). Null when it holds no text. */
    private fun readSystemClip(): SystemClip? {
        val clip = runCatching { manager?.primaryClip }.getOrNull() ?: return null
        val texts = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).text }
        if (texts.isEmpty()) return null // an image or a file: work package B4
        val text = texts.joinToString("\n")
        if (text.isBlank()) return null
        val description = clip.description
        val sensitive = description?.extras?.getBoolean(EXTRA_IS_SENSITIVE) == true
        val formatted = (0 until clip.itemCount).any { clip.getItemAt(it).htmlText != null } ||
            texts.any { it is Spanned && it.getSpans(0, it.length, Any::class.java).isNotEmpty() }
        val stamp = description?.timestamp ?: 0
        val key = "$stamp:${text.hashCode()}"
        return SystemClip(text, wallTime(stamp, System.currentTimeMillis(), SystemClock.elapsedRealtime()), sensitive, formatted, key, stamp)
    }

    companion object {
        const val EVENT = "keyboard_clipboard"
        /** ClipDescription.EXTRA_IS_SENSITIVE (Android 13); password managers set it on what they copy. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
        private const val MAX_VERDICTS = 32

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
 * icon. A tap on the pill pastes. A password clip shows dots only. When the field wants the clip's digits in the other
 * shape (spec ع۳), a second pill with the converted digits comes first (right to left) and the pill as copied
 * follows it, both labelled with their own digits («0912…» «۰۹۱۲…»).
 */
class MirzaClipChipView(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onPaste: () -> Unit,
    private val onClose: () -> Unit,
    private val onPasteConverted: () -> Unit = {},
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
    private val convertedLabel = TextView(context).apply {
        textSize = 14f
        maxLines = 1
        setTextColor(palette.accent)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG_LTR
    }
    private val convertedPill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setStroke(context.dp(1), palette.accent)
            setColor(palette.background)
        }
        isClickable = true
        isFocusable = true
        visibility = View.GONE
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onPasteConverted()
        }
        addView(convertedLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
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
                layoutDirection = View.LAYOUT_DIRECTION_RTL // the field's shape first, read right to left
                addView(convertedPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)).apply { marginEnd = context.dp(8) })
                addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )
    }

    val labelText: CharSequence get() = label.text

    /** The pills' labels in reading order (the field's digit shape first), for tests too. */
    val choiceLabels: List<CharSequence>
        get() = listOfNotNull(convertedLabel.text.takeIf { convertedPill.visibility == View.VISIBLE }, label.text)

    /** Shows [shown]; [converted] is the clip in the field's digit shape (ع۳), offered first, or null. */
    fun bind(shown: MirzaClipChip.Shown, converted: MirzaClipVariants.Variant? = null) {
        val choice = converted?.takeIf { !shown.masked }
        label.text = if (choice != null) Digits.preview(shown.label) else shown.label
        icon.setImageResource(if (shown.masked) DictR.drawable.sol_lock else MirzaClipboard.iconFor(shown.kind))
        pill.contentDescription = if (shown.masked) tr("چسباندن رمز", "Paste password") else tr("چسباندن", "Paste") + " " + label.text
        convertedPill.visibility = if (choice == null) View.GONE else View.VISIBLE
        convertedLabel.text = choice?.label.orEmpty()
        convertedPill.contentDescription = choice?.let { tr("چسباندن", "Paste") + " " + it.label }
    }

    /** Performs the converted pill's tap (tests). */
    fun tapConverted() = convertedPill.performClick()

    /** Performs the pill's tap (tests). */
    fun tapPill() = pill.performClick()
}

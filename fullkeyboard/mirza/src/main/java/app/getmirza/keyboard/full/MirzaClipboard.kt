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
import app.getmirza.keyboard.R as KbR
import app.getmirza.qalam.RemoteFlags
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
 *   known): shown on the page and as the chip, kept in memory only, and written to the phone only when the person
 *   pins it; never a marked or secret-looking one (review of alpha57, rule A).
 * - Android ends the keyboard's process often, and the verdicts go with it. So the COPY TIME of an excluded clip (a
 *   number from Android, nothing from its text) is kept on the phone ([MirzaClipStore.excludedStamps]): after a
 *   restart the same clip is still excluded (second review, 25 Nov). Nothing derived from a clip's text is written
 *   for a clip that was not saved.
 * - heard while copied in an ordinary field or another app: saved (history on, not private).
 * - Android tells the keyboard about a copy a moment after it was made, and by then the field or private mode may
 *   have changed. So the verdict follows the state at the COPY TIME ([guardAt]), not at the moment the keyboard
 *   hears of it; a copy whose time is not known is never saved by itself (C2 review 2, finding 2).
 * No usage event in private mode or in a sensitive field; events carry counts only. Nothing is sent or logged.
 */
class MirzaClipboard(
    private val context: Context,
    private val isPrivate: () -> Boolean,
    val store: MirzaClipStore = MirzaClipStore.get(context),
    /** The person's own «خصوصی» switch is on (private mode not only because the field asks for it). */
    private val personPrivate: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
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
    private val listener = ClipboardManager.OnPrimaryClipChangedListener { systemClipChanged() }

    /** What a copy made at some moment may become: kept, or left out as a sensitive field's or as private mode's. */
    private enum class Guard { OPEN, SENSITIVE, PRIVATE }

    /** Every change of [guardNow], oldest first: the wall-clock time and the guard from then on. Memory only. */
    private val guardLog = ArrayDeque<Pair<Long, Guard>>()

    private fun guardNow() = when {
        isPrivate() -> Guard.PRIVATE
        secureSession || sensitiveSession -> Guard.SENSITIVE
        else -> Guard.OPEN
    }

    /** Private mode or the session's field may have changed: the change is written down with its time. */
    private fun noteGuard() {
        val guard = guardNow()
        if (guardLog.lastOrNull()?.second == guard) return
        guardLog.addLast(now() to guard)
        while (guardLog.size > MAX_GUARD_LOG) guardLog.removeFirst()
    }

    /**
     * The strictest guard from the copy time [at] until [GUARD_SLACK_MS] after it: the keyboard hears of a new field a
     * moment after the app shows it, so a change just after the copy counts too. Null: nothing is known of that time.
     */
    private fun guardAt(at: Long): Guard? {
        // Known only when a record is at or before the copy time; a later record alone says nothing of that moment.
        var guard: Guard? = null
        for ((time, next) in guardLog) {
            if (time <= at) guard = next
            else if (guard != null && time <= at + GUARD_SLACK_MS) guard = maxOf(guard, next)
        }
        return guard
    }

    /** The session's field is a one-time-code field: a fresh copied code is offered there with one tap (spec ک۳). */
    private var codeSession = false

    /**
     * No chip in private mode. One exception (spec ک۳; C2 review 2): a copied code in a one-time-code field that is
     * private only because of the field, not by the person's own switch. The chip keeps nothing.
     */
    private fun chipHidden(clip: SystemClip, verdict: Verdict): Boolean {
        if (!isPrivate() && verdict != Verdict.EXCLUDED_PRIVATE) return false
        return !(codeSession && !personPrivate() && MirzaClipClassifier.classify(clip.text) == ClipKind.CODE)
    }

    fun start() {
        noteGuard()
        manager?.addPrimaryClipChangedListener(listener)
    }
    fun stop() {
        manager?.removePrimaryClipChangedListener(listener)
        main.removeCallbacks(expire)
    }

    /**
     * The input session's field is sensitive ([FieldContext.sensitive]: a password, a code, a card or IBAN, a phone, an
     * e-mail): a copy made while it has the session is not kept (C2 review 1, finding 1).
     */
    private var sensitiveSession = false

    /** A field got the input session (shown or not): copies made now are judged by it. */
    fun onInputSession(info: EditorInfo?) {
        secureSession = isPassword(info)
        val field = MirzaFieldDigits.contextOf(info)
        sensitiveSession = secureSession || field.sensitive
        codeSession = field.kind == FieldKind.ONE_TIME_CODE
        noteGuard()
    }

    /** The keyboard opened in a field: take the system clip into the history and offer it as a chip when fresh. */
    fun onStartInput(info: EditorInfo?) {
        onInputSession(info)
        inputShown = true
        store.pruneNow()
        offerSystemClip()
    }

    private fun offerSystemClip() {
        val clip = readSystemClip()
        if (clip == null) { chip.clear(); showChip(null); return }
        val verdict = verdictFor(clip, heard = false)
        keep(clip, verdict)
        showChip(chip.onOpen(clip.toChip(verdict), System.currentTimeMillis(), chipHidden(clip, verdict)))
    }

    fun onFinishInput() {
        inputShown = false
        main.removeCallbacks(expire)
    }

    /** A key was pressed: suggestions come first, the chip goes. */
    fun onTyping() {
        if (chip.shown == null) return
        chip.onTyping()
        showChip(null)
    }

    /** The field is empty again: the chip typing moved aside is offered again while it is fresh. */
    fun onFieldEmpty() {
        if (inputShown && chip.takeTypedOver()) offerSystemClip()
    }

    /** Enter: a typed-over chip comes back although the field still holds text (owner, 1 Jan 2027). */
    fun onEnter() = onFieldEmpty()

    fun isPrivateNow() = isPrivate()

    /** Copies are not kept now, and why: true by the person's own switch, false by the field alone, null: they are kept. */
    fun notKept(): Boolean? = when {
        personPrivate() -> true
        isPrivate() || secureSession || sensitiveSession -> false
        else -> null
    }

    fun onPrivateMode(on: Boolean) {
        noteGuard()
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

    /** A fresh copy that is not kept (a code from an authenticator, a password): what the page calls it, and how long it stays. */
    data class HeldClip(val code: Boolean, val remainingMs: Long)

    /** The held copy already pasted from the page (memory only). */
    private var heldDone = ""
    /** Copies never offered again: made in the person's private mode, or excluded before a restart (why is not known). */
    private val neverHeld = LinkedHashSet<String>()

    /**
     * The system clip when it is left out of the page's items but may still be pasted from there for [MirzaClipChip.FRESH_MS]
     * after the copy (owner, 30 Dec 2026: a code copied in an authenticator was nowhere to be found). Its text is never
     * shown, saved or pinned. Nothing in the person's own private mode, nor what was copied in it; in a password or
     * one-time-code field only a code (digits alone).
     */
    fun heldClip(): HeldClip? = readSystemClip()?.let(::heldOf)

    private fun heldOf(clip: SystemClip): HeldClip? {
        if (!RemoteFlags.on(RemoteFlags.CLIP_HELD) || personPrivate() || clip.key == heldDone) return null
        val left = MirzaClipChip.FRESH_MS - (System.currentTimeMillis() - clip.copiedAt)
        if (left <= 0 || left > MirzaClipChip.FRESH_MS) return null
        val verdict = verdictFor(clip, heard = false)
        if (clip.key in neverHeld) return null
        // Digits alone: a password with a year in it is no code, and is pasted whole.
        val code = clip.text.filterNot { it.isWhitespace() }.let { t -> t.length in 4..8 && t.all { it.isDigit() } }
        val may = if (isPrivate() || verdict == Verdict.EXCLUDED_PRIVATE) (codeSession || secureSession) && code else verdict == Verdict.EXCLUDED
        return if (may) HeldClip(code, left) else null
    }

    /** The held copy's text to paste, once; checked again at the tap, on one read of the clipboard. */
    fun takeHeld(): String? {
        val clip = readSystemClip() ?: return null
        val held = heldOf(clip) ?: return null
        heldDone = clip.key
        report("paste", "held")
        return if (held.code) clip.text.filterNot { it.isWhitespace() } else clip.text
    }

    /** The page may offer a pin for the current system clip. */
    fun canPinSystemClip(): Boolean = MirzaClipStore.isHistoryOn(context) &&
        shownSystemClip()?.let { !it.sensitive && !looksSecret(it.text) } == true

    /** Why the current system clip cannot be pinned, in words for the person; null when it can (alpha74). */
    fun systemPinRefusal(): String? {
        if (isPrivate()) return tr("در حالت خصوصی چیزی نگه داشته نمی‌شود.", "Nothing is kept in private mode.")
        if (!MirzaClipStore.isHistoryOn(context)) return tr("سابقه‌ی کلیپ‌بورد خاموش است.", "Clipboard history is off.")
        val clip = shownSystemClip() ?: return tr("این متن دیگر در کلیپ‌بورد نیست.", "This text is no longer on the clipboard.")
        if (clip.sensitive || looksSecret(clip.text)) return tr("این متن شبیه رمز است؛ نگه داشته نمی‌شود.", "This looks like a password; it is not kept.")
        return null
    }

    /** Pins the current system clip (a tap on its pin): checked again here, so an excluded clip is never kept (C1). */
    fun pinSystemClip(): Boolean {
        if (isPrivate() || !MirzaClipStore.isHistoryOn(context)) return false
        // One read: the clip that is checked is the clip that is saved, also when another app copies in between.
        val clip = readSystemClip() ?: return false
        val verdict = verdictFor(clip, heard = false)
        if (verdict != Verdict.SAVE && verdict != Verdict.UNKNOWN_SOURCE) return false
        // A marked or secret-looking copy is not kept by a pin either (review of alpha55, finding 4).
        if (clip.sensitive || looksSecret(clip.text)) return false
        store.addPinned(clip.text, clip.copiedAt, clip.formatted)
        // Without Android's copy time the key is only a hash of the text: not written (review of alpha56, finding 5).
        if (clip.stamp > 0) MirzaClipStore.setLastSeen(context, clip.key)
        return true
    }

    /** One usage event: counts only, and none in private mode or in a sensitive field (C2; C2 review 2, finding 7). */
    fun report(action: String, source: String? = null) {
        if (isPrivate() || secureSession || sensitiveSession) return
        val props = linkedMapOf<String, Any?>("action" to action, "items" to store.visible().size)
        if (source != null) props["source"] = source
        Monitoring.event(EVENT, props)
    }

    /** Android says the system clip changed; this comes some time after the copy itself. */
    internal fun systemClipChanged() {
        val clip = readSystemClip()
        if (clip == null) {
            // Cleared, or a clip without text (a file, an image): the chip and its paste go (C3).
            keepCopiedFiles()
            chip.clear()
            showChip(null)
            onSystemClipChanged.invoke()
            return
        }
        val verdict = verdictFor(clip, heard = true)
        keep(clip, verdict)
        keepCopiedFiles()
        if (inputShown) showChip(chip.onCopied(clip.toChip(verdict), System.currentTimeMillis(), chipHidden(clip, verdict)))
        onSystemClipChanged.invoke()
    }

    /**
     * The verdict for [clip]'s generation, decided once, when the keyboard first sees it: [heard] by the listener at
     * copy time (the copying field is known), else at a keyboard open (the source is not known).
     */
    private fun verdictFor(clip: SystemClip, heard: Boolean): Verdict {
        verdicts[clip.key]?.let { return it }
        noteGuard()
        // The state when the copy was made. A clip without a copy time is judged as copied just now.
        val then = guardAt(if (clip.stamp > 0) clip.copiedAt else now())
        // First seen at a keyboard open: the field it is offered in now counts too.
        val guard = if (heard) then else maxOf(then ?: Guard.OPEN, guardNow())
        val verdict = when {
            // Excluded before the keyboard's process restarted: still excluded, whatever the field is now.
            clip.stamp > 0 && clip.stamp in MirzaClipStore.excludedStamps(context) -> Verdict.EXCLUDED
            guard == Guard.PRIVATE -> Verdict.EXCLUDED_PRIVATE
            clip.sensitive || guard == Guard.SENSITIVE -> Verdict.EXCLUDED
            // Heard, but copied before anything is known of the state: shown as the current clip, not saved by itself.
            guard == null -> Verdict.UNKNOWN_SOURCE
            heard -> Verdict.SAVE
            // Already saved when the keyboard heard it (before its process ended).
            clip.stamp > 0 && clip.key == MirzaClipStore.lastSeen(context) -> Verdict.SAVE
            // First seen at a keyboard open: copied while the keyboard was closed, from a source not known. It is
            // shown (the page, the chip) but never written to the phone by itself; a pin keeps it (review of alpha57,
            // rule A).
            else -> Verdict.UNKNOWN_SOURCE
        }
        val before = clip.stamp > 0 && clip.stamp in MirzaClipStore.excludedStamps(context)
        if (before || (verdict == Verdict.EXCLUDED_PRIVATE && personPrivate())) {
            neverHeld += clip.key
            while (neverHeld.size > MAX_VERDICTS) neverHeld.remove(neverHeld.first())
        }
        // Decided while the history is off: it is never written by itself, also not after the history is turned on in
        // this process (final review of alpha58). It is still shown, and a pin keeps it.
        val kept = if (verdict == Verdict.SAVE && !MirzaClipStore.isHistoryOn(context)) Verdict.UNKNOWN_SOURCE else verdict
        verdicts[clip.key] = kept
        if ((verdict == Verdict.EXCLUDED || verdict == Verdict.EXCLUDED_PRIVATE) && clip.stamp > 0) MirzaClipStore.addExcludedStamp(context, clip.stamp)
        while (verdicts.size > MAX_VERDICTS) verdicts.remove(verdicts.keys.first())
        return kept
    }

    /**
     * Saves [clip] in the history when its verdict allows it, the history is on and private mode is off (spec ک۸). A
     * verdict made while the history was off never allows it ([verdictFor]).
     */
    private fun keep(clip: SystemClip, verdict: Verdict) {
        if (verdict != Verdict.SAVE || isPrivate()) return
        // History off: nothing is written. Turned on later, this copy is met at a keyboard open and not written by
        // itself (rule A).
        if (!MirzaClipStore.isHistoryOn(context)) return
        if (clip.key == MirzaClipStore.lastSeen(context)) return
        MirzaClipStore.setLastSeen(context, clip.key)
        store.add(clip.text, clip.copiedAt, clip.formatted)
    }

    /**
     * Copied pictures and files (owner, 19 Dec 2026: «عکس کپی‌شده در کلیپ‌بورد نمی‌آید»; then files too): the clip's
     * items that are an address (content:// or file://) with no text. Kept only when the keyboard heard the copy and
     * the rules for a copied text allow it (history on, not private, not marked sensitive, not in a sensitive field);
     * one first seen at a keyboard open is not taken. Another app's address can be read only while its clip is the
     * system clip, so the bytes are copied now, on the store's worker ([MirzaClipFiles]); one that is too large or
     * cannot be read is left out without a word. Nothing of the content or the name is logged or sent.
     */
    private fun keepCopiedFiles() {
        val clip = runCatching { manager?.primaryClip }.getOrNull() ?: return
        val uris = (0 until clip.itemCount).mapNotNull { i ->
            clip.getItemAt(i).takeIf { it.text == null }?.uri?.takeIf { it.scheme == "content" } // not file://: a path into this app's own folders must not become a tile (review of 1.2.6)
        }.distinct().take(MAX_COPIED_FILES)
        if (uris.isEmpty()) return
        val description = clip.description
        val stamp = description?.timestamp ?: 0
        val sensitive = description?.extras?.getBoolean(EXTRA_IS_SENSITIVE) == true
        val copiedAt = wallTime(stamp, System.currentTimeMillis(), SystemClock.elapsedRealtime())
        val verdict = verdictFor(SystemClip("", copiedAt, sensitive, false, "$stamp:files:${uris.hashCode()}", stamp), heard = true)
        if (verdict != Verdict.SAVE || isPrivate() || !MirzaClipStore.isHistoryOn(context)) return
        val declaredImage = description?.hasMimeType("image/*") == true
        val declared = description?.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0)?.takeUnless { it.startsWith("text/") }
        val resolver = context.contentResolver
        for (uri in uris) store.addCopied { dirs ->
            val type = runCatching { resolver.getType(uri) }.getOrNull()
            val image = type?.startsWith("image/") ?: declaredImage
            val address = resolver.openInputStream(uri)?.use { MirzaClipFiles.save(dirs, it, image) } ?: return@addCopied null
            if (image) return@addCopied ClipItem(0, tr("تصویر", "Image"), ClipKind.IMAGE, copiedAt, uri = address)
            val name = runCatching {
                resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment
            ClipItem(
                0, MirzaClipFiles.safeName(name), ClipKind.FILE, copiedAt, uri = address,
                mime = type ?: declared ?: "application/octet-stream", size = MirzaClipFiles.fileOf(dirs, address)?.length() ?: 0,
            )
        }
    }

    /** A used or dismissed chip stays gone after a restart; only for a clip that may be kept on disk (C2, C3). */
    private fun markChipDone(c: MirzaClipChip.Clip) {
        val verdict = verdicts[c.key]
        if (c.key.isEmpty() || verdict == Verdict.EXCLUDED || verdict == Verdict.EXCLUDED_PRIVATE) return
        chip.doneKey = c.key
        // On disk only for a clip that was saved: the key holds a hash of the text (second review, 25 Nov).
        // With the history off nothing made from the text reaches the phone (review of alpha57, rule A).
        if (verdict == Verdict.SAVE && MirzaClipStore.isHistoryOn(context)) MirzaClipStore.setChipDone(context, c.key)
    }

    private fun showChip(found: MirzaClipChip.Shown?) {
        val shown = found?.takeIf { app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.CLIP_CHIP) }
        main.removeCallbacks(expire)
        if (shown != null) main.postDelayed(expire, chip.remainingMs(System.currentTimeMillis()).coerceAtLeast(1_000))
        onChipChanged(shown)
    }

    private fun SystemClip.toChip(verdict: Verdict) = MirzaClipChip.Clip(text, copiedAt, sensitive || verdict == Verdict.EXCLUDED, key)

    /** The system clip's text: every text item, joined by line breaks (C5). Null when it holds no text. */
    private fun readSystemClip(): SystemClip? {
        val clip = runCatching { manager?.primaryClip }.getOrNull() ?: return null
        val texts = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).let { item -> item.text ?: webLink(item.uri) } }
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

        /**
         * A copied link that came as a link item with no text (owner, 16 Dec 2026: «چرا گاهی کپی تو نوار بالا نمیاد؟
         * مخصوصا لینک»): an http(s) link is its own text. Other links (content://, files) are not read.
         */
        fun webLink(uri: android.net.Uri?): String? =
            uri?.takeIf { it.scheme.equals("http", true) || it.scheme.equals("https", true) }?.toString()
        /**
         * A copied secret, by its look alone (review of alpha54): one token without spaces of 6–128 characters with at
         * least 3 of lower case, upper case, digits and symbols (a password), or 4–8 digits only (a one-time code).
         */
        fun looksSecret(text: String): Boolean {
            val t = text.trim()
            // A link with a scheme (alpha74, owner 4 Dec: a pasted image link could not be pinned): a secret only by a
            // token in its query, or by a password-like part of its path (mixed case and digits).
            if ("://" in t) return linkLooksSecret(t)
            if (t.length in 4..8 && t.all { it.isDigit() }) return true
            if (t.length !in 6..128 || t.any { it.isWhitespace() }) return false
            val classes = listOf(t.any { it.isLowerCase() }, t.any { it.isUpperCase() }, t.any { it.isDigit() },
                t.any { !it.isLetterOrDigit() }).count { it }
            return classes >= 3
        }

        private val SECRET_PARAMS = Regex("""(?i)[?&#][^=&#\s]*(token|key|password|passwd|pwd|secret|code|auth|session|sig)[^=&#\s]*=""")

        private fun linkLooksSecret(t: String): Boolean {
            if (SECRET_PARAMS.containsMatchIn(t)) return true
            val path = t.substringAfter("://").substringBefore('?').substringBefore('#').substringBefore(')')
            return path.split('/', '.', '-', '_', '(', ')', '[', ']', '!').any { part ->
                part.length in 6..128 && part.any { it.isLowerCase() } && part.any { it.isUpperCase() } && part.any { it.isDigit() }
            }
        }

        /** ClipDescription.EXTRA_IS_SENSITIVE (Android 13); password managers set it on what they copy, also before 13. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
        private const val MAX_VERDICTS = 32
        /** One copy of several files (a file manager): at most this many are kept. */
        private const val MAX_COPIED_FILES = 8
        private const val MAX_GUARD_LOG = 64
        /** How long after a copy a change of field or of private mode still counts for it. */
        const val GUARD_SLACK_MS = 1_000L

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
            ClipKind.ADDRESS -> KbR.drawable.mirza_pin
            ClipKind.TEXT -> DictR.drawable.sol_text
            ClipKind.IMAGE -> DictR.drawable.sol_gallery
            ClipKind.FILE -> DictR.drawable.sol_files
        }

        fun nameOf(kind: ClipKind): String = when (kind) {
            ClipKind.CODE -> tr("کد", "Code")
            ClipKind.PHONE -> tr("تلفن", "Phone")
            ClipKind.CARD -> tr("کارت", "Card")
            ClipKind.IBAN -> tr("شبا", "IBAN")
            ClipKind.URL -> tr("وب", "Web")
            ClipKind.EMAIL -> tr("ایمیل", "Email")
            ClipKind.ADDRESS -> tr("نشانی", "Address")
            ClipKind.TEXT -> tr("متن", "Text")
            ClipKind.IMAGE -> tr("تصویر", "Image")
            ClipKind.FILE -> tr("فایل", "File")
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

package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.AtomicFile
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr
import com.anysoftkeyboard.api.KeyCodes
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Code and shortcuts (spec پ۱۶, keyboard/CODE_AND_MATH.md): the code page's own key codes, and the key event a typed
 * character stands for when Ctrl or Alt is armed ("Ctrl then C" is KEYCODE_C with Ctrl held, as a PC keyboard sends
 * it). Plain tables, constant time: MirzaCodeKeysTest.
 */
object MirzaCodeKeys {
    /** Opens the code page («کد» in the symbols bar). */
    const val CODE_PAGE = -210
    /** One-shot Ctrl and Alt: armed by a tap, used by the next key that has a key event. */
    const val CTRL = -211
    const val ALT = -212

    /** A key of a PC keyboard: its Android key code and whether Shift is held for the character. */
    class Stroke(val keyCode: Int, val shift: Boolean)

    private const val UNSHIFTED = "`-=[]\\;',./"
    private val UNSHIFTED_KEYS = intArrayOf(
        KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_LEFT_BRACKET,
        KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_BACKSLASH, KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE,
        KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_SLASH,
    )
    private const val SHIFTED = "~_+{}|:\"<>?"
    private const val SHIFTED_DIGITS = ")!@#$%^&*("

    /**
     * The Persian letters of the standard Persian PC keyboard (ISIRI 9147) on the Latin letters of the same keys: with
     * the Persian letters shown, Ctrl then «ز» is Ctrl+C, as on a PC whose keyboard is set to Persian.
     */
    private const val PERSIAN = "ضصثقفغعهخحشسیبلاتنمظطزرذدپ"
    private const val PERSIAN_LATIN = "qwertyuiopasdfghjklzxcvbnm"

    /**
     * Ctrl and a letter in a text field (owner, 14 Dec 2026: Ctrl+A, Ctrl+C, Ctrl+V did nothing in many apps): the
     * app's own menu action, which every text field has, in place of a key event that only some apps read. A terminal
     * (a raw field) gets the key event, where Ctrl+C stops a program. Null: send the key event.
     */
    fun shortcut(keyCode: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, rawField: Boolean): EditAction? {
        if (!ctrl || alt || shift || rawField) return null
        return when (keyCode) {
            KeyEvent.KEYCODE_A -> EditAction.SELECT_ALL
            KeyEvent.KEYCODE_C -> EditAction.COPY
            KeyEvent.KEYCODE_X -> EditAction.CUT
            KeyEvent.KEYCODE_V -> EditAction.PASTE
            else -> null
        }
    }

    /** The key that types [code] (a character, or one of the keyboard's own keys); null: no PC key types it. */
    fun stroke(code: Int): Stroke? = when (code) {
        in 'a'.code..'z'.code -> Stroke(KeyEvent.KEYCODE_A + (code - 'a'.code), false)
        in 'A'.code..'Z'.code -> Stroke(KeyEvent.KEYCODE_A + (code - 'A'.code), true)
        in '0'.code..'9'.code -> Stroke(KeyEvent.KEYCODE_0 + (code - '0'.code), false)
        in 0x6F0..0x6F9 -> Stroke(KeyEvent.KEYCODE_0 + (code - 0x6F0), false)
        KeyCodes.SPACE -> Stroke(KeyEvent.KEYCODE_SPACE, false)
        KeyCodes.ENTER -> Stroke(KeyEvent.KEYCODE_ENTER, false)
        KeyCodes.TAB -> Stroke(KeyEvent.KEYCODE_TAB, false)
        KeyCodes.ESCAPE -> Stroke(KeyEvent.KEYCODE_ESCAPE, false)
        KeyCodes.DELETE -> Stroke(KeyEvent.KEYCODE_DEL, false)
        KeyCodes.FORWARD_DELETE -> Stroke(KeyEvent.KEYCODE_FORWARD_DEL, false)
        KeyCodes.ARROW_LEFT -> Stroke(KeyEvent.KEYCODE_DPAD_LEFT, false)
        KeyCodes.ARROW_RIGHT -> Stroke(KeyEvent.KEYCODE_DPAD_RIGHT, false)
        KeyCodes.ARROW_UP -> Stroke(KeyEvent.KEYCODE_DPAD_UP, false)
        KeyCodes.ARROW_DOWN -> Stroke(KeyEvent.KEYCODE_DPAD_DOWN, false)
        KeyCodes.MOVE_HOME -> Stroke(KeyEvent.KEYCODE_MOVE_HOME, false)
        KeyCodes.MOVE_END -> Stroke(KeyEvent.KEYCODE_MOVE_END, false)
        else -> if (code <= 0 || code > 0xFFFF) null else symbol(code.toChar())
    }

    private fun symbol(c: Char): Stroke? {
        UNSHIFTED.indexOf(c).let { if (it >= 0) return Stroke(UNSHIFTED_KEYS[it], false) }
        SHIFTED.indexOf(c).let { if (it >= 0) return Stroke(UNSHIFTED_KEYS[it], true) }
        SHIFTED_DIGITS.indexOf(c).let { if (it >= 0) return Stroke(KeyEvent.KEYCODE_0 + it, true) }
        PERSIAN.indexOf(c).let { if (it >= 0) return Stroke(KeyEvent.KEYCODE_A + (PERSIAN_LATIN[it] - 'a'), false) }
        return null
    }
}

/**
 * Ctrl and Alt as one-shot keys: a tap arms one (a second tap disarms it), the next key event uses both and clears
 * them. The service clears them at everything but the step from the code page straight to the letters.
 */
class MirzaModifiers {
    var ctrl = false
        private set
    var alt = false
        private set

    val armed: Boolean get() = ctrl || alt

    /** The meta state of a key event sent now. */
    val meta: Int get() =
        (if (ctrl) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0) or
            (if (alt) KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON else 0)

    fun toggle(code: Int) {
        if (code == MirzaCodeKeys.CTRL) ctrl = !ctrl else if (code == MirzaCodeKeys.ALT) alt = !alt
    }

    /** True when something was armed. */
    fun clear(): Boolean = armed.also { ctrl = false; alt = false }
}

/**
 * Code mode per app (spec پ۱۷): the person's choice, kept on the phone, and the terminal apps where the keyboard
 * offers it. The keyboard never turns code mode on by itself. Plain Kotlin: MirzaCodeKeysTest.
 */
class MirzaCodeMode {
    private val choices = LinkedHashMap<String, Boolean>()
    var onChanged: (() -> Unit)? = null

    /** The person's choice for [packageName]; null: never chosen. */
    fun choice(packageName: String): Boolean? = synchronized(this) { choices[packageName] }

    fun set(packageName: String, on: Boolean) {
        if (packageName.isEmpty()) return
        synchronized(this) {
            choices.remove(packageName)
            choices[packageName] = on
            // The oldest choice goes when there are too many apps.
            if (choices.size > MAX_APPS) choices.remove(choices.keys.first())
        }
        onChanged?.invoke()
    }

    fun encode(): String = synchronized(this) { choices.entries.joinToString("\n") { "${it.key}\t${if (it.value) 1 else 0}" } }

    fun load(text: String) = synchronized(this) {
        for (line in text.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0 || choices.size >= MAX_APPS) continue
            choices[line.substring(0, tab)] = line.substring(tab + 1).trim() == "1"
        }
    }

    companion object {
        const val MAX_APPS = 200

        /** Terminal and SSH apps: here the top bar offers code mode once per open, until the person chooses. */
        val TERMINAL_APPS = setOf(
            "com.termux", "com.sonelli.juicessh", "org.connectbot", "com.server.auditor.ssh.client",
            "jackpal.androidterm", "org.pocketworkstation.pckeyboard.terminal", "com.offsec.nhterm",
        )

        fun isTerminal(packageName: String): Boolean = packageName in TERMINAL_APPS
    }
}

/** Where [MirzaCodeMode] lives: one small file in the app's no-backup folder, opened after the first unlock. */
object MirzaCodeModeStore {
    private const val FILE = "mirza_code_mode.txt"
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-code-mode").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var instance: MirzaCodeMode? = null

    fun get(context: Context): MirzaCodeMode {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE))
            val mode = MirzaCodeMode()
            mode.onChanged = {
                io.execute {
                    val text = mode.encode()
                    val out = file.startWrite()
                    try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: java.io.IOException) { file.failWrite(out) }
                }
            }
            io.execute { runCatching { if (file.baseFile.exists()) mode.load(String(file.readFully())) } }
            instance = mode
            return mode
        }
    }

    fun peek(): MirzaCodeMode? = instance

    fun awaitIdle() { io.submit {}.get(5, TimeUnit.SECONDS) }

    fun resetForTests() {
        awaitIdle()
        instance = null
    }
}

/**
 * The code-mode row of the top bar (spec پ۱۷): one switch, «حالت کد در این برنامه», with its state. On the code page it
 * is the person's switch for the app; in a terminal app it is the keyboard's offer, with a close button.
 */
class MirzaCodeChipView(
    context: Context,
    private val palette: TopBarPalette,
    onToggle: () -> Unit,
    onClose: () -> Unit,
    /** A key of the code keys row: one of the keyboard's key codes (Esc, Tab, Ctrl, Alt, the arrows). */
    onKey: (Int) -> Unit = {},
    /** A shortcut of the code keys row: select all, copy, cut, paste, undo. */
    onEdit: (EditAction) -> Unit = {},
) {
    private val switch = TextView(context).apply {
        textSize = 13f
        maxLines = 1
        gravity = Gravity.CENTER
        setTextColor(palette.icon)
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply { cornerRadius = context.dp(14).toFloat(); setColor(palette.pill) }
        setOnClickListener { onToggle() }
    }
    private val close = TextView(context).apply {
        text = "✕"
        contentDescription = tr("نه، ممنون", "No, thanks")
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(palette.icon)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClose() }
    }

    /**
     * The code keys row (owner, 14 Dec 2026: "with code on, a bar of special keys above the keyboard, and Ctrl+C,
     * Ctrl+V, Ctrl+A that work"): while code mode is on, the keys a PC keyboard has and a phone keyboard lacks, one tap
     * each, left to right as on a PC. It scrolls sideways when the screen is narrow.
     */
    private val keyButtons = LinkedHashMap<Int, TextView>()
    private val keysRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        gravity = Gravity.CENTER_VERTICAL
    }
    private val keys = android.widget.HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        visibility = View.GONE
        addView(keysRow)
    }

    init {
        fun button(label: String, name: String, onTap: () -> Unit) = TextView(context).apply {
            text = label
            contentDescription = name
            textSize = 13f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(palette.icon)
            minWidth = context.dp(44)
            setPadding(context.dp(10), 0, context.dp(10), 0)
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply { cornerRadius = context.dp(8).toFloat(); setColor(palette.pill) }
            setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); onTap() }
        }
        fun add(v: View) = keysRow.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(34)).apply {
            marginStart = context.dp(3); marginEnd = context.dp(3)
        })
        for ((code, label, name) in KEYS) add(button(label, name) { onKey(code) }.also { keyButtons[code] = it })
        for ((action, label) in SHORTCUTS) add(button(label, label) { onEdit(action) })
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(switch, LinearLayout.LayoutParams(0, context.dp(30), 1f).apply { marginStart = context.dp(8); marginEnd = context.dp(8) })
        addView(keys, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(close, LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT))
    }

    /**
     * Code mode is on (the code page, or the person's choice for the app): the code keys follow the switch, which
     * shrinks to «کد» (its full name stays for the screen reader); Ctrl and Alt are lit while armed. Call after [bind].
     */
    fun bindKeys(codeChoice: Boolean, ctrl: Boolean, alt: Boolean) {
        showKeys(true)
        switch.text = if (codeChoice) tr("کد ✓", "Code ✓") else tr("کد", "Code")
        light(MirzaCodeKeys.CTRL, ctrl)
        light(MirzaCodeKeys.ALT, alt)
    }

    private fun showKeys(on: Boolean) {
        keys.visibility = if (on) View.VISIBLE else View.GONE
        switch.layoutParams = (switch.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (on) LinearLayout.LayoutParams.WRAP_CONTENT else 0
            weight = if (on) 0f else 1f
        }
        switch.setPadding(if (on) switch.context.dp(12) else 0, 0, if (on) switch.context.dp(12) else 0, 0)
    }

    private fun light(code: Int, on: Boolean) {
        val b = keyButtons[code] ?: return
        (b.background as? GradientDrawable)?.setColor(if (on) palette.icon else palette.pill)
        b.setTextColor(if (on) palette.background else palette.icon)
        b.isSelected = on
    }

    /** The code keys row's buttons, for tests: name to view. */
    internal fun keyViews(): List<TextView> = (0 until keysRow.childCount).map { keysRow.getChildAt(it) as TextView }

    /** [on]: code mode is the person's choice for this app; [offer]: shows the close button (to dismiss an offer or turn code mode off). */
    fun bind(on: Boolean, offer: Boolean) {
        showKeys(false)
        val text = name(on)
        switch.text = text
        switch.contentDescription = text
        close.contentDescription = if (on) tr("خاموش کردن حالت کد", "Turn off code mode") else tr("نه، ممنون", "No, thanks")
        close.visibility = if (offer) View.VISIBLE else View.GONE
    }

    /** Ctrl or Alt waits on the letters (spec پ۱۶): the row names it, and a tap on it or on «✕» cancels. */
    fun bindArmed(ctrl: Boolean, alt: Boolean) {
        showKeys(false)
        switch.text = tr("کلید بعدی با ", "Next key with ") + listOfNotNull("Ctrl".takeIf { ctrl }, "Alt".takeIf { alt }).joinToString("+")
        switch.contentDescription = armedName(ctrl, alt)
        close.contentDescription = tr("لغو", "Cancel")
        close.visibility = View.VISIBLE
    }

    companion object {
        /** The code keys row's keys: key code, label, name for the screen reader. */
        val KEYS = listOf(
            Triple(KeyCodes.ESCAPE, "Esc", "Esc"),
            Triple(KeyCodes.TAB, "Tab", "Tab"),
            Triple(MirzaCodeKeys.CTRL, "Ctrl", "Ctrl"),
            Triple(MirzaCodeKeys.ALT, "Alt", "Alt"),
            Triple(KeyCodes.ARROW_LEFT, "←", tr("چپ", "Left")),
            Triple(KeyCodes.ARROW_DOWN, "↓", tr("پایین", "Down")),
            Triple(KeyCodes.ARROW_UP, "↑", tr("بالا", "Up")),
            Triple(KeyCodes.ARROW_RIGHT, "→", tr("راست", "Right")),
            Triple(KeyCodes.MOVE_HOME, "Home", "Home"),
            Triple(KeyCodes.MOVE_END, "End", "End"),
        )
        /** The shortcuts after the keys, the same app menu actions as the edit page. */
        val SHORTCUTS = listOf(
            EditAction.SELECT_ALL to tr("انتخاب همه", "Select all"),
            EditAction.COPY to tr("کپی", "Copy"),
            EditAction.CUT to tr("برش", "Cut"),
            EditAction.PASTE to tr("چسباندن", "Paste"),
            EditAction.UNDO to tr("برگرد", "Undo"),
        )

        /** What the screen reader says for the waiting Ctrl or Alt; the tap cancels. */
        fun armedName(ctrl: Boolean, alt: Boolean): String {
            val keys = listOfNotNull(tr("کنترل", "Control").takeIf { ctrl }, tr("آلت", "Alt").takeIf { alt }).joinToString(tr(" و ", " and "))
            return keys + tr(" روشن است؛ لغو", " is on; cancel")
        }

        fun name(on: Boolean): String =
            if (on) tr("حالت کد در این برنامه: روشن", "Code mode in this app: on") else tr("حالت کد در این برنامه: خاموش", "Code mode in this app: off")
    }
}

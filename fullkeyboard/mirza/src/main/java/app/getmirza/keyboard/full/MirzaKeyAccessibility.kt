package app.getmirza.keyboard.full

import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.addons.DefaultAddOn
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.AnyPopupKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.OnKeyboardActionListener

/**
 * What the screen reader says for a key (spec ا۵), in the app's language. Function keys have a name; a key that
 * types a character says the character, and punctuation that a voice may skip has a spoken name.
 */
object MirzaKeyNames {
    private const val HALF_SPACE = 0x200C

    /** What the screen reader says when the letters of [language] (a locale code) are shown. */
    fun language(language: String): String = when (language) {
        "fa" -> tr("فارسی", "Persian")
        "en" -> tr("انگلیسی", "English")
        "ar" -> tr("عربی", "Arabic")
        else -> tr("حروف", "Letters")
    }

    /** What the screen reader says when a symbols page is shown. */
    fun symbols(): String = tr("نشانه‌ها", "Symbols")

    fun of(code: Int, label: CharSequence?, text: CharSequence?, shifted: Boolean, shiftLocked: Boolean): String {
        special(code, label?.toString(), shifted, shiftLocked)?.let { return it }
        if (!text.isNullOrEmpty()) return text.toString()
        if (code > 0) {
            val typed = String(Character.toChars(code))
            return punctuation(typed) ?: typed
        }
        return label?.toString()?.takeIf { it.isNotBlank() } ?: tr("کلید", "Key")
    }

    private fun special(code: Int, label: String?, shifted: Boolean, shiftLocked: Boolean): String? = when (code) {
        KeyCodes.SHIFT, KeyCodes.SHIFT_LOCK -> when {
            shiftLocked -> tr("شیفت، قفل", "Shift, locked")
            shifted -> tr("شیفت، روشن", "Shift, on")
            else -> tr("شیفت", "Shift")
        }
        KeyCodes.DELETE -> tr("پاک کردن", "Delete")
        KeyCodes.DELETE_WORD -> tr("پاک کردن واژه", "Delete word")
        KeyCodes.FORWARD_DELETE -> tr("پاک کردن به جلو", "Forward delete")
        KeyCodes.ENTER -> tr("اینتر", "Enter")
        KeyCodes.SPACE -> tr("فاصله", "Space")
        HALF_SPACE -> tr("نیم‌فاصله", "Half-space")
        KeyCodes.TAB -> tr("تب", "Tab")
        KeyCodes.ESCAPE -> tr("اسکیپ", "Escape")
        // Spec پ۱۹: the code page's own keys; an armed Ctrl or Alt shows its label in brackets.
        MirzaCodeKeys.CTRL -> if (label?.startsWith("[") == true) tr("کنترل، روشن", "Control, on") else tr("کنترل", "Control")
        MirzaCodeKeys.ALT -> if (label?.startsWith("[") == true) tr("آلت، روشن", "Alt, on") else tr("آلت", "Alt")
        MirzaCodeKeys.CODE_PAGE -> tr("صفحه‌ی کد", "Code page")
        KeyCodes.MODE_ALPHABET, KeyCodes.KEYBOARD_CYCLE, KeyCodes.KEYBOARD_REVERSE_CYCLE, KeyCodes.MODE_ALPHABET_POPUP -> tr("زبان بعدی", "Next language")
        KeyCodes.MODE_SYMBOLS -> if (label?.contains('/') == true) tr("نشانه‌های بیشتر", "More symbols") else tr("نشانه‌ها", "Symbols")
        KeyCodes.KEYBOARD_MODE_CHANGE -> tr("حروف", "Letters")
        KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE -> tr("صفحه‌ی بعدی", "Next page")
        KeyCodes.QUICK_TEXT, KeyCodes.QUICK_TEXT_POPUP -> tr("ایموجی", "Emoji")
        KeyCodes.VOICE_INPUT -> tr("میکروفون", "Microphone")
        KeyCodes.SETTINGS -> tr("تنظیمات", "Settings")
        KeyCodes.CANCEL -> tr("بستن", "Close")
        KeyCodes.DOMAIN -> tr("دامنه", "Domain")
        KeyCodes.ARROW_LEFT -> tr("چپ", "Left")
        KeyCodes.ARROW_RIGHT -> tr("راست", "Right")
        KeyCodes.ARROW_UP -> tr("بالا", "Up")
        KeyCodes.ARROW_DOWN -> tr("پایین", "Down")
        else -> null
    }

    private fun punctuation(c: String): String? = when (c) {
        "." -> tr("نقطه", "Period")
        // The Persian and the Latin form stand in one long-press list: each has its own name.
        "،" -> tr("ویرگول", "Persian comma")
        "," -> tr("ویرگول انگلیسی", "Comma")
        "؛" -> tr("نقطه‌ویرگول", "Persian semicolon")
        ";" -> tr("نقطه‌ویرگول انگلیسی", "Semicolon")
        "؟" -> tr("علامت سؤال", "Persian question mark")
        "?" -> tr("علامت سؤال انگلیسی", "Question mark")
        "!" -> tr("علامت تعجب", "Exclamation mark")
        ":" -> tr("دونقطه", "Colon")
        "-" -> tr("خط تیره", "Dash")
        "_" -> tr("زیرخط", "Underscore")
        "﷼" -> tr("ریال", "Rial")
        "@" -> tr("اَت", "At")
        "…" -> tr("سه‌نقطه", "Ellipsis")
        "—" -> tr("خط کشیده", "Long dash")
        "·" -> tr("نقطه‌ی میانی", "Middle dot")
        "«" -> tr("گیومه‌ی باز", "Opening guillemet")
        "»" -> tr("گیومه‌ی بسته", "Closing guillemet")
        "٪" -> tr("درصد", "Persian percent")
        "%" -> tr("درصد انگلیسی", "Percent")
        // A vowel mark alone has no sound for a voice.
        "\u064E" -> tr("فتحه", "Fatha")
        "\u0650" -> tr("کسره", "Kasra")
        "\u064F" -> tr("ضمه", "Damma")
        "\u064B" -> tr("تنوین فتحه", "Fathatan")
        "\u064D" -> tr("تنوین کسره", "Kasratan")
        "\u064C" -> tr("تنوین ضمه", "Dammatan")
        "\u0651" -> tr("تشدید", "Shadda")
        "\u0652" -> tr("سکون", "Sukun")
        "\u0670" -> tr("الف کوچک", "Superscript alef")
        "\u0654" -> tr("همزه‌ی بالا", "Hamza above")
        // Spec پ۱۹: the signs of code and of math.
        "{" -> tr("آکولاد باز", "Left brace")
        "}" -> tr("آکولاد بسته", "Right brace")
        "[" -> tr("کروشه باز", "Left bracket")
        "]" -> tr("کروشه بسته", "Right bracket")
        "<" -> tr("کوچک‌تر", "Less than")
        ">" -> tr("بزرگ‌تر", "Greater than")
        "|" -> tr("خط عمودی", "Vertical bar")
        "\\" -> tr("ممیز وارونه", "Backslash")
        "/" -> tr("ممیز", "Slash")
        "~" -> tr("مَد", "Tilde")
        "^" -> tr("توان", "Caret")
        "&" -> tr("اَمپرسند", "Ampersand")
        "*" -> tr("ستاره", "Asterisk")
        "=" -> tr("مساوی", "Equals")
        "`" -> tr("بک‌تیک", "Backtick")
        "#" -> tr("هش", "Hash")
        "$" -> tr("دلار", "Dollar")
        "'" -> tr("تک‌گیومه", "Apostrophe")
        "\"" -> tr("جفت‌گیومه", "Quote")
        "+" -> tr("به‌علاوه", "Plus")
        "²" -> tr("توان دو", "Squared")
        "³" -> tr("توان سه", "Cubed")
        "√" -> tr("رادیکال", "Square root")
        "π" -> tr("عدد پی", "Pi")
        "≠" -> tr("نامساوی", "Not equal")
        "≤" -> tr("کوچک‌تر یا مساوی", "Less than or equal")
        "≥" -> tr("بزرگ‌تر یا مساوی", "Greater than or equal")
        "±" -> tr("مثبت و منفی", "Plus or minus")
        "×" -> tr("ضرب", "Times")
        "÷" -> tr("تقسیم", "Divided by")
        "∞" -> tr("بی‌نهایت", "Infinity")
        "°" -> tr("درجه", "Degree")
        else -> null
    }

    /** The name of the action that writes a long-press character called [name]. */
    fun write(name: String): String = tr("نوشتن $name", "Type $name")
}

/** Ids of the long-press actions of a key: this plus the item's place. Outside the system's own action ids. */
private const val LONG_PRESS_ACTION = 0x4D5A0000

/** The space bar's «زبان بعدی» action (ن۲): the screen reader's way to the slide that switches the language. */
private const val NEXT_LANGUAGE_ACTION = 0x4D5B0000

/**
 * The keys as the screen reader sees them (spec ا۵): one virtual node per key with its name and place, touch
 * exploration over the keys, and a double tap (or lift, in TalkBack's typing mode) types the key. The characters of
 * a key's long press are actions of the key (TalkBack's actions menu); choosing one writes it. Only the screen
 * reader calls this; a normal touch never reaches it, so the typing path is unchanged.
 */
class MirzaKeyAccessibility private constructor(
    private val view: AnyKeyboardViewBase,
    private val listener: OnKeyboardActionListener,
) : View.AccessibilityDelegate() {
    private var hovered = View.NO_ID
    private var focused = View.NO_ID
    private val manager = view.context.getSystemService(AccessibilityManager::class.java)
    /** The page last told to the screen reader, so opening the same page again says nothing. */
    private var lastPage: CharSequence? = null

    private fun keys(): List<Keyboard.Key> = view.keyboard?.keys.orEmpty()

    /** The engine's own rule (PointerTracker): a key is shifted when the keyboard is and the key has a shifted form. */
    private fun shifted(key: Keyboard.Key): Boolean = view.keyDetector.isKeyShifted(key)

    /** Whether [key] is shifted now: a key of the page by the page's rule, a popup key by the popup's. */
    private fun shiftedNow(key: Keyboard.Key): Boolean = if (key in keys()) shifted(key) else popupShifted(key)

    private fun nameOf(key: Keyboard.Key): String {
        val keyboard = view.keyboard
        val shifted = shiftedNow(key)
        val text = if (shifted) key.shiftedText ?: key.shiftedTypedText else key.text ?: key.typedText
        // The shift key says the keyboard's state; the detector's rule is for keys that have a shifted form.
        val keyboardShifted = keyboard?.isShifted == true
        return MirzaKeyNames.of(key.getCodeAtIndex(0, shifted), key.label, text, keyboardShifted, keyboard?.isShiftLocked == true)
    }

    private val provider = object : AccessibilityNodeProvider() {
        override fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? {
            val keys = keys()
            if (id == View.NO_ID) {
                @Suppress("DEPRECATION")
                val info = AccessibilityNodeInfo.obtain(view)
                view.onInitializeAccessibilityNodeInfo(info)
                keys.indices.forEach { info.addChild(view, it) }
                return info
            }
            val key = keys.getOrNull(id) ?: return null
            @Suppress("DEPRECATION")
            val info = AccessibilityNodeInfo.obtain(view, id)
            info.packageName = view.context.packageName
            info.className = Keyboard.Key::class.java.name
            info.setParent(view)
            info.contentDescription = nameOf(key)
            // Where the engine draws the key: its place plus the view's padding.
            val left = key.x + view.paddingLeft
            val top = key.y + view.paddingTop
            val bounds = Rect(left, top, left + key.width, top + key.height)
            @Suppress("DEPRECATION")
            info.setBoundsInParent(bounds)
            val at = IntArray(2).also { view.getLocationOnScreen(it) }
            bounds.offset(at[0], at[1])
            info.setBoundsInScreen(bounds)
            info.isEnabled = true
            info.isClickable = true
            info.isVisibleToUser = true
            info.isAccessibilityFocused = id == focused
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            info.addAction(if (id == focused) AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS else AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
            // The characters of the key's long press, each an action in the screen reader's actions menu.
            longPress(key).forEachIndexed { i, item ->
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(LONG_PRESS_ACTION + i, MirzaKeyNames.write(nameOf(item))))
            }
            if (key.primaryCode == KeyCodes.SPACE && MirzaSpaceLanguage.on) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(NEXT_LANGUAGE_ACTION, MirzaKeyNames.of(KeyCodes.MODE_ALPHABET, null, null, false, false)))
            }
            return info
        }

        override fun performAction(id: Int, action: Int, arguments: Bundle?): Boolean {
            if (id == View.NO_ID) return view.performAccessibilityAction(action, arguments)
            val key = keys().getOrNull(id) ?: return false
            return when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> { press(key); send(id, AccessibilityEvent.TYPE_VIEW_CLICKED); true }
                AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                    if (focused == id) return false
                    focused = id
                    view.invalidate()
                    send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    true
                }
                AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                    if (focused != id) return false
                    focused = View.NO_ID
                    send(id, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                    true
                }
                NEXT_LANGUAGE_ACTION -> {
                    if (key.primaryCode != KeyCodes.SPACE || !MirzaSpaceLanguage.on) return false
                    listener.onKey(KeyCodes.MODE_ALPHABET, null, 0, null, true)
                    true
                }
                else -> {
                    val item = longPress(key).getOrNull(action - LONG_PRESS_ACTION) ?: return false
                    press(item)
                    send(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
                    true
                }
            }
        }
    }

    /** The popup keys of a key's long press, built once per key and only when the screen reader asks. */
    private val popups = java.util.WeakHashMap<Keyboard.Key, List<Keyboard.Key>>()

    /**
     * What a long press on [key] offers, in the popup's reading order: the keys of the same popup keyboard the
     * engine builds for a finger (AnyKeyboardViewWithMiniKeyboard.createPopupKeyboardForKey). Empty when the long
     * press is not a popup: a key with a long-press code.
     */
    private fun longPress(key: Keyboard.Key): List<Keyboard.Key> {
        if (key.popupResId == 0) return emptyList()
        if (((key as? AnyKeyboard.AnyKey)?.longPressCode ?: 0) != 0) return emptyList()
        return popups.getOrPut(key) {
            val context = view.context.applicationContext
            val own = DefaultAddOn(context, context)
            val chars = key.popupCharacters
            runCatching {
                if (chars != null) {
                    val built = AnyPopupKeyboard(own, context, chars, view.themedKeyboardDimens, "").keys
                    // The popup lays its rows bottom-up; the screen reader gets the order the layout lists them in.
                    chars.toString().codePoints().toArray().toList().mapNotNull { c -> built.firstOrNull { it.primaryCode == c } }
                } else {
                    val addOn = if (key.externalResourcePopupLayout) view.keyboard?.keyboardAddOn ?: own else own
                    AnyPopupKeyboard(addOn, context, key.popupResId, view.themedKeyboardDimens, "", null, null).keys.toList()
                }
            }.getOrDefault(emptyList())
        }
    }

    /** The popup's own rule (its key detector): a popup key is shifted when the keyboard is and the key has a capital. */
    private fun popupShifted(key: Keyboard.Key): Boolean =
        view.keyboard?.isShifted == true && (key as? AnyKeyboard.AnyKey)?.isShiftCodesAlways == true

    override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider = provider

    /** The same calls a finger's tap makes (PointerTracker.detectAndSendKey). */
    private fun press(key: Keyboard.Key) {
        val shifted = shiftedNow(key)
        val text = if (shifted) key.shiftedTypedText ?: key.shiftedText else key.typedText ?: key.text
        val code = key.getCodeAtIndex(0, shifted)
        listener.onPress(code)
        if (text != null) listener.onText(key, text) else listener.onKey(code, key, 0, intArrayOf(code), true)
        listener.onRelease(code)
        if (code == KeyCodes.SHIFT || code == KeyCodes.SHIFT_LOCK) {
            val shift = keys().firstOrNull { it.primaryCode == code }
            keysChanged(shift?.let { nameOf(it) })
        }
    }

    /**
     * The keys now shown changed (another page, language or shift state): the old page's focus and hover go, the
     * screen reader reads the keys again, and [announcement] is said. Called by the service when a keyboard is set,
     * so it returns at once when no screen reader is on (constant time on the key-press path).
     */
    fun keysChanged(announcement: CharSequence?) {
        hovered = View.NO_ID
        focused = View.NO_ID
        if (manager?.isEnabled != true) return
        @Suppress("DEPRECATION")
        val changed = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        changed.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        changed.packageName = view.context.packageName
        changed.setSource(view)
        view.parent?.requestSendAccessibilityEvent(view, changed)
        if (announcement.isNullOrBlank()) return
        @Suppress("DEPRECATION")
        val said = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT)
        said.packageName = view.context.packageName
        said.text.add(announcement)
        view.parent?.requestSendAccessibilityEvent(view, said)
    }

    /** A page (letters of a language, or symbols) was set; said only when it differs from the last one. */
    fun pageShown(page: CharSequence?) {
        val say = if (page != null && page != lastPage) page else null
        lastPage = page
        keysChanged(say)
    }

    private fun keyAt(viewX: Int, viewY: Int): Int {
        val x = viewX - view.paddingLeft
        val y = viewY - view.paddingTop
        return keys().indexOfFirst { x >= it.x && x < it.x + it.width && y >= it.y && y < it.y + it.height }
    }

    /** Touch exploration: the key under the finger is announced; nothing is typed. */
    private fun onHover(event: MotionEvent): Boolean {
        val am = manager ?: return false
        if (!am.isEnabled || !am.isTouchExplorationEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> moveHover(keyAt(event.x.toInt(), event.y.toInt()))
            MotionEvent.ACTION_HOVER_EXIT -> moveHover(View.NO_ID)
            else -> return false
        }
        return true
    }

    private fun moveHover(id: Int) {
        if (id == hovered) return
        val old = hovered
        hovered = id
        if (id != View.NO_ID) send(id, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
        if (old != View.NO_ID) send(old, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
    }

    private fun send(id: Int, type: Int) {
        if (manager?.isEnabled != true) return
        val key = keys().getOrNull(id) ?: return
        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(type)
        event.packageName = view.context.packageName
        event.className = Keyboard.Key::class.java.name
        event.contentDescription = nameOf(key)
        event.isEnabled = true
        event.setSource(view, id)
        view.parent?.requestSendAccessibilityEvent(view, event)
    }

    companion object {
        /** Gives [view]'s keys to the screen reader; [listener] receives a key the screen reader presses. */
        fun install(view: AnyKeyboardViewBase, listener: OnKeyboardActionListener): MirzaKeyAccessibility {
            val helper = MirzaKeyAccessibility(view, listener)
            view.accessibilityDelegate = helper
            view.setOnHoverListener { _, event -> helper.onHover(event) }
            return helper
        }
    }
}

package app.getmirza.keyboard.full

import android.content.Context
import android.util.AtomicFile
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Digits on the keys follow the field (spec پ۹, ع۱, ع۲; B1). The Persian layout's number row is labelled with the shape
 * the field wants now ([FieldContext.wantedShape]) and types what it shows; its long press offers the other shape.
 * The row's key codes stay Persian (the layout's own); a tap is mapped to the shown digit here. English keeps its
 * Latin row and Arabic its own; the numeric and phone pads are Latin (the engine's, unchanged).
 */
class MirzaFieldDigits(private val memory: () -> MirzaDigitMemory?, private val chosen: () -> DigitShape? = { null }) {
    var field = FieldContext(FieldKind.TEXT)
        private set
    /** The shape on the Persian row's labels now; null when the row shows the layout's own digits. */
    var rowShape: DigitShape? = null
        private set
    /** The digit shape a paste is offered in (ع۳), read when the chip or the clipboard page is shown; null: none. */
    @Volatile var pasteTarget: DigitShape? = null

    fun start(info: EditorInfo?) {
        field = contextOf(info)
        pasteTarget = null
    }

    fun finish() {
        pasteTarget = null
    }

    /** The digit shape the field wants at a cursor with [before] before it, on [keyboard]'s layout. */
    fun wanted(before: CharSequence, keyboard: AnyKeyboard?): DigitShape? =
        field.wantedShape(before, memory()?.shapeFor(field.packageName), layoutShape(keyboard), chosen())

    /** The shape a paste is offered in at a cursor with [before] before it (none in a password field: ع۵). */
    fun updatePasteTarget(before: CharSequence?, keyboard: AnyKeyboard?): DigitShape? {
        pasteTarget = if (!field.allowsConversion || before == null) null else wanted(before, keyboard)
        return pasteTarget
    }

    /** Labels [keyboard]'s Persian number row with [shape]. True when a label changed (the view must redraw). */
    fun label(keyboard: AnyKeyboard?, shape: DigitShape?): Boolean {
        val row = rowKeys(keyboard)
        if (row.isEmpty()) { rowShape = null; return false }
        val show = shape ?: DigitShape.PERSIAN
        val other = if (show == DigitShape.PERSIAN) DigitShape.LATIN else DigitShape.PERSIAN
        var changed = false
        for (key in row) {
            val value = key.primaryCode - PERSIAN_ZERO
            val label = Digits.digit(value, show).toString()
            if (key.label?.toString() != label) {
                key.label = label
                changed = true
            }
            // The long press: the other shape first, then the key's own symbols ("1!", "5٪%").
            val popup = key.popupCharacters?.toString().orEmpty()
            val symbols = if (popup.isNotEmpty() && Digits.isDigit(popup[0])) popup.substring(1) else popup
            val wantedPopup = Digits.digit(value, other) + symbols
            if (popup != wantedPopup) key.popupCharacters = wantedPopup
        }
        rowShape = show
        return changed
    }

    /**
     * A key of [keyboard] (the alphabet keys now shown, or null) was pressed with [code]. Returns the code to type:
     * a tap on the Persian number row types the shown digit; a digit from the row's long press types as it is and
     * counts as the person's choice (ع۲; not in private mode, not outside ordinary text fields). [before] reads one
     * or two characters before the cursor (only for a digit).
     */
    fun onKey(code: Int, key: Keyboard.Key?, keyboard: AnyKeyboard?, privateMode: Boolean, before: () -> CharSequence?): Int {
        val row = rowKeys(keyboard)
        if (row.isEmpty()) return code
        val isRowKey = key != null && row.any { it === key }
        val typed: Int
        val longPress: Boolean
        when {
            isRowKey && code in PERSIAN_ZERO..PERSIAN_ZERO + 9 -> {
                typed = Digits.digit(code - PERSIAN_ZERO, rowShape ?: DigitShape.PERSIAN).code
                longPress = false
            }
            // A digit from a long-press popup: its key is not one of the layout's own keys.
            key != null && code < 0x10000 && Digits.isDigit(code.toChar()) && keyboard?.keys?.none { it === key } == true -> {
                typed = code
                longPress = true
            }
            else -> return code
        }
        val shape = Digits.shapeOf(typed.toChar()) ?: return typed
        if (field.learnsDigitShape && !privateMode) {
            val startsNumber = FieldContext.numberRunShape(before() ?: "") == null
            memory()?.onDigit(field.packageName, startsNumber, longPress, shape)
        }
        return typed
    }

    /** The shape the row shows right after a digit of [shape] was typed: the number goes on in it (ع۱). */
    fun shapeAfterDigit(shape: DigitShape, keyboard: AnyKeyboard?): DigitShape? = when {
        field.kind == FieldKind.PASSWORD -> layoutShape(keyboard)
        else -> field.requiredShape ?: shape
    }

    companion object {
        const val PERSIAN_ZERO = 0x6F0

        /** The Persian layout's number row: keys whose code is a Persian digit, on the Persian alphabet keys. */
        fun rowKeys(keyboard: AnyKeyboard?): List<Keyboard.Key> {
            if (keyboard == null || language(keyboard) != "fa") return emptyList()
            return keyboard.keys.filter { it.primaryCode in PERSIAN_ZERO..PERSIAN_ZERO + 9 }
        }

        fun language(keyboard: AnyKeyboard?): String? = keyboard?.defaultDictionaryLocale?.substringBefore('_')?.substringBefore('-')

        /** Persian keys: Persian digits by default; English: Latin; Arabic and the rest: no choice of their own. */
        fun layoutShape(keyboard: AnyKeyboard?): DigitShape? = when (language(keyboard)) {
            "fa" -> DigitShape.PERSIAN
            "en" -> DigitShape.LATIN
            else -> null
        }

        fun contextOf(info: EditorInfo?): FieldContext {
            if (info == null) return FieldContext(FieldKind.TEXT)
            val locales = info.hintLocales?.let { list -> (0 until list.size()).map { list[it].toLanguageTag() } }.orEmpty()
            return FieldContext.of(info.inputType, info.imeOptions, locales, info.packageName, info.hintText)
        }
    }
}

/**
 * Where [MirzaDigitMemory] lives: one file in the app's credential-protected no-backup folder, read and written by one
 * background thread, opened only after the first unlock. The settings page and the keyboard share the one instance.
 */
object MirzaDigitMemoryStore {
    private const val FILE = "mirza_digit_shapes.txt"
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-digit-shapes").apply { priority = Thread.MIN_PRIORITY } }
    @Volatile private var instance: MirzaDigitMemory? = null

    /** The shared memory; reads the file in the background the first time. Call only after the first unlock. */
    fun get(context: Context): MirzaDigitMemory {
        instance?.let { return it }
        synchronized(this) {
            instance?.let { return it }
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE))
            val memory = MirzaDigitMemory()
            // One thread in order (D-4): the read first, then each write encodes the list as it is then, after the read.
            memory.onChanged = {
                io.execute {
                    val text = memory.encode()
                    val out = file.startWrite()
                    try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: java.io.IOException) { file.failWrite(out) }
                }
            }
            io.execute { runCatching { if (file.baseFile.exists()) memory.load(String(file.readFully())) } }
            instance = memory
            return memory
        }
    }

    /** The memory when it is open already; null before the first unlock. */
    fun peek(): MirzaDigitMemory? = instance

    /** Waits for the background reads and writes (tests). */
    fun awaitIdle() { io.submit {}.get(5, TimeUnit.SECONDS) }

    fun resetForTests() {
        awaitIdle()
        instance = null
    }
}

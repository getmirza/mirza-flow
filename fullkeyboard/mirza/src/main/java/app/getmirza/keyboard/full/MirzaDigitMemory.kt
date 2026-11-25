package app.getmirza.keyboard.full

/**
 * The digit shape a person chose in an app (spec ع۲): when they start a number with the other shape (a long press on
 * a digit key) twice in a row in that app's ordinary text fields, that shape becomes the app's number-row shape.
 * Typing a number the plain way (a tap) in between breaks the run. At most [cap] apps, the least recently changed
 * leave first. Only package names and a shape are kept, on the phone; nothing is sent. Plain Kotlin: MirzaDigitMemoryTest.
 */
class MirzaDigitMemory(private val cap: Int = CAP) {
    private val shapes = LinkedHashMap<String, DigitShape>()
    private var runPackage = ""
    private var runShape: DigitShape? = null
    private var runCount = 0

    /** Called after a change that must be written to the phone. */
    var onChanged: () -> Unit = {}

    val size: Int get() = synchronized(this) { shapes.size }

    fun shapeFor(packageName: String): DigitShape? = synchronized(this) { shapes[packageName] }

    /**
     * A digit was typed in [packageName]. [startsNumber]: no digit right before it. [longPress]: the person took the
     * other shape from the key's long press. [shape]: the digit's shape. Returns true when the app's shape changed.
     */
    fun onDigit(packageName: String, startsNumber: Boolean, longPress: Boolean, shape: DigitShape): Boolean {
        if (packageName.isEmpty()) return false
        val changed = synchronized(this) {
            if (packageName != runPackage) { runPackage = packageName; runShape = null; runCount = 0 }
            if (!startsNumber) return false
            if (!longPress) { runShape = null; runCount = 0; return false }
            if (runShape == shape) runCount++ else { runShape = shape; runCount = 1 }
            if (runCount < 2) return false
            runCount = 0
            runShape = null
            if (shapes[packageName] == shape) return false
            shapes.remove(packageName)
            shapes[packageName] = shape
            while (shapes.size > cap) shapes.remove(shapes.keys.first())
            true
        }
        if (changed) onChanged()
        return changed
    }

    /** The settings entry «فراموش کردن عدد برنامه‌ها»: every app's choice goes. */
    fun clear() {
        synchronized(this) {
            shapes.clear()
            runPackage = ""
            runShape = null
            runCount = 0
        }
        onChanged()
    }

    /** One line per app: `package<TAB>P|L`, oldest first. */
    fun encode(): String = synchronized(this) {
        shapes.entries.joinToString("\n") { (p, s) -> "$p\t" + if (s == DigitShape.PERSIAN) "P" else "L" }
    }

    fun load(text: String) = synchronized(this) {
        shapes.clear()
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size != 2 || parts[0].isBlank()) continue
            val shape = when (parts[1]) { "P" -> DigitShape.PERSIAN; "L" -> DigitShape.LATIN; else -> continue }
            shapes[parts[0]] = shape
        }
        while (shapes.size > cap) shapes.remove(shapes.keys.first())
    }

    companion object {
        const val CAP = 64
    }
}

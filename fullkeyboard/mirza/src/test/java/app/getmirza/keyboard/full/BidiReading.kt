package app.getmirza.keyboard.full

import java.text.Bidi

/**
 * What a reader sees of a text in a field, by the Unicode bidirectional algorithm (`java.text.Bidi`, with paired
 * brackets as Android 7+ lays text out). Invisible direction marks take part in the ordering and are left out of
 * what is read.
 */
object BidiReading {
    /** How the field decides the direction of a line. */
    enum class Field(val flag: Int) {
        /** Android's default text field: the first letter with a direction decides; none: left to right. */
        FIRST_LETTER(Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT),
        /** The app fixed the line left to right (many web forms and apps not made for Persian). */
        LEFT_TO_RIGHT(Bidi.DIRECTION_LEFT_TO_RIGHT),
        /** The app fixed the line right to left (an app made for Persian). */
        RIGHT_TO_LEFT(Bidi.DIRECTION_RIGHT_TO_LEFT),
    }

    private fun runs(text: String, field: Field): Pair<Bidi, List<Int>> {
        val bidi = Bidi(text, field.flag)
        val levels = ByteArray(bidi.runCount) { bidi.getRunLevel(it).toByte() }
        val order = Array<Any>(bidi.runCount) { it }
        Bidi.reorderVisually(levels, 0, order, 0, order.size)
        return bidi to order.map { it as Int }
    }

    private fun visible(s: String) = s.filterNot { it == '‏' || it == '‎' }

    /**
     * The line as a Persian reader reads it, starting at the right edge: each stretch of one direction in the order
     * the eye meets it. When the text is laid out as a Persian sentence, this is the sentence as it was meant; a
     * stretch that lands on the wrong side shows up out of place.
     */
    fun fromRight(text: String, field: Field): String {
        val (bidi, order) = runs(text, field)
        return visible(order.reversed().joinToString("") { text.substring(bidi.getRunStart(it), bidi.getRunLimit(it)) })
    }

    /** The line as an English reader reads it, starting at the left edge. */
    fun fromLeft(text: String, field: Field): String {
        val (bidi, order) = runs(text, field)
        return visible(order.joinToString("") { text.substring(bidi.getRunStart(it), bidi.getRunLimit(it)) })
    }

    /** The shape drawn for the parenthesis at [index]: in a right-to-left stretch the mirrored one. */
    fun shape(text: String, index: Int, field: Field): Char {
        val c = text[index]
        val rtl = Bidi(text, field.flag).getLevelAt(index) % 2 == 1
        return if (!rtl) c else when (c) { '(' -> ')'; ')' -> '('; else -> c }
    }
}

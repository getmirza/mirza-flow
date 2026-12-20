package app.getmirza.keyboard.full

import com.anysoftkeyboard.api.KeyCodes

/** The idea box's text («نویسنده»): what the person types while it is open; the app's field is not touched. */
class MirzaIdeaBuffer {
    private val sb = StringBuilder()
    val text: String get() = sb.toString()

    fun clear() = sb.setLength(0)

    fun append(s: String) { sb.append(s) }

    /** A key code: true when the box took it (a letter, space, Enter, delete); a layout key is left to the keyboard. */
    fun key(code: Int, shifted: Boolean): Boolean {
        when {
            code == KeyCodes.DELETE -> if (sb.isNotEmpty()) sb.setLength(sb.offsetByCodePoints(sb.length, -1))
            code == KeyCodes.DELETE_WORD -> {
                var n = sb.length
                while (n > 0 && sb[n - 1].isWhitespace()) n--
                while (n > 0 && !sb[n - 1].isWhitespace()) n--
                sb.setLength(n)
            }
            code == KeyCodes.ENTER -> sb.append('\n')
            code > 0 -> {
                val c = String(Character.toChars(code))
                sb.append(if (shifted) c.uppercase() else c)
            }
            else -> return false
        }
        return true
    }
}

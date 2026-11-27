package app.getmirza.keyboard.full

/** Automatic capitals at the start of a sentence (owner, 27 Nov): for Latin letters only. */
object MirzaAutoCapital {
    /** True when the keys with these codes type Latin letters: only such a keyboard may shift by itself. */
    fun allowed(keyCodes: List<Int>): Boolean =
        keyCodes.any { it > 0 && Character.isLetter(it) && Character.UnicodeScript.of(it) == Character.UnicodeScript.LATIN }
}

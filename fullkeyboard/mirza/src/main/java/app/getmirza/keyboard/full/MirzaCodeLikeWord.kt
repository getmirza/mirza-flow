package app.getmirza.keyboard.full

/**
 * A word that is part of a code (a captcha, a coupon, an order number) is never auto-corrected (owner, 21 Dec 2026:
 * a captcha field turned the letters typed before its digits into an English word). Two signs: a digit key ends the
 * word, or a digit stands right before the word.
 */
internal object MirzaCodeLikeWord {
    /** [separator]: the code of the key that ends the word; [before]: the text before the word (may be null or unread). */
    fun skipsCorrection(separator: Int, before: CharSequence?): Boolean =
        Character.isDigit(separator) || (before?.lastOrNull()?.let { Character.isDigit(it) } == true)
}

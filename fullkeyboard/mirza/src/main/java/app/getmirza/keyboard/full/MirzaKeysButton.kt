package app.getmirza.keyboard.full

import android.content.Context
import android.view.HapticFeedbackConstants
import android.widget.ImageView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * The one sign for «back to the keys» on every page that covers them: the keyboard icon of the clipboard page (card 108:
 * the emoji page said «اب», the edit page «کیبورد», the Iranian texts «صفحه‌کلید», the clipboard showed the icon).
 */
object MirzaKeysButton {
    const val TAG = "keys"
    val NAME: String get() = tr("صفحه‌کلید", "Keyboard")

    fun make(context: Context, palette: TopBarPalette, name: String = NAME, onKeys: () -> Unit): ImageView = ImageView(context).apply {
        setImageResource(DictR.drawable.sol_keyboard)
        setColorFilter(palette.icon)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val pad = context.dp(12)
        setPadding(pad, pad, pad, pad)
        contentDescription = name
        tag = TAG
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onKeys()
        }
    }
}

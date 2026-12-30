package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * The person's own private mode, said where its effect is felt (owner, 30 Dec 2026: someone had it on without knowing
 * and thought the clipboard was broken): one line with «خاموش کن», in the top bar and on the clipboard page.
 */
object MirzaPrivateBar {
    const val ROW_TAG = "private_row"
    const val PAGE_TAG = "private_page_row"
    const val EVENT = "keyboard_private_mode"

    val TEXT get() = tr("حالت خصوصی روشن است؛ کپی‌ها نگه داشته نمی‌شوند", "Private mode is on; copies are not kept")
    /** The field asks for it (a password, a code, a private browser tab): nothing here can turn it off. */
    val FIELD_TEXT get() = tr("در این کادر، کپی‌ها نگه داشته نمی‌شوند", "Copies are not kept in this field")
    val TURN_OFF get() = tr("خاموش کن", "Turn off")
    /** What was copied before stays out: the person has to copy it again. */
    val TURNED_OFF get() = tr("حالت خصوصی خاموش شد؛ متن را دوباره کپی کنید", "Private mode is off; copy the text again")

    /** The line; [onOff] null: words only; else what the [button] at its end does. */
    fun row(context: Context, palette: TopBarPalette, text: String, rowTag: String, button: String = TURN_OFF, second: String? = null, onSecond: (() -> Unit)? = null, onOff: (() -> Unit)?): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(palette.background)
        setPadding(0, 0, context.dp(6), 0)
        tag = rowTag
        addView(TextView(context).apply {
            this.text = text
            textSize = 13f
            maxLines = 2
            includeFontPadding = false
            setLineSpacing(0f, 0.85f) // two lines fit the bar's height
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(palette.icon)
            setPadding(context.dp(10), 0, context.dp(6), 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        if (second != null && onSecond != null) addView(TextView(context).apply {
            this.text = second
            textSize = 12f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(palette.icon)
            setPadding(context.dp(8), 0, context.dp(8), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onSecond()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
        if (onOff != null) addView(TextView(context).apply {
            this.text = button
            textSize = 13f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(palette.accent)
            setPadding(context.dp(12), 0, context.dp(12), 0)
            background = GradientDrawable().apply {
                cornerRadius = context.dp(18).toFloat()
                setStroke(context.dp(1), palette.accent)
                setColor(palette.background)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onOff()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
    }

    /** Only the switch and where it was tapped; sent while private mode is off (before it starts, after it ends). */
    fun report(on: Boolean, source: String) = Monitoring.event(EVENT, mapOf("on" to on, "source" to source))
}

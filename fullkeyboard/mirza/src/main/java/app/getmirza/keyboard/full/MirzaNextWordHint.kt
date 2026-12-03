package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * Hamidi, 2 Dec: "sometimes a word appears on the keyboard, what is it?". The first time a word from the next-word
 * model shows on the strip on this phone, a small bubble above the strip says what it is, for [SHOW_MS]; once per
 * phone. It never takes the suggestions' place (coordinator, 2 Dec): they stay visible and tappable under it, and a
 * tap anywhere closes it.
 */
object MirzaNextWordHint {
    const val SHOW_MS = 3_000L
    private const val PREFS = "mirza_hints"
    private const val KEY = "next_word_hint_shown"

    val TEXT: String get() = tr("پیشنهاد واژه‌ی بعدی؛ بزنید تا نوشته شود", "Next-word suggestion; tap to write it")

    fun shown(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    fun markShown(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()

    /**
     * The bubble above [strip], pointing at the strip's first suggestion at [firstX] (px from the strip's left).
     * Not focusable and closed by any touch outside it, which still reaches the keys and the strip.
     */
    fun showBubble(strip: View, firstX: Int, background: Int, textColor: Int): PopupWindow? {
        if (strip.windowToken == null) return null
        val context = strip.context
        val label = TextView(context).apply {
            text = TEXT
            textSize = 13f
            setTextColor(textColor)
            setPadding(context.dp(12), context.dp(6), context.dp(12), context.dp(6))
            textDirection = View.TEXT_DIRECTION_RTL
            this.background = GradientDrawable().apply { setColor(background); cornerRadius = context.dp(12).toFloat() }
            elevation = context.dp(4).toFloat()
        }
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val popup = PopupWindow(label, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            isOutsideTouchable = true
            isTouchable = true
            setTouchInterceptor { _, _ -> dismiss(); false }
        }
        val at = IntArray(2).also { strip.getLocationInWindow(it) }
        val x = (at[0] + firstX - label.measuredWidth / 2).coerceIn(0, (strip.rootView.width - label.measuredWidth).coerceAtLeast(0))
        val y = (at[1] - label.measuredHeight - context.dp(4)).coerceAtLeast(0)
        runCatching { popup.showAtLocation(strip, Gravity.TOP or Gravity.START, x, y) }.onFailure { return null }
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { if (popup.isShowing) popup.dismiss() } }, SHOW_MS)
        return popup
    }

    fun resetForTests(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}

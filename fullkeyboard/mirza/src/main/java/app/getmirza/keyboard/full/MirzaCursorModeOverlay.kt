package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import app.getmirza.qalam.dp

/**
 * Samsung's cursor mode (owner, 10 Dec 2026, card «کلید فاصله مثل سامسونگ»): while a space-bar slide moves the cursor,
 * the keys fade and «کنترل مکان‌نما» shows over them, so the person sees the keys type nothing now. The label takes no
 * touch; the keys keep the slide's touch. Nothing runs on normal typing.
 */
class MirzaCursorModeOverlay(context: Context, palette: TopBarPalette) {
    private var dimmed: View? = null

    val view: TextView = TextView(context).apply {
        tag = TAG
        text = LABEL
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.icon)
        gravity = Gravity.CENTER
        val hPad = context.dp(20)
        val vPad = context.dp(8)
        setPadding(hPad, vPad, hPad, vPad)
        background = GradientDrawable().apply {
            cornerRadius = 20f * context.resources.displayMetrics.density
            setColor(palette.pill)
            setStroke(context.dp(1), palette.border)
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = hide()
        })
    }

    /** The cursor slide started: [keys] fade and the label shows. */
    fun show(keys: View?) {
        if (dimmed !== keys) dimmed?.alpha = 1f
        dimmed = keys
        keys?.animate()?.cancel()
        keys?.animate()?.alpha(KEYS_ALPHA)?.setDuration(FADE_MS)?.start()
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
    }

    /** The slide ended, or the keyboard closed: the keys come back at once and the label goes. */
    fun hide() {
        dimmed?.animate()?.cancel()
        dimmed?.alpha = 1f
        dimmed = null
        view.animate().cancel()
        view.visibility = View.GONE
    }

    companion object {
        const val TAG = "mirza_cursor_mode_label"
        val LABEL get() = tr("کنترل مکان‌نما", "Cursor control")
        const val KEYS_ALPHA = 0.25f
        const val FADE_MS = 120L
    }
}

package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import app.getmirza.qalam.dp

/**
 * Samsung-style floating language pill shown above the space bar while sliding it sideways to switch languages
 * (owner, 5 Dec 2026). Lightweight overlay inside the keyboard shell (no PopupWindow), zero cost on normal typing.
 */
class MirzaSpaceLanguagePill(context: Context, palette: TopBarPalette) {
    private val density = context.resources.displayMetrics.density
    private val decel = DecelerateInterpolator()
    private val hideRunnable = Runnable { fadeOut() }

    private val currentLabel = makeLabel(context, palette)
    private val exitingLabel = makeLabel(context, palette).apply { visibility = View.GONE }

    val view: FrameLayout = FrameLayout(context).apply {
        tag = TAG
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        clipChildren = true
        clipToPadding = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        minimumWidth = context.dp(120)
        minimumHeight = context.dp(42)
        val hPad = context.dp(22)
        val vPad = context.dp(8)
        setPadding(hPad, vPad, hPad, vPad)
        elevation = 6f * density
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 22f * density
            setColor(palette.pill)
            setStroke(context.dp(1), palette.border)
        }
        addView(
            exitingLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        addView(
            currentLabel,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            ),
        )
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = hideNow()
        })
    }

    /** Current language text shown in the pill (for tests). */
    val shownText: CharSequence get() = currentLabel.text

    fun setTypeface(typeface: Typeface?) {
        val tf = typeface ?: Typeface.DEFAULT_BOLD
        currentLabel.typeface = tf
        exitingLabel.typeface = tf
    }

    /**
     * Shows the pill above the space bar and animates the language name sliding in the direction of the swipe
     * ([movedRight] = true for a rightward swipe, false for leftward).
     */
    fun show(from: CharSequence?, to: CharSequence, movedRight: Boolean, anchorBottomPx: Int) {
        if (to.isEmpty()) return
        view.removeCallbacks(hideRunnable)
        view.animate().cancel()
        currentLabel.animate().cancel()
        exitingLabel.animate().cancel()

        val lp = view.layoutParams as? FrameLayout.LayoutParams
        if (lp != null && lp.bottomMargin != anchorBottomPx) {
            lp.bottomMargin = anchorBottomPx
            view.layoutParams = lp
        }

        val wasHidden = view.visibility != View.VISIBLE || view.alpha < 0.1f
        view.visibility = View.VISIBLE
        if (wasHidden) {
            view.alpha = 0f
            view.scaleX = 0.92f
            view.scaleY = 0.92f
            view.translationY = 8f * density
            view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(POP_IN_MS)
                .setInterpolator(decel)
                .start()
        } else {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationY = 0f
        }

        val sameWhileVisible = !wasHidden && from == to
        if (sameWhileVisible) {
            exitingLabel.visibility = View.GONE
            currentLabel.text = to
            currentLabel.alpha = 1f
            currentLabel.translationX = 0f
            return
        }

        val slidePx = 28f * density
        if (!from.isNullOrEmpty() && from != to) {
            exitingLabel.text = from
            exitingLabel.visibility = View.VISIBLE
            exitingLabel.alpha = 1f
            exitingLabel.translationX = 0f
            exitingLabel.animate()
                .translationX(if (movedRight) slidePx else -slidePx)
                .alpha(0f)
                .setDuration(LABEL_SLIDE_MS)
                .setInterpolator(decel)
                .withEndAction { exitingLabel.visibility = View.GONE }
                .start()
        } else {
            exitingLabel.visibility = View.GONE
        }

        currentLabel.text = to
        currentLabel.alpha = 0f
        currentLabel.translationX = if (movedRight) -slidePx else slidePx
        currentLabel.animate()
            .translationX(0f)
            .alpha(1f)
            .setDuration(LABEL_SLIDE_MS)
            .setInterpolator(decel)
            .start()
    }

    /** Finger lifted from the space bar: hold briefly so fast flicks remain legible, then fade out smoothly. */
    fun release() {
        if (view.visibility != View.VISIBLE) return
        view.removeCallbacks(hideRunnable)
        view.postDelayed(hideRunnable, RELEASE_HOLD_MS)
    }

    /** Keyboard hidden or rebuilt: clear immediately with no dangling callbacks. */
    fun hideNow() {
        view.removeCallbacks(hideRunnable)
        view.animate().cancel()
        currentLabel.animate().cancel()
        exitingLabel.animate().cancel()
        exitingLabel.visibility = View.GONE
        view.visibility = View.GONE
    }

    private fun fadeOut() {
        if (view.visibility != View.VISIBLE) return
        view.animate()
            .alpha(0f)
            .translationY(6f * density)
            .setDuration(FADE_OUT_MS)
            .setInterpolator(decel)
            .withEndAction {
                view.visibility = View.GONE
                view.translationY = 0f
            }
            .start()
    }

    private fun makeLabel(context: Context, palette: TopBarPalette): TextView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(palette.icon)
        gravity = Gravity.CENTER
        maxLines = 1
        maxWidth = context.dp(200)
        ellipsize = TextUtils.TruncateAt.END
    }

    companion object {
        const val TAG = "mirza_space_language_pill"
        const val POP_IN_MS = 130L
        const val LABEL_SLIDE_MS = 160L
        const val RELEASE_HOLD_MS = 240L
        const val FADE_OUT_MS = 160L
    }
}

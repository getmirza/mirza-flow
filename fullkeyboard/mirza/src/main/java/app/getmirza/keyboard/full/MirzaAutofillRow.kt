package app.getmirza.keyboard.full

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.tr

/**
 * The suggestions of the person's own password manager (Android inline autofill), as one row over the top bar. The
 * system draws each chip: the keyboard cannot read what is in it, and keeps none of it. «×» gives the bar back.
 */
class MirzaAutofillRow(
    context: Context,
    palette: TopBarPalette,
    private val onPick: () -> Unit,
    private val onClose: () -> Unit,
) {
    private val chips = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    val view: View = LinearLayout(context).apply {
        visibility = View.GONE
        isClickable = true // a tap between the chips must not reach the bar under the row
        setBackgroundColor(palette.background)
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        }
        addView(scroll, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        val side = (40 * context.resources.displayMetrics.density).toInt()
        addView(
            TextView(context).apply {
                text = "×"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(palette.icon)
                contentDescription = tr("بستن پیشنهاد رمز", "Close password suggestions")
                tag = CLOSE_TAG
                setOnClickListener { clear(); onClose() }
            },
            LinearLayout.LayoutParams(side, LinearLayout.LayoutParams.MATCH_PARENT),
        )
    }

    /** A new answer replaces the chips; [clear] then [add] for each. */
    fun add(chip: View, order: Int) {
        chip.setOnClickListener { clear(); onPick() }
        chip.setTag(app.getmirza.keyboard.R.id.mirza_autofill_order, order)
        val before = (0 until chips.childCount).count { chips.getChildAt(it).getTag(app.getmirza.keyboard.R.id.mirza_autofill_order) as Int <= order }
        chips.addView(chip, before)
        view.visibility = View.VISIBLE
    }

    fun clear() {
        chips.removeAllViews()
        view.visibility = View.GONE
    }

    companion object {
        const val CLOSE_TAG = "mirza_autofill_close"
    }
}

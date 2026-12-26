package app.getmirza.keyboard.full

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.tr

/** Offers from [MirzaVault] as one row over the top bar: fill what is kept, or keep what was just written. */
class MirzaVaultRow(context: Context, private val palette: TopBarPalette) {
    private val density = context.resources.displayMetrics.density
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
        addView(
            TextView(context).apply {
                text = "×"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(palette.icon)
                contentDescription = tr("بستن پیشنهاد", "Close the suggestion")
                tag = CLOSE_TAG
                setOnClickListener { hide(); closed() }
            },
            LinearLayout.LayoutParams((40 * density).toInt(), LinearLayout.LayoutParams.MATCH_PARENT),
        )
    }

    /** Told when the person closes the row with «×»: an offer closed is not made again. */
    var closed: () -> Unit = {}

    /** The words on the chips now shown (tests read them). */
    val shown: List<String>
        get() = if (view.visibility == View.VISIBLE) (0 until chips.childCount).map { (chips.getChildAt(it) as TextView).text.toString() } else emptyList()

    fun tap(at: Int) {
        chips.getChildAt(at)?.performClick()
    }

    fun show(offers: List<Pair<String, () -> Unit>>) {
        chips.removeAllViews()
        for ((words, act) in offers) {
            chips.addView(
                TextView(chips.context).apply {
                    text = words
                    textSize = 14f
                    maxLines = 1
                    gravity = Gravity.CENTER
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                    setTextColor(palette.icon)
                    setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
                    setOnClickListener { hide(); act() }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT),
            )
        }
        view.visibility = if (offers.isEmpty()) View.GONE else View.VISIBLE
    }

    fun hide() {
        chips.removeAllViews()
        view.visibility = View.GONE
    }

    companion object {
        const val CLOSE_TAG = "mirza_vault_close"
    }
}

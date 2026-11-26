package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * The page under the bar while the «میرزا» row offers a rewrite (V4, spec ص۵: the new text beside the original, and
 * the person chooses). Read only: «بگذار» and «نه» are in the bar. Shown in the keys' frame, as the emoji page is.
 */
class MirzaRewritePanel(private val context: Context, private val palette: TopBarPalette) {
    private val proposalLabel = label()
    private val proposalText = body(16f, palette.icon)
    private val originalText = body(14f, palette.icon).apply { alpha = 0.7f }

    val view: ScrollView = ScrollView(context).apply {
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(context.dp(16), context.dp(10), context.dp(16), context.dp(10))
            addView(proposalLabel)
            addView(proposalText)
            addView(label().apply { text = tr("متن شما", "Your text") })
            addView(originalText)
        })
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    /** Shows [proposal] (made in [style]) above [original], at [height] px with [bottomInset] for the navigation bar. */
    fun show(style: MirzaRewrite, proposal: String?, original: String, height: Int, bottomInset: Int) {
        proposalLabel.text = tr("پیشنهاد میرزا · ${style.label}", "Mirza's proposal · ${style.label}")
        proposalLabel.visibility = if (proposal == null) View.GONE else View.VISIBLE
        proposalText.visibility = proposalLabel.visibility
        proposalText.text = proposal
        originalText.text = original
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(0, 0, 0, bottomInset)
        view.scrollTo(0, 0)
        view.visibility = View.VISIBLE
    }

    fun hide() {
        view.visibility = View.GONE
        proposalText.text = ""
        originalText.text = "" // the person's text is not kept in a hidden view
    }

    private fun label() = TextView(context).apply {
        textSize = 12f
        setTextColor(palette.accent)
        setPadding(0, context.dp(6), 0, context.dp(2))
    }

    private fun body(size: Float, color: Int) = TextView(context).apply {
        textSize = size
        setTextColor(color)
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        setTextIsSelectable(false)
    }
}

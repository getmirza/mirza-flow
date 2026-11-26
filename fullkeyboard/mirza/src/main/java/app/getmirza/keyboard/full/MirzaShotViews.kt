package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/** What a tap on a screenshot row or chip asks for (spec ک۵–ک۷). */
enum class ShotAction { ALLOW, NOT_NOW, SEND, CROP }

/**
 * The screenshot chip's row in the top bar (spec ک۵), where the copied-text chip sits: close on the left, then a pill
 * «عکس صفحه» that sends the screenshot, and a crop button.
 */
class MirzaShotChipView(context: Context, palette: TopBarPalette, private val onAction: (ShotAction) -> Unit, private val onClose: () -> Unit) {
    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setStroke(context.dp(1), palette.border)
            setColor(palette.background)
        }
        isClickable = true
        contentDescription = tr("فرستادن عکس صفحه", "Send screenshot")
        setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(ShotAction.SEND) }
        addView(ImageView(context).apply { setImageResource(DictR.drawable.sol_gallery); setColorFilter(palette.accent) }, LinearLayout.LayoutParams(context.dp(18), context.dp(18)).apply { marginEnd = context.dp(8) })
        addView(TextView(context).apply { text = tr("عکس صفحه", "Screenshot"); textSize = 14f; setTextColor(palette.icon) })
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(icon(context, DictR.drawable.sol_close, palette.icon, tr("بستن", "Close")) { onClose() }, LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)).apply { marginEnd = context.dp(8) })
                addView(icon(context, DictR.drawable.sol_crop, palette.icon, tr("بریدن و فرستادن", "Crop and send")) { onAction(ShotAction.CROP) }, LinearLayout.LayoutParams(context.dp(40), context.dp(36)))
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
        )
    }

    /** Performs the pill's tap (tests). */
    fun tapPill() = pill.performClick()

    companion object {
        fun icon(context: Context, res: Int, tint: Int, description: String, onClick: () -> Unit) = ImageView(context).apply {
            setImageResource(res)
            setColorFilter(tint)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = description
            isClickable = true
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onClick() }
        }
    }
}

/**
 * The screenshot card at the top of the clipboard page (spec ک۵): the newest screenshot with «فرستادن» and «بریدن»,
 * or, before image access was ever asked, one plain offer with «اجازه» and «نه، ممنون».
 */
object MirzaShotCard {
    const val TAG = "shot"
    const val TAG_ASK = "shot-ask"

    fun build(context: Context, palette: TopBarPalette, shots: MirzaShots, row: MirzaShots.PageRow, onAction: (ShotAction, Shot?) -> Unit): View? = when (row) {
        MirzaShots.PageRow.None -> null
        MirzaShots.PageRow.Ask -> card(context, palette, TAG_ASK).apply {
            addView(TextView(context).apply {
                text = tr("عکس صفحهٔ تازه را هم این‌جا ببینید و با یک ضربه بفرستید.", "See your newest screenshot here too and send it with one tap.")
                textSize = 13f
                setTextColor(palette.icon)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(buttons(context, palette, listOf(
                Triple(tr("اجازه", "Allow"), "allow") { onAction(ShotAction.ALLOW, null) },
                Triple(tr("نه، ممنون", "No, thanks"), "not-now") { onAction(ShotAction.NOT_NOW, null) },
            )))
        }
        is MirzaShots.PageRow.Newest -> card(context, palette, TAG).apply {
            val shot = row.shot
            isClickable = true
            contentDescription = tr("فرستادن عکس صفحه", "Send screenshot")
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(ShotAction.SEND, shot) }
            val picture = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(palette.border)
                tag = "thumb"
            }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(picture, LinearLayout.LayoutParams(context.dp(64), context.dp(96)).apply { marginEnd = context.dp(10) })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(context).apply { text = tr("عکس صفحهٔ تازه", "Newest screenshot"); textSize = 14f; setTextColor(palette.icon) })
                    addView(buttons(context, palette, listOf(
                        Triple(tr("فرستادن", "Send"), "send") { onAction(ShotAction.SEND, shot) },
                        Triple(tr("بریدن", "Crop"), "crop") { onAction(ShotAction.CROP, shot) },
                    )))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            shots.thumbnail(shot, context.dp(96)) { bitmap -> if (bitmap != null) picture.setImageBitmap(bitmap) }
        }
    }

    private fun card(context: Context, palette: TopBarPalette, tag: String) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        this.tag = tag
        background = GradientDrawable().apply { cornerRadius = context.dp(12).toFloat(); setStroke(context.dp(1), palette.border) }
        setPadding(context.dp(10), context.dp(8), context.dp(10), context.dp(8))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) }
    }

    private fun buttons(context: Context, palette: TopBarPalette, items: List<Triple<String, String, () -> Unit>>) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(0, context.dp(6), 0, 0)
        for ((label, tag, action) in items) addView(TextView(context).apply {
            text = label
            this.tag = tag
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(palette.accent)
            setPadding(context.dp(12), 0, context.dp(12), 0)
            background = GradientDrawable().apply { cornerRadius = context.dp(12).toFloat(); setStroke(context.dp(1), palette.border) }
            isClickable = true
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); action() }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(30)).apply { marginEnd = context.dp(6) })
    }
}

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
 * The screenshot's tile, the first on the clipboard page (spec ک۵; owner, 27 Nov: a picture tile like the others, not a
 * big card): the newest screenshot as a picture, a tap sends it and a long press offers «بریدن» ([onMenu]); or, before
 * image access was ever asked, one small tile with «اجازه» and «نه».
 */
object MirzaShotCard {
    const val TAG = "shot"
    const val TAG_ASK = "shot-ask"

    fun build(context: Context, palette: TopBarPalette, shots: MirzaShots, row: MirzaShots.PageRow, onMenu: (Shot) -> Unit, onAction: (ShotAction, Shot?) -> Unit): View? = when (row) {
        MirzaShots.PageRow.None -> null
        MirzaShots.PageRow.Ask -> LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            tag = TAG_ASK
            background = outline(context, palette)
            setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
            minimumHeight = context.dp(MirzaClipboardPanel.TILE_DP)
            addView(TextView(context).apply {
                text = tr("عکس صفحهٔ تازه هم این‌جا بیاید؟", "Show your newest screenshot here too?")
                textSize = 12f
                setTextColor(palette.icon)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                for ((label, name, tag, action) in listOf(
                    Choice(tr("اجازه", "Allow"), tr("اجازهٔ دیدن عکس صفحه", "Allow screenshots"), "allow", ShotAction.ALLOW),
                    Choice(tr("نه", "No"), tr("نه، ممنون", "No, thanks"), "not-now", ShotAction.NOT_NOW),
                )) addView(TextView(context).apply {
                    text = label
                    contentDescription = name
                    this.tag = tag
                    textSize = 13f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(palette.accent)
                    background = outline(context, palette)
                    isClickable = true
                    setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(action, null) }
                }, LinearLayout.LayoutParams(0, context.dp(30), 1f).apply { if (tag == "not-now") marginStart = context.dp(6) })
            })
        }
        is MirzaShots.PageRow.Newest -> android.widget.FrameLayout(context).apply {
            val shot = row.shot
            tag = TAG
            background = outline(context, palette)
            clipToOutline = true
            isClickable = true
            contentDescription = tr("فرستادن عکس صفحه", "Send screenshot")
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(ShotAction.SEND, shot) }
            setOnLongClickListener { it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onMenu(shot); true }
            // The screen reader's own way to «بریدن», without a long press.
            androidx.core.view.ViewCompat.addAccessibilityAction(this, tr("بریدن", "Crop")) { _, _ -> onAction(ShotAction.CROP, shot); true }
            val picture = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(palette.border)
                tag = "thumb"
            }
            addView(picture, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, context.dp(MirzaClipboardPanel.TILE_DP)))
            shots.thumbnail(shot, context.dp(160)) { bitmap -> if (bitmap != null) picture.setImageBitmap(bitmap) }
        }
    }

    private data class Choice(val label: String, val name: String, val tag: String, val action: ShotAction)

    private fun outline(context: Context, palette: TopBarPalette) =
        GradientDrawable().apply { cornerRadius = context.dp(12).toFloat(); setStroke(context.dp(1), palette.border) }
}

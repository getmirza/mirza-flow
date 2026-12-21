package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.keyboard.R as KbR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/** What a tap on a screenshot row or chip asks for (spec ک۵–ک۷). */
enum class ShotAction {
    ALLOW, NOT_NOW, SEND, CROP,
    /** The bookmark on a screenshot tile (owner, 28 Nov): the clipboard page keeps it; the page handles it itself. */
    PIN,
}

/**
 * The screenshot chip's row in the top bar (spec ک۵), where the copied-text chip sits: close on the left, then a pill
 * with the screenshot's own small picture and «عکس صفحه» that sends it (owner, 28 Nov, from Samsung's bar: "a thin
 * card with a thumbnail of the picture looks much better"), and a crop button.
 */
class MirzaShotChipView(context: Context, private val palette: TopBarPalette, private val onAction: (ShotAction) -> Unit, private val onClose: () -> Unit) {
    /** The screenshot's picture; the gallery sign until it is read, or when it cannot be. */
    private val thumb = ImageView(context).apply {
        tag = "chip-thumb"
        scaleType = ImageView.ScaleType.CENTER_CROP
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, context.dp(5).toFloat())
        }
        clipToOutline = true
        gallery()
    }
    private var thumbOf: String? = null

    private fun ImageView.gallery() {
        setImageResource(DictR.drawable.sol_gallery)
        setColorFilter(palette.accent)
        scaleType = ImageView.ScaleType.CENTER
    }

    /** Shows [shot]'s picture, read once per screenshot off the main thread. */
    fun show(shot: Shot, shots: MirzaShots) {
        if (thumbOf == shot.uri) return
        thumbOf = shot.uri
        thumb.gallery()
        shots.thumbnail(shot, thumb.context.dp(THUMB_W_DP * 2)) { bitmap ->
            if (bitmap == null || thumbOf != shot.uri) return@thumbnail
            thumb.clearColorFilter()
            thumb.scaleType = ImageView.ScaleType.CENTER_CROP
            thumb.setImageBitmap(bitmap)
        }
    }

    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPaddingRelative(context.dp(5), 0, context.dp(12), 0) // the picture near the pill's start edge
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setStroke(context.dp(1), palette.border)
            setColor(palette.background)
        }
        isClickable = true
        contentDescription = tr("فرستادن عکس صفحه", "Send screenshot")
        setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(ShotAction.SEND) }
        addView(thumb, LinearLayout.LayoutParams(context.dp(THUMB_W_DP), context.dp(26)).apply { marginEnd = context.dp(8) })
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
        private const val THUMB_W_DP = 34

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
 * The screenshot's tile on the clipboard page (spec ک۵; owner, 27 Nov: a picture tile like the others, not a big card;
 * owner, 28 Nov: as large as the others, among them by time): the newest screenshot as a [picture] tile, a long press
 * offers «بریدن» ([onMenu]); or, before image access was ever asked, one small tile with «اجازه» and «نه».
 */
object MirzaShotCard {
    const val TAG = "shot"
    const val TAG_ASK = "shot-ask"
    const val TAG_ASK_AGAIN = "shot-ask-again"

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
                text = tr("عکس صفحه‌ی تازه هم این‌جا بیاید؟", "Show your newest screenshot here too?")
                textSize = 12f
                setTextColor(palette.icon)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                for ((label, name, tag, action) in listOf(
                    Choice(tr("اجازه", "Allow"), tr("اجازه‌ی دیدن عکس صفحه", "Allow screenshots"), "allow", ShotAction.ALLOW),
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
        // After «نه» or «selected photos only» (owner, 1 Dec: screenshots never showed and nothing said why).
        MirzaShots.PageRow.AskAgain -> LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            tag = TAG_ASK_AGAIN
            background = outline(context, palette)
            setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
            minimumHeight = context.dp(MirzaClipboardPanel.TILE_DP)
            contentDescription = tr("اجازه‌ی دیدن اسکرین‌شات‌ها", "Allow screenshots")
            isClickable = true
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(ShotAction.ALLOW, null) }
            addView(TextView(context).apply {
                text = tr("برای دیدن اسکرین‌شات‌ها اینجا بزنید و اجازه بدهید.", "Tap here and allow access to see your screenshots.")
                textSize = 12f
                setTextColor(palette.icon)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            })
        }
        is MirzaShots.PageRow.Newest -> picture(
            context, palette, shots, row.shot, pinned = false,
            onLong = { onMenu(row.shot) },
        ) { action -> onAction(action, row.shot) }.apply { tag = TAG }
    }

    /**
     * A picture tile (owner, 28 Nov: three ways): a tap on the tile sends the whole picture; the pencil opens it to crop
     * («ویرایش»); the bookmark keeps it on the page, or lets a kept one go. [onAction] gets SEND, CROP or PIN.
     */
    fun picture(
        context: Context,
        palette: TopBarPalette,
        shots: MirzaShots,
        shot: Shot,
        pinned: Boolean,
        /** False in select mode: a tap there only selects, so the tile shows no buttons (alpha74). */
        buttons: Boolean = true,
        onLong: () -> Unit,
        onAction: (ShotAction) -> Unit,
    ): View = android.widget.FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = context.dp(12).toFloat()
            setStroke(context.dp(1), if (pinned) palette.accent else palette.border)
        }
        clipToOutline = true
        isClickable = true
        contentDescription = tr("فرستادن عکس صفحه", "Send screenshot")
        setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(ShotAction.SEND) }
        setOnLongClickListener { it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLong(); true }
        // The screen reader's own way to «بریدن», without a long press.
        androidx.core.view.ViewCompat.addAccessibilityAction(this, tr("بریدن", "Crop")) { _, _ -> onAction(ShotAction.CROP); true }
        val picture = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(palette.border)
            tag = "thumb"
        }
        addView(picture, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        shots.thumbnail(shot, context.dp(160)) { bitmap -> if (bitmap != null) picture.setImageBitmap(bitmap) }
        // The two small buttons in the tile's bottom corner, each on a dark disc so it shows on any picture.
        val corner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(context.dp(4), 0, context.dp(4), context.dp(4))
        }
        fun disc(res: Int, tint: Int, name: String, tag: String, action: ShotAction) = ImageView(context).apply {
            setImageResource(res)
            setColorFilter(tint)
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
            contentDescription = name
            this.tag = tag
            isClickable = true
            setOnClickListener { it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); onAction(action) }
        }
        corner.addView(disc(DictR.drawable.sol_pencil, Color.WHITE, tr("ویرایش", "Edit"), "edit", ShotAction.CROP), LinearLayout.LayoutParams(context.dp(DISC_DP), context.dp(DISC_DP)))
        corner.addView(
            disc(KbR.drawable.mirza_pushpin, if (pinned) palette.accent else Color.WHITE, if (pinned) tr("برداشتن سنجاق", "Unpin") else tr("سنجاق", "Pin"), "mark", ShotAction.PIN),
            LinearLayout.LayoutParams(context.dp(DISC_DP), context.dp(DISC_DP)).apply { marginStart = context.dp(6) },
        )
        if (buttons) addView(corner, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
    }

    /** The tile's two buttons: small, but a finger's room apart. */
    private const val DISC_DP = 30

    private data class Choice(val label: String, val name: String, val tag: String, val action: ShotAction)

    private fun outline(context: Context, palette: TopBarPalette) =
        GradientDrawable().apply { cornerRadius = context.dp(12).toFloat(); setStroke(context.dp(1), palette.border) }
}

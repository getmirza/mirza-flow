package app.getmirza.qalam

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applySelected
import app.getmirza.qalam.UiStyle.applyTone
import app.getmirza.qalam.UiStyle.applyType

/*
 * The building blocks every page is made of: header, card, buttons, chips, text. A page builds itself
 * only from these, so all pages share one look, and a change to the look is made here once.
 * Colours, sizes and type come from MirzaTokens.
 */

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(value: Int) = UiStyle.px(this, value)

/** A line of text in one of the design's styles. */
fun Context.text(value: CharSequence, style: MirzaTokens.TextStyle = MirzaTokens.Type.body2, color: Int = MirzaTokens.textPrimary) =
    TextView(this).apply {
        text = value
        applyType(style)
        setTextColor(color)
        textDirection = View.TEXT_DIRECTION_ANY_RTL
    }

/** One line that is cut with "…" when it is too long. */
fun TextView.singleLine(): TextView = apply {
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
}

/** The 56 dp page header: the page title, and on the other side whatever [end] holds (a chip or a button). */
fun Context.pageHeader(title: String, end: View? = null) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = dp(MirzaTokens.Size.HEADER)
    addView(text(title, MirzaTokens.Type.h4), LinearLayout.LayoutParams(0, WRAP, 1f))
    if (end != null) addView(end)
}

/** A page that scrolls: 16 dp on the sides, with room at the bottom so the last card clears the record button. */
fun Context.scrollPage(build: LinearLayout.() -> Unit): ScrollView {
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(MirzaTokens.Size.SCREEN_PADDING)
        setPadding(pad, 0, pad, dp(BOTTOM_ROOM_DP))
        build()
    }
    return ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
        isFocusableInTouchMode = true // a text field on the page does not grab the keyboard when the page opens
        addView(column)
    }
}

/** Space left under a page's last card for the record button that rises above the bottom menu. */
private const val BOTTOM_ROOM_DP = 40

/** A card: white (or dark paper), radius 16, padding 16, 12 dp below it. */
fun Context.card(padV: Int = MirzaTokens.Size.CARD_PADDING, build: LinearLayout.() -> Unit = {}) = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
    elevation = dp(MirzaTokens.CARD_ELEVATION_DP).toFloat()
    val pad = dp(MirzaTokens.Size.CARD_PADDING)
    setPadding(pad, dp(padV), pad, dp(padV))
    layoutParams = cardParams()
    build()
}

fun Context.cardParams() = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(MirzaTokens.Size.CARD_GAP) }

/** The title line inside a card, with an optional link-like action at its end ("همه"). */
fun Context.cardTitle(title: String, action: String? = null, onAction: (() -> Unit)? = null) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = dp(40)
    addView(text(title, MirzaTokens.Type.h6), LinearLayout.LayoutParams(0, WRAP, 1f))
    if (action != null) addView(textButton(action) { onAction?.invoke() })
}

/** The main button of a card or page: navy fill, 48 dp. */
fun Context.primaryButton(label: String, icon: Icon? = null, onClick: () -> Unit) = TextView(this).apply {
    text = label
    applyType(MirzaTokens.Type.button)
    setTextColor(UiStyle.onFilled())
    background = UiStyle.filledBg(this@primaryButton)
    gravity = Gravity.CENTER
    minHeight = dp(MirzaTokens.Size.BUTTON_LARGE)
    setPadding(dp(16), 0, dp(16), 0)
    isClickable = true
    isFocusable = true
    if (icon != null) startIcon(icon, MirzaTokens.onInk)
    setOnClickListener { onClick() }
}

/** A second-rank button: thin outline, 48 dp. */
fun Context.secondaryButton(label: String, icon: Icon? = null, onClick: () -> Unit) = TextView(this).apply {
    text = label
    applyType(MirzaTokens.Type.button)
    setTextColor(MirzaTokens.textPrimary)
    background = UiStyle.outlinedBg(this@secondaryButton)
    gravity = Gravity.CENTER
    minHeight = dp(MirzaTokens.Size.BUTTON_LARGE)
    setPadding(dp(16), 0, dp(16), 0)
    isClickable = true
    isFocusable = true
    if (icon != null) startIcon(icon, MirzaTokens.textPrimary)
    setOnClickListener { onClick() }
}

/** A button that reads like a link: blue text, no box. */
fun Context.textButton(label: String, onClick: () -> Unit) = TextView(this).apply {
    text = label
    applyType(MirzaTokens.Type.subtitle2)
    setTextColor(MirzaTokens.Accent.primary)
    gravity = Gravity.CENTER
    minHeight = dp(40)
    minWidth = dp(48)
    setPadding(dp(8), 0, dp(8), 0)
    background = pressable(this@textButton)
    isClickable = true
    setOnClickListener { onClick() }
}

/** A small coloured label: "آماده"، "٪۴۰"، "خطا". */
fun Context.chip(label: String, tone: Tone) = TextView(this).apply {
    text = label
    applyTone(tone)
}

/** A filter chip; the chosen one is navy. */
fun Context.choiceChip(label: String, selected: Boolean, onClick: () -> Unit) = TextView(this).apply {
    text = label
    applySelected(selected)
    gravity = Gravity.CENTER
    minHeight = dp(32)
    setPadding(dp(12), 0, dp(12), 0)
    isClickable = true
    setOnClickListener { onClick() }
}

/** A round icon button of 40 dp (header actions). */
fun Context.iconButton(icon: Icon, description: String, tint: Int = MirzaTokens.textPrimary, onClick: () -> Unit) =
    IconView(this, icon, tint).apply {
        contentDescription = description
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        val pad = dp(8)
        setPadding(pad, pad, pad, pad)
        background = pressable(this@iconButton)
        layoutParams = LinearLayout.LayoutParams(dp(MirzaTokens.Size.ICON_BUTTON), dp(MirzaTokens.Size.ICON_BUTTON))
        setOnClickListener { onClick() }
    }

/** The 40 dp tile with an icon that starts a file row. */
fun Context.iconTile(icon: Icon, tint: Int = MirzaTokens.textSecondary, fill: Int = MirzaTokens.neutral) = FrameLayout(this).apply {
    background = UiStyle.rect(fill, dp(MirzaTokens.Radius.SHAPE))
    addView(IconView(context, icon, tint).apply { isClickable = false }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
}

/** A thin horizontal progress line in the five colours of the app icon; [fraction] 0..1, or null for "working". */
class GradientBar(context: Context) : View(context) {
    var fraction: Float? = null
        set(value) { field = value; invalidate() }

    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val rect = android.graphics.RectF()
    private var phase = 0f

    init { layoutDirection = LAYOUT_DIRECTION_RTL }

    override fun onDraw(c: android.graphics.Canvas) {
        val r = height / 2f
        paint.shader = null
        paint.color = MirzaTokens.neutral
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        c.drawRoundRect(rect, r, r, paint)
        val f = fraction
        // A known share fills from the right (the start of a right-to-left line); "working" slides a short piece along.
        val (from, to) = if (f != null) {
            (width * (1 - f.coerceIn(0f, 1f))) to width.toFloat()
        } else {
            phase = (phase + 0.02f) % 1.3f
            postInvalidateOnAnimation()
            val start = width * (1f - phase)
            start to minOf(width.toFloat(), start + width * 0.3f)
        }
        if (to <= from) return
        rect.set(maxOf(0f, from), 0f, to, height.toFloat())
        paint.shader = android.graphics.LinearGradient(width.toFloat(), 0f, 0f, 0f, MirzaTokens.wave.toIntArray(), null, android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, r, r, paint)
    }
}

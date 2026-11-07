package app.getmirza.qalam

import app.getmirza.dictation.R
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.widget.EditText
import android.widget.TextView

/** Pure rule: which of the four bundled Estedad files draws a given weight. */
object FontWeights {
    val bundled = listOf(400, 500, 600, 700)

    /** The bundled weight closest to [weight]; a tie goes to the heavier one, so headings never look thin. */
    fun nearest(weight: Int): Int = bundled.minWith(compareBy<Int> { kotlin.math.abs(it - weight) }.thenByDescending { it })
}

/** Android drawables and text styles built from [MirzaTokens]. */
object UiStyle {
    fun px(context: Context, dp: Int) = (dp * context.resources.displayMetrics.density).toInt()

    /** The four Estedad weights, loaded once by [loadFonts] when the app starts. */
    private val fonts = HashMap<Int, Typeface>()

    /** Reads the bundled Estedad files. Called from MirzaApp; if it fails the system font is used. */
    fun loadFonts(context: Context) {
        val files = mapOf(400 to R.font.estedad_regular, 500 to R.font.estedad_medium, 600 to R.font.estedad_semibold, 700 to R.font.estedad_bold)
        for ((weight, res) in files) {
            runCatching { context.resources.getFont(res) }
                .onSuccess { fonts[weight] = it }
                .onFailure { AppLog.e("font", "Estedad $weight did not load", it) }
        }
    }

    /** Estedad in the nearest bundled weight; the system font only if the files could not be read. */
    fun typeface(weight: Int): Typeface = fonts[FontWeights.nearest(weight)]
        ?: if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT

    fun TextView.applyType(style: MirzaTokens.TextStyle) {
        textSize = style.sp
        typeface = typeface(style.weight)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lineHeight = (style.sp * style.lineHeight * resources.displayMetrics.scaledDensity).toInt()
        }
    }

    fun rect(color: Int, radiusPx: Int, strokeColor: Int = 0, strokeWidthPx: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx.toFloat()
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    fun oval(color: Int, strokeColor: Int = 0, strokeWidthPx: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
    }

    /** A main button: the navy ink fill (see [MirzaTokens.ink]), darker when pressed, grey when disabled. */
    fun filledBg(context: Context, color: Int = MirzaTokens.ink, pressed: Int = MirzaTokens.inkPressed) =
        StateListDrawable().apply {
            val r = px(context, MirzaTokens.Radius.SHAPE)
            addState(intArrayOf(-android.R.attr.state_enabled), rect(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.DISABLED_BG), r))
            addState(intArrayOf(android.R.attr.state_pressed), rect(pressed, r))
            addState(intArrayOf(), rect(color, r))
        }

    /** Text colour of a main button: [MirzaTokens.onInk], grey when disabled. */
    fun onFilled(color: Int = MirzaTokens.onInk) = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.DISABLED_TEXT), color),
    )

    /** A secondary button: hairline grey outline, 8 % grey wash when pressed. */
    fun outlinedBg(context: Context, selectedTint: Int = 0) = StateListDrawable().apply {
        val r = px(context, MirzaTokens.Radius.SHAPE)
        val w = px(context, 1)
        addState(intArrayOf(android.R.attr.state_pressed), rect(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.ACTION_HOVER), r, MirzaTokens.buttonOutlined, w))
        addState(intArrayOf(), rect(selectedTint, r, MirzaTokens.buttonOutlined, w))
    }

    /** Text field: 1 dp divider outline on paper, 2 dp ink outline on focus, radius 8. */
    fun inputBg(context: Context) = StateListDrawable().apply {
        val r = px(context, MirzaTokens.Radius.SHAPE)
        addState(intArrayOf(android.R.attr.state_focused), rect(MirzaTokens.paper, r, MirzaTokens.textPrimary, px(context, 2)))
        addState(intArrayOf(), rect(MirzaTokens.paper, r, MirzaTokens.inputOutlined, px(context, 1)))
    }

    fun EditText.styleOutlined() {
        background = inputBg(context)
        applyType(MirzaTokens.Type.body2)
        setTextColor(MirzaTokens.textPrimary)
        setHintTextColor(MirzaTokens.textDisabled)
        val h = px(context, MirzaTokens.Size.INPUT_PAD_H)
        val v = px(context, MirzaTokens.Size.INPUT_PAD_V)
        setPadding(h, v, h, v)
        minHeight = px(context, MirzaTokens.Size.BUTTON_LARGE)
    }

    /** A soft label (chip): height 24, 12 sp, radius 8, the tone's text on a 16 % tint. */
    fun TextView.applyTone(tone: Tone) {
        val soft = MirzaTokens.soft(tone)
        applyType(MirzaTokens.Type.label)
        setTextColor(soft.text)
        background = rect(soft.background, px(context, MirzaTokens.Radius.CHIP))
        minHeight = px(context, MirzaTokens.Size.CHIP)
        val h = px(context, 8)
        setPadding(h, 0, h, 0)
        gravity = android.view.Gravity.CENTER_VERTICAL
        setCompoundDrawablesRelative(null, null, null, null)
    }

    /** A filled navy chip: the chosen one of a group (filters, segmented choices). */
    fun TextView.applySelected(selected: Boolean) {
        applyType(MirzaTokens.Type.label)
        setTextColor(if (selected) MirzaTokens.onInk else MirzaTokens.textSecondary)
        background = rect(if (selected) MirzaTokens.ink else MirzaTokens.neutral, px(context, MirzaTokens.Radius.CHIP))
    }

    /** A white overlay colour for text drawn on the red record button or other strong fills. */
    val onStrong = Color.WHITE
}

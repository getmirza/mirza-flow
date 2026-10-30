package app.getmirza.qalam

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView

/** Android drawables and text styles built from [MirzaTokens] (the web dashboard design system). */
object UiStyle {
    fun px(context: Context, dp: Int) = (dp * context.resources.displayMetrics.density).toInt()

    /** System sans with the web weight; see [MirzaTokens.Type.WEB_FONT] for why Estedad is not used. */
    @SuppressLint("NewApi") // guarded by supportsNumericWeight (API 28), a pure function the unit tests cover
    fun typeface(weight: Int): Typeface = when {
        MirzaTokens.Type.supportsNumericWeight(Build.VERSION.SDK_INT) -> Typeface.create(Typeface.DEFAULT, weight, false)
        MirzaTokens.Type.fallbackBold(weight) -> Typeface.DEFAULT_BOLD
        else -> Typeface.DEFAULT
    }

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

    /** Web `contained primary`: flat main colour, darker when pressed, 24 %/80 % grey when disabled. */
    fun filledBg(context: Context, color: Int = MirzaTokens.primary.main, pressed: Int = MirzaTokens.primary.dark) =
        StateListDrawable().apply {
            val r = px(context, MirzaTokens.Radius.SHAPE)
            addState(intArrayOf(-android.R.attr.state_enabled), rect(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.DISABLED_BG), r))
            addState(intArrayOf(android.R.attr.state_pressed), rect(pressed, r))
            addState(intArrayOf(), rect(color, r))
        }

    /** Web `outlined inherit`: hairline grey outline, 8 % grey wash when pressed. */
    fun outlinedBg(context: Context, selectedTint: Int = 0) = StateListDrawable().apply {
        val r = px(context, MirzaTokens.Radius.SHAPE)
        val w = px(context, 1)
        addState(intArrayOf(android.R.attr.state_pressed), rect(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.ACTION_HOVER), r, MirzaTokens.buttonOutlined, w))
        addState(intArrayOf(), rect(selectedTint, r, MirzaTokens.buttonOutlined, w))
    }

    /** Web outlined text field: 1 dp grey outline, 2 dp text-primary outline on focus, radius 8. */
    fun inputBg(context: Context) = StateListDrawable().apply {
        val r = px(context, MirzaTokens.Radius.SHAPE)
        addState(intArrayOf(android.R.attr.state_focused), rect(Color.TRANSPARENT, r, MirzaTokens.textPrimary, px(context, 2)))
        addState(intArrayOf(), rect(Color.TRANSPARENT, r, MirzaTokens.inputOutlined, px(context, 1)))
    }

    fun EditText.styleOutlined() {
        background = inputBg(context)
        applyType(MirzaTokens.Type.body1)
        setTextColor(MirzaTokens.textPrimary)
        setHintTextColor(MirzaTokens.grey500)
        val h = px(context, MirzaTokens.Size.INPUT_PAD_H)
        val v = px(context, MirzaTokens.Size.INPUT_PAD_V)
        setPadding(h, v, h, v)
    }

    /** Web `Label` (soft): height 24, 12 sp bold, radius 6, light text on a 16 % tint. */
    fun TextView.applyTone(tone: Tone) {
        val soft = MirzaTokens.soft(tone)
        applyType(MirzaTokens.Type.label)
        setTextColor(soft.text)
        background = rect(soft.background, px(context, MirzaTokens.Radius.LABEL))
        minHeight = px(context, MirzaTokens.Size.LABEL_HEIGHT)
        val h = px(context, 6)
        setPadding(h, 0, h, 0)
        gravity = android.view.Gravity.CENTER_VERTICAL
        // A done or a warning label carries its icon (set the text first; an empty label stays bare).
        val icon = when (tone) {
            Tone.OK -> Icon.CHECK
            Tone.WARN, Tone.ERROR -> Icon.WARNING
            else -> null
        }
        if (icon != null && text.isNotBlank()) {
            setCompoundDrawablesRelative(iconDrawable(context, icon, soft.text, 14), null, null, null)
            compoundDrawablePadding = px(context, 4)
        } else {
            setCompoundDrawablesRelative(null, null, null, null)
        }
    }

    /** Web switch: primary track and thumb when on, grey when off. */
    fun Switch.stylePrimary() {
        val on = intArrayOf(android.R.attr.state_checked)
        val off = intArrayOf()
        thumbTintList = ColorStateList(arrayOf(on, off), intArrayOf(MirzaTokens.primary.main, MirzaTokens.grey400))
        trackTintList = ColorStateList(arrayOf(on, off), intArrayOf(MirzaTokens.alpha(MirzaTokens.primary.main, 0.5f), MirzaTokens.alpha(MirzaTokens.grey500, 0.48f)))
        applyType(MirzaTokens.Type.subtitle1)
        setTextColor(MirzaTokens.textPrimary)
    }
}

package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewStyle
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/**
 * The touched-letter box of each layout template (owner, 21 Dec 2026, card «شکل جعبه‌ی حرف هنگام لمس»): every number
 * of the three boxes is in this one table, so a value can be tuned from a photo of the real keyboard. The box is a
 * separate shape above the key, of a fixed size in dp (it does not follow the key's width), the letter in its middle;
 * it goes the moment the finger lifts ([MirzaKeyPreviewOverlay.HIDE_DELAY_MS] = 0) and has no animation.
 *
 * Where each number comes from:
 * - GOOGLE and SAMSUNG, «measured»: the owner's screenshots of 21 Dec 2026 (Gboard and Samsung Keyboard, dark theme,
 *   Persian letters, on his Samsung phone), 923 px wide for a 360 dp screen (2.56 px per dp; the 360 dp is worked out
 *   from Mirza's own 4 dp key gaps in a screenshot of the same phone). Read from JPEG pictures: ±1 dp, colours ±3.
 * - «estimate»: no picture shows it (every light-theme colour, the shadows, the edge margin, and the letter size,
 *   which is only compared with Mirza's 30 sp letter in another font).
 * - APPLE: no picture of the iPhone's box is in the set; every number is an estimate from how the iPhone's balloon is
 *   known to look (the key covered, a neck, a wider box above with a large letter).
 */
object MirzaKeyPreviewStyles {
    /** Gboard: a round bubble that stands free above the key; the same grey as Gboard's keys. */
    val GOOGLE = MirzaKeyPreviewStyle().apply {
        shape = MirzaKeyPreviewStyle.SHAPE_BOX
        widthDp = 50f // measured: 128 px across
        heightDp = 50f // measured: 130 px
        cornerDp = 25f // measured: the outline is a circle
        gapAboveKeyDp = 5.5f // measured: 14 px from the bubble to the key's top edge
        textSp = 28f // estimate: the letter is 60 px tall where Mirza's 30 sp letter is 66 px
        clampToScreenEdge = true // estimate: no picture of an edge key
        edgeMarginDp = 2f // estimate
        shadowDp = 2f // estimate: none can be seen on the dark picture
        borderDp = 0f
        backgroundDark = 0xFF4A4D51.toInt() // owner, 21 Dec: a step lighter than Mirza's key (#3C4043), not the Gboard grey (was #464549)
        borderDark = 0
        textDark = 0xFFE8EAED.toInt() // measured (#E8E7EB)
        backgroundLight = 0xFFFFFFFF.toInt() // estimate
        borderLight = 0
        textLight = 0xFF1F1F1F.toInt() // estimate
    }

    /** Samsung Keyboard: a box with small round corners, a little taller than wide, darker than the keys. */
    val SAMSUNG = MirzaKeyPreviewStyle().apply {
        shape = MirzaKeyPreviewStyle.SHAPE_BOX
        widthDp = 54f // measured: 139 px
        heightDp = 70f // measured: 179 px
        cornerDp = 7.5f // measured: about 19 px
        gapAboveKeyDp = 7.5f // measured: 19 px
        textSp = 32f // estimate: the letter in the box is 1.5 times the letter on the key
        clampToScreenEdge = true // estimate: no picture of an edge key
        edgeMarginDp = 2f // estimate
        shadowDp = 0f // measured: no shadow on the dark picture
        borderDp = 0.5f // used by the light theme only
        backgroundDark = 0xFF484C50.toInt() // owner, 21 Dec: too far from Mirza's key (#3C4043) at #2D2C2E; now a step lighter than the key
        borderDark = 0
        textDark = 0xFFFFFFFF.toInt() // measured (#FCFBFD)
        backgroundLight = 0xFFFCFCFC.toInt() // estimate
        borderLight = 0xFFD0D0D0.toInt() // estimate
        textLight = 0xFF000000.toInt() // estimate
    }

    /** The iPhone: a balloon that grows out of the key. Every number is an estimate. */
    val APPLE = MirzaKeyPreviewStyle().apply {
        shape = MirzaKeyPreviewStyle.SHAPE_BALLOON
        widthDp = 56f
        heightDp = 56f
        cornerDp = 10f
        gapAboveKeyDp = 12f // the neck between the box and the key
        textSp = 38f
        clampToScreenEdge = true // at an edge key the box leans inwards, the lower part stays on the key
        edgeMarginDp = 2f
        shadowDp = 3f
        borderDp = 0.5f // used by the light theme only
        backgroundDark = 0xFF5F6368.toInt() // the colour of Mirza's pressed key
        borderDark = 0
        textDark = 0xFFFFFFFF.toInt()
        backgroundLight = 0xFFFFFFFF.toInt()
        borderLight = 0x33000000
        textLight = 0xFF000000.toInt()
    }

    fun of(template: MirzaKeyboardProfile.Template): MirzaKeyPreviewStyle = when (template) {
        MirzaKeyboardProfile.Template.GOOGLE -> GOOGLE
        MirzaKeyboardProfile.Template.SAMSUNG -> SAMSUNG
        MirzaKeyboardProfile.Template.APPLE -> APPLE
    }

    private const val PREF = "mirza_preview_template"

    /**
     * Whose box is shown: the template the three layout settings match now. For «سفارشی» it is the template they
     * matched last (the one the person chose before changing a setting), and Google when they never matched one.
     */
    fun template(context: Context): MirzaKeyboardProfile.Template {
        MirzaKeyboardProfile.currentTemplate(context)?.let { return it }
        val saved = DirectBootAwareSharedPreferences.create(context).getString(PREF, null)
        return MirzaKeyboardProfile.Template.entries.firstOrNull { it.name == saved } ?: MirzaKeyboardProfile.Template.GOOGLE
    }

    /** High contrast (spec ا۵): the same shape and size in black and white with a clear edge. */
    internal fun highContrast(style: MirzaKeyPreviewStyle): MirzaKeyPreviewStyle = style.copy().apply {
        borderDp = 1f
        shadowDp = 0f
        backgroundDark = 0xFF000000.toInt()
        borderDark = 0xFFFFFFFF.toInt()
        textDark = 0xFFFFFFFF.toInt()
        backgroundLight = 0xFFFFFFFF.toInt()
        borderLight = 0xFF000000.toInt()
        textLight = 0xFF000000.toInt()
    }

    /** Gives the engine the box of [template]; called at start and after each change of a layout setting. */
    fun refresh(context: Context) {
        val sp = DirectBootAwareSharedPreferences.create(context)
        val current = MirzaKeyboardProfile.currentTemplate(context)
        if (current != null && sp.getString(PREF, null) != current.name) sp.edit().putString(PREF, current.name).apply()
        val style = of(current ?: template(context))
        MirzaKeyPreviewOverlay.sMirzaStyle = if (MirzaHighContrast.isOn(context)) highContrast(style) else style
    }
}

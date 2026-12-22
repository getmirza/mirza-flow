package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.PreviousKeyboardPage
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.DemoAnyKeyboardView
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication

/**
 * «قبلاً با کدام کیبورد تایپ می‌کردید؟» (owner, 15 Dec 2026): the first run asks which keyboard the person's hands
 * know, and lays Mirza's keys out like it ([MirzaKeyboardProfile.Template]: language by sliding the space bar or by
 * its own key, all Persian letters or Shift, boxed keys or not). The list starts with the keyboard this phone used
 * before Mirza, chosen; then the other keyboards on the phone; then the iPhone, for people who come from one.
 */
object MirzaPreviousKeyboard : PreviousKeyboardPage {
    enum class Origin(val fa: String, val en: String, val template: MirzaKeyboardProfile.Template?) {
        SAMSUNG("کیبورد سامسونگ", "Samsung Keyboard", MirzaKeyboardProfile.Template.SAMSUNG),
        GBOARD("جی‌برد (کیبورد گوگل)", "Gboard", MirzaKeyboardProfile.Template.GOOGLE),
        // SwiftKey switches language by sliding the space bar and hides ث and پ behind a hold, like Samsung's.
        SWIFTKEY("سوئیفت‌کی (کیبورد مایکروسافت)", "SwiftKey (Microsoft keyboard)", MirzaKeyboardProfile.Template.SAMSUNG),
        IPHONE("آیفون", "iPhone", MirzaKeyboardProfile.Template.APPLE),
        // Another keyboard: the keys stay as they are.
        OTHER("کیبورد دیگری", "Another keyboard", null),
    }

    private const val PREV_IME = "mirza_previous_ime"
    private const val CHOICE = "mirza_from_keyboard"

    /** The keyboard a package name belongs to, or null for one Mirza has no layout for. */
    fun originOf(imeId: String?): Origin? {
        val id = imeId.orEmpty().lowercase()
        return when {
            "com.samsung.android.honeyboard" in id || "com.sec.android.inputmethod" in id -> Origin.SAMSUNG
            "com.google.android.inputmethod.latin" in id -> Origin.GBOARD
            "com.touchtype.swiftkey" in id -> Origin.SWIFTKEY
            else -> null
        }
    }

    /**
     * The order of the list: the keyboard used before ([previous]; unknown: the phone's own, Samsung's on a Samsung),
     * then the other keyboards switched on ([enabled]), then the iPhone, then the rest, and «کیبورد دیگری» last.
     * Samsung's keyboard is offered only on a Samsung phone or when it is on the phone.
     */
    fun order(previous: Origin?, enabled: Set<Origin>, samsungPhone: Boolean): List<Origin> {
        val first = previous ?: if (samsungPhone) Origin.SAMSUNG else Origin.GBOARD
        val androids = listOf(Origin.SAMSUNG, Origin.GBOARD, Origin.SWIFTKEY)
        val rest = androids.filter { it != Origin.SAMSUNG || samsungPhone || it in enabled }
        return (listOf(first) + androids.filter { it in enabled } + Origin.IPHONE + rest + Origin.OTHER).distinct()
    }

    /**
     * At the app's start, while another keyboard is still the phone's: which one. Kept once; a later start (Mirza is
     * the phone's keyboard by then) does not overwrite it.
     */
    fun rememberPrevious(context: Context) {
        val sp = DirectBootAwareSharedPreferences.create(context)
        if (sp.contains(PREV_IME)) return
        val ime = runCatching { Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) }.getOrNull()
        if (ime.isNullOrBlank() || ime.startsWith(context.packageName + "/")) return
        sp.edit().putString(PREV_IME, ime).apply()
    }

    fun previous(context: Context): Origin? = originOf(DirectBootAwareSharedPreferences.create(context).getString(PREV_IME, null))

    fun choice(context: Context): Origin? =
        DirectBootAwareSharedPreferences.create(context).getString(CHOICE, null)?.let { s -> Origin.entries.firstOrNull { it.name == s } }

    /** The question is answered without being asked: the account's settings were taken ([MirzaSettingsSnapshot]). */
    fun answer(context: Context, origin: Origin) =
        DirectBootAwareSharedPreferences.create(context).edit().putString(CHOICE, origin.name).apply()

    private fun enabled(context: Context): Set<Origin> = runCatching {
        context.getSystemService(InputMethodManager::class.java).enabledInputMethodList.mapNotNull { originOf(it.id) }.toSet()
    }.getOrDefault(emptySet())

    private fun samsungPhone() = Build.MANUFACTURER.equals("samsung", true) || Build.BRAND.equals("samsung", true)

    /** The origin shown chosen on the page, until «ادامه». */
    @Volatile private var shown: Origin? = null

    fun pick(context: Context, origin: Origin) {
        shown = origin
        origin.template?.let { MirzaKeyboardProfile.applyTemplate(context, it) }
        // Owner, 20 Dec 2026: the iPhone's and SwiftKey's letter keys have no number row; the others keep the digits they had.
        val noRow = origin == Origin.IPHONE || origin == Origin.SWIFTKEY
        if (noRow && MirzaLetterDigits.choice != MirzaLetterDigits.Choice.NO_ROW) {
            rowBefore = MirzaLetterDigits.choice
            MirzaLetterDigits.set(context, MirzaLetterDigits.Choice.NO_ROW)
        } else if (!noRow) {
            rowBefore?.let { MirzaLetterDigits.set(context, it) }
            rowBefore = null
        }
    }

    /** The digits choice before a keyboard without a number row was picked here; put back when another one is picked. */
    private var rowBefore: MirzaLetterDigits.Choice? = null

    /**
     * The keys as they are now, drawn by the keyboard's own view (owner, 16 Dec 2026: «وقتی گزینه‌ها را می‌بیند و انتخاب
     * می‌کند، باید شمایی از کیبورد فعلی ببیند»): the Persian letters with the template's language key or space slide,
     * Shift or all letters, borders or none. Not touchable. Null when no keyboard can be made.
     */
    private fun showKeys(view: DemoAnyKeyboardView): Boolean = runCatching {
        val factory = AnyApplication.getKeyboardFactory(view.context)
        val addOn = factory.enabledAddOns.firstOrNull { it.keyboardLocale.orEmpty().startsWith("fa") } ?: factory.enabledAddOn
        val keyboard = addOn?.createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL) ?: return false
        keyboard.loadKeyboard(view.themedKeyboardDimens)
        view.setKeyboard(keyboard, null, null)
        view.requestLayout()
        view.invalidate()
        true
    }.getOrDefault(false)

    override fun answered(activity: Activity): Boolean = choice(activity) != null

    override fun choices(activity: Activity): View {
        val previous = previous(activity)
        val list = order(previous, enabled(activity), samsungPhone())
        val start = shown?.takeIf { it in list } ?: list.first()
        pick(activity, start) // the default is the keyboard the hands know: the keys are already like it
        val keys = runCatching { WholeKeys(activity) }.getOrNull()?.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnTouchListener { _, _ -> true } // a picture of the keys: a tap types nothing
        }
        val shownKeys = keys != null && showKeys(keys)
        // The demo view listens to the app's settings until told it is not needed; the page's fragments told it (review, 16 Dec).
        if (keys != null && !shownKeys) keys.onViewNotRequired()
        keys?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            var released = false
            override fun onViewAttachedToWindow(v: View) { if (released) { released = false; showKeys(keys) } }
            override fun onViewDetachedFromWindow(v: View) { released = true; keys.onViewNotRequired() }
        })
        val group = RadioGroup(activity).apply {
            orientation = LinearLayout.VERTICAL
            list.forEachIndexed { i, origin ->
                addView(RadioButton(activity).apply {
                    id = View.generateViewId()
                    text = if (origin == previous) "${tr(origin.fa, origin.en)} ${tr("(تنظیمات فعلی)", "(current setting)")}" else tr(origin.fa, origin.en)
                    setTextColor(MirzaTokens.textPrimary)
                    textSize = 16f
                    minHeight = activity.dp(48)
                    buttonTintList = ColorStateList.valueOf(MirzaTokens.Accent.primary)
                    isChecked = origin == start
                    setOnClickListener {
                        pick(activity, origin)
                        if (shownKeys) keys?.let(::showKeys)
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = activity.dp(4)
                })
            }
        }
        if (!shownKeys) return group
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(group, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(Shrunk(activity, keys!!).apply {
                contentDescription = tr("نمای کیبورد با این انتخاب", "The keyboard with this choice")
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(16) })
        }
    }

    override fun done(activity: Activity) {
        val origin = shown ?: order(previous(activity), enabled(activity), samsungPhone()).first()
        DirectBootAwareSharedPreferences.create(activity).edit().putString(CHOICE, origin.name).apply()
        Monitoring.event("onboarding_from_done", mapOf("from" to origin.name.lowercase(), "before" to (previous(activity)?.name?.lowercase() ?: "unknown")))
    }

    /**
     * The keyboard view at its full size: the demo view's own scaling cut the space row off (its keys are clipped to
     * the scaled height), so here it is drawn whole and [Shrunk] scales the drawn view.
     */
    private class WholeKeys(context: Context) : DemoAnyKeyboardView(context, null) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val keyboard = keyboard ?: return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            setMeasuredDimension(keyboard.minWidth + paddingLeft + paddingRight, keyboard.height + paddingTop + paddingBottom)
        }
    }

    /** Holds [child] at its own size and shows it scaled down to the width there is. */
    private class Shrunk(context: Context, private val child: View) : android.widget.FrameLayout(context) {
        init {
            addView(child, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            child.pivotX = 0f
            child.pivotY = 0f
        }

        private var fit = 1f

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            child.measure(unspecified, unspecified)
            val width = MeasureSpec.getSize(widthMeasureSpec)
            fit = if (child.measuredWidth > 0) minOf(1f, width.toFloat() / child.measuredWidth) else 1f
            setMeasuredDimension(width, (child.measuredHeight * fit).toInt())
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            // Centred in the width, scaled from its top-left corner.
            val x = ((right - left) - child.measuredWidth * fit).toInt() / 2
            child.layout(x, 0, x + child.measuredWidth, child.measuredHeight)
            child.scaleX = fit
            child.scaleY = fit
        }
    }

    internal fun resetForTests(context: Context) {
        shown = null
        DirectBootAwareSharedPreferences.create(context).edit().remove(PREV_IME).remove(CHOICE).commit()
    }
}

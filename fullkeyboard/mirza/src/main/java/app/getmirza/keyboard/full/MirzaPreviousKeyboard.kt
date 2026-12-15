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
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/**
 * «قبلاً با کدام کیبرد تایپ می‌کردید؟» (owner, 15 Dec 2026): the first run asks which keyboard the person's hands
 * know, and lays Mirza's keys out like it ([MirzaKeyboardProfile.Template]: language by sliding the space bar or by
 * its own key, all Persian letters or Shift, boxed keys or not). The list starts with the keyboard this phone used
 * before Mirza, chosen; then the other keyboards on the phone; then the iPhone, for people who come from one.
 */
object MirzaPreviousKeyboard : PreviousKeyboardPage {
    enum class Origin(val fa: String, val en: String, val template: MirzaKeyboardProfile.Template?) {
        SAMSUNG("کیبرد سامسونگ", "Samsung Keyboard", MirzaKeyboardProfile.Template.SAMSUNG),
        GBOARD("جی‌برد (کیبرد گوگل)", "Gboard", MirzaKeyboardProfile.Template.GOOGLE),
        // SwiftKey switches language by sliding the space bar and hides ث and پ behind a hold, like Samsung's.
        SWIFTKEY("سوئیفت‌کی", "SwiftKey", MirzaKeyboardProfile.Template.SAMSUNG),
        IPHONE("آیفون", "iPhone", MirzaKeyboardProfile.Template.APPLE),
        // Another keyboard: the keys stay as they are.
        OTHER("کیبرد دیگری", "Another keyboard", null),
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
     * then the other keyboards switched on ([enabled]), then the iPhone, then the rest, and «کیبرد دیگری» last.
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

    private fun enabled(context: Context): Set<Origin> = runCatching {
        context.getSystemService(InputMethodManager::class.java).enabledInputMethodList.mapNotNull { originOf(it.id) }.toSet()
    }.getOrDefault(emptySet())

    private fun samsungPhone() = Build.MANUFACTURER.equals("samsung", true) || Build.BRAND.equals("samsung", true)

    /** The origin shown chosen on the page, until «ادامه». */
    @Volatile private var shown: Origin? = null

    fun pick(context: Context, origin: Origin) {
        shown = origin
        origin.template?.let { MirzaKeyboardProfile.applyTemplate(context, it) }
    }

    override fun answered(activity: Activity): Boolean = choice(activity) != null

    override fun choices(activity: Activity): View {
        val previous = previous(activity)
        val list = order(previous, enabled(activity), samsungPhone())
        val start = shown?.takeIf { it in list } ?: list.first()
        pick(activity, start) // the default is the keyboard the hands know: the keys are already like it
        return RadioGroup(activity).apply {
            orientation = LinearLayout.VERTICAL
            list.forEachIndexed { i, origin ->
                addView(RadioButton(activity).apply {
                    id = View.generateViewId()
                    text = if (origin == previous) "${tr(origin.fa, origin.en)}\n${tr("کیبرد قبلی همین گوشی", "This phone's keyboard before Mirza")}" else tr(origin.fa, origin.en)
                    setTextColor(MirzaTokens.textPrimary)
                    textSize = 16f
                    minHeight = activity.dp(48)
                    buttonTintList = ColorStateList.valueOf(MirzaTokens.Accent.primary)
                    isChecked = origin == start
                    setOnClickListener { pick(activity, origin) }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) topMargin = activity.dp(4)
                })
            }
        }
    }

    override fun done(activity: Activity) {
        val origin = shown ?: order(previous(activity), enabled(activity), samsungPhone()).first()
        DirectBootAwareSharedPreferences.create(activity).edit().putString(CHOICE, origin.name).apply()
        Monitoring.event("onboarding_from_done", mapOf("from" to origin.name.lowercase(), "before" to (previous(activity)?.name?.lowercase() ?: "unknown")))
    }

    internal fun resetForTests(context: Context) {
        shown = null
        DirectBootAwareSharedPreferences.create(context).edit().remove(PREV_IME).remove(CHOICE).commit()
    }
}

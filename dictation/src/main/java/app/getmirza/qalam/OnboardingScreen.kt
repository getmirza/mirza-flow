package app.getmirza.qalam

import app.getmirza.dictation.R
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.UiStyle.styleOutlined

/**
 * The first run. The point is to feel the real thing: the user turns the Mirza keyboard on, holds its microphone,
 * speaks, and sees the text written, the same way it will work in Telegram or WhatsApp afterwards.
 *
 *  1. Welcome: one line about what Mirza does.
 *  2. Mode, chosen once: «آفلاین» (no account; the engine and the chosen model, about 47 MB by default, go on the phone) or «آنلاین» (signs in).
 *     Stored in `Prefs.useOfflineModel`. Offline is shown disabled, with the reason, on a phone without an engine pack.
 *  3a. Online: sign in (skipped when already signed in). «برگشت» goes back to the mode.
 *  3b. Offline: download the engine with progress (skipped when already on the phone). Continues by itself when
 *      ready. On failure or cancel it stays here: «تلاش دوباره», or «تغییر به حالت آنلاین» back to the mode.
 *  4. Keyboard: turn Mirza on in Android's list, pick it, allow the microphone. Cannot go on until all three are done.
 *  5. Bubble (optional): keep your own keyboard and use the floating dictation button in other apps. Either answer
 *     goes on to the try-out; the choice is handed to [onDone] at the end.
 *  6. Try it: a field with the Mirza keyboard open under it; hold its microphone, say a sentence, let go.
 *  7. Ready: how to go back to your own keyboard (the globe key), then the app.
 *
 * The transitions are in [OnboardingFlow], which holds no Android code and is unit-tested. The Activity hands in what
 * happens outside (sign-in finished, back from Android's settings, the microphone allowed) through [signedIn] and
 * [refresh], and hears the end through [onDone].
 */
class OnboardingScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val onSignIn: (provider: String?) -> Unit,
    private val askMicrophone: () -> Unit,
    /** [setUpBubble]: the user chose the floating bubble; the Activity turns it on and opens its setup. */
    private val onDone: (setUpBubble: Boolean) -> Unit,
) {
    private var step = OnboardingStep.WELCOME
    /** The language and quality chooser of the offline step, while it shows. */
    private var chooser: OfflineCard? = null
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val dots = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var tryField: EditText? = null

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(MirzaTokens.background)
        isClickable = true // nothing behind it can be tapped
        val pad = activity.dp(24)
        setPadding(pad, pad, pad, pad)
        addView(dots, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = activity.dp(16) })
    }

    init {
        if (prefs.firstOpenAtMs == 0L) prefs.firstOpenAtMs = System.currentTimeMillis()
        // A turn of the phone or a change to dark mode builds the page again: it goes on where it was.
        show(OnboardingFlow.restore(prefs.onboardingStep, api.auth.isSignedIn, OfflineSetup.isReady(activity)))
    }

    private var micAsked = false

    /** Signing in finished (the browser came back): on to the keyboard. */
    fun signedIn() {
        if (step == OnboardingStep.WELCOME || step == OnboardingStep.SIGN_IN) show(OnboardingFlow.afterSignIn())
    }

    /**
     * Back on this screen (from Android's keyboard list, the «choose keyboard» window, or the microphone question):
     * tick what is now done, and go on by itself once all three are.
     */
    fun refresh() {
        if (step == OnboardingStep.KEYBOARD) show(OnboardingStep.KEYBOARD)
    }

    fun destroy() {
        hideKeyboard()
        chooser?.destroy()
    }

    private fun show(requested: OnboardingStep) {
        // The keyboard step passes on by itself when all three are already done (after a restore, or the last one just turned on).
        val next = if (requested == OnboardingStep.KEYBOARD) {
            OnboardingFlow.afterKeyboard(MirzaKeyboard.isOn(activity), MirzaKeyboard.isInUse(activity), micAllowed())
        } else requested
        if (next != OnboardingStep.TRY) hideKeyboard()
        val changed = next != step || body.childCount == 0
        step = next
        prefs.onboardingStep = next.name
        if (changed) {
            Monitoring.event("onboarding_step", mapOf("step" to next.name.lowercase()))
            Monitoring.screen("onboarding_${next.name.lowercase()}")
        }
        renderDots()
        body.removeAllViews()
        when (next) {
            OnboardingStep.WELCOME, OnboardingStep.MODE, OnboardingStep.SIGN_IN -> welcome()
            OnboardingStep.DOWNLOAD -> download()
            OnboardingStep.KEYBOARD -> keyboard()
            // The run is done: straight to the home page, which has the try-out field and offers the floating button
            // (owner, 21 Nov).
            OnboardingStep.BUBBLE, OnboardingStep.TRY, OnboardingStep.READY -> onDone(false)
        }
    }

    private fun renderDots() {
        dots.removeAllViews()
        OnboardingFlow.shown.forEach { s ->
            val on = s.ordinal <= step.ordinal
            dots.addView(View(activity).apply {
                background = UiStyle.rect(if (on) MirzaTokens.Accent.primary else MirzaTokens.divider, activity.dp(3))
            }, LinearLayout.LayoutParams(activity.dp(if (s == step) 24 else 8), activity.dp(6)).apply { marginStart = activity.dp(4); marginEnd = activity.dp(4) })
        }
    }

    // ---- The steps ------------------------------------------------------------------------------------

    /**
     * The first screen signs in right away (owner, 21 Nov: fewer taps). Online is the default; «بدون حساب» picks
     * offline and goes to its download. Already signed in (a restore): one «ادامه».
     */
    private fun welcome() {
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(ImageView(activity).apply { setImageResource(R.drawable.mirza_mark); contentDescription = tr("میرزا", "Mirza") },
                LinearLayout.LayoutParams(activity.dp(96), activity.dp(96)))
            addView(title(tr("حرف بزنید؛ میرزا می‌نویسد", "Speak; Mirza writes")).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(24) })
            addView(line(activity.getString(R.string.onboarding_welcome_detail)).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        if (api.auth.isSignedIn) {
            body.addView(activity.primaryButton(tr("ادامه", "Continue")) { online(); show(OnboardingFlow.afterSignIn()) }, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            body.addView(activity.primaryButton(tr("ورود با حساب میرزا", "Sign in with Mirza")) { online(); onSignIn(null) }, LinearLayout.LayoutParams(MATCH, WRAP))
            body.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(activity.secondaryButton(tr("با گوگل", "With Google")) { online(); onSignIn("google") }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
                addView(activity.secondaryButton(tr("با تلگرام", "With Telegram")) { online(); onSignIn("telegram") }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }
        if (OfflineSetup.isSupported()) {
            body.addView(activity.textButton(tr("بدون حساب (آفلاین)", "Without an account (offline)")) { choose(ProcessingMode.OFFLINE) }.apply {
                setTextColor(MirzaTokens.textSecondary)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }
    }

    private fun online() {
        prefs.useOfflineModel = false
        Monitoring.event("onboarding_mode_chosen", mapOf("mode" to "online"))
    }

    private fun choose(mode: ProcessingMode) {
        prefs.useOfflineModel = mode == ProcessingMode.OFFLINE
        Monitoring.event("onboarding_mode_chosen", mapOf("mode" to mode.name.lowercase()))
        show(OnboardingFlow.afterMode(mode, api.auth.isSignedIn, OfflineSetup.isReady(activity)))
    }

    /**
     * Offline chosen: the same choice as in Settings (owner, 17 Nov): the language one speaks, then the quality, each
     * level with its state and its own download (in pieces, continued after a broken link; [ModelDownloads]).
     * «ادامه» works once a level of that language is on the phone; the way back to online stays.
     */
    private fun download() {
        body.addView(title(tr("زبان و کیفیت را انتخاب کنید", "Choose your language and quality")))
        body.addView(line(tr("یکی را دانلود کنید؛ فقط یک بار. بعد بدون اینترنت و بدون حساب دیکته می‌کنید. بعداً در تنظیمات هم می‌توانید عوضش کنید.", "Download one, just once. Then you dictate without internet and without an account. You can change it later in Settings.")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        val next = activity.primaryButton(tr("ادامه", "Continue")) {
            if (OfflineSetup.isReady(activity)) show(OnboardingFlow.afterDownload(ready = true))
        }
        chooser?.destroy()
        val card = OfflineCard(activity, prefs, chooserOnly = true) {
            val ready = OfflineSetup.isReady(activity)
            next.isEnabled = ready
            next.alpha = if (ready) 1f else 0.4f
        }
        chooser = card
        body.addView(android.widget.ScrollView(activity).apply { addView(card.view) }, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = activity.dp(8) })
        body.addView(next, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.textButton(tr("تغییر به حالت آنلاین", "Switch to online")) { show(OnboardingStep.WELCOME) }.apply {
            setTextColor(MirzaTokens.textSecondary)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        card.refresh()
    }

    /** Three things, each ticked when done; the one button always does the next one. */
    private fun keyboard() {
        // The name Android shows for this app's keyboard in its lists (each app has its own).
        val keyboardName = activity.getString(R.string.keyboard_display_name)
        val on = MirzaKeyboard.isOn(activity)
        val inUse = MirzaKeyboard.isInUse(activity)
        val mic = micAllowed()
        body.addView(title(tr("کیبرد میرزا را روشن کنید", "Turn on the Mirza keyboard")))
        body.addView(line(tr("با کیبرد میرزا در هر برنامه‌ای—تلگرام، واتس‌اپ، پیامک—حرف می‌زنید و متن مرتب نوشته می‌شود.", "With the Mirza keyboard you speak in any app—Telegram, WhatsApp, SMS—and tidy text is written for you.")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.card {
            addView(task(1, tr("روشن کردن در فهرست کیبردهای اندروید", "Turn it on in Android's list of keyboards"), on))
            addView(task(2, tr("انتخاب «$keyboardName» به‌عنوان کیبرد", "Choose “$keyboardName” as your keyboard"), inUse))
            addView(task(3, tr("اجازهٔ میکروفون", "Allow the microphone"), mic))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        val (label, help) = when {
            !on -> tr("روشن کردن کیبرد میرزا", "Turn on the Mirza keyboard") to tr("در صفحهٔ بعد «$keyboardName» را روشن کنید. اندروید برای هر کیبردی یک هشدار عمومی نشان می‌دهد؛ «تأیید» را بزنید و با دکمهٔ برگشت به اینجا بیایید.", "On the next screen, turn on “$keyboardName”. Android shows a general warning for every keyboard; tap OK and come back here with the back button.")
            !inUse -> tr("انتخاب کیبرد میرزا", "Choose the Mirza keyboard") to tr("در پنجره‌ای که باز می‌شود «$keyboardName» را انتخاب کنید.", "In the window that opens, choose “$keyboardName”.")
            else -> tr("اجازهٔ میکروفون", "Allow the microphone") to tr("میرزا فقط وقتی میکروفون کیبرد را نگه‌داشته‌اید صدا را می‌شنود.", "Mirza only hears you while you hold the keyboard's microphone.")
        }
        body.addView(activity.text(help, MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        // Keyboard on and chosen: Android's microphone question comes by itself, once, without a tap (owner, 21 Nov).
        if (on && inUse && !mic && !micAsked) { micAsked = true; body.post { askMicrophone() } }
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(label) {
            when {
                !on -> { Monitoring.event("onboarding_keyboard_list_opened"); MirzaKeyboard.openList(activity) }
                !inUse -> { Monitoring.event("onboarding_keyboard_picker_opened"); MirzaKeyboard.openPicker(activity) }
                else -> askMicrophone()
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** «برگشت» to the step before, when this step has one (see [OnboardingFlow.backFrom]). */
    private fun addBack() {
        val target = OnboardingFlow.backFrom(step) ?: return
        body.addView(activity.textButton(tr("برگشت", "Back")) { show(target) }.apply { setTextColor(MirzaTokens.textSecondary) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private fun micAllowed() = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hideKeyboard() {
        val field = tryField ?: return
        tryField = null
        activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun title(text: String) = activity.text(text, MirzaTokens.Type.h5)
    /** Fills the download size of the model that will be fetched into [template] (one `%s`), in Persian digits when Persian. */
    private fun offlineSizeLine(template: String): String {
        val mb = OfflineModels.downloadMb(activity, OfflineModels.current(activity))
        return Dates.persianDigits(template.replace("%s", mb.toString()))
    }

    private fun line(text: String) = activity.text(text, MirzaTokens.Type.body1, MirzaTokens.textSecondary)

    /** One of the three things to do, with a tick when it is done. */
    private fun task(number: Int, label: String, done: Boolean) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        val mark = if (done) "✓" else Dates.persianDigits(number.toString())
        addView(activity.text(mark, MirzaTokens.Type.subtitle2, if (done) MirzaTokens.white else MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
            background = UiStyle.oval(if (done) MirzaTokens.Accent.success else MirzaTokens.divider)
        }, LinearLayout.LayoutParams(activity.dp(28), activity.dp(28)).apply { marginEnd = activity.dp(12) })
        addView(activity.text(label, MirzaTokens.Type.body1, if (done) MirzaTokens.textSecondary else MirzaTokens.textPrimary), LinearLayout.LayoutParams(0, WRAP, 1f))
    }
}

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
 * The first run (plan step 4; rebuilt around the keyboard, owner 3 Nov). The point is to feel the real thing: the
 * user turns the Mirza keyboard on, holds its microphone, speaks, and sees the text written — the same way it will
 * work in Telegram or WhatsApp afterwards ("time to aha").
 *
 *  1. Welcome: one line about what Mirza does.
 *  2. Sign in (Telegram, Google, or a Mirza account). «فعلاً بدون ورود» skips to the end: dictation needs an account.
 *  3. Keyboard: turn Mirza on in Android's list of keyboards, pick it, allow the microphone — each ticked as it is done.
 *  4. Try it: a field opens with the Mirza keyboard; hold its microphone, say a sentence, let go.
 *  5. Ready: how to go back to your own keyboard (the globe key), then the app.
 *
 * Skipping the keyboard still lets the user try dictation, with the app's own big microphone.
 * The Activity hands in what happens outside (sign-in finished, back from Android's settings, the microphone allowed)
 * through [signedIn] and [refresh], and hears the end through [onDone].
 */
class OnboardingScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val onSignIn: (provider: String?) -> Unit,
    private val askMicrophone: () -> Unit,
    /** [setUpBubble]: the user chose to turn the bubble on now (the Activity opens the keyboard page). */
    private val onDone: (setUpBubble: Boolean) -> Unit,
) {
    enum class Step { WELCOME, SIGN_IN, KEYBOARD, TRY, READY }

    private var step = Step.WELCOME
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val dots = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var tryOut: TryDictation? = null
    private var tryField: EditText? = null
    /** The user chose to go on without the keyboard: the try-out uses the app's own microphone. */
    private var withoutKeyboard = false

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
        val saved = when (prefs.onboardingStep) {
            "EVERYWHERE" -> Step.READY // the step's name before 0.13.1
            else -> runCatching { Step.valueOf(prefs.onboardingStep) }.getOrDefault(Step.WELCOME)
        }
        show(if (saved == Step.SIGN_IN && api.auth.isSignedIn) Step.KEYBOARD else saved)
    }

    /** Signing in finished (the browser came back): on to the keyboard. */
    fun signedIn() {
        if (step == Step.SIGN_IN || step == Step.WELCOME) show(Step.KEYBOARD)
    }

    /**
     * Back on this screen (from Android's keyboard list, the «choose keyboard» window, or the microphone question):
     * tick what is now done, and go on by itself once all three are.
     */
    fun refresh() {
        // Back on the try-out: the keyboard opens again, so the microphone is there without a tap.
        if (step == Step.TRY) tryField?.let { openKeyboard(it) }
        if (step != Step.KEYBOARD) return
        if (keyboardReady()) show(Step.TRY) else show(Step.KEYBOARD)
    }

    fun destroy() {
        tryOut?.destroy()
        hideKeyboard()
    }

    private fun show(next: Step) {
        tryOut?.cancel()
        if (next != Step.TRY) hideKeyboard()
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
            Step.WELCOME -> welcome()
            Step.SIGN_IN -> signIn()
            Step.KEYBOARD -> keyboard()
            Step.TRY -> if (withoutKeyboard || !MirzaKeyboard.isInUse(activity)) tryWithMic() else tryWithKeyboard()
            Step.READY -> ready()
        }
    }

    private fun renderDots() {
        dots.removeAllViews()
        Step.entries.forEach { s ->
            val on = s.ordinal <= step.ordinal
            dots.addView(View(activity).apply {
                background = UiStyle.rect(if (on) MirzaTokens.Accent.primary else MirzaTokens.divider, activity.dp(3))
            }, LinearLayout.LayoutParams(activity.dp(if (s == step) 24 else 8), activity.dp(6)).apply { marginStart = activity.dp(4); marginEnd = activity.dp(4) })
        }
    }

    // ---- The steps ------------------------------------------------------------------------------------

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
        body.addView(activity.primaryButton(tr("شروع", "Start")) { show(if (api.auth.isSignedIn) Step.KEYBOARD else Step.SIGN_IN) }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun signIn() {
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(title(tr("ورود به میرزا", "Sign in to Mirza")).apply { gravity = Gravity.CENTER })
            addView(line(tr("برای تبدیل صدا به متن، با یک ضربه وارد شوید.", "To turn speech into text, sign in with one tap.")).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(tr("ورود به حساب میرزا", "Sign in to Mirza")) { onSignIn(null) }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(activity.secondaryButton(tr("با گوگل", "With Google")) { onSignIn("google") }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
            addView(activity.secondaryButton(tr("با تلگرام", "With Telegram")) { onSignIn("telegram") }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.textButton(tr("فعلاً بدون ورود", "Not now")) {
            Monitoring.event("onboarding_skip_sign_in")
            onDone(false)
        }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.text(tr("ضبط‌ها همیشه روی گوشی شما می‌مانند. متن و خلاصه در حساب میرزای شما نگه داشته می‌شوند.", "Recordings always stay on your phone. Text and summaries are kept in your Mirza account."), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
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
            else -> tr("اجازهٔ میکروفون", "Allow the microphone") to tr("میرزا فقط وقتی میکروفون کیبرد را نگه داشته‌اید صدا را می‌شنود.", "Mirza only hears you while you hold the keyboard's microphone.")
        }
        body.addView(activity.text(help, MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(label) {
            when {
                !on -> { Monitoring.event("onboarding_keyboard_list_opened"); MirzaKeyboard.openList(activity) }
                !inUse -> { Monitoring.event("onboarding_keyboard_picker_opened"); MirzaKeyboard.openPicker(activity) }
                else -> askMicrophone()
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(activity.textButton(tr("بدون کیبرد ادامه می‌دهم", "Continue without the keyboard")) {
            Monitoring.event("onboarding_keyboard_skipped", mapOf("on" to on, "in_use" to inUse, "mic" to mic))
            withoutKeyboard = true
            show(Step.TRY)
        }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    /** The real thing: a field with the Mirza keyboard open under it. */
    private fun tryWithKeyboard() {
        val done = activity.text("", MirzaTokens.Type.body2, MirzaTokens.Accent.success).apply { visibility = View.GONE }
        lateinit var next: TextView
        lateinit var skip: TextView
        val field = EditText(activity).apply {
            styleOutlined()
            hint = tr("اینجا نوشته می‌شود…", "Your words appear here…")
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        tryField = field
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                // The Mirza keyboard has no letter keys: letters in the field came from speaking.
                if (done.visibility == View.VISIBLE || !s.any { it.isLetter() } || !MirzaKeyboard.isInUse(activity)) return
                done.text = tr("✓ نوشته و مرتب شد. در تلگرام، واتس‌اپ و هر برنامهٔ دیگری هم همین‌طور است.", "✓ Written and tidied. It works the same way in Telegram, WhatsApp and any other app.")
                done.visibility = View.VISIBLE
                next.visibility = View.VISIBLE
                skip.visibility = View.GONE
                FirstDictation.count(prefs, "onboarding_keyboard")
            }
        })
        body.addView(title(tr("حالا با کیبرد امتحان کنید", "Now try it with the keyboard")))
        body.addView(line(tr("دکمهٔ میکروفون وسط کیبرد را نگه دارید، یک جمله بگویید و رها کنید؛ مثلاً «فردا ساعت ده با تیم جلسه داریم».", "Hold the microphone in the middle of the keyboard, say a sentence and let go; for example, “We have a team meeting tomorrow at ten.”")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(field, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        next = activity.primaryButton(tr("ادامه", "Continue")) { show(Step.READY) }.apply { visibility = View.GONE }
        body.addView(next, LinearLayout.LayoutParams(MATCH, WRAP))
        skip = activity.textButton(tr("رد کردن", "Skip")) {
            Monitoring.event("onboarding_try_skipped", mapOf("with" to "keyboard"))
            show(Step.READY)
        }.apply { setTextColor(MirzaTokens.textSecondary) }
        body.addView(skip, LinearLayout.LayoutParams(MATCH, WRAP))
        // Open the keyboard at once, so the microphone is right there. The window may not have focus yet (just back
        // from Android's settings), so it asks again a moment later; a tap on the field opens it too.
        field.requestFocus()
        openKeyboard(field)
        field.postDelayed({ if (tryField === field && step == Step.TRY) openKeyboard(field) }, 600)
    }

    private fun openKeyboard(field: EditText) {
        field.requestFocus()
        WindowCompat.getInsetsController(activity.window, field).show(WindowInsetsCompat.Type.ime())
        activity.getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    /** Without the keyboard: the app's own big microphone, so the user still sees it work. */
    private fun tryWithMic() {
        val done = activity.text("", MirzaTokens.Type.body2, MirzaTokens.Accent.success).apply { visibility = View.GONE }
        lateinit var next: TextView
        lateinit var skip: TextView
        val tryDictation = TryDictation(
            activity, prefs, api, from = "onboarding", askMicrophone = askMicrophone,
            hint = tr("اینجا نوشته می‌شود…", "Your words appear here…"), bigMic = true,
        ) {
            done.text = tr("✓ نوشته و مرتب شد. با کیبرد میرزا همین در هر برنامه‌ای کار می‌کند.", "✓ Written and tidied. With the Mirza keyboard this works in any app.")
            done.visibility = View.VISIBLE
            next.visibility = View.VISIBLE
            skip.visibility = View.GONE
            FirstDictation.count(prefs, "onboarding")
        }
        tryOut = tryDictation
        body.addView(title(tr("همین حالا امتحان کنید", "Try it now")))
        body.addView(line(tr("میکروفون قرمز را نگه دارید، یک جمله بگویید و رها کنید؛ مثلاً «فردا ساعت ده با تیم جلسه داریم».", "Hold the red microphone, say a sentence and let go; for example, “We have a team meeting tomorrow at ten.”")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(tryDictation.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        next = activity.primaryButton(tr("ادامه", "Continue")) { show(Step.READY) }.apply { visibility = View.GONE }
        body.addView(next, LinearLayout.LayoutParams(MATCH, WRAP))
        skip = activity.textButton(tr("رد کردن", "Skip")) {
            Monitoring.event("onboarding_try_skipped", mapOf("with" to "app_mic"))
            show(Step.READY)
        }.apply { setTextColor(MirzaTokens.textSecondary) }
        body.addView(skip, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun ready() {
        val inUse = MirzaKeyboard.isInUse(activity)
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(activity.iconTile(Icon.KEYBOARD, MirzaTokens.Accent.primary), LinearLayout.LayoutParams(activity.dp(64), activity.dp(64)))
            addView(title(if (inUse) tr("کیبرد میرزا آماده است", "The Mirza keyboard is ready") else tr("آماده است", "All set")).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
            val text = if (inUse) {
                tr("هر جا می‌نویسید، میکروفون را نگه دارید و حرف بزنید.\nبرای تایپ با کیبرد خودتان، دکمهٔ کرهٔ زمین (پایین، سمت چپ کیبرد میرزا) را بزنید و کیبردتان را انتخاب کنید.", "Wherever you write, hold the microphone and speak.\nTo type with your own keyboard, tap the globe key (bottom left of the Mirza keyboard) and choose your keyboard.")
            } else {
                activity.getString(R.string.onboarding_keyboard_later)
            }
            addView(line(text).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(activity.getString(R.string.onboarding_finish)) { onDone(false) }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(activity.textButton(tr("کیبرد خودم را نگه می‌دارم؛ حباب دیکته را روشن کن", "I'll keep my own keyboard; turn on the dictation bubble")) {
            Monitoring.event("onboarding_bubble_chosen")
            onDone(true)
        }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    // ---- Pieces ---------------------------------------------------------------------------------------

    private fun keyboardReady() = MirzaKeyboard.isOn(activity) && MirzaKeyboard.isInUse(activity) && micAllowed()

    private fun micAllowed() = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hideKeyboard() {
        val field = tryField ?: return
        tryField = null
        activity.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun title(text: String) = activity.text(text, MirzaTokens.Type.h5)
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

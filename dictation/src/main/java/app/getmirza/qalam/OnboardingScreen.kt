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
 *  4. Keyboard, two steps with a picture each: turn Mirza on in Android's list (a switch), then pick it in the
 *     «choose keyboard» window (a radio) and allow the microphone. Cannot go on until all three are done.
 *  4b. Keyboard app only ([keyboardApp]): the last screen, «حالا امتحان کنید»: a field with the Mirza keyboard open
 *      under it and a sentence to say; next to the title «بعداً», which becomes «تمام» once text arrives.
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
    /** The sign-in is done (the panel on the first screen): the Activity goes on with what it does after a sign-in. */
    private val onSignedIn: () -> Unit,
    private val askMicrophone: () -> Unit,
    /** [setUpBubble]: the user chose the floating bubble; the Activity turns it on and opens its setup. */
    private val onDone: (setUpBubble: Boolean) -> Unit,
    /** The keyboard app: the free week at sign-in and the last «کیبرد را امتحان کنید» screen. Qalam keeps its own first run. */
    private val keyboardApp: Boolean = false,
    /** The keyboard app's own icon on its welcome screen (owner, 1 Dec); 0 keeps Mirza's mark. */
    private val welcomeIcon: Int = 0,
) {
    private var step = OnboardingStep.WELCOME
    /** The language and quality chooser of the offline step, while it shows. */
    private var chooser: OfflineCard? = null
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val dots = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var tryField: EditText? = null
    /** What the user dictated on the try screen, shown back on «عالی شد!»; kept when the page is built again (dark mode, a turn). */
    private var triedText: String
        get() = keptTry
        set(value) { keptTry = value }
    /** The three sign-in choices of the welcome screen, while it shows. */
    private var signInPanel: SignInPanel? = null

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
        // On the try screen another keyboard was picked: back to the keyboard step, or the try would use that keyboard.
        if (step == OnboardingStep.TRY && !MirzaKeyboard.isInUse(activity)) show(OnboardingStep.KEYBOARD)
    }

    fun destroy() {
        hideKeyboard()
        MicRequest.onTry = null
        chooser?.destroy()
        signInPanel?.destroy()
        signInPanel = null
    }

    private fun show(requested: OnboardingStep) {
        // The keyboard step passes on by itself when all three are already done (after a restore, or the last one just turned on).
        val next = if (requested == OnboardingStep.KEYBOARD) {
            OnboardingFlow.afterKeyboard(MirzaKeyboard.isOn(activity), MirzaKeyboard.isInUse(activity), micAllowed(), keyboardApp)
        } else requested
        if (next != OnboardingStep.TRY) { hideKeyboard(); MicRequest.onTry = null }
        signInPanel?.destroy()
        signInPanel = null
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
            OnboardingStep.TRY -> tryScreen()
            OnboardingStep.DONE -> doneScreen()
            // The run is done: straight to the home page, which has the try-out field and offers the floating button
            // (owner, 21 Nov).
            OnboardingStep.BUBBLE, OnboardingStep.READY -> onDone(false)
        }
    }

    private fun renderDots() {
        dots.removeAllViews()
        OnboardingFlow.shown(keyboardApp).forEach { s ->
            val on = s.ordinal <= step.ordinal
            dots.addView(View(activity).apply {
                background = UiStyle.rect(if (on) MirzaTokens.Accent.primary else MirzaTokens.divider, activity.dp(3))
            }, LinearLayout.LayoutParams(activity.dp(if (s == step) 24 else 8), activity.dp(6)).apply { marginStart = activity.dp(4); marginEnd = activity.dp(4) })
        }
    }

    // ---- The steps ------------------------------------------------------------------------------------

    /**
     * The first screen signs in right away (owner, 21 Nov: fewer taps). The three ways in are one under another, each
     * with its logo ([SignInPanel]); «بدون حساب» picks offline and goes to its download. Already signed in (a restore):
     * one «ادامه».
     */
    private fun welcome() {
        if (keyboardApp && !api.auth.isSignedIn) return keyboardWelcome()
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
            val panel = SignInPanel(activity, prefs, api, onSignedIn = { online(); onSignedIn() })
            signInPanel = panel
            body.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        if (OfflineSetup.isSupported()) {
            body.addView(activity.textButton(tr("بدون حساب (آفلاین)", "Without an account (offline)")) { choose(ProcessingMode.OFFLINE) }.apply {
                setTextColor(MirzaTokens.textSecondary)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }
    }

    /**
     * The keyboard app's first screen (owner, 1 Dec, flow screen 1): what the keyboard does, then the gift and why one
     * signs in, the ways in (Google on its own row, Telegram and the phone side by side), and offline last.
     */
    private fun keyboardWelcome() {
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(ImageView(activity).apply {
                setImageResource(if (welcomeIcon != 0) welcomeIcon else R.drawable.mirza_mark)
                contentDescription = activity.getString(R.string.keyboard_display_name)
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, activity.dp(MirzaTokens.Radius.CARD).toFloat())
                    }
                }
            }, LinearLayout.LayoutParams(activity.dp(80), activity.dp(80)))
            addView(activity.text(tr("به‌جای تایپ، فارسی حرف بزنید؛\nمیرزا می‌نویسد", "Speak instead of typing;\nMirza writes"), MirzaTokens.Type.h5).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(20) })
            addView(activity.text(tr("در تلگرام، واتس‌اپ و هر برنامه‌ی دیگری", "In Telegram, WhatsApp and any other app"), MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(chip(tr("هدیه‌ی ثبت‌نام", "Sign-up gift")), LinearLayout.LayoutParams(WRAP, WRAP))
            addView(activity.text(tr("یک هفته دیکته‌ی رایگان", "A free week of dictation"), MirzaTokens.Type.subtitle1).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(6) })
            addView(activity.text(Dates.persianDigits(tr("بعد از آن، اشتراک ماهانه از ۹۹ هزار تومان", "After that, monthly plans from 99,000 toman")), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = activity.dp(12) })
        val panel = SignInPanel(activity, prefs, api, onSignedIn = { online(); onSignedIn() }, compact = true)
        signInPanel = panel
        body.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP))
        if (OfflineSetup.isSupported()) {
            body.addView(activity.textButton(tr("ادامه بدون حساب (آفلاین)", "Continue without an account (offline)")) { choose(ProcessingMode.OFFLINE) }.apply {
                setTextColor(MirzaTokens.Accent.primary)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }
    }

    /** A small rounded label in the soft blue: «هدیه‌ی ثبت‌نام». */
    private fun chip(label: String) = activity.text(label, MirzaTokens.Type.label, MirzaTokens.soft(Tone.ACTIVE).text).apply {
        setPadding(activity.dp(10), activity.dp(2), activity.dp(10), activity.dp(2))
        background = UiStyle.rect(MirzaTokens.soft(Tone.ACTIVE).background, activity.dp(12))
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

    /**
     * Two steps (owner, 22 Nov: like SwiftKey). Each is a card with what the user will see in Android: 1. the switch of
     * the keyboard in Android's list; 2. the radio of the keyboard in the «choose keyboard» window, then the microphone.
     * The button always does the next thing.
     */
    private fun keyboard() {
        val keyboardName = activity.getString(R.string.keyboard_display_name)
        val on = MirzaKeyboard.isOn(activity)
        val inUse = MirzaKeyboard.isInUse(activity)
        val mic = micAllowed()
        val card = when {
            !on -> KeyboardStepCard(
                if (keyboardApp) tr("مرحله‌ی ۱ از ۲", "Step 1 of 2") else tr("مرحلهٔ ۱ از ۲", "Step 1 of 2"),
                if (keyboardApp) tr("روشن کردن $keyboardName", "Turn on $keyboardName") else tr("روشن کردن کیبرد میرزا", "Turn on the Mirza keyboard"),
                if (keyboardApp) tr("در صفحه‌ی بعد کلید کنار «$keyboardName» را روشن کنید. اندروید یک هشدار عمومی نشان می‌دهد؛ «تأیید» را بزنید و با دکمه‌ی برگشت به اینجا بیایید.", "On the next screen, switch on “$keyboardName”. Android shows a general warning; tap OK, then come back here with the back button.")
                else tr("در صفحهٔ بعد کلید کنار «$keyboardName» را روشن کنید. اندروید یک هشدار عمومی نشان می‌دهد؛ «تأیید» را بزنید و با دکمهٔ برگشت به اینجا بیایید.", "On the next screen, switch on “$keyboardName”. Android shows a general warning; tap OK, then come back here with the back button."),
                switchRow(keyboardName),
            )
            !inUse -> KeyboardStepCard(
                if (keyboardApp) tr("مرحله‌ی ۲ از ۲", "Step 2 of 2") else tr("مرحلهٔ ۲ از ۲", "Step 2 of 2"),
                if (keyboardApp) tr("انتخاب $keyboardName", "Choose $keyboardName") else tr("انتخاب کیبرد میرزا", "Choose the Mirza keyboard"),
                tr("در پنجره‌ای که باز می‌شود «$keyboardName» را انتخاب کنید.", "In the window that opens, choose “$keyboardName”."),
                radioRow(keyboardName, selected = false),
            )
            else -> KeyboardStepCard(
                tr("مرحلهٔ ۲ از ۲", "Step 2 of 2"),
                tr("اجازهٔ میکروفون", "Allow the microphone"),
                tr("میرزا فقط از وقتی میکروفون کیبرد را می‌زنید تا وقتی دوباره آن را بزنید صدا را می‌شنود.", "Mirza only hears you from when you tap the keyboard's microphone until you tap it again."),
                radioRow(keyboardName, selected = true),
            )
        }
        body.addView(stepBadge(card.badge), LinearLayout.LayoutParams(WRAP, WRAP))
        body.addView(title(card.label), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        body.addView(line(card.help), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.card { addView(card.picture) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        // Keyboard on and chosen: Android's microphone question comes by itself, once, without a tap (owner, 21 Nov).
        // The keyboard app asks on its try screen instead, at the first tap of the keyboard's microphone (owner, 1 Dec).
        if (!keyboardApp && on && inUse && !mic && !micAsked) { micAsked = true; body.post { askMicrophone() } }
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(card.label) {
            when {
                !on -> { Monitoring.event("onboarding_keyboard_list_opened"); MirzaKeyboard.openList(activity) }
                !inUse -> { Monitoring.event("onboarding_keyboard_picker_opened"); MirzaKeyboard.openPicker(activity) }
                else -> askMicrophone()
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /**
     * The last screen of the keyboard app's first run: try the real keyboard right here, before anything else
     * (owner, 30 Nov, after Hamidi's «Friction»: the run ended on Settings, with the account and the prices, and the
     * user never saw Mirza write). The field takes the focus so the Mirza keyboard opens under it; a sentence to say
     * is shown. «بعداً» next to the title skips the try; once text arrives it reads «تمام».
     */
    private fun tryScreen() {
        // The action sits next to the title, not at the bottom: the open keyboard covers the bottom half of the screen.
        // «بعداً» until text arrives, then «تمام».
        val action = activity.textButton(tr("بعداً", "Later")) {
            val text = tryField?.text?.toString().orEmpty()
            Monitoring.event(if (OnboardingFlow.tried(text)) "onboarding_try_done" else "onboarding_try_skipped")
            triedText = text.trim()
            show(OnboardingFlow.afterTry(text))
        }.apply { setTextColor(MirzaTokens.textSecondary) }
        // No microphone yet: the first tap of the keyboard's microphone asks Android here (owner, 1 Dec).
        // Only while this screen is in front: a stopped activity would ask Android behind another app (review, 1 Dec).
        MicRequest.onTry = {
            val front = activity.hasWindowFocus() && !activity.isFinishing
            if (front && !micAllowed()) askMicrophone()
            front
        }
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title(tr("حالا امتحان کنید", "Now try it")), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(action, LinearLayout.LayoutParams(WRAP, WRAP))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        // Below the header: a column that scrolls, so a small screen with the keyboard open still reaches the success line.
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = android.widget.ScrollView(activity).apply { addView(column) }
        body.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        column.addView(line(tr("میکروفون آبی را بزنید و بگویید:", "Tap the blue microphone and say:")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        column.addView(activity.text(tr("«سلام، فردا ساعت ده جلسه داریم. لطفاً گزارش را بیاورید.»", "“Hi, we have a meeting at ten tomorrow. Please bring the report.”"), MirzaTokens.Type.subtitle1, MirzaTokens.textPrimary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        val done = line(tr("دیدید؟ در هر برنامه‌ای همین‌طور می‌نویسد.", "See? It writes like this in any app.")).apply {
            setTextColor(MirzaTokens.Accent.success)
            visibility = View.GONE
        }
        val field = EditText(activity).apply {
            styleOutlined()
            hint = tr("متن اینجا نوشته می‌شود…", "The text is written here…")
            gravity = Gravity.TOP or Gravity.START
            minLines = 2
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val ok = OnboardingFlow.tried(s?.toString().orEmpty())
                    if (ok && done.visibility != View.VISIBLE) scroll.post { scroll.smoothScrollTo(0, done.bottom) }
                    done.visibility = if (ok) View.VISIBLE else View.GONE
                    action.text = if (ok) tr("ادامه", "Continue") else tr("بعداً", "Later")
                    action.setTextColor(if (ok) MirzaTokens.Accent.primary else MirzaTokens.textSecondary)
                }
            })
        }
        tryField = field
        column.addView(field, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        column.addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        // Android shows a keyboard only to a focused window; right after the microphone question it may not have it yet.
        field.requestFocus()
        // Resize as the page's own setting does, so the field and «دیدید؟» stay above the keyboard (review, 1 Dec).
        activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        field.postDelayed({
            if (tryField === field) activity.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }, 300)
        // Each time the window gets the focus back (the app reopened, the microphone question closed) the keyboard is
        // asked for again: Android shows one only to a focused window (seen on the emulator, 1 Dec: it stayed closed).
        field.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
            if (focused && tryField === field) {
                field.requestFocus()
                field.post { WindowCompat.getInsetsController(activity.window, field).show(WindowInsetsCompat.Type.ime()) }
            }
        }
    }

    /**
     * «عالی شد!» (owner, 1 Dec, flow screen 6): the user's own words back, three short tips, and «تمام», which ends the
     * first run (the keyboard app opens its settings).
     */
    private fun doneScreen() {
        body.addView(title(tr("عالی شد!", "Well done!")), LinearLayout.LayoutParams(MATCH, WRAP))
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(android.widget.ScrollView(activity).apply { addView(column) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        if (triedText.isNotEmpty()) {
            column.addView(activity.card { addView(activity.text(triedText, MirzaTokens.Type.body1, MirzaTokens.textPrimary)) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        }
        column.addView(activity.text(tr("چند نکته", "A few tips"), MirzaTokens.Type.subtitle2, MirzaTokens.textPrimary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        for (tip in listOf(
            tr("در هر برنامه‌ای، میکروفون کیبرد را بزنید و حرف بزنید.", "In any app, tap the keyboard's microphone and speak."),
            tr("کلید کره‌ی زمین زبان را عوض می‌کند.", "The globe key changes the language."),
            tr("انگشت را روی فاصله نگه دارید تا نشانگر را جابه‌جا کنید.", "Hold your finger on the space bar to move the cursor."),
        )) {
            column.addView(activity.card(padV = 10) { addView(activity.text(tip, MirzaTokens.Type.body2, MirzaTokens.textSecondary)) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }
        body.addView(activity.primaryButton(tr("تمام", "Done")) {
            Monitoring.event("onboarding_done_tapped")
            onDone(false)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
    }

    /** The small label above a step: «مرحلهٔ ۱ از ۲». */
    private fun stepBadge(label: String) = activity.text(label, MirzaTokens.Type.label, MirzaTokens.Accent.primary).apply {
        setPadding(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(4))
        background = UiStyle.rect(MirzaTokens.soft(Tone.ACTIVE).background, activity.dp(MirzaTokens.Radius.LABEL))
    }

    /** What Android's list shows before the switch is turned on: a keyboard icon, its name and an off switch. */
    private fun switchRow(name: String) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(IconView(activity, Icon.KEYBOARD, MirzaTokens.textPrimary).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)).apply { marginEnd = activity.dp(12) })
        addView(activity.text(name, MirzaTokens.Type.body1, MirzaTokens.textPrimary), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(activity.dp(3), 0, activity.dp(3), 0)
            background = UiStyle.rect(MirzaTokens.grey400, activity.dp(14))
            addView(View(activity).apply { background = UiStyle.oval(MirzaTokens.white) }, LinearLayout.LayoutParams(activity.dp(22), activity.dp(22)))
        }, LinearLayout.LayoutParams(activity.dp(48), activity.dp(28)))
    }

    /** What the «choose keyboard» window shows: a radio, the keyboard icon and its name. */
    private fun radioRow(name: String, selected: Boolean) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val ring = if (selected) MirzaTokens.Accent.primary else MirzaTokens.textSecondary
        addView(View(activity).apply { background = UiStyle.oval(if (selected) ring else 0, ring, activity.dp(2)) },
            LinearLayout.LayoutParams(activity.dp(22), activity.dp(22)).apply { marginEnd = activity.dp(12) })
        addView(IconView(activity, Icon.KEYBOARD, MirzaTokens.textPrimary).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)).apply { marginEnd = activity.dp(12) })
        addView(activity.text(name, MirzaTokens.Type.body1, MirzaTokens.textPrimary), LinearLayout.LayoutParams(0, WRAP, 1f))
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
}

/** The try screen's words for «عالی شد!», for the life of the app (a rebuilt page reads them again). */
private var keptTry = ""

/** One step of the keyboard setup: its small label, title, explanation, and the picture of what the user will see. */
private class KeyboardStepCard(val badge: String, val label: String, val help: String, val picture: View)

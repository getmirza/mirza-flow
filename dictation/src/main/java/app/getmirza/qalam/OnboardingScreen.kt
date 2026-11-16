package app.getmirza.qalam

import app.getmirza.dictation.R
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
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

    /** Signing in finished (the browser came back): on to the keyboard. */
    fun signedIn() {
        if (step == OnboardingStep.SIGN_IN) show(OnboardingFlow.afterSignIn())
    }

    /**
     * Back on this screen (from Android's keyboard list, the «choose keyboard» window, or the microphone question):
     * tick what is now done, and go on by itself once all three are.
     */
    fun refresh() {
        // Back on the try-out: the keyboard opens again, so the microphone is there without a tap.
        if (step == OnboardingStep.TRY) tryField?.let { openKeyboard(it) }
        if (step == OnboardingStep.KEYBOARD) show(OnboardingStep.KEYBOARD)
    }

    fun destroy() {
        hideKeyboard()
        OfflineDownloadRun.release(this)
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
            OnboardingStep.WELCOME -> welcome()
            OnboardingStep.MODE -> mode()
            OnboardingStep.SIGN_IN -> signIn()
            OnboardingStep.DOWNLOAD -> download()
            OnboardingStep.KEYBOARD -> keyboard()
            OnboardingStep.BUBBLE -> bubble()
            OnboardingStep.TRY -> tryWithKeyboard()
            OnboardingStep.READY -> ready()
        }
    }

    private fun renderDots() {
        dots.removeAllViews()
        OnboardingStep.entries.forEach { s ->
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
        body.addView(activity.primaryButton(tr("شروع", "Start")) { show(OnboardingFlow.afterWelcome()) }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** The choice of processing, made once. Offline is off on a phone without an engine pack, and says why. */
    private fun mode() {
        val supported = OfflineSetup.isSupported()
        body.addView(title(tr("میرزا را چطور استفاده کنید؟", "How will you use Mirza?")))
        body.addView(line(tr("یکی را انتخاب کنید.", "Choose one.")), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.card {
            addView(activity.text(tr("آفلاین", "Offline"), MirzaTokens.Type.subtitle2))
            addView(activity.text(offlineSizeLine(tr("بدون حساب. موتور دیکته (حدود %s مگابایت) روی گوشی ذخیره می‌شود. دقتش کمتر از آنلاین است و متن مرتب نمی‌شود.", "No account. The dictation engine (about %s MB) is kept on the phone. It's less accurate than online and doesn't tidy the text.")), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            addView(activity.text(tr("آنلاین", "Online"), MirzaTokens.Type.subtitle2).apply { setPadding(0, activity.dp(12), 0, 0) })
            addView(activity.text(tr("با حساب میرزا وارد می‌شوید. دقت بیشتر و متن مرتب‌شده.", "Sign in to your Mirza account. More accurate, and the text is tidied."), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        if (!supported) {
            body.addView(activity.text(tr("این گوشی از دیکتهٔ آفلاین پشتیبانی نمی‌کند.", "This phone doesn't support offline dictation."), MirzaTokens.Type.caption, MirzaTokens.Accent.error),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        }
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(tr("آنلاین (با حساب میرزا)", "Online (with a Mirza account)")) { choose(ProcessingMode.ONLINE) }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(activity.secondaryButton(tr("آفلاین (بدون حساب)", "Offline (no account)")) { choose(ProcessingMode.OFFLINE) }.apply {
            isEnabled = supported
            alpha = if (supported) 1f else 0.4f
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private fun choose(mode: ProcessingMode) {
        prefs.useOfflineModel = mode == ProcessingMode.OFFLINE
        Monitoring.event("onboarding_mode_chosen", mapOf("mode" to mode.name.lowercase()))
        show(OnboardingFlow.afterMode(mode, api.auth.isSignedIn, OfflineSetup.isReady(activity)))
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
        addBack()
        body.addView(activity.text(tr("ضبط‌ها همیشه روی گوشی شما می‌مانند. متن و خلاصه در حساب میرزای شما نگه داشته می‌شوند.", "Recordings always stay on your phone. Text and summaries are kept in your Mirza account."), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    /**
     * The offline engine, downloaded here. It runs in [OfflineDownloadRun], so a rebuilt page joins the download that
     * is already running. A failure or a cancel stays on this step with the error and the way out.
     */
    private fun download() {
        val bar = GradientBar(activity).apply { visibility = View.GONE }
        val state = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
        val actions = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(title(tr("دانلود موتور دیکته", "Download the dictation engine")))
        body.addView(line(offlineSizeLine(tr("حدود %s مگابایت، فقط یک بار. بعد از دانلود بدون اینترنت و بدون حساب دیکته می‌کنید. مدل سبک‌تر یا دقیق‌تر را بعداً در تنظیمات انتخاب کنید.", "About %s MB, once. After the download you dictate without internet and without an account. Pick a lighter or more accurate model later in Settings."))),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(state)
            addView(bar, LinearLayout.LayoutParams(MATCH, activity.dp(4)).apply { topMargin = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(actions, LinearLayout.LayoutParams(MATCH, WRAP))

        fun downloading(fraction: Float) {
            bar.visibility = View.VISIBLE
            bar.fraction = if (fraction < 0) null else fraction
            state.setTextColor(MirzaTokens.textSecondary)
            state.text = if (fraction < 0) tr("در حال دانلود…", "Downloading…")
            else Dates.persianDigits(tr("در حال دانلود… ٪${(fraction * 100).toInt()}", "Downloading… ${(fraction * 100).toInt()}%"))
            actions.removeAllViews()
            actions.addView(activity.textButton(tr("انصراف", "Cancel")) {
                OfflineDownloadRun.cancel()
                state.text = tr("در حال لغو…", "Cancelling…")
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        fun failed(message: String) {
            bar.visibility = View.GONE
            state.text = message
            state.setTextColor(MirzaTokens.Accent.error)
            actions.removeAllViews()
            actions.addView(activity.primaryButton(tr("تلاش دوباره", "Try again")) { show(OnboardingStep.DOWNLOAD) }, LinearLayout.LayoutParams(MATCH, WRAP))
            actions.addView(activity.textButton(tr("تغییر به حالت آنلاین", "Switch to online")) { show(OnboardingStep.MODE) }.apply {
                setTextColor(MirzaTokens.textSecondary)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }

        // Replaces the handlers of a page that was rebuilt before; the download keeps running.
        OfflineDownloadRun.owner = this
        OfflineDownloadRun.onProgress = { p -> if (step == OnboardingStep.DOWNLOAD && !activity.isDestroyed && !OfflineDownloadRun.cancelRequested) downloading(p) }
        OfflineDownloadRun.onFinished = { outcome ->
            if (step == OnboardingStep.DOWNLOAD && !activity.isDestroyed) when (outcome) {
                OfflineDownloadRun.Outcome.Ready -> show(OnboardingFlow.afterDownload(ready = true))
                OfflineDownloadRun.Outcome.Cancelled -> failed(tr("دانلود لغو شد.", "The download was cancelled."))
                is OfflineDownloadRun.Outcome.Failed -> failed(outcome.message)
            }
        }
        downloading(-1f)
        OfflineDownloadRun.startOrJoin(activity)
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
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(label) {
            when {
                !on -> { Monitoring.event("onboarding_keyboard_list_opened"); MirzaKeyboard.openList(activity) }
                !inUse -> { Monitoring.event("onboarding_keyboard_picker_opened"); MirzaKeyboard.openPicker(activity) }
                else -> askMicrophone()
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** Optional: keep the user's own keyboard and use the floating button in other apps. Either answer goes on. */
    private fun bubble() {
        body.addView(title(tr("می‌خواهی کیبرد فعلی‌ات را نگه داری؟", "Do you want to keep your current keyboard?")))
        body.addView(activity.card {
            addView(activity.text(tr("با دکمهٔ شناور می‌توانی در برنامه‌های دیگر با صدا بنویسی، بدون عوض کردن کیبوردت.", "With the floating button you can write with your voice in other apps, without changing your keyboard."), MirzaTokens.Type.body1, MirzaTokens.textSecondary))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(tr("فعال کردن دکمهٔ شناور", "Turn on the floating button")) { answerBubble(true) }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(activity.textButton(tr("فعلاً نمی‌خواهم", "Not now")) { answerBubble(false) }.apply { setTextColor(MirzaTokens.textSecondary) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private fun answerBubble(chosen: Boolean) {
        prefs.onboardingBubble = chosen
        Monitoring.event(if (chosen) "onboarding_bubble_chosen" else "onboarding_bubble_declined")
        show(OnboardingFlow.afterBubble())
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
                done.text = if (DictationEngines.lastWasOffline) tr("✓ نوشته شد. در تلگرام، واتس‌اپ و هر برنامهٔ دیگری هم همین‌طور است.", "✓ Written. It works the same way in Telegram, WhatsApp and any other app.")
                else tr("✓ نوشته و مرتب شد. در تلگرام، واتس‌اپ و هر برنامهٔ دیگری هم همین‌طور است.", "✓ Written and tidied. It works the same way in Telegram, WhatsApp and any other app.")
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
        next = activity.primaryButton(tr("ادامه", "Continue")) { show(OnboardingFlow.afterTry()) }.apply { visibility = View.GONE }
        body.addView(next, LinearLayout.LayoutParams(MATCH, WRAP))
        skip = activity.textButton(tr("رد کردن", "Skip")) {
            Monitoring.event("onboarding_try_skipped", mapOf("with" to "keyboard"))
            show(OnboardingFlow.afterTry())
        }.apply { setTextColor(MirzaTokens.textSecondary) }
        body.addView(skip, LinearLayout.LayoutParams(MATCH, WRAP))
        // Open the keyboard at once, so the microphone is right there. The window may not have focus yet (just back
        // from Android's settings), so it asks again a moment later; a tap on the field opens it too.
        field.requestFocus()
        openKeyboard(field)
        field.postDelayed({ if (tryField === field && step == OnboardingStep.TRY) openKeyboard(field) }, 600)
    }

    private fun openKeyboard(field: EditText) {
        field.requestFocus()
        WindowCompat.getInsetsController(activity.window, field).show(WindowInsetsCompat.Type.ime())
        activity.getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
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
        body.addView(activity.primaryButton(activity.getString(R.string.onboarding_finish)) { onDone(prefs.onboardingBubble) }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    // ---- Pieces ---------------------------------------------------------------------------------------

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
        val mb = OfflineModels.downloadMb(OfflineModels.current(activity), EnginePack.isInstalled(activity))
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

/**
 * The offline download, run once for the whole app. A page rebuilt by a turn of the phone asks again and joins the
 * download that is running, so two downloads never write the same file. Events: started, finished, failed (reason).
 */
private object OfflineDownloadRun {
    sealed class Outcome {
        object Ready : Outcome()
        object Cancelled : Outcome()
        class Failed(val reason: String, val message: String) : Outcome()
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile private var cancelled = false
    val cancelRequested get() = cancelled

    /** The screen whose handlers are set; only it may clear them, so an old page closing late cannot wipe a new one's. */
    @Volatile var owner: Any? = null

    fun release(screen: Any) {
        if (owner !== screen) return
        owner = null
        onProgress = {}
        onFinished = {}
    }

    /** The page on screen; each page that shows the step replaces these. */
    @Volatile var onProgress: (Float) -> Unit = {}
    @Volatile var onFinished: (Outcome) -> Unit = {}

    fun cancel() {
        cancelled = true
    }

    /** Starts the download, unless one is running already (then it simply carries on). */
    @Synchronized
    fun startOrJoin(context: Context) {
        if (running) return
        running = true
        cancelled = false
        val app = context.applicationContext
        Monitoring.event("onboarding_download_started")
        Thread({
            val outcome = attempt(app)
            when (outcome) {
                Outcome.Ready -> Monitoring.event("onboarding_download_finished")
                Outcome.Cancelled -> Monitoring.event("onboarding_download_failed", mapOf("reason" to "cancelled"))
                is Outcome.Failed -> Monitoring.event("onboarding_download_failed", mapOf("reason" to outcome.reason))
            }
            main.post {
                running = false
                onFinished(outcome)
            }
        }, "mirza-onboarding-download").start()
    }

    private fun attempt(app: Context): Outcome = try {
        OfflineSetup.download(app, isCancelled = { cancelled }) { p -> main.post { onProgress(p) } }
        when {
            OfflineSetup.isReady(app) -> Outcome.Ready
            cancelled -> Outcome.Cancelled
            else -> Outcome.Failed("incomplete", tr("دانلود کامل نشد.", "The download didn't finish."))
        }
    } catch (e: Exception) {
        if (cancelled) Outcome.Cancelled
        else {
            Report.problem("onboarding_download_failed", e.message ?: e::class.java.simpleName, e)
            Outcome.Failed(e::class.java.simpleName, UserErrors.text(e, tr("دانلود نشد", "Download failed")))
        }
    }
}

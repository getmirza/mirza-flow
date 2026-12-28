package app.getmirza.qalam

import app.getmirza.dictation.R
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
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
 *  4b. Keyboard app only ([keyboardApp]): «حالا امتحان کنید»: a field with the Mirza keyboard open under it, a
 *      sentence to say, and one full-width button at the bottom: «رد شدن», which becomes «ادامه» once text arrives.
 *  4c. Keyboard app only: the closing screen, «آماده است!», with three tips and «شروع کنید» (owner, 3 Dec).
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
    /** The keyboard app: the free week at sign-in and the last «کیبورد را امتحان کنید» screen. Qalam keeps its own first run. */
    private val keyboardApp: Boolean = false,
    /** The keyboard app's own icon on its welcome screen (owner, 1 Dec); 0 keeps Mirza's mark. */
    private val welcomeIcon: Int = 0,
    /** False: no keyboard step; the run ends after sign-in or the download (Qalam, owner 24 Nov: the keyboard left it). */
    private val keyboardStep: Boolean = true,
    /**
     * Qalam (owner, 27 Dec: the first run is annoying): one page and no more. It shows what comes out of a meeting, the
     * ways to sign in, and a way straight into the app; nothing is downloaded before the user has something to write.
     */
    private val onePage: Boolean = false,
) {
    private var step = OnboardingStep.WELCOME
    /** When the current step appeared, for the seconds spent on it in the funnel events. */
    private var stepShownAtMs = 0L
    /** The language and quality chooser of the offline step, while it shows. */
    private var chooser: OfflineCard? = null
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val dots = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var tryField: EditText? = null
    /** The three sign-in choices of the welcome screen, while it shows. */
    private var signInPanel: SignInPanel? = null
    /** Post-first-dictation offline backup card shown on the closing screen when applicable. */
    private var fallbackCard: OfflineFallbackCard? = null

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(MirzaTokens.background)
        isClickable = true // nothing behind it can be tapped
        val pad = activity.dp(24)
        setPadding(pad, pad, pad, pad)
        addView(dots, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = activity.dp(if (onePage) 0 else 16) })
    }

    init {
        if (prefs.firstOpenAtMs == 0L) prefs.firstOpenAtMs = System.currentTimeMillis()
        // A turn of the phone or a change to dark mode builds the page again: it goes on where it was.
        show(OnboardingFlow.restore(prefs.onboardingStep, api.auth.isSignedIn, OfflineSetup.isReady(activity), onePage))
    }

    private var micAsked = false

    /** Signing in finished (the browser came back): on to the keyboard. */
    fun signedIn() {
        FirstRun.of(prefs).step(FirstRun.Step.SIGN_IN, FirstRun.Result.DONE)
        // The account's keyboard settings are read while the person turns the keyboard on (see [accountSettings]).
        KeyboardSettingsExtras.accountSettings?.prefetch(activity)
        if (step == OnboardingStep.WELCOME || step == OnboardingStep.SIGN_IN) show(OnboardingFlow.afterSignIn())
    }

    /**
     * Back on this screen (from Android's keyboard list, the «choose keyboard» window, or the microphone question):
     * tick what is now done, and go on by itself once all three are.
     */
    fun refresh() {
        // Back from a pack import with the model on the phone: no download needed, on to the keyboard.
        if (step == OnboardingStep.DOWNLOAD) {
            val next = OnboardingFlow.onReturn(step, OfflineSetup.isReady(activity))
            if (next != step) return show(next)
        }
        if (step == OnboardingStep.KEYBOARD) show(OnboardingStep.KEYBOARD)
        // On the try screen another keyboard was picked: back to the keyboard step, or the try would use that keyboard.
        if (step == OnboardingStep.TRY && !MirzaKeyboard.isInUse(activity)) show(OnboardingStep.KEYBOARD)
        if (step == OnboardingStep.CLOSING) fallbackCard?.refresh()
    }

    /**
     * The Activity went out of sight (home button, another app, the phone locked) while the first run showed: the
     * step and the seconds on it say where people give up or go to Android's settings and do not come back.
     * Not sent for a turn of the phone, which builds the page again (the Activity checks that).
     */
    fun stopped() {
        if (stepShownAtMs == 0L) return
        Monitoring.event("onboarding_leave", OnboardingFlow.leaveProps(step, System.currentTimeMillis() - stepShownAtMs))
    }

    fun destroy() {
        hideKeyboard()
        MicRequest.onTry = null
        TryMark.onWritten = null // the mark itself stays: a turn of the phone builds the try screen again
        chooser?.destroy()
        signInPanel?.destroy()
        signInPanel = null
        KeyboardSettingsExtras.models?.detach()
        fallbackCard?.destroy()
        fallbackCard = null
    }

    private fun show(requested: OnboardingStep) {
        // The keyboard step passes on by itself when all three are already done (after a restore, or the last one just turned on).
        val next = if (requested == OnboardingStep.KEYBOARD) {
            OnboardingFlow.afterKeyboard(MirzaKeyboard.isOn(activity), MirzaKeyboard.isInUse(activity), micAllowed(), keyboardApp, keyboardStep,
                askFrom = KeyboardSettingsExtras.previousKeyboard?.answered(activity) == false, askModels = askModels())
        } else requested
        // The try screen shares a small phone with the open keyboard: less room around the page there (review, 3 Dec).
        val pad = activity.dp(24)
        val edge = if (next == OnboardingStep.TRY) activity.dp(8) else pad
        view.setPadding(pad, edge, pad, edge)
        // Leaving the models page: a voice download still running must not open its recording over the next page.
        if (step == OnboardingStep.MODELS && next != OnboardingStep.MODELS) KeyboardSettingsExtras.models?.detach()
        if (next != OnboardingStep.TRY) { hideKeyboard(); MicRequest.onTry = null; TryMark.onWritten = null; TryMark.reset(); TryMark.listening = true; keptTryText = "" }
        signInPanel?.destroy()
        signInPanel = null
        fallbackCard?.destroy()
        fallbackCard = null
        val changed = next != step || body.childCount == 0
        val from = if (stepShownAtMs == 0L) null else step
        val spent = if (stepShownAtMs == 0L) 0L else System.currentTimeMillis() - stepShownAtMs
        step = next
        if (changed) stepShownAtMs = System.currentTimeMillis()
        prefs.onboardingStep = next.name
        if (changed) {
            Monitoring.event("onboarding_step", OnboardingFlow.stepProps(next, from, spent))
            // The funnel (owner, 2 Dec): the try screen comes only once the keyboard is on and chosen.
            if (next == OnboardingStep.TRY) FirstRun.of(prefs).apply {
                step(FirstRun.Step.ENABLE_KEYBOARD, FirstRun.Result.DONE)
                step(FirstRun.Step.PICK_KEYBOARD, FirstRun.Result.DONE)
            }
            Monitoring.screen("onboarding_${next.name.lowercase()}")
        }
        renderDots()
        body.removeAllViews()
        when (next) {
            OnboardingStep.WELCOME, OnboardingStep.MODE, OnboardingStep.SIGN_IN -> welcome()
            OnboardingStep.DOWNLOAD -> download()
            OnboardingStep.KEYBOARD -> keyboard()
            OnboardingStep.FROM -> from()
            OnboardingStep.MODELS -> models()
            OnboardingStep.TRY -> tryScreen()
            OnboardingStep.CLOSING -> closing()
            // The run is done (DONE: the «عالی شد!» page of 1 Dec, dropped the same day): straight to the home page, which has the try-out field and offers the floating button
            // (owner, 21 Nov).
            OnboardingStep.BUBBLE, OnboardingStep.DONE, OnboardingStep.READY -> onDone(false)
        }
    }

    private fun renderDots() {
        dots.removeAllViews()
        if (onePage) return
        OnboardingFlow.shown(keyboardApp, keyboardStep, fromStep = KeyboardSettingsExtras.previousKeyboard != null, modelsStep = KeyboardSettingsExtras.models != null).forEach { s ->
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
        if (onePage && !api.auth.isSignedIn) return meetingWelcome()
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

    /** Qalam's only first-run page ([onePage]): the result first, then the ways in. */
    private fun meetingWelcome() {
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        // On a short screen the way in without an account must still be in sight, so the mark and the last line go.
        val short = activity.resources.configuration.screenHeightDp < SHORT_SCREEN_DP
        if (!short) column.addView(ImageView(activity).apply { setImageResource(R.drawable.mirza_mark); contentDescription = tr("میرزا", "Mirza") },
            LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        AppIdentity.tagline?.let { does ->
            val name = AppIdentity.displayName
            column.addView(activity.text(tr("${name.fa}: ${does.fa}", "${name.en}: ${does.en}"), MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(if (short) 0 else 8) })
        }
        column.addView(title(tr("جلسه را ضبط کنید؛\nصورت‌جلسه‌اش را بگیرید", "Record the meeting;\nget its minutes")).apply {
            gravity = Gravity.CENTER
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        column.addView(sampleMinutes(short), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        column.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        val panel = SignInPanel(activity, prefs, api, onSignedIn = { online(); onSignedIn() }, compact = true, leadPrimary = true)
        signInPanel = panel
        column.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        column.addView(activity.textButton(tr("فعلاً بدون ورود", "Not now, without signing in")) {
            prefs.useOfflineModel = false
            Monitoring.event("onboarding_mode_chosen", mapOf("mode" to "later"))
            FirstRun.of(prefs).step(FirstRun.Step.SIGN_IN, FirstRun.Result.SKIPPED)
            onDone(false)
        }.apply { minHeight = activity.dp(48); gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP))
        if (!short) column.addView(activity.text(tr("ضبط بدون ورود هم کار می‌کند.", "Recording works without signing in too."), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(android.widget.ScrollView(activity).apply { isFillViewport = true; addView(column) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    /** What comes out of a meeting, as a made-up example that says it is one; on a [short] screen only its tasks. */
    private fun sampleMinutes(short: Boolean) = activity.card(padV = 16) {
        fun part(heading: String, vararg lines: String) {
            addView(activity.text(heading, MirzaTokens.Type.subtitle2), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
            lines.forEach { addView(activity.text("•  $it", MirzaTokens.Type.body2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }) }
        }
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(tr("صورت‌جلسه‌ی هفتگی فروش", "Weekly sales minutes"), MirzaTokens.Type.subtitle1))
                addView(activity.text(tr("از ۴۵ دقیقه ضبط", "From a 45-minute recording"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(chip(tr("نمونه", "Example")))
        })
        if (!short) part(tr("تصمیم‌ها", "Decisions"), tr("قیمت تازه از اول ماه اجرا می‌شود.", "The new price starts next month."))
        part(tr("کارها", "Tasks"),
            tr("سارا: فهرست مشتری‌ها، تا شنبه", "Sara: the customer list, by Saturday"),
            tr("رضا: متن اطلاعیه، تا دوشنبه", "Reza: the announcement, by Monday"))
    }

    /**
     * The keyboard app's first screen (owner, 1 Dec, flow screen 1): what the keyboard does, then the gift and why one
     * signs in, the ways in (Google on its own row, Telegram and the phone side by side), and offline last.
     */
    private fun keyboardWelcome() {
        // Owner, 3 Dec (alpha72 phone): say the two choices plainly — online, best quality, a free week after signing
        // in (its ways in grouped under it, the first one the main button); offline, free for ever, no account, on the
        // phone (one line, owner 4 Dec; its size is on the download step).
        val choices = OnboardingFlow.welcomeChoices()
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        column.addView(LinearLayout(activity).apply {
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
            }, LinearLayout.LayoutParams(activity.dp(64), activity.dp(64)))
            addView(activity.text(tr("به‌جای تایپ، فارسی حرف بزنید؛\nمیرزا می‌نویسد", "Speak instead of typing;\nMirza writes"), MirzaTokens.Type.h5).apply {
                gravity = Gravity.CENTER
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true) // API 28 call on 26+ (review of alpha73)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
            addView(activity.text(tr("در تلگرام، واتس‌اپ و هر برنامه‌ی دیگری", "In Telegram, WhatsApp and any other app"), MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { bottomMargin = activity.dp(16) })
        // Online: the recommended way, with the ways in under it.
        column.addView(activity.card(padV = 16) {
            addView(choiceHead(choices.onlineTitle, tr("بهترین کیفیت", "Best quality")))
            addView(activity.text(choices.onlineLine, MirzaTokens.Type.body2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            val panel = SignInPanel(activity, prefs, api, onSignedIn = { online(); onSignedIn() }, compact = true, leadPrimary = true, showTerms = false)
            signInPanel = panel
            addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        })
        // Offline: free for ever. Owner, 4 Dec (after alpha75): one line, and a plain link, not a second button.
        if (OfflineSetup.isSupported()) column.addView(activity.card(padV = 16) {
            addView(choiceHead(choices.offlineTitle, tr("رایگان", "Free")))
            addView(activity.text(choices.offlineLine, MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            addView(activity.textButton(choices.offlineAction) { choose(ProcessingMode.OFFLINE) }.apply { minHeight = activity.dp(48) },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = activity.dp(4); gravity = Gravity.CENTER_HORIZONTAL }) // centred (owner, 4 Dec)
        })
        // The terms line at the very bottom of the screen, under both ways (owner, 4 Dec, after alpha75).
        column.addView(signInTermsLine(activity), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        // The quality-counts text and its switch live only in the privacy page (owner, 22 Dec 2026), not on this screen.
        body.addView(android.widget.ScrollView(activity).apply {
            isFillViewport = true
            addView(column)
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    /** A choice's name with a small soft tag beside it. */
    private fun choiceHead(title: String, tag: String) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(activity.text(title, MirzaTokens.Type.h6).apply { androidx.core.view.ViewCompat.setAccessibilityHeading(this, true) })
        addView(chip(tag), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = activity.dp(8) })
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
        if (mode == ProcessingMode.OFFLINE && !api.auth.isSignedIn) FirstRun.of(prefs).step(FirstRun.Step.SIGN_IN, FirstRun.Result.SKIPPED)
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
        // «سبک» is chosen from the start (alpha62): one tap on «ادامه» downloads it and goes on once it is on the phone.
        var goOnWhenReady = false
        var card: OfflineCard? = null
        val next = activity.primaryButton(tr("ادامه", "Continue")) {
            if (OfflineSetup.isReady(activity)) show(OnboardingFlow.afterDownload(ready = true))
            else if (card?.downloadPreselected() == true) goOnWhenReady = true
        }
        chooser?.destroy()
        val made = OfflineCard(activity, prefs, chooserOnly = true) {
            val ready = OfflineSetup.isReady(activity)
            when (OnboardingFlow.downloadWait(goOnWhenReady && step == OnboardingStep.DOWNLOAD, ready, ModelDownloads.state != null)) {
                OnboardingFlow.DownloadWait.GO_ON -> {
                    goOnWhenReady = false
                    next.post { show(OnboardingFlow.afterDownload(ready = true)) }
                }
                OnboardingFlow.DownloadWait.STOP -> goOnWhenReady = false // a failed download ends the wait
                OnboardingFlow.DownloadWait.WAIT -> Unit
            }
            // No network (coordinator, 2 Dec): no download is offered; the file from another phone is the way on.
            val online = OfflineEngine.isOnline(activity)
            val can = ready || (card?.preselected != null && online)
            next.isEnabled = can
            next.alpha = if (can) 1f else 0.4f
            // On mobile data the button says so, with the size, before the download (review of alpha62).
            val metered = activity.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == true
            next.text = if (ready) tr("ادامه", "Continue")
                else OnboardingFlow.downloadLabel(metered && ModelDownloads.state == null, card?.preselected?.let { OfflineModels.downloadMb(activity, it) }, online)
        }
        card = made
        chooser = made
        body.addView(android.widget.ScrollView(activity).apply { addView(made.view) }, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = activity.dp(8) })
        body.addView(next, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.textButton(tr("تغییر به حالت آنلاین", "Switch to online")) { show(OnboardingStep.WELCOME) }.apply {
            setTextColor(MirzaTokens.textSecondary)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        made.refresh()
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
                tr("مرحله‌ی ۱ از ۲", "Step 1 of 2"),
                if (keyboardApp) tr("روشن کردن $keyboardName", "Turn on $keyboardName") else tr("روشن کردن کیبورد میرزا", "Turn on the Mirza keyboard"),
                tr("در صفحه‌ی بعد کلید کنار «$keyboardName» را روشن کنید. اندروید یک هشدار عمومی نشان می‌دهد؛ «تأیید» را بزنید و با دکمه‌ی برگشت به اینجا بیایید.", "On the next screen, switch on “$keyboardName”. Android shows a general warning; tap OK, then come back here with the back button."),
                switchRow(keyboardName),
            )
            !inUse -> KeyboardStepCard(
                tr("مرحله‌ی ۲ از ۲", "Step 2 of 2"),
                if (keyboardApp) tr("انتخاب $keyboardName", "Choose $keyboardName") else tr("انتخاب کیبورد میرزا", "Choose the Mirza keyboard"),
                tr("در پنجره‌ای که باز می‌شود «$keyboardName» را انتخاب کنید.", "In the window that opens, choose “$keyboardName”."),
                radioRow(keyboardName, selected = false),
            )
            else -> KeyboardStepCard(
                tr("مرحله‌ی ۲ از ۲", "Step 2 of 2"),
                tr("اجازه‌ی میکروفون", "Allow the microphone"),
                tr("میرزا فقط از وقتی میکروفون کیبورد را می‌زنید تا وقتی دوباره آن را بزنید صدا را می‌شنود.", "Mirza only hears you from when you tap the keyboard's microphone until you tap it again."),
                radioRow(keyboardName, selected = true),
            )
        }
        body.addView(stepBadge(card.badge), LinearLayout.LayoutParams(WRAP, WRAP))
        body.addView(title(card.label), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        body.addView(line(card.help), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        val act = {
            when {
                !on -> { Monitoring.event("onboarding_keyboard_list_opened"); MirzaKeyboard.openList(activity) }
                !inUse -> { Monitoring.event("onboarding_keyboard_picker_opened"); MirzaKeyboard.openPicker(activity) }
                else -> askMicrophone()
            }
        }
        // The picture of the row looks like the row of Android's list: a tap on it does what the button does (owner,
        // 15 Dec 2026: «روی کیبورد صوتی میرزا میزنم، تنظیمات باز نمی‌شود»).
        body.addView(activity.card { addView(card.picture) }.apply {
            isClickable = true
            foreground = pressable(activity) // the card keeps its own background
            contentDescription = card.label
            setOnClickListener { act() }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        // Keyboard on and chosen: Android's microphone question comes by itself, once, without a tap (owner, 21 Nov).
        // The keyboard app asks on its try screen instead, at the first tap of the keyboard's microphone (owner, 1 Dec).
        if (!keyboardApp && on && inUse && !mic && !micAsked) { micAsked = true; body.post { askMicrophone() } }
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(card.label) { act() }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** «قبلاً با کدام کیبورد تایپ می‌کردید؟» (owner, 15 Dec 2026; see [OnboardingFlow.afterFrom]). */
    private fun from() {
        val page = KeyboardSettingsExtras.previousKeyboard ?: return show(OnboardingFlow.afterFrom())
        val offer = KeyboardSettingsExtras.accountSettings
        if (offer != null && api.auth.isSignedIn && accountOffer != false) return accountSettings(offer)
        body.addView(title(tr("با کدام چیدمان کیبورد راحت‌ترید؟", "Which keyboard layout do you find easiest?")), LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(line(tr("کیبورد را شبیه آن می‌چینیم تا مطابق همان عادت تایپ کنید. (بعداً هم می‌توانید در تنظیمات اپ این انتخاب را تغییر دهید)", "We lay out the keyboard like it, so you type the way you are used to. (You can change this later in the app settings.)")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.card { addView(page.choices(activity)) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton(tr("ادامه", "Continue")) {
            page.done(activity) // it reports the choice, and whether it was the keyboard the phone used before
            show(OnboardingFlow.afterFrom(askModels()))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** Whether the account's settings are offered in place of the layout question; null until the account answered. */
    private var accountOffer: Boolean? = null

    /**
     * «استفاده از تنظیمات حسابم» (owner, 22 Dec 2026): a signed-in person whose account already keeps keyboard settings
     * is not asked the layout question. The account's settings are offered, chosen by default, with «تنظیم از نو»
     * under them. An account with none, no network or any failure goes on to the question: nothing here can hold the
     * first run ([AccountSettingsOffer] answers within seconds).
     */
    private fun accountSettings(offer: AccountSettingsOffer) {
        fun back() { if (step == OnboardingStep.FROM && !activity.isDestroyed) show(OnboardingStep.FROM) }
        body.addView(title(tr("تنظیمات کیبورد", "Keyboard settings")), LinearLayout.LayoutParams(MATCH, WRAP))
        if (accountOffer == null) {
            body.addView(line(tr("در حال خواندن تنظیمات حساب شما…", "Reading your account's settings…")), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
            return offer.available(activity) { has -> accountOffer = has; back() }
        }
        body.addView(line(tr("تنظیمات کیبورد شما روی حسابتان ذخیره است. می‌توانید همان‌ها را روی این گوشی هم داشته باشید.", "Your keyboard settings are saved on your account. You can have the same ones on this phone.")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        var useAccount = true
        fun choice(text: String, account: Boolean) = RadioButton(activity).apply {
            id = View.generateViewId()
            this.text = text
            setTextColor(MirzaTokens.textPrimary)
            textSize = 16f
            minHeight = activity.dp(48)
            buttonTintList = ColorStateList.valueOf(MirzaTokens.Accent.primary)
            isChecked = account
            setOnClickListener { useAccount = account }
        }
        body.addView(activity.card {
            addView(RadioGroup(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(choice(tr("استفاده از تنظیمات حسابم", "Use my account's settings"), account = true), LinearLayout.LayoutParams(MATCH, WRAP))
                addView(choice(tr("تنظیم از نو", "Set up from scratch"), account = false), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        var busy = false
        body.addView(activity.primaryButton(tr("ادامه", "Continue")) {
            if (busy) return@primaryButton
            if (!useAccount) {
                offer.fresh(activity)
                accountOffer = false
                return@primaryButton back()
            }
            busy = true
            offer.use(activity) { ok ->
                accountOffer = false
                if (step != OnboardingStep.FROM || activity.isDestroyed) return@use
                // Taken: the layout question is answered. Not taken: the question is asked, as without an account.
                if (ok) show(OnboardingFlow.afterFrom(askModels()))
                else { Snack.show(activity, tr("تنظیمات حساب خوانده نشد. همین‌جا تنظیم کنید.", "Could not read your account's settings. Set up here.")); back() }
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun askModels() = KeyboardSettingsExtras.models?.answered(activity) == false

    /** «مدل‌های میرزا» (owner, 15 Dec 2026; see [OnboardingFlow.afterModels]). */
    private fun models() {
        val page = KeyboardSettingsExtras.models ?: return show(OnboardingFlow.afterModels())
        body.addView(title(tr("مدل‌های میرزا", "Mirza's models")), LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(line(tr("با این‌ها سوایپ و پیشنهاد کلمه دقیق‌تر می‌شود و دیکته فقط صدای شما را می‌نویسد. روی همین گوشی می‌مانند.",
            "With these, swipe and word suggestions get more accurate and dictation writes only your voice. They stay on this phone.")),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        val rows = activity.card()
        fun fill() { rows.removeAllViews(); rows.addView(page.view(activity) { if (step == OnboardingStep.MODELS) fill() }) }
        fill()
        body.addView(rows, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        var started = false
        body.addView(activity.primaryButton(tr("دانلود و ادامه", "Download and continue")) {
            if (started) return@primaryButton
            started = true
            // The voice model downloads and the recording opens; the run goes on when that is over (owner, 15 Dec 2026).
            page.download(activity) { if (step == OnboardingStep.MODELS) show(OnboardingFlow.afterModels()) }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(activity.textButton(tr("بعداً", "Later")) {
            page.later(activity)
            show(OnboardingFlow.afterModels())
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    /**
     * The last screen of the keyboard app's first run: try the real keyboard right here, before anything else
     * (owner, 30 Nov, after Hamidi's «Friction»: the run ended on Settings, with the account and the prices, and the
     * user never saw Mirza write). The field takes the focus so the Mirza keyboard opens under it; a sentence to say
     * is shown. One button at the bottom: «رد شدن» skips the try; once dictated text arrives a short line says it
     * worked and the button reads «ادامه», which goes to the closing screen (owner, 3 Dec).
     */
    private fun tryScreen() {
        // Owner, 3 Dec: one full-width button at the bottom (the window resizes, so it stays above the open keyboard,
        // in thumb reach): «رد شدن» until dictated text came, then «ادامه». The small «تمام» beside the title is gone:
        // one way on, not two.
        lateinit var action: TextView
        fun leave() {
            val text = tryField?.text?.toString().orEmpty()
            Monitoring.event(if (OnboardingFlow.tried(text, TryMark.dictated)) "onboarding_try_done" else "onboarding_try_skipped")
            OnboardingFlow.leaveTry(FirstRun.of(prefs), text, TryMark.dictated)
            show(OnboardingFlow.afterTry(text))
        }
        fun styleAction(text: String) {
            val b = OnboardingFlow.tryButton(text, TryMark.dictated)
            action.text = b.label
            if (b.primary) {
                action.setTextColor(UiStyle.onFilled())
                action.background = UiStyle.filledBg(activity)
            } else {
                action.setTextColor(MirzaTokens.textPrimary)
                action.background = UiStyle.outlinedBg(activity)
            }
        }
        action = activity.secondaryButton(OnboardingFlow.tryButton("", false).label) { leave() }
        // No microphone yet: the first tap of the keyboard's microphone asks Android here (owner, 1 Dec).
        // Only while this screen is in front: a stopped activity would ask Android behind another app (review, 1 Dec).
        MicRequest.onTry = {
            val front = activity.hasWindowFocus() && !activity.isFinishing
            if (front && !micAllowed()) askMicrophone()
            front
        }
        body.addView(title(tr("حالا امتحان کنید", "Now try it")), LinearLayout.LayoutParams(MATCH, WRAP))
        // What to say stays in view with the keyboard open on a small phone (review, 3 Dec: at 360x640 it scrolled
        // away and the field had no room): one line under the title, and the sentence is the field's own hint, right
        // where the text will be written.
        val say = line(tr("میکروفون آبی را بزنید و این جمله را بگویید:", "Tap the blue microphone and say this sentence:"))
        body.addView(say, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })

        // Shown once the keyboard wrote dictated text into the field (typed text does not count): it says what
        // happened (the voice was written), not that the sentence is done (owner, 3 Dec: shown after «سلام»).
        val done = activity.text(tr("نوشته شد! در هر برنامه‌ای همین‌طور می‌نویسد.", "Written! It writes like this in every app."), MirzaTokens.Type.body2).apply {
            setTextColor(MirzaTokens.Accent.success)
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        lateinit var update: () -> Unit
        val field = EditText(activity).apply {
            styleOutlined()
            hint = tr("«سلام، فردا ساعت ده جلسه داریم. لطفاً گزارش را بیاورید.»", "“Hi, we have a meeting at ten tomorrow. Please bring the report.”")
            gravity = Gravity.TOP or Gravity.START
            minLines = 2
            // A long dictation scrolls inside the field, so «ادامه» stays above the keyboard (review, 3 Dec). On a small
            // phone (360x640, seen on the emulator) only two lines fit with the keyboard open.
            maxLines = if (activity.resources.configuration.screenHeightDp < 720) 2 else 4
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    keptTryText = s?.toString().orEmpty()
                    update()
                }
            })
        }
        tryField = field
        update = {
            val text = field.text?.toString().orEmpty()
            // Once the voice was written the success line takes the place of what to do: no extra height on a small phone.
            val ok = OnboardingFlow.tried(text, TryMark.dictated)
            done.visibility = if (ok) View.VISIBLE else View.GONE
            say.visibility = if (ok) View.GONE else View.VISIBLE
            styleAction(text)
        }
        // The keyboard writes the text first and then sets the try's mark: it tells this screen when it does.
        TryMark.listening = true
        TryMark.onWritten = { field.post { if (tryField === field) update() } }
        // A turn of the phone builds the screen again: the dictated text comes back with it (review, 3 Dec).
        if (keptTryText.isNotEmpty()) field.setText(keptTryText)
        update()
        body.addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        body.addView(field, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        // The free room goes under the field, so the button stays at the bottom, in thumb reach, above the keyboard.
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(action, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        // Android shows a keyboard only to a focused window; right after the microphone question it may not have it yet.
        field.requestFocus()
        // Resize as the page's own setting does, so the field and the success line stay above the keyboard (review, 1 Dec).
        activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        field.postDelayed({
            if (tryField === field) activity.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }, 300)
        // Each time the window gets the focus back (the app reopened, the microphone question closed) the keyboard is
        // asked for again: Android shows one only to a focused window (seen on the emulator, 1 Dec: it stayed closed).
        field.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
            if (tryField === field) TryMark.listening = focused
            if (focused && tryField === field) {
                field.requestFocus()
                field.post { WindowCompat.getInsetsController(activity.window, field).show(WindowInsetsCompat.Type.ime()) }
            }
        }
    }

    /** The small label above a step: «مرحله‌ی ۱ از ۲». */
    /**
     * The first run's ending (owner, 3 Dec: «onboarding needs a good ending»): a short title, that the keyboard now
     * works in every app, three short tips, the gift or plan in one line when known, and one button that leaves the
     * first run for the main screen (with its subscription card). Shown once: «شروع کنید» saves the run as done.
     */
    private fun closing() {
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        body.addView(android.widget.ScrollView(activity).apply {
            addView(column)
            isVerticalFadingEdgeEnabled = true // in landscape the tips are below: the fade says there is more
            setFadingEdgeLength(activity.dp(24))
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        column.addView(android.widget.FrameLayout(activity).apply {
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.Accent.success, MirzaTokens.SOFT_BG), activity.dp(36))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(IconView(activity, Icon.CHECK, MirzaTokens.Accent.success).apply { isClickable = false },
                android.widget.FrameLayout.LayoutParams(activity.dp(36), activity.dp(36), Gravity.CENTER))
        }, LinearLayout.LayoutParams(activity.dp(72), activity.dp(72)).apply { topMargin = activity.dp(24) })
        column.addView(activity.text(tr("آماده است!", "All set!"), MirzaTokens.Type.h4).apply {
            gravity = Gravity.CENTER
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        column.addView(activity.text(tr("کیبورد میرزا حالا در همه‌ی برنامه‌ها کار می‌کند: تلگرام، واتس‌اپ، یادداشت و مرورگر.", "Mirza now works in every app: Telegram, WhatsApp, notes and the browser."),
            MirzaTokens.Type.body1, MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        val tips = activity.card {
            // Owner, 3 Dec: the three features that bring the most, as benefits (OnboardingFlow.closingTips).
            OnboardingFlow.closingTips(fullKeyboard = KeyboardSettingsExtras.sections != null).forEach { addView(tip(it)) }
        }
        column.addView(tips, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(24) })
        val fallback = OfflineFallbackCard(activity, prefs, api, surface = "closing").also { fallbackCard = it }
        column.addView(fallback.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        fallback.refresh()
        val raw = prefs.subscriptionCache
        val sub = raw.substringBefore('\n', "").takeIf { it.isNotEmpty() && it == prefs.userId }
            ?.let { runCatching { DictationSubscription.parse(raw.substringAfter('\n')) }.getOrNull() }
        OnboardingFlow.statusLine(sub, api.auth.isSignedIn, System.currentTimeMillis())?.let {
            column.addView(activity.text(it, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }
        body.addView(activity.primaryButton(tr("شروع کنید", "Get started")) {
            Monitoring.event("onboarding_closing_done")
            OnboardingFlow.leaveClosing(FirstRun.of(prefs))
            show(OnboardingFlow.afterClosing())
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
    }

    /** One tip of the closing screen: an icon and one short line; read as the line alone. */
    private fun tip(t: OnboardingFlow.ClosingTip) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(64)
        setPadding(0, activity.dp(6), 0, activity.dp(6))
        addView(android.widget.FrameLayout(activity).apply {
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.Accent.primary, MirzaTokens.SOFT_BG), activity.dp(10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val glyph: View = when (t.kind) {
                OnboardingFlow.Tip.DICTATION -> IconView(activity, Icon.MIC, MirzaTokens.Accent.primary)
                OnboardingFlow.Tip.REWRITE -> IconView(activity, Icon.SPARKLES, MirzaTokens.Accent.primary)
                OnboardingFlow.Tip.SWIPE -> SwipeGlyph(activity)
            }.apply { isClickable = false }
            addView(glyph, android.widget.FrameLayout.LayoutParams(activity.dp(22), activity.dp(22), Gravity.CENTER))
        }, LinearLayout.LayoutParams(activity.dp(40), activity.dp(40)).apply { marginEnd = activity.dp(12) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(activity.text(t.title, MirzaTokens.Type.subtitle2))
            addView(activity.text(t.line, MirzaTokens.Type.body2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(2) })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    /** A finger's path over three keys, ending in a dot: swipe typing at a glance. */
    private class SwipeGlyph(context: android.content.Context) : View(context) {
        private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = MirzaTokens.Accent.primary; style = android.graphics.Paint.Style.STROKE
            strokeWidth = context.dp(2).toFloat(); strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = MirzaTokens.Accent.primary }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val path = android.graphics.Path().apply {
                moveTo(w * 0.1f, h * 0.75f)
                quadTo(w * 0.35f, h * 0.05f, w * 0.55f, h * 0.55f)
                quadTo(w * 0.7f, h * 0.9f, w * 0.85f, h * 0.25f)
            }
            canvas.drawPath(path, ink)
            canvas.drawCircle(w * 0.85f, h * 0.25f, w * 0.1f, dot)
        }
    }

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

/** Below this height the first page of Qalam drops its mark and last line. */
private const val SHORT_SCREEN_DP = 700

/** The try field's text, kept while the process lives so a turn of the phone brings it back. */
private var keptTryText = ""

/** One step of the keyboard setup: its small label, title, explanation, and the picture of what the user will see. */

private class KeyboardStepCard(val badge: String, val label: String, val help: String, val picture: View)

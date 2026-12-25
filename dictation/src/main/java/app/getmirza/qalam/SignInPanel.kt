package app.getmirza.qalam

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.browser.customtabs.CustomTabsIntent
import app.getmirza.dictation.R
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.Executors

/**
 * The sign-in choices, one under another, with a logo each: Google, Telegram, and the phone number. The same view is on the
 * first screen, on the account page, and in the sign-in card ([SignIn.start]). Each method signs in inside the app:
 *
 * - Phone: the number, then the SMS code. The SMS arrives by itself when Google's services can read it; the person can
 *   always type the code, and the code is sent when its last digit is typed.
 * - Google: Google's account chooser, as a sheet of the app.
 * - Telegram: the Telegram app opens for the yes, and the answer comes back to the app ([TelegramSignIn]).
 *
 * [onSignedIn] runs once the account is signed in. [onLeave] runs when the sign-in hands over to another app or to the
 * browser, so a card holding this view can close.
 */
class SignInPanel(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val onSignedIn: () -> Unit,
    private val onLeave: () -> Unit = {},
    /** The keyboard app's first screen (owner, 1 Dec): Google on its own row, Telegram and the phone side by side. */
    private val compact: Boolean = false,
    /** The first way in is the screen's main button, filled (owner, 3 Dec: three outlined buttons were no call to action). */
    private val leadPrimary: Boolean = false,
    /** The terms line under the ways in; the welcome step puts it at the bottom of the screen instead (owner, 4 Dec). */
    private val showTerms: Boolean = true,
) {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-sign-in") }
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val status = activity.text("", MirzaTokens.Type.caption, MirzaTokens.soft(Tone.WARN).text).apply { visibility = View.GONE }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private var busy = false
    /** The phone number being signed in, normalised (09…). */
    private var phone = ""
    /** The letters typed for the picture of the last request, reused by the login that follows it. */
    private var pictureAnswer: String? = null
    /** Set when the server wants the letters of a picture first; the phone step shows it. */
    private var picture: CaptchaImageNeeded? = null
    /** An SMS code that arrived before its step was drawn. */
    private var smsCode: String? = null
    private var inCodeStep = false
    private var codeLength = 6
    private var seconds = 0
    private var watch: SmsCodeWatch? = null
    private var phoneField: EditText? = null
    private var pictureField: EditText? = null
    private var codeField: EditText? = null
    private var resend: TextView? = null

    private val ticker = object : Runnable {
        override fun run() {
            if (seconds <= 0) return
            seconds--
            renderResend()
            main.postDelayed(this, 1000)
        }
    }

    init {
        showChoices()
    }

    /** Stops the SMS listener and the countdown. A sign-in already sent to the server still finishes. */
    fun destroy() {
        stopWatch()
        main.removeCallbacks(ticker)
        io.shutdown()
    }

    // ---- Choices -----------------------------------------------------------------------------------------

    private fun showChoices() {
        stopWatch()
        inCodeStep = false
        picture = null
        body.removeAllViews()
        val withGoogle = GoogleSignIn.available(activity)
        if (withGoogle) {
            body.addView(method(tr("ورود با گوگل", "Sign in with Google"), logo(R.drawable.ic_google), lead = leadPrimary) { google() }, stacked())
        }
        // Without Google on the phone Telegram leads, side by side becomes a column so the lead stands alone.
        val telegramLeads = leadPrimary && !withGoogle
        val byTelegram = method(if (compact && !telegramLeads) tr("تلگرام", "Telegram") else tr("ورود با تلگرام", "Sign in with Telegram"), logo(R.drawable.ic_telegram), lead = telegramLeads) { telegram() }
        val byPhone = method(if (compact) tr("موبایل", "Mobile") else tr("ورود با شماره موبایل", "Sign in with a mobile number"), IconView(activity, Icon.PHONE, MirzaTokens.textPrimary)) {
            Monitoring.event("sign_in_start", mapOf("provider" to "phone"))
            phoneStep()
        }
        if (compact && !telegramLeads) {
            body.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(byTelegram, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(byPhone, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(8) })
            }, stacked())
        } else {
            body.addView(byTelegram, stacked())
            body.addView(byPhone, stacked())
        }
        if (showTerms) body.addView(terms(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        setStatus(null)
    }

    /**
     * Under the ways in (owner, 4 Dec): what signing in accepts, with the terms and the privacy policy each a link of its
     * own (48 dp tall, read by the screen reader). Small and quiet: it does not compete with the main button. Owner,
     * 4 Dec (after alpha75): no sentence about the voice and the server here.
     */
    private fun terms(): View = signInTermsLine(activity)


    private fun method(label: String, logo: View, lead: Boolean = false, onClick: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = activity.dp(MirzaTokens.Size.BUTTON_LARGE)
        background = if (lead) UiStyle.filledBg(activity) else UiStyle.outlinedBg(activity)
        // The brand mark keeps its own colours on a small white disc on the filled button.
        if (lead) logo.apply {
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(android.graphics.Color.WHITE) }
            setPadding(activity.dp(3), activity.dp(3), activity.dp(3), activity.dp(3))
        }
        isClickable = true
        isFocusable = true
        contentDescription = label
        setPadding(activity.dp(16), 0, activity.dp(16), 0)
        setOnClickListener { if (!busy) onClick() }
        addView(logo, LinearLayout.LayoutParams(activity.dp(24), activity.dp(24)).apply { marginEnd = activity.dp(10) })
        addView(activity.text(label, MirzaTokens.Type.button).apply { if (lead) setTextColor(UiStyle.onFilled()) })
    }

    private fun logo(res: Int) = ImageView(activity).apply { setImageResource(res) }

    // ---- Phone number and SMS code -----------------------------------------------------------------------

    private fun phoneStep() {
        stopWatch()
        inCodeStep = false
        body.removeAllViews()
        body.addView(line(tr("شماره موبایل خود را بنویسید. کد ورود برایتان پیامک می‌شود.", "Type your mobile number. We will text you a sign-in code.")))
        val number = field(tr("مثلاً ۰۹۱۲۱۲۳۴۵۶۷", "For example 09121234567"), InputType.TYPE_CLASS_PHONE, View.AUTOFILL_HINT_PHONE)
        number.setText(phone)
        phoneField = number
        body.addView(number, stacked())
        picture?.let { asked ->
            val image = pictureView(asked.image)
            if (image != null) body.addView(image, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = activity.dp(12); gravity = Gravity.CENTER_HORIZONTAL })
            val letters = field(tr("حروف داخل تصویر", "The letters in the picture"), InputType.TYPE_CLASS_TEXT, null)
            pictureField = letters
            body.addView(letters, stacked())
        }
        body.addView(primary(tr("ارسال کد", "Send code")) { askCode() }, stacked())
        body.addView(textButton(tr("برگشت", "Back")) { showChoices() }, stacked())
        if (showTerms) body.addView(terms(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }) // review of alpha75
    }

    private fun askCode() {
        if (busy) return
        val number = PhoneNumber.normalize(phoneField?.text?.toString().orEmpty())
            ?: return setStatus(tr("شماره درست نیست. مثلاً ۰۹۱۲۱۲۳۴۵۶۷ را بنویسید.", "The number isn't right. For example 09121234567."))
        phone = number
        val answer = pictureField?.text?.toString()?.trim()?.ifEmpty { null }
        requestCode(answer)
    }

    /** Asks the server for an SMS code. The SMS listener starts first, so the text is caught whatever its speed. */
    private fun requestCode(answer: String?) {
        if (busy) return
        stopWatch()
        val listener = SmsCodeWatch(activity) { code -> main.post { onSmsCode(code) } }
        listener.start()
        watch = listener
        val hash = AppSignature.smsHash(activity)
        setBusy(tr("در حال فرستادن کد…", "Sending the code…"))
        io.execute {
            val result = runCatching { api.nativeSignIn.requestOtp(phone, hash, answer) }
            main.post {
                setBusy(null)
                result.onSuccess {
                    pictureAnswer = answer
                    picture = null
                    Monitoring.event("sign_in_step", mapOf("provider" to "phone", "step" to "otp_requested", "ok" to true))
                    codeStep()
                }.onFailure { e ->
                    stopWatch()
                    when (e) {
                        is CaptchaImageNeeded -> {
                            picture = e
                            phoneStep()
                            setStatus(tr("حروف داخل تصویر را بنویسید و دوباره بزنید.", "Type the letters in the picture and send again."))
                        }
                        is SignInNeedsBrowser -> leaveForBrowser()
                        else -> {
                            Monitoring.event("sign_in_step", mapOf("provider" to "phone", "step" to "otp_requested", "ok" to false, "error_code" to codeOf(e)))
                            setStatus(SignIn.messageOf(e))
                        }
                    }
                }
            }
        }
    }

    private fun codeStep() {
        inCodeStep = true
        body.removeAllViews()
        body.addView(line(tr("کد ورود را که پیامک شد وارد کنید. اگر پیامک نیامد، کمی صبر کنید.", "Type the sign-in code we texted you. If no text comes, wait a moment.")))
        // "smsOTPCode" is the platform's autofill hint for a one-time code from an SMS (not a public constant).
        val code = field(tr("کد ورود", "Sign-in code"), InputType.TYPE_CLASS_NUMBER, "smsOTPCode")
        code.filters = arrayOf(InputFilter.LengthFilter(MAX_CODE_LENGTH))
        code.onChange { typed -> if (typed.length == codeLength) submitCode(typed) }
        codeField = code
        body.addView(code, stacked())
        body.addView(primary(tr("ورود", "Sign in")) { submitCode(code.text.toString()) }, stacked())
        resend = textButton("") { requestCode(pictureAnswer) }
        body.addView(resend, stacked())
        body.addView(textButton(tr("تغییر شماره", "Change number")) { stopWatch(); phoneStep() }, stacked())
        if (showTerms) body.addView(terms(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }) // review of alpha75
        seconds = RESEND_SECONDS
        renderResend()
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, 1000)
        // An SMS that came before this step was drawn (the server answered after the text) is used now.
        smsCode?.let { smsCode = null; onSmsCode(it) }
    }

    /** The SMS arrived by itself: its code goes into the field and is sent. */
    private fun onSmsCode(code: String) {
        // Only while a code is awaited: the listener is stopped when the sign-in ends or the number changes.
        if (watch == null) return
        if (!inCodeStep) {
            smsCode = code
            return
        }
        codeLength = code.length
        codeField?.setText(code)
        submitCode(code)
    }

    private fun submitCode(typed: String) {
        if (busy) return
        val code = DigitText.toAscii(typed).trim()
        if (code.isEmpty() || !code.all { it in '0'..'9' }) return setStatus(tr("کد فقط عدد است.", "The code is numbers only."))
        val answer = pictureAnswer
        signInWith("phone") { api.nativeSignIn.loginWithCode(phone, code, answer) }
    }

    private fun renderResend() {
        val button = resend ?: return
        button.isEnabled = seconds == 0
        button.text = if (seconds == 0) tr("ارسال دوباره کد", "Send the code again")
        else Dates.persianDigits(tr("ارسال دوباره کد (${seconds} ثانیه)", "Send the code again (${seconds} s)"))
    }

    private fun stopWatch() {
        watch?.stop()
        watch = null
        smsCode = null
    }

    // ---- Google and Telegram -----------------------------------------------------------------------------

    private fun google() {
        Monitoring.event("sign_in_start", mapOf("provider" to "google"))
        GoogleSignIn.signIn(
            activity,
            onToken = { token -> signInWith("google") { api.nativeSignIn.loginWithGoogle(token) } },
            onFailure = { message -> message?.let { setStatus(it) } },
        )
    }

    private fun telegram() {
        Monitoring.event("sign_in_start", mapOf("provider" to "telegram"))
        val host = AppIdentity.telegramLoginHost
        // No Telegram link in this build yet: the browser sign-in is the way.
        if (host.isEmpty()) return leaveForBrowser("telegram")
        // Telegram's answer comes back only through the App Link; while Android has not confirmed the link for this app
        // (it checks on its own, and some phones never get the check through), the answer opened in the browser and
        // never came back (Rybbit, 16 Dec 2026: a Samsung phone, two tries, no return). The browser sign-in returns
        // through the app's own scheme, which needs no check.
        if (!TelegramSignIn.linkOpensHere(activity, host)) {
            Monitoring.event("sign_in_telegram_link_unverified")
            return leaveForBrowser("telegram")
        }
        val verifier = Pkce.generateVerifier()
        val challenge = Pkce.generateChallenge(verifier)
        val state = Pkce.generateState()
        // Kept in the settings, not in memory: the app may be closed while the person is in Telegram.
        prefs.oauthCodeVerifier = verifier
        prefs.oauthState = state
        prefs.telegramSignInAt = System.currentTimeMillis()
        setBusy(tr("در حال باز کردن تلگرام…", "Opening Telegram…"))
        io.execute {
            val telegramUrl = runCatching { api.nativeSignIn.telegramAppUrl(host, challenge, state) }.getOrNull()
            main.post {
                setBusy(null)
                if (telegramUrl != null && openUrl(telegramUrl)) return@post onLeave()
                // No Telegram app (or Telegram did not answer): Telegram's web page does the same yes.
                if (openWebTab(TelegramSignIn.webUrl(host, challenge, state))) onLeave()
                else setStatus(tr("تلگرام باز نشد؛ دوباره امتحان کنید.", "Telegram didn't open; try again."))
            }
        }
    }

    private fun openUrl(url: String): Boolean = try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private fun openWebTab(url: String): Boolean = runCatching {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(activity, Uri.parse(url))
    }.isSuccess

    // ---- Finishing ---------------------------------------------------------------------------------------

    /**
     * Runs one sign-in: [login] gives the session (on the network thread), then the session becomes this app's tokens.
     * Success calls [onSignedIn]; the answer is shown on failure.
     */
    private fun signInWith(provider: String, login: () -> UssoTokens) {
        setBusy(tr("در حال ورود…", "Signing in…"))
        io.execute {
            val result = runCatching {
                val session = login()
                api.nativeSignIn.finish(session, api.auth)
                api.ping()
            }
            main.post {
                setBusy(null)
                result.onSuccess { signedIn(provider) }.onFailure { failed(provider, it) }
            }
        }
    }

    private fun signedIn(provider: String) {
        stopWatch()
        Monitoring.event("sign_in_step", mapOf("provider" to provider, "step" to "done", "ok" to true))
        Monitoring.event("sign_in")
        // On its own thread after the screen has moved on: a slow server must not hold «در حال ورود…».
        val app = activity.applicationContext
        kotlin.concurrent.thread { DeviceReport.sendIfChanged(app, prefs, api::reportDevice) }
        if (!activity.isDestroyed) onSignedIn()
    }

    private fun failed(provider: String, e: Throwable) {
        when (e) {
            is CaptchaImageNeeded -> {
                // The picture came with the login: the phone step asks for its letters again.
                stopWatch()
                picture = e
                phoneStep()
                setStatus(tr("حروف داخل تصویر را بنویسید و دوباره بزنید.", "Type the letters in the picture and send again."))
            }
            is SignInNeedsBrowser -> leaveForBrowser(provider)
            else -> {
                Monitoring.event("sign_in_step", mapOf("provider" to provider, "step" to "finish", "ok" to false, "error_code" to codeOf(e)))
                setStatus(SignIn.messageOf(e))
            }
        }
    }

    /** An account step the app does not do yet: the browser sign-in takes over. */
    private fun leaveForBrowser(provider: String? = null) {
        Monitoring.event("sign_in_step", mapOf("provider" to (provider ?: "phone"), "step" to "browser_fallback", "ok" to true))
        onLeave()
        // The browser sign-in knows only Google and Telegram as hints; a phone sign-in gets the plain page.
        SignIn.startBrowser(activity, api, provider?.takeUnless { it == "phone" })
    }

    // ---- Small views -------------------------------------------------------------------------------------

    private fun setBusy(text: String?) {
        busy = text != null
        setStatus(text)
    }

    private fun setStatus(text: String?) {
        status.text = text.orEmpty()
        status.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun stacked() = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) }

    private fun line(text: String) = activity.text(text, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = activity.dp(4) }
    }

    private fun primary(label: String, onClick: () -> Unit) = activity.primaryButton(label) { if (!busy) onClick() }

    private fun textButton(label: String, onClick: () -> Unit) = activity.textButton(label) { if (!busy) onClick() }

    private fun field(hint: String, type: Int, autofill: String?) = EditText(activity).apply {
        this.hint = hint
        inputType = type
        setSingleLine(true)
        textDirection = View.TEXT_DIRECTION_LTR
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        styleOutlined()
        if (autofill != null) setAutofillHints(autofill)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP)
    }

    /** Reacts to each change of the text, with Persian digits written as usual ones. */
    private fun EditText.onChange(block: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = block(DigitText.toAscii(s?.toString().orEmpty()).trim())
        override fun afterTextChanged(s: Editable?) = Unit
    })

    /** The picture of the challenge (a data URI of a PNG). Null when it cannot be read. */
    private fun pictureView(dataUri: String): View? = runCatching {
        val bytes = Base64.decode(dataUri.substringAfter("base64,"), Base64.DEFAULT)
        ImageView(activity).apply {
            setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            adjustViewBounds = true
            contentDescription = tr("تصویر کد امنیتی", "Security picture")
        }
    }.getOrNull()

    private fun codeOf(e: Throwable) = (e as? SignInException)?.errorCode ?: e.javaClass.simpleName

    private companion object {
        const val RESEND_SECONDS = 60
        const val MAX_CODE_LENGTH = 8
    }
}

/**
 * The sign-in terms line on its own: by signing in you accept the terms and the privacy policy, each a link (48 dp tall,
 * read by the screen reader). The welcome step shows it at the bottom of the screen (owner, 4 Dec, after alpha75).
 */
fun signInTermsLine(activity: Activity): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val links = listOf(tr("شرایط استفاده", "Terms") to Legal.TERMS_URL, tr("حریم خصوصی", "Privacy policy") to Legal.privacyUrl(activity))
        val open = { url: String -> runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }; Unit }
        // One wrapping line, read as one sentence (review of alpha75: five fixed pieces overflowed at 360 dp with large
        // text and were read as fragments); its two links are spans, and an action each for the screen reader.
        val sentence = tr("با ورود، %1\$s و %2\$s را می‌پذیرید.", "By signing in you accept the %1\$s and %2\$s.")
        val text = android.text.SpannableStringBuilder()
        var rest = sentence
        for ((k, link) in links.withIndex()) {
            val marker = "%${k + 1}\$s"
            text.append(rest.substringBefore(marker))
            val start = text.length
            text.append(link.first)
            text.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) = open(link.second)
                override fun updateDrawState(ds: android.text.TextPaint) { ds.color = MirzaTokens.Accent.primary; ds.isUnderlineText = true }
            }, start, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            rest = rest.substringAfter(marker)
        }
        text.append(rest)
        addView(activity.text(text, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            // A tall line: a tap on a link a little above or below it still reaches it (48 dp).
            minHeight = activity.dp(48)
            setPadding(0, activity.dp(10), 0, activity.dp(10))
            for ((label, url) in links) androidx.core.view.ViewCompat.addAccessibilityAction(this, tr("باز کردن $label", "Open $label")) { _, _ -> open(url); true }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

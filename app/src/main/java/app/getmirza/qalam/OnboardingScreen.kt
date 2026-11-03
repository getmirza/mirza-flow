package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The first run (plan step 4, owner 3 Nov): four short steps, and the third is the point — the user says one
 * sentence and sees it written and tidied, before turning anything on. Seeing it work is what makes the rest worth
 * the effort ("time to aha"); the bubble and keyboard come after, on the fourth step.
 *
 *  1. Welcome: one line about what Mirza does.
 *  2. Sign in (Telegram, Google, or a Mirza account). «فعلاً بدون ورود» skips to the end: dictation needs an account.
 *  3. Try it: hold the red microphone and speak; the text appears in the field.
 *  4. Everywhere: the bubble (recommended) or the keyboard, or later.
 *
 * Permissions are asked where needed (the microphone on the first press in step 3). The Activity hands in what
 * happens outside (sign-in finished, the microphone allowed) and hears the end through [onDone].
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
    enum class Step { WELCOME, SIGN_IN, TRY, EVERYWHERE }

    private var step = Step.WELCOME
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val dots = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
    private var tryOut: TryDictation? = null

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
        val saved = runCatching { Step.valueOf(prefs.onboardingStep) }.getOrDefault(Step.WELCOME)
        show(if (saved == Step.SIGN_IN && api.auth.isSignedIn) Step.TRY else saved)
    }

    /** Signing in finished (the browser came back): on to trying it. */
    fun signedIn() {
        if (step == Step.SIGN_IN || step == Step.WELCOME) show(Step.TRY)
    }

    fun destroy() {
        tryOut?.destroy()
    }

    private fun show(next: Step) {
        tryOut?.cancel()
        step = next
        prefs.onboardingStep = next.name
        Monitoring.event("onboarding_step", mapOf("step" to next.name.lowercase()))
        Monitoring.screen("onboarding_${next.name.lowercase()}")
        renderDots()
        body.removeAllViews()
        when (next) {
            Step.WELCOME -> welcome()
            Step.SIGN_IN -> signIn()
            Step.TRY -> tryIt()
            Step.EVERYWHERE -> everywhere()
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
            addView(ImageView(activity).apply { setImageResource(R.drawable.mirza_mark); contentDescription = "میرزا" },
                LinearLayout.LayoutParams(activity.dp(96), activity.dp(96)))
            addView(title("حرف بزنید؛ میرزا می‌نویسد").apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(24) })
            addView(line("در هر برنامه‌ای حرف بزنید و متن مرتب تحویل بگیرید.\nجلسه‌ها را ضبط کنید؛ متن و خلاصه خودشان می‌آیند.").apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton("شروع") { show(if (api.auth.isSignedIn) Step.TRY else Step.SIGN_IN) }, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun signIn() {
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(title("ورود به میرزا").apply { gravity = Gravity.CENTER })
            addView(line("برای تبدیل صدا به متن، با یک ضربه وارد شوید.").apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton("ورود به حساب میرزا") { onSignIn(null) }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(activity.secondaryButton("با گوگل") { onSignIn("google") }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
            addView(activity.secondaryButton("با تلگرام") { onSignIn("telegram") }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.textButton("فعلاً بدون ورود") {
            Monitoring.event("onboarding_skip_sign_in")
            onDone(false)
        }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(activity.text("ضبط‌ها همیشه روی گوشی شما می‌مانند. متن و خلاصه در حساب میرزای شما نگه داشته می‌شوند.", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private fun tryIt() {
        val done = activity.text("", MirzaTokens.Type.body2, MirzaTokens.Accent.success).apply { visibility = View.GONE }
        // «ادامه» appears once it worked; until then only a quiet «رد کردن», so the microphone is the thing to press.
        lateinit var next: TextView
        lateinit var skip: TextView
        val tryDictation = TryDictation(
            activity, prefs, api, from = "onboarding", askMicrophone = askMicrophone,
            hint = "اینجا نوشته می‌شود…", bigMic = true,
        ) {
            done.text = "✓ نوشته و مرتب شد. همین در تلگرام، واتس‌اپ و هر برنامهٔ دیگری کار می‌کند."
            done.visibility = View.VISIBLE
            next.visibility = View.VISIBLE
            skip.visibility = View.GONE
            FirstDictation.count(prefs, "onboarding")
        }
        tryOut = tryDictation
        body.addView(title("همین حالا امتحان کنید"))
        body.addView(line("میکروفون قرمز را نگه دارید، یک جمله بگویید و رها کنید؛ مثلاً «فردا ساعت ده با تیم جلسه داریم»."),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(tryDictation.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        next = activity.primaryButton("ادامه") { show(Step.EVERYWHERE) }.apply { visibility = View.GONE }
        body.addView(next, LinearLayout.LayoutParams(MATCH, WRAP))
        skip = activity.textButton("رد کردن") {
            Monitoring.event("onboarding_try_skipped")
            show(Step.EVERYWHERE)
        }.apply { setTextColor(MirzaTokens.textSecondary) }
        body.addView(skip, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun everywhere() {
        body.addView(title("همین را همه‌جا داشته باشید"))
        body.addView(line("در تلگرام، واتس‌اپ و هر جایی که می‌نویسید، با میرزا حرف بزنید."),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(option(Icon.BUBBLE, "حباب دیکته · پیشنهادی", "یک میکروفون کوچک کنار هر جای نوشتن؛ کیبرد خودتان می‌ماند."),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })
        body.addView(option(Icon.KEYBOARD, "کیبرد میرزا", "برای کسی که کیبرد صوتی می‌خواهد؛ از صفحهٔ «کیبرد» روشن می‌شود."),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        body.addView(View(activity), LinearLayout.LayoutParams(MATCH, 0, 1f))
        body.addView(activity.primaryButton("روشن کردن حباب") {
            Monitoring.event("onboarding_bubble_chosen")
            onDone(true)
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        body.addView(activity.textButton("بعداً") { onDone(false) }.apply { setTextColor(MirzaTokens.textSecondary) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    // ---- Pieces ---------------------------------------------------------------------------------------

    private fun title(text: String) = activity.text(text, MirzaTokens.Type.h5)
    private fun line(text: String) = activity.text(text, MirzaTokens.Type.body1, MirzaTokens.textSecondary)

    private fun option(icon: Icon, name: String, detail: String) = activity.card {
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.iconTile(icon, MirzaTokens.Accent.primary), LinearLayout.LayoutParams(activity.dp(MirzaTokens.Size.TILE), activity.dp(MirzaTokens.Size.TILE)).apply { marginEnd = activity.dp(12) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(name, MirzaTokens.Type.subtitle2))
                addView(activity.text(detail, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
    }
}

/**
 * The first dictation that reached text on this install — the moment the app proves itself. Counted once, with the
 * seconds since the app was first opened, so "time to first dictation" can be followed per version.
 */
object FirstDictation {
    fun count(prefs: Prefs, from: String) {
        if (prefs.firstDictationCounted) return
        prefs.firstDictationCounted = true
        val since = prefs.firstOpenAtMs.takeIf { it > 0 }?.let { (System.currentTimeMillis() - it) / 1000 }
        Monitoring.event("first_dictation", mapOf("from" to from, "seconds_since_first_open" to (since ?: -1)))
    }
}

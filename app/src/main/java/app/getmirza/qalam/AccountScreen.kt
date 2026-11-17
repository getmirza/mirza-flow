package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.Executors

/**
 * The account page (last in the menu, named like the Mirza panel):
 * the profile and credit (or signing in), the everyday choices (look, calendar, live text),
 * and under tr("پیشرفته", "Advanced"): the offline engine, reporting a problem, and the version.
 * Keyboard and bubble settings are not here: they are on the keyboard page.
 */
class AccountScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val actions: Actions,
) {
    interface Actions {
        fun signIn(provider: String?)
        fun signedOut()
        /** The look or the calendar changed: the screens are drawn again. */
        fun redraw()
        /** «بررسی به‌روزرسانی»: look for a newer version now and say so when there is none; [done] when the answer came. */
        fun checkUpdate(done: () -> Unit)
        /** «کیبرد و حباب»: the keyboard page, which is no longer in the menu. */
        fun openKeyboard()
        /** The newer-version card's buttons, the same as on the library page's card. */
        fun update()
        fun installUpdate()
        fun cancelUpdate()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-account-page") }
    private val profile = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val advanced = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    /** Shared with the keyboard app. */
    private val offline = OfflineCard(activity, prefs)

    /** The last credit line read from the account, also shown on Home's header. */
    var credit: String? = null
        private set

    /**
     * «نسخهٔ تازهٔ میرزا قلم آماده است»: the same card as at the top of the library (owner, 16 Nov: it must show on
     * both pages), so the download and «نصب» are seen from Settings too, where «بررسی به‌روزرسانی» lives.
     */
    private val updateCard = UpdateCard(activity, update = { actions.update() }, install = { actions.installUpdate() },
        cancel = { actions.cancelUpdate() }, kept = Triple("فایل‌هایتان", "your files", "are"))

    val view: View = activity.scrollPage {
        addView(context.pageHeader(tr("تنظیمات", "Settings")))
        addView(updateCard.view, context.cardParams())
        addView(context.card { addView(profile) })
        addView(keyboardCard())
        addView(choicesCard())
        addView(advancedToggle())
        addView(advanced)
    }

    init {
        advanced.addView(offline.view)
        advanced.addView(problemCard())
        advanced.addView(context.versionBlock(BuildConfig.VERSION_NAME) { actions.checkUpdate(it) })
    }

    /** The newer version (null hides the card) and its download, told to both cards at once by the app. */
    fun showUpdate(offer: UpdateCheck.Offer?) = updateCard.showOffer(offer)

    fun showUpdateProgress(state: UpdateDownloads.State) = updateCard.showProgress(state)

    /** Re-draws the profile; reads the credit in the background. [onCredit] gets it for Home's header. */
    fun refresh(onCredit: (String?) -> Unit) {
        drawProfile()
        offline.refresh()
        if (!api.auth.isSignedIn) { credit = null; onCredit(null); return }
        io.execute {
            val line = runCatching { creditLine(api.getWallet()) }.getOrNull()
            main.post {
                if (activity.isDestroyed) return@post
                credit = line
                drawProfile()
                onCredit(line)
            }
        }
    }

    fun destroy() {
        offline.destroy()
        io.shutdownNow()
    }

    // ---- Profile -------------------------------------------------------------------------------------

    private fun drawProfile() {
        profile.removeAllViews()
        if (!api.auth.isSignedIn) {
            profile.addView(context.text(tr("وارد حساب میرزا نشده‌اید", "You are not signed in to Mirza"), MirzaTokens.Type.h6))
            profile.addView(context.text(tr("ضبط روی گوشی بدون ورود هم کار می‌کند. برای متن، خلاصه و دیکته وارد شوید؛ همان حساب ربات و سایت میرزا.", "Recording on the phone works without signing in. Sign in for text, summaries and dictation; it's the same account as Mirza's bot and website."), MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(12) })
            profile.addView(context.primaryButton(tr("ورود به حساب میرزا", "Sign in to Mirza")) { actions.signIn(null) })
            profile.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(brandButton(tr("گوگل", "Google"), R.drawable.ic_google) { actions.signIn("google") }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
                addView(brandButton(tr("تلگرام", "Telegram"), R.drawable.ic_telegram) { actions.signIn("telegram") }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
            return
        }
        val name = prefs.userDisplayName
        profile.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The first letter of the name on a soft tile, like the panel.
            addView(context.text(name.trim().take(1).ifEmpty { tr("م", "M") }, MirzaTokens.Type.h6, MirzaTokens.Accent.primary).apply {
                gravity = Gravity.CENTER
                background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), context.dp(MirzaTokens.Radius.SHAPE))
            }, LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginEnd = context.dp(12) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(name.ifEmpty { tr("حساب میرزا", "Mirza account") }, MirzaTokens.Type.subtitle1).singleLine())
                addView(context.text(credit ?: "…", MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        profile.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(context.primaryButton(tr("خرید اعتبار", "Buy credit")) { open("https://getmirza.ir/dashboard/billing") }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            addView(context.secondaryButton(tr("خروج", "Sign out"), Icon.LOGOUT) { confirmSignOut() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(16) })
    }

    private fun confirmSignOut() {
        MirzaDialog.show(
            activity, tr("خروج از حساب", "Sign out"), tr("ضبط‌های روی گوشی می‌مانند. برای متن و دیکته دوباره وارد شوید.", "Recordings stay on the phone. Sign in again for text and dictation."),
            listOf(DialogButton(tr("بمانم", "Stay")), DialogButton(tr("خروج", "Sign out"), DialogButton.Style.DANGER) {
                api.auth.signOut()
                Monitoring.event("sign_out")
                credit = null
                drawProfile()
                actions.signedOut()
            }),
        )
    }

    private fun brandButton(label: String, logo: Int, onClick: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = activity.dp(MirzaTokens.Size.BUTTON_LARGE)
        background = UiStyle.outlinedBg(activity)
        isClickable = true
        contentDescription = tr("ورود با $label", "Sign in with $label")
        setOnClickListener { onClick() }
        addView(ImageView(activity).apply { setImageResource(logo) }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(8) })
        addView(activity.text(label, MirzaTokens.Type.button))
    }

    /** "۱۲ ساعت اعتبار" from the wallet; null when it cannot be read. */
    private fun creditLine(wallet: org.json.JSONObject): String {
        val minutes = wallet.optInt("minutes_remaining", 0)
        val hours = minutes / 60
        val text = when {
            hours >= 1 -> tr("$hours ساعت اعتبار", "$hours h of credit")
            minutes > 0 -> tr("$minutes دقیقه اعتبار", "$minutes min of credit")
            else -> tr("بدون اعتبار", "No credit")
        }
        return Dates.persianDigits(text)
    }

    // ---- Everyday choices ----------------------------------------------------------------------------

    /** «کیبرد و حباب»: one row that opens the keyboard page (try it, the bubble, the keyboard, cleanup). */
    private fun keyboardCard() = context.card(padV = 4) {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            isClickable = true
            background = pressable(context)
            contentDescription = tr("کیبرد و حباب", "Keyboard & bubble")
            setOnClickListener { actions.openKeyboard() }
            addView(IconView(context, Icon.KEYBOARD, MirzaTokens.Accent.primary).apply { isClickable = false },
                LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(12) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(tr("کیبرد و حباب", "Keyboard & bubble"), MirzaTokens.Type.body1))
                addView(context.text(tr("دیکته در هر برنامه، حباب شناور، مرتب‌سازی متن", "Dictation in any app, floating bubble, text cleanup"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(20), context.dp(20)))
        })
    }

    private fun choicesCard() = context.card(padV = 4) {
        // «زبان برنامه» (plan step 10ب): the names of the two languages are always written in their own language.
        val languages = listOf(LanguageMode.SYSTEM, LanguageMode.FA, LanguageMode.EN)
        addView(choiceRow(tr("زبان برنامه", "App language"), listOf(tr("مثل گوشی", "Like phone"), "فارسی", "English"), languages.indexOf(prefs.language)) { i ->
            if (languages[i] != prefs.language) { AppLanguage.choose(activity, languages[i]); actions.redraw() }
        })
        addView(rowDivider(context))
        val looks = listOf(AppearanceMode.SYSTEM, AppearanceMode.LIGHT, AppearanceMode.DARK)
        addView(choiceRow(tr("ظاهر", "Appearance"), listOf(tr("مثل گوشی", "Like phone"), tr("روشن", "Light"), tr("تاریک", "Dark")), looks.indexOf(prefs.appearance)) { i ->
            if (looks[i] != prefs.appearance) { prefs.appearance = looks[i]; actions.redraw() }
        })
        addView(rowDivider(context))
        val calendars = listOf(CalendarMode.AUTO, CalendarMode.JALALI, CalendarMode.GREGORIAN)
        addView(choiceRow(tr("تقویم", "Calendar"), listOf(tr("خودکار", "Auto"), tr("شمسی", "Solar Hijri"), tr("میلادی", "Gregorian")), calendars.indexOf(prefs.calendar)) { i ->
            if (calendars[i] != prefs.calendar) { prefs.calendar = calendars[i]; actions.redraw() }
        })
        addView(rowDivider(context))
        addView(ToggleRow(context, tr("متن زنده حین ضبط", "Live text while recording"), tr("صدای ضبط هم‌زمان به سرور میرزا می‌رود؛ خود ضبط همیشه روی گوشی می‌ماند", "The recording's audio goes to Mirza's server as you record; the recording itself always stays on the phone")).apply {
            isChecked = prefs.liveTextWhileRecording
            onChange = { on -> prefs.liveTextWhileRecording = on }
        })
        addView(rowDivider(context))
        addView(ToggleRow(context, tr("همگام‌سازی کتابخانه", "Library sync"), tr("نام، تاریخ و وضعیت فایل‌ها در حساب شما نگه داشته می‌شود تا با گوشی تازه یا نصب دوباره، فهرست برگردد؛ خود صدا فقط وقتی متن می‌خواهید می‌رود", "The names, dates and states of your files are kept in your account, so a new phone or a reinstall gets the list back; the audio itself goes only when you ask for a text")).apply {
            isChecked = prefs.librarySync
            onChange = { on -> prefs.librarySync = on; if (on) LibrarySyncing.kick(activity) }
        })
    }

    private fun choiceRow(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(MirzaTokens.Size.LIST_ROW)
        addView(activity.text(title, MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(segmented(activity, options, selected, onPick))
    }

    // ---- Advanced ------------------------------------------------------------------------------------

    private fun advancedToggle(): View {
        val chevron = IconView(activity, Icon.CHEVRON_DOWN, MirzaTokens.textSecondary).apply { isClickable = false }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(48)
            isClickable = true
            background = pressable(activity)
            setPadding(activity.dp(4), 0, activity.dp(4), 0)
            addView(activity.text(tr("پیشرفته", "Advanced"), MirzaTokens.Type.subtitle2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(chevron, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
            setOnClickListener {
                val open = advanced.visibility != View.VISIBLE
                advanced.visibility = if (open) View.VISIBLE else View.GONE
                chevron.animate().rotation(if (open) 180f else 0f).setDuration(150).start()
            }
        }
    }

    /** Reporting a problem: a message to the team, the diagnostic log, and other ways to reach us. */
    private fun problemCard() = context.card {
        addView(context.cardTitle(tr("گزارش مشکل", "Report a problem")))
        addView(SupportForm(activity, api, io).view)
        addView(rowDivider(context), LinearLayout.LayoutParams(MATCH, context.dp(1)).apply { topMargin = context.dp(12) })
        addView(ToggleRow(context, tr("ثبت گزارش عیب‌یابی", "Keep a diagnostic log"), tr("مراحل کار اپ روی همین گوشی نوشته می‌شود؛ بدون متن و صدا. با خطا هم به تیم می‌رسد.", "The app's steps are written down on this phone, without any text or audio. It also reaches the team with an error.")).apply {
            isChecked = prefs.debugLog
            onChange = { on ->
                prefs.debugLog = on
                AppLog.fileEnabled = on
                if (on) AppLog.d("log", "diagnostic log turned on, app ${BuildConfig.VERSION_NAME}")
            }
        })
        addView(context.secondaryButton(tr("فرستادن فایل گزارش", "Send the log file"), Icon.SHARE) { shareLog() })
    }

    private fun shareLog() {
        val file = AppLog.file() ?: return Snack.show(activity, tr("هنوز گزارشی ثبت نشده؛ کلید بالا را روشن کنید و کار را تکرار کنید", "Nothing logged yet; turn on the switch above and repeat what you did"))
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.recordings", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, tr("گزارش میرزا قلم ${BuildConfig.VERSION_NAME}", "Mirza Qalam log ${BuildConfig.VERSION_NAME}"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, tr("فرستادن گزارش", "Send log")))
    }

    private fun open(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Snack.show(activity, tr("برنامه‌ای برای باز کردن این پیوند پیدا نشد", "No app found to open this link")) }
    }

}

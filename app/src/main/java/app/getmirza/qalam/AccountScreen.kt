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
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.Executors

/**
 * «تنظیمات», opened from the account circle on the library: the profile and credit (or signing in), the dictation
 * mode (online or offline), the choices that need an account, the everyday choices, reporting a problem, and the version.
 * The keyboard and the bubble are not in Qalam any more (owner, 24 Nov); the cleanup of dictated text, which the
 * editor's microphone uses, is among the everyday choices.
 */
class AccountScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val actions: Actions,
) {
    interface Actions {
        /** The sign-in card's panel finished: the account is signed in now. */
        fun signedIn()
        fun signedOut()
        /** The look or the calendar changed: the screens are drawn again. */
        fun redraw()
        /** The header's back arrow: the library. */
        fun back()
        /** «بررسی به‌روزرسانی»: look for a newer version now and say so when there is none; [done] when the answer came. */
        fun checkUpdate(done: () -> Unit)
        /** The newer-version card's buttons, the same as on the library page's card. */
        fun update()
        fun installUpdate()
        fun cancelUpdate()
        /** «کتابخانه‌ها»: the list of libraries, a new one, and bringing the account's files to the phone. */
        fun libraries()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-account-page") }
    private val profile = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val problem = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    /**
     * «پشتیبان بدون اینترنت»: the one place to get both models (owner, 12 Dec). The two detailed cards (dictation
     * mode and its models, the picture model) stay under «انتخاب مدل‌ها»; open from the start when dictation is set
     * to offline, so that choice is never out of sight.
     */
    private val backup = BackupCard(activity, prefs, api, library = false)
    private val models = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = if (prefs.useOfflineModel) View.VISIBLE else View.GONE }
    /** The choices that need an account; hidden while signed out. */
    private val accountChoices = accountCard()
    /** The three ways to sign in, shown while signed out (the same view as the first screen's). */
    private var signInPanel: SignInPanel? = null
    /** Shared with the keyboard app. */
    private val offline = OfflineCard(activity, prefs)
    private val offlineOcr = PhoneModelCard(
        activity, OcrModel, tr("خواندن متن عکس بدون اینترنت", "Read text from photos offline"),
        tr("وقتی وارد حساب نیستید یا اینترنت ندارید، متن عکس و PDF روی همین گوشی خوانده می‌شود. رایگان است؛ دقت خواندن با اینترنت بیشتر است.", "When you are signed out or have no internet, text in photos and PDFs is read on this phone. It's free; reading online is more accurate."),
        tr("این گوشی از خواندن عکس بدون اینترنت پشتیبانی نمی‌کند.", "This phone can't read photos without internet."),
        OcrModel.CREDIT,
    )
    private val scanBend = PhoneModelCard(
        activity, UvDocModel, tr("صاف‌کردن خودکار خمیدگی در اسکن", "Fix page bend automatically in scans"),
        tr("صفحه‌ی خمیده یا تاخورده در «اسکن سند» خودش صاف می‌شود. روی همین گوشی انجام می‌شود و رایگان است.", "A bent or folded page in “Scan document” is flattened by itself. It runs on this phone and is free."),
        tr("این گوشی از صاف‌کردن خودکار خمیدگی پشتیبانی نمی‌کند.", "This phone can't fix page bend automatically."),
        UvDocModel.CREDIT,
    )
    /** The profile photo and «افزودن عکس», shared with the keyboard app; MainActivity forwards the picker's answer. */
    private val photo = ProfilePhotoRow(activity, api, io)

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
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.HEADER)
            addView(context.iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { actions.back() })
            addView(context.text(tr("تنظیمات", "Settings"), MirzaTokens.Type.h6), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = context.dp(4) })
        })
        addView(updateCard.view, context.cardParams())
        addView(context.card { addView(profile) })
        addView(backup.view)
        addView(foldToggle(tr("انتخاب مدل‌ها", "Choose models"), models))
        addView(models)
        addView(accountChoices)
        addView(choicesCard())
        addView(foldToggle(tr("گزارش مشکل", "Report a problem"), problem))
        addView(problem)
        addView(activity.versionBlock(BuildConfig.VERSION_NAME) { actions.checkUpdate(it) })
    }

    init {
        problem.addView(problemCard())
        models.addView(offline.view)
        models.addView(offlineOcr.view)
        models.addView(scanBend.view)
    }

    /** The newer version (null hides the card) and its download, told to both cards at once by the app. */
    fun showUpdate(offer: UpdateCheck.Offer?) = updateCard.showOffer(offer)

    fun showUpdateProgress(state: UpdateDownloads.State) = updateCard.showProgress(state)

    /** Re-draws the profile; reads the credit in the background. [onCredit] gets it for Home's header. */
    fun refresh(onCredit: (String?) -> Unit) {
        drawProfile()
        backup.refresh()
        offline.refresh()
        offlineOcr.refresh()
        scanBend.refresh()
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
        // After the credit on the same thread, so the library's credit chip doesn't wait for the photo.
        photo.refresh()
    }

    /** True when it was the profile photo picker's answer. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) = photo.onActivityResult(requestCode, resultCode, data)

    fun destroy() {
        backup.destroy()
        offline.destroy()
        offlineOcr.destroy()
        scanBend.destroy()
        signInPanel?.destroy()
        signInPanel = null
        io.shutdownNow()
    }

    // ---- Profile -------------------------------------------------------------------------------------

    private fun drawProfile() {
        profile.removeAllViews()
        accountChoices.visibility = if (api.auth.isSignedIn) View.VISIBLE else View.GONE
        if (!api.auth.isSignedIn) {
            profile.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(context.text(tr("آنلاین", "Online"), MirzaTokens.Type.h6))
                addView(context.chip(tr("بهترین کیفیت", "Best quality"), Tone.ACTIVE), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) })
            })
            profile.addView(context.text(tr("متن دقیق، خلاصه و پرسیدن از متن. با ورود. ضبط روی گوشی بدون ورود هم کار می‌کند.", "Accurate text, summaries and questions, once signed in. Recording on the phone works without it."), MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(12) })
            // Kept while the page is only drawn again, so a phone number typed in it stays.
            val panel = signInPanel ?: SignInPanel(activity, prefs, api, onSignedIn = { actions.signedIn() }).also { signInPanel = it }
            profile.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
            return
        }
        signInPanel?.destroy()
        signInPanel = null
        val name = prefs.userDisplayName
        profile.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.text(name.ifEmpty { tr("حساب میرزا", "Mirza account") }, MirzaTokens.Type.subtitle1).singleLine())
            addView(context.text(credit ?: "…", MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        profile.addView(photo.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
        profile.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(context.primaryButton(tr("خرید اعتبار", "Buy credit")) { openBilling() }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            addView(context.secondaryButton(tr("خروج", "Sign out"), Icon.LOGOUT) { confirmSignOut() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(16) })
    }

    /** «خرید اعتبار», and the credit chip on the library page. */
    fun openBilling() = open("https://getmirza.ir/dashboard/billing")

    private fun confirmSignOut() {
        MirzaDialog.show(
            activity, tr("خروج از حساب", "Sign out"), tr("ضبط‌های روی گوشی می‌مانند و دیکته‌های آفلاین این گوشی از سابقه پاک می‌شوند. برای متن و دیکته دوباره وارد شوید.", "Recordings stay on the phone; this phone's offline dictations leave the history. Sign in again for text and dictation."),
            listOf(DialogButton(tr("بمانم", "Stay")), DialogButton(tr("خروج", "Sign out"), DialogButton.Style.DANGER) {
                api.auth.signOut()
                OfflineDictations.clear(activity) // the history's on-phone dictations leave with the account (owner, 4 Dec)
                OfflineFallbackDownloads.onSignOut(activity)
                RemoteDocs.clear(activity)
                Thread({ app.getmirza.library.AgentRunner.forgetAccount(activity.applicationContext); TextIndex.get(activity).clear() }, "mirza-agent-forget").start()
                Monitoring.event("sign_out")
                credit = null
                drawProfile()
                actions.signedOut()
            }),
        )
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
    }

    private fun accountCard() = context.card(padV = 4) {
        // Was on the keyboard page; the editor's microphone uses it (owner, 24 Nov: the keyboard page left Qalam).
        // On or off only, as on the keyboard's settings card: cleanup always runs in the fast mode (owner, 4 Dec).
        addView(choiceRow(tr("مرتب‌سازی متن دیکته", "Dictation cleanup"), listOf(tr("خاموش", "Off"), tr("روشن", "On")), if (prefs.cleanupEnabled) 1 else 0) { i ->
            prefs.cleanupEnabled = i == 1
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
        addView(rowDivider(context))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(MirzaTokens.Size.LIST_ROW)
            isClickable = true
            background = pressable(activity)
            contentDescription = tr("کتابخانه‌ها", "Libraries")
            setOnClickListener { actions.libraries() }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(tr("کتابخانه‌ها", "Libraries"), MirzaTokens.Type.body1))
                addView(activity.text(tr("کتابخانه‌ی تازه، و آوردن متن پرونده‌ها روی گوشی", "A new library, and bringing the files' texts to the phone"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
        })
    }

    private fun choiceRow(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(MirzaTokens.Size.LIST_ROW)
        addView(activity.text(title, MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(segmented(activity, options, selected, onPick))
    }

    // ---- Reporting a problem -------------------------------------------------------------------------

    /** A row that opens and closes [target] under it. */
    private fun foldToggle(title: String, target: View): View {
        val chevron = IconView(activity, Icon.CHEVRON_DOWN, MirzaTokens.textSecondary).apply { isClickable = false; rotation = if (target.visibility == View.VISIBLE) 180f else 0f }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(48)
            isClickable = true
            background = pressable(activity)
            setPadding(activity.dp(4), 0, activity.dp(4), 0)
            addView(activity.text(title, MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(chevron, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
            setOnClickListener {
                val open = target.visibility != View.VISIBLE
                target.visibility = if (open) View.VISIBLE else View.GONE
                chevron.animate().rotation(if (open) 180f else 0f).setDuration(150).start()
            }
        }
    }

    /** Reporting a problem: a message to the team, the diagnostic log, and other ways to reach us. */
    private fun problemCard() = context.card {
        addView(SupportForm(activity, api, io).view)
        addView(rowDivider(context), LinearLayout.LayoutParams(MATCH, context.dp(1)).apply { topMargin = context.dp(12) })
        DiagnosticLogRows.addTo(this, activity, prefs, "${activity.packageName}.recordings", tr("میرزا قلم ${BuildConfig.VERSION_NAME}", "Mirza Qalam ${BuildConfig.VERSION_NAME}"))
    }

    private fun open(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Snack.show(activity, tr("برنامه‌ای برای باز کردن این پیوند پیدا نشد", "No app found to open this link")) }
    }

}

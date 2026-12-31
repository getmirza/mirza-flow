package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.QualityHub
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Dedicated word samples are separate from the content-free keyboard quality stream. */
object MirzaWordReports {
    private const val PREF_ON = "mirza_word_reports"
    private const val PREF_ASKED = "mirza_word_reports_asked"
    private const val PREF_ID = "mirza_word_report_id"
    private const val PREF_DELETE_ASKED = "mirza_word_reports_delete_asked_at"
    /** Report ids whose delete request the server has not taken yet (C2 review 1, finding 6). */
    private const val PREF_DELETE_PENDING = "mirza_word_reports_delete_pending"
    /** A failed delete request is tried again after this long while the app runs, and at every start. */
    private const val RETRY_MINUTES = 15L

    /** The disclosure and the switch show: a build with a server address, or a debug build (for review on the emulator). */
    val shown: Boolean get() = app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL.isNotEmpty() || app.getmirza.keyboard.BuildConfig.DEBUG

    /** Set at start ([start]); tests put their own. The keyboard service reports through it only. */
    @Volatile var reporter: WordReporter? = null

    private fun prefs(context: Context) = DirectBootAwareSharedPreferences.create(context)

    /** The server address the reporter was started with. */
    private var endpoint = app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL

    fun isOn(context: Context) = prefs(context).getBoolean(PREF_ON, true) // on until the person says no (owner, 22 Dec 2026)
    fun wasAsked(context: Context) = prefs(context).getBoolean(PREF_ASKED, false)

    /**
     * Called once when the app starts; reads only its own settings, no pack table (MirzaPacksTest, review 3). Before
     * the first unlock after a restart the settings cannot be read: until then the reporter has no consent and no id,
     * and the choice, the id and the waiting delete requests are read right after the unlock (C2 review 2, finding 6).
     */
    fun start(context: Context, endpoint: String = app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL) {
        val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val io = Executors.newSingleThreadScheduledExecutor { Thread(it, "mirza-words").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }
        val appContext = context.applicationContext
        val uploader = WordUploader(http) { reporter?.eventsWanted() == true }
        this.endpoint = endpoint
        val made = WordReporter(
            endpoint,
            io,
            uploader::upload,
            cancel = uploader::cancel,
            saveDeletions = { prefs(appContext).edit().putStringSet(PREF_DELETE_PENDING, it).apply() },
            retryLater = { task -> io.schedule(task, RETRY_MINUTES, TimeUnit.MINUTES) },
        )
        reporter = made
        app.getmirza.qalam.DirectBoot.whenUnlocked(appContext) {
            migrateChoice(appContext)
            made.addDeletions(pendingDeletions(appContext)) // left from the last run: they go now, without waiting for typing
            sync(appContext, made)
        }
    }

    /** Only the old combined answer is migrated. Later switches are independent. */
    internal fun migrateChoice(context: Context) {
        val settings = prefs(context)
        val marker = "mirza_quality_choice_migrated_128"
        if (settings.getBoolean(marker, false)) return
        if (wasAsked(context) && !isOn(context) &&
            !app.getmirza.qalam.Prefs(context).hasQualityChoice) {
            QualityHub.setConsent(context, false)
        }
        settings.edit().putBoolean(marker, true).apply()
    }

    /** Delete requests saved by the last run and not yet taken by the server. */
    fun pendingDeletions(context: Context): Set<String> = prefs(context).getStringSet(PREF_DELETE_PENDING, null).orEmpty().toSet()

    private fun sync(context: Context, r: WordReporter? = reporter) {
        r ?: return
        r.reportId = reportId(context)
        r.consented = isOn(context)
    }

    private fun reportId(context: Context): String {
        val p = prefs(context)
        return p.getString(PREF_ID, null) ?: UUID.randomUUID().toString().also { p.edit().putString(PREF_ID, it).apply() }
    }

    /**
     * The settings switch: off turns reports off at once; on opens the disclosure, whose «باشه» turns reports on again.
     */
    fun switchTapped(activity: Activity, on: Boolean) {
        if (on) activity.startActivity(Intent(activity, MirzaWordsConsentActivity::class.java))
        else setOn(activity, false)
    }

    /** A rejection on the combined notice stops both streams. Acknowledgment
     * never overrides a separate opt-out in the quality settings. */
    internal fun answerNotice(context: Context, on: Boolean) {
        if (!on) QualityHub.setConsent(context, false)
        setOn(context, on)
    }

    /** The answer: «باشه» (on) or «مخالفم» (off). Without an answer reports are on. */
    internal fun setOn(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(PREF_ON, on).putBoolean(PREF_ASKED, true).apply()
        sync(context)
    }

    /**
     * «درخواست پاک شدن داده‌هایم»: the switch goes off, nothing waiting is sent, the server is asked to delete what it
     * keeps under the old id, and a new id starts, so later reports (after a new «موافقم») are not joined to the old ones.
     */
    fun requestDeletion(context: Context) {
        val old = reportId(context)
        val next = UUID.randomUUID().toString()
        // One write: the switch, the new id and the waiting request are on disk together (C2 review 2, findings 4, 6).
        val waiting = if (endpoint.isEmpty()) pendingDeletions(context) else pendingDeletions(context) + old
        prefs(context).edit().putBoolean(PREF_ON, false).putString(PREF_ID, next).putStringSet(PREF_DELETE_PENDING, waiting)
            .putLong(PREF_DELETE_ASKED, System.currentTimeMillis()).apply()
        reporter?.requestDeletion(old, next)
        sync(context)
    }

    /** The short card at the top of Settings: from the first run, until it is answered (owner, 22 Dec 2026). */
    fun cardDue(asked: Boolean): Boolean = !asked

    /**
     * The short notice at the top of Settings, or null when it is answered ([cardDue]).
     * «باشه» and «مخالفم» answer it once; «بیشتر بخوانید» opens the whole disclosure ([MirzaWordsConsentActivity]).
     * [onAnswered] takes the card away.
     */
    fun consentCard(activity: Activity, onAnswered: () -> Unit): View? {
        if (!shown || !cardDue(wasAsked(activity))) return null
        return activity.card {
            addView(activity.text(TITLE, MirzaTokens.Type.subtitle1))
            addView(activity.text(CARD_BODY, MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(activity.primaryButton(AGREE) { setOn(activity, true); onAnswered() }.apply { contentDescription = AGREE },
                    LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(activity.secondaryButton(NO) { answerNotice(activity, false); onAnswered() }.apply { contentDescription = NO },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(8) })
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
            addView(activity.textButton(MORE) { activity.startActivity(Intent(activity, MirzaWordsConsentActivity::class.java)) }.apply { contentDescription = MORE },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }
    }

    /** The card's words: what goes, what never goes, and that it is kept apart from the name. */
    val CARD_BODY get() = tr("هدف ما در کیبورد این که شما با کلیدهای کمتری بنویسید. برای همین می‌خواهیم کیبورد را به حدی خوب کنیم که هیچ موقع انتظار شما را ناکام نگذارد. از شما می‌خواهیم برای این هدف به ما کمک دهید. برای این کار اشتباه‌ها و خطاهای کیبورد برای تحلیل به صورت ناشناس به سرور میرزا فرستاده می‌شود.", "Our aim is that you write with fewer key presses. We want the keyboard to be good enough never to let you down, and we ask for your help. To do this, the keyboard's mistakes and errors are sent anonymously to Mirza's server for analysis.")
    val NO get() = tr("مخالفم", "I disagree")
    val MORE get() = tr("بیشتر بخوانید", "Read more")
    val TITLE get() = tr("کمک شما به بهتر شدن کیبورد", "Your help makes the keyboard better")
    val BODY get() = listOf(
        tr("می‌خواهیم با کلیدهای کمتری به نوشته‌ی دلخواهتان برسید. وقتی اصلاح میرزا را برمی‌گردانید، چیزی را پاک می‌کنید یا از دیکته به تایپ برمی‌گردید، ممکن است کیبورد درست کمکتان نکرده باشد.", "We want you to get the text you mean with fewer key presses. When you undo a Mirza correction, delete something or switch from dictation back to typing, the keyboard may not have helped you properly."),
        tr("برای رفع این مشکل‌ها، پس از ورود به حساب، آمار کار با کیبورد، زمان و ترتیب این کارها، مدل گوشی، نسخه‌ی کیبورد و نوع شبکه به سرور میرزا فرستاده می‌شود.", "To fix these problems, once you are signed in, statistics on your keyboard use, the time and order of these actions, the phone model, the keyboard version and the network type are sent to Mirza's server."),
        tr("برای پشتیبانی، پس از ورود به حساب، مدل و سازنده‌ی گوشی، نسخه‌ی اندروید، زبان و اندازه‌ی صفحه، حافظه و نوع پردازنده، نسخه و محل نصب کیبورد و یک شناسه‌ی تصادفیِ همین نصب هم همراه حساب شما نگه داشته می‌شود. شماره‌ی سریال و آی‌ام‌ای‌آی گوشی برداشته نمی‌شود.", "For support, once you are signed in, the phone's model and maker, Android version, screen language and size, memory and processor type, the keyboard's version and where it was installed from, and a random id of this installation are also kept with your account. The phone's serial number and IMEI are not read."),
        tr("برای بهتر شدن پیشنهادها، هنگام انتخاب پیشنهاد، اصلاح خودکار یا برگرداندن آن، واژه‌ی تایپ‌شده، پیشنهاد میرزا و واژه‌ای که نگه داشتید جداگانه با زمان و شناسه‌ی تصادفی، جدا از نام و شماره‌ی شما فرستاده و نگه داشته می‌شوند. این نمونه‌ها شامل متن کامل، صدا یا محتوای کلیپ‌بورد نیستند.", "To improve suggestions, when you pick a suggestion, or an automatic correction happens or you undo it, the typed word, Mirza's suggestion and the word you kept are sent and stored separately with the time and a random id, apart from your name and number. These samples do not include full text, audio or clipboard content."),
        tr("در حالت خصوصی و کادرهای حساسِ شناسایی‌شده نمونه نمی‌گیریم. گزارش‌ها به‌طور پیش‌فرض روشن‌اند. با زدن «مخالفم» هر دو خاموش می‌شوند. در بخش حریم خصوصی می‌توانید هر کدام را جداگانه تنظیم کنید یا پاک شدن نمونه‌های واژه را بخواهید.", "We take no samples in private mode or in fields recognised as sensitive. Reports are on by default. Tapping \"I disagree\" turns both off. In the privacy section you can set each one separately or ask for the word samples to be deleted."),
    )
    val AGREE get() = tr("باشه", "OK")
    val DECLINE get() = tr("مخالفم", "I disagree")
}

/**
 * The network of [WordReporter]: one POST per call. The events call in flight is kept so «نه» can stop it; a delete
 * request is never cancelled. [eventsWanted] is asked once the events call can be cancelled: a «نه» that came between
 * the reporter's last check and that moment found no call to stop, so the call is stopped here (C2 review 2, finding 4).
 */
internal class WordUploader(private val http: OkHttpClient, private val eventsWanted: () -> Boolean) {
    private val json = "application/json; charset=utf-8".toMediaType()
    private val eventsCall = java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>()

    /** True when the server took [body]. A stopped call throws; [WordReporter] reads that as not taken. */
    fun upload(url: String, body: String): Boolean {
        val call = http.newCall(Request.Builder().url(url).post(body.toRequestBody(json)).build())
        val events = !url.endsWith("/delete")
        if (events) {
            eventsCall.set(call)
            if (!eventsWanted()) call.cancel()
        }
        try { return call.execute().use { it.isSuccessful } } finally { if (events) eventsCall.compareAndSet(call, null) }
    }

    fun cancel() { eventsCall.getAndSet(null)?.cancel() }
}

/** The first-run disclosure (spec ا۶ (2)): one short page, «موافقم» turns word reports on, «نه، ممنون» leaves them off. */
class MirzaWordsConsentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        val page = scrollPage {
            addView(pageHeader(MirzaWordReports.TITLE, null))
            addView(card {
                for (paragraph in MirzaWordReports.BODY) {
                    addView(text(paragraph, MirzaTokens.Type.body1), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) })
                }
            })
            addView(primaryButton(MirzaWordReports.AGREE) { choose(true) }.apply { contentDescription = MirzaWordReports.AGREE }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(textButton(MirzaWordReports.DECLINE) { choose(false) }.apply { contentDescription = MirzaWordReports.DECLINE }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        }
        val root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        app.getmirza.qalam.Monitoring.screen("keyboard_words_consent")
    }

    private fun choose(on: Boolean) {
        MirzaWordReports.answerNotice(this, on)
        finish()
    }

}

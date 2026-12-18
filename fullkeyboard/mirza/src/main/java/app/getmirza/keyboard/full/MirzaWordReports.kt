package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.getmirza.qalam.Appearance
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

/**
 * The app's side of [WordReporter] (spec ا۶, WP C2b): the person's choice («موافقم», the settings switch), the
 * report id, the delete request and the network. Off until the person says «موافقم»; in this build there is no server
 * address ([app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL]), so nothing is kept or sent whatever the choice.
 */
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

    /** The server address the reporter was started with ("" in this build). */
    private var endpoint = app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL

    fun isOn(context: Context) = prefs(context).getBoolean(PREF_ON, false)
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
            made.addDeletions(pendingDeletions(appContext)) // left from the last run: they go now, without waiting for typing
            sync(appContext, made)
        }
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
     * The settings switch (finding 5): off turns reports off at once; on never does by itself, it opens the disclosure,
     * and only its «موافقم» turns reports on.
     */
    fun switchTapped(activity: Activity, on: Boolean) {
        if (on) activity.startActivity(Intent(activity, MirzaWordsConsentActivity::class.java))
        else setOn(activity, false)
    }

    /** The disclosure's answer: «موافقم» (on) or «نه، ممنون» / back (off). The only way reports turn on. */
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

    /**
     * The short card at the top of Settings (owner, 1 Dec, flow screen 11): once, and only after [CARD_AFTER_MS] of use,
     * so the first run is not interrupted by it. [firstOpenMs] 0 (unknown) waits.
     */
    fun cardDue(asked: Boolean, firstOpenMs: Long, nowMs: Long): Boolean =
        !asked && firstOpenMs > 0 && nowMs - firstOpenMs >= CARD_AFTER_MS

    private const val CARD_AFTER_MS = 3 * 24 * 60 * 60 * 1000L

    /**
     * The short question at the top of Settings (owner, 1 Dec, flow screen 11), or null when it is not due ([cardDue]).
     * «موافقم» and «نه» answer it once; «بیشتر بخوانید» opens the whole disclosure ([MirzaWordsConsentActivity]).
     * [onAnswered] takes the card away.
     */
    fun consentCard(activity: Activity, onAnswered: () -> Unit): View? {
        val firstOpen = app.getmirza.qalam.Prefs(activity).firstOpenAtMs
        if (!shown || !cardDue(wasAsked(activity), firstOpen, System.currentTimeMillis())) return null
        return activity.card {
            addView(activity.text(TITLE, MirzaTokens.Type.subtitle1))
            addView(activity.text(CARD_BODY, MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(activity.primaryButton(AGREE) { setOn(activity, true); onAnswered() }.apply { contentDescription = AGREE },
                    LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(activity.secondaryButton(NO) { setOn(activity, false); onAnswered() }.apply { contentDescription = NO },
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(8) })
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
            addView(activity.textButton(MORE) { activity.startActivity(Intent(activity, MirzaWordsConsentActivity::class.java)) }.apply { contentDescription = MORE },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }
    }

    /** The card's words: what goes, what never goes, and that it is kept apart from the name. */
    const val CARD_BODY = "اجازه می‌دهید واژه‌هایی که تایپ می‌کنید و پیشنهادهای کیبورد، جدا از نام شما برای ما فرستاده شود تا پیشنهادها بهتر شود؟ متن کامل و رمزها هرگز فرستاده نمی‌شود."
    const val NO = "نه"
    const val MORE = "بیشتر بخوانید"

    /** The first-run screen's words (spec ا۶ (2)); the policy draft says the same: keyboard/PRIVACY_WORDS_DRAFT.md. */
    const val TITLE = "کمک به بهتر شدن کیبورد"
    val BODY = listOf(
        "برای اینکه پیشنهاد و اصلاح خودکار کیبورد بهتر شود، اگر موافق باشید واژه‌های شما برای تحلیل و ارزیابی به سرور میرزا فرستاده می‌شود.",
        "فقط همین سه چیز می‌رود: واژه‌ای که تایپ کردید، واژه‌ای که کیبورد پیشنهاد داد، و واژه‌ای که خودتان نگه داشتید. متن کامل و جمله‌ها نمی‌رود.",
        "هرگز نمی‌رود: کادر رمز، کد یک‌بارمصرف، شماره کارت و شبا، هر واژه‌ای با عدد، هرچه در حالت خصوصی بنویسید، و هرچه از کلیپ‌بورد بچسبانید.",
        "این داده جدا از نام و شماره‌ی شما نگه داشته می‌شود، مدت محدودی می‌ماند و فقط چند نفر از تیم میرزا با ثبت هر دسترسی آن را می‌بینند.",
        "هر وقت بخواهید در تنظیمات ← حریم خصوصی خاموشش کنید یا پاک شدن داده‌هایتان را بخواهید.",
    )
    const val AGREE = "موافقم"
    const val DECLINE = "نه، ممنون"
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
        MirzaWordReports.setOn(this, on)
        finish()
    }

    /** Back is «نه، ممنون»: the screen does not come again, and nothing is sent. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        choose(false)
    }
}

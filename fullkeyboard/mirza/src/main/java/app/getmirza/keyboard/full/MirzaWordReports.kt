package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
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

    fun isOn(context: Context) = prefs(context).getBoolean(PREF_ON, false)
    fun wasAsked(context: Context) = prefs(context).getBoolean(PREF_ASKED, false)

    /** Called once when the app starts; reads only its own settings, no pack table (MirzaPacksTest, review 3). */
    fun start(context: Context) {
        val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        val io = Executors.newSingleThreadScheduledExecutor { Thread(it, "mirza-words").apply { priority = Thread.MIN_PRIORITY; isDaemon = true } }
        val json = "application/json; charset=utf-8".toMediaType()
        val appContext = context.applicationContext
        // The events call in flight, so «نه» can stop it (finding 5); a delete request is never cancelled.
        val eventsCall = java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>()
        reporter = WordReporter(
            app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL,
            io,
            { url, body ->
                val call = http.newCall(Request.Builder().url(url).post(body.toRequestBody(json)).build())
                val events = !url.endsWith("/delete")
                if (events) eventsCall.set(call)
                try { call.execute().use { it.isSuccessful } } finally { if (events) eventsCall.compareAndSet(call, null) }
            },
            cancel = { eventsCall.getAndSet(null)?.cancel() },
            deletions = pendingDeletions(appContext),
            saveDeletions = { prefs(appContext).edit().putStringSet(PREF_DELETE_PENDING, it).apply() },
            retryLater = { task -> io.schedule(task, RETRY_MINUTES, TimeUnit.MINUTES) },
        ).also {
            sync(context, it)
            it.flush() // delete requests left from the last run go now, without waiting for typing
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
        prefs(context).edit().putBoolean(PREF_ON, false).remove(PREF_ID).putLong(PREF_DELETE_ASKED, System.currentTimeMillis()).apply()
        reporter?.requestDeletion(old)
        sync(context)
    }

    /** On the settings home (the app's first page after the welcome): asks once, with its own screen. */
    fun askOnce(activity: Activity) {
        if (!shown || wasAsked(activity) || activity is MirzaWordsConsentActivity) return
        activity.startActivity(Intent(activity, MirzaWordsConsentActivity::class.java))
    }

    /** The first-run screen's words (spec ا۶ (2)); the policy draft says the same: keyboard/PRIVACY_WORDS_DRAFT.md. */
    const val TITLE = "کمک به بهتر شدن کیبرد"
    val BODY = listOf(
        "برای اینکه پیشنهاد و اصلاح خودکار کیبرد بهتر شود، اگر موافق باشید واژه‌های شما برای تحلیل و ارزیابی به سرور میرزا فرستاده می‌شود.",
        "فقط همین سه چیز می‌رود: واژه‌ای که تایپ کردید، واژه‌ای که کیبرد پیشنهاد داد، و واژه‌ای که خودتان نگه داشتید. متن کامل و جمله‌ها نمی‌رود.",
        "هرگز نمی‌رود: کادر رمز، کد یک‌بارمصرف، شماره کارت و شبا، هر واژه‌ای با عدد، هرچه در حالت خصوصی بنویسید، و هرچه از کلیپ‌بورد بچسبانید.",
        "این داده جدا از نام و شمارهٔ شما نگه داشته می‌شود، مدت محدودی می‌ماند و فقط چند نفر از تیم میرزا با ثبت هر دسترسی آن را می‌بینند.",
        "هر وقت بخواهید در تنظیمات ← حریم خصوصی خاموشش کنید یا پاک شدن داده‌هایتان را بخواهید.",
    )
    const val AGREE = "موافقم"
    const val DECLINE = "نه، ممنون"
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

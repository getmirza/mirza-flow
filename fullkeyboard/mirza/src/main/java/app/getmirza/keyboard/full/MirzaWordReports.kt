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
    /** The misses notice (owner, 1 Jan 2027): accepted, and answered at all. Off until «موافقم» on that notice. */
    private const val PREF_MISSES = "mirza_word_misses_v2" // v2: a yes given on the short card of the test builds does not carry over
    private const val PREF_MISSES_ASKED = "mirza_word_misses_asked_v2"
    private const val PREF_MISS_DELETE_PENDING = "mirza_word_misses_delete_pending"

    /** The disclosure and the switch show: a build with a server address, or a debug build (for review on the emulator). */
    val shown: Boolean get() = app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL.isNotEmpty() || app.getmirza.keyboard.BuildConfig.DEBUG

    /** Set at start ([start]); tests put their own. The keyboard service reports through it only. */
    @Volatile var reporter: WordReporter? = null

    /**
     * The places the keyboard did not serve the person ([MirzaMisses]). On with word reports on AND the misses notice
     * accepted ([missesOn]). Null only in a build with no address; tests put their own.
     */
    @Volatile var misses: WordReporter? = null

    /** This build can record misses: their notice, switch and privacy line show. */
    val missesShown: Boolean get() = misses != null

    fun missesOn(context: Context) = prefs(context).getBoolean(PREF_MISSES, false)
    fun missesAsked(context: Context) = prefs(context).getBoolean(PREF_MISSES_ASKED, false)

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
    fun start(context: Context, endpoint: String = app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL, missEndpoint: String = app.getmirza.keyboard.BuildConfig.WORD_MISS_URL) {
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
        // The misses: the same reporter code with its own address, its own waiting delete requests and the build's name.
        val missUploader = WordUploader(http, dropRefused = true) { misses?.eventsWanted() == true }
        val missed = if (missEndpoint.isEmpty()) null else WordReporter(
            missEndpoint,
            io,
            missUploader::upload,
            cancel = missUploader::cancel,
            saveDeletions = { prefs(appContext).edit().putStringSet(PREF_MISS_DELETE_PENDING, it).apply() },
            retryLater = { task -> io.schedule(task, RETRY_MINUTES, TimeUnit.MINUTES) },
            path = "misses",
            appVersion = app.getmirza.keyboard.BuildConfig.VERSION_NAME.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '.' || it == '-' }.take(32),
        )
        misses = missed
        app.getmirza.qalam.DirectBoot.whenUnlocked(appContext) {
            migrateChoice(appContext)
            made.addDeletions(pendingDeletions(appContext)) // left from the last run: they go now, without waiting for typing
            missed?.addDeletions(prefs(appContext).getStringSet(PREF_MISS_DELETE_PENDING, null).orEmpty().toSet())
            sync(appContext, made, missed)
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

    private fun sync(context: Context, r: WordReporter? = reporter, m: WordReporter? = misses) {
        if (r == null && m == null) return
        val id = reportId(context)
        r?.reportId = id
        r?.consented = isOn(context)
        // The misses go under the same id; the word switch off turns them off too.
        m?.reportId = id
        m?.consented = isOn(context) && missesOn(context)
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

    /** The misses notice's answer, or their switch in «حریم خصوصی»; word reports stay as they are. */
    internal fun setMisses(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(PREF_MISSES, on).putBoolean(PREF_MISSES_ASKED, true).apply()
        sync(context)
        app.getmirza.qalam.Monitoring.event("keyboard_misses_choice", mapOf("on" to on))
    }

    /** The misses switch: off at once; on opens their notice, whose «موافقم» turns them on. */
    fun missesSwitchTapped(activity: Activity, on: Boolean) {
        if (on) activity.startActivity(missesNotice(activity)) else setMisses(activity, false)
    }

    private fun missesNotice(context: Context) = Intent(context, MirzaWordsConsentActivity::class.java).putExtra(MirzaWordsConsentActivity.MISSES, true)

    /**
     * «درخواست پاک شدن داده‌هایم»: the switch goes off, nothing waiting is sent, the server is asked to delete what it
     * keeps under the old id, and a new id starts, so later reports (after a new «موافقم») are not joined to the old ones.
     */
    fun requestDeletion(context: Context) {
        val old = reportId(context)
        val next = UUID.randomUUID().toString()
        // One write: the switch, the new id and the waiting request are on disk together (C2 review 2, findings 4, 6).
        val waiting = if (endpoint.isEmpty()) pendingDeletions(context) else pendingDeletions(context) + old
        val edit = prefs(context).edit().putBoolean(PREF_ON, false).putString(PREF_ID, next).putStringSet(PREF_DELETE_PENDING, waiting)
            .putLong(PREF_DELETE_ASKED, System.currentTimeMillis())
        // The misses are kept on their own server: it is asked too, and they stay off until the person turns them on again.
        if (misses != null) edit.putBoolean(PREF_MISSES, false)
            .putStringSet(PREF_MISS_DELETE_PENDING, prefs(context).getStringSet(PREF_MISS_DELETE_PENDING, null).orEmpty() + old)
        edit.apply()
        reporter?.requestDeletion(old, next)
        misses?.requestDeletion(old, next)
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
        if (shown && cardDue(wasAsked(activity))) return noticeCard(activity, TITLE, CARD_BODY, AGREE, Intent(activity, MirzaWordsConsentActivity::class.java)) { on ->
            if (on) setOn(activity, true) else answerNotice(activity, false)
            onAnswered()
        }
        // A test build, once the first notice is answered and word reports are on: the misses notice, until it is answered.
        if (missesCardDue(missesShown, isOn(activity), missesAsked(activity))) return noticeCard(activity, MISS_TITLE, MISS_CARD_BODY, MISS_READ, missesNotice(activity)) { on ->
            // The card does not name every item: only the whole notice can turn the misses on.
            if (on) activity.startActivity(missesNotice(activity)) else {
                setMisses(activity, false)
                onAnswered()
            }
        }
        return null
    }

    /** The misses notice shows only where they can be recorded, with word reports on, until it is answered. */
    fun missesCardDue(build: Boolean, wordsOn: Boolean, asked: Boolean): Boolean = build && wordsOn && !asked

    private fun noticeCard(activity: Activity, title: String, body: String, agree: String, more: Intent, answer: (Boolean) -> Unit): View = activity.card {
        addView(activity.text(title, MirzaTokens.Type.subtitle1))
        addView(activity.text(body, MirzaTokens.Type.body2, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(activity.primaryButton(agree) { answer(true) }.apply { contentDescription = agree },
                LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(activity.secondaryButton(NO) { answer(false) }.apply { contentDescription = NO },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        addView(activity.textButton(MORE) { activity.startActivity(more) }.apply { contentDescription = MORE },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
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

    // The misses notice (owner, 1 Jan 2027; for everyone from 1.2.16; the text waits for the owner's approval). It names every item that goes:
    // the first notice says no full text is sent, and a changed dictation is a stretch of text.
    val MISS_TITLE get() = tr("کیبورد کجا کمکتان نکرد؟", "Where did the keyboard not help you?")
    val MISS_CARD_BODY get() = tr("اگر موافق باشید، هر جا کیبورد کمکتان نکرد همان مورد بدون نام و شماره‌ی شما برای ما فرستاده می‌شود: واژه‌ای که پیشنهاد نشد، واژه‌ای که با کشیدن انگشت اشتباه نوشته شد، و تکه‌ای از متن دیکته که با کلیدها عوضش کردید. این تکه می‌تواند چند جمله باشد.", "If you agree, wherever the keyboard did not help you, that item is sent to us without your name or number: a word that was not offered, a word a swipe wrote wrong, and a stretch of dictated text you changed with the keys. That stretch can be several sentences.")
    val MISS_BODY get() = listOf(
        tr("می‌خواهیم ببینیم کیبورد کجا کمکتان نکرد تا همان‌جا را درست کنیم. اگر موافق باشید، این چهار مورد به سرور میرزا فرستاده می‌شود:", "We want to see where the keyboard did not help you, so that we fix exactly that. If you agree, these four items are sent to Mirza's server:"),
        tr("۱. واژه‌ای که خودتان با کلیدها نوشتید و کیبورد هیچ‌وقت پیشنهادش نکرد: همان واژه، و واژه‌هایی که نوار پیشنهاد هنگام نوشتنش نشان می‌داد.", "1. A word you wrote with the keys that the keyboard never offered: that word, and the words the suggestion bar showed while you wrote it."),
        tr("۲. واژه‌ای که کیبورد دیر پیشنهاد کرد، یعنی بعد از حرف پنجم: همان واژه، و واژه‌هایی که نوار پیشنهاد هنگام نوشتنش نشان می‌داد.", "2. A word the keyboard offered late, that is after the fifth letter: that word, and the words the suggestion bar showed while you wrote it."),
        tr("۳. واژه‌ای که با کشیدن انگشت نوشتید و کیبورد اشتباه نوشت: واژه‌ای که کیبورد نوشت، واژه‌های دیگری که پیشنهاد داد، واژه‌ای که به جایش گذاشتید، و مسیر انگشتتان روی کلیدها.", "3. A word you swiped that the keyboard wrote wrong: the word it wrote, the other words it offered, the word you put in its place, and the path of your finger over the keys."),
        tr("۴. متن دیکته‌ای که بعد با کلیدها عوضش کردید: همان تکه از متن، پیش از تغییر و پس از آن. این تکه می‌تواند چند جمله باشد. اگر دیکته چیزی ننوشت و خودتان با کلیدها نوشتید، آنچه به جایش نوشتید هم فرستاده می‌شود (تا ۲۰۰ حرف). رقم‌ها پوشانده می‌شوند و تکه‌ای که ایمیل یا نشانی سایت دارد فرستاده نمی‌شود.", "4. Dictated text you then changed with the keys: that stretch of text, before the change and after it. The stretch can be several sentences. If dictation wrote nothing and you wrote with the keys yourself, what you wrote in its place is sent too (up to 200 characters). Digits are masked, and a stretch with an e-mail or a web address is not sent."),
        tr("این موردها بدون نام، شماره و حساب شما و فقط با یک شناسه‌ی تصادفی فرستاده می‌شوند و حداکثر ۹۰ روز نگه داشته می‌شوند. صدا، متن کامل کادر و کلیپ‌بورد فرستاده نمی‌شود. همراه هر مورد، زمان، زبان و نسخه‌ی کیبورد هم می‌رود. در حالت خصوصی و در کادرهایی که کیبورد رمز، کد، کارت، تلفن، آدرس یا ایمیل تشخیص بدهد چیزی برداشته نمی‌شود.", "These items are sent without your name, number or account, only with a random id, and are kept for at most 90 days. Audio, the field's full text and the clipboard are not sent. Each item carries its time, language and the keyboard version. Nothing is taken in private mode or in fields the keyboard recognises as password, code, card, phone, address or e-mail."),
        tr("اگر «مخالفم» را بزنید، هیچ‌کدام از این چهار مورد فرستاده نمی‌شود و بقیه‌ی کیبورد مثل قبل کار می‌کند. هر وقت خواستید، در «حریم خصوصی» خاموشش کنید یا پاک شدن داده‌هایتان را بخواهید.", "If you tap \"I disagree\", none of these four items is sent and the rest of the keyboard works as before. Whenever you like, turn it off under \"Privacy\" or ask for your data to be deleted."),
    )
    /** Shown on the notice while the word reports are off: they carry the misses, so its yes turns them on too. */
    val MISS_NEEDS_WORDS get() = tr("فرستادن واژه‌ها الان خاموش است. با «موافقم» آن هم روشن می‌شود.", "Word sending is off now. «I agree» turns it on too.")
    val MISS_AGREE get() = tr("موافقم", "I agree")
    val MISS_READ get() = tr("خواندن و موافقت", "Read and agree")
}

/**
 * The network of [WordReporter]: one POST per call. The events call in flight is kept so «نه» can stop it; a delete
 * request is never cancelled. [eventsWanted] is asked once the events call can be cancelled: a «نه» that came between
 * the reporter's last check and that moment found no call to stop, so the call is stopped here (C2 review 2, finding 4).
 */
internal class WordUploader(private val http: OkHttpClient, private val dropRefused: Boolean = false, private val eventsWanted: () -> Boolean) {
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
        try {
            return call.execute().use {
                // The misses only: when a request went, how many of each kind and what the server said (never the body), for support.
                if (dropRefused) app.getmirza.qalam.AppLog.d("misses", (if (events) "batch " + KINDS.joinToString(" ") { k -> "$k=${body.split("\"kind\":\"$k\"").size - 1}" } else "delete") + " status=${it.code}")
                it.isSuccessful || (events && refused(it.code))
            }
        } finally { if (events) eventsCall.compareAndSet(call, null) }
    }

    /**
     * The misses' server said the batch is too large or not valid (413, 422): the same batch would be refused again,
     * so it is dropped, and counted (the status only) so a build that writes refused batches shows.
     */
    private fun refused(status: Int): Boolean {
        if (!dropRefused || (status != 413 && status != 422)) return false
        app.getmirza.qalam.Monitoring.event("keyboard_miss_refused", mapOf("status" to status))
        return true
    }

    fun cancel() { eventsCall.getAndSet(null)?.cancel() }

    private companion object {
        val KINDS = listOf("no_offer", "swipe_fix", "voice_fix")
    }
}

/** The first-run disclosure (spec ا۶ (2)): one short page, «موافقم» turns word reports on, «نه، ممنون» leaves them off. */
class MirzaWordsConsentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        misses = intent?.getBooleanExtra(MISSES, false) == true
        val agree = if (misses) MirzaWordReports.MISS_AGREE else MirzaWordReports.AGREE
        val page = scrollPage {
            addView(pageHeader(if (misses) MirzaWordReports.MISS_TITLE else MirzaWordReports.TITLE, null))
            addView(card {
                val needsWords = listOfNotNull(MirzaWordReports.MISS_NEEDS_WORDS.takeIf { misses && !MirzaWordReports.isOn(context) })
                for (paragraph in if (misses) MirzaWordReports.MISS_BODY + needsWords else MirzaWordReports.BODY) {
                    addView(text(paragraph, MirzaTokens.Type.body1), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) })
                }
            })
            addView(primaryButton(agree) { choose(true) }.apply { contentDescription = agree }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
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
        app.getmirza.qalam.Monitoring.screen(if (misses) "keyboard_misses_consent" else "keyboard_words_consent")
    }

    /** This page is the misses notice ([MISSES]): its answer changes only them. */
    private var misses = false

    private fun choose(on: Boolean) {
        // The misses go only with the word reports on: a yes here that left them off showed as «off» (owner, 2 Jan 2027).
        if (misses && on && !MirzaWordReports.isOn(this)) MirzaWordReports.setOn(this, true)
        if (misses) MirzaWordReports.setMisses(this, on) else MirzaWordReports.answerNotice(this, on)
        finish()
    }

    companion object {
        const val MISSES = "misses"
    }

}

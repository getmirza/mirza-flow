package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.ModelsPage
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OwnVoiceRow
import app.getmirza.qalam.navRow
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.util.concurrent.Executors

/**
 * «مدل‌های میرزا» (owner, 15 Dec 2026): «مدل‌ها را برای فارسی و انگلیسی در زمان انبوردینگ دانلود کنه؛ اگه اسکیپ کرد
 * فقط با دیکشنری بتونه کار کنه و هر از چندی یادآوری کنیم». Two rows: the next-word model of the keys (swipe and word
 * suggestions; Persian only, there is no English model yet) and «صدای من», the voice print offline dictation keeps
 * to the owner's voice ([OwnVoiceRow]: its model download and the recording with a text to read). The same rows are
 * the first run's page and the reminder's ([MirzaModelsActivity]).
 */
object MirzaModelsPage : ModelsPage {
    private const val PREF_ANSWERED = "mirza_models_answered"
    /** The model pack's size, said before the download (beta manifest, 15 Dec 2026: 13 049 137 bytes). */
    private const val MODEL_MB = 13

    private val main = Handler(Looper.getMainLooper())
    private val check = Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-models-page").apply { isDaemon = true } }
    /** Read off the main thread ([MirzaPacks.modelReady] waits on the packs thread); null until the first read. */
    @Volatile private var ready: Boolean? = null
    private var ownVoice: OwnVoiceRow? = null

    private fun prefs(context: Context) = DirectBootAwareSharedPreferences.create(context)

    override fun answered(activity: Activity): Boolean = prefs(activity).getBoolean(PREF_ANSWERED, false)

    private fun answer(context: Context, how: String) {
        prefs(context).edit().putBoolean(PREF_ANSWERED, true).apply()
        Monitoring.event("models_page_answer", mapOf("answer" to how))
    }

    override fun view(activity: Activity, redraw: () -> Unit): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        MirzaPacks.onModelChanged = { main.post { if (!activity.isDestroyed) { refreshReady(activity, redraw) } } }
        if (ready == null) refreshReady(activity, redraw)
        val state = when {
            ready == true -> tr("دانلود شده", "Downloaded")
            MirzaPacks.modelDownloading -> tr("در حال دانلود", "Downloading")
            else -> persianDigits(tr("دانلود نشده، $MODEL_MB مگابایت", "Not downloaded, $MODEL_MB MB"))
        }
        addView(navRow(activity, null, tr("پیش‌بینی کلمه و سوایپ فارسی", "Persian word prediction and swipe"), state) {
            if (ready != true && !MirzaPacks.modelDownloading) { download(activity); redraw() }
        })
        addView(activity.text(tr("کلمه‌ی بعدی را حدس می‌زند و در سوایپ، کلمه‌ی درست را انتخاب می‌کند؛ مثلاً «سلام» به‌جای «سالم».",
            "Guesses the next word and picks the right word in a swipe."), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        val row = OwnVoiceRow(activity, redraw).also { ownVoice = it }
        addView(row.view(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = (16 * activity.resources.displayMetrics.density).toInt()
        })
    }

    private fun refreshReady(context: Context, redraw: () -> Unit) {
        check.execute {
            val now = runCatching { MirzaPacks.modelReady() }.getOrDefault(false)
            val changed = now != ready
            ready = now
            if (changed) main.post(redraw)
        }
    }

    override fun download(activity: Activity, done: (() -> Unit)?) {
        if (ready != true) MirzaPacks.downloadModelNow(activity)
        answer(activity, "download")
        if (done == null) return
        // The first run takes the voice here too (owner, 15 Dec 2026: «تو فرآیند آنبوردینگ صدای من را نگرفت»).
        ownVoice?.begin(done) ?: done()
    }

    override fun later(activity: Activity) {
        answer(activity, "later")
        MirzaModelsReminder.shown(activity, System.currentTimeMillis())
    }

    override fun detach() {
        ownVoice?.detach()
        ownVoice = null
        MirzaPacks.onModelChanged = null
    }

    private fun persianDigits(s: String) = app.getmirza.qalam.Dates.persianDigits(s)
}

/**
 * The reminder for a skipped model (owner, 15 Dec 2026: «هر از چندی بهش یادآوری کنیم»): a line in the keyboard's top
 * bar, at a keyboard open, at most once every [EVERY_MS], while the next-word model is not on the phone. A tap opens
 * the models page ([MirzaModelsActivity]). Never in a sensitive field or private mode.
 */
object MirzaModelsReminder {
    const val EVERY_MS = 3L * 24 * 60 * 60 * 1000
    const val SHOW_MS = 8_000L
    private const val PREF_LAST = "mirza_models_reminded_at"

    val TEXT = { tr("مدل سوایپ فارسی دانلود نشده؛ برای دانلود بزنید", "The Persian swipe model is not downloaded; tap to download") }

    /** Pure: whether a keyboard open now reminds. [lastShown] 0: never shown. */
    fun due(now: Long, modelReady: Boolean, downloading: Boolean, blocked: Boolean, lastShown: Long): Boolean =
        !modelReady && !downloading && !blocked && (lastShown == 0L || now - lastShown >= EVERY_MS)

    fun lastShown(context: Context): Long = DirectBootAwareSharedPreferences.create(context).getLong(PREF_LAST, 0L)

    fun shown(context: Context, now: Long) = DirectBootAwareSharedPreferences.create(context).edit().putLong(PREF_LAST, now).apply()
}

/** The models page over whatever is open, from the reminder's tap. */
class MirzaModelsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Monitoring.event("models_reminder_opened")
        lateinit var box: LinearLayout
        fun fill() { box.removeAllViews(); box.addView(MirzaModelsPage.view(this) { if (!isFinishing) fill() }) }
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fill()
        val dialog = MirzaDialog.show(
            this,
            tr("مدل‌های میرزا", "Mirza's models"),
            tr("با این‌ها سوایپ و پیشنهاد کلمه دقیق‌تر می‌شود و دیکته فقط صدای شما را می‌نویسد. روی همین گوشی می‌مانند.",
                "With these, swipe and word suggestions get more accurate and dictation writes only your voice. They stay on this phone."),
            listOf(
                DialogButton(tr("بعداً", "Later")) { MirzaModelsPage.later(this) },
                DialogButton(tr("دانلود", "Download"), DialogButton.Style.PRIMARY) { MirzaModelsPage.download(this) },
            ),
            content = box,
        )
        dialog.setOnDismissListener { window.decorView.post { if (!isFinishing) finish() } }
    }

    override fun onDestroy() {
        MirzaModelsPage.detach()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        OwnVoiceRow.onMicAnswer(this, requestCode)
    }

    companion object {
        fun open(context: Context) = context.startActivity(
            Intent(context, MirzaModelsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

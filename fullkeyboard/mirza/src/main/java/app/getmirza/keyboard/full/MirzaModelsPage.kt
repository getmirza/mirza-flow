package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.ModelDownloads
import app.getmirza.qalam.OfflineEngine
import app.getmirza.qalam.OfflineFallbackDownloads
import app.getmirza.qalam.OfflineModelSpec
import app.getmirza.qalam.OfflineModels
import app.getmirza.qalam.OfflineSetup
import app.getmirza.qalam.OwnVoiceStore
import app.getmirza.qalam.ModelsPage
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OwnVoiceRow
import app.getmirza.qalam.dp
import app.getmirza.qalam.navRow
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.util.concurrent.Executors

/**
 * «مدل‌های میرزا» (owner, 15 Dec 2026): «مدل‌ها را برای فارسی و انگلیسی در زمان انبوردینگ دانلود کنه؛ اگه اسکیپ کرد
 * فقط با دیکشنری بتونه کار کنه و هر از چندی یادآوری کنیم». Two rows: the next-word model of the keys (swipe and word
 * suggestions; Persian, and since 21 Dec 2026 an English one on a row of its own), the offline speech model (and since
 * 21 Dec 2026 the English one on a row of its own, [MirzaEnglishVoice]) and «صدای من», the voice print offline dictation keeps
 * to the owner's voice ([OwnVoiceRow]: its model download and the recording with a text to read). The same rows are
 * the first run's page and the reminder's ([MirzaModelsActivity]).
 */
object MirzaModelsPage : ModelsPage {
    private const val PREF_ANSWERED = "mirza_models_answered"
    /** The model pack's size, said before the download (beta manifest, 15 Dec 2026: 13 049 137 bytes). */
    private const val MODEL_MB = 13
    /** The English model pack's size (model e1 as the keyboard runs it, 21 Dec 2026: 13 039 175 bytes). */
    const val MODEL_EN_MB = 13

    private val main = Handler(Looper.getMainLooper())
    private val check = Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-models-page").apply { isDaemon = true } }
    /** Read off the main thread ([MirzaPacks.modelReady] waits on the packs thread); null until the first read. */
    @Volatile private var ready: Boolean? = null
    /** The English model: in use, and offered (in use, or the site's manifest names it: [MirzaPacks.modelListed]). Read as [ready] is. */
    @Volatile private var readyEn = false
    @Volatile private var offeredEn = false
    /** The person asked for the English model and it is not on the phone yet (it waits for Wi-Fi, or downloads). */
    @Volatile private var wantedEn = false
    private var ownVoice: OwnVoiceRow? = null

    private fun prefs(context: Context) = DirectBootAwareSharedPreferences.create(context)

    override fun answered(activity: Activity): Boolean = prefs(activity).getBoolean(PREF_ANSWERED, false)

    private fun answer(context: Context, how: String) {
        prefs(context).edit().putBoolean(PREF_ANSWERED, true).apply()
        Monitoring.event("models_page_answer", mapOf("answer" to how))
    }

    override fun view(activity: Activity, redraw: () -> Unit): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        activeRedraw = { if (!activity.isDestroyed) redraw() }
        MirzaPacks.onModelChanged = {
            if (!MirzaPacks.modelDownloading && !MirzaPacks.modelDownloading(MirzaLmLanguage.ENGLISH)) {
                main.post { if (!activity.isDestroyed) refreshReady(activity, forceRedraw = true) { activeRedraw?.invoke() } }
            } else {
                scheduleRedraw()
            }
        }
        if (offlineListener == null) {
            val l: (OfflineModelSpec?) -> Unit = { main.post { activeRedraw?.invoke() } }
            offlineListener = l
            OfflineFallbackDownloads.listen(l)
            // The offline model's percent, at most four times a second.
            val d = ModelDownloads.Listener { scheduleRedraw() }
            downloadListener = d
            ModelDownloads.listen(d)
        }
        refreshReady(activity) { activeRedraw?.invoke() } // redraws only when it changed
        // Owner, 15 Dec 2026: «هنوز نمی‌تونم مطمئن باشم ... را روش گذاشته‌ام یا نه». Every model on its own row with a
        // plain ✓ or ✗, and one line on top that counts them.
        val lm = ready == true
        val lmDownloading = !lm && MirzaPacks.modelDownloading
        val lmPercent = MirzaPacks.modelDownloadPercent
        // The English next-word model (owner, 21 Dec 2026): a row of its own, once the site has the pack.
        val en = readyEn
        val enDownloading = !en && MirzaPacks.modelDownloading(MirzaLmLanguage.ENGLISH)
        val enShown = offeredEn || enDownloading
        val enPercent = MirzaPacks.modelDownloadPercent(MirzaLmLanguage.ENGLISH)
        val voiceSupported = OfflineSetup.isSupported()
        val voice = OfflineSetup.isReady(activity)
        // «صدای من» is the speaker recognition: one row, its model and the recording together (owner, 15 Dec 2026:
        // «مدل ۳ و ۴ یکی نیستند؟»).
        val mine = OwnVoiceStore.isEnrolled(activity) && OwnVoiceStore.isModelReady(activity)
        val voiceQueued = !voice && OfflineFallbackDownloads.isQueued(activity)
        val voiceOnline = voiceQueued && OfflineEngine.isOnline(activity)
        // The English speech model (owner, 21 Dec 2026: «مدل صوتی انگلیسی را هم بده»): a row of its own ([MirzaEnglishVoice]).
        // Since 31 Dec 2026 one for every language that is on.
        val voices = MirzaVoices.all(activity).filter { it.offered(activity) }
        val voicesReady = voices.map { it.ready(activity) }
        val counted = listOfNotNull(lm, en.takeIf { enShown }, voice.takeIf { voiceSupported }, mine) + voicesReady
        val busy = lmDownloading || enDownloading || voices.any { it.running(activity) != null } || (voiceSupported && voiceOnline && !OfflineFallbackDownloads.isWifiOnly(activity)) || OwnVoiceStore.hasPending(activity)
        addView(activity.text(MirzaModelsStatus.head(counted.count { it }, counted.size, busy), MirzaTokens.Type.body1, MirzaTokens.textPrimary))

        addView(navRow(activity, null, tr("مدل زبانی فارسی", "Persian language model"), MirzaModelsStatus.state(lm, lmDownloading,
            tr("نصب نشده، $MODEL_MB مگابایت", "Not installed, $MODEL_MB MB"), lmPercent)) {
            if (!lm && !MirzaPacks.modelDownloading) { MirzaPacks.downloadModelNow(activity); answer(activity, "download"); redraw() }
        })
        if (lmDownloading) {
            addView(downloadBar(activity, lmPercent), LinearLayout.LayoutParams(MATCH, activity.dp(6)).apply { bottomMargin = activity.dp(4) })
        }
        addView(activity.text(tr("کلمه‌ی بعدی را حدس می‌زند و در سوایپ، کلمه‌ی درست را انتخاب می‌کند؛ مثلاً «سلام» به‌جای «سالم».",
            "Guesses the next word and picks the right word in a swipe."), MirzaTokens.Type.caption, MirzaTokens.textSecondary))

        if (enShown) {
            val enState = if (!en && !enDownloading && wantedEn) tr("منتظر وای‌فای؛ برای دانلود الان بزنید", "Waits for Wi-Fi; tap to download now")
                else MirzaModelsStatus.state(en, enDownloading, tr("نصب نشده، $MODEL_EN_MB مگابایت", "Not installed, $MODEL_EN_MB MB"), enPercent)
            addView(navRow(activity, null, tr("مدل زبانی انگلیسی", "English language model"), enState) {
                if (en) {
                    askRemoveEnglish(activity, redraw)
                } else if (!MirzaPacks.modelDownloading(MirzaLmLanguage.ENGLISH)) {
                    MirzaPacks.downloadModelNow(activity, MirzaLmLanguage.ENGLISH); MirzaEnglishOffer.markDone(activity); answer(activity, "download_english"); redraw()
                }
            })
            if (enDownloading) {
                addView(downloadBar(activity, enPercent), LinearLayout.LayoutParams(MATCH, activity.dp(6)).apply { bottomMargin = activity.dp(4) })
            }
            addView(activity.text(if (en) tr("هنگام تایپ انگلیسی، کلمه‌ی بعدی را حدس می‌زند. برای حذف بزنید.", "Guesses the next word while you type in English. Tap to remove.")
                else tr("هنگام تایپ انگلیسی، کلمه‌ی بعدی را حدس می‌زند.", "Guesses the next word while you type in English."),
                MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }

        if (voiceSupported) {
            // Owner, 15 Dec 2026 («رفتار دانلود عجیبه، انگار هنگ می‌کنه»): three downloads at once on a slow phone line
            // looked frozen. For an online person this model is the backup: it waits for Wi-Fi unless tapped, and
            // shows its percent.
            val running = ModelDownloads.state?.takeIf { it.fallback }
            val voiceDownloading = !voice && (running != null || (voiceOnline && !OfflineFallbackDownloads.isWifiOnly(activity)))
            val voicePercent = running?.fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
            val voiceState = when {
                voice -> MirzaModelsStatus.state(true, false, "")
                running != null && voicePercent != null -> persianDigits(tr("دانلود $voicePercent٪", "Downloading $voicePercent%"))
                running != null -> tr("در حال دانلود…", "Downloading…")
                voiceQueued && OfflineFallbackDownloads.isWifiOnly(activity) -> OfflineModels.downloadMb(activity, OfflineModels.current(activity)).let { mb ->
                    persianDigits(tr("منتظر وای‌فای ($mb مگابایت)؛ برای دانلود الان بزنید", "Waits for Wi-Fi ($mb MB); tap to download now"))
                }
                voiceQueued -> tr("در صف دانلود…", "Queued…")
                else -> MirzaModelsStatus.state(false, false, tr("نصب نشده", "Not installed"))
            }
            addView(navRow(activity, null, tr("مدل صوتی (دیکته‌ی بدون اینترنت)", "Voice model (dictation without internet)"), voiceState) {
                if (!voice && running == null && (!voiceQueued || OfflineFallbackDownloads.isWifiOnly(activity))) {
                    OfflineFallbackDownloads.startNow(activity, "models_page"); redraw()
                }
            })
            if (voiceDownloading) {
                addView(downloadBar(activity, voicePercent), LinearLayout.LayoutParams(MATCH, activity.dp(6)).apply { bottomMargin = activity.dp(4) })
            }
        }

        voices.forEachIndexed { i, voice ->
            val here = voicesReady[i]
            val name = MirzaLanguages.ofCode(voice.language)
            val fa = name?.name ?: voice.language
            val en = name?.englishName ?: voice.language
            val shared = here && voice.sharedWithSpoken(activity)
            val spokenName = MirzaLanguages.ofCode(OfflineModels.language(activity))
            val running = if (here) null else voice.running(activity)
            val percent = running?.fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
            val state = MirzaModelsStatus.englishVoice(here, running != null, percent, voice.error(activity),
                voice.wanted(activity), voice.waitsForWifi(activity), if (here) 0 else voice.mb(activity))
            addView(navRow(activity, null, tr("مدل صوتی $fa", "$en voice model"), state) {
                if (here && shared) {
                    // Nothing to remove: the line below says whose file it is.
                } else if (here) {
                    askRemoveVoice(activity, voice, fa, en, redraw)
                } else if (running == null) {
                    // A tap downloads now, on this line; behind another download it waits for its turn.
                    voice.download(activity, wifiOnly = false, surface = "models_page"); answer(activity, if (voice.language == "en") "download_english_voice" else "download_voice_${voice.language}"); redraw()
                }
            })
            if (running != null) {
                addView(downloadBar(activity, percent), LinearLayout.LayoutParams(MATCH, activity.dp(6)).apply { bottomMargin = activity.dp(4) })
            }
            addView(activity.text(if (shared) tr("برای دیکته‌ی $fa بدون اینترنت. با مدل صوتی ${spokenName?.name.orEmpty()} یک فایل است.", "For $en dictation without internet. One file with the ${spokenName?.englishName.orEmpty()} voice model.")
                else if (here) tr("برای دیکته‌ی $fa بدون اینترنت. برای حذف بزنید.", "For $en dictation without internet. Tap to remove.")
                else tr("برای دیکته‌ی $fa بدون اینترنت.", "For $en dictation without internet."),
                MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }

        val row = OwnVoiceRow(activity, redraw).also { ownVoice = it }
        addView(row.view(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** The English model leaves the phone only after a yes; the keys then suggest English words as they did without it. */
    private fun askRemoveEnglish(activity: Activity, redraw: () -> Unit) {
        MirzaDialog.show(
            activity,
            tr("مدل انگلیسی حذف شود؟", "Remove the English model?"),
            tr("پیشنهاد کلمه‌ی انگلیسی مثل قبل می‌شود. هر وقت بخواهید می‌توانید دوباره دانلودش کنید.",
                "English word suggestions go back to how they were. You can download it again whenever you like."),
            listOf(
                DialogButton(tr("انصراف", "Cancel")) {},
                DialogButton(tr("حذف", "Remove"), DialogButton.Style.PRIMARY) { removeEnglish(activity, redraw) },
            ),
        )
    }

    /** Off the main thread: the packs' state is written. Then the row says «نصب نشده» again. */
    internal fun removeEnglish(context: Context, redraw: () -> Unit) {
        val app = context.applicationContext
        check.execute {
            runCatching { MirzaPacks.removeModel(MirzaLmLanguage.ENGLISH) }
            readEnglish()
            Monitoring.event("models_page_answer", mapOf("answer" to "remove_english"))
            main.post {
                android.widget.Toast.makeText(app, MirzaEnglishOffer.REMOVED(), android.widget.Toast.LENGTH_SHORT).show()
                redraw()
            }
        }
    }

    /** A speech model leaves the phone only after a yes; the other languages on the same files are named. */
    private fun askRemoveVoice(activity: Activity, voice: MirzaLanguageVoice, fa: String, en: String, redraw: () -> Unit) {
        val on = OfflineModels.languages(activity)
        val also = OfflineModels.sharing(voice.model(activity)).filter { it in on }.mapNotNull { MirzaLanguages.ofCode(it) }
        val alsoText = if (also.isEmpty()) "" else tr(" این فایل مدل صوتی ${also.joinToString("، ") { it.name }} هم هست و آن هم حذف می‌شود.",
            " The same file is the ${also.joinToString(", ") { it.englishName }} voice model, which goes too.")
        MirzaDialog.show(
            activity,
            tr("مدل صوتی $fa حذف شود؟", "Remove the $en voice model?"),
            tr("دیکته‌ی $fa بدون اینترنت دیگر کار نمی‌کند.$alsoText هر وقت بخواهید می‌توانید دوباره دانلودش کنید.",
                "$en dictation without internet stops working.$alsoText You can download it again whenever you like."),
            listOf(
                DialogButton(tr("انصراف", "Cancel")) {},
                DialogButton(tr("حذف", "Remove"), DialogButton.Style.PRIMARY) { removeVoice(activity, voice, fa, en, redraw) },
            ),
        )
    }

    /** Off the main thread: files are deleted. Then the row says «نصب نشده» again. */
    internal fun removeVoice(context: Context, voice: MirzaLanguageVoice, fa: String, en: String, redraw: () -> Unit) {
        val app = context.applicationContext
        check.execute {
            runCatching { voice.remove(app) }
            Monitoring.event("models_page_answer", mapOf("answer" to if (voice.language == "en") "remove_english_voice" else "remove_voice_${voice.language}"))
            main.post {
                android.widget.Toast.makeText(app, tr("مدل صوتی $fa حذف شد.", "The $en voice model was removed."), android.widget.Toast.LENGTH_SHORT).show()
                redraw()
            }
        }
    }

    private fun downloadBar(activity: Activity, percent: Int?) =
        ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            styleMirza()
            isIndeterminate = percent == null
            if (percent != null) progress = percent.coerceIn(0, 100)
        }

    private fun scheduleRedraw() {
        if (!redrawPending.compareAndSet(false, true)) return
        main.postDelayed(redrawTask, 250)
    }

    @Volatile private var activeRedraw: (() -> Unit)? = null
    private var offlineListener: ((OfflineModelSpec?) -> Unit)? = null
    private var downloadListener: ModelDownloads.Listener? = null
    private val redrawPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val redrawTask = Runnable {
        redrawPending.set(false)
        activeRedraw?.invoke()
    }

    /** The offline speech model, the same download as the backup card's ([OfflineFallbackDownloads]); on Wi-Fi. */
    private fun startVoiceModel(context: Context) {
        if (OfflineSetup.isSupported() && !OfflineSetup.isReady(context) && !OfflineFallbackDownloads.isQueued(context))
            OfflineFallbackDownloads.enqueue(context, wifiOnly = true, surface = "models_page")
    }

    /**
     * Every model of the page is on the phone (owner, 16 Dec 2026: «وقتی همه چی دانلود شده چرا دوباره دکمه دانلود
     * داره؟»). Reads the packs: off the main thread only.
     */
    fun allReady(context: Context): Boolean {
        val lm = runCatching { MirzaPacks.modelReady() }.getOrDefault(false).also { ready = it }
        readEnglish()
        val voice = !OfflineSetup.isSupported() || OfflineSetup.isReady(context)
        return lm && (readyEn || !offeredEn) && voice && OwnVoiceStore.isEnrolled(context) && OwnVoiceStore.isModelReady(context)
    }

    /** [allReady] on the page's thread, answered on the main thread. */
    fun whenRead(context: Context, answer: (Boolean) -> Unit) {
        val app = context.applicationContext
        check.execute {
            val all = runCatching { allReady(app) }.getOrDefault(false)
            main.post { answer(all) }
        }
    }

    private fun refreshReady(context: Context, forceRedraw: Boolean = false, redraw: () -> Unit) {
        check.execute {
            val now = runCatching { MirzaPacks.modelReady() }.getOrDefault(false)
            val english = Triple(readyEn, offeredEn, wantedEn)
            readEnglish()
            val changed = now != ready || english != Triple(readyEn, offeredEn, wantedEn)
            ready = now
            if (changed || forceRedraw) main.post(redraw)
        }
    }

    /** The English model's state from the packs: off the main thread only. */
    private fun readEnglish() {
        readyEn = runCatching { MirzaPacks.modelReady(MirzaLmLanguage.ENGLISH) }.getOrDefault(false)
        offeredEn = readyEn || runCatching { MirzaPacks.modelListed(MirzaLmLanguage.ENGLISH) }.getOrDefault(false)
        wantedEn = !readyEn && runCatching { MirzaPacks.modelWanted(MirzaLmLanguage.ENGLISH) }.getOrDefault(false)
    }

    /**
     * Everyone gets the speech models of Persian and English in the first run, with an account too (owner, 1 Jan 2027).
     * One Telegram file holds both; where they are two (a 32-bit phone) the other one follows.
     */
    override fun begin(activity: Activity) {
        startVoiceModel(activity)
        val spoken = OfflineModels.current(activity)
        for (language in listOf("fa", "en")) MirzaVoices.of(language).let { v ->
            if (v.supported() && v.model(activity).dir != spoken.dir) v.switchedOn(activity, "onboarding")
        }
    }

    override fun download(activity: Activity, done: (() -> Unit)?) {
        if (ready != true) MirzaPacks.downloadModelNow(activity)
        if (offeredEn && !readyEn) { MirzaPacks.downloadModelNow(activity, MirzaLmLanguage.ENGLISH); MirzaEnglishOffer.markDone(activity) }
        startVoiceModel(activity)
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
        activeRedraw = null
        redrawPending.set(false)
        main.removeCallbacks(redrawTask)
        ownVoice?.detach()
        ownVoice = null
        MirzaPacks.onModelChanged = null
        offlineListener?.let { OfflineFallbackDownloads.unlisten(it) }
        offlineListener = null
        downloadListener?.let { ModelDownloads.unlisten(it) }
        downloadListener = null
    }

    private fun persianDigits(s: String) = app.getmirza.qalam.Dates.persianDigits(s)
}

/** The page's words, pure (tests). */
object MirzaModelsStatus {
    fun head(ready: Int, total: Int, downloading: Boolean = false): String = app.getmirza.qalam.Dates.persianDigits(when {
        ready == total -> tr("همه آماده است ($total از $total) ✓", "All ready ($total of $total) ✓")
        downloading -> tr("آماده: $ready از $total. بقیه پشت صحنه دانلود می‌شود؛ لازم نیست صبر کنید.", "Ready: $ready of $total. The rest downloads in the background; no need to wait.")
        else -> tr("آماده: $ready از $total.", "Ready: $ready of $total.")
    })

    fun state(ok: Boolean, downloading: Boolean, missing: String, percent: Int? = null): String = app.getmirza.qalam.Dates.persianDigits(when {
        ok -> "✓ " + tr("نصب و فعال", "Installed and on")
        downloading && percent != null -> tr("دانلود ${percent.coerceIn(0, 100)}٪", "Downloading ${percent.coerceIn(0, 100)}%")
        downloading -> tr("در حال دانلود…", "Downloading…")
        else -> "✗ $missing"
    })

    /**
     * The English speech model's row. A failed download says why; one the person asked for says what it waits for
     * ([wifiOnly]: Wi-Fi, else its turn behind another download); otherwise the megabytes [mb] to download.
     */
    fun englishVoice(ok: Boolean, downloading: Boolean, percent: Int?, error: String?, wanted: Boolean, wifiOnly: Boolean, mb: Int): String = when {
        ok || downloading -> state(ok, downloading, "", percent)
        error != null -> state(false, false, error)
        wanted && wifiOnly -> app.getmirza.qalam.Dates.persianDigits(tr("منتظر وای‌فای ($mb مگابایت)؛ برای دانلود الان بزنید", "Waits for Wi-Fi ($mb MB); tap to download now"))
        wanted -> tr("در صف دانلود…", "Queued…")
        else -> state(false, false, tr("نصب نشده، $mb مگابایت", "Not installed, $mb MB"))
    }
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
        app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.MODEL_OFFER) && !modelReady && !downloading && !blocked && (lastShown == 0L || now - lastShown >= EVERY_MS)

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
        var busy = false
        fun show(buttons: List<DialogButton>) = MirzaDialog.show(
            this,
            tr("مدل‌های میرزا", "Mirza's models"),
            tr("با این‌ها سوایپ و پیشنهاد کلمه دقیق‌تر می‌شود و دیکته فقط صدای شما را می‌نویسد. روی همین گوشی می‌مانند.",
                "With these, swipe and word suggestions get more accurate and dictation writes only your voice. They stay on this phone."),
            buttons,
            content = box.also { (it.parent as? android.view.ViewGroup)?.removeView(it) },
        ).apply { setOnDismissListener { this@MirzaModelsActivity.window.decorView.post { if (!busy && !isFinishing) finish() } } }
        // All on the phone: nothing to download, only «بستن».
        MirzaModelsPage.whenRead(this) { all ->
            if (isFinishing || isDestroyed) return@whenRead
            if (all) show(listOf(DialogButton(tr("بستن", "Close")) {})) else askDownload(::show, ::fill) { busy = it }
        }
    }

    private fun askDownload(show: (List<DialogButton>) -> Any, refresh: () -> Unit, setBusy: (Boolean) -> Unit) {
        show(listOf(
            DialogButton(tr("بعداً", "Later")) { MirzaModelsPage.later(this) },
            DialogButton(tr("دانلود", "Download"), DialogButton.Style.PRIMARY) {
                setBusy(true)
                // The page stays, so the downloads and the recording are seen; «بستن» leaves them running.
                window.decorView.post {
                    show(listOf(DialogButton(tr("بستن", "Close")) { setBusy(false) }))
                    MirzaModelsPage.download(this) { }
                    refresh()
                }
            },
        ))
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

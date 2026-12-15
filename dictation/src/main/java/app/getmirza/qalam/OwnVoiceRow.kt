package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The «صدای من» row of the offline settings (owner, 4–5 Dec): the user records about 12 seconds of their own voice
 * once; after that offline dictation does not write a TV or another person ([OwnVoice]). The first tap downloads the
 * voice model, the next one records; a recorded voice can be recorded again or deleted. [redraw] draws the card again.
 */
class OwnVoiceRow(private val activity: Activity, private val redraw: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    fun view(): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val percent = download
        val state = when {
            percent != null -> Dates.persianDigits(tr("دانلود ${maxOf(percent, 0)}٪", "Downloading ${maxOf(percent, 0)}%"))
            !OwnVoiceStore.isEnrolled(activity) -> "✗ " + tr("ثبت نشده", "Not recorded")
            // The voice is recorded but the model went with the offline files: it works again after the download.
            !OwnVoiceStore.isModelReady(activity) -> "✗ " + tr("نیاز به دانلود", "Needs download")
            else -> "✓ " + tr("ثبت شده", "Recorded")
        }
        addView(navRow(activity, null, TITLE(), state) { tap() })
        addView(activity.text(tr("در دیکته‌ی آفلاین فقط صدای خودتان نوشته می‌شود، نه صدای تلویزیون یا آدم‌های دیگر.", "In offline dictation only your own voice is written, not a TV or other people."), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        // The page that started the download may be gone; the one showing now follows it.
        onDownload = follow
    }

    private val follow = { if (!activity.isDestroyed) redraw() }

    /** The page is closing; a download in progress goes on. */
    fun detach() {
        if (onDownload === follow) onDownload = null
        afterAllow = null
        afterRefuse = null
        ended = null
    }

    private fun end() { val e = ended; ended = null; e?.invoke() }

    /**
     * The first run's «دانلود و ادامه» (owner, 15 Dec 2026: «تو فرآیند آنبوردینگ صدای من را نگرفت»): the voice model
     * downloads with no question, then the recording opens at once with its text to read. [done] runs once, when the
     * voice is recorded, the recording is closed, or the download or the microphone fails. A voice already recorded: [done] at once.
     */
    fun begin(done: () -> Unit) {
        if (OwnVoiceStore.isEnrolled(activity) && OwnVoiceStore.isModelReady(activity)) return done()
        ended = done
        when {
            download != null -> Unit // the running download ends in [startDownload], which records then
            !OwnVoiceStore.isModelReady(activity) -> startDownload()
            else -> record()
        }
    }

    private fun tap() {
        when {
            download != null -> Snack.show(activity, tr("در حال دانلود است؛ کمی صبر کنید.", "It is downloading; wait a little."))
            !OwnVoiceStore.isModelReady(activity) -> MirzaDialog.show(
                activity, TITLE(),
                Dates.persianDigits(tr("میرزا صدای شما را یک بار یاد می‌گیرد و بعد از آن، در دیکته‌ی آفلاین حرف تلویزیون یا آدم‌های دیگر را نمی‌نویسد. برای این کار یک فایل حدود ${OwnVoiceStore.downloadMb(activity)} مگابایتی دانلود می‌شود.", "Mirza learns your voice once; after that, offline dictation doesn't write a TV or other people. This needs one download of about ${OwnVoiceStore.downloadMb(activity)} MB.")),
                listOf(DialogButton(tr("لغو", "Cancel")), DialogButton(tr("دانلود", "Download"), DialogButton.Style.PRIMARY) { startDownload() }),
            )
            OwnVoiceStore.isEnrolled(activity) -> MirzaSheet.show(activity, TITLE(), listOf(
                SheetItem(Icon.MIC, tr("ضبط دوباره", "Record again")) { record() },
                SheetItem(Icon.TRASH, tr("حذف صدای من", "Delete my voice"), danger = true) {
                    OwnVoiceStore.forget(activity)
                    Monitoring.event("own_voice_deleted")
                    redraw()
                },
            ))
            else -> record()
        }
    }

    private fun startDownload() {
        if (download != null) return
        download = -1
        val app = activity.applicationContext
        Monitoring.event("own_voice_download_start")
        redraw()
        Thread({
            val error = try {
                OwnVoiceStore.download(app) { p ->
                    val percent = if (p < 0) -1 else (p * 100).toInt()
                    if (percent != download) { download = percent; main.post { onDownload?.invoke() } }
                }
                null
            } catch (e: Exception) {
                Report.problem("own_voice_download_failed", e.message ?: e::class.java.simpleName, e)
                UserErrors.text(e, tr("دانلود نشد", "Download failed"))
            }
            if (error == null) Monitoring.event("own_voice_download_done")
            download = null
            main.post {
                onDownload?.invoke()
                if (activity.isDestroyed) return@post
                if (ended != null) { if (error == null) record() else { Snack.show(activity, error, long = true); end() }; return@post }
                Snack.show(activity, error ?: if (OwnVoiceStore.isEnrolled(activity)) tr("دانلود شد.", "Downloaded.") else tr("دانلود شد. برای ضبط صدا، روی «صدای من» بزنید.", "Downloaded. Tap «My voice» to record."), long = true)
            }
        }, "mirza-own-voice-download").start()
    }

    /** Listens until [OwnVoice.ENROLL_SAMPLES] of speech (pauses are not counted) is heard, then keeps its voice print only. */
    private fun record() {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // As everywhere else in the app: refused before and Android will not ask again, so its settings page opens;
            // otherwise Android asks, and the page that carries the card passes the answer to [onMicAnswer].
            val rationale = activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            if (MicPermission.straightToSettings(MicPermission.refusedBefore(activity), rationale)) { MicPermission.openAppSettings(activity); end() }
            else {
                rationaleBefore = rationale
                afterAllow = { record() }
                afterRefuse = { end() }
                activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
            return
        }
        val ring = ProgressRing(activity).apply { percent = 0 }
        val cutter = SegmentCutter()
        val speech = ArrayList<ShortArray>()
        var heard = 0
        var full = false
        val over = AtomicBoolean()
        var dialog: Dialog? = null
        var recorder: MicRecorder? = null
        // Nobody spoke, or the room is too loud to tell speech from the rest.
        var giveUp = Runnable {}
        // While the print is made, [begin]'s page waits for the result.
        var learning = false

        /** Ends the listening once; [message] is what the user is told. */
        fun close(message: String?) {
            if (over.getAndSet(true)) return
            main.removeCallbacks(giveUp)
            // Off the main thread: stopping waits for the microphone's last piece.
            Thread({ recorder?.stop() }, "mirza-own-voice-stop").start()
            dialog?.dismiss()
            if (message != null && !activity.isDestroyed) Snack.show(activity, message, long = true)
            if (!learning) end()
        }

        /** Enough speech is in [speech], and the microphone's thread no longer touches it. */
        fun learn() {
            learning = true
            close(null)
            val embedder = OwnVoiceStore.embedder(activity)
            val app = activity.applicationContext
            Thread({
                val all = ShortArray(speech.sumOf { it.size }).also { out -> var at = 0; speech.forEach { it.copyInto(out, at); at += it.size } }
                val result = OwnVoice.enrollAndSave(embedder, all) { OwnVoiceStore.save(app, it) }
                // A model that does not work here is dropped, so the row asks for its download again instead of
                // for one more recording that cannot succeed (re-review, 5 Dec).
                if (result == OwnVoice.Enrolled.MODEL_FAILED) OwnVoiceStore.deleteModel(app)
                Monitoring.event("own_voice_enrolled", mapOf("ok" to (result == OwnVoice.Enrolled.OK), "result" to result.name.lowercase()))
                main.post {
                    if (activity.isDestroyed) return@post
                    Snack.show(activity, when (result) {
                        OwnVoice.Enrolled.OK -> tr("صدای شما ثبت شد.", "Your voice is recorded.")
                        OwnVoice.Enrolled.NOT_ONE_VOICE -> tr("صدا ثبت نشد. در جای آرام، بدون صدای تلویزیون یا آدم‌های دیگر، دوباره ضبط کنید.", "The voice wasn't recorded. Record again somewhere quiet, with no TV or other people.")
                        OwnVoice.Enrolled.MODEL_FAILED -> tr("فایل تشخیص صدا روی این گوشی کار نکرد؛ دوباره دانلود کنید.", "The voice file didn't work on this phone; download it again.")
                        OwnVoice.Enrolled.NOT_SAVED -> tr("صدا ذخیره نشد. فضای خالی گوشی را بررسی کنید و دوباره امتحان کنید.", "The voice wasn't saved. Check the phone's free space and try again.")
                    }, long = true)
                    redraw()
                    end()
                }
            }, "mirza-own-voice-enroll").start()
        }

        recorder = MicRecorder(onError = { main.post { close(MIC_BUSY()) } }) { buffer, length ->
            // On the microphone's thread, as in a dictation. The audio stays in memory only, until [learn] is done.
            if (full || over.get()) return@MicRecorder
            // Only speech counts: the cutter leaves the pauses out.
            cutter.feed(buffer, length).forEach { speech += it; heard += it.size }
            val total = heard + cutter.currentMs() * (MicRecorder.SAMPLE_RATE / 1000)
            if (total >= OwnVoice.ENROLL_SAMPLES) {
                cutter.flush()?.let { speech += it; heard += it.size }
                full = heard >= OwnVoice.ENROLL_SAMPLES
            }
            val done = full
            main.post {
                if (over.get()) return@post
                ring.percent = (total * 100L / OwnVoice.ENROLL_SAMPLES).toInt()
                if (done) learn()
            }
        }
        dialog = MirzaDialog.show(
            activity, TITLE(),
            tr("این متن را با صدای معمولی بخوانید تا حلقه پر شود:\n\n«$READ_FA»\n\nخودِ صدا نگه داشته یا فرستاده نمی‌شود؛ فقط نشانه‌ی صدای شما روی همین گوشی می‌ماند.",
                "Read this in your normal voice until the ring fills:\n\n“$READ_EN”\n\nThe audio isn't kept or sent; only a print of your voice stays on this phone."),
            listOf(DialogButton(tr("لغو", "Cancel"))),
            content = LinearLayout(activity).apply { gravity = Gravity.CENTER; addView(ring, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48))) },
        ).apply { setOnDismissListener { close(null) } }
        if (!recorder.start()) { close(MIC_BUSY()); return }
        giveUp = Runnable { close(tr("صدای کافی شنیده نشد. در جای آرام‌تر دوباره امتحان کنید.", "Not enough speech was heard. Try again somewhere quieter.")) }
        main.postDelayed(giveUp, GIVE_UP_MS)
    }

    companion object {
        val TITLE = { tr("صدای من", "My voice") }

        /**
         * The text to read while recording (owner, 15 Dec 2026: «یه متن بدیم که بخونه»): about 15 seconds read aloud,
         * a little more than the [OwnVoice.ENROLL_SAMPLES] of speech the print needs.
         */
        const val READ_FA = "سلام، من با میرزا می‌نویسم. امروز هوا خوب است و می‌خواهم چند خط درباره‌ی کارهای این هفته بگویم. " +
            "فردا ساعت ده جلسه داریم و بعد از آن به خرید می‌روم. اگر کاری داشتید، به من پیام بدهید."
        const val READ_EN = "Hello, I write with Mirza. The weather is nice today and I want to say a few lines about this week. " +
            "We have a meeting at ten tomorrow and then I go shopping. If you need anything, send me a message."
        private val MIC_BUSY = { tr("میکروفون در دسترس نیست؛ دوباره امتحان کنید.", "The microphone isn't available; try again.") }

        /** The row's own microphone question; it differs from every page's own codes. */
        const val REQ_MIC = 4712
        private var rationaleBefore = false
        /** The recording that waits for Android's answer; main thread only. */
        private var afterAllow: (() -> Unit)? = null
        /** [begin]'s page goes on when the microphone is refused; main thread only. */
        private var afterRefuse: (() -> Unit)? = null
        /** What [begin] runs once the voice is taken, skipped or failed; one for the app, as the page redraws its rows; main thread only. */
        private var ended: (() -> Unit)? = null

        /**
         * Every page that carries the offline card calls this from `onRequestPermissionsResult` (review, 5 Dec: the
         * answer went nowhere). A refusal is recorded and a blocked question opens the app's page in Android's
         * settings ([MicPermission.afterResult]); once allowed, the recording starts.
         */
        fun onMicAnswer(activity: Activity, requestCode: Int) {
            if (requestCode != REQ_MIC) return
            val record = afterAllow
            val refused = afterRefuse
            afterAllow = null
            afterRefuse = null
            MicPermission.afterResult(activity, rationaleBefore)
            rationaleBefore = false
            if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record?.invoke() else refused?.invoke()
        }
        private const val GIVE_UP_MS = 45_000L

        /** The voice model's download, for the whole app as [ModelDownloads] is: percent, -1 while unknown, null when none runs. */
        @Volatile private var download: Int? = null
        /** The row on the screen now; main thread only. */
        private var onDownload: (() -> Unit)? = null
    }
}

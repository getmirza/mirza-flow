package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.work.ExistingWorkPolicy
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The text of a saved recording, without a tap (plan step 2): upload → server transcription → a Markdown file in
 * `Documents/میرزا قلم`, and a title from the content when the file has no real title yet (§4.3).
 *
 * Android's job scheduler ([TextWorker]) runs the work, so it continues after the app is closed or the phone
 * restarts, and waits for the internet when there is none. Each step is saved as soon as it is done
 * ([TextJob]), so a new attempt continues from the last step. The audio is never touched.
 *
 * When the server cannot be asked (no internet, or signed out) and the speech model is on the phone, the phone writes
 * the text itself ([PhoneText.usesPhone] decides, [writeOnPhone] does it), piece by piece. Such a text is marked
 * ([TextJob.onPhone]) and «دوباره با مدل آنلاین» ([redoOnline]) lets the server write it again later.
 */
class LibraryTranscriber private constructor(context: Context) {
    private val app = context.applicationContext
    private val library = RecordingLibrary(app)
    private val jobs = TextJobStore(File(app.filesDir, "library-text"))
    private val titles = TitleSources(app)
    /** Recordings whose work is running right now, in this app. */
    private val running = ConcurrentHashMap.newKeySet<Long>()
    /** How much of each upload has gone, in percent. */
    private val uploaded = ConcurrentHashMap<Long, Int>()
    /** How far each text being written on the phone has come, in percent. */
    private val phonePercent = ConcurrentHashMap<Long, Int>()
    /** One recording at a time is written on the phone: the model is large and the phone has other work. */
    private val phoneLock = java.util.concurrent.locks.ReentrantLock()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    /** Recordings whose text is being looked for in the account now: nothing starts a paid one meanwhile. */
    private val lookedFor = ConcurrentHashMap.newKeySet<Long>()
    /** The last look could not reach the account: whether the text is there is still not known. */
    private val lookFailed = ConcurrentHashMap.newKeySet<Long>()

    enum class Outcome {
        /** The text is ready. */
        DONE,
        /** Not now (no internet, server busy, still transcribing): try again later from where it stopped. */
        LATER,
        /** Stopped for a reason a new try cannot fix by itself (signed out, no credit, no speech). */
        STOPPED,
    }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun job(item: LibraryItem): TextJob = jobs.load(item.id)

    /** The attempt id of a new recording, for its live text; its file transcription sends the same one. */
    fun attemptFor(item: LibraryItem): String = jobs.attempt(item.id)

    fun addLiveLink(item: LibraryItem, linkId: String, startMs: Long) = jobs.addLink(item.id, linkId, startMs)

    /** The recording's file was edited: where the live links began is no longer true. */
    fun forgetLiveLinks(id: Long) = jobs.forgetLinks(id)

    /** A recording that was too short to keep is gone: its job (only an attempt id) goes too. */
    fun discardEmpty(item: LibraryItem) {
        if (library.get(item.id) == null && !jobs.load(item.id).done) jobs.delete(item.id)
    }

    /** Waiting for its turn or the internet, or running now. */
    fun isRunning(item: LibraryItem) = item.id in running || jobs.load(item.id).queued

    /** Running right now (not only waiting). */
    fun isWorking(item: LibraryItem) = item.id in running

    /** Upload percent while the recording is being sent; null otherwise. */
    fun uploadPercent(item: LibraryItem): Int? = uploaded[item.id]

    /** Percent while the phone is writing the text itself; null otherwise. */
    fun phonePercent(id: Long): Int? = phonePercent[id]

    /** The speech model is on the phone: without internet or an account, texts are written here. */
    fun phoneReady(): Boolean = OfflineSetup.isReady(app)

    /** The phone writes this text itself when it runs now. Asked at every start and every run: internet comes and goes. */
    private fun usesPhone(job: TextJob): Boolean =
        PhoneText.usesPhone(job, phoneReady(), MirzaApi(Prefs(app)).auth.isSignedIn, OfflineEngine.isOnline(app))

    /** The same, for the page's words while the text waits its turn. */
    fun waitsForPhone(item: LibraryItem): Boolean = usesPhone(jobs.load(item.id))

    fun forget(item: LibraryItem) {
        jobs.delete(item.id)
        titles.forget(item.id)
        LibraryDb.get(app).forget(item.id)
        LibrarySyncing.kick(app)
    }

    /**
     * A new recording or a shared file: its text comes by itself when the user is signed in, and without an account
     * when the phone can write it (free; the audio and the text stay on the phone).
     */
    fun auto(item: LibraryItem) {
        if (!MirzaApi(Prefs(app)).auth.isSignedIn && !phoneReady()) return
        start(item)
    }

    /**
     * Just signed in: recordings made since automatic text began (this version), still without text, get it.
     * Older recordings keep their «گرفتن متن» button: their text costs credit the user never asked to spend.
     * Texts that stopped only because the user was signed out continue too, whatever their age.
     */
    fun catchUp() {
        val since = Prefs(app).autoTextSinceSec
        library.list().forEach { item ->
            val job = jobs.load(item.id)
            if (job.done || job.queued) return@forEach
            val newAndWaiting = item.createdSec >= since && job.error == null
            if (newAndWaiting || FileStates.isSignInError(job.error)) start(item)
        }
    }

    /** Work an older version left half done (it had no job scheduler) continues. */
    fun resumeUnfinished() {
        askTitleAgain()
        jobs.unfinished().forEach { id ->
            val job = jobs.load(id)
            when {
                job.redo -> TextWorker.enqueue(app, id)
                // The text is there; its title and summary were cut off by a closed app or a lost connection.
                job.done && job.extrasPending -> TextWorker.enqueue(app, id)
                job.error == null && (job.queued || job.mediaUrl != null) -> library.get(id)?.let { start(it) }
            }
        }
    }

    /** Starts (or retries) the text for [item]; nothing happens when it is already waiting, running or done. */
    /**
     * Recordings left with the name «null» get their title now: the text is there, only the name is wrong. Once
     * per recording, so a rename that cannot land (or a title that does not come) is not asked and paid for at
     * every start.
     */
    private fun askTitleAgain() {
        if (!MirzaApi(Prefs(app)).auth.isSignedIn) return
        val prefs = app.getSharedPreferences("title_asked_again", Context.MODE_PRIVATE)
        library.list().filter { FileNames.isNoTitle(it.name) && !prefs.contains(it.id.toString()) }.forEach { item ->
            val job = jobs.load(item.id)
            // A text the phone wrote gets its title with the online text, when the user asks for that.
            if (!job.done || job.onPhone) return@forEach
            prefs.edit().putBoolean(item.id.toString(), true).apply()
            jobs.save(item.id, job.copy(extrasPending = true))
        }
    }

    fun start(item: LibraryItem) {
        if (item.id in lookedFor) return
        val job = jobs.load(item.id)
        if (job.done) return
        // A new try after an error may ask the phone again; a text that is only waiting keeps what it learned.
        val fresh = if (job.error != null) job.copy(phoneGaveUp = false) else job
        val plan = PhoneText.queue(fresh, usesPhone(fresh), item.id in running, MirzaApi(Prefs(app)).auth.isSignedIn)
        jobs.save(item.id, fresh.copy(queued = true, error = null, forPhone = plan.forPhone))
        TextWorker.enqueue(app, item.id, plan.forPhone, if (plan.replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, plan.delaySec)
        Monitoring.event("text_queued", mapOf("mb" to item.sizeBytes / 1_000_000, "mime" to item.mime, "on_phone" to plan.forPhone))
        LibrarySyncing.kick(app)
        notifyChanged()
    }

    /** The user chose the free model for this recording and it is on its way: [recheckWaiting] writes the text when it is here. */
    fun awaitModel(item: LibraryItem) {
        val job = jobs.load(item.id)
        if (job.done) return
        if (phoneReady()) return start(item)
        jobs.save(item.id, job.copy(queued = false, error = SIGN_IN_ERROR))
        notifyChanged()
    }

    /**
     * The speech model just arrived, or the app is on screen again: a waiting text whose job is of the wrong kind
     * now (internet lost with the model on the phone, or internet back while the phone's job waits for the battery)
     * is queued the right way, and texts that stopped for want of an account are written on the phone when it can.
     */
    fun recheckWaiting() {
        library.list().forEach { item ->
            val job = jobs.load(item.id)
            if (item.id in running || job.done) return@forEach
            val phone = usesPhone(job)
            if ((job.queued && phone != job.forPhone) || (phone && FileStates.isSignInError(job.error))) start(item)
        }
    }

    /**
     * «دوباره با مدل آنلاین» on a text the phone wrote: the server writes it again (the usual steps, the usual cost).
     * The phone's text stays readable until the server's takes its place; if that does not work, it simply stays.
     */
    fun redoOnline(item: LibraryItem) {
        val job = jobs.load(item.id)
        if (!job.done || !job.onPhone || job.redo) return
        jobs.save(item.id, job.copy(redo = true, queued = true, error = null, forPhone = false))
        TextWorker.enqueue(app, item.id, policy = ExistingWorkPolicy.REPLACE)
        Monitoring.event("text_redo_online", mapOf("mb" to item.sizeBytes / 1_000_000))
        notifyChanged()
    }

    /** Puts the recording's previous name back after an automatic title. From then on the app leaves the name alone. */
    fun undoTitle(item: LibraryItem) {
        val job = jobs.load(item.id)
        val from = job.renamedFrom ?: return
        runCatching { library.rename(item, from) }
        titles.markUser(item.id)
        jobs.save(item.id, job.copy(renamedFrom = null))
        notifyChanged()
    }

    /** The user closed the «عنوان از متن گذاشته شد» row: the title stays, and the row does not come back. */
    fun keepTitle(item: LibraryItem) {
        val job = jobs.load(item.id)
        if (job.renamedFrom != null) jobs.save(item.id, job.copy(renamedFrom = null))
    }

    /** The user typed a new name: the app never changes it again. */
    fun userRenamed(item: LibraryItem) {
        titles.markUser(item.id)
        LibrarySyncing.kick(app)
        val job = jobs.load(item.id)
        if (job.renamedFrom != null) jobs.save(item.id, job.copy(renamedFrom = null))
    }

    /**
     * One attempt at the text of recording [id]; called by [TextWorker]. [onPercent] gets the progress of the upload
     * (or of the writing on the phone). [isStopped] turns true when Android takes the job's turn away.
     */
    fun work(id: Long, isStopped: () -> Boolean = { false }, onPercent: (Int) -> Unit): Outcome {
        val item = library.get(id)?.let(library::withSizeOnDisk) ?: run {
            // The recording was deleted meanwhile: nothing to do.
            jobs.delete(id)
            return Outcome.STOPPED
        }
        // A job that took this one's place while it was starting: the first goes on (or leaves, once it sees it
        // was stopped), and this one comes back after it. Two at once would send and ask for the text twice.
        if (!running.add(id)) return Outcome.LATER
        notifyChanged()
        return try {
            run(item, isStopped, onPercent)
        } catch (e: Exception) {
            Report.problem("library_text_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to id.toString()))
            // A text that is already there stays good; only its title and summary are given up.
            if (jobs.load(id).let { it.done && !it.redo }) extrasDone(id, mapOf("skipped" to "crash"))
            else fail(item, tr("رونویسی ناموفق بود. صدا روی گوشی سالم است؛ دوباره امتحان کنید.", "Transcription failed. The audio is safe on the phone; try again."), reason = "crash")
            Outcome.STOPPED
        } finally {
            running.remove(id)
            uploaded.remove(id)
            phonePercent.remove(id)
            notifyChanged()
        }
    }

    /** The scheduler tried many times without success: show the error and a «دوباره امتحان کنید» button. */
    fun giveUp(id: Long) {
        if (jobs.load(id).let { it.done && !it.redo }) {
            extrasDone(id, mapOf("skipped" to "gave_up"))
            return
        }
        library.get(id)?.let { fail(it, tr("ارسال نشد؛ اتصال را بررسی کنید و دوباره بزنید. صدا روی گوشی سالم است.", "Not sent; check the connection and tap again. The audio is safe on the phone."), reason = "gave_up") }
        notifyChanged()
    }

    private fun run(item: LibraryItem, isStopped: () -> Boolean, onPercent: (Int) -> Unit): Outcome {
        val api = MirzaApi(Prefs(app))
        var job = jobs.load(item.id)
        if (job.done && !job.redo) return if (job.extrasPending) extras(item, job, api, isStopped) else Outcome.DONE
        if (usesPhone(job)) return if (job.forPhone) writeOnPhone(item, isStopped, onPercent) else toPhone(item, job, "start")
        if (!api.auth.isSignedIn) return stop(item, SIGN_IN_ERROR, reason = "signed_out")
        // The scheduler gives one attempt about ten minutes; leave before that and continue in the next one.
        val deadline = System.currentTimeMillis() + MAX_RUN_MS
        // The step this try is at, for the report when it does not get through.
        var stage = "start"
        while (true) {
            // Replaced or stopped by Android: nothing more is sent or asked for in this job's name.
            if (isStopped()) return Outcome.LATER
            try {
                when {
                    job.mediaUrl == null -> {
                        stage = "upload"
                        val started = System.currentTimeMillis()
                        val url = api.uploadMediaStream(
                            { app.contentResolver.openInputStream(item.uri) ?: throw IOException("could not read the recording") },
                            item.sizeBytes, item.mime, item.name,
                        ) { sent -> reportUpload(item, sent, onPercent) }
                        uploaded.remove(item.id)
                        job = job.copy(mediaUrl = url).also { jobs.save(item.id, it) }
                        Monitoring.event("text_uploaded", mapOf("mb" to item.sizeBytes / 1_000_000, "mime" to item.mime, "ms" to (System.currentTimeMillis() - started)))
                    }
                    job.taskUid == null -> {
                        stage = "create"
                        val seconds = library.durationMs(item) / 1000.0
                        val key = "media:${item.id}"
                        // The library's fixed id for this recording goes with the task, so the server joins the text to the same entry.
                        val ref = LibraryDb.get(app).refForTask(key, "recording", FileMeta.baseName(item.name), FileMeta.madeSec(item.name, item.createdSec) * 1000)
                        // The recording's attempt id (if its live text ran): the live text and this task are charged once.
                        val uid = api.createTranscribe(job.mediaUrl!!, seconds.takeIf { it > 0 }, ref, LibrarySyncing.isProcessOnly(app, key), attemptId = job.attemptId,
                            compose = job.attemptId?.let { MediaNames.compose(library.durationMs(item), jobs.links(item.id)) })
                        job = job.copy(taskUid = uid).also { jobs.save(item.id, it) }
                        Monitoring.event("text_task_created", mapOf("minutes" to (seconds / 60).toInt()))
                        notifyChanged()
                    }
                    else -> {
                        stage = "wait"
                        val status = api.transcribeStatus(job.taskUid!!)
                        when (status.state) {
                            TranscribeStatus.State.DONE -> return finish(item, job, cleanTranscript(status.text.orEmpty()), api, isStopped = isStopped)
                            // The uploaded file stays; a retry creates a fresh task from it.
                            TranscribeStatus.State.FAILED -> return jobs.forgetLinks(item.id).let { stop(item, UserErrors.serverText(status.error) ?: tr("متن ساخته نشد؛ دوباره امتحان کنید.", "The text wasn't made; try again."), job.copy(taskUid = null), "server_failed") }
                            TranscribeStatus.State.RUNNING -> {
                                if (System.currentTimeMillis() > deadline) return Outcome.LATER
                                Thread.sleep(POLL_MS)
                            }
                        }
                    }
                }
            } catch (e: ApiException) {
                when (e.code) {
                    401, 403 -> return stop(item, SIGN_IN_ERROR, job, "unauthorized_${e.code}")
                    402 -> return stop(item, tr("اعتبار کافی نیست.", "Not enough credit."), job, "no_credit")
                    // The server forgot the task: make a new one from the same upload.
                    404 -> if (job.taskUid != null) job = job.copy(taskUid = null).also { jobs.save(item.id, it) } else return later(item, stage, e)
                    else -> return later(item, stage, e)
                }
            } catch (e: IOException) {
                // The internet went away and the phone can write this text itself.
                if (usesPhone(job)) return toPhone(item, job, stage)
                return later(item, stage, e)
            }
        }
    }

    /**
     * This job waits for the internet, and the phone is to write the text (the internet went away, or the user
     * signed out): the phone's kind of job takes over, which needs no internet but a battery that is not low. With
     * an account it starts after a short wait and asks again then, so a moment without internet changes nothing.
     */
    private fun toPhone(item: LibraryItem, job: TextJob, stage: String): Outcome {
        Monitoring.event("text_to_phone", mapOf("stage" to stage))
        jobs.save(item.id, job.copy(forPhone = true))
        val delay = if (MirzaApi(Prefs(app)).auth.isSignedIn) PhoneText.BLIP_DELAY_SEC else 0
        TextWorker.enqueue(app, item.id, onPhone = true, policy = ExistingWorkPolicy.APPEND_OR_REPLACE, delaySec = delay)
        return Outcome.STOPPED
    }

    /**
     * Writes the text with the speech model on the phone ([PhoneText.write]): about 25 seconds of audio at a time,
     * each piece saved as it is done, so a long recording goes on from where it was after Android stops the job.
     * Android gives one job about ten minutes; before that this run ends and the rest is queued. The audio and the
     * text are not sent anywhere. The text is saved like the server's, marked as written on the phone, without a
     * server title or summary (they need the account, and cost credit). The file may get a name from the text's first
     * words, as with any text; with an account and library sync on, that name (like every file's name, date and
     * state) is kept in the account, and the state it is given there is «no text» ([FileStates.recordingForAccount]).
     *
     * With an account, a text the phone cannot write (the model fails or is gone, no words are heard) is not an
     * error: it waits for the internet like any other ([phoneGaveUp]). Without one, the error says what happened.
     */
    private fun writeOnPhone(item: LibraryItem, isStopped: () -> Boolean, onPercent: (Int) -> Unit): Outcome {
        val id = item.id
        // Another recording is being written: this one takes its turn a little later, without holding a worker until then.
        if (!phoneLock.tryLock()) {
            TextWorker.enqueue(app, id, onPhone = true, policy = ExistingWorkPolicy.APPEND_OR_REPLACE, delaySec = PHONE_TURN_SEC)
            return Outcome.STOPPED
        }
        try {
            val job = jobs.load(id)
            // The text arrived while this one waited for its turn.
            if (job.done) return Outcome.DONE
            val started = System.currentTimeMillis()
            val totalMs = library.durationMs(item)
            val progress = PhoneText.Progress(jobs.phoneFile(id), item.sizeBytes)
            var deleted = false
            val result = try {
                val engine = OfflineEngine.get(app)
                PhoneText.write(
                    RecordingPcm(app, item.uri), progress,
                    decode = { PersianItn.convert(engine.decode(it).trim()) },
                    shouldPause = { isStopped() || System.currentTimeMillis() - started > MAX_RUN_MS || (library.get(id) == null).also { deleted = it } },
                ) { ms ->
                    if (totalMs > 0) {
                        val percent = (ms * 100 / totalMs).toInt().coerceIn(0, 100)
                        if (phonePercent.put(id, percent) != percent) { onPercent(percent); notifyChanged() }
                    }
                }
            } catch (e: Throwable) {
                // Out of memory and a missing native library are errors, not exceptions: both must end in words.
                // A model deleted while it was writing is the user's doing, not a problem to report.
                val gone = !phoneReady()
                if (!gone) Report.problem("text_on_phone_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to id.toString(), "mime" to item.mime))
                return phoneGaveUp(item, tr("روی گوشی نوشته نشد. صدا سالم است؛ دوباره امتحان کنید.", "The phone couldn't write it. The audio is safe; try again."), if (gone) "model_gone" else "phone_failed")
            }
            return when (result) {
                is PhoneText.Result.Paused -> when {
                    deleted -> { jobs.delete(id); Outcome.STOPPED }
                    // Android took the turn away (battery, time): it starts the job again itself.
                    isStopped() -> Outcome.LATER
                    else -> { TextWorker.enqueue(app, id, onPhone = true, policy = ExistingWorkPolicy.APPEND_OR_REPLACE); Outcome.STOPPED }
                }
                is PhoneText.Result.Done -> {
                    Monitoring.event("text_written_on_phone", mapOf("seconds" to totalMs / 1000, "ms" to (System.currentTimeMillis() - started), "chars" to result.text.length))
                    if (result.text.isBlank()) {
                        progress.clear()
                        phoneGaveUp(item, tr("در این صدا گفتاری پیدا نشد.", "No speech was found in this audio."), "no_speech")
                    } else {
                        // The pieces are kept until the text file is saved: if saving fails (a full phone), the
                        // error says so ([work]) and the next try saves them without writing the recording again.
                        finish(item, job, result.text, MirzaApi(Prefs(app)), onPhone = true).also { progress.clear() }
                    }
                }
            }
        } finally {
            phonePercent.remove(id)
            phoneLock.unlock()
        }
    }

    /**
     * The phone could not write this text. Without an account that is the end of it, and [message] says so. With
     * one, the server is the way: the text stays queued, in a job that waits for the internet, and the phone is not
     * asked for it again.
     */
    private fun phoneGaveUp(item: LibraryItem, message: String, reason: String): Outcome {
        if (!MirzaApi(Prefs(app)).auth.isSignedIn) return stop(item, message, reason = reason)
        jobs.save(item.id, jobs.load(item.id).copy(queued = true, error = null, phoneGaveUp = true, forPhone = false))
        Monitoring.event("text_phone_gave_up", mapOf("reason" to reason))
        TextWorker.enqueue(app, item.id, policy = ExistingWorkPolicy.APPEND_OR_REPLACE)
        notifyChanged()
        return Outcome.STOPPED
    }

    /** The row of a text the phone wrote showed why the online text did not come; once seen, it goes back to its plain words. */
    fun seenRedoError(item: LibraryItem) {
        val job = jobs.load(item.id)
        if (!job.done || !job.onPhone || job.redo || job.error == null) return
        jobs.save(item.id, job.copy(error = null))
    }

    /**
     * This try did not get through (no internet, a reset connection, a busy server); the scheduler tries again with a
     * growing wait. Each such try is counted with its step and reason, so a file that waits for hours can be
     * explained (1 Nov: a shared file waited nine hours with no trace). [TextWorker] reports it as a problem once
     * it has failed several times in a row.
     */
    private fun later(item: LibraryItem, stage: String, e: Exception): Outcome {
        val reason = (e.message ?: e::class.java.simpleName).take(120)
        lastFailure[item.id] = "$stage: $reason"
        AppLog.w("text", "item ${item.id} $stage failed, later: $reason")
        Monitoring.event("text_later", mapOf("stage" to stage, "reason" to reason, "code" to ((e as? ApiException)?.code ?: 0), "mb" to item.sizeBytes / 1_000_000))
        return Outcome.LATER
    }

    /** Why the last try for a file did not get through, for the report after several tries. */
    fun lastFailure(id: Long): String? = lastFailure[id]
    private val lastFailure = java.util.concurrent.ConcurrentHashMap<Long, String>()

    private fun reportUpload(item: LibraryItem, sent: Long, onPercent: (Int) -> Unit) {
        if (item.sizeBytes <= 0) return
        val percent = (sent * 100 / item.sizeBytes).toInt().coerceIn(0, 100)
        if (uploaded.put(item.id, percent) == percent) return
        onPercent(percent)
        notifyChanged()
    }

    private fun stop(item: LibraryItem, message: String, keep: TextJob? = null, reason: String): Outcome {
        fail(item, message, keep, reason)
        return Outcome.STOPPED
    }

    /**
     * The text stopped and waits for the user (sign in, credit, «دوباره امتحان کنید»). [reason] is a fixed code for
     * support and agents; [message] is what the user reads.
     */
    private fun fail(item: LibraryItem, message: String, keep: TextJob? = null, reason: String) {
        // A text asked for again that did not come: the text that is there stays, with the reason beside it.
        val job = (keep ?: jobs.load(item.id)).copy(error = message, queued = false, redo = false)
        jobs.save(item.id, job)
        Monitoring.event("text_stopped", mapOf("reason" to reason, "uploaded" to (job.mediaUrl != null), "mb" to item.sizeBytes / 1_000_000))
        LibrarySyncing.kick(app)
    }

    private fun finish(item: LibraryItem, job: TextJob, transcript: String, api: MirzaApi, onPhone: Boolean = false, isStopped: () -> Boolean = { false }): Outcome {
        if (transcript.isBlank()) jobs.forgetLinks(item.id)
        if (transcript.isBlank()) return stop(item, tr("در این صدا گفتاری پیدا نشد.", "No speech was found in this audio."), job.copy(taskUid = null), "no_speech")
        if (!onPhone) OfflineBackup.noteOnlineResult(app)
        if (job.redo) replaceText(item, job, transcript)?.let { return extras(item, it, api, isStopped) }
        val baseName = FileMeta.baseName(item.name)
        // A title from the content, only when nobody chose a real one (§4.3). This one is made on the phone at
        // once; the server's title (a second later, in [extras]) replaces it while it is still the app's title.
        val suggested = TranscriptDoc.suggestTitle(transcript)?.takeIf { titles.mayRetitle(item.id, item.name) }
        val finalBase = suggested ?: baseName
        val title = suggested ?: FileMeta.title(item.name, Prefs(app).usesJalali(), madeSec = item.createdSec)
        val markdown = markdownFor(item, title, transcript)
        // Which server text is this recording's: recovery after a reinstall never gives it to another recording.
        job.taskUid?.let { task -> runCatching { LibraryDb.get(app).let { db -> db.setServerTask(db.ensure(item).uid, task) } } }
        val saved = writeMarkdown(finalBase, markdown)
        // The app's own copy first: the shared file can become unreadable (a reinstall), this copy cannot.
        RecordingTexts.get(app).keep(item, markdown)
        // Save the text's location first: from here on the job is done, whatever the rename does.
        val renamed = finalBase != baseName
        var done = job.copy(
            mdUri = saved.first.toString(), mdName = saved.second, taskUid = null, error = null, queued = false,
            renamedFrom = if (renamed) baseName else null, extrasPending = !onPhone, onPhone = onPhone, redo = false,
            phoneGaveUp = false, forPhone = false,
        )
        jobs.save(item.id, done)
        // The server's text for a file the phone wrote, whose own file could not be changed: the new file has taken
        // its place (the job points at it now), and the old one goes.
        if (job.redo) job.mdUri?.takeIf { it != done.mdUri }?.let { old -> runCatching { app.contentResolver.delete(Uri.parse(old), null, null) } }
        if (renamed) {
            runCatching { library.rename(item, finalBase) }
                .onSuccess { titles.markAuto(item.id) }
                .onFailure {
                    done = done.copy(renamedFrom = null)
                    jobs.save(item.id, done)
                    renameFailed(it)
                }
        }
        Monitoring.event("text_ready", mapOf("titled" to renamed, "on_phone" to onPhone))
        // Outputs asked for before the text (minutes, study notes) start now.
        FileOutputs.get(app).textArrived(item.id)
        LibrarySyncing.kick(app)
        notifyChanged()
        // The phone's text has no server title or summary: they need the account, and come with «دوباره با مدل آنلاین».
        if (onPhone) return Outcome.DONE
        return extras(library.get(item.id) ?: item, done, api, isStopped)
    }

    /**
     * The server's text takes the place of the one the phone wrote, in the same file: its title line, its summary
     * and its outputs stay. Null when that file cannot be read or written any more; [finish] then writes a new one
     * and removes the old, so the recording never has two text files.
     */
    private fun replaceText(item: LibraryItem, job: TextJob, transcript: String): TextJob? {
        val uri = job.mdUri?.let(Uri::parse) ?: return null
        val markdown = runCatching { TextFiles.update(app, uri) { TranscriptDoc.withBody(it, transcript) } }.getOrNull() ?: return null
        job.taskUid?.let { task -> runCatching { LibraryDb.get(app).let { db -> db.setServerTask(db.ensure(item).uid, task) } } }
        RecordingTexts.get(app).keep(item, markdown)
        val done = job.copy(taskUid = null, error = null, queued = false, extrasPending = true, onPhone = false, redo = false)
        jobs.save(item.id, done)
        Monitoring.event("text_ready", mapOf("titled" to false, "replaced_phone" to true))
        LibrarySyncing.kick(app)
        notifyChanged()
        return done
    }

    /**
     * What comes after the text (step 2b): the server's title, while the app may still name the file, and a
     * summary for a text long enough to need one, both saved into the text file. They never undo the text:
     * without internet they wait ([Outcome.LATER]); without credit, signed out, or when the server could not
     * make them, the file simply stays without them.
     */
    private fun extras(item: LibraryItem, job: TextJob, api: MirzaApi, isStopped: () -> Boolean): Outcome {
        val uri = job.mdUri?.let(Uri::parse) ?: return Outcome.DONE
        val markdown = readText(uri)
        if (markdown == null || !api.auth.isSignedIn) return extrasDone(item.id, mapOf("skipped" to "no_file_or_signed_out"))
        val text = TranscriptDoc.body(markdown)
        var titled = false
        var summarized = false
        try {
            if (titles.mayRetitle(item.id, item.name)) {
                val title = api.title(text)?.let { TranscriptDoc.safeName(it) }?.takeIf { FileNames.isMeaningful(it) }
                if (title != null && title != FileMeta.baseName(item.name)) titled = retitle(item, title, uri)
            }
            val doc = readText(uri) ?: markdown
            if (text.length >= SUMMARY_MIN_CHARS && TranscriptDoc.summary(doc) == null) {
                // Asked again after a cut, the server answers with the task it already has.
                val task = MeetingWait.forEnd(api.startMeeting(text, "summary"), isStopped) { api.meetingTask(it) }
                if (task.state == MeetingTask.State.RUNNING || task.lost) return Outcome.LATER
                val summary = task.result ?: return extrasDone(item.id, mapOf("titled" to titled, "summary" to false, "skipped" to (task.error ?: "failed")))
                // Read again: the user may have edited the text while the summary was being written.
                TextFiles.update(app, uri) { TranscriptDoc.withSummary(it, summary) }
                summarized = true
            }
        } catch (e: ApiException) {
            // A busy or restarting server: try again later (the scheduler gives up after its attempts, see giveUp).
            // A server not updated yet (404) is the same: these come once it is (the scheduler tries for hours).
            if (e.code in 500..504 || e.code == 404) return Outcome.LATER
            // No credit or signed out: the text stays as it is.
            return extrasDone(item.id, mapOf("titled" to titled, "summary" to summarized, "skipped" to e.code))
        } catch (e: IOException) {
            return Outcome.LATER
        }
        return extrasDone(item.id, mapOf("titled" to titled, "summary" to summarized))
    }

    /**
     * The automatic title could not be put on the file. A recording from before a reinstall is not the app's to
     * change (Android asks the user only for a rename the user starts), so that case is expected: the file keeps its
     * name and it is counted, not reported as an error. Anything else is a real failure.
     */
    private fun renameFailed(e: Throwable) {
        if (e is SecurityException) Monitoring.event("auto_title_not_allowed")
        else Report.problem("library_rename_failed", e.message ?: e::class.java.simpleName, e)
    }

    /** Puts the server's [title] on the recording and in its text file; false when the rename failed. */
    private fun retitle(item: LibraryItem, title: String, uri: Uri): Boolean {
        val before = FileMeta.baseName(item.name)
        runCatching { library.rename(item, title) }.onFailure {
            renameFailed(it)
            return false
        }
        titles.markAuto(item.id)
        val job = jobs.load(item.id)
        // «بازگردانی» goes back to the name the file had before the app named it, not to the quick title.
        jobs.save(item.id, job.copy(renamedFrom = job.renamedFrom ?: before))
        runCatching { TextFiles.update(app, uri) { TranscriptDoc.withTitle(it, title) } }
        notifyChanged()
        return true
    }

    private fun extrasDone(id: Long, data: Map<String, Any>): Outcome {
        jobs.save(id, jobs.load(id).copy(extrasPending = false))
        Monitoring.event("text_extras", data)
        notifyChanged()
        return Outcome.DONE
    }

    private fun readText(uri: Uri): String? = TextFiles.read(app, uri)

    /** The text file of a recording: its title, when it was recorded and how long, then the words. */
    private fun markdownFor(item: LibraryItem, title: String, transcript: String): String {
        val at = java.time.Instant.ofEpochSecond(FileMeta.madeSec(item.name, item.createdSec)).atZone(java.time.ZoneId.systemDefault())
        val recordedAt = Dates.fullDate(at.toLocalDate(), Prefs(app).usesJalali()) + tr("، ", ", ") + Dates.time(at)
        return TranscriptDoc.markdown(title, transcript, recordedAt, Dates.duration(library.durationMs(item)))
    }

    /**
     * Keeps a text that already exists for [item] (a recording moved over from the old recorder, which had its text
     * made back then): it is written as the recording's text file and the job is marked done, so it is never fetched again.
     */
    fun adopt(item: LibraryItem, transcript: String, replaceLost: Boolean = false): Boolean {
        if (transcript.isBlank()) return false
        if (jobs.load(item.id).done) {
            if (!replaceLost) return false
            jobs.delete(item.id)
        }
        val base = FileMeta.baseName(item.name)
        val markdown = markdownFor(item, FileMeta.title(item.name, Prefs(app).usesJalali(), madeSec = item.createdSec), transcript)
        val saved = writeMarkdown(base, markdown)
        jobs.save(item.id, TextJob(mdUri = saved.first.toString(), mdName = saved.second))
        RecordingTexts.get(app).keep(item, markdown)
        notifyChanged()
        return true
    }

    /**
     * The text file of [item] could not be read any more, but the app kept a copy ([RecordingTexts]): the copy is
     * written out as a new text file and the recording points at it, so editing and sharing work again.
     */
    fun relink(item: LibraryItem, markdown: String): Uri? {
        val job = jobs.load(item.id)
        val saved = runCatching { writeMarkdown(job.mdName?.substringBeforeLast('.') ?: FileMeta.baseName(item.name), markdown) }.getOrNull() ?: return null
        jobs.save(item.id, job.copy(mdUri = saved.first.toString(), mdName = saved.second))
        notifyChanged()
        return saved.first
    }

    /** A text that was made but can be read nowhere and is not in the account: the recording is back to «گرفتن متن». */
    fun forgetLostText(item: LibraryItem) {
        if (RecordingTexts.get(app).read(item) != RecordingTexts.Result.Lost) return
        jobs.delete(item.id)
        notifyChanged()
    }

    fun isLookedFor(id: Long) = id in lookedFor
    fun lookFailed(id: Long) = id in lookFailed

    /** From here to [lookEnds] no tap and no background step can pay for a text the account may already have. */
    fun lookBegins(id: Long) { lookFailed -= id; lookedFor += id; notifyChanged() }
    fun lookEnds(id: Long, reached: Boolean = true) {
        // «Sign in first» is answered now; left on the job, the next sign-in would pay for this text without a tap ([catchUp]).
        val job = jobs.load(id)
        if (FileStates.isSignInError(job.error)) jobs.save(id, job.copy(error = null))
        if (!reached) lookFailed += id
        lookedFor -= id
        notifyChanged()
    }

    /** Lets the lists redraw after a change made outside this class (a text brought back from the account). */
    fun changed() = notifyChanged()

    /** Creates `Documents/میرزا قلم/<name>.md` through MediaStore (no storage permission); returns its Uri and final name. */
    private fun writeMarkdown(base: String, content: String): Pair<Uri, String> = TextFiles.create(app, base, content)

    private fun notifyChanged() = listeners.forEach { runCatching { it() } }

    companion object {
        /** Shown when the text needs a signed-in account; signing in starts these texts again ([catchUp]). */
        val SIGN_IN_ERROR: String get() = tr(FileStates.SIGN_IN_TEXTS[0], FileStates.SIGN_IN_TEXTS[1])

        private const val POLL_MS = 3_000L
        /** How long a recording waits for its turn while the phone writes another one. */
        private const val PHONE_TURN_SEC = 60L
        /** Below the scheduler's ten minutes for one attempt. */
        private const val MAX_RUN_MS = 8 * 60_000L
        /**
         * Texts shorter than this (about a minute of speech) get no summary: a short voice is its own summary,
         * and a summary costs the user credit.
         */
        const val SUMMARY_MIN_CHARS = 600

        @Volatile private var instance: LibraryTranscriber? = null

        fun get(context: Context): LibraryTranscriber =
            instance ?: synchronized(this) { instance ?: LibraryTranscriber(context).also { instance = it } }
    }
}

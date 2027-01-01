package app.getmirza.qalam

/**
 * Hold-to-talk state machine, independent of Android UI.
 *
 * idle → connecting → recording → finishing → cleaning → idle
 * Any failure → error (shown) → idle on the next press.
 *
 * Connection resilience: on WebSocket failure the session is retried up to
 * [MAX_RETRIES] times without stopping the microphone.  If all retries fail
 * the controller enters [DictationState.AsyncRecording]: audio keeps recording
 * locally and is sent for batch transcription when the user releases the button.
 */
sealed interface DictationState {
    data object Idle : DictationState
    data object Connecting : DictationState
    data class Recording(val live: String) : DictationState
    /** All realtime retries exhausted; recording locally for later batch transcription. */
    data class AsyncRecording(val message: String) : DictationState
    data class Finishing(val live: String) : DictationState
    data object Cleaning : DictationState
    /** [noCredit]: refused because nothing pays for online dictation now (no hours left and no coins). */
    /**
     * [signIn]: no account and no offline engine; the panel offers one «ورود» (Hamidi, 2 Dec). [action]: the one way
     * on the panel offers instead of a message that sends the person to Settings (alpha62); [code] goes into the report
     * form with «گزارش» (never any text of the person's).
     */
    data class Failed(
        val message: String,
        val noCredit: Boolean = false,
        val signIn: Boolean = false,
        val action: FailAction = FailAction.NONE,
        val code: String = "",
    ) : DictationState

    /** The way on after a failure: say it again, download the engine, or allow the microphone. */
    enum class FailAction { NONE, RETRY, DOWNLOAD, ALLOW_MIC }

    companion object {
        /**
         * What is said when nothing pays for online dictation now (owner, 1 Dec, flow screen 10). Never "gift": Qalam,
         * the bubble and paid packages use it too (review, 1 Dec). The keyboard apps, which have the subscriptions
         * page, add the two ways on; Qalam keeps its own credit sentence.
         */
        val NO_CREDIT_TEXT: String get() = if (AppIdentity.source == "mirza-keyboard") {
            tr("no_credit", "زمان دیکته‌ی آنلاین شما تمام شد. می‌توانید اشتراک بگیرید، یا با دیکته‌ی آفلاین رایگان ادامه دهید.", "Your online dictation time is used up. You can subscribe, or go on with free offline dictation.")
        } else UserErrors.NO_CREDIT
    }
}

/**
 * Where a result's text was decoded: by the speech model on the phone ([onDevice], by [model]) or by the server
 * ([SERVER]). It travels with each result to [DictationPorts.commit], so a later dictation or a change of the model
 * choice never decides how an earlier result is written (review A4-3). Text from more than one place counts as server.
 */
data class TextOrigin(val onDevice: Boolean, val model: OfflineModelInfo?) {
    val modelLanguage: String? get() = model?.language

    companion object {
        val SERVER = TextOrigin(onDevice = false, model = null)
    }
}

/** Side effects the controller needs; the IME supplies Android implementations. */
interface DictationPorts {
    /**
     * [attemptId] is the same for every link and the batch fallback of one dictation, so the server charges the
     * dictation once (owner rule, 2026-11-12: one charge per attempt).
     */
    fun openSession(listener: RealtimeListener, attemptId: String): RealtimeSession
    /** [onError] is called from the capture thread if the microphone dies after starting. */
    fun startMic(onFrame: (ByteArray, Int) -> Unit, onError: (Throwable) -> Unit): Boolean
    fun stopMic()
    /** Runs off the main thread; calls back with the cleaned text or an error. */
    fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit)
    fun commit(text: String)
    /** The controller writes every result through this one; [origin] says where its text was decoded. */
    fun commit(text: String, origin: TextOrigin) = commit(text)

    /**
     * Writes the live [text] at release, before the final text (owner, 14 Dec 2026). True when it is in the field;
     * false (the default) leaves the wait as before and nothing was written.
     */
    fun writeEarly(text: String, origin: TextOrigin): Boolean = false

    /**
     * Words came after the stop: [text], all the words heard so far, goes in place of what [writeEarly] wrote and is
     * the text to replace from then on (owner, 17 Dec 2026). Under the checks of [replaceEarly]. True when the field
     * has it; false leaves the field, and no later words are tried.
     */
    fun growEarly(text: String, origin: TextOrigin): Boolean = false

    /**
     * The wait for the better text of what [writeEarly] wrote is over, however it ended (written, refused, failed,
     * left for a new dictation): the keyboard lets go of the words it still holds in the field. Called once for each
     * [writeEarly] that answered true.
     */
    fun releaseEarly() {}

    /** The person left the wait, so [text], the phone's words written at release, is the dictation's last text. */
    fun earlyStays(text: String, origin: TextOrigin) {}

    /**
     * Puts the better [text] in place of what [writeEarly] wrote, only while the field still holds that text at the
     * same place and the person has not changed it or moved the cursor since (a space the app put after it is no
     * change). True when replaced; false leaves the field.
     */
    fun replaceEarly(text: String, origin: TextOrigin): Boolean = false

    /**
     * Runs a voice command (spec ص۷). Called only for a dictation the person stopped, whose final raw text is one command
     * phrase; never for partial text, an error path, a failed microphone or server cleanup output (reviews 1 and 3).
     */
    fun runCommand(command: VoiceCommand) {}

    /**
     * The dictation's whole raw text as heard, before any rewrite of it, also when it never reaches the field (a
     * cancel): the keyboard keeps it where the person finds it again (Recent Dictations; spec principle 3).
     */
    fun heard(raw: String) {}

    /**
     * The person chose dictation on the phone (the setting). False: the phone's engine is used only because the phone
     * is offline or signed out; then an unprotected attempt keeps its audio for the later try, as an online one does.
     */
    fun onPhoneByChoice(): Boolean = true

    /** True when the link just opened carried typed-word hints (spec ص۸). */
    fun hintsSent(): Boolean = false

    /** Sends no hints for the rest of this dictation: the server refused the session, maybe for them. */
    fun dropHints() {}

    /**
     * The link did not open for this recording (no internet, a dead link): the phone's own engine takes the same
     * recording, its audio replayed (owner, 4 Dec). Null when no model is on the phone; the usual retries apply then.
     */
    fun openOnPhone(listener: RealtimeListener): RealtimeSession? = null

    /** False when the phone has no working network now; decided when a link fails, so the person hears why. */
    fun online(): Boolean = true

    /** Marshal to the UI thread. */
    fun post(block: () -> Unit)
    fun postDelayed(delayMs: Long, block: () -> Unit)

    /**
     * Send locally-buffered audio for async (batch) transcription.
     * Called when all realtime retries are exhausted.
     * [audio] is raw PCM 16 kHz mono s16le.
     * Calls [done] on a background thread with the transcript or error.
     * [attemptId] is the id the dictation's live links used (see [openSession]).
     */
    /** The first [warmMs] of [audio] were heard before ([TranscriptAccumulator.startFrom]): no words of them are in the answer. */
    fun transcribeAsync(audio: ByteArray, attemptId: String, warmMs: Long, done: (Result<String>) -> Unit)

    /** How long the user waited after letting go, step by step; joined to the server's records by `task_uid`. */
    fun timing(data: Map<String, Any?>) {}

    /** How one dictation's audio travelled ([DevReport]): numbers and the app's own words, never text. */
    fun link(data: Map<String, Any?>) {}

    /** The server hears the live link late or not at all ([why]): the next link and the whole audio should go another way. */
    fun linkPoor(why: String) {}

    /** How many ways the live link can take; each is tried once before the phone's own engine. */
    fun linkWays(): Int = 1

    /** A short message that does not stop the dictation (e.g. the subscription's session limit). */
    fun notice(message: String) {}

    /** Monotonic milliseconds, for [timing]. */
    fun nowMs(): Long = System.nanoTime() / 1_000_000
}

/** How long a one-file send of a dictation waits for its text; ends before the dictation's own deadline. */
const val BATCH_WAIT_MS = 40_000L

class DictationController(
    private val ports: DictationPorts,
    private val cleanupEnabled: () -> Boolean,
    private val onState: (DictationState) -> Unit,
    /** When set, every frame is also written to disk so no dictation depends on memory alone. */
    private val spoolStore: DictationSpoolStore? = null,
    /**
     * A dictation that held speech ended without its text reaching the field (link down, upload failed, keyboard
     * hidden): its audio stays on the phone, and the service asks for a later try ([DictationRecoveryWorker]).
     */
    private val onAudioKept: () -> Unit = {},
    /**
     * The voice command a completed raw dictation is (spec ص۷), or null. A command runs ([DictationPorts.runCommand])
     * instead of being written, and skips the server cleanup.
     */
    private val matchCommand: (String) -> VoiceCommand? = { null },
    /**
     * True when nothing of a dictation started now may be kept or sent later (the full keyboard: private mode or a
     * sensitive field). Read once, in [press], before the microphone starts: the attempt keeps that answer.
     */
    private val protectedNow: () -> Boolean = { false },
    /** True when the live text at release is, or may still become, a voice command: it is not written early then. */
    private val mayBeCommand: (String) -> Boolean = { matchCommand(it) != null },
) {
    private var spool: FileSpool? = null

    /**
     * This attempt is protected (C2 review 2, finding 1): bound in [press] from [protectedNow], raised by [protect],
     * never lowered. Its audio is never written to the disk and never handed on for a later try.
     */
    var attemptProtected = false
        private set

    /** This attempt began on the phone's own engine: its audio does not go to the server while the person waits. */
    private var onPhoneAttempt = false

    /** [onPhoneAttempt] by the person's own choice ([DictationPorts.onPhoneByChoice]): no later try by the server either. */
    private var onPhoneChosen = false

    /** Audio of this attempt may wait on the phone for a later try by the server ([DictationRecovery]). */
    private fun mayKeepAudio() = !attemptProtected && !onPhoneChosen

    /**
     * This attempt never changes from the phone's engine to the server: the person chose the phone, or the attempt is
     * protected. An unprotected attempt that is on the phone only because the phone was offline or signed out may
     * still go to the server when its engine fails, as an online one does.
     */
    private fun staysOnPhone() = onPhoneAttempt && !phoneFirst && (onPhoneChosen || attemptProtected)

    /** An online attempt whose words the phone writes first ([PhoneFirstSession]): the server hears it from the start. */
    private var phoneFirst = false

    private fun onPhoneFailed() = tr("دیکته‌ی داخل گوشی انجام نشد. دوباره بگو.", "On-phone dictation failed. Please say it again.")

    /**
     * Privacy turned on while this attempt runs (private mode, or the field became a sensitive one): from here it is
     * protected, and the audio already on the disk goes. An attempt that already ended keeps what it kept.
     */
    fun protect() {
        if (attemptProtected || phase is DictationState.Idle || phase is DictationState.Failed) return
        attemptProtected = true
        val id = operationId
        keepSpool()
        runCatching { spoolStore?.delete(id) }
    }
    /** Bytes of microphone audio in this dictation; under [MIN_SPEECH_BYTES] there is nothing worth sending. */
    private var recordedBytes = 0L
    /** True once the audio of this dictation is no longer needed (text delivered, or nothing was said). */
    private var audioDone = false

    /** Closes the audio file but keeps it: the text did not reach the user, so recovery may still use it. */
    private fun keepSpool() {
        synchronized(audioLock) { runCatching { spool?.close() }; spool = null }
    }

    /** The audio is no longer needed (text delivered, or nothing was said). */
    private fun discardSpool() {
        val id = operationId
        audioDone = true
        keepSpool()
        runCatching { spoolStore?.delete(id) }
    }

    /** The links whose text [transcript] holds (since its last start over). */
    private val liveSessions = mutableListOf<RealtimeSession>()

    /** Where the live text was decoded: on the phone only when every link of this dictation ran the same model there. */
    private fun liveOrigin(): TextOrigin {
        val first = liveSessions.firstOrNull() ?: return TextOrigin.SERVER
        val model = first.model
        if (!first.onDevice || model == null) return TextOrigin.SERVER
        return if (liveSessions.all { it.onDevice && it.model == model }) TextOrigin(true, model) else TextOrigin.SERVER
    }

    private fun hold(text: String, origin: TextOrigin) {
        heldOrigin = if (heldText == null || heldOrigin == origin) origin else TextOrigin.SERVER
        heldText = listOfNotNull(heldText, text).joinToString(" ")
    }

    /** The person stopped this recording ([release]); a recording that ended any other way is never a command. */
    private var stoppedByPerson = false
    /** The microphone failed in this dictation: the recording may be cut short. */
    private var micBroke = false

    /**
     * The button is held down (hold to talk): the person says by the hold that they are still speaking, so silence
     * never ends the recording ([endBySilence]). Set by the button's touch handler.
     */
    @Volatile var fingerHeld = false
    /** When the live text last changed in this recording; 0: not yet. */
    @Volatile private var textAtMs = 0L
    @Volatile private var endEar: EndOfSpeech? = null
    /** When silence ended the last recording; 0: it did not. */
    private var silenceEndAtMs = 0L

    /**
     * The voice command [text] is, when the recording ended by the person's own stop with a working microphone
     * (review 3, finding 4); else null.
     */
    private fun commandIn(text: String): VoiceCommand? = if (stoppedByPerson && !micBroke) matchCommand(text) else null

    /** A completed raw result that is a voice command: the command goes in place of text. */
    private fun deliverCommand(command: VoiceCommand) {
        if (cancelPending) heldCommand = command else ports.runCommand(command)
        discardSpool()
    }

    /**
     * The cleanup answered [answer] for [raw]. Written only when it still holds the person's text ([KeptWords.sane]): an
     * answer cut short, a summary or an empty one is dropped and the whole raw text is written instead (owner, 27 Nov
     * 2026: a long dictation came back from cleanup with almost nothing left).
     */
    private fun deliverCleaned(raw: String, rawOrigin: TextOrigin, cleaned: String, enough: Boolean) {
        if (enough) {
            deliver(cleaned, TextOrigin.SERVER)
            set(DictationState.Idle)
        } else {
            report("dictation_cleanup_short", "cleanup kept ${KeptWords.count(cleaned)} of ${KeptWords.count(raw)} words")
            deliver(raw, rawOrigin)
            fail(tr("پاک‌نویس بخشی از متن را انداخته بود؛ متن خام درج شد", "Cleanup dropped part of the text; the raw text was inserted"), code = "cleanup_dropped", retry = false, written = true)
        }
    }

    /**
     * A cancel stands: nothing is written, and the words heard stay findable ([DictationPorts.heard]; spec principle 3).
     * The audio goes only when the whole text is in hand. While the last words or the whole audio were still awaited
     * («در حال ارسال صدا…»), the audio is the only whole copy: it stays for a later try (P0 review 1, finding 3).
     */
    private fun keepCancelled() {
        val whole = heldText ?: plainText
        (whole ?: cleanText(stable.shown.trim())).takeIf { it.isNotBlank() }?.let(ports::heard)
        if (whole != null || heldCommand != null) discardSpool()
    }

    /** [keepAudio]: [text] may be part of the recording only, so its audio is not given up here. */
    private fun deliver(text: String, origin: TextOrigin, keepAudio: Boolean = false) {
        val e = early
        // Cancelled, but the undo window is still open: hold the text instead of writing it.
        when {
            // The live text is already in the field: the better text takes its place only where the field is as it was left.
            e != null -> e.outcome = when {
                // The phone's own text is told to the keyboard even when it is the same: only the phone has it. And where the
                // phone's words are in the field, the keyboard may have written them in another form.
                text == e.text && !origin.onDevice && !e.onPhone -> "same"
                ports.replaceEarly(text, origin) -> "replaced"
                else -> "dropped"
            }
            cancelPending -> hold(text, origin)
            toRecentOnly -> ports.heard(text)
            else -> ports.commit(text, origin)
        }
        if (!keepAudio) discardSpool()
        reportLink("ok")
        val waited = if (releasedAtMs > 0) ports.nowMs() - releasedAtMs else 0L
        if (waited >= SLOW_ANSWER_MS) {
            report("dictation_slow", "text ${waited} ms after letting go via ${if (finishedViaAsync) "whole audio" else "live link"}; recorded ${recordedBytes / BYTES_PER_SECOND} s")
        }
    }

    /** Where the dictation really is; [state] is Idle while the better text of a text written at release is awaited. */
    private var phase: DictationState = DictationState.Idle

    val state: DictationState get() = if (early != null) DictationState.Idle else phase

    /**
     * What the person sees: as [state], but the wait for the better text of the words the keyboard still holds shows as
     * the wait it is (owner, 17 Dec 2026, as in 1.1), until it ends or the person leaves it ([leaveEarly]).
     */
    val shown: DictationState get() = if (early?.left == false) phase else state

    /**
     * The person took the words written at release as they are (the wait's cancel, a key, the keys, another input): the
     * wait goes on unseen and shows as idle, and its text is kept only by the keyboard (Recent Dictations).
     */
    fun leaveEarly() {
        val e = early ?: return
        if (e.left) return
        e.left = true
        onState(DictationState.Idle)
    }

    /**
     * The live text written at release ([writeEarly]; owner, 14 Dec 2026): the keyboard is free while the final text
     * and its cleanup are awaited, and the better text takes its place only through [DictationPorts.replaceEarly].
     */
    private class Early(var text: String, val atMs: Long, val onPhone: Boolean) {
        /** same, replaced or dropped, once the better text came ([deliver]). */
        var outcome: String? = null
        /** How often words that came after the stop were written in its place ([growEarly]). */
        var grown = 0
        /** The field refused such words once: no more are tried, and the better text is still tried at the end. */
        var growthRefused = false
        /** The person left the wait ([leaveEarly]): it shows as idle from then on. */
        var left = false
    }
    private var early: Early? = null

    /** The live text was written at release and its better text is still awaited ([writeEarly]). */
    val awaitingBetterText: Boolean get() = early != null

    /** The wait for the better text is over: one timing record says how it ended. */
    private fun endEarly(fallback: String) {
        val e = early ?: return
        early = null
        ports.releaseEarly()
        ports.timing(
            mapOf(
                "live_text_final" to (e.outcome ?: fallback),
                "tail_writes" to e.grown,
                "tail_refused" to e.growthRefused,
                "release_to_first_text_ms" to (e.atMs - releasedAtMs).takeIf { releasedAtMs > 0 },
                "release_to_end_ms" to (ports.nowMs() - releasedAtMs).takeIf { releasedAtMs > 0 },
            ),
        )
    }

    /**
     * At release, the live text goes into the field at once (owner, 14 Dec 2026: «متن را همان لحظه‌ی رها کردن ببینم»).
     * Not for a recording on the phone's engine, a text that is or may become a voice command, or text not wanted in
     * the field now; the port may refuse too. Then the wait is as before.
     */
    private fun writeEarly() {
        if (!RemoteFlags.on(RemoteFlags.DICTATION_EARLY_TEXT)) return
        if (cancelPending || toRecentOnly || inAsyncMode || finishedViaAsync) return
        // The phone's words that the server's text may replace are all there: no link to be behind.
        if (session?.betterTextFollows != true) {
            if (onPhoneAttempt || session?.onDevice != false) return
            // Only a live text of all the audio: the server heard nearly everything, and said so just now.
            if (!progressSeen || recordedMs() - heardMs > EARLY_MAX_BEHIND_MS || ports.nowMs() - linkAliveAtMs > EARLY_MAX_BEHIND_MS) return
        }
        // A replayed recording: the server got the bytes in a burst, but its text starts over and is behind (review).
        if (stalls > 0 || retryCount > 0 || hintsRetried) return
        val text = cleanText(stable.shown.trim())
        if (text.isEmpty() || (stoppedByPerson && !micBroke && mayBeCommand(text))) return
        if (!ports.writeEarly(text, liveOrigin())) return
        early = Early(text, ports.nowMs(), onPhone = session?.onDevice == true)
        onState(phase) // the wait shows; the field has the words
    }

    /**
     * After the stop the last words still come: each newer live text takes the place of the text written at release,
     * so the field does not stay at the words of the stop while the end and the tidy are awaited (owner, 17 Dec 2026).
     */
    private fun growEarly() {
        val e = early ?: return
        if (e.growthRefused) return
        val text = cleanText(stable.shown.trim())
        if (text.isEmpty() || text == e.text) return
        if (ports.growEarly(text, liveOrigin())) { e.text = text; e.grown++ } else e.growthRefused = true
    }

    private val transcript = TranscriptAccumulator()

    /**
     * The words earlier links of this recording heard for sure, and where in the recording the link in use begins
     * (owner, 28 Dec 2026: «کاربر حتماً باید یک متن کامل و یکپارچه بگیرد»). The recogniser takes sound at the speed of
     * speech, so a new link given a whole 43 s recording again had its text 43 s later; from the last word heard it is
     * only the seconds nobody heard. The text of a recording is [carried], then what the link in use, the phone's
     * engine or the file hears from [fromMs] on.
     */
    private var carried = ""
    /** The word after [carried], which is heard again. */
    private var carriedWord = ""
    @Volatile private var fromMs = 0L
    /** Where in the recording the audio of the link in use begins: [WARM_MS] before [fromMs] for a server's. */
    @Volatile private var linkFromMs = 0L
    private fun warmFrom() = (fromMs - WARM_MS).coerceAtLeast(0)

    /** Before the recording goes to another link, engine or file: what this link heard for sure is kept. */
    private fun keepHeard() {
        transcript.cut()?.let {
            carried = it.text
            carriedWord = it.word
            fromMs = linkFromMs + it.atMs
        }
        transcript.startFrom(carried)
    }

    /** [carried] and what was heard after it; nothing heard: the last word was there all the same. */
    private fun joined(rest: String) = "$carried ${rest.trim().ifEmpty { carriedWord }}".trim()

    /** The recording went on to another link, the phone's engine or the file. Lengths only, never the text. */
    private fun handedOn(to: String) =
        ports.timing(mapOf("handed_on" to to, "from_s" to fromMs / 1000, "recorded_s" to recordedBytes / BYTES_PER_SECOND, "carried_length" to carried.length))

    /** The recording from [startMs] on. Under [audioLock]. */
    private fun audioFrom(startMs: Long): List<ByteArray> {
        var skip = startMs * BYTES_PER_SECOND / 1000 / 2 * 2
        return asyncAudioBuffer.mapNotNull { piece ->
            val from = minOf(skip, piece.size.toLong()).toInt()
            skip -= from
            if (from == 0) piece else if (from == piece.size) null else piece.copyOfRange(from, piece.size)
        }
    }

    private fun tooLongToReplay() = synchronized(audioLock) { audioFrom(warmFrom()).sumOf { it.size.toLong() } } > REPLAY_LIMIT_BYTES

    /**
     * The live text as the person sees it ([LiveTextStabiliser]; owner, 22 Dec 2026): words shown are taken out only
     * when a second answer of the recogniser has them gone too. The recogniser's own text is [transcript]; it is what
     * is written once the recogniser says it has all the audio ([onFinished]). An end without that keeps the words
     * shown.
     */
    private val stable = LiveTextStabiliser()

    /** The words on the screen changed, or may have: the state carries them, and words after the stop are written. */
    private fun showLive() {
        when (val s = phase) {
            is DictationState.Recording -> set(s.copy(live = stable.shown))
            is DictationState.Finishing -> { set(s.copy(live = stable.shown)); growEarly() }
            else -> Unit
        }
    }

    /** One record for the dictation that held words back: how often, and how often they were taken out. Never text. */
    private fun reportHeld() {
        if (stable.held > 0) ports.timing(mapOf("live_shrinks_held" to stable.held, "live_shrinks_shown" to stable.applied))
        stable.counted() // the words shown stay: a cancel still open keeps them ([keepCancelled])
    }
    @Volatile private var session: RealtimeSession? = null
    private var hasOpenedSession = false
    /** A link of this recording opened at some time; unlike [hasOpenedSession], a new link does not clear it. */
    private var everOpened = false
    private var releasedWhileConnecting = false

    /**
     * The server says how much of the audio it heard ([ServerMessage.Progress]; 15 Dec 2026). A stalled uplink still
     * takes the audio (the phone's network buffers it), so only this answer shows that the server stopped hearing: a
     * 37 s dictation reached it as 13 s and the half live text was written at release. False on a server without it.
     */
    @Volatile private var progressSeen = false
    /** This link has answered at least once: until then it has [FIRST_PROGRESS_MS], also a new link after a stall. */
    @Volatile private var linkAnswered = false
    /** ms of this link's audio the server heard. */
    @Volatile private var heardMs = 0L
    /** When this link last showed it is alive: its last progress, or when it was opened. */
    @Volatile private var linkAliveAtMs = 0L
    /** Stalls of this recording: the first gets a new link with all the audio, the next the phone's engine. */
    private var stalls = 0
    /** The least this link was behind the microphone since it last gained on it, and when that was ([watchStall]). */
    private var leastBehindMs = Long.MAX_VALUE
    private var gainedAtMs = 0L
    /** The recording [watchStall] runs for. */
    private var watchedOp = ""
    /** The phone's engine took this recording over from a server link that had opened. */
    @Volatile private var phoneTookOver = false

    /** Connection-retry bookkeeping. */
    private var retryCount = 0

    /** One id per dictation, kept across retries and the batch fallback, so a report can be followed end to end. */
    private var operationId = Report.newOperationId()

    private fun report(kind: String, detail: String, error: Throwable? = null) =
        Report.problem(kind, detail, error, mapOf("operation_id" to operationId, "retries" to retryCount.toString()))

    /** Accumulates raw PCM frames for async fallback upload. */
    private val asyncAudioBuffer = mutableListOf<ByteArray>()
    @Volatile private var inAsyncMode = false

    /** Guards [asyncAudioBuffer] and session hand-over: the mic thread appends, the main thread replays. */
    private val audioLock = Any()

    /**
     * Identifies the live socket. Every listener callback carries the value it
     * was created with; a callback from a replaced or cancelled session no
     * longer matches and is dropped.
     */
    private var generation = 0

    /** Identifies the running microphone, so a late error from an earlier recording is ignored. */
    private var micGeneration = 0

    /** Realtime link was lost while finishing; the buffered audio went to batch transcription. */
    private var finishedViaAsync = false

    /** How this dictation's audio travelled: one record per dictation, without any text (developer report, 24 Dec 2026). */
    private var pressedAtMs = 0L
    private var linkOpenMs: Long? = null
    private var fileWhy: String? = null
    private var unsentAtRelease = 0L
    private var heardAtRelease: Long? = null
    private var linkReported = true

    private fun reportLink(outcome: String) {
        if (linkReported || onPhoneChosen) return
        linkReported = true
        // The names and the status words of the event schema (stream_quality_events.py); [outcome] is "ok",
        // "taken_by_app", "cancelled" or the code of the failure.
        val status = when (outcome) {
            "ok" -> if (fileWhy != null || stalls > 0) "degraded" else "ok"
            "taken_by_app" -> "ok"
            "cancelled" -> "abandoned"
            else -> "failed"
        }
        val reason = when (status) {
            "failed" -> outcome.takeUnless { it == "failed" } ?: fileWhy
            else -> fileWhy ?: outcome.takeIf { it == "taken_by_app" } ?: "link_stalled".takeIf { stalls > 0 }
        }
        ports.link(
            mapOf(
                "link_stalls" to stalls.takeIf { it > 0 },
                "path" to if (fileWhy != null) "file" else if (onPhoneAttempt && liveSessions.lastOrNull()?.onDevice != false) "phone" else "live",
                "status" to status,
                "failure_reason" to reason,
                "connect_ms" to linkOpenMs,
                "audio_s" to recordedBytes / BYTES_PER_SECOND,
                "unsent_s" to unsentAtRelease / BYTES_PER_SECOND,
                "heard_s" to heardAtRelease?.let { it / 1000 },
                "finalize_ms" to (ports.nowMs() - releasedAtMs).takeIf { releasedAtMs > 0 },
            ),
        )
    }

    private fun set(next: DictationState) {
        // Only the kind of state is logged, never the text it carries.
        if (next::class != phase::class) AppLog.d("dictation", "${phase::class.simpleName} -> ${next::class.simpleName} (op ${operationId.takeLast(8)})")
        phase = next
        if (next is DictationState.Idle || next is DictationState.Failed) reportHeld()
        early?.let { e ->
            // The live text is written: the wait shows until the person leaves it, and its end (a failure too) shows as idle.
            if (next is DictationState.Finishing || next == DictationState.Cleaning) { if (!e.left) onState(next); return }
            endEarly(if (next is DictationState.Failed) "failed" else "none")
            return onState(DictationState.Idle)
        }
        onState(next)
    }

    fun press() {
        if (cancelPending) confirmCancel() // a new dictation ends the undo window of the last one
        if (early != null) cancel() // a new dictation: the better text of the last one is not awaited any more
        if (phase !is DictationState.Idle && phase !is DictationState.Failed) return
        toRecentOnly = false
        transcript.reset()
        carried = ""
        carriedWord = ""
        fromMs = 0L
        linkFromMs = 0L
        stable.reset()
        operationId = Report.newOperationId()
        releasedWhileConnecting = false
        hasOpenedSession = false
        everOpened = false
        retryCount = 0
        hintsRetried = false
        progressSeen = false
        stalls = 0
        phoneTookOver = false
        stoppedByPerson = false
        micBroke = false
        // A new recording soon after silence ended the last one: the end may have come too early (a friction signal).
        val sinceSilenceEnd = ports.nowMs() - silenceEndAtMs
        if (silenceEndAtMs != 0L && sinceSilenceEnd < RESTART_WATCH_MS) ports.timing(mapOf("restart_after_silence_end_ms" to sinceSilenceEnd))
        silenceEndAtMs = 0L
        textAtMs = 0L
        pressedAtMs = ports.nowMs()
        linkOpenMs = null
        fileWhy = null
        unsentAtRelease = 0L
        heardAtRelease = null
        linkReported = false
        attemptProtected = protectedNow()
        synchronized(audioLock) {
            asyncAudioBuffer.clear()
            runCatching { spool?.close() }
            spool = null
        }
        inAsyncMode = false
        finishedViaAsync = false
        recordedBytes = 0
        audioDone = false
        releasedAtMs = 0L
        plainText = null
        liveSessions.clear()

        // Immediate Zero-Delay Feedback: Enter Recording state immediately on UI (under 50ms)
        set(DictationState.Recording(""))

        synchronized(audioLock) {
            session = openNewSession()
            // Privacy and the engine are known before the first frame: only an ordinary attempt with the server
            // keeps its audio on the disk.
            onPhoneAttempt = session?.onDevice == true
            phoneFirst = session?.betterTextFollows == true
            onPhoneChosen = onPhoneAttempt && ports.onPhoneByChoice()
            if (mayKeepAudio()) spool = runCatching { spoolStore?.open(operationId) }.getOrNull()
        }

        // Zero-Drop Audio: Start mic synchronously right now.
        // Even if the socket takes 5 seconds to connect, audio frames are buffered
        // in newSession.pendingAudio and flushed in a burst upon connect.
        // Audio frames also go to asyncAudioBuffer for fallback.
        val micToken = ++micGeneration
        val ear = if (RemoteFlags.on(RemoteFlags.DICTATION_END_ON_SILENCE)) EndOfSpeech() else null
        endEar = ear
        val silencePosted = java.util.concurrent.atomic.AtomicBoolean(false)
        val micStarted = ports.startMic({ buf, len ->
            val copy = buf.copyOf(len)
            synchronized(audioLock) {
                asyncAudioBuffer.add(copy)
                recordedBytes += len
                runCatching { spool?.append(copy, len) }.onFailure { spool = null }
                if (!inAsyncMode) session?.sendAudio(copy, len)
            }
            // The speaker has finished (card 141): asked on the main thread, once at a time; a refusal is asked again.
            if (ear != null && (ear.feed(copy, len) || wordsStopped()) && !fingerHeld && silencePosted.compareAndSet(false, true)) {
                ports.post { if (micToken == micGeneration && !endBySilence(ear)) silencePosted.set(false) }
            }
        }, { error -> ports.post { if (micToken == micGeneration) micFailed(error) } })
        if (!micStarted) fail(tr("میکروفون در دسترس نیست", "The microphone isn't available"), code = "mic_unavailable")
    }

    fun release() {
        if (phase is DictationState.Connecting || phase is DictationState.Recording || phase is DictationState.AsyncRecording) stoppedByPerson = true
        stopListening()
    }

    private fun stopListening() {
        when (phase) {
            DictationState.Connecting -> stopBeforeLink()
            is DictationState.Recording -> if (!hasOpenedSession) stopBeforeLink() else finish()
            is DictationState.AsyncRecording -> finishAsync()
            else -> Unit
        }
    }

    /**
     * No new word for [WORDS_QUIET_END_MS] on a live link that keeps up: the person has stopped, whatever the room
     * sounds like (owner, 27 Dec 2026). A link that lags says nothing about the speaker.
     */
    private fun wordsStopped(): Boolean = textAtMs != 0L && ports.nowMs() - textAtMs >= maxOf(WORDS_QUIET_END_MS, endEar?.needMs()?.toLong() ?: 0L) && !inAsyncMode &&
        phase is DictationState.Recording && runCatching { (session?.queuedBytes() ?: 0L) < LAGGING_LINK_BYTES }.getOrDefault(false) &&
        (if (session?.onDevice == true) !phoneTookOver else serverHearsNow())

    /**
     * The server said just now that it has nearly all of the sound. Without this a silent server is not a silent
     * speaker (owner, 28 Dec 2026: two recordings were ended in the middle of speech, the server had 2 s of 12 and
     * 4 s of 23; the phone's own network buffer had taken the rest, so nothing looked unsent).
     */
    private fun serverHearsNow() = progressSeen && ports.nowMs() - linkAliveAtMs <= EARLY_MAX_BEHIND_MS && recordedMs() - heardMs <= EARLY_MAX_BEHIND_MS

    /** The pause is measured from the last word too, not only from the last loud sound. */
    private fun textQuietMs(ear: EndOfSpeech) = maxOf(TEXT_QUIET_MS, ear.needMs() - TEXT_LAG_MS)

    /**
     * The speaker has finished ([EndOfSpeech], card 141; owner, 21 Dec 2026): the recording ends as at [release], but
     * not as the person's own stop, so what was said is never run as a voice command. False: not now (the button is
     * held, or the pause since the last word is not that long yet: the sound may be speech too quiet for the energy rule, and
     * a recording ended a second after a word because the soft voice counted as silence, owner, 28 Dec 2026);
     * the microphone asks again.
     */
    private fun endBySilence(ear: EndOfSpeech): Boolean {
        if (phase !is DictationState.Connecting && phase !is DictationState.Recording && phase !is DictationState.AsyncRecording) return true
        val now = ports.nowMs()
        if (fingerHeld || (textAtMs != 0L && now - textAtMs < textQuietMs(ear))) return false
        if (ear.silenceMs < ear.needMs() && !wordsStopped()) return false // the link changed since the microphone asked
        silenceEndAtMs = now
        // Durations only, never the sound or the words.
        ports.timing(mapOf("ended_by" to if (ear.silenceMs >= ear.needMs()) "silence" else "words_quiet",
            "end_silence_ms" to ear.silenceMs, "ending" to ear.ending.name.lowercase(), "recorded_s" to recordedBytes / BYTES_PER_SECOND))
        stopListening()
        return true
    }

    /**
     * The user let go (or the microphone stopped) before the live link opened. The microphone stops now and the
     * button says it is connecting; if the link is still not open after [OPEN_AFTER_RELEASE_MS], it is left and
     * the recording goes as one file, which a slow link carries far better than a live stream.
     */
    private fun stopBeforeLink() {
        // The phone's engine already has the audio and decodes it once its model is loaded: it is told the audio is
        // complete and gets its own wait ([RealtimeSession.finishGraceMs]), not the two seconds of a network link.
        if (onPhoneAttempt) return finish()
        releasedWhileConnecting = true
        markReleased()
        ports.stopMic()
        set(DictationState.Finishing(CONNECTING_AFTER_RELEASE))
        val gen = generation
        ports.postDelayed(OPEN_AFTER_RELEASE_MS) {
            if (gen == generation && !hasOpenedSession && phase is DictationState.Finishing && !finishedViaAsync) {
                if (!everOpened && !onPhoneAttempt && !ports.online()) {
                    if (fallBackToPhone()) return@postDelayed
                    fail(NoInternet.needsModel(), code = "no_internet")
                    return@postDelayed
                }
                report("dictation_link_not_open", "live link not open ${OPEN_AFTER_RELEASE_MS} ms after letting go; recorded ${recordedBytes / BYTES_PER_SECOND} s")
                ports.linkPoor("not_open")
                sendWholeAudio("link not open after letting go")
            }
        }
    }

    /** Starts the clock for the answer: from here the user waits, and never past [ANSWER_DEADLINE_MS]. */
    private fun markReleased() {
        if (releasedAtMs != 0L) return
        releasedAtMs = ports.nowMs()
        unsentAtRelease = runCatching { session?.queuedBytes() ?: 0L }.getOrDefault(0L)
        heardAtRelease = heardMs.takeIf { progressSeen }
        val op = operationId
        watchDeadline(op)
    }

    /**
     * Ends any wait that has gone on past [ANSWER_DEADLINE_MS] since letting go. The check repeats until the
     * dictation is over, so it reads the clock instead of trusting one long timer.
     */
    private fun watchDeadline(op: String) {
        ports.postDelayed(DEADLINE_CHECK_MS) {
            if (op != operationId || releasedAtMs == 0L) return@postDelayed
            val waiting = phase is DictationState.Finishing || phase == DictationState.Cleaning
            if (!waiting) return@postDelayed
            val waited = ports.nowMs() - releasedAtMs
            if (waited < answerDeadlineMs(recordedBytes)) {
                watchDeadline(op)
                return@postDelayed
            }
            report("dictation_deadline", "no answer ${waited} ms after letting go in ${phase::class.simpleName}; recorded ${recordedBytes / BYTES_PER_SECOND} s")
            val plain = plainText
            if (phase == DictationState.Cleaning && plain != null) {
                // The words are there; only the rewrite is late. Insert them as they are.
                deliver(plain, plainOrigin)
                fail(tr("بازنویسی دیر شد؛ متن خام درج شد", "Cleanup took too long; the raw text was inserted"), code = "cleanup_slow", retry = false, written = true)
            } else if (spoolStore != null && mayKeepAudio() && recordedBytes >= MIN_SPEECH_BYTES) {
                fail(tr("اینترنت کند است. صدا روی گوشی ماند و بعداً به متن تبدیل می‌شود.", "The connection is too slow. The audio stays on the phone and becomes text later."), code = "slow_kept", retry = false)
            } else {
                fail(tr("اینترنت کند است. دوباره بگو.", "The connection is too slow. Please say it again."), code = "slow")
            }
        }
    }

    /**
     * The microphone died mid-recording (taken by a call or another app, or revoked).
     * Treated like a release: what was recorded so far is still transcribed.
     */
    private fun micFailed(error: Throwable) {
        micBroke = true
        report("dictation_mic", "microphone stopped during ${phase::class.simpleName}", error)
        when (phase) {
            is DictationState.Recording -> if (hasOpenedSession) finish() else stopBeforeLink()
            is DictationState.AsyncRecording -> finishAsync()
            else -> Unit
        }
    }

    /** Abort without inserting anything (e.g. keyboard hidden). */
    fun cancel() {
        // The keyboard closed inside the undo window: the cancel stands ([keepCancelled]).
        if (cancelPending) { keepCancelled(); cancelPending = false; heldText = null; heldCommand = null }
        // The live text is in the field: nothing is lost, so no audio is kept for a later try.
        // The words that came after it are kept in Recent Dictations.
        early?.let { e ->
            if (e.onPhone && session?.onDevice == true) ports.earlyStays(cleanText(stable.shown.trim()).ifEmpty { e.text }, liveOrigin())
            if (finishedViaAsync || retryCount > 0 || stalls > 0) {
                // The text in the field may be part of the recording only: its audio stays for a later try (15 Dec 2026).
                keepSpool()
            } else {
                cleanText(stable.shown.trim()).takeIf { it.isNotBlank() && it != e.text }?.let(ports::heard)
                discardSpool()
            }
            endEarly("abandoned")
        }
        ports.stopMic()
        generation++
        micGeneration++
        session?.cancel()
        session = null
        val onPhone = synchronized(audioLock) { asyncAudioBuffer.clear(); spool != null }
        keepSpool() // aborted before any text was inserted: recovery may still turn it into text
        handOnKeptAudio(onPhone)
        inAsyncMode = false
        if (phase !is DictationState.Idle) set(DictationState.Idle)
    }

    /**
     * True for [UNDO_MS] after the user cancelled the wait. The work goes on unseen; text that arrives meanwhile is held,
     * and [undoCancel] writes it (owner, 21 Nov; one second since 28 Nov: "three seconds is too long").
     */
    var cancelPending = false
        private set
    private var heldText: String? = null
    private var heldOrigin = TextOrigin.SERVER
    private var heldCommand: VoiceCommand? = null
    private var cancelledDuring = ""

    /**
     * The user stops the wait after letting go (owner, 2026-11-20): nothing is written. Ignored while listening, so a
     * stray tap never loses a recording. For [UNDO_MS] it can be undone ([undoCancel]); after that the text heard is
     * kept, or the audio when the text had not come yet ([keepCancelled]). True when the cancel was taken.
     */
    fun cancelProcessing(): Boolean {
        if (cancelPending || early != null) return false
        if (phase !is DictationState.Finishing && phase != DictationState.Cleaning) return false
        // A tap just after silence ended the recording was the stop the person meant, not a cancel (card 141).
        if (silenceEndAtMs != 0L && ports.nowMs() - silenceEndAtMs < SILENCE_END_TAP_MS) return false
        cancelPending = true
        heldText = null
        heldCommand = null
        cancelledDuring = if (phase == DictationState.Cleaning) "cleanup" else "finishing"
        val op = operationId
        onState(phase) // the UI shows "cancelled; tap to undo"
        ports.postDelayed(UNDO_MS) { if (cancelPending && op == operationId) confirmCancel() }
        return true
    }

    /**
     * Enter while a dictation is still under way (owner, 28 Nov: "in tidy mode I want to go on quickly and it gets
     * stuck; Enter wiped my underlined text. Enter must accept what is there and go on; I do not want the tidy"). The
     * words shown are written as they are, and the wait, the tidy and the recording end. True when something was
     * written; false when nothing is under way, nothing was heard yet, or a cancel is open.
     *
     * [write] false: the app already took the words (a chat app sent and cleared them, owner 28 Nov: "I tapped send and
     * it wrote the text again"): nothing more goes into the field; the words stay in Recent Dictations.
     */
    fun acceptNow(write: Boolean = true, why: String? = null): Boolean {
        if (cancelPending || early != null) return false
        val plain = plainText
        val text: String
        val origin: TextOrigin
        val during: String
        when {
            phase == DictationState.Cleaning && plain != null -> { text = plain; origin = plainOrigin; during = "cleanup" }
            (phase is DictationState.Recording || phase is DictationState.Finishing) && !inAsyncMode &&
                cleanText(stable.shown.trim()).isNotBlank() -> {
                text = cleanText(stable.shown.trim())
                origin = liveOrigin()
                during = if (phase is DictationState.Recording) "recording" else "finishing"
                if (releasedAtMs == 0L) markReleased()
                ports.stopMic()
                micGeneration++
                generation++ // later words of this session are not written
                session?.cancel()
                session = null
            }
            else -> return false
        }
        if (text.isBlank()) return false
        ports.timing(mapOf("accepted_by_enter" to write, "taken_by_app" to !write, "accepted_during" to during, "text_length" to text.length) +
            (why?.let { mapOf("taken_why" to it) } ?: emptyMap()))
        if (write) deliver(text, origin) else { ports.heard(text); discardSpool(); reportLink("taken_by_app") }
        set(DictationState.Idle) // a tidy that answers later finds the state moved on and is dropped
        return true
    }

    /**
     * The person moved on (Enter, backspace, the keys) while the answer is still awaited and no words show yet (review
     * of 28 Nov, findings 2 and 3): what comes later goes to Recent Dictations only, never into the field, where it
     * landed in the middle of what was typed next. True when a wait was under way.
     */
    fun leaveField(): Boolean {
        if (early != null) return false
        if (phase !is DictationState.Finishing && phase != DictationState.Cleaning) return false
        toRecentOnly = true
        return true
    }

    /** Set by [leaveField] for this dictation: its text is kept, not written. */
    private var toRecentOnly = false

    /** Takes back a cancel within [UNDO_MS]: text that already arrived is written now, otherwise the wait goes on. */
    fun undoCancel() {
        if (!cancelPending) return
        cancelPending = false
        ports.timing(mapOf("cancel_undone" to true, "cancelled_during" to cancelledDuring))
        val text = heldText
        heldText = null
        if (text != null) ports.commit(text, heldOrigin)
        heldCommand?.let { heldCommand = null; ports.runCommand(it) }
        onState(phase)
    }

    /** The undo window has passed: nothing is written ([keepCancelled] says what is kept). */
    private fun confirmCancel() {
        keepCancelled()
        reportLink("cancelled")
        cancelPending = false
        heldText = null
        heldCommand = null
        // Not a problem report: a timing record, so support sees how long the person waited before cancelling.
        ports.timing(
            mapOf(
                "cancelled" to true,
                "cancelled_during" to cancelledDuring,
                "release_to_cancel_ms" to (ports.nowMs() - releasedAtMs).takeIf { releasedAtMs > 0 },
            ),
        )
        val busy = phase is DictationState.Finishing || phase == DictationState.Cleaning
        if (busy) cancel() else onState(phase)
    }

    private fun openNewSession(): RealtimeSession {
        val mine = ++generation
        heardMs = fromMs // the warm-up was heard before
        linkAnswered = false
        linkAliveAtMs = ports.nowMs()
        leastBehindMs = Long.MAX_VALUE
        gainedAtMs = linkAliveAtMs
        textAtMs = 0L // "no new word" counts from this link's own words ([wordsStopped])
        return ports.openSession(attemptId = operationId, listener = listenerFor(mine)).also { liveSessions += it }
    }

    /** The events of one link; only the link of the current [generation] is heard. */
    private fun listenerFor(mine: Int): RealtimeListener = object : RealtimeListener {
        override fun onOpen() {
            ports.post { if (mine == generation) handleOpen() }
        }

        override fun onMessage(message: ServerMessage) {
            ports.post { if (mine == generation) handleMessage(message) }
        }

        override fun onFailure(error: Throwable) {
            ports.post { if (mine == generation) handleConnectionFailure(error) }
        }

        override fun onClosed() {
            ports.post { if (mine == generation) handleClosed() }
        }
    }

    /**
     * The link never opened for this recording: the phone's own engine takes the recording over, with the audio said so
     * far replayed into it (owner, 4 Dec: no internet, the offline model is on the phone). False when the phone has none.
     * Also after the person let go while the link was still awaited: the recording is whole, and the phone's engine is
     * told so (review of 4 Dec). Never once a link of this recording opened ([everOpened]: the server may have heard it,
     * also when a later link does not open) or the audio went as one file.
     */
    private fun fallBackToPhone(afterStall: Boolean = false): Boolean {
        val released = phase is DictationState.Finishing && releasedWhileConnecting && !finishedViaAsync && !inAsyncMode
        if ((phase !is DictationState.Recording && !released) || (everOpened && !afterStall) || onPhoneAttempt) return false
        val mine = ++generation
        val phone = ports.openOnPhone(listenerFor(mine)) ?: return false
        report("dictation_phone_fallback", if (afterStall) "the server stopped hearing; the phone's engine takes this recording" else "link did not open; the phone's engine takes this recording")
        session?.cancel()
        keepHeard()
        stable.restarted(ports.nowMs())
        liveSessions.clear()
        liveSessions += phone
        onPhoneAttempt = true
        handedOn("phone")
        linkFromMs = fromMs
        onPhoneChosen = false
        phoneTookOver = afterStall
        textAtMs = 0L
        synchronized(audioLock) {
            session = phone
            audioFrom(fromMs).forEach { phone.sendAudio(it, it.size) }
        }
        if (afterStall && phase is DictationState.Recording) set(DictationState.Recording(stable.shown)) // the server's words stay until the phone's catch up
        if (released) {
            releasedWhileConnecting = false // as an attempt that began on the phone ([stopBeforeLink])
            finish()
        }
        return true
    }

    private fun handleConnectionFailure(error: Throwable) {
        // No network, or signed out, is no fault of the link: an event, not an error report.
        val expected = if (error is ApiException && error.code == 401) "http_401" else if (!ports.online()) "no_internet" else null
        if (expected != null) Monitoring.event("dictation_link_refused", mapOf("reason" to expected, "operation_id" to operationId))
        else report("dictation_connection", "realtime link failed in state ${phase::class.simpleName}", error)
        // Auth errors are not retriable
        if (error is ApiException && error.code == 401) {
            fail(errorText(error), code = UserErrors.code(error))
            return
        }
        // Link lost after release: the audio is still buffered, so transcribe it in batch.
        if (phase is DictationState.Finishing) {
            if (fallBackToPhone()) return // let go before the link opened, and it never did
            if (!everOpened && !onPhoneAttempt && !ports.online()) return fail(NoInternet.needsModel(), code = "no_internet")
            if (!finishedViaAsync) sendWholeAudio("link lost after release")
            return
        }
        // Only retry while still recording (not cleaning/etc.)
        if (phase !is DictationState.Recording) {
            fail(errorText(error), code = UserErrors.code(error))
            return
        }

        // No link of this recording ever opened and the phone is offline: the phone's engine takes it; with no model,
        // say so now. Online, the server is tried again first: one failed open (a DNS miss, a reset) moved whole
        // dictations to the phone's engine, which writes no punctuation (card 117, 14 Dec). A link that opened once
        // and was lost keeps the usual retries: the speech goes on (review 3 of 4 Dec).
        if (!everOpened && !onPhoneAttempt && !ports.online()) {
            if (fallBackToPhone()) return
            return fail(NoInternet.needsModel(), code = "no_internet")
        }

        retryCount++
        // A long recording cannot be replayed over a new socket (OkHttp drops a send queue past 16 MiB).
        keepHeard()
        val tooLongToReplay = tooLongToReplay()
        // No live link is left to try: the phone's engine takes the recording, as with no internet.
        if ((retryCount >= maxTries() || tooLongToReplay) && !onPhoneAttempt && fallBackToPhone(afterStall = everOpened)) return
        if (staysOnPhone() && (retryCount >= maxTries() || tooLongToReplay)) {
            fail(errorText(error), code = UserErrors.code(error)) // no whole-audio send for an attempt that stays on the phone
        } else if (retryCount < maxTries() && !tooLongToReplay) {
            // Retry: the mic keeps running and the new link gets all that was not heard for sure ([keepHeard]), so
            // frames queued on the dead socket are not lost.
            reopenWithReplay()
        } else {
            // All retries exhausted → switch to async mode
            generation++
            session?.cancel()
            session = null
            inAsyncMode = true
            if (releasedWhileConnecting) {
                finishAsync()
            } else {
                set(DictationState.AsyncRecording(tr("ارتباط قطع شد؛ ضبط ادامه دارد", "Connection lost; still recording")))
            }
        }
    }

    private fun recordedMs() = recordedBytes * 1000 / BYTES_PER_SECOND

    private fun maxTries() = maxOf(MAX_RETRIES, ports.linkWays())
    private fun stallMs() = session?.stallMs ?: STALL_MS

    /**
     * While recording, checks every second that the server still hears the audio: it says nothing for [stallMs], or
     * what it says stays far behind the microphone and does not gain on it (a link that lets a little sound through now
     * and then answered often enough to look alive; owner, 28 Dec 2026).
     */
    private fun watchStall(op: String) {
        ports.postDelayed(STALL_CHECK_MS) {
            if (op != operationId || phase !is DictationState.Recording || inAsyncMode) return@postDelayed
            if (session?.onDevice == false && hasStalled()) onStall()
            if (op == operationId && phase is DictationState.Recording && !inAsyncMode && session?.onDevice == false) watchStall(op) else watchedOp = ""
        }
    }

    /** Packets answer later than a live socket, so they may be further behind. */
    private fun lagLimitMs() = maxOf(LAGGING_HEARD_MS, stallMs())

    private fun hasStalled(): Boolean {
        val now = ports.nowMs()
        val behindMs = recordedMs() - heardMs
        // A link that is open but has said nothing yet may still be opening its own link to the recogniser, and a new
        // one is still sending what was recorded so far (31 Dec 2026: it was dropped about 3 s after it was made).
        val limit = if (linkAnswered) stallMs() else maxOf(stallMs(), FIRST_PROGRESS_MS)
        val silent = now - linkAliveAtMs > limit && behindMs > stallMs() - STALL_CHECK_MS
        return silent || (linkAnswered && behindMs > lagLimitMs() && now - gainedAtMs > stallMs())
    }

    private fun startWatch() {
        if (watchedOp == operationId || phase !is DictationState.Recording || session?.onDevice != false) return
        watchedOp = operationId
        watchStall(operationId)
    }

    /**
     * The server ended the live link while the person speaks (an error, its own end, a closed link). Only the person's
     * silence or stop ends a recording (owner, 28 Dec 2026), so it goes on over a new link, then the phone's engine,
     * then as one file at the end. False when that does not apply: nothing was recorded yet, or the link is
     * the phone's own engine.
     */
    private fun linkEnded(why: String): Boolean {
        if (phase !is DictationState.Recording || inAsyncMode || session?.onDevice != false || recordedBytes == 0L) return false
        handleConnectionFailure(java.io.IOException("the server ended the link while recording: $why"))
        return true
    }

    /**
     * The server stopped hearing while the person speaks (owner, 15 Dec 2026: «وب‌سوکت را دوباره وصل کن، نفرستاده‌ها
     * را بفرست، و اگر در ۲-۳ ثانیه نشد، آفلاین با مدل گوشی»). First a new link with all the audio; when that does
     * not answer either, the phone's engine takes the recording with all the audio; with no engine, the recording
     * goes on and is sent as one file at the end. The audio is never dropped.
     */
    private fun onStall() {
        stalls++
        report("dictation_link_stalled", "the server heard ${heardMs} ms of ${recordedMs()} ms; no answer for ${ports.nowMs() - linkAliveAtMs} ms (stall $stalls)")
        ports.linkPoor("stalled")
        keepHeard()
        val tooLongToReplay = tooLongToReplay()
        if (stalls < maxOf(2, ports.linkWays()) && !tooLongToReplay && retryCount < maxTries()) {
            retryCount++
            reopenWithReplay()
            return
        }
        if (fallBackToPhone(afterStall = true)) return
        generation++
        session?.cancel()
        session = null
        inAsyncMode = true
        set(DictationState.AsyncRecording(tr("ارتباط قطع شد؛ ضبط ادامه دارد", "Connection lost; still recording")))
    }

    /** A new live link that gets everything recorded so far; its transcript starts over. */
    /** [warm]: with [WARM_MS] of the sound heard before; not for a recogniser that tells no times. */
    private fun reopenWithReplay(warm: Boolean = true) {
        session?.cancel()
        keepHeard()
        stable.restarted(ports.nowMs()) // the words shown stay until the new link's text has caught up
        liveSessions.clear() // the live text starts over with the new link
        hasOpenedSession = false
        handedOn("link")
        val left = synchronized(audioLock) {
            linkFromMs = if (warm) warmFrom() else fromMs
            val fresh = openNewSession()
            if (fresh.onDevice) linkFromMs = fromMs
            transcript.startFrom(carried, fromMs - linkFromMs)
            // The app would now pick the server for an attempt that began on the phone: it gets no audio.
            if (staysOnPhone() && !fresh.onDevice) {
                fresh.cancel()
                true
            } else {
                session = fresh
                audioFrom(linkFromMs).forEach { fresh.sendAudio(it, it.size) }
                false
            }
        }
        if (left) return fail(onPhoneFailed(), code = "on_phone_failed")
        if (phase is DictationState.Recording) set(DictationState.Recording(stable.shown))
    }

    /** True once this dictation was tried again without hints ([retryWithoutHints]). */
    private var hintsRetried = false

    /**
     * The server refused a session that carried hints, before any text (spec ص۸). The server's error does not say why,
     * and too many merged hints is one reason it refuses (keyboard/VOICE_COMMANDS.md), so the dictation is tried once
     * more without them: while recording over a new link, after letting go as one file (that path sends no hints).
     * False when neither applies.
     */
    private fun retryWithoutHints(): Boolean {
        val recording = phase is DictationState.Recording
        val finishing = phase is DictationState.Finishing && !finishedViaAsync
        if (!recording && !finishing) return false
        hintsRetried = true
        ports.dropHints()
        report("dictation_hints_refused", "session refused with hints; trying once without them")
        if (recording) reopenWithReplay() else sendWholeAudio("session refused with hints")
        return true
    }

    private fun handleOpen() {
        if (linkOpenMs == null) linkOpenMs = ports.nowMs() - pressedAtMs
        hasOpenedSession = true
        everOpened = true
        // A replayed link gets its time from here too, not from the start of a slow connect.
        linkAliveAtMs = ports.nowMs()
        gainedAtMs = linkAliveAtMs
        startWatch()
        if (releasedWhileConnecting) finish()
    }

    /** The recogniser's and the cleanup's text as it is written: no engine tags, no stacked marks ([DictationMarks]). */
    private fun cleanText(text: String) = DictationMarks.tidy(cleanTranscript(text)).text

    /** When the user let go of the button ([DictationPorts.nowMs]); 0 while still recording. */
    private var releasedAtMs = 0L

    /** The words being rewritten, inserted as they are if the rewrite is too late. */
    private var plainText: String? = null
    private var plainOrigin = TextOrigin.SERVER

    private fun finish() {
        markReleased()
        ports.stopMic()
        val textSoFar = stable.shown.trim()
        set(DictationState.Finishing(textSoFar))
        // A link that is still far behind the microphone would make the user wait about as long again as the
        // backlog; the same recording sent as one file is much faster on such a link.
        val unsent = runCatching { session?.queuedBytes() ?: 0L }.getOrDefault(0L)
        val behindMs = if (progressSeen && session?.onDevice == false) recordedMs() - heardMs else 0L
        // Behind and silent for a moment: a stall that began just before release (review, 15 Dec 2026).
        val stalledAtRelease = behindMs > EARLY_MAX_BEHIND_MS && ports.nowMs() - linkAliveAtMs > EARLY_MAX_BEHIND_MS
        if (unsent >= LAGGING_LINK_BYTES || behindMs >= LAGGING_HEARD_MS || stalledAtRelease) {
            if (behindMs > EARLY_MAX_BEHIND_MS) report("dictation_link_behind", "the server heard ${heardMs} ms of ${recordedMs()} ms at release")
            report("dictation_link_slow", "live link ${unsent / BYTES_PER_SECOND} s behind at release; recorded ${recordedBytes / BYTES_PER_SECOND} s")
            if (session?.onDevice == false) ports.linkPoor("behind")
            sendWholeAudio("live link behind by $unsent bytes")
            return
        }
        session?.end()
        writeEarly()
        if (early == null) session?.hurry()

        // The server sends "finished" once it has turned all the audio into text. Recognition can run seconds behind
        // the microphone on a long dictation, so the wait grows with the length of the recording: stopping early
        // would send only the text heard so far to cleanup (a 90 s dictation lost a fifth of its words this way).
        // After the wait: the text that came is used; if none came but speech was recorded, the link is too slow,
        // so the whole recording is sent at once instead of giving up.
        val wait = finishWaitMs(session?.finishGraceMs ?: 1500, recordedBytes)
        awaitEnd(wait, waited = 0L)
    }

    /**
     * Gives up on the server's end after [wait]. While words have come over the network, the wait goes on up to
     * [FINISH_WAIT_CAP_MS]: sending the whole recording again doubles the work, and on 24 Nov 2026 the end came
     * 0.1 s after the usual wait (owner: «چرا دوبار داری صدا را می فرستی بک اند»).
     */
    private fun awaitEnd(wait: Long, waited: Long) {
        val gen = generation
        ports.postDelayed(wait) {
            if (gen == generation && phase is DictationState.Finishing && !finishedViaAsync) {
                val total = waited + wait
                val onPhone = session?.onDevice == true
                if (hasText() && !onPhone && total < FINISH_WAIT_CAP_MS) {
                    awaitEnd(FINISH_WAIT_CAP_MS - total, total)
                    return@postDelayed
                }
                report("dictation_finish_timeout", "no end from the server within ${total} ms; recorded ${recordedBytes / BYTES_PER_SECOND} s, text ${transcript.liveText.length} chars")
                // The server never said it had all the audio, so the text so far may stop mid-sentence. Over the
                // network the whole recording is sent instead; only on-phone recognition keeps what it has.
                // The phone's engine took over after a stall and is still decoding a long backlog: its text so far is
                // part of the recording, so the whole recording goes too (review, 15 Dec 2026).
                val partOnPhone = onPhone && (phoneTookOver || phoneFirst) && !staysOnPhone()
                if (recordedBytes >= MIN_SPEECH_BYTES && (!hasText() || !onPhone || partOnPhone)) sendWholeAudio("no end within the wait")
                else onFinished(null, completed = false)
            }
        }
    }

    /** The server closed the link normally while the last words were awaited: nothing more will come. */
    private fun handleClosed() {
        if (linkEnded("closed")) return
        if (phase !is DictationState.Finishing || finishedViaAsync) return
        if (!hasText() && recordedBytes >= MIN_SPEECH_BYTES) sendWholeAudio("link closed with no text")
        else onFinished(null, completed = false)
    }

    // Final words plus the not-yet-final ones: what the user saw on screen when stopping.
    private fun hasText() = transcript.hasNew

    /** The dictation in progress has no text yet (the bubble reads a slow second tap as a double tap then). */
    fun heardNothing(): Boolean = !hasText() && stable.shown.isBlank() // a new link starts over, but its words were heard

    /** Leaves the live link (whatever it still sends is ignored) and sends the recorded audio as one file. */
    private fun sendWholeAudio(why: String) {
        if (staysOnPhone()) {
            // No silent change from the phone to the server: the attempt ends with the text it has, or says it failed.
            if (!hasText() && stable.shown.isBlank()) return fail(onPhoneFailed(), code = "on_phone_failed")
            session?.cancel()
            return onFinished(null, completed = false)
        }
        AppLog.d("dictation", "sending the whole audio: $why (op ${operationId.takeLast(8)})")
        fileWhy = why
        keepHeard()
        handedOn("file")
        generation++
        session?.cancel()
        session = null
        finishedViaAsync = true
        sendBufferedAudio()
    }

    /** Finish in async mode: stop mic, collect all buffered audio, send for batch transcription. */
    private fun finishAsync() {
        markReleased()
        ports.stopMic()
        sendBufferedAudio()
    }

    private fun sendBufferedAudio() {
        val audio = collectAsyncAudio()
        if (audio.isEmpty()) {
            discardSpool().also { fail(tr("صدایی ضبط نشد", "Nothing was recorded"), code = "nothing_recorded") }
            return
        }
        set(DictationState.Finishing(SENDING_AUDIO))
        val op = operationId
        ports.transcribeAsync(audio, operationId, fromMs - warmFrom()) { result ->
            ports.post {
                // An answer for an earlier dictation (given up at its deadline) never lands in this one.
                if (op != operationId || phase !is DictationState.Finishing) return@post
                result.fold(
                    onSuccess = { text ->
                        val cleaned = cleanText(joined(text))
                        val command = if (cleaned.isEmpty() || early != null) null else commandIn(cleaned)
                        if (cleaned.isEmpty()) {
                            discardSpool().also { fail(tr("صدایی شنیده نشد", "No speech heard"), code = "no_speech") }
                        } else if (command != null) {
                            deliverCommand(command)
                            set(DictationState.Idle)
                        } else if (cleanupEnabled()) {
                            plainText = cleaned
                            plainOrigin = TextOrigin.SERVER
                            ports.heard(cleaned)
                            set(DictationState.Cleaning)
                            ports.cleanup(cleaned, null) { cleanResult ->
                                val prepared = cleanResult.map { answer ->
                                    val textOut = cleanText(answer)
                                    textOut to KeptWords.sane(cleaned, textOut)
                                }
                                ports.post {
                                    if (op != operationId || phase != DictationState.Cleaning) return@post
                                    prepared.fold(
                                        onSuccess = { (textOut, enough) -> deliverCleaned(cleaned, TextOrigin.SERVER, textOut, enough) },
                                        onFailure = {
                                            deliver(cleaned, TextOrigin.SERVER)
                                            fail(UserErrors.text(it, tr("بازنویسی نشد و متن خام درج شد", "Cleanup failed; the raw text was inserted")), code = UserErrors.code(it), retry = false, written = true)
                                        },
                                    )
                                }
                            }
                        } else {
                            // The whole audio went to the server, whatever engine the live links used.
                            deliver(cleaned, TextOrigin.SERVER)
                            set(DictationState.Idle)
                        }
                    },
                    onFailure = { error ->
                        val seen = cleanText(stable.shown.trim())
                        if (seen.isNotEmpty()) {
                            // The live link had already shown some words: insert them rather than nothing. The audio
                            // file stays, so the full text can still come later.
                            if (early != null) Unit else if (cancelPending) hold(seen, liveOrigin()) else ports.commit(seen, liveOrigin())
                            fail(tr("ارتباط کند بود؛ شاید آخر متن جا افتاده باشد", "The connection was slow; the end may be missing"), code = "slow_end", retry = false, written = true)
                        } else if (error is ApiException && error.code == 402) {
                            // Refused for no credit, as the live link's insufficient_quota (review, 1 Dec, finding 5).
                            fail(DictationState.NO_CREDIT_TEXT, noCredit = true)
                        } else if (!everOpened && !onPhoneAttempt && !ports.online()) {
                            fail(NoInternet.needsModel(), code = "no_internet")
                        } else {
                            fail(UserErrors.text(error, tr("ارسال صدا نشد", "Sending the audio failed")), code = UserErrors.code(error))
                        }
                    },
                )
            }
        }
    }

    /** Concatenate all buffered PCM chunks into a single byte array. */
    private fun collectAsyncAudio(): ByteArray {
        synchronized(audioLock) {
            val rest = audioFrom(warmFrom())
            val result = ByteArray(rest.sumOf { it.size })
            var offset = 0
            for (chunk in rest) {
                chunk.copyInto(result, offset)
                offset += chunk.size
            }
            asyncAudioBuffer.clear()
            return result
        }
    }

    private fun handleMessage(message: ServerMessage) {
        when (message) {
            is ServerMessage.Partial, is ServerMessage.Final -> {
                val before = transcript.liveText
                transcript.apply(message)
                if (transcript.untimed) {
                    ports.timing(mapOf("joint_untimed" to true, "from_s" to fromMs / 1000))
                    if (phase is DictationState.Recording) return reopenWithReplay(warm = false)
                    if (phase is DictationState.Finishing && !finishedViaAsync) return sendWholeAudio("the recogniser tells no times")
                    return
                }
                if (transcript.liveText != before) {
                    textAtMs = ports.nowMs()
                    endEar?.ending = EndOfSpeech.endingOf(transcript.liveText)
                }
                stable.offer(transcript.liveText, message is ServerMessage.Partial, ports.nowMs())
                showLive()
            }
            is ServerMessage.Finished -> if (!linkEnded("finished")) onFinished(message.taskUid, completed = true)
            is ServerMessage.Error -> {
                // No credit is the server answering as it should, not a server error (MIRZA-QALAM-16).
                if (!message.noCredit) report("dictation_server_error", message.detail)
                // If Soniox reports 408 / timeout or closes, never lose whatever text was already recognized
                val raw = stable.shown.trim()
                if (!message.noCredit && raw.isEmpty() && ports.hintsSent() && !hintsRetried && retryWithoutHints()) return
                if (!message.noCredit && linkEnded("error")) return
                if (raw.isNotEmpty()) {
                    ports.stopMic()
                    // After a new link the words shown may be the lost link's, part of the recording only: its audio
                    // stays for a later try, as at [cancel].
                    val partOnly = retryCount > 0 || stalls > 0
                    val onPhone = partOnly && synchronized(audioLock) { spool != null }
                    if (partOnly) keepSpool()
                    deliver(raw, liveOrigin(), keepAudio = partOnly)
                    if (partOnly) handOnKeptAudio(onPhone)
                    set(DictationState.Idle)
                } else if (message.noCredit) {
                    fail(DictationState.NO_CREDIT_TEXT, noCredit = true)
                } else {
                    fail(UserErrors.text(ApiException(0, message.detail), tr("دیکته انجام نشد", "Dictation failed")), code = UserErrors.code(ApiException(0, message.code ?: "error")))
                }
            }
            is ServerMessage.Session -> {
                sessionNotice(message, PaidFrom.last)?.let { ports.notice(it) }
                PaidFrom.seen(message)
            }
            is ServerMessage.Progress -> {
                heardMs = maxOf(fromMs, linkFromMs + message.receivedMs)
                linkAliveAtMs = ports.nowMs()
                val behindMs = recordedMs() - heardMs
                val keepsUp = behindMs <= lagLimitMs()
                if (keepsUp || behindMs <= leastBehindMs - LAG_GAIN_MS) {
                    leastBehindMs = if (keepsUp) Long.MAX_VALUE else behindMs // a later hiccup is measured afresh
                    gainedAtMs = linkAliveAtMs
                }
                if (stable.tick(linkAliveAtMs)) showLive()
                progressSeen = true
                linkAnswered = true
                startWatch()
            }
            ServerMessage.Unknown -> Unit
        }
    }

    /**
     * The live link ended. [completed]: the recogniser said it had all the audio ([ServerMessage.Finished]). Only then,
     * with every word final and after the person's own stop, may the text be a voice command; a closed link or a
     * timeout keeps what it heard as text only, because it may be the start of a longer sentence (review 2, finding 1).
     */
    private fun onFinished(taskUid: String?, completed: Boolean) {
        generation++ // the socket is done; later close/failure callbacks are irrelevant
        session = null
        val nothingWritten = phoneFirst && early == null
        if (phase !is DictationState.Finishing && phase !is DictationState.Recording) return
        markReleased()
        ports.stopMic()
        // The recogniser's end: its text is written, shorter or not. Any other end keeps the words shown.
        val raw = cleanText((if (!completed) stable.shown else if (transcript.hasNew) transcript.liveText else joined("")).trim())
        if (raw.isEmpty()) {
            discardSpool().also { fail(tr("صدایی شنیده نشد", "No speech heard"), code = "no_speech") }
            return
        }
        // A command is a final transcript with no unresolved tail: the end does not make a partial final (review 3, finding 4).
        // Never once the live text is written as text ([writeEarly]).
        val command = if (completed && transcript.partial.isBlank() && early == null) commandIn(raw) else null
        if (command != null) {
            deliverCommand(command)
            set(DictationState.Idle)
            return
        }
        if (!cleanupEnabled()) {
            deliver(raw, liveOrigin())
            set(DictationState.Idle)
            return
        }
        plainText = raw
        plainOrigin = liveOrigin()
        ports.heard(raw)
        set(DictationState.Cleaning)
        val finishedAt = ports.nowMs()
        val op = operationId
        // The server keeps the tidied parts of one link only: with words of an earlier link the whole text is tidied.
        // The phone's words were there at the stop: the person never waits for the tidy step as long as the network may take.
        if (nothingWritten) ports.postDelayed(RemoteFlags.number(RemoteFlags.BETTER_TEXT_MS).toLong() * 2) {
            if (op != operationId || phase != DictationState.Cleaning) return@postDelayed
            Monitoring.event("dictation_cleanup_left", mapOf("operation_id" to op, "waited_ms" to ports.nowMs() - finishedAt))
            deliver(raw, liveOrigin())
            set(DictationState.Idle)
        }
        ports.cleanup(raw, taskUid.takeIf { carried.isEmpty() }) { result ->
            val prepared = result.map { answer ->
                val textOut = cleanText(answer)
                textOut to KeptWords.sane(raw, textOut)
            }
            ports.post {
                if (op != operationId || phase != DictationState.Cleaning) return@post
                val now = ports.nowMs()
                ports.timing(
                    mapOf(
                        "task_uid" to taskUid,
                        "release_to_finished_ms" to (finishedAt - releasedAtMs).takeIf { releasedAtMs > 0 },
                        "cleanup_ms" to now - finishedAt,
                        "release_to_text_ms" to (now - releasedAtMs).takeIf { releasedAtMs > 0 },
                        "release_to_first_text_ms" to ((early?.atMs ?: now) - releasedAtMs).takeIf { releasedAtMs > 0 },
                        "cleanup_ok" to prepared.isSuccess,
                        "text_length" to raw.length,
                        "server_progress" to progressSeen,
                        "link_stalls" to stalls,
                        "marks_removed" to DictationMarks.tidy(cleanTranscript(transcript.liveText.trim())).removed,
                    ),
                )
                prepared.fold(
                    onSuccess = { (textOut, enough) -> deliverCleaned(raw, liveOrigin(), textOut, enough) },
                    onFailure = {
                        // Never lose what the user said: fall back to raw text.
                        deliver(raw, liveOrigin())
                        fail(UserErrors.text(it, tr("بازنویسی نشد و متن خام درج شد", "Cleanup failed; the raw text was inserted")), code = UserErrors.code(it), retry = false, written = true)
                    },
                )
            }
        }
    }

    /** The person chose another way on after a failure (offline after no credit): the failure is over. */
    fun clearFailure() {
        if (phase is DictationState.Failed) set(DictationState.Idle)
    }

    /** [retry]: nothing was written, so «دوباره» is offered; false when the raw text was inserted or the audio is kept.
     * [written]: some text reached the field before this failure. */
    private fun fail(message: String, noCredit: Boolean = false, code: String = "", retry: Boolean = true, written: Boolean = false) {
        if (phase is DictationState.Failed) return
        // GlitchTip is for faults (MIRZA-QALAM-9): silence, no credit, signed out and no network are expected ends,
        // counted as an event only, when nothing was written. A long recording with no speech heard may be a fault.
        val seconds = recordedBytes / BYTES_PER_SECOND
        val silentLong = code == "no_speech" && seconds >= LONG_SILENCE_S
        if (!written && !silentLong && (noCredit || code in EXPECTED_FAILURES)) {
            val reason = if (noCredit) "no_credit" else code
            Monitoring.event("dictation_not_written", mapOf("reason" to reason, "recorded_s" to seconds, "operation_id" to operationId))
        } else {
            if (written && (code == "http_402" || code == "http_401")) {
                Monitoring.event("dictation_cleanup_refused", mapOf("reason" to code, "operation_id" to operationId))
            }
            report("dictation_failed", if (code == "no_speech") "$message; recorded $seconds s" else message)
        }
        reportLink(code.ifEmpty { "failed" })
        ports.stopMic()
        generation++
        session?.cancel()
        session = null
        // The audio is on the phone only if its file was opened and every piece was written (review of alpha63).
        val onPhone = synchronized(audioLock) { asyncAudioBuffer.clear(); spool != null }
        keepSpool()
        val kept = handOnKeptAudio(onPhone)
        inAsyncMode = false
        // Signed out (401): the panel's «ورود», not «دوباره» (alpha62).
        val signIn = code == "http_401"
        // The audio went to the later try (DictationRecoveryWorker): it becomes text by itself; «دوباره» would record
        // anew, so none is offered (review of alpha62, finding 1).
        // Only when the audio file really is on the phone; a spool that failed to open or write keeps nothing.
        if (kept && onPhone && !noCredit && !signIn) return set(DictationState.Failed(AUDIO_KEPT_TEXT, code = code))
        set(DictationState.Failed(message, noCredit, signIn = signIn,
            action = if (retry && !noCredit && !signIn) DictationState.FailAction.RETRY else DictationState.FailAction.NONE, code = code))
    }

    /** Speech that did not become text stays on the phone; ask for a later try (once per dictation). */
    /** True when the audio was handed on for a later try now. */
    private fun handOnKeptAudio(onPhone: Boolean): Boolean {
        // Only audio whose file really is on the phone (review of alpha64): otherwise nothing could be tried later.
        if (!onPhone || audioDone || !mayKeepAudio() || recordedBytes < MIN_SPEECH_BYTES) return false
        audioDone = true
        runCatching { onAudioKept() }
        return true
    }

    /** Plain Persian for the user: what happened and what to do, never a code ([UserErrors]). */
    private fun errorText(error: Throwable): String = UserErrors.text(error)

    companion object {
        /** Progress shown as the live text of [DictationState.Finishing] while no word has come yet. */
        val CONNECTING_AFTER_RELEASE: String get() = tr("در حال اتصال…", "Connecting…")
        /** The audio is kept on the phone and becomes text by itself once there is internet (no «دوباره»). */
        val AUDIO_KEPT_TEXT: String get() = tr("صدا نگه داشته شد؛ وقتی اینترنت برگشت، متن نوشته می‌شود", "The audio is kept; it becomes text once the internet is back")
        val SENDING_AUDIO: String get() = tr("در حال ارسال صدا…", "Sending audio…")

        /** Connection failures allowed in total before the recording is sent for batch transcription. */
        private val EXPECTED_FAILURES = setOf("no_speech", "nothing_recorded", "no_internet", "http_401", "http_402")
        const val MAX_RETRIES = 3
        /** «صدایی شنیده نشد» after this much audio is reported: the microphone or the recogniser may be at fault. */
        private const val LONG_SILENCE_S = 10L
        const val REPLAY_LIMIT_BYTES = 4L * 1024 * 1024
        /** Half a second of 16 kHz mono 16-bit audio: less than that holds no words. */
        const val MIN_SPEECH_BYTES = 16_000L
        /** 16 kHz mono 16-bit audio. */
        const val BYTES_PER_SECOND = 32_000L
        /** After letting go before the live link opened: how long it may still take before the file is sent. */
        const val OPEN_AFTER_RELEASE_MS = 2_000L
        /** A live link with more than this still unsent at release is left for the one-file send. */
        const val LAGGING_LINK_BYTES = BYTES_PER_SECOND
        /** The server heard this much less than was recorded at release: the recording goes as one file. */
        const val LAGGING_HEARD_MS = 3_000L
        /** The live text is written at release only when the server heard all but this much, this recently. */
        const val EARLY_MAX_BEHIND_MS = 1_500L
        /** No progress from the server for this long while recording: the link is stalled. */
        val STALL_MS: Long get() = RemoteFlags.number(RemoteFlags.LINK_STALL_MS).toLong()
        /** How much of the sound heard before a new link gets again ([TranscriptAccumulator.startFrom]). */
        const val WARM_MS = 3_000L
        const val STALL_CHECK_MS = 1_000L
        /** The first link is open but never said it hears anything: this long, then it is stalled. */
        val FIRST_PROGRESS_MS: Long get() = RemoteFlags.number(RemoteFlags.LINK_FIRST_MS).toLong()
        /** A link far behind the microphone gains on it when it is this much less behind than before. */
        const val LAG_GAIN_MS = 1_000L
        /** Longest wait for text after letting go of a short dictation; longer ones get half their length on top. */
        val ANSWER_DEADLINE_MS: Long get() = RemoteFlags.number(RemoteFlags.ANSWER_WAIT_MS).toLong()

        /** The wait limit after letting go: [ANSWER_DEADLINE_MS] plus half the recorded length. */
        /** How long a cancel of the wait can be taken back (owner, 21 Nov). */
        const val UNDO_MS = 1_000L
        /** A tap this soon after silence ended the recording is not a cancel ([cancelProcessing]). */
        const val SILENCE_END_TAP_MS = 1_000L
        /** Silence does not end a recording whose live text changed less than this ago ([endBySilence]). */
        const val TEXT_QUIET_MS = 1_000L
        /** How much later than the voice its words come. */
        const val TEXT_LAG_MS = 1_000L
        val WORDS_QUIET_END_MS: Long get() = RemoteFlags.number(RemoteFlags.WORDS_QUIET_MS).toLong()
        /** A new recording within this of a silence end is counted (`restart_after_silence_end_ms`). */
        const val RESTART_WATCH_MS = 10_000L

        fun answerDeadlineMs(recordedBytes: Long): Long = ANSWER_DEADLINE_MS + recordedBytes * 1000 / BYTES_PER_SECOND / 2
        /** How often the deadline is checked. */
        const val DEADLINE_CHECK_MS = 5_000L
        /** An answer slower than this is reported, so slow dictations are seen without the user telling. */
        const val SLOW_ANSWER_MS = 8_000L
        /** Longest wait for the server's end after the user stops, however long the dictation. */
        val FINISH_WAIT_CAP_MS: Long get() =
            minOf(RemoteFlags.number(RemoteFlags.FINISH_WAIT_MS).toLong(), ANSWER_DEADLINE_MS - FALLBACK_MS)
        /** Kept free before [ANSWER_DEADLINE_MS], whatever the server's numbers say: the recording is sent again in it. */
        const val FALLBACK_MS = 15_000L

        /**
         * How long to wait for the server's end after the user stops: the session's grace, plus half the recorded
         * length (recognition lag grows with length), never past [FINISH_WAIT_CAP_MS] unless the grace itself is
         * longer (on-phone recognition). A healthy link ends well before this; the wait only matters when it lags.
         */
        fun finishWaitMs(graceMs: Long, recordedBytes: Long): Long {
            val recordedMs = recordedBytes * 1000 / BYTES_PER_SECOND
            return (graceMs + recordedMs / 2).coerceAtMost(maxOf(graceMs, FINISH_WAIT_CAP_MS))
        }
    }
}

/**
 * How the last dictation of this app run was paid ("subscription" or "coin"), so the user is told where a dictation
 * is paid from on the first one and whenever it changes, not on every dictation.
 */
object PaidFrom {
    @Volatile
    var last: String? = null
        private set

    fun seen(message: ServerMessage.Session) {
        if (message.billing == "subscription" || message.reason == "no_seconds") last = message.billing
    }
}

/**
 * What the user is told about how a dictation is paid, or null to say nothing:
 * - the session limit, always (two dictations already use the package);
 * - on the first dictation and when it changes: from the package (with the time left), or from coins because there
 *   is no package left. Other coin sessions (the finance service did not answer, an earlier link of the same
 *   dictation) say nothing: the user has not learned anything true from them.
 */
fun sessionNotice(message: ServerMessage.Session, lastPaidFrom: String?): String? = when {
    message.billing != "subscription" && message.reason == "session_limit" ->
        tr("دو دیکته‌ی هم‌زمان از اشتراک شما در حال اجراست. این دیکته از سکه‌ها کم می‌شود.", "Two dictations already use your subscription. This one uses coins.")
    // Owner, 15 Dec 2026: the minutes ran out with no warning. Each dictation says so in its last ten minutes.
    message.billing == "subscription" && (message.secondsLeft ?: Long.MAX_VALUE) in 1..GiftStatus.LOW_SECONDS -> {
        val left = message.secondsLeft!!.let { if (it >= 60) hoursLeftText(it) else tr("کمتر از یک دقیقه", "less than a minute") }
        tr("از بسته‌ی دیکته‌ی شما فقط $left مانده؛ بعد از آن دیکته‌ی آنلاین از سکه‌ها کم می‌شود.", "Only $left of your dictation package is left; after that online dictation uses coins.")
    }
    message.billing == lastPaidFrom -> null
    message.billing == "subscription" -> {
        val left = message.secondsLeft?.takeIf { it >= 60 }?.let { tr("؛ ${hoursLeftText(it)} مانده", "; ${hoursLeftText(it)} left") }.orEmpty()
        tr("این دیکته از بسته‌ی دیکته‌ی شما کم می‌شود$left.", "This dictation uses your dictation package$left.")
    }
    message.reason == "no_seconds" ->
        tr("دقیقه‌ای در بسته‌ی دیکته‌ی شما نمانده؛ دیکته‌ی آنلاین از سکه‌های شما کم می‌شود.", "No minutes are left in your dictation package; online dictation uses your coins.")
    else -> null
}

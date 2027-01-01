package app.getmirza.qalam

import app.getmirza.dictation.R
import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors

/**
 * Persian keyboard with a tap-to-toggle dictation key: the voice panel below, as Android's keyboard. Each app declares
 * its keyboard as `app.getmirza.qalam.FlowKeyboardService` (Qalam: a subclass of this; the Mirza keyboard: a subclass of
 * the full keyboard), so the keyboard's id stays the same across updates and Android keeps it enabled (owner, 27 Nov).
 */
open class VoiceKeyboardService : InputMethodService() {
    private val voice = VoicePanel(this)

    override fun onCreate() { super.onCreate(); voice.onCreate() }
    override fun onDestroy() { voice.onDestroy(); super.onDestroy() }
    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        voice.onStartInputView(restarting)
        QualityHub.telemetry?.inputStarted(voice.keepsNothing() || !QualityFieldGate.safeText(info?.inputType, info?.hintText), lang = "unknown")
    }
    override fun onFinishInputView(finishingInput: Boolean) {
        voice.onFinishInputView()
        QualityHub.telemetry?.inputEnded()
        super.onFinishInputView(finishingInput)
    }
    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }
    override fun onEvaluateFullscreenMode(): Boolean = false
    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        voice.configureWindow(win)
    }
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        voice.computeInsets(outInsets)
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Day/night flipped while the keyboard exists: rebuild with the new palette.
        setInputView(onCreateInputView())
    }
    override fun onCreateInputView(): View = voice.createView()

    companion object {
        /** Opens the app's settings page (the keyboard app's account and settings page answers it). */
        const val ACTION_SETTINGS = VoicePanel.ACTION_SETTINGS
    }
}

/**
 * The dictation panel of Mirza's keyboard, for any keyboard service that shows it: [VoiceKeyboardService] (voice only)
 * and the full keyboard (keys and voice), which passes [onShowKeys] to put a keyboard button in the panel.
 * [rebuild] replaces the panel's view after a change the service cannot see (the first unlock).
 */
class VoicePanel(
    private val ims: InputMethodService,
    private val onShowKeys: (() -> Unit)? = null,
    private val rebuild: () -> Unit = { ims.setInputView(ims.onCreateInputView()) },
) : ContextWrapper(ims) {
    /**
     * Runs before the panel writes into the field (live text, a result, its delete keys). The full keyboard uses it to
     * end its own records of what the person typed (review R4); the voice keyboard leaves it empty.
     */
    var beforeWrite: () -> Unit = {}

    /**
     * Rewrites a result decoded on the phone before it is written: such text skips the server cleanup. Called only
     * for a result whose [TextOrigin.onDevice] is true, with the language of the model that decoded it. The full
     * keyboard puts its Persian writing rules here (plan WP A4); the voice keyboard leaves the text as it is.
     */
    var offlineText: (text: String, modelLanguage: String?) -> String = { text, _ -> text }

    /** Called right after a result decoded on the phone was written into the field (what [offlineText] gave). */
    var offlineWritten: () -> Unit = {}
    /** Called with each dictation's text right after it is written (the full keyboard's «آمار من», spec م۹). */
    var dictationWritten: (String) -> Unit = {}
    /** Called with the words that took the place of a dictation's first text in the field (later words, the tidied text). */
    var dictationReplaced: (String) -> Unit = {}
    /** Around the space key of the voice screen: the full keyboard watches where the app leaves the caret. */
    var aroundSpace: (write: () -> Unit) -> Unit = { it() }
    /** Non-blocking store rating offer shown in the fixed status slot when idle after a clean win. */
    class RatingOffer(
        val text: String,
        val rateLabel: String,
        val laterLabel: String,
        val onRate: () -> Unit,
        val onLater: () -> Unit,
        val onShown: () -> Unit,
    )
    var ratingOffer: (() -> RatingOffer?)? = null
    /** Called when dictation fails or is cancelled by the user (local rating-prompt cooldown). */
    var onDictationFriction: (() -> Unit)? = null
    /** Called when a dictation failed (not for a cancel, a missing sign-in or no credit: the person knows why). */
    var onDictationFailed: (() -> Unit)? = null
    /** Called when backspace is pressed on the voice panel (local immediate-edit check). */
    var onVoiceDelete: (() -> Unit)? = null
    /** Voice commands (spec ص۷, keyboard/VOICE_COMMANDS.md): the full keyboard turns them on; the voice keyboard does not. */
    var voiceCommands = false
        get() = field && RemoteFlags.on(RemoteFlags.VOICE_COMMANDS)

    /**
     * The full keyboard's voice screen (owner, 27 Nov, second message). Normal state: «⋯» at the top right, the keyboard
     * key at the top left, then settings, the microphone and delete; nothing else. «⋯» opens the tools between the two
     * top keys and a row with space and Enter at the bottom; the room of both is always kept, so nothing moves.
     * [enter] does what the keys' Enter does in this field; [enterIcon] is the picture the keys' Enter shows for it now
     * (null: the plain arrow). Null (the voice keyboard): its own layout, as before.
     */
    class KeysRow(val enter: () -> Unit, val enterIcon: () -> Drawable?)
    var keysRow: KeysRow? = null
    private var enterKey: ImageView? = null

    /**
     * The full keyboard reviews an English translation of this transcript before writing either version. False: the
     * review cannot show, and the transcript is written here as a normal dictation ([writeUnreviewed]).
     */
    var reviewEnglishTranscript: ((String) -> Boolean)? = null

    /** The transcript now in review came from the model on the phone: written unreviewed, it is offline text. */
    private var reviewOnDevice = false

    private var englishOn = false
    private var englishButton: TextView? = null
    /** The full keyboard's language key, left of space; null in the voice keyboard. */
    private var languageKey: ImageView? = null
    @Volatile private var englishRecordSession: Int? = null
    private fun englishActive() = englishOn && !keepsNothing()

    /**
     * Words the person typed, most useful first, sent to the speech recogniser as hints (spec ص۸). Read on a worker
     * thread; null (the voice keyboard) sends none.
     */
    var typedWords: (() -> List<String>)? = null

    /**
     * The full keyboard's private mode as it applies to this field (spec ا۱): the person's switch, or a field that asks
     * for it (a password, no-learning, a one-time code). The one rule for what the panel keeps or sends: no hints, no
     * vocabulary read, no recent dictations while it is on (review 1, finding 5).
     */
    var privateNow: () -> Boolean = { false }

    /**
     * True in a field whose text must not shape what goes to a server: a password, a one-time code, a card, an IBAN, a
     * phone or an e-mail field, as the full keyboard classifies fields (`FieldContext.sensitive`; review 3, finding 5).
     * No hints are sent there.
     */
    var sensitiveField: () -> Boolean = { false }

    /** Changes when the personal dictionary changed outside this keyboard (the words page): words are read again. */
    var typedWordsVersion: () -> Int = { 0 }

    /** The saved vocabulary on the server, null when unknown. Blocking; tests replace it. */
    var savedVocabulary: () -> List<String>? = { if (api.auth.isSignedIn) api.vocabularyTerms() else null }

    /** Opens a dictation's link to the recogniser; tests replace it (no network). */
    var openLink: (listener: RealtimeListener, languages: List<String>, attemptId: String, terms: () -> List<String>) -> RealtimeSession =
        { listener, languages, attemptId, terms ->
            // The dictation's cleanup has no rewrite style: the server cleans it when the person's cleanup is on.
            DictationEngines.open(this, prefs, api, listener, MicRecorder.SAMPLE_RATE, languages, attemptId, terms,
                cleanup = englishRecordSession == null && prefs.cleanupEnabled,
                phoneFirst = keysRow != null && englishRecordSession == null, onPhoneFirst = { event, noCredit ->
                    val allowed = usageAllowed() // of this dictation, not of one that starts before the post runs
                    main.post { phoneFirstEnded(event.takeIf { allowed }, noCredit) }
                })
        }

    private fun phoneFirstEnded(event: Map<String, Any?>?, noCredit: Boolean) {
        if (event != null) Monitoring.event("dictation_phone_first", event)
        // Said once in each run of the keyboard: the phone writes on for free, so nothing has failed (owner, 30 Dec 2026).
        if (!noCredit || noCreditTold) return
        noCreditTold = true
        Snack.show(this, tr("زمان آنلاین شما تمام شده است. دیکته با مدل رایگان روی گوشی نوشته شد.", "Your online time is used up. The free model on the phone wrote this dictation."), long = true)
    }

    /** Where the hints are read; tests run it in place. */
    var background: (Runnable) -> Unit = { io.execute(it) }

    @Volatile private var hints: List<String> = emptyList()
    @Volatile private var localWordsVersion = 0
    @Volatile private var localWordsRead = false
    @Volatile private var savedReadAt = 0L
    /**
     * True while no hint may be read or sent: private mode, a private or sensitive field, or no field. Set on the main
     * thread at every privacy transition ([privacyChanged]); read by the worker and by the link as it opens.
     */
    @Volatile private var hintsOff = true
    /** Goes up each time hints stop being allowed: hint work queued before it is dropped (review 3, finding 5). */
    @Volatile private var privacyEpoch = 0
    /** Guards the fields below: one publication at a time (review 2, finding 5). */
    private val hintLock = Any()
    private var localWords: List<String>? = null
    private var savedTerms: List<String>? = null
    /**
     * Hint reads in the order they were queued, and the newest queued read of the dictionary and of the saved
     * vocabulary. Only the newest publishes: an older read never does, also when the newer one failed (review 3,
     * finding 6; review 4, D).
     */
    private var hintReads = 0
    private var newestWordsRead = 0
    private var newestSavedRead = 0
    /** Hint reads queued or running now (tests wait for none). */
    private val hintReadsOpen = java.util.concurrent.atomic.AtomicInteger()
    /** Goes up with each word learned or forgotten here; a read started before it does not undo that change. */
    private var hintGeneration = 0
    /** Words learned (true) or forgotten (false) here, with the generation each made; replayed over a newer read. */
    private val hintEdits = ArrayDeque<Triple<Int, String, Boolean>>()
    /** The server refused this dictation's session with hints: the retry sends none (review 1, finding 6). */
    private var hintsDropped = false
    private var lastSessionHints = false

    /** The input session: goes up at every input start or finish; a command and its undo stay in their own (review 1). */
    private var editorSession = 0
    /** The input session where the running dictation's recording began: its command writes only there (review 3, finding 2). */
    private var recordSession = -1

    private val commands by lazy {
        VoiceCommandRunner(field = ::commandField, postDelayed = { ms, block -> main.postDelayed(block, ms) }, changed = { render(controller.shown) })
    }

    /**
     * The host keyboard's clipboard page (owner, 31 Dec 2026: one clipboard in both modes): when set, the clipboard
     * button opens it, and this screen keeps no history and draws no list of its own, so the host's one store and its
     * privacy gate are the only writer. The full keyboard sets it before [onCreate].
     */
    var openKeysClipboard: (() -> Unit)? = null
    private val currentInputConnection get() = ims.currentInputConnection.also { if (it != null) beforeWrite() }
    private val currentInputEditorInfo get() = ims.currentInputEditorInfo
    private val main = Handler(Looper.getMainLooper())
    // Parallel: an upload given up at its deadline must not hold up the next dictation.
    private val io = Executors.newCachedThreadPool()
    private var developerAsked = false
    private var deviceAsked: String? = null
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var controller: DictationController
    private var mic: MicRecorder? = null

    private var statusView: TextView? = null
    /** The line under the microphone: why this wait is unusual ([WaitReason]); its room is always kept. */
    private var waitView: TextView? = null
    /** This keyboard session chose the free offline model after the online time ran out ([WaitReason.NO_CREDIT]). */
    private var offlineAfterNoCredit = false
    /** The connecting or sending step being timed for [WaitReason.SLOW_LINK], and since when. */
    private var slowStep: String? = null
    private var slowSince = 0L
    private var micButton: ImageView? = null
    private var theme = KeyboardTheme.LIGHT
    private var keyboardRoot: View? = null

    // Top bar (owner, 21 Nov): a panel opens over the dictation area, which keeps its size so the keyboard never jumps.
    private var openPanel: KeyboardTools.Panel? = null
    /** «همه‌ی دیکته‌ها» was tapped: the recent panel lists every kept dictation, not only the last five. */
    private var recentAll = false
    private var dictationArea: View? = null
    private var panelHost: FrameLayout? = null
    private val toolButtons = mutableMapOf<KeyboardTools.Panel, View>()
    private var languageButton: TextView? = null
    private var toolsBar: View? = null
    /** The full keyboard's space and Enter row: shown with the tools, its room always kept. */
    private var toolsRow: View? = null
    /** The tools bar is closed until the user opens it with «بیشتر»; it stays as they left it while the keyboard runs. */
    private var toolsOpen = false
    /** Delete stays at hand while a panel covers the dictation area's delete key (owner, 21 Nov). */
    private var panelBackspace: View? = null
    /**
     * Texts copied anywhere on the phone. Android lets the phone's chosen keyboard see each new copy, so while Mirza is
     * that keyboard every copy is caught, even with the keyboard hidden; kept in the app's private storage.
     */
    private var clips: List<String>
        get() = ClipHistory.list(this)
        set(value) = ClipHistory.save(this, value)
    private val clipboard by lazy { getSystemService(CLIPBOARD_SERVICE) as ClipboardManager }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { readClip() }

    /** False until the phone is unlocked once after a restart ([DirectBoot]); nothing below may run before. */
    private var ready = false

    fun onCreate() {
        if (!DirectBoot.locked(this)) setUp()
    }

    private fun setUp() {
        if (ready) return
        ready = true
        AppLanguage.applyTo(this)
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        controller = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener, attemptId: String): RealtimeSession {
                    val terms = if (hintsDropped) emptyList() else hintTerms()
                    lastSessionHints = terms.isNotEmpty()
                    val languages = if (englishRecordSession != null) listOf("fa") else detectDeviceLanguageHints(this@VoicePanel)
                    return openLink(listener, languages, attemptId, termsAtSend(terms))
                }

                override fun hintsSent() = lastSessionHints
                override fun dropHints() { hintsDropped = true }
                override fun runCommand(command: VoiceCommand) = runVoiceCommand(command)
                // The raw text is listed before any rewrite of it: whatever the cleanup answers, it can be found again.
                override fun heard(raw: String) {
                    heardRaw = raw
                    keepInRecent(raw)
                    voiceTurn?.result()
                }

                override fun startMic(onFrame: (ByteArray, Int) -> Unit, onError: (Throwable) -> Unit): Boolean {
                    val recorder = MicRecorder(onError = onError, onFrame = onFrame)
                    mic = recorder
                    return recorder.start()
                }

                override fun stopMic() {
                    mic?.stop()
                    mic = null
                }

                override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.cleanup(raw, taskUid, prefs.cleanupMode).first }) }
                }

                /** How often the link stalled, from the dictation's timing, for its record in the developer report. */
                private var linkStalls: Int? = null

                override fun timing(data: Map<String, Any?>) {
                    (data["link_stalls"] as? Int)?.let { linkStalls = it }
                    sendTiming(data)
                }
                override fun link(data: Map<String, Any?>) {
                    val routed = if (data["path"] == "phone") data else data + mapOf("route" to api.lastWay.route, "transport" to api.lastWay.transport)
                    // A developer's test build tells the server the network and the VPN too; other builds add nothing.
                    val full = routed + DevReport.more(this@VoicePanel, prefs, data, linkStalls)
                    DevReport.record(prefs, full)
                    linkStalls = null
                    sendTiming(full)
                }
                override fun notice(message: String) = Snack.show(this@VoicePanel, message, long = true)

                override fun commit(text: String) = commit(text, TextOrigin.SERVER)

                override fun commit(text: String, origin: TextOrigin) {
                    voiceTurn?.result()
                    val english = englishRecordSession != null
                    englishRecordSession = null
                    // Offline speech gets the offline Persian rules in English mode too (V4 review 1, finding 2).
                    val written = if (origin.onDevice) offlineText(text, origin.modelLanguage) else text
                    // Never sent to the server, so «سابقه‌ی دیکته» finds it only here (owner, 4 Dec); before the review too.
                    if (origin.onDevice) keepOffline(written, text)
                    if (english && englishActive() && !attemptProtected()) {
                        // Kept before the review: whatever happens to the review, the dictation is not lost (principle 3).
                        keepInRecent(written)
                        reviewOnDevice = origin.onDevice
                        if (reviewEnglishTranscript?.invoke(written) != true) writeUnreviewed(written)
                        return
                    }
                    // Kept only ([dropLive]) or no place found for it: nothing was written, so nothing is noted.
                    if (insertDictation(written) && origin.onDevice) offlineWritten()
                }

                /** Words of the phone's engine get the offline Persian rules here as in [commit]. */
                private fun asWritten(text: String, origin: TextOrigin) = if (origin.onDevice) offlineText(text, origin.modelLanguage) else text
                override fun writeEarly(text: String, origin: TextOrigin) = writeLiveEarly(asWritten(text, origin))
                override fun growEarly(text: String, origin: TextOrigin) = growLiveEarly(asWritten(text, origin))
                override fun releaseEarly() = letGoEarly()
                override fun earlyStays(text: String, origin: TextOrigin) { if (origin.onDevice) keepOffline(asWritten(text, origin), text) }
                override fun replaceEarly(text: String, origin: TextOrigin): Boolean {
                    val written = asWritten(text, origin)
                    if (origin.onDevice) keepOffline(written, text)
                    return replaceLiveEarly(written).also { if (it && origin.onDevice) offlineWritten() }
                }

                override fun post(block: () -> Unit) {
                    main.post(block)
                }

                override fun postDelayed(delayMs: Long, block: () -> Unit) {
                    main.postDelayed(block, delayMs)
                }

                override fun onPhoneByChoice() = prefs.useOfflineModel
                override fun openOnPhone(listener: RealtimeListener): RealtimeSession? = DictationEngines.openOnPhone(this@VoicePanel, listener)
                override fun online() = DictationEngines.serverUsable(this@VoicePanel)

                override fun linkPoor(why: String) = api.livePoor(why)
                override fun linkWays() = api.wayCount

                override fun transcribeAsync(audio: ByteArray, attemptId: String, warmMs: Long, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.transcribeWhole(audio, maxWaitMs = BATCH_WAIT_MS, attemptId = attemptId, warmMs = warmMs) { own -> DictationEngines.phoneText(this@VoicePanel, own)?.let { (text, language) -> offlineText(text, language) } } }) }
                }
            },
            cleanupEnabled = { englishRecordSession == null && prefs.cleanupEnabled && !DictationEngines.lastWasOffline },
            onState = ::render,
            spoolStore = DictationRecovery.spoolStore(this),
            // Speech that did not become text now: sent again by itself once there is internet.
            onAudioKept = { DictationRecoveryWorker.enqueue(this) },
            matchCommand = ::commandFor,
            // Private mode or a sensitive field when recording starts: no audio on the disk, no later try (C2 review 2).
            protectedNow = ::keepsNothing,
            // Live text that is or may become a command stays in the panel ([showLiveInField]): it is not written early.
            mayBeCommand = { voiceCommands && !liveInField && englishRecordSession == null && VoiceCommands.couldBe(it) },
        )
        if (openKeysClipboard == null) runCatching { clipboard.addPrimaryClipChangedListener(clipListener) }
        else clips = emptyList() // copies an older build kept here without the keys' privacy gate go
    }

    /**
     * True while nothing may be kept or sent (C2 review 1, finding 7): private mode, a private field, or a sensitive
     * field as the full keyboard classifies it (an IBAN, a code labelled only «کد», a card, a phone, an e-mail).
     */
    fun keepsNothing(): Boolean = sensitive() || sensitiveField()

    /**
     * The dictation whose text or timing arrives now was protected when it was recorded ([DictationController.attemptProtected]):
     * what the field or the switch says by the time the text comes does not undo that (C2 review 2, finding 7).
     */
    private fun attemptProtected() = ready && controller.attemptProtected

    /** A dictation went into the field: Recent Dictations lists it, unless [keepsNothing] now or when it was recorded. */
    fun keepInRecent(text: String) {
        if (!keepsNothing() && !attemptProtected()) RecentDictations.add(this, text, heardRaw, instead = earlyListed)
    }

    /** A dictation decoded on the phone is kept for the history ([OfflineDictations]), under the gate of [keepInRecent]. */
    private fun keepOffline(text: String, raw: String) {
        if (!keepsNothing() && !attemptProtected()) OfflineDictations.add(this, text, raw)
    }

    /** The raw words of the dictation of this recording ([DictationPorts.heard]): listed in one item with its written text. */
    private var heardRaw: String? = null
    /** What this dictation wrote at release, as Recent Dictations has it: the better text takes its place there too. */
    private var earlyListed: String? = null

    /** The last dictation's final text was not written ([notWrittenNote]): shown while idle, until the next recording. */
    private var notWritten: String? = null

    /** Usage events of the voice panel: only with the usage switch on, never while [keepsNothing], never for a protected dictation. */
    fun usageAllowed(): Boolean = Monitoring.usageAllowed() && !keepsNothing() && !attemptProtected()

    /** The dictation timing record, a usage event: gated by [usageAllowed]. */
    fun sendTiming(data: Map<String, Any?>) {
        if (usageAllowed()) api.logTelemetry("dictation_timing", data)
    }

    /**
     * The command a finished dictation's raw text is, or null. A dictation whose live text is in the field is text: a
     * command never has anything of its own in the field to clear away (review 3, finding 1; see [showLiveInField]).
     */
    private fun commandFor(text: String): VoiceCommand? = if (voiceCommands && !liveInField && englishRecordSession == null) VoiceCommands.match(text) else null

    /** A recording starts: its command belongs to the input session of this moment. */
    private fun markRecordStart() {
        heardRaw = null
        earlyListed = null
        notWritten = null
        liveDropped = false
        recordCount++
        recordSession = editorSession
        englishRecordSession = editorSession.takeIf { englishActive() }
    }

    /**
     * A finished dictation that is a voice command (spec ص۷; only from [DictationController], see [commandFor]). It is
     * one checked range edit in the input session where the recording began ([VoiceCommandRunner]).
     */
    private fun runVoiceCommand(command: VoiceCommand) {
        commands.run(command, recordSession)
    }

    /**
     * The person moves on in the field (Enter, backspace, the keys): the words shown are written as they are, or, with
     * none shown yet, the answer still awaited goes to Recent Dictations only. True when a dictation was settled.
     */
    private fun settleDictation(): Boolean = controller.acceptNow() || controller.leaveField()

    /** The field has shown the live text as composing text since it was put there ([onSelectionReported]). */
    private var liveSeen = false

    /**
     * The editor reported its selection: a change the last command did not make ends its undo (review 3, finding 3).
     * [composingStart] -1 after the field had shown the live text: the app took it. While recording, the dictation ends
     * there and writes nothing (owner, 28 Nov). While the wait or the tidy goes on, the live text still in the field is
     * settled by the app and the final text takes its place; otherwise it was sent or cleared and the result goes to
     * Recent Dictations only (owner, 4 Dec).
     */
    fun onSelectionReported(start: Int, end: Int, composingStart: Int = -2) {
        if (ready && voiceCommands) commands.selectionReported(start, end)
        val hadText = lastCursor > 0
        lastCursor = end
        reportedEmpty = start == 0 && end == 0 && composingStart < 0
        if (reportedEmpty) sentWhileWaiting(hadText, "report")
        // A report never clears the live text written at release: the reports of the write itself come late, with the
        // cursor of its steps, and the better text was refused in about half of the owner's dictations (Loki, 16 Dec:
        // live_text_final dropped with the cleanup done). [replaceLiveEarly] checks the field itself at that moment.
        if (!liveInField || composingStart == -2) return
        if (composingStart >= 0) { liveSeen = true; return }
        if (!liveSeen) return
        liveSeen = false
        // While recording, during the wait and the tidy, a chat app that only settled the live text keeps it: the next
        // words or the final text take its place ([replaceLive], P0 review 1; card 117 for the recording). Gone from the
        // field, or not readable: the app sent it, so nothing goes in.
        val (holds, why) = readLive()
        if (liveTextReport(controller.state, holds) == LiveTextReport.SETTLED) { liveSettled = true; return }
        liveTaken(why)
    }

    /** The cursor of the editor's last report in this field; -1 when it has made none. */
    private var lastCursor = -1
    /** The editor's last report since the keyboard wrote says the cursor is at the start: a field emptied by a send. */
    private var reportedEmpty = false

    /** Nothing before or after the cursor. False when the app does not say. */
    private fun fieldEmpty(): Boolean {
        val ic = ims.currentInputConnection ?: return false
        return ic.getTextBeforeCursor(1, 0)?.isEmpty() == true && ic.getTextAfterCursor(1, 0).isNullOrEmpty()
    }

    /**
     * The person sent the message (the field had text and is empty now) while the last words or the tidy are awaited:
     * the wait is over at once, and nothing of it comes back into the field, whatever the field shows or answers later
     * (owner, 28 Dec 2026, in ChatGPT: «سابمیت کردم، رفته، تمام شد؛ دیگر نباید بازنویسی‌شده را پیست کند»). The text
     * stays in Recent Dictations. Live text still in the field has its own check ([onSelectionReported]).
     */
    private fun sentWhileWaiting(hadText: Boolean, how: String) {
        if (!ready || liveInField) return
        val waiting = controller.state.let { it is DictationState.Finishing || it == DictationState.Cleaning }
        if (earlyText == null && !(waiting && hadText && !liveDropped)) return
        if (!fieldEmpty()) return
        sendTiming(mapOf("sent_while_waiting" to how, "early_text" to (earlyText != null)))
        if (earlyText == null) return dropForNewInput("sent")
        // The app took the words: ending their composing now could put them back.
        earlyHeld = false
        forgetEarly("sent")
    }

    /**
     * The field still has the live text in it: in the text the app shares, or just before the cursor when it shares
     * none (owner, 16 Dec 2026: in Telegram, Bale and others the recording ended at stop with no tidy; card 117 read
     * only the shared text, and an app that shares none counted as having sent it).
     */
    private fun fieldHoldsLive(): Boolean = readLive().first

    /**
     * Reads the field once: whether it holds the live text, and if not why, for the timing record only (lengths and a
     * word, never the text).
     */
    private fun readLive(): Pair<Boolean, String> {
        val ic = currentInputConnection ?: return false to "no_connection"
        val shared = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
        val before = beforeCursor(ic)
        if (liveStillInField(shared, before, liveText)) return true to "held"
        return false to when {
            shared == null && before == null -> "not_shared"
            shared?.isEmpty() == true || before?.isEmpty() == true -> "field_empty"
            else -> "changed:shared=${shared?.length ?: -1},before=${before?.length ?: -1},live=${liveText.length}"
        }
    }

    /** The text just before the cursor, as long as the live text; null when the app does not say. */
    private fun beforeCursor(ic: android.view.inputmethod.InputConnection) =
        if (liveText.isEmpty()) null else ic.getTextBeforeCursor(liveText.length, 0)?.toString()


    /**
     * The live text in the field is no longer composing text, or may not be: the app settled it, or its input restarted
     * (review of 4 Dec). The next words take its place by reading the field ([showLiveInField]); written as composing
     * text again they would stand beside it, twice.
     */
    private var liveSettled = false

    /**
     * The app took the live text (sent, cleared, changed): timed as «taken_by_app». A recording ends here; a wait goes
     * on, and its result goes to Recent Dictations only, which the panel says once the wait is over (P0 review 2:
     * never silent).
     */
    private fun liveTaken(why: String) {
        dropLive("taken:$why")
        if (!ready) return
        if (controller.state.let { it is DictationState.Finishing || it == DictationState.Cleaning }) {
            controller.leaveField()
            notWritten = notWrittenNote(keysRow != null, !keepsNothing() && !attemptProtected())
        } else {
            controller.acceptNow(write = false, why = why)
        }
    }

    /**
     * The live text is no longer this dictation's to write: the app took it (sent, cleared), the input session changed,
     * or the field was emptied. Whatever the dictation still produces goes to Recent Dictations only ([insertDictation]),
     * and nothing more is shown in the field ([showLiveInField]). Owner, 4 Dec: «I tapped send and the text was typed again».
     */
    private fun dropLive(why: String) {
        liveInField = false
        liveSeen = false
        liveDropped = true
        dropWhy = why
    }

    /** The dictation's result must not reach the field: set by [dropLive], cleared when the next dictation starts. */
    private var liveDropped = false
    /** Why [dropLive] was called last, for the event of a better text kept out: a word and lengths, never the text. */
    private var dropWhy = ""

    /**
     * The input session changed (another field, or the same field restarted without the live text in it) while a
     * dictation runs: the words shown are the app's now, and the dictation's result goes to Recent Dictations only
     * (owner rule, 4 Dec).
     */
    private fun listening() = controller.state.let { it == DictationState.Connecting || it is DictationState.Recording || it is DictationState.AsyncRecording }

    private fun dropForNewInput(why: String) {
        val state = controller.state
        if (state is DictationState.Idle || state is DictationState.Failed) return
        dropLive(why)
        val waiting = state is DictationState.Finishing || state == DictationState.Cleaning
        if (waiting) controller.leaveField()
        // The dictation goes on and its text will be kept only: the panel says so once it is over, never silent.
        if (waiting || !controller.acceptNow(write = false, why = why)) notWritten = notWrittenNote(keysRow != null, !keepsNothing() && !attemptProtected())
    }

    /** Counts the recordings: work put off for one dictation never acts on the next ([showLiveInField]). */
    private var recordCount = 0

    /**
     * The English review of [text] could not show, or ended without the person's choice written (V4 review 1): the
     * Persian goes into the field as a normal dictation and the panel says so. It is already in Recent Dictations.
     */
    fun writeUnreviewed(text: String) {
        if (insertDictation(text, recent = false) && reviewOnDevice) offlineWritten()
        reviewOnDevice = false
        statusView?.showTail(UNREVIEWED, statusLines)
    }

    /** Writes one dictation's text into the field: the dictation insert path. Never a command. True when it was written. */
    fun insertDictation(dictated: String, recent: Boolean = true, hold: Boolean = false): Boolean {
        if (voiceCommands) commands.textWritten()
        if (recent) keepInRecent(dictated)
        val text = currentInputEditorInfo?.let { forSearchField(dictated, it.inputType, it.imeOptions) } ?: dictated
        // The app took the live text, or the input session changed: the result stays in Recent Dictations only ([dropLive]).
        if (liveDropped) return false
        val ic = currentInputConnection
        val written = if (liveInField && ic != null) {
            liveInField = false
            // A final text that is not the live text and found no place: the panel says so, never silent (P0 review 2).
            replaceLive(ic, text, hold).also {
                if (!it && text != liveText) notWritten = notWrittenNote(keysRow != null, !keepsNothing() && !attemptProtected())
            }
        } else if (hold) {
            (ic?.setComposingText(text, 1) == true).also { earlyHeld = it }
        } else {
            ic?.commitText(text, 1) == true
        }
        if (written && !keepsNothing() && !attemptProtected()) dictationWritten(text)
        if (written) {
            QualityHub.telemetry?.voiceInserted(text)
            voiceTurn?.inserted(edited = false)
        }
        TryMark.written(written && text.isNotBlank())
        FirstDictation.count(prefs, "keyboard")
        return written
    }

    /** What [writeLiveEarly] wrote, until the better text comes ([replaceLiveEarly] checks the field then). */
    private var earlyText: String? = null
    /** Why [earlyText] was given up before its better text came ([forgetEarly]), for the event; a word, never the text. */
    private var earlyGoneWhy = ""

    /** The input left the field of [earlyText]: its better text goes to Recent Dictations only, never into another field. */
    private fun forgetEarly(why: String) {
        letGoEarly()
        if (earlyText == null) return
        earlyText = null
        earlyGoneWhy = why
        controller.leaveEarly() // the wait goes on unseen: the panel is idle
    }
    /**
     * The person tapped a key that writes (the panel's space and signs here; the full keyboard tells of its keys): the
     * words written at release are theirs now, and no late word or tidied text takes their place (owner, 28 Nov and
     * 17 Dec 2026). A space the person typed must not pass for one the app added ([EarlyPlace]).
     */
    fun personTyped() = forgetEarly("typed")

    /**
     * [earlyText] is in the field as composing text (underlined): the words are still the keyboard's, from the stop
     * until the tidied text is written or given up (owner, 17 Dec 2026, as in 1.1: «the underline must stay after the
     * stop»). Nothing of the keyboard changes the words once they are let go ([letGoEarly]), but the tidied text
     * written in the same step.
     */
    private var earlyHeld = false

    /** The held words are settled as the field has them: once for each hold, however the dictation ends. */
    private fun letGoEarly() {
        if (!earlyHeld) return
        earlyHeld = false
        ims.currentInputConnection?.finishComposingText()
    }

    /** Where [earlyText] ended right after it was written (the cursor then); -1 when the app does not say. */
    private var earlyEnd = -1
    /** How often words that came after the stop took the place of [earlyText] ([growLiveEarly]), for the events. */
    private var earlyTail = 0
    /** This dictation's event of words found past what the app added ([EarlyPlace.tolerated]) was sent: one is enough. */
    private var earlyToleratedTold = false

    /** The cursor of a field with no selection, as the app shares it; -1 when it does not, or text is selected. */
    private fun cursorAt(ic: android.view.inputmethod.InputConnection): Int {
        val read = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return -1
        if (read.selectionStart != read.selectionEnd || read.selectionEnd < 0) return -1
        return read.startOffset + read.selectionEnd
    }

    /**
     * The live text goes into the field at release (owner, 14 Dec 2026), through the dictation insert path. Not in
     * English mode (its review), or when the result must not reach the field.
     */
    private fun writeLiveEarly(text: String): Boolean {
        earlyText = null
        earlyGoneWhy = ""
        earlyTail = 0
        earlyToleratedTold = false
        letGoEarly()
        if (englishRecordSession != null || liveDropped || !ready) return false
        val ic = currentInputConnection ?: return false
        val written = currentInputEditorInfo?.let { forSearchField(text, it.inputType, it.imeOptions) } ?: text
        voiceTurn?.result()
        if (!insertDictation(text, hold = true)) {
            // Nothing was written in the live text's place: the final text is kept only, as it was before.
            letGoEarly()
            dropLive("early_not_written")
            return false
        }
        earlyText = written
        earlyListed = text
        earlyEnd = cursorAt(ic)
        reportedEmpty = false
        return true
    }

    /** [earlyText], or null with the [event] that says why it is gone. */
    private fun earlyOr(event: String): String? = earlyText ?: run {
        Monitoring.event(event, mapOf("why" to if (earlyGoneWhy.isEmpty()) "no_early_text" else "no_early_text:$earlyGoneWhy"))
        null
    }

    /**
     * Words that came after the stop: [text], all the words heard so far, takes the place of [earlyText] in the field
     * and is the text to replace from now on (owner, 17 Dec 2026: the last words did not show until the end, or not at
     * all). Under the same checks as the better text ([putOverEarly]). False: the field keeps what it has.
     */
    private fun growLiveEarly(text: String): Boolean {
        val old = earlyOr("keyboard_early_tail") ?: return false
        val written = currentInputEditorInfo?.let { forSearchField(text, it.inputType, it.imeOptions) } ?: text
        if (!putOverEarly(old, written, "keyboard_early_tail", release = false)) return false
        earlyText = written
        earlyTail++
        return true
    }

    /**
     * The better [text] takes the place of [earlyText] ([putOverEarly]); the field at that moment decides, not the
     * editor's reports. False: the field keeps what it has. Either way [text] is in Recent Dictations.
     */
    private fun replaceLiveEarly(text: String): Boolean {
        keepInRecent(text)
        val old = earlyOr("keyboard_early_not_replaced") ?: return false
        earlyText = null
        val written = currentInputEditorInfo?.let { forSearchField(text, it.inputType, it.imeOptions) } ?: text
        // Written or refused, the wait is over: the words are let go, as the field has them when nothing was written.
        return putOverEarly(old, written, "keyboard_early_not_replaced", release = true).also { letGoEarly() }
    }

    /**
     * Writes [written] in the place of [old], the words of this dictation in the field, only while the field holds them
     * just before the cursor and the cursor is where they left it. A space or half-space the app put after them, or
     * another kind of space among them, does not count as a change ([EarlyPlace]; owner, 17 Dec 2026): exactly the
     * words are replaced, and what the app added stays after them. Text selected, changed or gone (sent), or a cursor
     * elsewhere: nothing is written, and [event] says why with lengths and counts, never the text.
     *
     * The words written stay composing text while they are held and not [release]d ([earlyHeld]); an app that settled
     * them by itself gets them marked again. With [release] they are settled in the same step.
     */
    private fun putOverEarly(old: String, written: String, event: String, release: Boolean): Boolean {
        fun no(why: String, shape: Map<String, Any?> = emptyMap()): Boolean {
            Monitoring.event(event, mapOf("why" to why) + shape)
            return false
        }
        val ic = currentInputConnection ?: return no("no_connection")
        if (liveDropped) return no("live_dropped:$dropWhy")
        // An app may still answer with the words it has sent.
        if (reportedEmpty) return no("sent")
        if (!ic.getSelectedText(0).isNullOrEmpty()) return no("selection")
        val before = ic.getTextBeforeCursor(EarlyPlace.readLength(old), 0)?.toString()
        val place = EarlyPlace.find(old, before)
        val cursor = cursorAt(ic)
        val delta = if (cursor >= 0 && earlyEnd >= 0) cursor - earlyEnd else null
        val shape = place.shape(delta) + ("tail" to earlyTail)
        if (!place.found) return no("text_changed", shape)
        // The cursor may be further on only by what the app added: the same words elsewhere in the text are not these.
        if (delta != null && delta != place.length - old.length + place.trailing) return no("cursor_moved", shape)
        val hold = earlyHeld && !release
        // What the app added after the words; with no cursor told it is written again with them.
        val whole = written + before!!.takeLast(place.trailing)
        ic.beginBatchEdit()
        val done = if (cursor >= 0) {
            val start = cursor - place.trailing - place.length
            val end = start + whole.length
            (ic.setComposingRegion(start, start + place.length) && ic.setComposingText(written, 1)).also {
                if (!hold) ic.finishComposingText()
                // The cursor goes back behind what the app added after the words.
                if (it && place.trailing > 0) ic.setSelection(end, end)
                if (it) earlyEnd = start + written.length
            }
        } else {
            // The app does not share its text: the words just before the cursor, checked above, are the ones replaced.
            val was = before.substring(place.start)
            earlyEnd = -1
            // Still composing, the delete would skip the words and take the text before them: they are settled first.
            ic.finishComposingText()
            // Let go, only the end that differs is deleted and written: the words before it are not taken out and typed
            // again (owner, 22 Dec 2026). Held words are written whole, so that all of them stay marked.
            val same = if (hold) 0 else was.commonPrefixWith(whole).length
            (same == was.length || ic.deleteSurroundingText(was.length - same, 0)) &&
                ((if (hold) ic.setComposingText(whole, 1) else same == whole.length || ic.commitText(whole.substring(same), 1)) ||
                    ic.commitText(was.substring(same), 1).let { false })
        }
        ic.endBatchEdit()
        if (release) earlyHeld = false
        // No cursor told, so nothing else shows where the words are: a field that did not take them as written is left
        // alone from here on (review of alpha3).
        if (done && cursor < 0 && ic.getTextBeforeCursor(whole.length, 0)?.toString() != whole) {
            forgetEarly("not_as_written")
            return no("not_as_written")
        }
        if (done && place.tolerated && !earlyToleratedTold) {
            earlyToleratedTold = true
            Monitoring.event("keyboard_early_tolerated", shape)
        }
        if (done && !keepsNothing() && !attemptProtected()) dictationReplaced(written)
        return done
    }

    /**
     * Puts the final [text] in place of the live text already in the field. The place is read from the field, not
     * taken from the composing state: a chat app settles the composing text by itself and the person moves the cursor,
     * and the final text then landed beside the live text (P0 review 1, finding 4). A field that no longer holds the
     * live text keeps what it has: nothing is replaced, and [text] is in Recent Dictations.
     */
    private fun replaceLive(ic: android.view.inputmethod.InputConnection, text: String, hold: Boolean = false): Boolean {
        val read = ic.getExtractedText(ExtractedTextRequest(), 0)
        val whole = read?.text?.toString()
        if (whole == null) {
            if (reportedEmpty && fieldEmpty()) return false // sent
            // The app does not share its text: the composing text is replaced, as before.
            return ic.setComposingText(text, 1).also { if (hold && it) earlyHeld = true else ic.finishComposingText() }
        }
        val length = liveText.length
        val at = livePlace(whole, read.selectionEnd)
        val start = read.startOffset + at
        if (at < 0 || text == liveText) {
            // [hold]: the words stay composing text, marked again where the app settled them ([earlyHeld]).
            earlyHeld = hold && at >= 0 && ic.setComposingRegion(start, start + length)
            if (!earlyHeld) ic.finishComposingText()
            return at >= 0
        }
        ic.beginBatchEdit()
        val done = ic.setComposingRegion(start, start + length) && ic.setComposingText(text, 1)
        if (hold && done) earlyHeld = true else ic.finishComposingText()
        ic.endBatchEdit()
        return done
    }

    /** Where the live text is in [whole], the app's shared text with its cursor at [cursor]; -1 when it is not there once. */
    private fun livePlace(whole: String, cursor: Int): Int {
        val length = liveText.length
        val first = whole.indexOf(liveText)
        return when {
            cursor >= length && whole.startsWith(liveText, cursor - length) -> cursor - length
            first >= 0 && first == whole.lastIndexOf(liveText) -> first
            else -> -1 // changed, cut off by the app's answer, or there twice: not a place to replace
        }
    }

    /**
     * Writes [live] as composing text in place of the live text the app settled ([liveSettled]). False when the field
     * no longer has that text in one place, or the app refuses: nothing is written then.
     */
    private fun composeOverLive(ic: android.view.inputmethod.InputConnection, live: String): Boolean {
        val read = ic.getExtractedText(ExtractedTextRequest(), 0)
        val at = read?.text?.toString()?.let { livePlace(it, read.selectionEnd) } ?: -1
        if (at < 0) {
            // An app that shares no text, or the words twice: the live text right before the cursor is the place.
            if (beforeCursor(ic) != liveText) return false
            ic.beginBatchEdit()
            // Still composing, the delete would skip it and take earlier words: it is settled first (review).
            ic.finishComposingText()
            val done = ic.deleteSurroundingText(liveText.length, 0) && ic.setComposingText(live, 1)
            ic.endBatchEdit()
            return done
        }
        val start = read!!.startOffset + at
        ic.beginBatchEdit()
        val done = ic.setComposingRegion(start, start + liveText.length) && ic.setComposingText(live, 1)
        ic.endBatchEdit()
        return done
    }

    /** Private mode or a private field: nothing from it is kept or sent (review 1, finding 5). */
    private fun sensitive() = privateNow() || inPrivateField()

    /** The current dictation turn (quality counters): one per microphone press, see [VoiceTurn]. */
    private var voiceTurn: VoiceTurn? = null

    /** The turn ends without an insert and without a cancel: end_unknown. A cancel the person made is kept as cancel. */
    private fun endVoiceTurn() {
        val turn = voiceTurn ?: return
        voiceTurn = null
        if (controller.cancelPending) turn.cancel() else turn.endUnknown()
    }

    /**
     * The person cancels a wait. The cancel is counted after the undo window ([DictationController.UNDO_MS]): an undo
     * is not a cancel. The turn is captured now, so a new dictation started meanwhile is not touched.
     */
    private fun cancelWait() {
        // The wait for the tidy of words the keyboard holds: they are settled as they are, and the tidy is kept only.
        if (controller.awaitingBetterText) {
            forgetEarly("cancelled")
            controller.leaveEarly() // also when the words were given up before: the cancel never stays on the panel
            return
        }
        val turn = voiceTurn
        if (!controller.cancelProcessing()) return // a tap just after a silence end: the stop the person meant
        if (turn != null) {
            main.postDelayed({ if (!controller.cancelPending && controller.state == DictationState.Idle) turn.cancel() }, DictationController.UNDO_MS + 100)
        }
    }

    /** The full keyboard's AI edit of this dictation opened (its review), and went back to typing. */
    fun qualityEditEnter() {
        voiceTurn?.editEnter()
    }

    fun qualityBackToTyping() {
        voiceTurn?.backToTyping()
    }

    /** An AI edit of a dictation ended without knowing what the field holds: the turn ends with no insert (end_unknown). */
    fun qualityEndUnknown() {
        val turn = voiceTurn ?: return
        voiceTurn = null
        turn.endUnknown()
    }

    /** The edited text [inserted] went into the field in place of the dictated [dictated] (Mirza's own edit surface). */
    fun qualityEdited(dictated: String, inserted: String) {
        val turn = voiceTurn ?: return
        QualityHub.telemetry?.voiceInserted(inserted)
        turn.inserted(edited = true, changePctBucket = VoiceTurn.changeBucket(dictated, inserted))
    }

    /** No hint is read or sent now: private mode, a private or sensitive field, or no field (review 3, finding 5). */
    private fun noHintsNow() = currentInputEditorInfo == null || sensitive() || sensitiveField()

    /**
     * Private mode was switched, or a field starts. When that leaves no hints allowed, it is a privacy transition: hint
     * work queued before it is dropped, and a link that opens after it sends no hints picked before it, also when
     * hints are allowed again by then (review 3, finding 5). Main thread.
     */
    fun privacyChanged() {
        // A dictation that is recording now becomes protected: the audio it already put on the disk goes.
        if (ready && keepsNothing()) controller.protect()
        // Private mode or a sensitive field: no English mode, and it stays off after (V4).
        var rerender = false
        if (keepsNothing() && englishOn) {
            englishOn = false
            rerender = true
        }
        if (keepsNothing() && ratingRow?.visibility == View.VISIBLE) {
            showRatingPrompt(null)
            rerender = true
        }
        if (rerender && ready) render(controller.shown)
        showEnglish()
        val off = noHintsNow()
        if (off) privacyEpoch++
        hintsOff = off
    }

    /** The typed-word hints for the next dictation; none in private mode or a private or sensitive field. */
    private fun hintTerms(): List<String> = if (noHintsNow()) emptyList() else hints

    /**
     * [picked] as the link sends it when it opens, on another thread and some time later: nothing when a privacy
     * transition came in between.
     */
    private fun termsAtSend(picked: List<String>): () -> List<String> {
        val epoch = privacyEpoch
        return { if (hintsOff || epoch != privacyEpoch) emptyList() else picked }
    }

    /**
     * Reads the typed words again when they changed, and the saved vocabulary at most every [HINTS_EVERY_MS], off the
     * main thread. Nothing is read in private mode or a private field. A failed read leaves the saved vocabulary
     * unknown, and then no hints are sent ([VoiceHints]); the dictation itself never waits for this.
     */
    private fun refreshHints() {
        val words = typedWords ?: return
        if (noHintsNow()) return
        val now = System.currentTimeMillis()
        val version = typedWordsVersion()
        // A word learned before the first read does not count as the dictionary read.
        val readLocal = !localWordsRead || version != localWordsVersion
        val readSaved = now - savedReadAt >= HINTS_EVERY_MS
        if (!readLocal && !readSaved) return
        if (readSaved) savedReadAt = now
        if (readLocal) localWordsVersion = version
        val (startedAt, order) = synchronized(hintLock) {
            val order = ++hintReads
            if (readLocal) newestWordsRead = order
            if (readSaved) newestSavedRead = order
            hintGeneration to order
        }
        val epoch = privacyEpoch
        // The source as it is now: a read never uses one that was set after it was queued.
        val savedSource = savedVocabulary
        // A privacy transition since this read was queued: nothing is read (or published), and the next refresh reads.
        fun dropped(): Boolean {
            if (!hintsOff && epoch == privacyEpoch) return false
            if (readLocal) localWordsRead = false
            if (readSaved) savedReadAt = 0L
            return true
        }
        hintReadsOpen.incrementAndGet()
        background(Runnable {
            try {
                if (dropped()) return@Runnable
                val read = if (!readLocal) null else runCatching(words).onFailure { AppLog.d("hints", "typed words not read: ${it.javaClass.simpleName}") }
                val saved = if (!readSaved || dropped()) null else runCatching(savedSource).onFailure { AppLog.d("hints", "saved vocabulary unknown: ${it.javaClass.simpleName}") }
                if (dropped()) return@Runnable
                synchronized(hintLock) {
                    // Each read carries the dictionary version it was queued for ([version], in queue order). Only the
                    // newest queued read publishes, so an older read that ends late cannot bring back a forgotten
                    // word, also when the newer read failed (review 3, finding 6; review 4, D).
                    if (read != null && order == newestWordsRead) {
                        read.getOrNull()?.let { list ->
                            // A word learned or forgotten while storage was read stays learned or forgotten (review 2, finding 5).
                            localWords = hintEdits.filter { it.first > startedAt }.fold(list) { acc, (_, word, learned) -> applyHintEdit(acc, word, learned) }
                        }
                        localWordsRead = read.isSuccess
                    }
                    if (saved != null && order == newestSavedRead) savedTerms = saved.getOrNull()
                    publishHints()
                }
            } finally {
                hintReadsOpen.decrementAndGet()
            }
        })
    }

    /** The keyboard learned [word] (spec ص۸, review 1 finding 7): it is a hint for the very next dictation. */
    fun wordLearned(word: String) = hintEdit(word, learned = true)

    /** The keyboard removed [word] from the personal dictionary: it is no longer a hint. */
    fun wordForgotten(word: String) = hintEdit(word, learned = false)

    private fun hintEdit(word: String, learned: Boolean) {
        if (typedWords == null) return
        synchronized(hintLock) {
            hintGeneration++
            hintEdits.addLast(Triple(hintGeneration, word, learned))
            while (hintEdits.size > MAX_HINT_EDITS) hintEdits.removeFirst()
            localWords = if (learned) applyHintEdit(localWords.orEmpty(), word, true) else localWords?.let { applyHintEdit(it, word, false) }
            publishHints()
        }
    }

    private fun applyHintEdit(words: List<String>, word: String, learned: Boolean): List<String> =
        if (learned) listOf(word) + words.filter { it != word } else words.filter { it != word }

    /** Call under [hintLock]. */
    private fun publishHints() {
        hints = VoiceHints.pick(localWords.orEmpty(), savedTerms)
    }

    private fun commandField(): CommandField? {
        val ic = currentInputConnection ?: return null
        return object : CommandField {
            override val session get() = editorSession
            override fun selection(): Pair<Int, Int>? {
                ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = SELECTION_HINT_CHARS }, 0)?.let { t ->
                    if (t.selectionStart >= 0) return (t.startOffset + t.selectionStart) to (t.startOffset + t.selectionEnd)
                }
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    ic.getSurroundingText(0, 0, 0)?.let { t ->
                        if (t.offset >= 0) return (t.offset + t.selectionStart) to (t.offset + t.selectionEnd)
                    }
                }
                return null
            }
            override fun before(max: Int) = ic.getTextBeforeCursor(max, 0)?.toString()
            override fun after(max: Int) = ic.getTextAfterCursor(max, 0)?.toString()
            // A range edit, never one of the selection. Android 14+: the editor's own range replacement. Older: the
            // range becomes the composing region and the text takes its place.
            override fun replace(start: Int, end: Int, text: String): Boolean {
                if (android.os.Build.VERSION.SDK_INT >= 34) return ic.replaceText(start, end, text, 1, null)
                if (start >= end || !ic.setComposingRegion(start, end)) return false
                // The region is closed again whatever the write answers: no composing region is left behind (review 4, C).
                val written = ic.setComposingText(text, 1)
                return ic.finishComposingText() && written
            }
            override fun <T> batch(block: () -> T): T {
                ic.beginBatchEdit()
                try { return block() } finally { ic.endBatchEdit() }
            }
        }
    }

    fun onDestroy() {
        endVoiceTurn()
        if (ready) {
            // The service ends while a dictation runs: the words already shown stay, as when the keyboard closes.
            if (!controller.cancelPending) keepLive(ims.currentInputConnection)
            leaveField()
            if (openKeysClipboard == null) runCatching { clipboard.removePrimaryClipChangedListener(clipListener) }
            controller.cancel()
        }
        io.shutdownNow()
    }

    fun onStartInputView(restarting: Boolean) {
        ratingWindowOpen = true
        if (!restarting) ratingShownLogged = false
        // The live link's token and connection, ready before the mic is pressed (MirzaApi.prepareRealtime).
        if (::api.isInitialized) {
            api.prepareRealtime()
            // Audio still waiting on the phone goes now, not at the next of the worker's widening waits.
            io.execute { DictationRecoveryWorker.nudge(ims) }
            // The phone and app of each account signed in on this phone, told once while the keyboard runs.
            if (api.auth.isSignedIn && deviceAsked != prefs.userId) {
                deviceAsked = prefs.userId
                io.execute { DeviceReport.sendIfChanged(ims, prefs, api::reportDevice) }
            }
            // The developer switch of the account, asked once while the keyboard runs.
            if (!developerAsked && api.auth.isSignedIn) {
                developerAsked = true
                io.execute { DevReport.refresh(api, prefs) }
            }
            // The phone's speech model too, when the next dictation will use it (DictationEngines.prepareAhead).
            DictationEngines.prepareAhead(ims, prefs, api.auth.isSignedIn, phoneFirst = keysRow != null)
        }
        // A new field: Android has already settled any live text left in the old one. The text written at release
        // ([earlyText]) is given up at the input's own end where the service tells of it ([onInputRestarted]): the
        // keyboard closed and opened again in the same input is the same field (owner, 17 Dec 2026).
        if (!restarting) { liveInField = false; if (!inputTold) forgetEarly("new_field"); closeTools() }
        // Every start, restarting or not: a chat app may reuse one text box for another chat (review 2, finding 2).
        if (ready) leaveField()
        // The same field restarted its input and still has the live text (a chat app restarts on each text change): the
        // dictation goes on. The words there are no longer composing text for sure ([liveSettled]); review of 4 Dec.
        val read = if (ready && restarting && liveInField) readLive() else null
        if (read?.first == true) { liveSettled = true; liveSeen = false }
        // The same field restarted with nothing of the dictation in it yet (no words, or words shown in the panel only),
        // and the person still speaks: nothing of theirs was taken, so the dictation goes on (review 2 of 4 Dec).
        else if (ready && restarting && !liveInField && !liveDropped && listening()) Unit
        else if (ready) dropForNewInput(if (!restarting) "new_field" else "restart:" + (read?.second ?: "no_live"))
        // The look was changed in settings (or the phone's mode): rebuild with the new colours.
        if (ready && keyboardRoot != null && theme != resolveTheme()) rebuild()
        syncEnter()
        // Locked: only the message and «کیبورد دیگر». No switch by itself: a switch made now stays after the unlock and
        // Mirza would no longer be the phone's keyboard (tested 21 Nov).
        if (DirectBoot.locked(this)) return
        if (!ready) { setUp(); rebuild() }
        privacyChanged()
        refreshHints()
        showLanguage()
        if (openKeysClipboard == null) readClip() // the keyboard in use may read the clipboard; a copy made in another app shows up here
        if (!restarting && controller.shown == DictationState.Idle) render(controller.shown)
    }

    /**
     * The full keyboard's microphone key: switching to voice starts listening at once (owner, 24 Nov: "tapping the
     * microphone is the record button; two buttons is wrong"). Does nothing while a dictation is already running.
     */
    fun startListening() {
        if (!ready) return
        // Never while the held words are tidied: a new dictation would drop the tidy without a word (owner, 17 Dec 2026).
        if (controller.shown == DictationState.Idle || controller.shown is DictationState.Failed) startDictation()
    }

    fun onFinishInputView() {
        ratingWindowOpen = false
        endVoiceTurn()
        stopDeleting()
        if (!ready) return
        // The keyboard closed while a dictation ran: the words already shown stay. Not after the person's own cancel.
        if (!controller.cancelPending) keepLive(ims.currentInputConnection)
        leaveField()
        showPanel(null)
        // A field switch also closes the keyboard (Android ends the view first): a wait already under way goes on, and its
        // result is kept in Recent Dictations only, never written into the next field (owner, 4 Dec).
        // The words shown were settled above; words the recogniser still sends are not drawn into the field again
        // ([dropLive]; review of 4 Dec: they stood there twice).
        // The live text written at release ([writeLiveEarly]) stays, and the wait for its better text goes on: a closed
        // keyboard changes nothing in the field, and [replaceLiveEarly] writes only into a field that is exactly as it
        // was left (owner, 17 Dec 2026: every tidied text was kept out, with the words unchanged in the field). Another
        // field ends it ([forgetEarly]). The voice keyboard does not tell of another field while it is closed
        // ([inputTold]): there the better text goes to Recent Dictations only, as before.
        // The words held since the stop stay held there, and are let go with the better text or when it is given up.
        if (controller.awaitingBetterText && inputTold) return
        letGoEarly()
        controller.leaveEarly()
        val waiting = controller.awaitingBetterText || controller.state.let { it is DictationState.Finishing || it == DictationState.Cleaning }
        if (waiting && !controller.cancelPending) { dropLive("keyboard_closed"); controller.leaveField() } else controller.cancel()
    }

    /**
     * The input session started again or finished ([InputMethodService.onStartInput], `onFinishInput`), shown or not:
     * a command's undo ends here, even when the editor and its text look the same (review 2, finding 2).
     */
    fun onInputRestarted(restarting: Boolean = false) {
        inputTold = true
        // Shown or not: with the keyboard closed no view starts in the next field, and only this call tells of it.
        if (!restarting) { forgetEarly("input_changed"); lastCursor = -1; reportedEmpty = false }
        else {
            sentWhileWaiting(lastCursor > 0, "restart")
            if (lastCursor > 0 && fieldEmpty()) lastCursor = 0 // a send told by the restart only is not told again
        }
        if (ready) leaveField()
    }

    /** The service calls [onInputRestarted] (the full keyboard does; the voice keyboard tells of a new field by its view only). */
    private var inputTold = false

    /** Another field, the same field restarted, the keyboard hidden or gone: a command's undo ends here. */
    private fun leaveField() {
        editorSession++
        englishOn = false
        showEnglish()
        hintsOff = true // until the next field is known ([privacyChanged] at its start)
        if (voiceCommands) commands.fieldChanged()
    }

    fun configureWindow(win: Window) {
        // Keep the window inside the system bounds so the system navigation bar
        // (hide-keyboard arrow, IME switcher) renders below the input view, not under it.
        win.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        win.navigationBarColor = resolveTheme().background
    }

    fun computeInsets(outInsets: InputMethodService.Insets) {
        keyboardRoot?.let { root ->
            val loc = IntArray(2)
            root.getLocationInWindow(loc)
            outInsets.contentTopInsets = loc[1]
            outInsets.visibleTopInsets = loc[1]
        }
    }

    /** The panel's colour, with a thin line on top in the border colour: it sets the keyboard apart from the app behind it. */
    private fun panelBackground(): Drawable {
        val r = dp(24).toFloat()
        val radii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        fun shape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadii = radii }
        return LayerDrawable(arrayOf(shape(theme.border), shape(theme.background))).apply { setLayerInset(1, 0, dp(KeyboardTheme.BORDER_DP), 0, 0) }
    }

    private fun resolveTheme() = keyboardTheme(
        // Before the first unlock the settings are not read yet ([DirectBoot]): the phone's look until then.
        if (::prefs.isInitialized) prefs.keyboardLook else KeyboardLook.PHONE,
        phoneDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
    )

    fun createView(): View {
        theme = resolveTheme()
        if (DirectBoot.locked(this)) return lockedView()
        setUp()
        val row = keysRow
        val compact = compact
        var keysKey: View? = null
        // In the keys' frame (the full keyboard) the height is the keys': small margins leave the room to the content.
        val topPad = if (row == null) 16 else FRAME_PAD_DP
        val bottomPad = if (row == null) BOTTOM_PAD_DP else FRAME_PAD_DP

        stopDeleting()
        deleteRepeaters.clear()
        val root = object : LinearLayout(this) {
            // Shown again: the keys' Enter may have another picture by now. Hidden or gone: a held delete ends.
            override fun onVisibilityChanged(changedView: View, visibility: Int) {
                super.onVisibilityChanged(changedView, visibility)
                if (visibility == View.VISIBLE) syncEnter() else stopDeleting()
            }

            override fun onDetachedFromWindow() {
                stopDeleting()
                super.onDetachedFromWindow()
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            background = panelBackground()
            setPadding(dp(20), dp(topPad), dp(20), dp(bottomPad))
        }
        // The system draws its navigation bar below this view; pad by exactly its inset, once.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            // Some phones (owner's, 22 Nov) draw their keyboard bar (switch keyboard / hide) over the bottom of the
            // keyboard and report it only as a tappable or gesture area: pad by the largest of them, so the microphone
            // is never cut.
            val nav = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.tappableElement() or WindowInsetsCompat.Type.mandatorySystemGestures(),
            )
            // In the floating box the frame around it keeps clear of the system's bar.
            if (boxed) v.setPadding(dp(20), dp(topPad), dp(20), dp(bottomPad))
            else v.setPadding(dp(20) + nav.left, dp(topPad), dp(20) + nav.right, dp(bottomPad) + nav.bottom)
            insets
        }

        // A user, 21 Nov: "far too busy; like the voice keyboard: settings, microphone, delete". The owner chose to
        // keep the tools behind one small «بیشتر» button: emoji, clipboard, recent dictations and the spoken language.
        // 0. The tools bar, hidden until «بیشتر» opens it.
        val tools = toolbar()
        toolsBar = tools
        tools.visibility = if (toolsOpen) View.VISIBLE else closedTools()
        // «بیشتر» («⋯»): the voice keyboard has it in the status line's corner, so it adds no height.
        val more = ImageView(this).apply {
            setImageResource(R.drawable.sol_more)
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(theme.statusText)
            contentDescription = tr("ابزارهای بیشتر", "More tools")
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                setToolsOpen(!toolsOpen)
            }
        }
        if (row == null) {
            root.addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TOOL_DP)).apply { bottomMargin = dp(8) })
        } else {
            // The full keyboard's top line: «⋯» at the left, the keyboard key at the right (owner, 28 Nov: "the keyboard
            // key where the keys' microphone is; I tap the same spot to go back"), and between them the room of the
            // tools, kept also while they are hidden: opening them moves nothing. The line reaches past the side
            // padding, so the keyboard key sits exactly on the keys' microphone (the top bar's corner).
            val keys = ImageView(this).apply {
                setImageResource(R.drawable.sol_keyboard)
                scaleType = ImageView.ScaleType.CENTER
                setColorFilter(theme.keyText)
                contentDescription = tr("صفحه‌کلید", "Keyboard")
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    showKeys()
                }
            }
            keysKey = keys
            if (compact) root.addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TOOL_DP)))
            else root.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                addView(more, LinearLayout.LayoutParams(dp(CORNER_DP), ViewGroup.LayoutParams.MATCH_PARENT))
                addView(tools, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                addView(keys, LinearLayout.LayoutParams(dp(CORNER_DP), ViewGroup.LayoutParams.MATCH_PARENT))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TOOL_DP)).apply {
                bottomMargin = dp(4)
                leftMargin = -dp(20)
                rightMargin = -dp(20)
            })
            root.clipToPadding = false
        }
        val area = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false // the microphone's shadow is drawn whole (O27B review 2, follow-up B)
        }

        // 1. Subtle status / live transcript line.
        val status = TextView(this).apply {
            textSize = 14f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            minLines = statusLines
            maxLines = statusLines
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        // In the keys' frame the status may get less than its three lines (a short keyboard with the tools bar open).
        // Its text stays whole: the newest line is in view and a finger moves it to the lines above.
        if (row != null) {
            status.movementMethod = ScrollingMovementMethod.getInstance()
            status.isClickable = false // the movement method made it a button; it is none
            status.isLongClickable = false
            status.isFocusable = false
            status.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                status.scrollTo(0, maxOf(0, (status.layout?.height ?: 0) - (bottom - top)))
            }
        }
        area.addView(FrameLayout(this).apply {
            addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (row == null || compact) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT).apply {
                if (row == null) { marginStart = dp(MORE_DP); marginEnd = dp(MORE_DP) }
            })
            if (row == null) addView(more, FrameLayout.LayoutParams(dp(MORE_DP), dp(MORE_DP), Gravity.TOP or Gravity.END))
            // In the status line's place, so showing it never moves the microphone (flow screen 10).
            addView(noCreditButtons().also { noCreditRow = it },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(noInternetButtons().also { noInternetRow = it },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(actionButtons().also { actionRow = it },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(signInButton().also { signInRow = it },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            addView(ratingButtons().also { ratingRow = it },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            // In the keys' frame the status line gives way first: its room shrinks (weight), the gap under it stays.
            if (row != null) setPadding(0, 0, 0, dp(if (compact) FRAME_PAD_DP / 2 else STATUS_GAP_DP))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            // The full keyboard: the status keeps one height whatever it says, so no text moves the microphone under it
            // (lines of some letters are taller than others; seen on the emulator, O27C). It still gives way first.
            if (row == null || compact) ViewGroup.LayoutParams.WRAP_CONTENT else status.lineHeight * STATUS_LINES + dp(STATUS_GAP_DP),
            if (row == null || compact) 0f else 1f,
        ).apply { if (row == null) bottomMargin = dp(STATUS_GAP_DP) })
        statusView = status

        // 2. Hero row, the whole keyboard: settings | microphone | delete. Forced LTR so settings is physically left
        // and delete right; three equal-weight cells keep the microphone at the exact horizontal center.
        val hero = LinearLayout(this).apply {
            // The microphone's shadow may reach past the row; never cut it.
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        val fab = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(android.graphics.Color.WHITE) // the Solar icons are drawn black; the microphone sits on a coloured circle
            isClickable = true
            isFocusable = true
            elevation = dp(4).toFloat()
            layoutParams = ViewGroup.LayoutParams(dp(FAB_DP), dp(FAB_DP))
            // Hold to talk, let go to write; a short tap keeps listening until the next tap (as the bubble and the
            // app's own microphones do). The first run teaches the hold (owner, 3 Nov).
            setOnTouchListener(holdToTalk())
            // TalkBack's double tap comes here: it toggles, as a tap always did.
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (controller.cancelPending) { controller.undoCancel(); return@setOnClickListener }
                if (voiceCommands && commands.undoOpen) { commands.undo(); return@setOnClickListener }
                when (controller.shown) {
                    DictationState.Connecting, is DictationState.Recording, is DictationState.AsyncRecording -> controller.release()
                    DictationState.Idle, is DictationState.Failed -> startDictation()
                    else -> cancelWait() // finishing / cleaning: the button is "cancel"
                }
            }
        }
        val settings = sideButton(R.drawable.sol_settings, tr("تنظیمات", "Settings")).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                openSettings()
            }
        }
        // Full keyboard (Hamidi meeting, owner, 20 Dec 2026): the language key takes settings' place; settings live in the «⋯» tools.
        val leftKey = if (row == null) settings else sideButton(R.drawable.sol_globe, tr("زبان", "Language")).apply {
            languageKey = this
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                switchWrittenLanguage()
            }
        }
        if (!compact) {
            hero.addView(cell(leftKey, Gravity.CENTER_VERTICAL or Gravity.START), cellParams())
            hero.addView(cell(fab, Gravity.CENTER), cellParams())
        }
        val backspace = sideButton(R.drawable.sol_backspace, tr("پاک کردن", "Delete")).also(::attachRepeatDelete)
        if (!compact) hero.addView(cell(backspace, Gravity.CENTER_VERTICAL or Gravity.END), cellParams())
        if (!compact) area.addView(hero, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(FAB_DP + 8),
        ))
        micButton = fab
        // 2b. Under the microphone: only why an unusual wait is slow (owner, 16 Dec). One line, always there (invisible
        // when empty), so it never moves the microphone.
        val wait = TextView(this).apply {
            textSize = 12f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.INVISIBLE
            includeFontPadding = false
            setPadding(dp(8), 0, dp(8), 0)
        }
        // One fixed height, whatever letters it shows (review: a wrapped line moved the microphone).
        area.addView(wait, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(WAIT_DP)))
        waitView = wait
        val panels = FrameLayout(this)
        // The panel takes exactly the dictation area's height, so opening it never changes the keyboard's size.
        val stage = object : FrameLayout(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val exact = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY
                val offered = MeasureSpec.getSize(heightSpec)
                if (row == null || compact || !exact) {
                    area.measure(widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(stageHeight(exact, offered, area.measuredHeight), MeasureSpec.EXACTLY))
                    return
                }
                // The keys' frame: the stage takes the room it is given and never more, so the row under it is never
                // pushed out of the frame. The status line shrinks to fit (its weight). A frame too short even for one
                // status line and the microphone gets them at that least size, drawn smaller ([onLayout]).
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(offered, MeasureSpec.EXACTLY))
                val least = maxOf(dp(MORE_DP), status.lineHeight) + dp(STATUS_GAP_DP + FAB_DP + 8) +
                    dp(WAIT_DP)
                if (offered < least) {
                    area.measure(
                        MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(least, MeasureSpec.EXACTLY),
                    )
                }
            }

            override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                super.onLayout(changed, left, top, right, bottom)
                // Centred and taller than the stage: drawn smaller around its middle, it fits exactly.
                val fit = if (!compact && area.height > height && area.height > 0) height.toFloat() / area.height else 1f
                area.scaleX = fit
                area.scaleY = fit
            }
        }.apply {
            clipChildren = false
            addView(area, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
            addView(panels, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        // In the full keyboard the panel fills the keys' frame (one fixed height, owner 24 Nov): the stage takes the
        // room left and centres the microphone. The voice keyboard sizes to its content, as before.
        root.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dictationArea = area
        panelHost = panels

        // 3. Space and delete under an open panel (its delete key is covered). The full keyboard (owner, 27 Nov): space
        // and Enter show with the tools («⋯») and not in the normal state; the row's room is always kept.
        val space = textKey(tr("فاصله", "Space"), tr("فاصله", "Space"), 0, dp(KEY_H_DP), dp(22).toFloat()).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                aroundSpace { commit(" ") }
            }
        }
        val rowDelete = sideButton(R.drawable.sol_backspace, tr("پاک کردن", "Delete")).also(::attachRepeatDelete)
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (row == null) View.GONE else View.VISIBLE // Hamidi meeting, 20 Dec 2026: space and Enter show by default

            addView(space, LinearLayout.LayoutParams(0, dp(KEY_H_DP), 1f))
            addView(rowDelete, LinearLayout.LayoutParams(dp(SIDE_DP), dp(SIDE_DP)).apply { leftMargin = dp(12) })
            if (row != null) addView(sideButton(R.drawable.sol_enter, tr("اینتر", "Enter")).apply {
                enterKey = this
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    // A dictation under way is taken as it is, then Enter (owner, 28 Nov): never Enter over the words.
                    settleDictation()
                    row.enter()
                }
            }, LinearLayout.LayoutParams(dp(SIDE_DP), dp(SIDE_DP)).apply { leftMargin = dp(12) })
        }
        // Sideways, everything is in this one row: «⋯», language, space, microphone, delete, Enter, keys.
        if (compact) {
            space.layoutParams = LinearLayout.LayoutParams(0, dp(KEY_H_DP), 1f)
            fun key(view: View, at: Int) = bottom.addView(view, at, LinearLayout.LayoutParams(dp(SIDE_DP), dp(SIDE_DP)).apply { rightMargin = dp(12) })
            key(more, 0)
            key(leftKey, 1)
            key(fab, bottom.indexOfChild(space) + 1)
            (space.layoutParams as LinearLayout.LayoutParams).rightMargin = dp(12)
            keysKey?.let { bottom.addView(it, LinearLayout.LayoutParams(dp(SIDE_DP), dp(SIDE_DP)).apply { leftMargin = dp(12) }) }
        }

        // Delete beside the microphone is covered by an open page: then the row has one. The voice keyboard shows the
        // whole row only then.
        toolsRow = bottom.takeIf { row != null }
        syncLanguageKey()
        panelBackspace = if (row == null) bottom else rowDelete.takeUnless { compact }
        syncEnter()
        root.addView(bottom, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(if (row == null) 16 else FRAME_PAD_DP) })

        render(controller.shown)
        keyboardRoot = root
        showPanel(openPanel)
        return root
    }

    /** To the keys (the full keyboard). Speech already said is kept: a running dictation ends and its text is still written. */
    private fun showKeys() {
        stopDeleting()
        // Monitoring (Hamidi meeting, 20 Dec 2026): what the person was doing when they went back to the keys. No text.
        if (usageAllowed() && QualityHub.consentOn(this)) api.logTelemetry("voice_to_keys", mapOf(
            "state" to (controller.state::class.simpleName ?: "unknown"),
            "tools_open" to toolsOpen.toString(),
            "panel" to (openPanel?.name ?: "none"),
        ))
        // The words shown are written as they are and the dictation ends: a tidy or a final text that came later was
        // written into the middle of what the person typed next (owner, 28 Nov).
        val accepted = settleDictation()
        // Words still held after the stop are the person's from here, as they are (as in 1.1): the keys write with
        // composing text of their own, which would take the place of the held words.
        forgetEarly("keys")
        if (!accepted && controller.state.let { s -> s is DictationState.Recording || s is DictationState.Connecting || s is DictationState.AsyncRecording }) {
            controller.release()
        }
        onShowKeys?.invoke()
    }

    /** The row's Enter shows the picture of the keys' Enter for the field now open (spec ن۱), or the plain arrow. */
    private fun syncEnter() {
        val key = enterKey ?: return
        val icon = keysRow?.enterIcon?.invoke()
        if (icon != null) {
            key.clearColorFilter()
            key.setImageDrawable(icon)
        } else {
            key.setImageResource(R.drawable.sol_enter)
            key.setColorFilter(theme.keyText)
        }
    }

    /**
     * Before the first unlock (a password field on the lock screen): this keyboard has no letters, so its one button
     * gives way to the previous keyboard.
     */
    private fun handOff() {
        val switched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ims.switchToPreviousInputMethod() || ims.switchToNextInputMethod(false)
        } else false
        if (!switched) AppLog.d("keyboard", "locked: no other keyboard to switch to")
    }

    private fun lockedView(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(theme.background)
        setPadding(dp(20), dp(20), dp(20), dp(BOTTOM_PAD_DP))
        addView(TextView(context).apply {
            text = tr("قفل گوشی را باز کنید؛ بعد کیبورد میرزا کار می‌کند.\nUnlock the phone first; then the Mirza keyboard works.")
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(theme.statusText)
        })
        addView(TextView(context).apply {
            text = tr("کیبورد دیگر · Other keyboard")
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(theme.keyText)
            background = keyBackground(dp(22).toFloat())
            isClickable = true
            setOnClickListener {
                handOff()
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showInputMethodPicker()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(KEY_H_DP)).apply { topMargin = dp(16) })
    }

    private fun toolbar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        toolButtons.clear()
        fun add(view: View, weight: Float = 1f) = addView(view, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight))
        // Spoken language of the on-phone model (owner, 21 Nov); online dictation needs no choice, so it shows offline only.
        languageButton = TextView(context).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(theme.keyText)
            asTool(tr("زبان گفتار", "Spoken language"), null) { switchLanguage() }
        }
        val recent = tr("دیکته‌های اخیر", "Recent dictations")
        if (keysRow == null) {
            // The voice keyboard's bar, as it was: the owner's words of 27 Nov were about the full keyboard.
            add(languageButton!!)
            showLanguage()
            englishButton = TextView(context).apply {
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(theme.keyText)
                asTool(ENGLISH_TOOL, null) { setEnglish(!englishOn) }
            }
            add(englishButton!!)
            showEnglish()
            add(toolText("😊", tr("شکلک", "Emoji"), KeyboardTools.Panel.EMOJI))
            add(toolIcon(R.drawable.sol_copy, tr("کلیپ‌بورد", "Clipboard"), KeyboardTools.Panel.CLIPBOARD))
            add(toolIcon(R.drawable.sol_wave, recent, KeyboardTools.Panel.RECENT))
            return@apply
        }
        // The full keyboard (owner, 28 Nov): no words in the bar. The recent dictations have the wave again, and the
        // language is one key with the language sign, left of space ([languageKey]).
        languageButton = null
        add(toolIcon(R.drawable.sol_wave, recent, KeyboardTools.Panel.RECENT))
        add(toolText("😊", tr("شکلک", "Emoji"), KeyboardTools.Panel.EMOJI))
        add(toolIcon(R.drawable.sol_copy, tr("کلیپ‌بورد", "Clipboard"), KeyboardTools.Panel.CLIPBOARD))
        add(toolIcon(R.drawable.sol_settings, tr("تنظیمات", "Settings")) { openSettings() })
    }

    /** The tools when closed: gone in the voice keyboard; in the full keyboard hidden with their room kept. */
    private fun closedTools() = if (keysRow == null || compact) View.GONE else View.INVISIBLE

    /**
     * The full keyboard on a phone held sideways (owner, 22 Dec 2026, after a user: «کل اسکرینم فدای ۴ تا دونه دکمه
     * کردی»): the voice screen is the status line and one row of keys, not the height of the keys.
     */
    /** The keyboard floats in a narrow box: no room for the system's bar is kept inside it. */
    var boxed = false

    private val compact get() = keysRow != null && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** The keys' frame takes this screen's own height: sideways, with no page open over it (a page needs the room). */
    val ownHeight get() = compact && openPanel == null

    private val statusLines get() = if (compact) COMPACT_STATUS_LINES else STATUS_LINES

    private fun toolIcon(icon: Int, description: String, panel: KeyboardTools.Panel? = null, onTap: (() -> Unit)? = null) =
        ImageView(this).apply {
            setImageResource(icon)
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(theme.keyText)
            asTool(description, panel, onTap)
        }

    private fun toolText(label: String, description: String, panel: KeyboardTools.Panel) = TextView(this).apply {
        text = label
        textSize = 20f
        gravity = Gravity.CENTER
        asTool(description, panel, null)
    }

    private fun View.asTool(description: String, panel: KeyboardTools.Panel?, onTap: (() -> Unit)?) {
        contentDescription = description
        isClickable = true
        isFocusable = true
        if (panel != null) toolButtons[panel] = this
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (panel != null) showPanel(KeyboardTools.toggle(openPanel, panel)) else onTap?.invoke()
        }
    }

    /**
     * The full keyboard comes to the voice screen (a new field, or from the keys): it opens in its normal state, the
     * tools, space and Enter closed (owner, 28 Nov: "when I come into the voice keyboard, space must not show").
     */
    fun closeTools() {
        if (keysRow != null && toolsOpen) setToolsOpen(false)
    }

    /** Shows or hides the tools bar; hiding it also closes its panel. */
    private fun setToolsOpen(open: Boolean) {
        toolsOpen = open
        toolsBar?.visibility = if (open) View.VISIBLE else closedTools()
        if (!open) {
            stopDeleting()
            showPanel(null)
        }
        val status = statusView ?: return
        // The first time the tools show with «فارسی بگو، انگلیسی بنویس» among them, one sentence says what it does.
        if (keysRow != null && open && englishOffered() && !prefs.englishToolExplained) {
            prefs.englishToolExplained = true
            status.setTextColor(theme.statusText)
            status.showTail(ENGLISH_HINT, statusLines)
        } else if (status.text.toString() == ENGLISH_HINT) {
            // The explanation goes with the tools: the status says again what the microphone does now.
            val state = controller.state.takeUnless { it is DictationState.Failed } ?: DictationState.Idle
            status.showTail(if (state == DictationState.Idle && englishActive()) ENGLISH_ON else statusText(state, DictationEngines.lastWasOffline, keysRow != null), statusLines)
        }
    }

    /** Opens [panel] over the dictation area, or closes the open one when null. */
    private fun showPanel(panel: KeyboardTools.Panel?) {
        if (panel != KeyboardTools.Panel.RECENT) recentAll = false
        if (panel == KeyboardTools.Panel.CLIPBOARD) openKeysClipboard?.let { open ->
            showPanel(null)
            open()
            return
        }
        openPanel = panel
        toolButtons.forEach { (p, v) ->
            v.background = if (p == panel) rounded(theme.key, 12) else null
            v.isSelected = p == panel
        }
        val host = panelHost ?: return
        host.removeAllViews()
        // INVISIBLE, not GONE: the area keeps its height, so the keyboard does not change size.
        dictationArea?.visibility = if (panel == null) View.VISIBLE else View.INVISIBLE
        panelBackspace?.visibility = if (panel == null) View.GONE else View.VISIBLE
        if (panel == null) return
        val content = when (panel) {
            KeyboardTools.Panel.EMOJI -> emojiGrid()
            // A password field never shows copied texts: before Android 13 a copied password is not marked (review, 21 Nov).
            KeyboardTools.Panel.CLIPBOARD -> if (inPrivateField()) {
                textList(emptyList(), tr("در خانه‌ی رمز، متن‌های کپی‌شده نشان داده نمی‌شوند.", "Copied texts are not shown in a password field."))
            } else {
                textList(clips, tr("هنوز چیزی کپی نشده است.", "Nothing copied yet.")).apply {
                    if (clips.isNotEmpty()) addView(listRow(tr("پاک کردن فهرست کپی‌ها", "Clear copied texts")) {
                        clips = emptyList()
                        showPanel(KeyboardTools.Panel.CLIPBOARD)
                    })
                }
            }
            KeyboardTools.Panel.RECENT -> {
                // The last five show (owner, 24 Nov); every kept dictation, each with its raw words, is one tap away, so a
                // long one is still found after later ones (P0, 27 Nov).
                val all = RecentDictations.list(this)
                textList(
                    if (recentAll) all else all.take(KeyboardTools.RECENT_ITEMS),
                    tr("هنوز دیکته‌ای نیست.", "No dictations yet."),
                ).apply {
                    if (!recentAll && all.size > KeyboardTools.RECENT_ITEMS) {
                        addView(listRow(tr("همه‌ی دیکته‌ها", "All dictations")) {
                            recentAll = true
                            showPanel(KeyboardTools.Panel.RECENT)
                        })
                    }
                }
            }
        }
        host.addView(ScrollView(this).apply { addView(content) }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
    }

    /** One row per text; a tap types it and goes back to dictation. */
    private fun textList(items: List<String>, empty: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (items.isEmpty()) addView(listRow(empty, null))
        items.forEach { text ->
            addView(listRow(text) {
                commit(text)
                showPanel(null)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }
    }

    private fun listRow(text: String, onTap: (() -> Unit)?) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(if (onTap == null) theme.statusText else theme.keyText)
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(14), dp(8), dp(14), dp(8))
        if (onTap != null) {
            background = keyBackground(dp(12).toFloat())
            isClickable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
            }
        }
    }

    /** The emoji, [EMOJI_COLUMNS] to a row; the panel stays open so several can be typed. */
    private fun emojiGrid() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        KeyboardTools.EMOJI.chunked(EMOJI_COLUMNS).forEach { row ->
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                row.forEach { emoji ->
                    addView(TextView(context).apply {
                        text = emoji
                        textSize = 24f
                        gravity = Gravity.CENTER
                        isClickable = true
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            commit(emoji)
                        }
                    }, LinearLayout.LayoutParams(0, dp(44), 1f))
                }
                repeat(EMOJI_COLUMNS - row.size) { addView(View(context), LinearLayout.LayoutParams(0, dp(44), 1f)) }
            })
        }
    }

    private fun inPrivateField() = currentInputEditorInfo?.let { RecentDictations.isPrivateField(it.inputType, it.imeOptions) } == true

    /** The copied text, unless the copying app marked it sensitive (a password, a code). */
    private fun readClip() {
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return
        val sensitive = Build.VERSION.SDK_INT >= 33 &&
            clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        if (sensitive || clip.itemCount == 0) return
        clips = KeyboardTools.pushClip(clips, clip.getItemAt(0).text?.toString())
        if (openPanel == KeyboardTools.Panel.CLIPBOARD) showPanel(openPanel)
    }

    /** «فارسی بگو، انگلیسی بنویس» can be used here now. */
    private fun englishOffered() = reviewEnglishTranscript != null && !keepsNothing()

    /** The on-phone model has more than one spoken language to choose from. */
    /** Owner, 21 Dec 2026: which language people dictate in, online or on the phone's model, to decide on more models. No text. */
    private fun logSpokenLanguage() {
        if (keepsNothing()) return
        val offline = prefs.useOfflineModel
        val lang = if (offline) OfflineModels.language(this) else if (englishOn) "en" else "fa"
        Monitoring.event("voice_lang", mapOf("lang" to lang, "mode" to if (offline) "offline" else "online"))
    }

    private fun spokenLanguages() = prefs.useOfflineModel && OfflineModels.languages(this).size > 1

    /**
     * The full keyboard's language key, left of space (owner, 28 Nov: "one key for the language, with the language
     * sign"): on the phone's own model it picks the spoken language; otherwise «فارسی بگو، انگلیسی بنویس» on or off.
     */
    private fun switchWrittenLanguage() = if (spokenLanguages()) switchLanguage() else setEnglish(!englishOn)

    /** The language key: shown only when it can do something; marked while the words come out in English. */
    private fun syncLanguageKey() {
        val key = languageKey ?: return
        val offline = spokenLanguages()
        key.visibility = if (offline || englishOffered()) View.VISIBLE else View.GONE
        val english = if (offline) OfflineModels.language(this) != "fa" else englishOn
        key.isSelected = english
        key.background = if (english) rounded(MIRZA_CYAN, SIDE_DP / 2) else keyBackground(dp(SIDE_DP) / 2f)
        key.setColorFilter(if (english) MirzaTokens.white else theme.keyText)
        key.contentDescription = if (offline) tr("زبان گفتار: ", "Spoken language: ") + languageName(OfflineModels.language(this)) else ENGLISH_TOOL
    }

    private fun showEnglish() {
        syncLanguageKey()
        val button = englishButton ?: return
        val offered = englishOffered()
        button.visibility = if (offered) View.VISIBLE else View.GONE
        if (!offered) return
        button.background = if (englishOn) rounded(theme.key, 12) else null
        button.isSelected = englishOn
        if (button.text.isNullOrEmpty() || (ready && api.auth.isSignedIn && button.contentDescription != ENGLISH_TOOL)) {
            button.text = tr("فا→EN", "FA→EN")
            button.contentDescription = ENGLISH_TOOL
            button.setOnClickListener { setEnglish(!englishOn) }
        }
    }

    private fun setEnglish(on: Boolean) {
        if (reviewEnglishTranscript == null || keepsNothing()) return
        if (controller.state != DictationState.Idle && controller.state !is DictationState.Failed) return
        if (on && !api.auth.isSignedIn) {
            statusView?.showTail(tr("برای این کار وارد حساب شوید", "Sign in to use this feature"), statusLines)
            englishButton?.apply {
                text = tr("ورود", "Sign in")
                contentDescription = text
                setOnClickListener { openSettings() }
            }
            return
        }
        if (on && !OfflineEngine.isOnline(this)) {
            statusView?.showTail(tr("این کار اینترنت می‌خواهد", "This needs an internet connection"), statusLines)
            return
        }
        englishOn = on
        showEnglish()
        showPanel(null)
        render(DictationState.Idle)
    }

    private fun languageName(language: String) = when (language) {
        "fa" -> tr("فارسی", "Persian")
        else -> OfflineModels.languageName(language)
    }

    private fun showLanguage() {
        syncLanguageKey()
        val button = languageButton ?: return
        val many = OfflineModels.languages(this).size > 1
        button.visibility = if (prefs.useOfflineModel && many) View.VISIBLE else View.GONE
        button.text = OfflineModels.language(this).let { if (it == "fa") "فا" else it.uppercase(java.util.Locale.ROOT) }
    }

    /** Next spoken language whose model is on the phone; with no other one there, the next one says where to get it. */
    private fun switchLanguage() {
        val now = OfflineModels.language(this)
        val all = OfflineModels.languages(this)
        val here = all.filter { it == now || OfflineModel.isReady(this, OfflineModels.current(this, it)) }
        val language = KeyboardTools.nextLanguage(here, now) ?: KeyboardTools.nextLanguage(all, now) ?: return
        val name = languageName(language)
        val model = OfflineModels.current(this, language)
        if (!OfflineModel.isReady(this, model)) {
            render(DictationState.Failed(tr("$name هنوز روی گوشی دانلود نشده.", "$name isn't downloaded yet."), action = DictationState.FailAction.DOWNLOAD))
            return
        }
        // The engine loads the new language's model on the next dictation; nothing is loaded now.
        OfflineModels.setLanguage(this, language)
        if (usageAllowed()) api.logTelemetry("keyboard_language_switched", mapOf("language" to language, "model" to model.id))
        showLanguage()
        showPanel(null)
        statusView?.showTail(tr("زبان گفتار: $name", "Spoken language: $name"), statusLines)
    }

    /** Whether the on-phone engine is downloaded; tests replace it. */
    var offlineReady: () -> Boolean = { prefs.isOfflineModelDownloaded() }

    /** The two buttons of flow screen 10 under the status line; built with the panel, shown only then. */
    private var noCreditRow: View? = null

    /**
     * The gift or the package is used up (owner, 1 Dec, flow screen 10): one short line and two buttons in the panel,
     * «دیدن اشتراک‌ها» and «دیکته‌ی آفلاین رایگان». The keyboard never switches to offline by itself (owner: the person
     * would suddenly see the quality drop); the offline button does it at once when the engine is on the phone, and
     * otherwise opens the page that downloads it. An app without the subscriptions page (Qalam) keeps the plain message.
     * Returns whether the buttons show.
     */
    private fun offerSubscriptions(on: Boolean): Boolean {
        val row = noCreditRow ?: return false
        val shown = on && packageManager.resolveActivity(subscriptionsPage(false), 0) != null
        if (shown || row.visibility == View.VISIBLE) showNoCredit(shown)
        return shown
    }

    private fun subscriptionsPage(offline: Boolean) = Intent(ACTION_SUBSCRIPTIONS).setPackage(packageName)
        .putExtra(EXTRA_OFFLINE, offline).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Flow screen 10 in the status line's place: the short message and the two buttons under it. The status line is
     * hidden meanwhile (its scrolling and three-line height are for dictated text, not for buttons).
     */
    private fun noCreditButtons(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val message = TextView(context).apply {
            text = NO_CREDIT_SHORT
            textSize = 13f
            setTextColor(theme.error)
            gravity = Gravity.CENTER
            maxLines = 1
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        addView(message, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fun button(label: String, onTap: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(theme.keyText)
            gravity = Gravity.CENTER
            minHeight = dp(32)
            setPadding(dp(12), 0, dp(12), 0)
            background = GradientDrawable().apply {
                setColor(theme.key)
                setStroke(dp(1), theme.keyBorder)
                cornerRadius = dp(16).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onTap() }
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(button(tr("دیدن اشتراک‌ها", "See subscriptions")) {
                Monitoring.event("keyboard_no_credit_opened")
                runCatching { startActivity(subscriptionsPage(false)) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            addView(button(tr("دیکته‌ی آفلاین رایگان", "Free offline dictation")) {
                if (offlineReady()) {
                    prefs.useOfflineModel = true
                    offlineAfterNoCredit = true
                    Monitoring.event("keyboard_no_credit_offline", mapOf("engine_ready" to true))
                    // The no-credit failure is over: a later redraw must not bring it back (review, 1 Dec, finding 3).
                    controller.clearFailure()
                    showNoCredit(false)
                    statusView?.setTextColor(theme.statusText)
                    statusView?.showTail(OFFLINE_ON, statusLines)
                } else {
                    Monitoring.event("keyboard_no_credit_offline", mapOf("engine_ready" to false))
                    runCatching { startActivity(subscriptionsPage(true)) }
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
    }

    /** Signed out with no offline engine: the short line and one «ورود», in the status line's place (Hamidi, 2 Dec). */
    private var signInRow: View? = null

    private fun signInButton(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        addView(TextView(context).apply {
            text = SIGN_IN_SHORT
            textSize = 13f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            maxLines = 1
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(TextView(context).apply {
            text = tr("ورود", "Sign in")
            textSize = 14f
            setTextColor(theme.keyText)
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(24), 0, dp(24), 0)
            background = GradientDrawable().apply {
                setColor(theme.key)
                setStroke(dp(1), theme.keyBorder)
                cornerRadius = dp(18).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                Monitoring.event("keyboard_sign_in_opened")
                openSignIn()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
    }

    /** The app's sign-in, opened directly; an app without that page opens at its settings or start page. */
    private fun openSignIn() {
        val settings = Intent(ACTION_SETTINGS).setPackage(packageName).putExtra(EXTRA_SIGN_IN, true)
        val intent = if (packageManager.resolveActivity(settings, 0) != null) settings else packageManager.getLaunchIntentForPackage(packageName)
        intent ?: return
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** A failure's one way on (alpha62): its short line, one button, and «گزارش» after a failed dictation. */
    private var actionRow: View? = null
    private var actionMessage: TextView? = null
    private var actionButton: TextView? = null
    private var reportLink: TextView? = null
    private var shownFailure: DictationState.Failed? = null

    private fun actionButtons(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        actionMessage = TextView(context).apply {
            textSize = 13f
            setTextColor(theme.error)
            gravity = Gravity.CENTER
            maxLines = 2
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        addView(actionMessage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actionButton = TextView(context).apply {
            textSize = 14f
            setTextColor(theme.keyText)
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(24), 0, dp(24), 0)
            background = GradientDrawable().apply {
                setColor(theme.key)
                setStroke(dp(1), theme.keyBorder)
                cornerRadius = dp(18).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { shownFailure?.let(::takeAction) }
        }
        row.addView(actionButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        reportLink = TextView(context).apply {
            text = tr("گزارش", "Report")
            textSize = 12f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(12), 0, dp(12), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { shownFailure?.let(::openReport) }
        }
        row.addView(reportLink, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
    }

    private fun takeAction(failure: DictationState.Failed) {
        Monitoring.event("keyboard_failure_action", mapOf("action" to failure.action.name.lowercase()))
        when (failure.action) {
            DictationState.FailAction.RETRY -> {
                controller.clearFailure()
                showFailureAction(null)
                startDictation()
            }
            DictationState.FailAction.DOWNLOAD -> runCatching { startActivity(subscriptionsPage(true)) }
            DictationState.FailAction.ALLOW_MIC -> openSettingsWith { putExtra(EXTRA_ASK_MIC, true) }
            DictationState.FailAction.NONE -> Unit
        }
    }

    /** The report form, with only the failure's code in it (never anything the person said or typed). */
    private fun openReport(failure: DictationState.Failed) {
        Monitoring.event("keyboard_failure_report_opened")
        openSettingsWith { putExtra(EXTRA_REPORT, failure.code.ifEmpty { "unknown" }) }
    }

    private fun openSettingsWith(extra: Intent.() -> Unit) {
        val settings = Intent(ACTION_SETTINGS).setPackage(packageName).apply(extra)
        val intent = if (packageManager.resolveActivity(settings, 0) != null) settings else packageManager.getLaunchIntentForPackage(packageName)
        intent ?: return
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun showFailureAction(failure: DictationState.Failed?) {
        val row = actionRow ?: return
        if (failure == null) {
            if (row.visibility != View.VISIBLE) return
            shownFailure = null
            row.visibility = View.GONE
            statusView?.visibility = View.VISIBLE
            return
        }
        shownFailure = failure
        actionMessage?.text = failure.message
        actionButton?.text = when (failure.action) {
            DictationState.FailAction.RETRY -> tr("دوباره", "Try again")
            DictationState.FailAction.DOWNLOAD -> tr("دانلود", "Download")
            DictationState.FailAction.ALLOW_MIC -> tr("اجازه", "Allow")
            DictationState.FailAction.NONE -> ""
        }
        reportLink?.visibility = if (failure.action == DictationState.FailAction.RETRY) View.VISIBLE else View.GONE
        row.visibility = View.VISIBLE
        statusView?.visibility = View.INVISIBLE
        if (!keepsNothing()) FirstRun.of(prefs).deadEnd("keyboard_failure_${failure.action.name.lowercase()}")
    }

    private fun showSignInPrompt(on: Boolean) {
        val row = signInRow ?: return
        if (on && !keepsNothing()) FirstRun.of(prefs).deadEnd("keyboard_sign_in")
        if (!on && row.visibility != View.VISIBLE) return
        row.visibility = if (on) View.VISIBLE else View.GONE
        statusView?.visibility = if (on) View.INVISIBLE else View.VISIBLE
    }

    /** Non-blocking store rating strip in the fixed status slot above the mic; never shifts the microphone. */
    private var ratingRow: View? = null
    private var ratingMessage: TextView? = null
    private var ratingRateButton: TextView? = null
    private var ratingLaterButton: TextView? = null
    private var activeRatingOffer: RatingOffer? = null
    private var ratingShownLogged = false
    private var ratingWindowOpen = false
    private var lastFailedForFriction: DictationState.Failed? = null
    private var cancelFrictionLogged = false

    private fun ratingButtons(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        ratingMessage = TextView(context).apply {
            textSize = 12f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setPadding(dp(8), 0, dp(8), 0)
        }
        addView(ratingMessage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        ratingRateButton = TextView(context).apply {
            textSize = 13f
            setTextColor(MIRZA_CYAN)
            gravity = Gravity.CENTER
            minHeight = dp(32)
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply {
                setColor(theme.key)
                setStroke(dp(1), MIRZA_CYAN)
                cornerRadius = dp(16).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val offer = activeRatingOffer
                showRatingPrompt(null)
                offer?.onRate?.invoke()
                if (ready) render(controller.shown)
            }
        }
        buttons.addView(ratingRateButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        ratingLaterButton = TextView(context).apply {
            textSize = 12f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            minHeight = dp(32)
            setPadding(dp(12), 0, dp(12), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val offer = activeRatingOffer
                showRatingPrompt(null)
                offer?.onLater?.invoke()
                if (ready) render(controller.shown)
            }
        }
        buttons.addView(ratingLaterButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
    }

    private fun showRatingPrompt(offer: RatingOffer?): Boolean {
        val row = ratingRow ?: return false
        if (offer == null) {
            activeRatingOffer = null
            if (row.visibility == View.VISIBLE) {
                row.visibility = View.GONE
                statusView?.visibility = View.VISIBLE
            }
            return false
        }
        activeRatingOffer = offer
        ratingMessage?.text = offer.text
        ratingRateButton?.apply { text = offer.rateLabel; contentDescription = offer.rateLabel }
        ratingLaterButton?.apply { text = offer.laterLabel; contentDescription = offer.laterLabel }
        row.visibility = View.VISIBLE
        if (!ratingShownLogged) {
            ratingShownLogged = true
            offer.onShown()
        }
        return true
    }

    /** Shows flow screen 10 in place of the status line, or the status line again. */
    private fun showNoCredit(on: Boolean) {
        noCreditRow?.visibility = if (on) View.VISIBLE else View.GONE
        statusView?.visibility = if (on) View.INVISIBLE else View.VISIBLE
    }

    /** No internet and no offline model on the phone: queue Wi-Fi download or import from another phone in place. */
    private var noInternetRow: View? = null
    private var noInternetMessage: TextView? = null
    private var noInternetQueueBtn: TextView? = null
    private var noInternetImportBtn: TextView? = null

    private fun noInternetButtons(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        noInternetMessage = TextView(context).apply {
            textSize = 13f
            setTextColor(theme.error)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        addView(noInternetMessage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        fun button(label: String, onTap: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(theme.keyText)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            minHeight = dp(36)
            setPadding(dp(10), 0, dp(10), 0)
            background = GradientDrawable().apply {
                setColor(theme.key)
                setStroke(dp(1), theme.keyBorder)
                cornerRadius = dp(18).toFloat()
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onTap() }
        }
        noInternetQueueBtn = button("") {
            if (keepsNothing()) return@button
            OfflineFallbackDownloads.enqueue(this@VoicePanel, wifiOnly = true, surface = "keyboard_no_internet")
            controller.clearFailure()
            noInternetRow?.visibility = View.GONE
            statusView?.visibility = View.VISIBLE
            statusView?.setTextColor(theme.statusText)
            statusView?.showTail(tr("با وصل شدن به وای‌فای دانلود می‌شود.", "Will download on Wi-Fi."), statusLines)
        }
        noInternetImportBtn = button(tr("دریافت از گوشی دیگر", "Get from another phone")) {
            if (!keepsNothing()) Monitoring.event("offline_pack_import_opened", mapOf("from" to "keyboard_no_internet"))
            OfflinePackSharing.openImport(this@VoicePanel)
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(noInternetQueueBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(noInternetImportBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
    }

    private fun offerNoInternetFallback(failure: DictationState.Failed?, undo: Boolean): Boolean {
        val row = noInternetRow ?: return false
        val recovery = if (failure != null && failure.code == "no_internet" && !undo && !prefs.useOfflineModel && !failure.signIn && !failure.noCredit) {
            val target = OfflineFallbackDownloads.targetModel(this)
            OfflineFallback.keyboardNoInternet(
                supported = OfflineSetup.isSupported(),
                fits = OfflineFallbackDownloads.fitsPhone(this, target),
                modelReady = offlineReady(),
                queued = OfflineFallbackDownloads.isQueued(this),
                wifiOnly = OfflineFallbackDownloads.isWifiOnly(this),
                downloading = ModelDownloads.state?.modelId == target.id && !ModelDownloads.isStopping(),
                totalMb = OfflineModels.downloadMb(this, target),
                canImport = OfflinePackSharing.canImport(this),
                audioKept = failure.message == DictationController.AUDIO_KEPT_TEXT,
            )
        } else null
        if (recovery == null) {
            if (row.visibility == View.VISIBLE) row.visibility = View.GONE
            return false
        }
        noInternetMessage?.apply {
            text = recovery.message
            maxLines = if (recovery.queueLabel != null || recovery.canImport) 1 else 2
            setTextColor(if (recovery.queueLabel != null && failure?.message != DictationController.AUDIO_KEPT_TEXT) theme.error else theme.statusText)
        }
        noInternetQueueBtn?.apply {
            visibility = if (recovery.queueLabel != null && !keepsNothing()) View.VISIBLE else View.GONE
            text = recovery.queueLabel.orEmpty()
        }
        noInternetImportBtn?.apply {
            visibility = if (recovery.canImport) View.VISIBLE else View.GONE
            (layoutParams as? LinearLayout.LayoutParams)?.marginStart = if (recovery.queueLabel != null) dp(6) else 0
        }
        row.visibility = View.VISIBLE
        if (!keepsNothing()) FirstRun.of(prefs).deadEnd("keyboard_no_internet")
        return true
    }

    /** The app's settings page; an app without one opens at its start page. */
    private fun openSettings() {
        val settings = Intent(ACTION_SETTINGS).setPackage(packageName)
        val intent = if (packageManager.resolveActivity(settings, 0) != null) settings else packageManager.getLaunchIntentForPackage(packageName)
        intent ?: return
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun cell(child: View, gravity: Int) = FrameLayout(this).apply {
        clipChildren = false
        addView(child, FrameLayout.LayoutParams(child.layoutParams).apply { this.gravity = gravity })
    }

    private fun cellParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)

    private fun sideButton(icon: Int, description: String) = ImageView(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER
        background = keyBackground(dp(SIDE_DP) / 2f)
        contentDescription = description
        isClickable = true
        isFocusable = true
        layoutParams = ViewGroup.LayoutParams(dp(SIDE_DP), dp(SIDE_DP))
        setColorFilter(theme.keyText)
    }

    private fun textKey(label: String, description: String, width: Int, height: Int, radius: Float = height / 2f) =
        TextView(this).apply {
            text = label
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(theme.keyText)
            background = keyBackground(radius)
            contentDescription = description
            isClickable = true
            isFocusable = true
            layoutParams = ViewGroup.LayoutParams(width, height)
        }

    private fun keyBackground(radius: Float) = GradientDrawable().apply {
        setColor(theme.key)
        setStroke(dp(1), theme.keyBorder)
        cornerRadius = radius
    }

    /** The held delete keys of the view now built ([attachRepeatDelete]). */
    private val deleteRepeaters = mutableListOf<Runnable>()

    /**
     * Ends a held delete. The key hears only its own «finger up»; when the voice screen hides, closes or leaves the
     * window under the finger, no such event comes and the repeat would go on in the field.
     */
    private fun stopDeleting() = deleteRepeaters.forEach(main::removeCallbacks)

    /** Delete once on press; held: characters at a growing pace, then word by word ([DeleteHold]). */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachRepeatDelete(view: View) {
        var hold = DeleteHold()
        val repeater = object : Runnable {
            override fun run() {
                // A hidden key gets no «finger up»: it never goes on deleting (review 1 of O27B).
                if (generateSequence(view) { it.parent as? View }.any { it.visibility != View.VISIBLE }) return
                val step = hold.next()
                if (step.unit == DeleteHold.Unit.WORD) deleteWord() else deleteBack()
                main.postDelayed(this, step.delayMs)
            }
        }
        deleteRepeaters += repeater
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    hold = DeleteHold()
                    // A dictation under way stops rewriting the field first: its words stay as shown, and this
                    // backspace edits them (owner, 28 Nov: "I tapped backspace and it locked; nothing else worked").
                    if (keysRow != null) settleDictation()
                    deleteBack()
                    main.removeCallbacks(repeater)
                    main.postDelayed(repeater, DeleteHold.FIRST_REPEAT_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(repeater)
                    if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                }
            }
            true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun holdToTalk() = object : View.OnTouchListener {
        private var downAt = 0L
        private var wasListening = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downAt = e.eventTime
                    controller.fingerHeld = true // a held button is never ended by silence (card 141)
                    wasListening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    when {
                        // Inside the second after a cancel the button takes the cancel back (owner, 21 Nov).
                        controller.cancelPending -> { wasListening = true; controller.undoCancel() }
                        // Inside the three seconds after a voice command the button takes it back (plan V5).
                        voiceCommands && commands.undoOpen -> { wasListening = true; commands.undo() }
                        wasListening -> Unit
                        controller.shown == DictationState.Idle || controller.shown is DictationState.Failed -> startDictation()
                        else -> { wasListening = true; cancelWait() } // finishing or cleaning: cancel
                    }
                }
                MotionEvent.ACTION_UP -> {
                    controller.fingerHeld = false
                    val held = e.eventTime - downAt >= HOLD_MS
                    val listening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    if (listening && (wasListening || held)) controller.release()
                }
                MotionEvent.ACTION_CANCEL -> { controller.fingerHeld = false; if (!wasListening) controller.release() }
            }
            return true
        }
    }

    private fun startDictation() {
        // Offline needs no account: the engine on the phone is enough (card #43).
        if (!api.auth.isSignedIn && !prefs.isOfflineModelDownloaded()) {
            // One short line and one button that opens the sign-in itself, not "go to settings" (Hamidi, 2 Dec).
            render(DictationState.Failed(SIGN_IN_SHORT, signIn = true))
            return
        }
        // The server switched online dictation off (RemoteFlags): with the engine on the phone it writes; without it
        // no link is opened, and «دانلود» opens its download.
        if (!RemoteFlags.on(RemoteFlags.DICTATION_ONLINE) && !prefs.isOfflineModelDownloaded()) {
            render(DictationState.Failed(tr("dictation_off", "دیکته‌ی آنلاین موقتاً در دسترس نیست. دیکته‌ی آفلاین رایگان را دانلود کنید.", "Online dictation is off for now. Download the free offline dictation."), action = DictationState.FailAction.DOWNLOAD))
            return
        }
        // Offline chosen and the engine not on the phone: «دانلود» opens its download (alpha62), not a detour.
        if (prefs.useOfflineModel && !offlineReady()) {
            render(DictationState.Failed(tr("دیکته‌ی آفلاین هنوز روی گوشی نیست.", "Offline dictation isn't on the phone yet."), action = DictationState.FailAction.DOWNLOAD))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // The keyboard app's try screen is open: Android's question comes there (owner, 1 Dec: no page of its own).
            if (MicRequest.onTry?.invoke() == true) {
                statusView?.showTail(tr("اجازه‌ی میکروفون را بدهید و دوباره میکروفون را بزنید.", "Allow the microphone, then tap the microphone again."), statusLines)
                return
            }
            // One short line and «اجازه», which asks Android itself (alpha62: no "in the phone's settings").
            render(DictationState.Failed(tr("میکروفون اجازه ندارد.", "The microphone isn't allowed."), action = DictationState.FailAction.ALLOW_MIC))
            return
        }
        hintsDropped = false
        markRecordStart()
        endVoiceTurn() // a turn still open from before is not cancelled: it ended with no insert and no cancel
        voiceTurn = QualityHub.telemetry?.voiceTurn()?.also { it.start() }
        logSpokenLanguage()
        controller.press()
        // The engine is picked as the recording starts, after its first drawing: the no-internet line and the line under
        // the microphone are due now, never the last dictation's (review).
        render(controller.shown)
    }

    /** True while live text of the current dictation sits in the field as composing text. */
    private var liveInField = false
    /** The live text last put in the field. */
    private var liveText = ""

    /**
     * The dictation ended without its final text (it failed, or the keyboard closed): the live text stays in the field
     * as it is, and Recent Dictations lists it (owner, 27 Nov 2026; spec principle 3). It was taken out before.
     */
    private fun keepLive(ic: android.view.inputmethod.InputConnection?) {
        if (!liveInField) return
        liveInField = false
        ic?.finishComposingText()
        keepInRecent(liveText)
    }

    /** Live text in the field itself ([AppIdentity.liveTextInField]); taken out again only by the person's own cancel. */
    private fun showLiveInField(state: DictationState) {
        if (!AppIdentity.liveTextInField || englishRecordSession != null) return
        // The words written at release are in the field, held: only [growLiveEarly] and [replaceLiveEarly] write there.
        if (controller.awaitingBetterText) return
        // Taken by the app (sent): the words are not put back while the wait goes on (owner, 4 Dec).
        if (liveDropped) return
        val ic = currentInputConnection ?: return
        val live = when (state) {
            is DictationState.Recording -> state.live
            // A waiting note is the keyboard's, not the person's words: the voice screen shows it, the field never
            // (owner, 29 Nov: «در حال ارسال صدا» stayed in the text box after an error).
            is DictationState.Finishing -> state.live.takeUnless { it == DictationController.SENDING_AUDIO || it == DictationController.CONNECTING_AFTER_RELEASE } ?: return
            DictationState.Idle, is DictationState.Failed -> {
                // A failure keeps the words already shown ([keepLive]); a cancel takes them out (the controller hands
                // them to Recent Dictations).
                if (state is DictationState.Failed && !controller.cancelPending) keepLive(ic)
                else if (liveInField) {
                    // Settled words are no composing text any more: they are taken out by reading the field.
                    if (liveSettled) composeOverLive(ic, "") else ic.setComposingText("", 1)
                    ic.finishComposingText()
                    liveInField = false
                }
                return
            }
            else -> return
        }
        if (live.isEmpty()) return
        // Live text that is a command or the start of one stays in the panel: a dictation that ends as a command has
        // put nothing in the field, so there is nothing of it to clear away there (review 3, finding 1). Once the words
        // can no longer be a command they go into the field as before, and the dictation is text ([commandFor]).
        if (voiceCommands && !liveInField && VoiceCommands.couldBe(live)) return
        if (liveInField && liveSettled) {
            if (live == liveText) return
            // Not there any more: the app took the words. This drawing is the controller's own call, so its end waits a turn.
            if (!composeOverLive(ic, live)) {
                dropLive("not_at_place")
                val record = recordCount
                main.post { if (record == recordCount) liveTaken("not_at_place") }
                return
            }
        } else {
            ic.setComposingText(live, 1)
        }
        liveSettled = false
        if (!liveInField) liveSeen = false
        liveInField = true
        liveText = live
        reportedEmpty = false
    }

    /**
     * The one short line when the dictation started with no internet (owner, 4 Dec): «آفلاین نوشته شد» when the phone's
     * model writes it, else what to do. Null when there is internet or the line is not due now.
     */
    private fun noInternetLine(state: DictationState): String? {
        if (DictationEngines.lastServerFallback && DictationEngines.lastWasOffline &&
            (state == DictationState.Connecting || state is DictationState.Recording && state.live.isEmpty())
        ) return NoInternet.serverFailedOffline()
        if (!DictationEngines.lastNoInternet) return null
        return when {
            state == DictationState.Connecting || (state is DictationState.Recording && state.live.isEmpty()) ->
                if (DictationEngines.lastWasOffline) NoInternet.offlineWritten() else NoInternet.needsModel()
            state is DictationState.Failed && !state.signIn && !state.noCredit && state.action == DictationState.FailAction.NONE &&
                !DictationEngines.lastWasOffline -> NoInternet.needsModel()
            else -> null
        }
    }

    /** The full keyboard's hint under the idle microphone: signed out, or no offline model on the phone (owner, 13 Dec). */
    private fun idleHint(state: DictationState): String? {
        if (state != DictationState.Idle || keysRow == null) return null
        return NoInternet.idleHint(api.auth.isSignedIn, prefs.isOfflineModelDownloaded())
    }

    private fun render(state: DictationState) {
        if (state is DictationState.Failed) voiceTurn?.failed()
        showLiveInField(state)
        val heldWait = controller.awaitingBetterText && (state is DictationState.Finishing || state == DictationState.Cleaning)
        keyboardRoot?.keepScreenOn = keyboardKeepsScreenAwake(state)
        // The English mode says it is on, so the person never gets English by surprise (V4).
        val label = if (state == DictationState.Idle && englishActive()) ENGLISH_ON
            else noInternetLine(state) ?: idleHint(state) ?: statusText(
                // The held words are in the field: the panel says they are being prepared, and does not show them again.
                if (heldWait && state is DictationState.Finishing) DictationState.Cleaning else state, DictationEngines.lastWasOffline, keysRow != null)
        val recording = state == DictationState.Connecting || state is DictationState.Recording || state is DictationState.AsyncRecording
        if (keysRow != null) blinkMic(recording)
        val commandUndo = voiceCommands && !controller.cancelPending && commands.undoOpen
        val undo = controller.cancelPending || commandUndo
        val note = (if (voiceCommands && state == DictationState.Idle) commands.note else null) ?: notWritten.takeIf { state == DictationState.Idle }
        val noCredit = offerSubscriptions(state is DictationState.Failed && state.noCredit && !undo && !prefs.useOfflineModel)
        val signIn = !noCredit && state is DictationState.Failed && state.signIn && !undo
        showSignInPrompt(signIn)
        val noInternet = offerNoInternetFallback((state as? DictationState.Failed)?.takeIf { !noCredit && !signIn }, undo)
        val failureAction = if (!noCredit && !signIn && !noInternet) {
            (state as? DictationState.Failed)?.takeIf { it.action != DictationState.FailAction.NONE && !it.signIn && !undo }
        } else null
        showFailureAction(failureAction)
        if (state is DictationState.Failed && !undo) {
            if (lastFailedForFriction !== state) {
                lastFailedForFriction = state
                onDictationFriction?.invoke()
                if (!state.noCredit && !state.signIn) onDictationFailed?.invoke()
            }
        } else if (state == DictationState.Idle) {
            lastFailedForFriction = null
        }
        if (controller.cancelPending) {
            if (!cancelFrictionLogged) {
                cancelFrictionLogged = true
                onDictationFriction?.invoke()
            }
        } else {
            cancelFrictionLogged = false
        }
        val rating = if (ratingWindowOpen && state == DictationState.Idle && !undo && note == null && !noCredit && !signIn && !noInternet && failureAction == null && !englishActive()) {
            showRatingPrompt(ratingOffer?.invoke())
        } else {
            showRatingPrompt(null)
        }
        statusView?.visibility = if (noCredit || signIn || noInternet || failureAction != null || rating) View.INVISIBLE else View.VISIBLE
        statusView?.showTail(if (controller.cancelPending) UNDO_TEXT else note ?: label, statusLines)
        statusView?.setTextColor(
            if (state is DictationState.Failed && !undo) theme.error else theme.statusText,
        )
        showWaitReason(state, undo)
        if (undo) {
            // Cancelled: for one second the button takes it back (owner, 21 Nov).
            micButton?.apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PROCESSING_GREY) }
                setImageResource(R.drawable.sol_undo)
                contentDescription = if (commandUndo) COMMAND_UNDO_LABEL else UNDO_LABEL
            }
            return
        }
        // While the text is being prepared the button cancels it: grey, a cross, "cancel" (owner, 2026-11-20).
        val processing = state is DictationState.Finishing || state == DictationState.Cleaning
        micButton?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(when { processing -> PROCESSING_GREY; recording -> RECORDING_RED; else -> MIRZA_CYAN })
            }
            setImageResource(when { processing -> R.drawable.sol_close; recording -> R.drawable.sol_stop; else -> R.drawable.mirza_mic_filled })
            contentDescription = if (heldWait) KEEP_LABEL else micLabel(state)
        }
    }

    /** Fills the line under the microphone ([WaitReason]); a connecting or sending step is timed to see if it is slow. */
    private fun showWaitReason(state: DictationState, undo: Boolean) {
        val step = when {
            state == DictationState.Connecting -> "connecting"
            state is DictationState.Finishing && (state.live == DictationController.CONNECTING_AFTER_RELEASE || state.live == DictationController.SENDING_AUDIO) -> state.live
            else -> null
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (step != slowStep) {
            slowStep = step
            slowSince = now
            // Look again when the step would count as slow; a later state makes this redraw harmless.
            if (step != null) main.postDelayed({ if (slowStep == step) render(controller.shown) }, WaitReason.SLOW_MS)
        }
        if (!prefs.useOfflineModel) offlineAfterNoCredit = false
        val reason = if (undo) null else WaitReason.of(
            state,
            offline = DictationEngines.lastWasOffline,
            noInternet = DictationEngines.lastNoInternet,
            serverFallback = DictationEngines.lastServerFallback,
            afterNoCredit = offlineAfterNoCredit,
            slowLink = step != null && now - slowSince >= WaitReason.SLOW_MS,
        )
        val text = reason?.text
        waitView?.apply {
            if (text != null && this.text.toString() != text) this.text = text
            visibility = if (text == null) View.INVISIBLE else View.VISIBLE
        }
        if (reason != null && reason != lastWaitReason) Monitoring.event("keyboard_wait_reason", mapOf("reason" to reason.name))
        lastWaitReason = reason
    }

    private var lastWaitReason: WaitReason? = null

    private fun commit(text: String) {
        personTyped()
        QualityHub.telemetry?.typed(text)
        currentInputConnection?.commitText(text, 1)
    }

    /** The microphone's blink runs now ([blinkMic]); read by tests. */
    var micBlinking = false
        private set

    private var micBlink: android.animation.ObjectAnimator? = null

    /**
     * While it records, the full keyboard's microphone fades slowly out and in, once every [MIC_BLINK_MS] (owner,
     * 28 Nov: "a very soft blink, every two seconds, says it is alive and something is happening"). An animator, not
     * a repeating message: it follows the phone's animation setting and stops with the view.
     */
    private fun blinkMic(on: Boolean) {
        if (on == micBlinking && (!on || micBlink?.target === micButton)) return
        micBlinking = on
        micBlink?.cancel()
        micBlink = null
        val mic = micButton ?: return
        if (on) {
            micBlink = android.animation.ObjectAnimator.ofFloat(mic, View.ALPHA, 1f, MIC_BLINK_ALPHA).apply {
                duration = MIC_BLINK_MS / 2
                repeatMode = android.animation.ValueAnimator.REVERSE
                repeatCount = android.animation.ValueAnimator.INFINITE
                start()
            }
        } else {
            mic.alpha = 1f
        }
    }

    private fun deleteBack() {
        personTyped() // held words are let go first: the delete would skip them and take the text before them
        val ic = currentInputConnection ?: return
        onVoiceDelete?.invoke()
        QualityHub.telemetry?.deleted(1)
        if (ic.getSelectedText(0).isNullOrEmpty()) ic.deleteSurroundingText(1, 0)
        else ic.commitText("", 1)
    }

    /** The word before the cursor, with the spaces after it; a selection goes first, as with one character. */
    private fun deleteWord() {
        personTyped()
        onVoiceDelete?.invoke()
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) { QualityHub.telemetry?.deleted(1); ic.commitText("", 1); return }
        val before = (ic.getTextBeforeCursor(WORD_LOOKBACK, 0) ?: return).toString()
        val n = DeleteHold.wordLength(before)
        if (n > 0) {
            // A whole word counts its grapheme clusters (a Persian letter with ZWNJ, an emoji: one each), not UTF-16 units.
            QualityHub.telemetry?.deleted(QualityAccumulator.clusterCount(before.takeLast(n)), word = true)
            ic.deleteSurroundingText(n, 0)
        }
    }



    private fun rounded(color: Int, radiusDp: Int = 8) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** [phoneFirstEnded] said that the online time is used up. */
        private var noCreditTold = false
        /**
         * The full keyboard says only «صحبت کنید…» (owner, 28 Nov: "«تبدیل صدا به متن: سرور» from the start is vague and
         * geeky; «صحبت کنید» is a better call to action"); a lost link still says so ([DictationState.AsyncRecording]).
         * The voice keyboard keeps «در حال شنیدن…» and where the speech is turned into text (spec ب۷).
         */
        fun listeningLabel(offline: Boolean, fullKeyboard: Boolean = true): String {
            if (fullKeyboard) return LISTENING
            val place = if (offline) tr("داخل گوشی", "On the phone") else tr("با سرور", "With the server")
            return tr("در حال شنیدن…", "Listening…") + " · " + place
        }

        /**
         * The status line for [state]; [offline]: the speech is turned into text on the phone. Owner, 27 Nov, about the
         * full keyboard: every status is plain and says one thing: tap the microphone, I am hearing, I am preparing the
         * text. The voice keyboard ([fullKeyboard] false) keeps the texts it had.
         */
        fun statusText(state: DictationState, offline: Boolean, fullKeyboard: Boolean = true): String = when (state) {
            DictationState.Idle -> if (fullKeyboard) tr("برای گفتن، میکروفون را بزن", "Tap the microphone to speak") else ""
            // The microphone is already on while the link opens.
            DictationState.Connecting -> if (fullKeyboard) LISTENING else tr("در حال اتصال…", "Connecting…")
            is DictationState.Recording -> state.live.ifEmpty { listeningLabel(offline, fullKeyboard) }
            is DictationState.AsyncRecording -> state.message
            is DictationState.Finishing -> when {
                !fullKeyboard -> state.live.ifEmpty { tr("در حال تکمیل…", "Finishing…") }
                state.live.isEmpty() || state.live == DictationController.CONNECTING_AFTER_RELEASE || state.live == DictationController.SENDING_AUDIO -> PREPARING
                else -> state.live
            }
            DictationState.Cleaning -> if (fullKeyboard) PREPARING else tr("در حال پاک‌نویس…", "Cleaning up…")
            is DictationState.Failed -> state.message
        }

        /**
         * The full keyboard's line for a final text that could not take the live text's place (P0 review 2): the person
         * changed the live text, the app shares only part of a long text, or it refused the place. [kept]: Recent
         * Dictations has the text. The voice keyboard ([fullKeyboard] false) says nothing, as before.
         */
        fun notWrittenNote(fullKeyboard: Boolean, kept: Boolean): String? = when {
            !fullKeyboard -> null
            kept -> tr("متن مرتب‌شده نوشته نشد؛ در «دیکته‌های اخیر» هست", "The tidied text was not written; it is in “Recent dictations”")
            else -> tr("متن مرتب‌شده نوشته نشد", "The tidied text was not written")
        }

        private val LISTENING: String get() = tr("صحبت کنید…", "Speak now…")
        const val MIC_BLINK_MS = 2_000L
        private const val MIC_BLINK_ALPHA = 0.45f
        private val PREPARING: String get() = tr("دارم متن را آماده می‌کنم…", "Preparing the text…")

        /** What the one round button is in [state]: the microphone, stop, or cancel. */
        fun micLabel(state: DictationState): String = when (state) {
            is DictationState.Finishing, DictationState.Cleaning -> CANCEL_LABEL
            DictationState.Connecting, is DictationState.Recording, is DictationState.AsyncRecording -> RECORDING_LABEL
            else -> IDLE_LABEL
        }

        /**
         * The voice stage's height: its content's, or the larger exact height a parent gives it. The full keyboard's
         * fixed frame gives the keys' height, so the microphone sits in the middle (owner, 24 Nov; spec ظ۳). The voice
         * keyboard sizes to its content and never gives more, so it keeps its height.
         */
        fun stageHeight(exact: Boolean, offered: Int, content: Int): Int = if (exact) maxOf(offered, content) else content

        private val MIRZA_CYAN = MirzaTokens.primary.main // idle dictate button (name kept; colour is the web primary)
        private val RECORDING_RED = MirzaTokens.error.main
        private val PROCESSING_GREY = MirzaTokens.grey500
        /** Live text shows this many lines; earlier ones scroll up and out as the sentence grows. */
        private const val STATUS_LINES = 3
        /** The gap between the status line and the microphone's row. */
        private const val STATUS_GAP_DP = 12
        private const val FAB_DP = 68
        /** The line under the microphone ([WaitReason]). */
        private const val WAIT_DP = 20
        private const val HOLD_MS = 400L
        /** How much text before the cursor is read to find where the word before it starts. */
        private const val WORD_LOOKBACK = 200
        private const val SIDE_DP = 48
        // Set generous bottom padding (56dp) so the keys are completely elevated
        // and never overlap or touch the Samsung keyboard navigation bar.
        private const val BOTTOM_PAD_DP = 56
        private const val KEY_H_DP = 48
        /** The panel's top, bottom and row margins inside the full keyboard's fixed frame. */
        private const val FRAME_PAD_DP = 8
        private const val COMPACT_STATUS_LINES = 1
        private const val TOOL_DP = 40
        private const val MORE_DP = 32
        /** The width of the full keyboard's two top keys (the keyboard key and «⋯»): the keys' microphone slot's. */
        private const val CORNER_DP = 52
        private const val EMOJI_COLUMNS = 8
        /** Opens the app's settings page (the keyboard app's account and settings page answers it). */
        const val ACTION_SETTINGS = "app.getmirza.qalam.OPEN_SETTINGS"
        /** Opens the app's subscriptions page (the keyboard app's «اشتراک‌ها» answers it; Qalam has none). */
        const val ACTION_SUBSCRIPTIONS = "app.getmirza.qalam.OPEN_SUBSCRIPTIONS"
        /** With [ACTION_SUBSCRIPTIONS]: the page opens at its free offline dictation, to download the engine. */
        const val EXTRA_OFFLINE = "app.getmirza.qalam.extra.OFFLINE"
        /** With [ACTION_SETTINGS]: the page opens at the sign-in (the keyboard app's AccountActivity answers it). */
        const val EXTRA_SIGN_IN = "app.getmirza.keyboard.SIGN_IN"
        /** With [ACTION_SETTINGS]: the report form opens with this error code in it («گزارش», alpha62). */
        const val EXTRA_REPORT = "app.getmirza.keyboard.REPORT"
        /** With [ACTION_SETTINGS]: the page asks Android for the microphone at once («اجازه», alpha62). */
        const val EXTRA_ASK_MIC = "app.getmirza.keyboard.ASK_MIC"
        /** Signed out, no offline engine: the line above the panel's one «ورود» (Hamidi, 2 Dec). */
        private val SIGN_IN_SHORT: String get() = tr("برای دیکته وارد حساب میرزا شوید.", "Sign in to Mirza to dictate.")
        /** Flow screen 10, above its two buttons: true for the gift and for a paid package alike. */
        private val NO_CREDIT_SHORT: String get() = tr("زمان دیکته‌ی آنلاین شما تمام شد.", "Your online dictation time is used up.")
        private val OFFLINE_ON: String get() = tr("دیکته‌ی آفلاین روشن شد. میکروفون را بزنید.", "Offline dictation is on. Tap the microphone.")
        private val IDLE_LABEL: String get() = tr("شروع دیکته", "Start dictation")
        private val RECORDING_LABEL: String get() = tr("پایان دیکته", "Stop dictation")
        private val CANCEL_LABEL: String get() = tr("لغو؛ چیزی نوشته نمی‌شود", "Cancel; nothing is written")
        /** The cancel of the wait for the tidy of words already in the field: they stay as they are. */
        private val KEEP_LABEL: String get() = tr("لغو مرتب‌کردن؛ متن همین می‌ماند", "Cancel the tidy; the text stays as it is")
        private val UNDO_LABEL: String get() = tr("بازگرداندن دیکته", "Undo the cancel")
        private val COMMAND_UNDO_LABEL: String get() = tr("برگرداندن فرمان", "Undo the command")
        private const val HINTS_EVERY_MS = 10 * 60_000L
        /** Learned or forgotten words remembered for replay over a read that was running meanwhile. */
        private const val MAX_HINT_EDITS = 64
        private const val SELECTION_HINT_CHARS = 1_000
        private val ENGLISH_TOOL: String get() = tr("فارسی بگو، انگلیسی بنویس", "Speak Persian, write English")
        /** What the full keyboard's bar shows for [ENGLISH_TOOL]: short enough for one line. */
        private val ENGLISH_HINT: String get() = tr("«فارسی بگو، انگلیسی بنویس»: فارسی حرف بزن، میرزا همان را به انگلیسی می‌نویسد.", "“Speak Persian, write English”: speak Persian and Mirza writes it in English.")
        private val ENGLISH_ON: String get() = tr("فارسی بگو، انگلیسی می‌نویسم", "Speak Persian, I write English")
        val UNREVIEWED: String get() = tr("انگلیسی آماده نشد؛ متن فارسی نوشته شد", "English was not ready; the Persian text was written")
        private val UNDO_TEXT: String get() = tr("لغو شد. برای بازگرداندن، تا ۳ ثانیه دکمه را بزنید.", "Cancelled. Tap the button within 3 seconds to undo.")
        private const val ZWNJ = "‌"
        private val LETTER_ROWS = listOf(
            "ض ص ث ق ف غ ع ه خ ح ج چ".split(" "),
            "ش س ی ب ل ا ت ن م ک گ".split(" "),
            "ظ ط ز ر ذ د پ و ژ ، ؟".split(" "),
        )
    }
}

/** The clipboard panel's list, in the app's private storage (never sent anywhere). */
private object ClipHistory {
    private const val PREFS = "mirza_clipboard"
    private const val KEY = "items"

    fun list(context: android.content.Context): List<String> = runCatching {
        val raw = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        val array = org.json.JSONArray(raw)
        (0 until array.length()).map { array.getString(it) }
    }.getOrDefault(emptyList())

    fun save(context: android.content.Context, items: List<String>) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit()
            .putString(KEY, org.json.JSONArray(items).toString()).apply()
    }
}

/** What a field report that the live text is no composing text any more means ([VoicePanel.onSelectionReported]). */
enum class LiveTextReport { SETTLED, TAKEN }

/**
 * The app settled the live text and it is still in the field: [LiveTextReport.SETTLED], the dictation goes on and its
 * next words take its place by reading the field. Gone, or no dictation under way: the app took it. Also while
 * recording (card 117, 14 Dec): before, any settle ended the recording and left the raw live text, never cleaned.
 */
/**
 * The live text is still in the field: in the text the app shares, or just before the cursor (an app may share none,
 * or only part of a long text).
 */
fun liveStillInField(shared: String?, beforeCursor: String?, live: String): Boolean =
    live.isNotEmpty() && (shared?.contains(live) == true || beforeCursor == live)

fun liveTextReport(state: DictationState, fieldHoldsLive: Boolean): LiveTextReport {
    val running = state is DictationState.Recording || state is DictationState.Finishing || state == DictationState.Cleaning
    return if (running && fieldHoldsLive) LiveTextReport.SETTLED else LiveTextReport.TAKEN
}

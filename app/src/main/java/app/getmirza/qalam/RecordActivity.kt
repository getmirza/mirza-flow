package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.UiStyle.styleOutlined
import java.io.File
import java.util.concurrent.Executors

/**
 * The recording page, and only that: what kind of recording, the timer, the live timeline, the live words,
 * and four buttons from the right: pause, mark, end, note.
 *
 * The recording itself lives in [RecorderService], so leaving this page never stops it (the menu's record
 * button and the notification lead back here). It opens only for a recording: starting one (EXTRA_START_NOW)
 * or one that is running. When the recording ends, the page closes and the new file opens.
 */
class RecordActivity : Activity() {
    private var appliedDark = false
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var reviewStore: ReviewStore
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private lateinit var root: FrameLayout
    private lateinit var page: LinearLayout
    private lateinit var statusChip: TextView
    private lateinit var clock: TextView
    private lateinit var timeline: LiveTimelineView
    private lateinit var nowButton: TextView
    private lateinit var banner: TextView
    private lateinit var sourcesCard: LinearLayout
    private lateinit var systemMeter: MeterBar
    private lateinit var micMeter: MeterBar
    private lateinit var sourceNote: TextView
    private lateinit var liveScroll: ScrollView
    private lateinit var liveText: TextView
    private lateinit var liveNote: TextView
    private lateinit var marksScroll: ScrollView
    private lateinit var marksHost: LinearLayout
    private lateinit var controls: LinearLayout
    private lateinit var markCtl: Ctl
    private lateinit var pauseCtl: Ctl
    private lateinit var noteCtl: Ctl

    /** Set when the page asked for an online meeting; used once, when the recording starts. */
    private var onlineRequested = false
    private var kind = RecordKind.IN_PERSON
    /** True once this page has seen its recording running; the end of it then opens the file. */
    private var sawRecording = false
    private var shownLiveText = ""
    private var liveItemId = 0L
    private var liveReview = Review()
    private var lastElapsedMs = 0L
    private var lastElapsedAt = 0L

    /** Where the recording is now, for the timeline: the last report, moved on smoothly while recording. */
    private fun nowMs(): Long {
        if (RecorderHub.state.phase != RecorderHub.Phase.RECORDING) return lastElapsedMs
        return lastElapsedMs + (android.os.SystemClock.uptimeMillis() - lastElapsedAt).coerceIn(0, MAX_GLIDE_MS)
    }
    private var noteFile: File? = null
    private var noteActive = false
    /** Where the recording was when the note button went down; a written note belongs to that moment. */
    private var noteTapAtMs = 0L
    /** Fires when the note button is held long enough: from then on it records a voice note. */
    private val holdForVoiceNote = Runnable { beginNote(noteCtl.circle) }
    private val listener: (RecorderHub.State) -> Unit = { s -> main.post { render(s) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.paper
        reviewStore = ReviewStore(File(filesDir, "review"))
        io.execute { runCatching { RecordingEditor(this, RecordingLibrary(this)).recover() } }
        kind = runCatching { RecordKind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "") }.getOrDefault(RecordKind.IN_PERSON)
        onlineRequested = savedInstanceState == null && intent.getBooleanExtra(EXTRA_ONLINE, false)
        if (onlineRequested) kind = RecordKind.ONLINE

        val starting = savedInstanceState == null && (intent.getBooleanExtra(EXTRA_START_NOW, false) || intent.hasExtra(EXTRA_EDIT_TARGET))
        if (!Recorder.isActive && !starting) { finish(); return } // nothing to show: the notification of a recording that already ended

        setContentView(buildUi())
        Monitoring.screen("record")
        RecorderHub.addListener(listener)
        render(RecorderHub.state)
        // Only on a fresh open: after a rotation the recording is already running.
        if (starting && !Recorder.isActive) begin()
    }

    override fun onResume() {
        super.onResume()
        if (Appearance.changed(this, appliedDark)) { recreate(); return }
        if (::page.isInitialized) render(RecorderHub.state)
    }

    override fun onDestroy() {
        if (isFinishing && !Recorder.isActive) releaseOnlineShare()
        if (noteActive) runCatching { RecorderHub.session?.stopNote() }
        RecorderHub.removeListener(listener)
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        super.onDestroy()
    }

    /** An online meeting was asked for but the recording never started: let go of the screen share. */
    private fun releaseOnlineShare() {
        if (!onlineRequested) return
        onlineRequested = false
        SystemAudioHub.clear()
        MeetingRecordingService.stop(this)
    }

    // ---- Starting ----------------------------------------------------------------------------------

    private fun begin() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        val edit = if (intent.hasExtra(EXTRA_EDIT_TARGET)) {
            EditPlan(intent.getLongExtra(EXTRA_EDIT_TARGET, 0), intent.getLongExtra(EXTRA_EDIT_AT_MS, 0), intent.getBooleanExtra(EXTRA_EDIT_OVERWRITE, false))
        } else {
            null
        }
        RecorderService.start(this, edit = edit, online = onlineRequested)
        onlineRequested = false
        // If the service could not start (the microphone is taken), the page closes and Home says why.
        main.postDelayed({ if (!sawRecording && !Recorder.isActive) finish() }, START_TIMEOUT_MS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
        else {
            Snack.show(this, tr("برای ضبط، اجازهٔ میکروفون لازم است", "Recording needs microphone permission"))
            releaseOnlineShare()
            main.postDelayed({ finish() }, 1200)
        }
    }

    // ---- Building the page ---------------------------------------------------------------------------

    private fun buildUi(): View {
        root = FrameLayout(this).apply {
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            setOnApplyWindowInsetsListener { _, insets ->
                val (top, bottom) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.systemBars()).let { it.top to it.bottom }
                } else {
                    @Suppress("DEPRECATION") (insets.systemWindowInsetTop to insets.systemWindowInsetBottom)
                }
                page.setPadding(0, top, 0, 0)
                controls.setPadding(dp(8), dp(16), dp(8), dp(16) + bottom)
                insets
            }
        }
        page = LinearLayout(this).apply { orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }

        // Header: down arrow (leave; the recording goes on), the red "what is being recorded" chip.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(MirzaTokens.Size.HEADER)
            setPadding(dp(8), 0, dp(16), 0)
        }
        header.addView(iconButton(Icon.CHEVRON_DOWN, tr("کوچک کردن؛ ضبط ادامه دارد", "Minimize; the recording continues"), MirzaTokens.textSecondary) { finish() })
        statusChip = chipView()
        header.addView(statusChip, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })

        // The timer and the live timeline (plan §5.3): the last 30 seconds, pinch to zoom, drag to look back.
        clock = text("00:00", MirzaTokens.Type.timer).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.CENTER }
        timeline = LiveTimelineView(this, RecorderHub.levels) { nowMs() }
        nowButton = chipView().apply {
            // Time runs left to right here, so "now" is to the right: the arrow points right, never mirrored.
            text = tr("→ اکنون", "Now →")
            setTextColor(MirzaTokens.onInk)
            background = UiStyle.rect(MirzaTokens.ink, dp(MirzaTokens.Radius.CHIP))
            visibility = View.GONE
            isClickable = true
            contentDescription = tr("برگشت به اکنون", "Back to now")
            setOnClickListener { timeline.backToNow() }
        }
        timeline.listener = object : LiveTimelineView.Listener {
            override fun onMarkAt(ms: Long) = addMarkFromTimeline(ms)
            override fun onMark(mark: Mark) = editMark(mark)
            override fun onFollowChanged(following: Boolean) { nowButton.visibility = if (following) View.GONE else View.VISIBLE }
        }
        val wave = FrameLayout(this).apply {
            addView(timeline, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(nowButton, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.RIGHT))
        }
        banner = text("", MirzaTokens.Type.body2, MirzaTokens.Accent.warning).apply {
            visibility = View.GONE
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.warning.main, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.SHAPE))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        // Online meeting: one meter per source, so it is clear that both sides are being heard.
        systemMeter = MeterBar(this)
        micMeter = MeterBar(this).apply { tint = MirzaTokens.Accent.success }
        sourceNote = text("", MirzaTokens.Type.body2, MirzaTokens.Accent.warning).apply { visibility = View.GONE }
        sourcesCard = card {
            visibility = View.GONE
            fun row(name: String, meter: MeterBar) = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(context.text(name, MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(dp(88), WRAP))
                addView(meter, LinearLayout.LayoutParams(0, dp(6), 1f))
            }
            addView(row(tr("صدای جلسه", "Meeting audio"), systemMeter))
            addView(row(tr("میکروفون", "Microphone"), micMeter), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(sourceNote, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        }

        // The live words: only the end of them, scrolled to the newest.
        liveText = text("", MirzaTokens.Type.reading)
        liveNote = text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { visibility = View.GONE }
        liveScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(liveText, LinearLayout.LayoutParams(MATCH, WRAP))
                addView(liveNote, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            })
        }
        val liveCard = FrameLayout(this).apply {
            background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(liveScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        }

        // Marks and notes of this recording, newest first; hidden until there is one.
        marksHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        marksScroll = ScrollView(this).apply { addView(marksHost); visibility = View.GONE }

        // From the right: pause 56, mark 56, end 72, note 56.
        pauseCtl = control(Icon.PAUSE, tr("مکث", "Pause")) { onPauseTapped() }
        markCtl = control(Icon.MARK, tr("نشانه", "Mark"), MirzaTokens.Accent.warning) { addMark() }
        noteCtl = control(Icon.NOTE, tr("یادداشت", "Note")) {}
        noteCtl.circle.setOnTouchListener { v, e -> onNoteTouch(v, e) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        listOf(pauseCtl.root, markCtl.root, endControl(), noteCtl.root).forEach { row.addView(it, LinearLayout.LayoutParams(0, WRAP, 1f)) }
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MirzaTokens.paper)
            minimumHeight = dp(MirzaTokens.Size.CONTROL_ROW)
            gravity = Gravity.CENTER
            addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        val m = dp(MirzaTokens.Size.SCREEN_PADDING)
        if (landscape) {
            val start = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            start.addView(header)
            start.addView(clock, LinearLayout.LayoutParams(MATCH, WRAP))
            start.addView(wave, LinearLayout.LayoutParams(MATCH, dp(TIMELINE_LANDSCAPE_DP)).apply { setMargins(m, dp(8), m, 0) })
            start.addView(banner, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(m, dp(8), m, 0) })
            start.addView(sourcesCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(m, dp(8), m, 0) })
            start.addView(liveCard, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { setMargins(m, dp(8), m, m) })
            val end = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            end.addView(marksScroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { setMargins(m, m, m, 0) })
            end.addView(controls, LinearLayout.LayoutParams(MATCH, WRAP))
            page.addView(start, LinearLayout.LayoutParams(0, MATCH, 3f))
            page.addView(end, LinearLayout.LayoutParams(0, MATCH, 2f))
        } else {
            page.addView(header)
            page.addView(clock, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            page.addView(wave, LinearLayout.LayoutParams(MATCH, dp(TIMELINE_DP)).apply { setMargins(m, dp(12), m, 0) })
            page.addView(banner, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(m, dp(8), m, 0) })
            page.addView(sourcesCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(m, dp(8), m, 0) })
            page.addView(liveCard, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { setMargins(m, dp(12), m, 0) })
            page.addView(marksScroll, LinearLayout.LayoutParams(MATCH, dp(MARKS_HEIGHT_DP)).apply { setMargins(m, dp(8), m, 0) })
            page.addView(controls, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    /** The red "end" button: a white rounded square on a red circle. */
    private fun endControl(): View {
        val circle = FrameLayout(this).apply {
            background = UiStyle.oval(MirzaTokens.record)
            isClickable = true
            contentDescription = tr("پایان ضبط", "Stop recording")
            setOnClickListener { RecorderService.stop(this@RecordActivity) }
            addView(View(context).apply { background = UiStyle.rect(Color.WHITE, dp(4)) }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(circle, LinearLayout.LayoutParams(dp(MirzaTokens.Size.END_CONTROL), dp(MirzaTokens.Size.END_CONTROL)))
            addView(text(tr("پایان", "Stop"), MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
        }
    }

    // ---- Showing the state ----------------------------------------------------------------------------

    private fun render(s: RecorderHub.State) {
        if (isFinishing || !::page.isInitialized) return
        val active = s.phase != RecorderHub.Phase.IDLE
        if (active) sawRecording = true
        // The recording ended: open what was recorded (or, for a clip, the recording it joined) and close this page.
        if (!active && sawRecording) {
            s.lastSaved?.let { saved ->
                startActivity(Intent(this, RecordingReviewActivity::class.java).putExtra(RecordingReviewActivity.EXTRA_ID, saved.id))
            }
            finish()
            return
        }
        if (s.online) kind = RecordKind.ONLINE
        val recording = s.phase == RecorderHub.Phase.RECORDING
        val what = when (kind) { RecordKind.ONLINE -> tr("صدای ویدیو", "Video audio"); RecordKind.CALL -> tr("تماس", "Call"); RecordKind.IN_PERSON -> tr("جلسهٔ حضوری", "In-person meeting") }
        statusChip.text = (if (recording || !active) tr("در حال ضبط · ", "Recording · ") else tr("مکث · ", "Paused · ")) + what
        statusChip.setTextColor(if (recording || !active) MirzaTokens.Accent.error else MirzaTokens.Accent.warning)
        statusChip.background = UiStyle.rect(MirzaTokens.alpha(if (recording || !active) MirzaTokens.error.main else MirzaTokens.warning.main, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.CHIP))
        clock.text = Dates.clock(s.elapsedMs)
        pauseCtl.icon.set(if (recording || !active) Icon.PAUSE else Icon.PLAY)
        pauseCtl.caption.text = if (recording || !active) tr("مکث", "Pause") else tr("ادامه", "Resume")
        val canMark = s.edit == null
        markCtl.root.visibility = if (canMark) View.VISIBLE else View.INVISIBLE
        noteCtl.root.visibility = if (canMark) View.VISIBLE else View.INVISIBLE
        // A written note is possible while paused too; only the voice note needs the microphone running.
        if (!recording && noteActive) endNote()
        val silencedWarning = if (active && s.micSilenced) silencedText() else null
        val warning = silencedWarning ?: s.notice ?: s.edit?.let { tr("این ضبط به ضبط قبلی اضافه می‌شود", "This recording is added to the earlier one") } ?: lowSpaceWarning()
        banner.visibility = if (warning == null) View.GONE else View.VISIBLE
        banner.text = warning.orEmpty()
        // The silenced warning is red and leads to the one setting that fixes it.
        banner.setTextColor(if (silencedWarning != null) MirzaTokens.Accent.error else MirzaTokens.Accent.warning)
        banner.background = UiStyle.rect(
            MirzaTokens.alpha(if (silencedWarning != null) MirzaTokens.error.main else MirzaTokens.warning.main, MirzaTokens.SOFT_BG),
            dp(MirzaTokens.Radius.SHAPE),
        )
        banner.isClickable = silencedWarning != null && !FlowAccessibilityService.isEnabled(this)
        banner.setOnClickListener(if (banner.isClickable) View.OnClickListener { CallState.openAccessibilitySettings(this) } else null)
        sourcesCard.visibility = if (s.online && active) View.VISIBLE else View.GONE
        systemMeter.level = s.systemMeter
        systemMeter.dimmed = s.systemNote != null
        micMeter.level = s.micMeter
        sourceNote.text = s.systemNote.orEmpty()
        sourceNote.visibility = if (s.systemNote == null) View.GONE else View.VISIBLE

        val id = s.item?.id ?: 0L
        if (active && id != liveItemId) {
            liveItemId = id
            liveReview = reviewStore.load(id)
            renderMarks()
        }
        // The timeline draws itself about 30 times a second; it only needs to know where the recording is.
        lastElapsedMs = s.elapsedMs
        lastElapsedAt = android.os.SystemClock.uptimeMillis()
        val wasRunning = timeline.running
        timeline.running = recording
        if (recording && !wasRunning) timeline.invalidate()
        renderLive(s)
    }

    private fun renderLive(s: RecorderHub.State) {
        val draft = s.liveText
        val shown = draft.ifEmpty { if (s.liveNote == null) tr("متن زنده با اولین کلمه‌ها اینجا می‌آید…", "Live text appears here with the first words…") else "" }
        if (shown != shownLiveText) {
            shownLiveText = shown
            liveText.text = shown
            liveText.setTextColor(if (draft.isEmpty()) MirzaTokens.textDisabled else MirzaTokens.textPrimary)
            liveScroll.post { liveScroll.fullScroll(View.FOCUS_DOWN) }
        }
        // No promise the app cannot keep: speakers are not named until the server sends them.
        val note = s.liveNote ?: if (draft.isNotEmpty()) tr("پیش‌نویس زنده · متن کامل بعد از پایان می‌آید", "Live draft · the full text comes after you stop") else ""
        if (note != liveNote.text.toString()) {
            liveNote.text = note
            liveNote.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /**
     * Android gave the microphone to the meeting or call app, so this recording is getting silence. With the
     * accessibility service on, Android lets Mirza record next to the call; without it, nothing can.
     */
    private fun silencedText(): String =
        if (!CallState.active(this)) {
            tr("صدایی از میکروفون نمی‌رسد؛ شاید برنامهٔ دیگری آن را گرفته است. اگر برنگشت، ضبط را تمام کنید و آن برنامه را ببندید.", "No sound is reaching the microphone; another app may have taken it. If it doesn't come back, stop the recording and close that app.")
        } else if (!FlowAccessibilityService.isEnabled(this)) {
            tr("صدایی ضبط نمی‌شود: اندروید میکروفون را به برنامهٔ جلسه داده است. برای ضبط کنار جلسه، «میرزا قلم» را در دسترس‌پذیری روشن کنید. (بزنید)", "Nothing is being recorded: Android gave the microphone to the meeting app. To record next to a meeting, turn on “Mirza Qalam” in Accessibility. (Tap)")
        } else {
            tr("صدایی ضبط نمی‌شود: اندروید میکروفون را به برنامهٔ جلسه داده است. اگر تا چند ثانیهٔ دیگر برنگشت، ضبط را تمام کنید و دوباره شروع کنید.", "Nothing is being recorded: Android gave the microphone to the meeting app. If it doesn't come back in a few seconds, stop the recording and start again.")
        }

    private var spaceCheckedAt = 0L
    private var spaceWarning: String? = null

    /** Only when the phone is nearly full: a recording should never end for lack of space unannounced. */
    private fun lowSpaceWarning(): String? {
        val now = System.currentTimeMillis()
        if (now - spaceCheckedAt > SPACE_CHECK_MS) {
            spaceCheckedAt = now
            val hours = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes / (BYTES_PER_SECOND * 3600) }.getOrDefault(99)
            spaceWarning = if (hours < 2) tr("جای خالی گوشی کم است؛ کمتر از دو ساعت ضبط جا دارد.", "The phone is low on space; less than two hours of recording fits.") else null
        }
        return spaceWarning
    }

    private fun renderMarks() {
        timeline.marks = liveReview.marks
        timeline.notes = liveReview.notes
        marksHost.removeAllViews()
        val rows = liveReview.marks.map { it.atMs to markRow(it) } + liveReview.notes.map { it.atMs to noteRow(it) }
        marksScroll.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        rows.sortedByDescending { it.first }.forEach { marksHost.addView(it.second) }
    }

    private fun markRow(m: Mark) = infoRow(m.atMs, Icon.MARK, MirzaTokens.Accent.warning, m.note.ifBlank { tr("نشانه", "Mark") }) { editMark(m) }
    private fun noteRow(n: VoiceNote) = infoRow(n.atMs, Icon.MIC, MirzaTokens.Accent.info, tr("یادداشت صوتی · ${Dates.duration(n.durationMs)}", "Voice note · ${Dates.duration(n.durationMs)}")) {}

    /** One mark or note: its icon, its time and its words, in one quiet line. */
    private fun infoRow(atMs: Long, icon: Icon, color: Int, words: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(40)
        background = pressable(context)
        setOnClickListener { onClick() }
        addView(IconView(context, icon, color).apply { isClickable = false }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
        addView(context.text(Dates.clock(atMs), MirzaTokens.Type.caption, color).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        addView(context.text(words, MirzaTokens.Type.body2).singleLine(), LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    // ---- Buttons --------------------------------------------------------------------------------------

    private fun onPauseTapped() {
        when (RecorderHub.state.phase) {
            RecorderHub.Phase.RECORDING -> RecorderService.pause(this)
            RecorderHub.Phase.PAUSED -> RecorderService.resume(this)
            RecorderHub.Phase.IDLE -> Unit
        }
    }

    /** A tap on the timeline: a mark at the moment under the finger (plan §5.3), not only at "now". */
    private fun addMarkFromTimeline(ms: Long) {
        val s = RecorderHub.state
        if (s.phase == RecorderHub.Phase.IDLE || s.edit != null || liveItemId == 0L) return
        addMarkAt(ms, "")
        Monitoring.event("record_mark", mapOf("from" to "timeline"))
        timeline.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun addMark() {
        val s = RecorderHub.state
        if (s.phase == RecorderHub.Phase.IDLE || s.edit != null || liveItemId == 0L) return
        addMarkAt(s.elapsedMs, "")
        Monitoring.event("record_mark")
        markCtl.root.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun editMark(m: Mark) {
        val input = EditText(this).apply { styleOutlined(); setText(m.note); hint = tr("یادداشت (اختیاری)", "Note (optional)"); minLines = 2 }
        MirzaDialog.show(
            this, tr("نشانه در ${Dates.clock(m.atMs)}", "Mark at ${Dates.clock(m.atMs)}"), null,
            listOf(
                DialogButton(tr("حذف نشانه", "Delete mark")) { liveReview = liveReview.removeMark(m.id); afterMarksChanged() },
                DialogButton(tr("ذخیره", "Save"), DialogButton.Style.PRIMARY) { liveReview = liveReview.editMark(m.id, input.text.toString().trim()); afterMarksChanged() },
            ),
            content = input,
        )
    }

    /** Puts a mark (with a note, or without) on the moment [atMs] of the running recording. */
    private fun addMarkAt(atMs: Long, note: String) {
        if (liveItemId == 0L) return
        liveReview = liveReview.addMark(atMs, note)
        afterMarksChanged()
    }

    private fun afterMarksChanged() {
        val id = liveItemId
        val r = liveReview
        if (id != 0L) io.execute { runCatching { reviewStore.save(id, r) } }
        renderMarks()
    }

    /** A tap opens the written note; holding the button records a voice note for as long as it is held. */
    private fun onNoteTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                v.parent.requestDisallowInterceptTouchEvent(true)
                noteTapAtMs = RecorderHub.state.elapsedMs
                main.postDelayed(holdForVoiceNote, HOLD_FOR_VOICE_MS)
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(holdForVoiceNote)
                if (noteActive) endNote() else openNoteSheet(noteTapAtMs)
            }
            MotionEvent.ACTION_CANCEL -> {
                main.removeCallbacks(holdForVoiceNote)
                endNote()
            }
        }
        return true
    }

    /** The written note belongs to the moment the button was pressed ([atMs]); the recording goes on while it is open. */
    private fun openNoteSheet(atMs: Long) {
        if (RecorderHub.state.phase == RecorderHub.Phase.IDLE || RecorderHub.state.edit != null || liveItemId == 0L) return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val input = EditText(this).apply {
            styleOutlined()
            hint = tr("یادداشت برای این لحظه…", "A note for this moment…")
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(MirzaTokens.paper)
                val r = dp(MirzaTokens.Radius.CARD).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(context.text(tr("یادداشت روی همین لحظه", "Note at this moment"), MirzaTokens.Type.h6), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(context.chip(Dates.clock(atMs), Tone.WARN))
            })
            addView(context.text(tr("ضبط ادامه دارد. برای یادداشت صوتی، دکمهٔ «یادداشت» را نگه دارید.", "The recording continues. For a voice note, hold the “Note” button."), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
            addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(context.primaryButton(tr("ذخیره", "Save")) {
                val text = input.text.toString().trim()
                if (text.isEmpty()) Snack.show(this@RecordActivity, tr("چیزی بنویسید", "Write something")) else { addMarkAt(atMs, text); dialog.dismiss() }
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        }
        dialog.setContentView(sheet)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.2f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
    }

    private fun beginNote(v: View) {
        val s = RecorderHub.state
        val session = RecorderHub.session
        if (s.phase != RecorderHub.Phase.RECORDING || session == null || liveItemId == 0L || noteActive) return
        val file = reviewStore.noteFile(liveItemId, "n-${System.currentTimeMillis()}.ogg")
        if (!session.startNote(file)) return
        noteFile = file
        noteActive = true
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        noteCtl.circle.background = UiStyle.oval(MirzaTokens.record)
        noteCtl.icon.set(Icon.NOTE, MirzaTokens.white)
        noteCtl.caption.text = tr("رها کنید", "Release")
    }

    private fun endNote() {
        if (!noteActive) return
        noteActive = false
        noteCtl.circle.background = UiStyle.oval(MirzaTokens.paper, MirzaTokens.buttonOutlined, dp(1))
        noteCtl.icon.set(Icon.NOTE, MirzaTokens.textPrimary)
        noteCtl.caption.text = tr("یادداشت", "Note")
        val file = noteFile
        noteFile = null
        val result = RecorderHub.session?.stopNote()
        if (result == null || file == null) { file?.delete(); return }
        val (startMs, durationMs) = result
        if (durationMs < MIN_NOTE_MS) {
            file.delete()
            Snack.show(this, tr("برای یادداشت صوتی، دکمه را نگه دارید", "For a voice note, hold the button"))
            return
        }
        liveReview = liveReview.addNote(startMs, durationMs, file.name)
        afterMarksChanged()
    }

    // ---- Small helpers ----------------------------------------------------------------------------------

    private class Ctl(val root: LinearLayout, val circle: FrameLayout, val icon: IconView, val caption: TextView)

    /** A 56 dp round button with its caption under it. */
    private fun control(icon: Icon, caption: String, tint: Int = MirzaTokens.textPrimary, onClick: () -> Unit): Ctl {
        val iconView = IconView(this, icon, tint).apply { isClickable = false }
        val circle = FrameLayout(this).apply {
            background = UiStyle.oval(MirzaTokens.paper, MirzaTokens.buttonOutlined, dp(1))
            isClickable = true
            contentDescription = caption
            setOnClickListener { onClick() }
            addView(iconView, FrameLayout.LayoutParams(dp(MirzaTokens.Size.ICON), dp(MirzaTokens.Size.ICON), Gravity.CENTER))
        }
        val label = text(caption, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(circle, LinearLayout.LayoutParams(dp(MirzaTokens.Size.CONTROL), dp(MirzaTokens.Size.CONTROL)))
            addView(label, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
        }
        return Ctl(root, circle, iconView, label)
    }

    private fun chipView() = TextView(this).apply {
        applyType(MirzaTokens.Type.label)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(28)
        setPadding(dp(10), 0, dp(10), 0)
    }

    companion object {
        /** Boolean extra: start recording as soon as the page opens. */
        const val EXTRA_START_NOW = "start_now"
        const val EXTRA_ONLINE = "online_meeting"
        /** [RecordKind] name: what is recorded, for the page's chip. */
        const val EXTRA_KIND = "kind"
        // "ضبط از این نقطه": the recording to add to, where, and whether the new sound replaces the old.
        private const val EXTRA_EDIT_TARGET = "edit_target"
        private const val EXTRA_EDIT_AT_MS = "edit_at_ms"
        private const val EXTRA_EDIT_OVERWRITE = "edit_overwrite"

        private const val REQ_MIC = 11
        private const val MIN_NOTE_MS = 600L
        private const val HOLD_FOR_VOICE_MS = 450L
        private const val MARKS_HEIGHT_DP = 112
        private const val TIMELINE_DP = 96
        private const val TIMELINE_LANDSCAPE_DP = 72
        /** The recorder reports every 100 ms; between reports the timeline moves on by itself, at most this far. */
        private const val MAX_GLIDE_MS = 150L
        private const val START_TIMEOUT_MS = 4_000L
        private const val SPACE_CHECK_MS = 30_000L
        private const val BYTES_PER_SECOND = 3_000L // Opus at 24 kbit/s

        /** Opens the page to record a clip into [target] at [atMs] ("ضبط از این نقطه"). */
        fun recordInto(context: Context, target: LibraryItem, atMs: Long, overwrite: Boolean): Intent =
            Intent(context, RecordActivity::class.java)
                .putExtra(EXTRA_EDIT_TARGET, target.id)
                .putExtra(EXTRA_EDIT_AT_MS, atMs)
                .putExtra(EXTRA_EDIT_OVERWRITE, overwrite)
    }
}

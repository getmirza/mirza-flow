package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType
import java.io.File
import java.util.concurrent.Executors

/**
 * «موج صدا و نشانه‌ها», the tool a recording's page opens: the recording laid out in time, with a zoomable waveform,
 * sections, marks and voice notes, the text under the playhead, and big controls within thumb reach. What belongs to
 * the file itself (its text, name, outputs, sharing, deleting) is on that page only. Marks, sections and notes are
 * kept apart from the audio file, so nothing here can damage the recording.
 */
class RecordingReviewActivity : Activity(), TimelineView.Listener {
    private var appliedDark = true
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var library: RecordingLibrary
    private lateinit var store: ReviewStore
    private val texts by lazy { LibraryTranscriber.get(this) }
    private val jalali by lazy { Prefs(this).usesJalali() }
    private val actions by lazy { RecordingActions(this, io) }

    private var item: LibraryItem? = null
    private var review = Review()
    private var peaks: Peaks? = null
    private var durationMs = 0L
    private var positionMs = 0L

    private var player: MediaPlayer? = null
    private var notePlayer: MediaPlayer? = null
    private var recorder: MediaRecorder? = null
    private var noteFile: File? = null
    private var noteStartedAt = 0L
    private var noteStartMs = 0L

    private var sentences: List<String> = emptyList()
    /** Whether each sentence starts a new line in the text, so the page keeps the writer's lines. */
    private var newLine = BooleanArray(0)
    private var starts = LongArray(0)
    /** The text as saved in the file (without title lines). */
    private var bodyText = ""
    private var blocks: List<FileText.Block> = emptyList()
    private var blockRanges: List<IntRange> = emptyList()
    private var sentenceBlock = IntArray(0)
    private var activeSentence = -1
    private var syncingZoom = false
    private var syncingSeek = false
    /** Open from the start where the page has the height for it and the text. */
    private var waveOpen = false

    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var overview: OverviewView
    private lateinit var timeline: TimelineView
    private lateinit var zoom: SeekBar
    private lateinit var play: IconView
    private lateinit var holdButton: LinearLayout
    private lateinit var holdLabel: TextView
    private lateinit var transcriptScroll: ScrollView
    /** The transcript's scroll view with its fast-scroll thumb; hidden as a whole when there is no text to show. */
    private lateinit var transcriptFrame: View
    private lateinit var transcriptView: TextView
    private lateinit var transcriptEmpty: TextView
    private lateinit var waveBox: LinearLayout
    private lateinit var waveToggle: TextView
    private lateinit var seek: SeekBar
    private lateinit var timeLabel: TextView

    private val textListener: () -> Unit = {
        // The text may have brought a new title (the file was renamed): read the file again too, off the main thread.
        runCatching {
            io.execute {
                val fresh = item?.let { library.get(it.id) }
                main.post {
                    if (!isDestroyed) {
                        if (fresh != null && fresh.name != item?.name) { item = fresh; bindItem() }
                        loadTranscript()
                    }
                }
            }
        }
    }
    private val ticker = object : Runnable {
        override fun run() {
            tick()
            main.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        library = RecordingLibrary(this)
        store = ReviewStore(File(filesDir, "review"))
        window.statusBarColor = BG
        window.navigationBarColor = BG
        val id = intent.getLongExtra(EXTRA_ID, -1)
        positionMs = savedInstanceState?.getLong(STATE_POSITION) ?: intent.getLongExtra(EXTRA_AT_MS, 0L)
        waveOpen = resources.configuration.screenHeightDp >= WAVE_MIN_SCREEN_DP
        setContentView(buildUi())
        texts.addListener(textListener)
        io.execute {
            val found = library.get(id)
            if (found == null) { main.post { toast(tr("این ضبط پیدا نشد", "This recording wasn't found")); finish() }; return@execute }
            val loaded = store.load(id)
            val duration = library.durationMs(found)
            main.post {
                if (isDestroyed) return@post
                item = found; review = loaded; durationMs = duration
                bindItem(); bindReview()
                loadTranscript()
            }
            val p = PeakExtractor.load(this, found)
            main.post {
                if (isDestroyed) return@post
                peaks = p
                if (p != null && durationMs <= 0) durationMs = p.durationMs
                if (p == null) timeline.emptyMessage = tr("موج صدا ساخته نشد؛ پخش و نشانه‌ها کار می‌کنند", "The waveform couldn't be made; playback and marks still work")
                bindItem(); loadTranscript()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(STATE_POSITION, positionMs)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildUi()
    }

    /** Rebuilds the whole page (rotation, or a changed light/dark choice) where it was. */
    private fun rebuildUi() {
        val vp = timelineViewport()
        appliedDark = Appearance.apply(this)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
        timelineRestore(vp)
        bindItem(); bindReview(); renderTranscriptState()
    }

    override fun onResume() {
        super.onResume()
        if (Appearance.changed(this, appliedDark)) rebuildUi()
        main.post(ticker)
    }

    override fun onPause() {
        main.removeCallbacks(ticker)
        player?.takeIf { it.isPlaying }?.pause()
        notePlayer?.takeIf { it.isPlaying }?.stop()
        updatePlayIcon()
        if (recorder != null) finishNote()
        super.onPause()
    }

    override fun onDestroy() {
        texts.removeListener(textListener)
        runCatching { player?.release() }
        runCatching { notePlayer?.release() }
        io.shutdown()
        super.onDestroy()
    }

    // ---- UI -------------------------------------------------------------------------------

    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setBackgroundColor(BG)
            setPadding(dp(16), 0, dp(16), dp(8))
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int; val left: Int; val right: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    top = b.top; bottom = b.bottom; left = b.left; right = b.right
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom; left = insets.systemWindowInsetLeft; right = insets.systemWindowInsetRight }
                }
                v.setPadding(dp(16) + left, top, dp(16) + right, bottom + dp(8))
                insets
            }
        }

        // The text comes first; the player (with the full waveform on demand) sits under it.
        // Spacing: 16 at the edges, 12 between the parts.
        val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(topBar())
        textColumn.addView(transcriptCard(), LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(GAP) })

        val player = playerCard()
        if (landscape) {
            root.addView(textColumn, LinearLayout.LayoutParams(0, MATCH, 3f))
            ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(player) }.let {
                root.addView(it, LinearLayout.LayoutParams(0, MATCH, 2f).apply { marginStart = dp(GAP); topMargin = dp(GAP) })
            }
        } else {
            root.addView(textColumn, LinearLayout.LayoutParams(MATCH, 0, 1f))
            root.addView(player, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
        }
        return root
    }

    /** Position bar, the full waveform (hidden until asked for), and the buttons. */
    private fun playerCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(GAP), dp(GAP), dp(GAP), dp(GAP))
        }

        timeLabel = label("", MirzaTokens.Type.caption, MUTED).apply { textDirection = View.TEXT_DIRECTION_LTR }
        seek = SeekBar(this).apply {
            styleMirza()
            max = 1000
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (syncingSeek || !fromUser || durationMs <= 0) return
                    seekTo(durationMs * p / 1000)
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        }
        waveToggle = label(if (waveOpen) tr("بستن موج", "Close waveform") else tr("موج کامل", "Full waveform"), MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            setOnClickListener { setWaveOpen(!waveOpen) }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(timeLabel)
        bar.addView(seek, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        bar.addView(waveToggle, LinearLayout.LayoutParams(WRAP, dp(40)))
        card.addView(bar)

        overview = OverviewView(this).apply {
            onMove = { ms -> timeline.viewport.centerOn(ms); timeline.invalidate(); refreshViews() }
        }
        timeline = TimelineView(this).apply { listener = this@RecordingReviewActivity }
        overview.viewport = timeline.viewport
        waveBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (waveOpen) View.VISIBLE else View.GONE }
        waveBox.addView(overview, LinearLayout.LayoutParams(MATCH, dp(32)).apply { topMargin = dp(4) })
        waveBox.addView(timeline, LinearLayout.LayoutParams(MATCH, dp(WAVE_HEIGHT_DP)).apply { topMargin = dp(8) })
        waveBox.addView(zoomRow(), LinearLayout.LayoutParams(MATCH, dp(36)).apply { topMargin = dp(4) })
        card.addView(waveBox, LinearLayout.LayoutParams(MATCH, WRAP))

        card.addView(controlsRow(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
        return card
    }

    private fun setWaveOpen(open: Boolean) {
        waveOpen = open
        waveBox.visibility = if (open) View.VISIBLE else View.GONE
        waveToggle.text = if (open) tr("بستن موج", "Close waveform") else tr("موج کامل", "Full waveform")
        if (open) { timeline.invalidate(); overview.invalidate() }
    }

    private fun topBar(): View {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, 44, description = tr("بازگشت", "Back")) { finish() })
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        titleView = label("", MirzaTokens.Type.caption, MUTED).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        column.addView(label(tr("موج صدا و نشانه‌ها", "Waveform and marks"), MirzaTokens.Type.subtitle1, TEXT)); column.addView(titleView)
        bar.addView(column, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(iconButton(Icon.MORE, 44, description = tr("گزینه‌های بیشتر", "More options")) { showMenu() })
        return bar
    }

    private fun zoomRow(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        row.addView(iconButton(Icon.MINUS, 36, MUTED, iconDp = 20, description = tr("کوچک‌نمایی", "Zoom out")) { zoom.progress = (zoom.progress - 150).coerceAtLeast(0) })
        zoom = SeekBar(this).apply {
            styleMirza()
            max = 1000
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (syncingZoom) return
                    val vp = timeline.viewport
                    val anchor = if (positionMs in vp.startMs..vp.endMs) positionMs else vp.startMs + vp.spanMs / 2
                    vp.setZoomLevel(p / 1000f, anchor)
                    timeline.invalidate(); overview.invalidate()
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        }
        row.addView(zoom, LinearLayout.LayoutParams(0, MATCH, 1f))
        row.addView(iconButton(Icon.PLUS, 36, MUTED, iconDp = 20, description = tr("بزرگ‌نمایی", "Zoom in")) { zoom.progress = (zoom.progress + 150).coerceAtMost(1000) })
        return row
    }

    private fun controlsRow(): View {
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        transport.addView(iconButton(Icon.BACK15, 48, iconDp = 32, description = tr("۱۵ ثانیه عقب", "Back 15 seconds")) { seekBy(-15_000) })
        play = IconView(this, Icon.PLAY, MirzaTokens.onInk).apply {
            background = UiStyle.rect(MirzaTokens.ink, dp(32))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setOnClickListener { togglePlay() }
        }
        transport.addView(play, LinearLayout.LayoutParams(dp(60), dp(60)).apply { setMargins(dp(14), 0, dp(14), 0) })
        transport.addView(iconButton(Icon.FORWARD15, 48, iconDp = 32, description = tr("۱۵ ثانیه جلو", "Forward 15 seconds")) { seekBy(15_000) })

        val markButton = pill(Icon.MARK, tr("نشانه", "Mark"), outlined = true).apply { setOnClickListener { addMark() } }
        holdButton = pill(Icon.MIC, tr("نگه دارید: یادداشت", "Hold: note"), outlined = false)
        holdLabel = holdButton.getChildAt(1) as TextView
        wireHold(holdButton)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(transport, LinearLayout.LayoutParams(MATCH, WRAP))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(markButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        row.addView(holdButton, LinearLayout.LayoutParams(0, dp(48), 1.5f))
        col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        return col
    }

    private fun transcriptCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(GAP), dp(GAP), dp(GAP), dp(GAP))
        }
        transcriptView = TextView(this).apply {
            applyType(MirzaTokens.Type.body1)
            setTextColor(MirzaTokens.textSecondary)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            // Holding a word selects it, to copy a part; a short tap still plays from that sentence.
            setTextIsSelectable(true)
            isClickable = true
            val tap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapUp(e: MotionEvent): Boolean { tappedTranscript(e.x, e.y); return true }
            })
            setOnTouchListener { _, e -> tap.onTouchEvent(e); false }
        }
        transcriptScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(transcriptView) }
        // A long text gets a draggable fast-scroll thumb on its edge. The frame is what hides with the text, so it takes no space.
        transcriptFrame = FastScrollThumb.wrap(transcriptScroll)
        card.addView(transcriptFrame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        transcriptEmpty = label("", MirzaTokens.Type.body2, MUTED).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        card.addView(transcriptEmpty, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return card
    }

    // ---- Binding --------------------------------------------------------------------------

    private fun bindItem() {
        val it = item ?: return
        titleView.text = FileMeta.title(it.name, jalali, madeSec = it.createdSec)
        timeline.setDuration(durationMs)
        timeline.peaks = peaks
        overview.peaks = peaks
        zoom.isEnabled = durationMs > Viewport.MIN_SPAN_MS
        zoom.progress = (timeline.viewport.zoomLevel() * 1000).toInt()
        seek.isEnabled = durationMs > 0
        refreshViews()
    }

    private fun bindReview() {
        timeline.review = review
        rebuildBlocks()
    }

    private fun refreshViews() {
        timeline.playheadMs = positionMs
        overview.playheadMs = positionMs
        overview.invalidate()
        if (::seek.isInitialized) {
            syncingSeek = true
            seek.progress = if (durationMs > 0) (positionMs * 1000 / durationMs).toInt().coerceIn(0, 1000) else 0
            syncingSeek = false
            timeLabel.text = Dates.clock(positionMs) + " / " + Dates.clock(durationMs.coerceAtLeast(0))
        }
        highlight()
    }

    private fun updatePlayIcon() {
        if (::play.isInitialized) play.set(if (player?.isPlaying == true) Icon.PAUSE else Icon.PLAY)
    }

    private fun timelineViewport(): Pair<Long, Long>? = if (::timeline.isInitialized) timeline.viewport.startMs to timeline.viewport.spanMs else null

    private fun timelineRestore(vp: Pair<Long, Long>?) {
        timeline.setDuration(durationMs)
        if (vp != null) timeline.viewport.restore(vp.first, vp.second)
    }

    // ---- Playback -------------------------------------------------------------------------

    private fun tick() {
        val mp = player ?: return
        if (mp.isPlaying) {
            positionMs = mp.currentPosition.toLong()
            timeline.viewport.follow(positionMs)
            refreshViews()
        } else {
            updatePlayIcon()
        }
    }

    private fun togglePlay() {
        val it = item ?: return
        stopNote()
        var mp = player
        if (mp == null) {
            mp = try {
                MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
                    setDataSource(this@RecordingReviewActivity, it.uri)
                    setOnCompletionListener { positionMs = durationMs; updatePlayIcon(); refreshViews() }
                    prepare()
                }
            } catch (e: Exception) {
                AppLog.e("review", "player failed", e)
                toast(tr("پخش این فایل ممکن نشد", "This file can't be played"))
                return
            }
            if (durationMs <= 0) { durationMs = mp.duration.toLong(); bindItem() }
            player = mp
        }
        if (mp.isPlaying) {
            mp.pause()
        } else {
            if (positionMs >= durationMs - 200) positionMs = 0
            mp.seekTo(positionMs.toInt())
            mp.start()
        }
        updatePlayIcon()
    }

    private fun seekTo(ms: Long) {
        positionMs = ms.coerceIn(0, durationMs.coerceAtLeast(0))
        player?.seekTo(positionMs.toInt())
        refreshViews()
    }

    private fun seekBy(deltaMs: Long) = seekTo(positionMs + deltaMs)

    // ---- Timeline callbacks ---------------------------------------------------------------

    override fun onSeek(ms: Long) = seekTo(ms)

    override fun onViewportChanged() {
        overview.invalidate()
        if (::zoom.isInitialized && !zoom.isPressed) {
            syncingZoom = true
            zoom.progress = (timeline.viewport.zoomLevel() * 1000).toInt()
            syncingZoom = false
        }
    }

    override fun onMark(mark: Mark) {
        MirzaSheet.show(
            this,
            tr("نشانه · ", "Mark · ") + Dates.clock(mark.atMs),
            listOf(
                SheetItem(Icon.PLAY, tr("رفتن به این نقطه", "Go to this point")) { seekTo(mark.atMs) },
                SheetItem(Icon.PENCIL, if (mark.note.isBlank()) tr("افزودن یادداشت", "Add note") else tr("ویرایش یادداشت", "Edit note")) {
                    askText(tr("یادداشت نشانه", "Mark note"), mark.note, tr("ذخیره", "Save")) { changeReview { r -> r.editMark(mark.id, it) } }
                },
                SheetItem(Icon.TRASH, tr("حذف نشانه", "Delete mark"), danger = true) { changeReview { it.removeMark(mark.id) } },
            ),
            subtitle = mark.note.ifBlank { null },
        )
    }

    override fun onNote(note: VoiceNote) {
        MirzaSheet.show(
            this,
            tr("یادداشت صوتی · ", "Voice note · ") + Dates.clock(note.durationMs),
            listOf(
                SheetItem(Icon.PLAY, tr("پخش یادداشت", "Play note")) { playNote(note) },
                SheetItem(Icon.ARROW_START, tr("رفتن به این نقطه", "Go to this point")) { seekTo(note.atMs) },
                SheetItem(Icon.TRASH, tr("حذف یادداشت", "Delete note"), danger = true) {
                    stopNote(); changeReview { it.removeNote(note.id) }; item?.let { i -> store.noteFile(i.id, note.fileName).delete() }
                },
            ),
        )
    }

    override fun onSection(section: Section) {
        MirzaSheet.show(
            this,
            section.title,
            listOf(
                SheetItem(Icon.PLAY, tr("رفتن به ابتدای بخش", "Go to the start of the section")) { seekTo(section.atMs) },
                SheetItem(Icon.RENAME, tr("تغییر نام بخش", "Rename section")) {
                    askText(tr("نام بخش", "Section name"), section.title, tr("ذخیره", "Save")) { changeReview { r -> r.renameSection(section.id, it.ifBlank { section.title }) } }
                },
                SheetItem(Icon.TRASH, tr("حذف بخش", "Delete section"), danger = true) { changeReview { it.removeSection(section.id) } },
            ),
        )
    }

    // ---- Marks, sections, voice notes -----------------------------------------------------

    private fun changeReview(block: (Review) -> Review) {
        review = block(review)
        timeline.review = review
        rebuildBlocks()
        val id = item?.id ?: return
        val snapshot = review
        io.execute { runCatching { store.save(id, snapshot) }.onFailure { AppLog.e("review", "saving marks failed", it) } }
    }

    private fun addMark() {
        if (item == null) return
        val at = positionMs
        changeReview { it.addMark(at) }
        timeline.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
        toast(tr("نشانه در ${Dates.clock(at)} گذاشته شد؛ برای افزودن یادداشت روی آن بزنید", "Mark added at ${Dates.clock(at)}; tap it to add a note"))
    }

    private fun addSection() {
        val at = positionMs
        askText(tr("نام بخش تازه از ${Dates.clock(at)}", "Name of the new section from ${Dates.clock(at)}"), tr("بخش ${review.sections.size + 1}", "Section ${review.sections.size + 1}"), tr("افزودن", "Add")) { name ->
            changeReview { it.addSection(at, name.ifBlank { tr("بخش ${review.sections.size + 1}", "Section ${review.sections.size + 1}") }) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun wireHold(button: View) {
        button.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { v.parent?.requestDisallowInterceptTouchEvent(true); startNote(); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { finishNote(); true }
                else -> true
            }
        }
    }

    private fun startNote() {
        val it = item ?: return
        if (RecorderHub.state.phase != RecorderHub.Phase.IDLE) { toast(tr("ضبط دیگری در جریان است؛ آن را تمام کنید", "Another recording is running; stop it first")); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        player?.takeIf { p -> p.isPlaying }?.pause()
        updatePlayIcon()
        stopNote()
        val file = store.noteFile(it.id, "n-${System.currentTimeMillis()}.m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1); r.setAudioSamplingRate(16_000); r.setAudioEncodingBitRate(32_000)
            r.setOutputFile(file.absolutePath)
            r.prepare(); r.start()
        } catch (e: Exception) {
            AppLog.e("review", "voice note could not start", e)
            runCatching { r.release() }; file.delete()
            toast(tr("میکروفون در دسترس نیست", "The microphone isn't available"))
            return
        }
        recorder = r; noteFile = file; noteStartedAt = System.currentTimeMillis(); noteStartMs = positionMs
        holdButton.background = UiStyle.rect(MirzaTokens.error.main, dp(MirzaTokens.Radius.SHAPE))
        holdLabel.text = tr("در حال ضبط… رها کنید", "Recording… release")
        holdButton.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun finishNote() {
        val r = recorder ?: return
        recorder = null
        val file = noteFile; noteFile = null
        val length = System.currentTimeMillis() - noteStartedAt
        val ok = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        holdButton.background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, 0.28f), dp(MirzaTokens.Radius.SHAPE))
        holdLabel.text = tr("نگه دارید: یادداشت", "Hold: note")
        if (file == null) return
        if (!ok || length < MIN_NOTE_MS) {
            file.delete()
            toast(tr("برای یادداشت صوتی، دکمه را نگه دارید و حرف بزنید", "For a voice note, hold the button and speak"))
            return
        }
        val at = noteStartMs
        changeReview { it.addNote(at, length, file.name) }
    }

    private fun playNote(note: VoiceNote) {
        val it = item ?: return
        player?.takeIf { p -> p.isPlaying }?.pause()
        updatePlayIcon()
        stopNote()
        val file = store.noteFile(it.id, note.fileName)
        if (!file.isFile) { toast(tr("فایل این یادداشت پیدا نشد", "This note's file wasn't found")); return }
        notePlayer = runCatching {
            MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { timeline.playingNoteId = null }
                prepare(); start()
            }
        }.getOrNull()
        timeline.playingNoteId = if (notePlayer != null) note.id else null
    }

    private fun stopNote() {
        runCatching { notePlayer?.release() }
        notePlayer = null
        if (::timeline.isInitialized) timeline.playingNoteId = null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) toast(tr("برای یادداشت صوتی، دسترسی به میکروفون لازم است", "Voice notes need microphone access"))
        else if (requestCode == REQ_MIC) toast(tr("حالا دکمه‌ی یادداشت را نگه دارید", "Now hold the note button"))
    }

    @Deprecated("Activity-based result API; this screen is a plain Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // Android's answer to «may میرزا قلم change this file?» (a recording from before a reinstall).
        actions.onActivityResult(requestCode, resultCode)
    }

    // ---- Transcript -----------------------------------------------------------------------

    private fun loadTranscript() {
        val it = item ?: return
        io.execute {
            // The shared file, else the app's own copy.
            val read = if (texts.job(it).done) RecordingTexts.get(this).read(it) else RecordingTexts.Result.None
            val body = (read as? RecordingTexts.Result.Found)?.let { found -> TranscriptDoc.body(found.markdown) }.orEmpty()
            main.post {
                if (isDestroyed) return@post
                setTranscript(body)
                renderTranscriptState()
            }
        }
    }

    private fun setTranscript(body: String) {
        bodyText = body
        rebuildBlocks()
    }

    /** Recomputes what the page shows: the sentences with the marks, sections and notes between them. */
    private fun rebuildBlocks() {
        sentences = TranscriptSync.sentences(bodyText)
        newLine = TranscriptSync.startsLine(bodyText, sentences)
        starts = TranscriptSync.starts(sentences, durationMs, peaks)
        blocks = FileText.blocks(sentences, starts, review)
        activeSentence = -1
        renderTranscript()
    }

    private fun markerText(block: FileText.Block): String {
        val clock = Dates.clock(block.atMs)
        val text = when (block.kind) {
            FileText.Kind.SECTION -> block.text
            FileText.Kind.MARK -> tr("نشانه · $clock", "Mark · $clock") + if (block.text.isNotBlank()) " — ${block.text}" else ""
            FileText.Kind.NOTE -> {
                val length = review.notes.firstOrNull { it.id == block.ref }?.durationMs ?: 0L
                tr("یادداشت صوتی · $clock", "Voice note · $clock") + if (length > 0) " · ${Dates.clock(length)}" else ""
            }
            FileText.Kind.SENTENCE -> block.text
        }
        return isolateDigits(text)
    }

    private fun renderTranscript() {
        if (!::transcriptView.isInitialized) return
        val sb = SpannableStringBuilder()
        val ranges = ArrayList<IntRange>(blocks.size)
        val sentenceAt = IntArray(sentences.size) { -1 }
        blocks.forEachIndexed { n, block ->
            val isSentence = block.kind == FileText.Kind.SENTENCE
            if (sb.isNotEmpty() && sb.last() != '\n') sb.append(if (isSentence && !newLine.getOrElse(block.index) { false }) " " else "\n")
            val start = sb.length
            sb.append(if (isSentence) block.text else markerText(block))
            val end = sb.length
            ranges += start until end
            if (isSentence) sentenceAt[block.index] = n
            else {
                val color = if (block.kind == FileText.Kind.MARK) MirzaTokens.Accent.warning else MirzaTokens.Accent.primary
                sb.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(BackgroundColorSpan(MirzaTokens.alpha(color, 0.14f)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (block.kind == FileText.Kind.SECTION) sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append('\n')
            }
        }
        // Headings, lists, checklists and bold read as they do in the editor, with their marks hidden (plan §5.7).
        MarkdownStyler.style(sb)
        blockRanges = ranges
        sentenceBlock = sentenceAt
        val active = sentenceBlock.getOrNull(activeSentence)?.let { blockRanges.getOrNull(it) }
        if (active != null && !active.isEmpty()) {
            sb.setSpan(BackgroundColorSpan(MirzaTokens.alpha(MirzaTokens.primary.main, 0.22f)), active.first, active.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(TEXT), active.first, active.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        transcriptView.text = sb
    }

    private fun renderTranscriptState() {
        if (!::transcriptView.isInitialized) return
        val has = sentences.isNotEmpty()
        transcriptFrame.visibility = if (has) View.VISIBLE else View.GONE
        transcriptEmpty.visibility = if (has) View.GONE else View.VISIBLE
        // Getting the text is on the file's own page.
        transcriptEmpty.text = tr("متن این ضبط اینجا، کنار نشانه‌ها می‌آید.", "This recording's text shows here, beside the marks.")
    }

    private fun highlight() {
        if (sentences.isEmpty()) return
        val i = TranscriptSync.indexAt(starts, positionMs)
        if (i == activeSentence) return
        activeSentence = i
        renderTranscript()
        if (player?.isPlaying == true) transcriptView.post {
            val layout = transcriptView.layout ?: return@post
            val r = sentenceBlock.getOrNull(i)?.let { blockRanges.getOrNull(it) } ?: return@post
            val y = layout.getLineTop(layout.getLineForOffset(r.first))
            transcriptScroll.smoothScrollTo(0, (y - transcriptScroll.height / 3).coerceAtLeast(0))
        }
    }

    /** A tap on a sentence plays from there; a tap on a mark, section or voice note opens its menu. */
    private fun tappedTranscript(x: Float, y: Float) {
        val layout = transcriptView.layout ?: return
        val line = layout.getLineForVertical((y - transcriptView.totalPaddingTop).toInt())
        val offset = layout.getOffsetForHorizontal(line, x - transcriptView.totalPaddingLeft)
        val n = blockRanges.indexOfFirst { offset in it.first..it.last + 1 }
        val block = blocks.getOrNull(n) ?: return
        when (block.kind) {
            FileText.Kind.SENTENCE -> starts.getOrNull(block.index)?.let { seekTo(it) }
            FileText.Kind.MARK -> review.marks.firstOrNull { it.id == block.ref }?.let { onMark(it) }
            FileText.Kind.NOTE -> review.notes.firstOrNull { it.id == block.ref }?.let { onNote(it) }
            FileText.Kind.SECTION -> review.sections.firstOrNull { it.id == block.ref }?.let { onSection(it) }
        }
    }

    // ---- Menu --------------------------------------------------------------------------------

    private fun showMenu() {
        val it = item ?: return
        val at = Dates.clock(positionMs)
        val items = listOf(
            SheetItem(Icon.SECTION, tr("افزودن بخش از $at", "Add a section from $at")) { addSection() },
            SheetItem(Icon.RECORD, tr("ضبط از $at", "Record from $at")) { askRecordFrom() },
            SheetItem(Icon.MOVE, tr("انتقال به پوشه‌ی دیگر", "Move to another folder")) { actions.askMove(it) },
        )
        MirzaSheet.show(this, FileMeta.title(it.name, jalali, madeSec = it.createdSec), items)
    }

    private fun askRecordFrom() {
        val it = item ?: return
        val at = positionMs
        if (!it.canSplice) return toast(tr("این ضبط از نسخه‌ی قدیمی اپ آمده و نمی‌شود وسطش ضبط کرد", "This recording comes from an old version of the app; you can't record into it"))
        fun go(overwrite: Boolean) {
            if (Recorder.isActive) return toast(tr("اول ضبطی را که در جریان است تمام کنید", "First stop the recording that is running"))
            // The recording page asks for the microphone itself, records the clip, and comes back to this file when done.
            startActivity(RecordActivity.recordInto(this, it, at, overwrite))
            finish()
        }
        MirzaSheet.show(this, tr("ضبط از لحظه‌ی ${Dates.clock(at)}", "Record from ${Dates.clock(at)}"), listOf(
            SheetItem(Icon.PLUS, tr("درج", "Insert"), tr("صدای جدید همان‌جا وارد می‌شود و بقیه‌ی ضبط عقب می‌رود", "The new sound goes in right there and the rest of the recording moves later")) { go(false) },
            SheetItem(Icon.REFRESH, tr("جایگزینی", "Replace"), tr("صدای جدید روی همان بخش از ضبط می‌نشیند", "The new sound replaces that part of the recording")) { go(true) },
        ))
    }

    private fun askText(titleText: String, initial: String, positive: String, onDone: (String) -> Unit) =
        MirzaDialog.askText(this, titleText, initial, positive, onDone = onDone)

    // ---- Small helpers --------------------------------------------------------------------

    private fun label(text: String, style: MirzaTokens.TextStyle, color: Int) = TextView(this).apply {
        this.text = text
        applyType(style)
        setTextColor(color)
    }

    private fun iconButton(icon: Icon, sizeDp: Int, tint: Int = TEXT, iconDp: Int = 24, description: String? = null, onClick: () -> Unit) = IconView(this, icon, tint).apply {
        val pad = dp((sizeDp - iconDp) / 2)
        setPadding(pad, pad, pad, pad)
        contentDescription = description
        background = pressable(this@RecordingReviewActivity)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        setOnClickListener { onClick() }
    }

    private fun pill(icon: Icon, text: String, outlined: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        background = if (outlined) UiStyle.outlinedBg(this@RecordingReviewActivity) else UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, 0.28f), dp(MirzaTokens.Radius.SHAPE))
        addView(IconView(this@RecordingReviewActivity, icon, if (outlined) TEXT else MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(label(text, MirzaTokens.Type.button, if (outlined) TEXT else MirzaTokens.Accent.primary).apply { setPadding(dp(8), 0, 0, 0); maxLines = 1 })
    }

    private fun toast(msg: String) = Snack.show(this, msg)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_ID = "recording_id"
        private const val EXTRA_AT_MS = "at_ms"

        /** The tool for recording [id], standing at [atMs]. */
        fun intent(context: Context, id: Long, atMs: Long = 0): Intent =
            Intent(context, RecordingReviewActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_AT_MS, atMs)

        private const val STATE_POSITION = "position"
        private const val REQ_MIC = 12
        private const val MIN_NOTE_MS = 600L
        private const val GAP = 12
        private const val WAVE_HEIGHT_DP = 160
        private const val WAVE_MIN_SCREEN_DP = 700
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val BG get() = MirzaTokens.background
        private val CARD get() = MirzaTokens.paper
        private val TEXT get() = MirzaTokens.textPrimary
        private val MUTED get() = MirzaTokens.textSecondary
    }
}

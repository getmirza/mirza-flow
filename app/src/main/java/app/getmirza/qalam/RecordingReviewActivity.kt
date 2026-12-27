package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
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
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.UiStyle.styleOutlined
import java.io.File
import java.util.concurrent.Executors

/**
 * One recording, laid out in time: a zoomable waveform with sections, marks and voice notes, the
 * transcript under the playhead, and big controls within thumb reach. Meant for going through a
 * meeting, not for editing audio. Marks, sections and notes are kept apart from the audio file, so
 * nothing here can damage the recording.
 */
class RecordingReviewActivity : Activity(), TimelineView.Listener {
    private var appliedDark = true
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var library: RecordingLibrary
    private lateinit var store: ReviewStore
    private val texts by lazy { LibraryTranscriber.get(this) }
    private val jalali by lazy { Prefs(this).usesJalali() }
    private val api by lazy { MirzaApi(Prefs(this)) }
    private val actions by lazy { RecordingActions(this, io) }
    private val outputs by lazy { FileOutputs.get(this) }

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
    /** The text as saved in the file (without title lines); what the editor starts from. */
    private var bodyText = ""
    private var blocks: List<FileText.Block> = emptyList()
    private var blockRanges: List<IntRange> = emptyList()
    private var sentenceBlock = IntArray(0)
    private var activeSentence = -1
    private var suggestionDismissed = false
    private var syncingZoom = false
    private var syncingSeek = false
    private var editing = false
    private var waveOpen = false
    private var saving = false

    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var originalRow: TextView
    private lateinit var suggestion: LinearLayout
    private lateinit var suggestionText: TextView
    /** «روی گوشی نوشته شد» and «دوباره با مدل آنلاین», under the title of a text the phone wrote ([PhoneText.row]). */
    private lateinit var phoneRow: LinearLayout
    private lateinit var phoneRowText: TextView
    private lateinit var phoneRowAction: TextView
    /** The summary saved in the text file (Markdown), or null. */
    private var summary: String? = null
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
    private lateinit var transcriptEmpty: LinearLayout
    private lateinit var transcriptEmptyText: TextView
    private lateinit var transcriptAction: TextView
    private lateinit var hint: TextView
    private lateinit var editor: EditText
    private lateinit var editorScroll: ScrollView
    private lateinit var editAction: TextView
    /** «پردازش» and the outputs (minutes, booklet, translations); shared with the page of a link or document. */
    private lateinit var panel: OutputsPanel
    /** The text file as last read (null while there is none). */
    private var markdownDoc: String? = null
    /** A text was made for this recording but cannot be read on this phone; it can come back from the account. */
    private var textLost = false
    private lateinit var cancelAction: TextView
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
                        loadTranscript(); renderTranscriptState(); renderSuggestion()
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
        positionMs = savedInstanceState?.getLong(STATE_POSITION) ?: 0L
        setContentView(buildUi())
        registerBack()
        texts.addListener(textListener)
        outputs.addListener(textListener)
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

    /** Rebuilds the whole page (rotation, or a changed light/dark choice) and keeps the half-typed text. */
    private fun rebuildUi() {
        val vp = timelineViewport()
        val draft = if (editing && ::editor.isInitialized) editor.text.toString() else null
        appliedDark = Appearance.apply(this)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
        timelineRestore(vp)
        bindItem(); bindReview(); renderTranscriptState(); renderTranscript()
        if (draft != null) showEditor(draft)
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
        // Leaving the app mid-edit: save now, not in three seconds (the editor stays open).
        if (editing && hasUnsavedEdit()) saveEdit(leave = false)
        if (::editorBar.isInitialized) editorBar.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        texts.removeListener(textListener)
        outputs.removeListener(textListener)
        // Why the online text did not come was on the page; it is not shown again the next time.
        item?.let { runCatching { io.execute { texts.seenRedoError(it) } } }
        runCatching { player?.release() }
        runCatching { notePlayer?.release() }
        main.removeCallbacks(autoSave)
        if (::editorBar.isInitialized) editorBar.destroy()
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
        suggestion = suggestionRow()
        textColumn.addView(suggestion, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
        phoneRow = phoneRow()
        textColumn.addView(phoneRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
        textColumn.addView(transcriptCard(), LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(GAP) })

        // The bottom section (owner, 3 Nov): what can be done with the file — its outputs and «پردازش» — then the
        // player, together under the text, so the top of the page is the title and the text only.
        panel = OutputsPanel(this)
        panel.onNewTitle = { name -> item?.let { actions.rename(it, name) { updated -> if (updated != null) { item = updated; bindItem() } } } }
        val player = playerCard()
        bottomSection = if (landscape) {
            root.addView(textColumn, LinearLayout.LayoutParams(0, MATCH, 3f))
            ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(player) }.also {
                root.addView(it, LinearLayout.LayoutParams(0, MATCH, 2f).apply { marginStart = dp(GAP); topMargin = dp(GAP) })
            }
        } else {
            root.addView(textColumn, LinearLayout.LayoutParams(MATCH, 0, 1f))
            player.also { root.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) }) }
        }
        // The formatting bar sits at the bottom, so it rides on top of the keyboard while editing.
        editorBar = EditorBar(this, editor, Prefs(this), api, from = "editor", askMicrophone = {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_EDITOR_MIC)
        })
        editorBar.view.visibility = View.GONE
        if (landscape) textColumn.addView(editorBar.view, LinearLayout.LayoutParams(MATCH, WRAP))
        else root.addView(editorBar.view, LinearLayout.LayoutParams(MATCH, WRAP))
        return root
    }

    private lateinit var editorBar: EditorBar
    private val autoSave = Runnable { if (editing && hasUnsavedEdit()) saveEdit(leave = false) }

    /** «تغییر کرد» / «در حال ذخیره…» / «ذخیره شد» next to «تمام» while editing. */
    private fun showSaveState(text: String) {
        if (editing) hint.text = text
    }

    /** Under the text: outputs, «پردازش» and the player; hidden while the text is read full screen. */
    private lateinit var bottomSection: View
    private lateinit var fullAction: TextView
    /** «کپی همه» beside «تمام‌صفحه»: the whole text in one tap (a part is copied by holding a word and dragging). */
    private lateinit var copyAction: TextView
    private var fullText = false

    /** The text on the whole page: the title bar stays (for back), everything else steps aside. */
    private fun setFullText(on: Boolean) {
        fullText = on
        bottomSection.visibility = if (on) View.GONE else View.VISIBLE
        renderSuggestion()
        fullAction.text = if (on) tr("کوچک کردن", "Exit full screen") else tr("تمام‌صفحه", "Full screen")
        if (on) Monitoring.event("text_full_screen")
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
        card.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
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

        card.addView(controlsRow(single = false), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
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
        bar.addView(iconButton(Icon.ARROW_START, 44, description = tr("بازگشت", "Back")) { handleBack() })
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        titleView = label("", MirzaTokens.Type.subtitle1, TEXT).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setOnClickListener { askRename() }
        }
        metaView = label("", MirzaTokens.Type.caption, MUTED).apply { maxLines = 1 }
        originalRow = OriginalFile.row(this)
        column.addView(titleView); column.addView(metaView); column.addView(originalRow)
        bar.addView(column, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(iconButton(Icon.SHARE, 44, description = tr("اشتراک", "Share")) { share() })
        bar.addView(iconButton(Icon.MORE, 44, description = tr("گزینه‌های بیشتر", "More options")) { showMenu() })
        return bar
    }

    private fun suggestionRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.SHAPE))
            setPadding(dp(12), dp(4), dp(4), dp(4))
            visibility = View.GONE
        }
        suggestionText = label("", MirzaTokens.Type.body2, MirzaTokens.Accent.primary).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        row.addView(suggestionText, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(label(tr("بازگردانی", "Restore"), MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(this@RecordingReviewActivity)
            contentDescription = tr("نام قبلی را برگردان", "Restore the previous name")
            setOnClickListener { undoTitle() }
        }, LinearLayout.LayoutParams(WRAP, dp(40)))
        row.addView(iconButton(Icon.CLOSE, 40, MUTED, iconDp = 20, description = tr("همین عنوان بماند", "Keep this title")) { keepTitle() })
        return row
    }

    private fun phoneRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.rect(MirzaTokens.neutral, dp(MirzaTokens.Radius.SHAPE))
            setPadding(dp(12), dp(4), dp(4), dp(4))
            minimumHeight = dp(48)
            visibility = View.GONE
        }
        phoneRowText = label("", MirzaTokens.Type.body2, MUTED).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        row.addView(phoneRowText, LinearLayout.LayoutParams(0, WRAP, 1f))
        phoneRowAction = label("", MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(this@RecordingReviewActivity)
            setOnClickListener { askRedoOnline() }
        }
        row.addView(phoneRowAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        return row
    }

    /** «دوباره با مدل آنلاین»: said first, because the text on the page is replaced and the account pays for it. */
    private fun askRedoOnline() {
        val it = item ?: return
        MirzaDialog.show(
            this, tr("دوباره با مدل آنلاین", "Again with the online model"),
            tr("متن دقیق‌تر آنلاین جای متن فعلی را می‌گیرد و مثل هر متن دیگر از اعتبار حساب شما کم می‌شود. تا آماده شدنش، متن فعلی می‌ماند.", "The more accurate online text takes the place of this one, and uses your account's credit like any other text. Until it is ready, this text stays."),
            listOf(DialogButton(tr("بماند", "Keep this")), DialogButton(tr("دوباره بنویس", "Write it again")) {
                Monitoring.event("text_asked", mapOf("from" to "file", "redo_online" to true))
                io.execute { texts.redoOnline(it) }
            }),
        )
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

    private fun controlsRow(single: Boolean): View {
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

        if (single) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(markButton, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
            row.addView(transport, LinearLayout.LayoutParams(WRAP, WRAP))
            row.addView(holdButton, LinearLayout.LayoutParams(0, dp(48), 1.4f).apply { marginStart = dp(8) })
            return row
        }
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
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(tr("متن", "Text"), MirzaTokens.Type.subtitle2, TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        hint = label("", MirzaTokens.Type.caption, MirzaTokens.grey500)
        head.addView(hint, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(GAP) })
        cancelAction = label(tr("لغو", "Cancel"), MirzaTokens.Type.button, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            visibility = View.GONE
            setOnClickListener { cancelEdit() }
        }
        editAction = label(tr("ویرایش", "Edit"), MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            visibility = View.GONE
            setOnClickListener { if (editing) saveEdit() else startEdit() }
        }
        fullAction = label(tr("تمام‌صفحه", "Full screen"), MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            contentDescription = tr("نمایش متن در تمام صفحه", "Show the text full screen")
            setOnClickListener { setFullText(!fullText) }
        }
        copyAction = label(tr("کپی همه", "Copy all"), MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            visibility = View.GONE
            contentDescription = tr("کپی همه‌ی متن", "Copy the whole text")
            setOnClickListener { copyText() }
        }
        head.addView(copyAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        head.addView(fullAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        head.addView(cancelAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        head.addView(editAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        card.addView(head)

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
        card.addView(transcriptFrame, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(4) })

        editor = EditText(this).apply {
            applyType(MirzaTokens.Type.body1)
            setTextColor(TEXT)
            background = null
            gravity = Gravity.TOP
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, 0, 0, 0)
        }
        // Headings, lists, checklists and bold show as they read; the marks stay in the file only (plan §5.7).
        MarkdownStyler(editor)
        // Saved by itself three seconds after the last change; no "unsaved changes" question any more.
        editor.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                if (!editing) return
                main.removeCallbacks(autoSave)
                main.postDelayed(autoSave, AUTO_SAVE_MS)
                showSaveState(if (hasUnsavedEdit()) tr("تغییر کرد", "Changed") else "")
            }
        })
        editorScroll = ScrollView(this).apply { visibility = View.GONE; addView(editor, ViewGroup.LayoutParams(MATCH, WRAP)) }
        card.addView(editorScroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(4) })

        transcriptEmpty = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE }
        transcriptEmptyText = label("", MirzaTokens.Type.body2, MUTED).apply { gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_ANY_RTL }
        transcriptAction = label("", MirzaTokens.Type.button, MirzaTokens.onInk).apply {
            gravity = Gravity.CENTER
            background = UiStyle.filledBg(this@RecordingReviewActivity)
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener {
                when {
                    // Without an account the phone writes the text itself when it has the speech model.
                    !api.auth.isSignedIn && (textLost || !texts.phoneReady()) -> SignIn.start(this@RecordingReviewActivity, api)
                    textLost -> restoreText()
                    else -> item?.let { texts.start(it) }
                }
            }
        }
        transcriptEmpty.addView(transcriptEmptyText, LinearLayout.LayoutParams(MATCH, WRAP))
        transcriptEmpty.addView(transcriptAction, LinearLayout.LayoutParams(WRAP, dp(40)).apply { topMargin = dp(10) })
        card.addView(transcriptEmpty, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return card
    }

    // ---- Binding --------------------------------------------------------------------------

    private fun bindItem() {
        val it = item ?: return
        titleView.text = FileMeta.title(it.name, jalali, madeSec = it.createdSec)
        metaView.text = isolateDigits(
            listOf(FileMeta.whenLabel(FileMeta.madeSec(it.name, it.createdSec), jalali), Dates.duration(durationMs)).filter { s -> s.isNotEmpty() }.joinToString(Dates.SEPARATOR),
        )
        OriginalFile.bind(originalRow, OriginalFile.recordingLabel(it)) {
            MirzaSheet.show(this, tr("فایل اصلی", "Original file"), OriginalFile.recordingItems(this, it) { actions.shareAudio(it) })
        }
        timeline.setDuration(durationMs)
        timeline.peaks = peaks
        overview.peaks = peaks
        zoom.isEnabled = durationMs > Viewport.MIN_SPAN_MS
        zoom.progress = (timeline.viewport.zoomLevel() * 1000).toInt()
        seek.isEnabled = durationMs > 0
        refreshViews()
        renderSuggestion()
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

    /** Each load gets a number; a saved edit bumps it, so a load that started earlier cannot bring the old text back. */
    private var loadTicket = 0

    /** «برگرداندن متن»: the text comes back from the account; when the account does not have it, «گرفتن متن» makes it again. */
    private fun restoreText() {
        val recording = item ?: return
        Monitoring.event("text_asked", mapOf("from" to "page", "lost" to true))
        transcriptAction.isEnabled = false
        transcriptEmptyText.text = tr("در حال برگرداندن متن از حساب شما…", "Bringing the text back from your account…")
        TextRecovery.runInBackground(this, force = true) { outcome ->
            val back = RecordingTexts.get(this).read(recording) is RecordingTexts.Result.Found
            // Only an answer from the account may send the recording back to «گرفتن متن» (which costs credit).
            val notThere = !back && outcome != null
            if (notThere) texts.forgetLostText(recording)
            main.post {
                if (isDestroyed) return@post
                transcriptAction.isEnabled = true
                if (notThere) Snack.show(this, tr("این متن در حساب شما پیدا نشد. با «گرفتن متن» دوباره ساخته می‌شود.", "This text was not found in your account. «Get text» makes it again."), long = true)
                else if (!back) Snack.show(this, tr("حساب شما در دسترس نبود. کمی بعد دوباره امتحان کنید.", "Your account couldn't be reached. Try again a little later."), long = true)
                loadTranscript()
            }
        }
    }

    private fun loadTranscript() {
        val it = item ?: return
        val ticket = ++loadTicket
        io.execute {
            val job = texts.job(it)
            // Never silently empty: the shared file, else the app's own copy; «Lost» says the text can come back.
            val read = if (job.done) RecordingTexts.get(this).read(it) else RecordingTexts.Result.None
            val markdown = (read as? RecordingTexts.Result.Found)?.markdown
            textLost = read == RecordingTexts.Result.Lost
            val body = markdown?.let { md -> TranscriptDoc.body(md) }.orEmpty()
            val savedSummary = markdown?.let { md -> TranscriptDoc.summary(md) }
            main.post {
                // While the user is typing, a refresh must not pull the text out from under them.
                if (isDestroyed || editing || ticket != loadTicket) return@post
                summary = savedSummary
                markdownDoc = markdown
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
        renderSuggestion()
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
        item?.let {
            // The automatic summary after the text (long enough texts only) shows as «خلاصه…» until it arrives.
            val coming = summary == null && texts.job(it).extrasPending && bodyText.length >= LibraryTranscriber.SUMMARY_MIN_CHARS
            panel.update(it.id, markdownDoc, withNotes = !review.isEmpty(), hidden = editing, summaryComing = coming)
        }
        val it = item
        val has = sentences.isNotEmpty()
        val job = it?.let { i -> texts.job(i) }
        val showText = has && !editing
        transcriptFrame.visibility = if (showText) View.VISIBLE else View.GONE
        editorScroll.visibility = if (editing) View.VISIBLE else View.GONE
        transcriptEmpty.visibility = if (has || editing) View.GONE else View.VISIBLE
        if (!editing) hint.text = if (has) tr("هم‌زمانی تقریبی", "Approximate sync") else ""
        // Editing needs a text file to write into; a recording without one has nothing to edit yet.
        editAction.visibility = if (has && job?.mdUri != null || editing) View.VISIBLE else View.GONE
        editAction.text = if (editing) tr("تمام", "Done") else tr("ویرایش", "Edit")
        // Nothing to cancel: every change is saved by itself.
        cancelAction.visibility = View.GONE
        // While editing the text has the page, with the formatting bar above the keyboard.
        if (::editorBar.isInitialized) {
            editorBar.view.visibility = if (editing) View.VISIBLE else View.GONE
            bottomSection.visibility = if (editing || fullText) View.GONE else View.VISIBLE
            fullAction.visibility = if (editing) View.GONE else View.VISIBLE
            copyAction.visibility = if (showText && bodyText.isNotBlank()) View.VISIBLE else View.GONE
        }
        if (has || it == null || editing) return
        val busy = texts.isRunning(it)
        val percent = texts.uploadPercent(it)
        val phase = job?.let { j -> FileStates.textPhase(j, texts.isWorking(it), percent) } ?: TextPhase.NONE
        // Signed out: the button signs in; the text then comes by itself.
        if (!busy && (job?.done != true || textLost) && !api.auth.isSignedIn && (textLost || !texts.phoneReady())) {
            transcriptEmptyText.text = LibraryTranscriber.SIGN_IN_ERROR
            transcriptAction.visibility = View.VISIBLE
            transcriptAction.text = tr("ورود", "Sign in")
            return
        }
        val writing = tr("در حال نوشتن متن… می‌توانید صفحه را ببندید؛ متن خودش می‌آید.", "Writing the text… You can close this page; the text will come by itself.")
        val phonePercent = texts.phonePercent(it.id)
        transcriptEmptyText.text = when {
            phonePercent != null -> tr("در حال نوشتن روی گوشی · ${Dates.persianDigits(phonePercent.toString())}٪\nمی‌توانید صفحه را ببندید؛ متن خودش می‌آید.", "Writing on the phone · ${Dates.persianDigits(phonePercent.toString())}%\nYou can close this page; the text will come by itself.")
            phase == TextPhase.WAITING && texts.waitsForPhone(it) -> tr("در نوبت نوشتن روی گوشی. اگر باتری کم باشد، بعد از شارژ نوشته می‌شود.", "In line to be written on the phone. If the battery is low, it is written after charging.")
            phase == TextPhase.UPLOADING && percent != null -> tr("در حال ارسال ضبط · ${Dates.persianDigits(percent.toString())}٪\nمی‌توانید صفحه را ببندید؛ متن خودش می‌آید.", "Uploading the recording · ${Dates.persianDigits(percent.toString())}%\nYou can close this page; the text will come by itself.")
            phase == TextPhase.WRITING -> writing
            phase == TextPhase.WAITING -> tr("منتظر اینترنت. وقتی وصل شوید، متن خودش می‌آید.", "Waiting for internet. Once you're connected, the text will come by itself.")
            // The text was just made and is still being loaded (its title and summary are being fetched): a busy job
            // never shows an error or an empty text, like the hidden button says.
            busy -> writing
            job?.error != null -> job.error
            textLost -> tr("متن این ضبط روی این گوشی پیدا نشد. از حساب شما برش می‌گردانیم.", "This recording's text wasn't found on this phone. We can bring it back from your account.")
            job?.done == true -> tr("متن این ضبط خالی است.", "This recording's text is empty.")
            else -> tr("هنوز متنی برای این ضبط گرفته نشده.", "No text has been made for this recording yet.")
        }
        transcriptAction.visibility = if (busy || (job?.done == true && !textLost)) View.GONE else View.VISIBLE
        transcriptAction.text = when {
            textLost -> tr("برگرداندن متن", "Bring the text back")
            job?.error != null -> tr("دوباره امتحان کنید", "Try again")
            else -> tr("گرفتن متن", "Get text")
        }
    }

    private fun highlight() {
        if (sentences.isEmpty() || editing) return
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

    // ---- Editing the text -----------------------------------------------------------------

    private fun startEdit() {
        val job = item?.let { texts.job(it) }
        if (job?.mdUri == null) { toast(tr("هنوز فایل متنی برای ویرایش نیست", "There's no text file to edit yet")); return }
        player?.takeIf { it.isPlaying }?.pause()
        updatePlayIcon()
        showEditor(bodyText)
        editor.requestFocus()
    }

    /** Shows the editor with [draft]; also used to bring a half-typed text back after a rotation. */
    private fun showEditor(draft: String) {
        editing = true
        editor.setText(draft)
        editor.setSelection(editor.text.length)
        renderTranscriptState()
    }

    private fun hasUnsavedEdit() = editing && editor.text.toString().trim() != bodyText.trim()

    private fun leaveEditor() {
        editing = false
        hideKeyboard()
        rebuildBlocks()
        renderTranscriptState()
    }

    /** «لغو» is gone (every change is saved by itself); kept for its old callers: it just leaves, saving first. */
    private fun cancelEdit() = saveEdit()

    /**
     * Writes the edited text into the file, keeping its title lines. The old file is copied aside
     * first, and a failed write leaves the typed text on the page so nothing is lost.
     * [leave]: close the editor after saving («تمام», back); false for the automatic save every few seconds.
     */
    private fun saveEdit(leave: Boolean = true, then: (() -> Unit)? = null) {
        val it = item ?: return
        main.removeCallbacks(autoSave)
        if (saving) {
            // A save is running: try again right after it, so the last words are never left out.
            main.postDelayed({ saveEdit(leave, then) }, 300)
            return
        }
        val newBody = editor.text.toString().trim()
        if (newBody == bodyText.trim()) {
            if (leave) { leaveEditor(); then?.invoke() } else showSaveState(tr("ذخیره شد", "Saved"))
            return
        }
        saving = true
        showSaveState(tr("در حال ذخیره…", "Saving…"))
        io.execute {
            val failure = runCatching {
                val uri = Uri.parse(texts.job(it).mdUri ?: error("no text file"))
                // Through the shared writer: a summary or minutes being saved at this moment is kept, not overwritten.
                TextFiles.update(this, uri) { old ->
                    // A blank file (left by an earlier failed save) must never replace the good copy.
                    if (old.isNotBlank()) File(filesDir, "text-backup").apply { mkdirs() }.let { dir -> File(dir, "${it.id}.md").writeText(old) }
                    TranscriptDoc.withBody(old, newBody)
                }
            }.onFailure { e -> Report.problem("text_save_failed", e.message ?: e::class.java.simpleName, e) }.exceptionOrNull()
            main.post {
                saving = false
                if (isDestroyed) return@post
                if (failure != null) {
                    showSaveState(tr("ذخیره نشد", "Not saved"))
                    toast(tr("ذخیره نشد؛ متن شما همین‌جا مانده. دوباره امتحان کنید.", "Not saved; your text is still here. Try again."))
                    return@post
                }
                bodyText = newBody
                loadTicket++
                Monitoring.event("text_saved", mapOf("auto" to !leave))
                if (leave) leaveEditor() else showSaveState(tr("ذخیره شد", "Saved"))
                then?.invoke()
            }
        }
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(editor.windowToken, 0)
    }

    /** Android 13+ delivers back through this callback (the app opts into predictive back); older versions use [onBackPressed]. */
    private fun registerBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "GestureBackNavigation")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        if (fullText && !editing) { setFullText(false); return }
        // Back while editing: save and leave the editor; the page stays open.
        if (editing) { saveEdit(); return }
        finish()
    }

    // ---- Title, menu, actions -------------------------------------------------------------

    /**
     * After the app put a title from the text on this file (§4.3), one row says so, with «بازگردانی» to put the
     * old name back and a close to keep the new one. Nothing shows when the user chose the name.
     */
    private fun renderSuggestion() {
        if (!::suggestion.isInitialized) return
        val it = item
        val previous = it?.let { i -> texts.job(i).renamedFrom }
        suggestion.visibility = if (previous == null || suggestionDismissed || fullText) View.GONE else View.VISIBLE
        if (previous != null) suggestionText.text = tr("عنوان از متن گذاشته شد", "Title taken from the text")
        val row = it?.let { i -> PhoneText.row(texts.job(i), api.auth.isSignedIn, OfflineEngine.isOnline(this)) }
        phoneRow.visibility = if (row == null || fullText) View.GONE else View.VISIBLE
        if (row != null) {
            phoneRowText.text = row.label
            phoneRowText.setTextColor(if (row.failed) MirzaTokens.Accent.error else MUTED)
            phoneRowAction.text = row.action.orEmpty()
            phoneRowAction.visibility = if (row.action == null) View.GONE else View.VISIBLE
        }
    }

    private fun undoTitle() {
        val it = item ?: return
        io.execute {
            texts.undoTitle(it)
            val updated = library.get(it.id)
            main.post { if (!isDestroyed) { item = updated ?: item; bindItem() } }
        }
    }

    private fun keepTitle() {
        val it = item ?: return
        suggestionDismissed = true
        renderSuggestion()
        io.execute { texts.keepTitle(it) }
    }

    private fun showMenu() {
        val it = item ?: return
        val job = texts.job(it)
        val at = Dates.clock(positionMs)
        val items = ArrayList<SheetItem>()
        if (job.done) { if (bodyText.isNotBlank()) items.add(SheetItem(Icon.COPY, tr("کپی همه‌ی متن", "Copy the whole text")) { copyText() }) }
        if (job.done && bodyText.isNotBlank()) items.add(SheetItem(Icon.SPARKLES, tr("پردازش", "Process"), tr("صورت‌جلسه، جزوه، ترجمه", "Minutes, study notes, translation")) { panel.showProcess() })
        else if (!texts.isRunning(it)) items.add(SheetItem(Icon.TEXT, tr("گرفتن متن", "Get text")) { texts.start(it) })
        items.add(SheetItem(Icon.SECTION, tr("افزودن بخش از $at", "Add a section from $at")) { addSection() })
        items.add(SheetItem(Icon.RECORD, tr("ضبط از $at", "Record from $at")) { askRecordFrom() })
        items.add(SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) { askRename() })
        items.add(SheetItem(Icon.MOVE, tr("انتقال به پوشه‌ی دیگر", "Move to another folder")) { askMove() })
        items.add(SheetItem(Icon.TRASH, tr("حذف ضبط", "Delete recording"), danger = true) { confirmDelete() })
        MirzaSheet.show(this, FileMeta.title(it.name, jalali, madeSec = it.createdSec), items)
    }

    private fun copyText() {
        if (bodyText.isBlank()) return
        Monitoring.event("text_copy_all", mapOf("chars" to bodyText.length))
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(item?.name ?: tr("متن", "Text"), bodyText))
        toast(tr("همه‌ی متن کپی شد", "The whole text was copied"))
    }

    /** Share: the audio, the text, or both, from one small sheet. */
    private fun share() {
        val it = item ?: return
        actions.share(it, if (texts.job(it).done) bodyText else "")
    }

    private fun askRename() {
        val it = item ?: return
        actions.askRename(it) { updated -> if (updated != null) { item = updated; bindItem() } }
    }

    private fun askMove() {
        val it = item ?: return
        actions.askMove(it)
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

    private fun confirmDelete() {
        val it = item ?: return
        actions.confirmDelete(it, beforeDelete = { runCatching { player?.release() }; player = null }) { finish() }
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
        const val EXTRA_ID = "recording_id"
        private const val STATE_POSITION = "position"
        private const val REQ_MIC = 12
        private const val REQ_EDITOR_MIC = 13
        /** Plan §5.7: the editor saves by itself this long after the last change. */
        private const val AUTO_SAVE_MS = 3_000L
        private const val MIN_NOTE_MS = 600L
        private const val GAP = 12
        private const val WAVE_HEIGHT_DP = 160
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val BG get() = MirzaTokens.background
        private val CARD get() = MirzaTokens.paper
        private val TEXT get() = MirzaTokens.textPrimary
        private val MUTED get() = MirzaTokens.textSecondary
    }
}

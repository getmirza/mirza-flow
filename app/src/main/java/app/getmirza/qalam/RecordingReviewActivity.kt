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
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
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
    private lateinit var suggestion: LinearLayout
    private lateinit var suggestionText: TextView
    private lateinit var summaryCard: LinearLayout
    private lateinit var summaryScroll: ScrollView
    private lateinit var summaryView: TextView
    private lateinit var summaryToggle: TextView
    /** Markdown for the summary card: its headings («در چند جمله») are bold lines of the text's size, not big titles. */
    private val markwon by lazy {
        Markwon.builder(this).usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureTheme(builder: MarkwonTheme.Builder) {
                builder.headingBreakHeight(0).headingTextSizeMultipliers(floatArrayOf(1f, 1f, 1f, 1f, 1f, 1f))
            }
        }).build()
    }
    /** The summary saved in the text file (Markdown), or null. */
    private var summary: String? = null
    private var summaryOpen = false
    private lateinit var overview: OverviewView
    private lateinit var timeline: TimelineView
    private lateinit var zoom: SeekBar
    private lateinit var play: IconView
    private lateinit var holdButton: LinearLayout
    private lateinit var holdLabel: TextView
    private lateinit var transcriptScroll: ScrollView
    private lateinit var transcriptView: TextView
    private lateinit var transcriptEmpty: LinearLayout
    private lateinit var transcriptEmptyText: TextView
    private lateinit var transcriptAction: TextView
    private lateinit var hint: TextView
    private lateinit var editor: EditText
    private lateinit var editorScroll: ScrollView
    private lateinit var editAction: TextView
    private lateinit var processAction: TextView
    private lateinit var outputsBox: LinearLayout
    /** The outputs saved in the text file (minutes, booklet, translations). */
    private var savedOutputs: List<TranscriptDoc.Output> = emptyList()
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
            if (found == null) { main.post { toast("این ضبط پیدا نشد"); finish() }; return@execute }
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
                if (p == null) timeline.emptyMessage = "موج صدا ساخته نشد؛ پخش و نشانه‌ها کار می‌کنند"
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
        super.onPause()
    }

    override fun onDestroy() {
        texts.removeListener(textListener)
        outputs.removeListener(textListener)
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
            layoutDirection = View.LAYOUT_DIRECTION_RTL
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
        textColumn.addView(buildSummaryCard(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
        textColumn.addView(buildOutputsBox(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        textColumn.addView(transcriptCard(), LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(GAP) })

        val player = playerCard()
        if (landscape) {
            root.addView(textColumn, LinearLayout.LayoutParams(0, MATCH, 3f))
            val side = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(player) }
            root.addView(side, LinearLayout.LayoutParams(0, MATCH, 2f).apply { marginStart = dp(GAP); topMargin = dp(GAP) })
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
        waveToggle = label(if (waveOpen) "بستن موج" else "موج کامل", MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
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

        card.addView(controlsRow(single = false), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(GAP) })
        return card
    }

    private fun setWaveOpen(open: Boolean) {
        waveOpen = open
        waveBox.visibility = if (open) View.VISIBLE else View.GONE
        waveToggle.text = if (open) "بستن موج" else "موج کامل"
        if (open) { timeline.invalidate(); overview.invalidate() }
    }

    private fun topBar(): View {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, 44, description = "بازگشت") { handleBack() })
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
        titleView = label("", MirzaTokens.Type.subtitle1, TEXT).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setOnClickListener { askRename() }
        }
        metaView = label("", MirzaTokens.Type.caption, MUTED).apply { maxLines = 1 }
        column.addView(titleView); column.addView(metaView)
        bar.addView(column, LinearLayout.LayoutParams(0, WRAP, 1f))
        bar.addView(iconButton(Icon.SHARE, 44, description = "اشتراک") { share() })
        bar.addView(iconButton(Icon.MORE, 44, description = "گزینه‌های بیشتر") { showMenu() })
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
        row.addView(label("بازگردانی", MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(this@RecordingReviewActivity)
            contentDescription = "نام قبلی را برگردان"
            setOnClickListener { undoTitle() }
        }, LinearLayout.LayoutParams(WRAP, dp(40)))
        row.addView(iconButton(Icon.CLOSE, 40, MUTED, iconDp = 20, description = "همین عنوان بماند") { keepTitle() })
        return row
    }

    /**
     * The summary (plan §5.6): a pale blue card above the text, three lines until opened. It shows «خلاصه در راه
     * است…» while the server writes it, and is hidden for a text without one (short, or no credit).
     */
    private fun buildSummaryCard(): LinearLayout {
        summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.CARD))
            setPadding(dp(GAP), dp(8), dp(4), dp(GAP))
            visibility = View.GONE
            setOnClickListener { toggleSummary() }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("خلاصه", MirzaTokens.Type.subtitle2, MirzaTokens.Accent.primary), LinearLayout.LayoutParams(0, WRAP, 1f))
        summaryToggle = label("بیشتر", MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            background = pressable(this@RecordingReviewActivity)
            setOnClickListener { toggleSummary() }
        }
        head.addView(summaryToggle, LinearLayout.LayoutParams(WRAP, dp(36)))
        summaryCard.addView(head)
        summaryView = label("", MirzaTokens.Type.body2, TEXT).apply {
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, 0, dp(8), 0)
        }
        summaryScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(summaryView) }
        summaryCard.addView(summaryScroll, LinearLayout.LayoutParams(MATCH, WRAP))
        return summaryCard
    }

    private fun toggleSummary() {
        if (summary == null) return
        summaryOpen = !summaryOpen
        renderSummary()
    }

    private fun renderSummary() {
        if (!::summaryCard.isInitialized) return
        val waiting = summary == null && item?.let { texts.job(it).extrasPending } == true &&
            bodyText.length >= LibraryTranscriber.SUMMARY_MIN_CHARS
        summaryCard.visibility = if ((summary != null || waiting) && !editing) View.VISIBLE else View.GONE
        summaryToggle.visibility = if (summary != null) View.VISIBLE else View.GONE
        val text = summary
        if (text == null) {
            summaryView.text = "خلاصه در راه است…"
            summaryView.setTextColor(MUTED)
            summaryView.maxLines = 1
        } else {
            markwon.setMarkdown(summaryView, text)
            summaryView.setTextColor(TEXT)
            // Closed: four lines (a heading and three of text). Open: the card shares the height with the text and scrolls.
            summaryView.maxLines = if (summaryOpen) Int.MAX_VALUE else 4
            summaryView.ellipsize = if (summaryOpen) null else android.text.TextUtils.TruncateAt.END
        }
        summaryToggle.text = if (summaryOpen) "کمتر" else "بیشتر"
        summaryCard.layoutParams = (summaryCard.layoutParams as LinearLayout.LayoutParams).apply {
            height = if (summaryOpen && text != null) 0 else WRAP
            weight = if (summaryOpen && text != null) 1f else 0f
        }
        summaryScroll.layoutParams = (summaryScroll.layoutParams as LinearLayout.LayoutParams).apply {
            height = if (summaryOpen && text != null) 0 else WRAP
            weight = if (summaryOpen && text != null) 1f else 0f
        }
    }

    // ---- Outputs: minutes, booklet, translations (plan §5.6, step ۲ج) -------------------------------------

    /**
     * Under the summary: the «پردازش» button (full width and filled, so it is seen — a small text link next to
     * «ویرایش» was missed), then one row per output: ready ones open, ones being made say so, stopped ones say why.
     */
    private fun buildOutputsBox(): LinearLayout {
        processAction = primaryButton("پردازش: صورت‌جلسه، جزوه، ترجمه", Icon.SPARKLES) { showProcess() }.apply {
            minHeight = dp(48)
            visibility = View.GONE
            contentDescription = "پردازش"
        }
        outputsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(processAction, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(outputsBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    private fun renderOutputs() {
        if (!::outputsBox.isInitialized) return
        outputsBox.removeAllViews()
        val it = item
        if (it == null || editing) { outputsBox.visibility = View.GONE; return }
        val pending = outputs.pending(it).associateBy { p -> p.key }
        val rows = ArrayList<View>()
        savedOutputs.forEach { out ->
            val again = pending[out.key]
            val status = when {
                again == null -> null
                again.error != null -> again.error
                else -> "در حال ساختن دوباره…"
            }
            rows += outputRow(OutputRequest.fromKey(out.key)?.kind?.icon ?: Icon.TEXT, out.label, status, again?.error != null, onClose = null) { openOutput(out.key) }
        }
        pending.values.filter { p -> savedOutputs.none { s -> s.key == p.key } }.forEach { p ->
            val request = OutputRequest.fromKey(p.key) ?: return@forEach
            if (p.error == null) {
                val status = if (outputs.isWorking(it, p.key)) "در حال نوشتن…" else "منتظر اینترنت…"
                rows += outputRow(request.kind.icon, request.label, status, failed = false, onClose = null) { toast("«${request.label}» در حال ساختن است؛ می‌توانید صفحه را ببندید.") }
            } else {
                rows += outputRow(request.kind.icon, request.label, p.error.trimEnd('.', ' ') + " · دوباره بزنید", failed = true, onClose = { outputs.dismiss(it, p.key) }) { make(request) }
            }
        }
        rows.forEachIndexed { n, row -> outputsBox.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (n > 0) topMargin = dp(6) }) }
        outputsBox.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun outputRow(icon: Icon, title: String, status: String?, failed: Boolean, onClose: (() -> Unit)?, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.SHAPE))
            setPadding(dp(12), dp(4), dp(4), dp(4))
            contentDescription = title
            setOnClickListener { onClick() }
        }
        row.addView(IconView(this, icon, MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(label(title, MirzaTokens.Type.subtitle2, TEXT).apply { maxLines = 1 })
        if (status != null) words.addView(label(status, MirzaTokens.Type.caption, if (failed) MirzaTokens.Accent.error else MUTED).apply { maxLines = 2 })
        row.addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (onClose != null) row.addView(iconButton(Icon.CLOSE, 40, MUTED, iconDp = 20, description = "بستن") { onClose() })
        else row.addView(IconView(this, Icon.CHEVRON_START, MUTED).apply { isClickable = false }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) })
        return row
    }

    /** «پردازش»: what can be made from this text. Choosing one is the user's yes to sending the text and spending credit. */
    private fun showProcess() {
        val it = item ?: return
        if (bodyText.isBlank() || texts.job(it).mdUri == null) return toast("اول باید متن این ضبط بیاید")
        val items = ArrayList<SheetItem>()
        if (summary == null) items += requestItem(OutputRequest(OutputKind.SUMMARY), "چند جملهٔ اصلی، بالای متن")
        items += requestItem(OutputRequest(OutputKind.MINUTES), "تصمیم‌ها، کارها و مسئول هرکدام")
        items += requestItem(OutputRequest(OutputKind.BOOKLET), "مرتب و درس‌وار، با تیتر و فهرست")
        items += SheetItem(Icon.TRANSLATE, "ترجمه", "زبانش را انتخاب می‌کنید") { askTranslate() }
        val withNotes = !review.isEmpty()
        MirzaSheet.show(
            this, "پردازش", items,
            subtitle = "متن" + (if (withNotes) "، با نشانه‌ها و یادداشت‌هایتان،" else "") + " به سرور میرزا فرستاده می‌شود و از اعتبارتان کم می‌شود.",
        )
    }

    private fun askTranslate() {
        val items = TargetLanguage.offeredFor(bodyText).map { target -> requestItem(OutputRequest(OutputKind.TRANSLATE, target), null, Icon.TRANSLATE) }
        MirzaSheet.show(this, "ترجمه به", items)
    }

    /** A sheet row for [request]: a ready one opens, one being made says so, otherwise it is made. */
    private fun requestItem(request: OutputRequest, hint: String?, icon: Icon = request.kind.icon): SheetItem {
        val it = item
        val busy = it != null && outputs.pending(it).any { p -> p.key == request.key && p.error == null }
        val ready = savedOutputs.any { o -> o.key == request.key }
        val title = if (request.kind == OutputKind.TRANSLATE) request.target?.label ?: request.label else request.label
        return SheetItem(icon, title, when { busy -> "در حال ساختن…"; ready -> "آماده است؛ باز می‌شود"; else -> hint }) {
            when {
                busy -> toast("«${request.label}» در حال ساختن است")
                ready -> openOutput(request.key)
                else -> make(request)
            }
        }
    }

    private fun make(request: OutputRequest) {
        val it = item ?: return
        if (!api.auth.isSignedIn) return toast("برای ساختن «${request.label}» وارد حساب میرزا شوید.")
        outputs.request(it, request)
        renderOutputs()
        toast("«${request.label}» در حال ساختن است؛ می‌توانید صفحه را ببندید.")
    }

    private fun openOutput(key: String) {
        val it = item ?: return
        startActivity(OutputActivity.intent(this, it.id, key))
    }

    private fun zoomRow(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        row.addView(iconButton(Icon.MINUS, 36, MUTED, iconDp = 20, description = "کوچک‌نمایی") { zoom.progress = (zoom.progress - 150).coerceAtLeast(0) })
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
        row.addView(iconButton(Icon.PLUS, 36, MUTED, iconDp = 20, description = "بزرگ‌نمایی") { zoom.progress = (zoom.progress + 150).coerceAtMost(1000) })
        return row
    }

    private fun controlsRow(single: Boolean): View {
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        transport.addView(iconButton(Icon.BACK15, 48, iconDp = 32, description = "۱۵ ثانیه عقب") { seekBy(-15_000) })
        play = IconView(this, Icon.PLAY, MirzaTokens.onInk).apply {
            background = UiStyle.rect(MirzaTokens.ink, dp(32))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setOnClickListener { togglePlay() }
        }
        transport.addView(play, LinearLayout.LayoutParams(dp(60), dp(60)).apply { setMargins(dp(14), 0, dp(14), 0) })
        transport.addView(iconButton(Icon.FORWARD15, 48, iconDp = 32, description = "۱۵ ثانیه جلو") { seekBy(15_000) })

        val markButton = pill(Icon.MARK, "نشانه", outlined = true).apply { setOnClickListener { addMark() } }
        holdButton = pill(Icon.MIC, "نگه دارید: یادداشت", outlined = false)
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
        head.addView(label("متن", MirzaTokens.Type.subtitle2, TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        hint = label("", MirzaTokens.Type.caption, MirzaTokens.grey500)
        head.addView(hint, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(GAP) })
        cancelAction = label("لغو", MirzaTokens.Type.button, MUTED).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            visibility = View.GONE
            setOnClickListener { cancelEdit() }
        }
        editAction = label("ویرایش", MirzaTokens.Type.button, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(GAP), 0, dp(GAP), 0)
            visibility = View.GONE
            setOnClickListener { if (editing) saveEdit() else startEdit() }
        }
        head.addView(cancelAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        head.addView(editAction, LinearLayout.LayoutParams(WRAP, dp(40)))
        card.addView(head)

        transcriptView = TextView(this).apply {
            applyType(MirzaTokens.Type.body1)
            setTextColor(MirzaTokens.textSecondary)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            isClickable = true
            val tap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapUp(e: MotionEvent): Boolean { tappedTranscript(e.x, e.y); return true }
            })
            setOnTouchListener { _, e -> tap.onTouchEvent(e); false }
        }
        transcriptScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(transcriptView) }
        card.addView(transcriptScroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(4) })

        editor = EditText(this).apply {
            applyType(MirzaTokens.Type.body1)
            setTextColor(TEXT)
            background = null
            gravity = Gravity.TOP
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, 0, 0, 0)
        }
        editorScroll = ScrollView(this).apply { visibility = View.GONE; addView(editor, ViewGroup.LayoutParams(MATCH, WRAP)) }
        card.addView(editorScroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = dp(4) })

        transcriptEmpty = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE }
        transcriptEmptyText = label("", MirzaTokens.Type.body2, MUTED).apply { gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_ANY_RTL }
        transcriptAction = label("", MirzaTokens.Type.button, MirzaTokens.onInk).apply {
            gravity = Gravity.CENTER
            background = UiStyle.filledBg(this@RecordingReviewActivity)
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener { if (api.auth.isSignedIn) item?.let { texts.start(it) } else SignIn.start(this@RecordingReviewActivity, api) }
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
                toast("پخش این فایل ممکن نشد")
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
            "نشانه · " + Dates.clock(mark.atMs),
            listOf(
                SheetItem(Icon.PLAY, "رفتن به این نقطه") { seekTo(mark.atMs) },
                SheetItem(Icon.PENCIL, if (mark.note.isBlank()) "افزودن یادداشت" else "ویرایش یادداشت") {
                    askText("یادداشت نشانه", mark.note, "ذخیره") { changeReview { r -> r.editMark(mark.id, it) } }
                },
                SheetItem(Icon.TRASH, "حذف نشانه", danger = true) { changeReview { it.removeMark(mark.id) } },
            ),
            subtitle = mark.note.ifBlank { null },
        )
    }

    override fun onNote(note: VoiceNote) {
        MirzaSheet.show(
            this,
            "یادداشت صوتی · " + Dates.clock(note.durationMs),
            listOf(
                SheetItem(Icon.PLAY, "پخش یادداشت") { playNote(note) },
                SheetItem(Icon.ARROW_START, "رفتن به این نقطه") { seekTo(note.atMs) },
                SheetItem(Icon.TRASH, "حذف یادداشت", danger = true) {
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
                SheetItem(Icon.PLAY, "رفتن به ابتدای بخش") { seekTo(section.atMs) },
                SheetItem(Icon.RENAME, "تغییر نام بخش") {
                    askText("نام بخش", section.title, "ذخیره") { changeReview { r -> r.renameSection(section.id, it.ifBlank { section.title }) } }
                },
                SheetItem(Icon.TRASH, "حذف بخش", danger = true) { changeReview { it.removeSection(section.id) } },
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
        toast("نشانه در ${Dates.clock(at)} گذاشته شد؛ برای افزودن یادداشت روی آن بزنید")
    }

    private fun addSection() {
        val at = positionMs
        askText("نام بخش تازه از ${Dates.clock(at)}", "بخش ${review.sections.size + 1}", "افزودن") { name ->
            changeReview { it.addSection(at, name.ifBlank { "بخش ${review.sections.size + 1}" }) }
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
        if (RecorderHub.state.phase != RecorderHub.Phase.IDLE) { toast("ضبط دیگری در جریان است؛ آن را تمام کنید"); return }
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
            toast("میکروفون در دسترس نیست")
            return
        }
        recorder = r; noteFile = file; noteStartedAt = System.currentTimeMillis(); noteStartMs = positionMs
        holdButton.background = UiStyle.rect(MirzaTokens.error.main, dp(MirzaTokens.Radius.SHAPE))
        holdLabel.text = "در حال ضبط… رها کنید"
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
        holdLabel.text = "نگه دارید: یادداشت"
        if (file == null) return
        if (!ok || length < MIN_NOTE_MS) {
            file.delete()
            toast("برای یادداشت صوتی، دکمه را نگه دارید و حرف بزنید")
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
        if (!file.isFile) { toast("فایل این یادداشت پیدا نشد"); return }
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
        if (requestCode == REQ_MIC && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) toast("برای یادداشت صوتی، دسترسی به میکروفون لازم است")
        else if (requestCode == REQ_MIC) toast("حالا دکمهٔ یادداشت را نگه دارید")
    }

    // ---- Transcript -----------------------------------------------------------------------

    /** Each load gets a number; a saved edit bumps it, so a load that started earlier cannot bring the old text back. */
    private var loadTicket = 0

    private fun loadTranscript() {
        val it = item ?: return
        val ticket = ++loadTicket
        io.execute {
            val job = texts.job(it)
            val markdown = job.mdUri?.let { uri ->
                runCatching { contentResolver.openInputStream(Uri.parse(uri))?.use { s -> s.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            }
            val body = markdown?.let { md -> TranscriptDoc.body(md) }.orEmpty()
            val savedSummary = markdown?.let { md -> TranscriptDoc.summary(md) }
            val saved = markdown?.let { md -> TranscriptDoc.outputs(md) }.orEmpty()
            main.post {
                // While the user is typing, a refresh must not pull the text out from under them.
                if (isDestroyed || editing || ticket != loadTicket) return@post
                summary = savedSummary
                savedOutputs = saved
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
            FileText.Kind.MARK -> "نشانه · $clock" + if (block.text.isNotBlank()) " — ${block.text}" else ""
            FileText.Kind.NOTE -> {
                val length = review.notes.firstOrNull { it.id == block.ref }?.durationMs ?: 0L
                "یادداشت صوتی · $clock" + if (length > 0) " · ${Dates.clock(length)}" else ""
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
            if (sb.isNotEmpty() && sb.last() != '\n') sb.append(if (isSentence) " " else "\n")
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
        renderSummary()
        renderOutputs()
        val it = item
        val has = sentences.isNotEmpty()
        val job = it?.let { i -> texts.job(i) }
        val showText = has && !editing
        transcriptScroll.visibility = if (showText) View.VISIBLE else View.GONE
        editorScroll.visibility = if (editing) View.VISIBLE else View.GONE
        transcriptEmpty.visibility = if (has || editing) View.GONE else View.VISIBLE
        hint.text = if (has && !editing) "هم‌زمانی تقریبی" else ""
        // Editing needs a text file to write into; a recording without one has nothing to edit yet.
        editAction.visibility = if (has && job?.mdUri != null || editing) View.VISIBLE else View.GONE
        editAction.text = if (editing) "ذخیره" else "ویرایش"
        processAction.visibility = if (has && job?.mdUri != null && !editing) View.VISIBLE else View.GONE
        cancelAction.visibility = if (editing) View.VISIBLE else View.GONE
        if (has || it == null || editing) return
        val busy = texts.isRunning(it)
        val percent = texts.uploadPercent(it)
        // Signed out: the button signs in; the text then comes by itself.
        if (!busy && job?.done != true && !api.auth.isSignedIn) {
            transcriptEmptyText.text = LibraryTranscriber.SIGN_IN_ERROR
            transcriptAction.visibility = View.VISIBLE
            transcriptAction.text = "ورود"
            return
        }
        transcriptEmptyText.text = when {
            percent != null -> "در حال ارسال ضبط · ${Dates.persianDigits(percent.toString())}٪\nمی‌توانید صفحه را ببندید؛ متن خودش می‌آید."
            busy && texts.isWorking(it) -> "در حال نوشتن متن… می‌توانید صفحه را ببندید؛ متن خودش می‌آید."
            busy -> "منتظر اینترنت. وقتی وصل شوید، متن خودش می‌آید."
            job?.error != null -> job.error
            job?.done == true -> "متن این ضبط خالی است."
            else -> "هنوز متنی برای این ضبط گرفته نشده."
        }
        transcriptAction.visibility = if (busy || job?.done == true) View.GONE else View.VISIBLE
        transcriptAction.text = if (job?.error != null) "دوباره امتحان کنید" else "گرفتن متن"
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
        if (job?.mdUri == null) { toast("هنوز فایل متنی برای ویرایش نیست"); return }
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

    private fun cancelEdit() {
        if (!hasUnsavedEdit()) { leaveEditor(); return }
        MirzaDialog.show(this, "تغییرات ذخیره نشده‌اند", null, listOf(
            DialogButton("ادامهٔ ویرایش"),
            DialogButton("دور انداختن", DialogButton.Style.DANGER) { leaveEditor() },
        ))
    }

    /**
     * Writes the edited text into the file, keeping its title lines. The old file is copied aside
     * first, and a failed write leaves the typed text on the page so nothing is lost.
     */
    private fun saveEdit(then: (() -> Unit)? = null) {
        val it = item ?: return
        if (saving) return
        val newBody = editor.text.toString().trim()
        if (newBody == bodyText.trim()) { leaveEditor(); then?.invoke(); return }
        saving = true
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
                    toast("ذخیره نشد؛ متن شما همین‌جا مانده. دوباره امتحان کنید.")
                    return@post
                }
                bodyText = newBody
                loadTicket++
                leaveEditor()
                toast("ذخیره شد")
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
        if (!hasUnsavedEdit()) { finish(); return }
        MirzaDialog.show(this, "تغییرات ذخیره نشده‌اند", null, listOf(
            DialogButton("ذخیره و خروج", DialogButton.Style.PRIMARY) { saveEdit { finish() } },
            DialogButton("دور انداختن", DialogButton.Style.DANGER) { editing = false; finish() },
            DialogButton("ادامهٔ ویرایش"),
        ))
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
        suggestion.visibility = if (previous == null || suggestionDismissed) View.GONE else View.VISIBLE
        if (previous != null) suggestionText.text = "عنوان از متن گذاشته شد"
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
        if (job.done) { if (bodyText.isNotBlank()) items.add(SheetItem(Icon.COPY, "کپی متن") { copyText() }) }
        if (job.done && bodyText.isNotBlank()) items.add(SheetItem(Icon.SPARKLES, "پردازش", "صورت‌جلسه، جزوه، ترجمه") { showProcess() })
        else if (!texts.isRunning(it)) items.add(SheetItem(Icon.TEXT, "گرفتن متن") { texts.start(it) })
        items.add(SheetItem(Icon.SECTION, "افزودن بخش از $at") { addSection() })
        items.add(SheetItem(Icon.RECORD, "ضبط از $at") { askRecordFrom() })
        items.add(SheetItem(Icon.RENAME, "تغییر نام") { askRename() })
        items.add(SheetItem(Icon.MOVE, "انتقال به پوشهٔ دیگر") { askMove() })
        items.add(SheetItem(Icon.TRASH, "حذف ضبط", danger = true) { confirmDelete() })
        MirzaSheet.show(this, FileMeta.title(it.name, jalali, madeSec = it.createdSec), items)
    }

    private fun copyText() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(item?.name ?: "متن", bodyText))
        toast("متن کپی شد")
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
        if (!it.canSplice) return toast("این ضبط از نسخهٔ قدیمی اپ آمده و نمی‌شود وسطش ضبط کرد")
        fun go(overwrite: Boolean) {
            if (Recorder.isActive) return toast("اول ضبطی را که در جریان است تمام کنید")
            // The recording page asks for the microphone itself, records the clip, and comes back to this file when done.
            startActivity(RecordActivity.recordInto(this, it, at, overwrite))
            finish()
        }
        MirzaSheet.show(this, "ضبط از لحظهٔ ${Dates.clock(at)}", listOf(
            SheetItem(Icon.PLUS, "درج", "صدای جدید همان‌جا وارد می‌شود و بقیهٔ ضبط عقب می‌رود") { go(false) },
            SheetItem(Icon.REFRESH, "جایگزینی", "صدای جدید روی همان بخش از ضبط می‌نشیند") { go(true) },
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

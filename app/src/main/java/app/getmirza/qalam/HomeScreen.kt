package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.sqrt

/**
 * Home is "today": what is going on now and what came last. From the top:
 * 1. the recording in progress (only while there is one): live wave, last words, back and end;
 * 2. a welcome line (only while nothing is being recorded);
 * 3. files being made ready (only while there are some);
 * 4. the last three files;
 * 5. the setup card for the bubble and the keyboard (until done or closed).
 * There is no record button on this page: it is in the middle of the bottom menu, on every page.
 *
 * The page only draws. The Activity hands it the state with the show… functions and decides what a tap does.
 */
class HomeScreen(
    private val context: Context,
    private val actions: Actions,
) {
    interface Actions {
        fun openRecording()
        fun stopRecording()
        fun openFile(entry: FileEntry)
        fun fileMenu(entry: FileEntry)
        fun showAllFiles()
        fun signIn()
        fun openKeyboardPage()
        fun closeSetupCard()
        fun update()
        /** «نصب» on the update card once the download is ready. */
        fun installUpdate()
        /** «لغو» while the update downloads. */
        fun cancelUpdate()
        /** «گرفتن متن» / «دوباره» on a row of the last files. */
        fun getText(entry: FileEntry)
    }

    private val updateLine: TextView
    private val updateBar = android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; styleMirza(); visibility = View.GONE }
    private lateinit var updateButton: TextView
    private lateinit var updateCancel: TextView
    private var updateOffer: UpdateCheck.Offer? = null
    private var updateState = UpdateDownloads.State()
    private val updateCard: LinearLayout

    private val creditHost = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val recordingCard: LinearLayout
    private val recordingTitle: TextView
    private val recordingClock: TextView
    private val recordingWave = MiniLiveWave(context)
    private val recordingWords: TextView
    private val welcomeCard: LinearLayout
    private val welcomeTitle: TextView
    private val welcomeLine: TextView
    private val preparingCard: LinearLayout
    private val preparingRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val lastFilesCard: LinearLayout
    private val libraryLine: TextView
    private val lastFiles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val setupCard: LinearLayout
    private val setupBubble: TextView
    private val setupKeyboard: TextView

    private var recordingActive = false
    private var libraryCount = 0

    val view: View

    init {
        // 1. Recording in progress.
        recordingTitle = context.text("", MirzaTokens.Type.subtitle2, MirzaTokens.Accent.error).singleLine()
        recordingClock = context.text("", MirzaTokens.Type.h4).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        recordingWords = context.text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { maxLines = 2 }
        recordingCard = context.card {
            isClickable = true
            setOnClickListener { actions.openRecording() }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(View(context).apply { background = UiStyle.oval(MirzaTokens.record) }, LinearLayout.LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(8) })
                addView(recordingTitle, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(recordingClock)
            })
            addView(recordingWave, LinearLayout.LayoutParams(MATCH, context.dp(40)).apply { topMargin = context.dp(8) })
            addView(recordingWords, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(context.secondaryButton(tr("برگشت به ضبط", "Back to recording")) { actions.openRecording() }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
                addView(context.primaryButton(tr("پایان", "Stop"), Icon.STOP) { actions.stopRecording() }.apply {
                    background = UiStyle.filledBg(context, MirzaTokens.record, MirzaTokens.error.dark)
                    setTextColor(MirzaTokens.white)
                    startIcon(Icon.STOP, MirzaTokens.white)
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
        }

        // 2. Welcome.
        welcomeTitle = context.text(tr("سلام", "Hello"), MirzaTokens.Type.h6)
        welcomeLine = context.text(WELCOME_LINE, MirzaTokens.Type.body2, MirzaTokens.textSecondary)
        welcomeCard = context.card {
            addView(welcomeTitle)
            addView(welcomeLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
            addView(context.text(WELCOME_HINT, MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
        }

        // 3. Being made ready.
        preparingCard = context.card {
            addView(context.cardTitle(tr("در حال آماده شدن", "Getting ready")))
            addView(preparingRows)
        }

        // 4. The last files, with one line about the library under the title (what it holds, how it stands with the account).
        libraryLine = context.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).singleLine()
        lastFilesCard = context.card(padV = 8) {
            addView(context.cardTitle(tr("آخرین فایل‌ها", "Latest files"), tr("همه", "All")) { actions.showAllFiles() })
            addView(libraryLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(4) })
            addView(lastFiles)
        }

        // 5. Setup.
        setupBubble = setupRow(tr("حباب دیکته را روشن کنید", "Turn on the dictation bubble"), tr("روی هر برنامه حرف بزنید؛ میرزا می‌نویسد", "Speak over any app; Mirza writes it down"))
        setupKeyboard = setupRow(tr("کیبرد میرزا (اختیاری)", "Mirza keyboard (optional)"), tr("برای کسی که کیبرد صوتی می‌خواهد", "For anyone who wants a voice keyboard"))
        setupCard = context.card(padV = 8) {
            background = DashedCard(context)
            elevation = 0f
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(context.text(tr("راه‌اندازی", "Setup"), MirzaTokens.Type.h6), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(context.iconButton(Icon.CLOSE, tr("بستن", "Close"), MirzaTokens.textSecondary) { actions.closeSetupCard() })
            })
            addView(setupBubble)
            addView(rowDivider(context))
            addView(setupKeyboard)
        }

        // 0. A newer version (only while there is one); the window at start can be put off, this card stays.
        updateLine = context.text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
        updateCard = context.card {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(IconView(context, Icon.CLOUD_DOWNLOAD, MirzaTokens.Accent.info), LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(8) })
                addView(context.text(tr("نسخهٔ تازهٔ میرزا آماده است", "A new version of Mirza is ready"), MirzaTokens.Type.subtitle1), LinearLayout.LayoutParams(0, WRAP, 1f))
            })
            addView(updateLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
            addView(updateBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
            updateButton = context.primaryButton(tr("به‌روزرسانی", "Update"), Icon.DOWNLOAD) { if (updateState.phase == UpdateDownloads.Phase.READY) actions.installUpdate() else actions.update() }
            addView(updateButton, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
            updateCancel = context.textButton(tr("لغو دریافت", "Cancel download")) { actions.cancelUpdate() }.apply { visibility = View.GONE }
            addView(updateCancel, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4) })
            visibility = View.GONE
        }

        view = context.scrollPage {
            addView(header())
            addView(updateCard)
            addView(recordingCard)
            addView(welcomeCard)
            addView(preparingCard)
            addView(lastFilesCard)
            addView(setupCard)
        }
        showRecorder(RecorderHub.State(), null)
        showFiles(emptyList(), jalali = true)
    }

    // ---- What the Activity hands in --------------------------------------------------------------

    /** The recording in progress (or none). [wave] is the loudness so far, for the small live wave. */
    fun showRecorder(state: RecorderHub.State, wave: Peaks?) {
        val active = state.phase != RecorderHub.Phase.IDLE
        recordingCard.visibility = if (active) View.VISIBLE else View.GONE
        recordingActive = active
        refreshWelcome()
        if (!active) return
        val kind = if (state.online) tr("صدای ویدیو", "Video audio") else tr("جلسهٔ حضوری", "In-person meeting")
        recordingTitle.text = (if (state.phase == RecorderHub.Phase.PAUSED) tr("مکث · ", "Paused · ") else tr("در حال ضبط · ", "Recording · ")) + kind
        recordingTitle.setTextColor(if (state.phase == RecorderHub.Phase.PAUSED) MirzaTokens.Accent.warning else MirzaTokens.Accent.error)
        recordingClock.text = Dates.clock(state.elapsedMs)
        recordingWave.show(wave, state.elapsedMs)
        val words = lastTwoLines(state.liveText)
        recordingWords.text = words.ifEmpty { state.liveNote ?: tr("متن زنده با اولین کلمه‌ها اینجا می‌آید…", "Live text appears here with the first words…") }
        recordingWords.setTextColor(if (words.isEmpty()) MirzaTokens.textDisabled else MirzaTokens.textSecondary)
    }

    /** All files, newest first; this page uses the files being made ready and the first three. */
    fun showFiles(entries: List<FileEntry>, jalali: Boolean, signedIn: Boolean = false, syncOn: Boolean = true) {
        val summary = LibrarySummary.line(entries, signedIn, syncOn)
        libraryCount = entries.count { it.kind != FileKind.DICTATION }
        refreshWelcome()
        libraryLine.text = summary.orEmpty()
        libraryLine.visibility = if (summary == null) View.GONE else View.VISIBLE
        val preparing = entries.filter { it.status == FileStatus.WORKING }
        preparingCard.visibility = if (preparing.isEmpty()) View.GONE else View.VISIBLE
        preparingRows.removeAllViews()
        preparing.take(MAX_PREPARING).forEach { entry -> preparingRows.addView(preparingRow(entry)) }

        lastFiles.removeAllViews()
        if (entries.isEmpty()) {
            lastFiles.addView(context.text(EMPTY_LINE, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { setPadding(0, context.dp(4), 0, context.dp(12)) })
            return
        }
        entries.take(SHOWN_FILES).forEachIndexed { i, entry ->
            if (i > 0) lastFiles.addView(rowDivider(context))
            lastFiles.addView(fileRow(context, entry, jalali, withTile = false, onHold = { actions.fileMenu(entry) }, onGetText = { actions.getText(entry) }) { actions.openFile(entry) })
        }
    }

    /**
     * The welcome card teaches the first recording, so it is only for a library that is still new (fewer than three
     * files) and never while a recording is in progress; after that Home starts with the files.
     */
    private fun refreshWelcome() {
        welcomeCard.visibility = if (recordingActive || libraryCount >= WELCOME_UNTIL_FILES) View.GONE else View.VISIBLE
    }

    /** The header's other side: the credit when signed in, a sign-in link otherwise; and the welcome name. */
    fun showAccount(signedIn: Boolean, firstName: String, credit: String?) {
        creditHost.removeAllViews()
        if (signedIn) {
            if (credit != null) creditHost.addView(context.chip(credit, Tone.MUTED).apply { startIcon(Icon.CREDIT, MirzaTokens.textSecondary, 14) })
        } else {
            creditHost.addView(context.textButton(tr("ورود", "Sign in")) { actions.signIn() })
        }
        welcomeTitle.text = if (firstName.isBlank()) tr("سلام", "Hello") else tr("سلام $firstName", "Hello $firstName")
    }

    /** The newer version, or null to hide the card. */
    fun showUpdate(offer: UpdateCheck.Offer?) {
        updateOffer = offer
        renderUpdate()
    }

    /** The background download's state: a bar and «لغو» while it runs, «نصب» when it is ready, «دوباره» when it failed. */
    fun showUpdateProgress(state: UpdateDownloads.State) {
        updateState = state
        renderUpdate()
    }

    private fun renderUpdate() {
        val offer = updateOffer
        val state = updateState.takeIf { it.version == offer?.version } ?: UpdateDownloads.State()
        updateCard.visibility = if (offer == null) View.GONE else View.VISIBLE
        if (offer == null) return
        val percent = state.percent
        updateBar.visibility = if (state.phase == UpdateDownloads.Phase.DOWNLOADING) View.VISIBLE else View.GONE
        updateBar.isIndeterminate = percent == null
        if (percent != null) updateBar.progress = percent
        updateCancel.visibility = if (state.phase == UpdateDownloads.Phase.DOWNLOADING) View.VISIBLE else View.GONE
        updateButton.visibility = if (state.phase == UpdateDownloads.Phase.DOWNLOADING) View.GONE else View.VISIBLE
        updateButton.text = when (state.phase) {
            UpdateDownloads.Phase.READY -> tr("نصب", "Install")
            UpdateDownloads.Phase.FAILED -> tr("دوباره", "Retry")
            else -> tr("به‌روزرسانی", "Update")
        }
        when (state.phase) {
            UpdateDownloads.Phase.DOWNLOADING -> { val shown = percent?.toString().orEmpty(); updateLine.text = if (percent == null) tr("در حال دریافت — می‌توانید به کارتان ادامه دهید.", "Downloading — you can keep using the app.") else tr("در حال دریافت · ${Dates.persianDigits(shown)}٪ — می‌توانید به کارتان ادامه دهید.", "Downloading · $shown% — you can keep using the app."); return }
            UpdateDownloads.Phase.READY -> { updateLine.text = tr("دریافت تمام شد. «نصب» را بزنید؛ فایل‌هایتان پاک نمی‌شود.", "The download finished. Tap “Install”; your files are not removed."); return }
            UpdateDownloads.Phase.FAILED -> { updateLine.text = state.error.orEmpty().ifEmpty { tr("دریافت کامل نشد.", "The download didn't finish.") }; return }
            UpdateDownloads.Phase.IDLE -> Unit
        }
        updateLine.text = tr("نسخهٔ ${Dates.persianDigits(offer.version)}", "Version ${Dates.persianDigits(offer.version)}") +
            (if (offer.channel == UpdateCheck.BETA) tr(" (آزمایشی)", " (test)") else "") +
            tr(" · دریافت و نصب از داخل برنامه، بی‌آنکه چیزی از فایل‌هایتان پاک شود.", " · Download and install from inside the app; none of your files are removed.")
    }

    /** The setup card: hidden once closed or once both are on. */
    fun showSetup(closed: Boolean, bubbleOn: Boolean, keyboardOn: Boolean) {
        setupCard.visibility = if (closed || (bubbleOn && keyboardOn)) View.GONE else View.VISIBLE
        markDone(setupBubble, bubbleOn)
        markDone(setupKeyboard, keyboardOn)
    }

    // ---- Pieces ------------------------------------------------------------------------------------

    private fun header() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(MirzaTokens.Size.HEADER)
        // The Mirza "M" mark, from the brand file (getmirza.ir/brand/mirza-mark.svg), never redrawn.
        addView(ImageView(context).apply { setImageResource(R.drawable.mirza_mark); contentDescription = tr("میرزا", "Mirza") },
            LinearLayout.LayoutParams(context.dp(32), context.dp(32)))
        addView(context.text(tr("میرزا", "Mirza"), MirzaTokens.Type.h5), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = context.dp(8) })
        addView(creditHost)
    }

    private fun preparingRow(entry: FileEntry) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, context.dp(8), 0, context.dp(8))
        isClickable = true
        setOnClickListener { actions.openFile(entry) }
        addView(context.text(entry.title, MirzaTokens.Type.subtitle2).singleLine())
        addView(GradientBar(context), LinearLayout.LayoutParams(MATCH, context.dp(4)).apply { topMargin = context.dp(8) })
        addView(context.text(tr("متن در حال آماده شدن است؛ لازم نیست اینجا بمانید.", "The text is being prepared; you don't need to stay here."), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
    }

    private fun setupRow(title: String, hint: String) = context.text("$title\n$hint", MirzaTokens.Type.body2).apply {
        minHeight = context.dp(56)
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        background = pressable(context)
        setOnClickListener { actions.openKeyboardPage() }
        val first = title.length
        text = android.text.SpannableString("$title\n$hint").apply {
            setSpan(android.text.style.ForegroundColorSpan(MirzaTokens.textSecondary), first, length, 0)
            setSpan(android.text.style.RelativeSizeSpan(0.86f), first, length, 0)
        }
    }

    private fun markDone(row: TextView, done: Boolean) {
        row.setCompoundDrawablesRelative(null, null, iconDrawable(context, if (done) Icon.CHECK else Icon.CHEVRON_START,
            if (done) MirzaTokens.Accent.success else MirzaTokens.textSecondary, 20), null)
    }

    private fun lastTwoLines(text: String): String {
        val words = text.trim()
        if (words.length <= LIVE_CHARS) return words
        return "…" + words.takeLast(LIVE_CHARS).substringAfter(' ')
    }

    private companion object {
        const val SHOWN_FILES = 3
        const val WELCOME_UNTIL_FILES = 3
        const val MAX_PREPARING = 3
        const val LIVE_CHARS = 120
        val WELCOME_LINE: String get() = tr("یک ضربه روی دکمهٔ قرمز؛ متن و خلاصه خودشان می‌آیند.", "Tap the red button; the text and summary come by themselves.")
        val WELCOME_HINT: String get() = tr("برای صدای ویدیو یا تماس، دکمه را نگه دارید.", "For video audio or a call, hold the button.")
        val EMPTY_LINE: String get() = tr("هنوز فایلی در کتابخانه نیست. اولین ضبط، اسکن یا ویسی که به میرزا بدهید اینجا می‌آید.", "Nothing in the library yet. Your first recording, scan or shared voice message will show up here.")
    }
}

/** The setup card's dashed outline (it is a suggestion, not content). */
private class DashedCard(private val context: Context) : android.graphics.drawable.Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
        color = MirzaTokens.buttonOutlined
        pathEffect = DashPathEffect(floatArrayOf(context.dp(6).toFloat(), context.dp(4).toFloat()), 0f)
    }
    private val rect = RectF()

    override fun draw(c: Canvas) {
        val half = paint.strokeWidth / 2
        rect.set(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half)
        val r = context.dp(MirzaTokens.Radius.CARD).toFloat()
        c.drawRoundRect(rect, r, r, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * The small live wave of Home's recording card: the last 40 seconds as thin bars in the app icon's five colours,
 * newest on the left end of a left-to-right strip (time runs left to right, like every timeline).
 * The full live timeline with zoom and dB scale comes with the new recording page (step 3).
 */
class MiniLiveWave(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var peaks: Peaks? = null
    private var endMs = 0L

    init { layoutDirection = LAYOUT_DIRECTION_LTR }

    fun show(peaks: Peaks?, elapsedMs: Long) {
        this.peaks = peaks
        endMs = elapsedMs
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val step = context.dp(4).toFloat()
        val bars = (width / step).toInt().coerceAtLeast(1)
        val spanMs = 40_000L
        val startMs = endMs - spanMs
        paint.strokeWidth = context.dp(2).toFloat()
        val p = peaks
        for (i in 0 until bars) {
            val from = startMs + spanMs * i / bars
            val to = startMs + spanMs * (i + 1) / bars
            val level = if (p == null || to <= 0) 0f else sqrt(p.maxBetween(maxOf(0, from), to))
            val h = maxOf(paint.strokeWidth, level * height)
            val x = step * (i + 0.5f)
            paint.color = if (level < 0.08f) MirzaTokens.divider else MirzaTokens.wave[(level * 4.99f).toInt().coerceIn(0, 4)]
            c.drawLine(x, (height - h) / 2, x, (height + h) / 2, paint)
        }
    }
}

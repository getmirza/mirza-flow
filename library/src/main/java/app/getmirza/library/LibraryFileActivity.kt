package app.getmirza.library

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.Icon
import app.getmirza.qalam.IconView
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.MirzaSheet
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.SheetItem
import app.getmirza.qalam.SignIn
import app.getmirza.qalam.Snack
import app.getmirza.qalam.Tone
import app.getmirza.qalam.UiStyle
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.appLayoutDirection
import app.getmirza.qalam.card
import app.getmirza.qalam.chip
import app.getmirza.qalam.dp
import app.getmirza.qalam.iconButton
import app.getmirza.qalam.pressable
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.singleLine
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The page of one file («پرونده») in the library: its player (when the audio is on this phone), its text with the
 * speakers and the times where the account knows them, and the actions (share, copy, export, move). A tap on a
 * sentence plays from that moment. The summary and the question tabs are not built yet and say so.
 *
 * It asks the app (LibraryHost) for the file and never touches the app's storage. Start it with [intent].
 */
class LibraryFileActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val trace = "lib-" + UUID.randomUUID().toString().take(8)
    private var host: LibraryHost? = null
    private var appliedDark = true
    private var info: FileInfo? = null
    private var shown: SourceText? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var polls = 0

    private lateinit var titleView: TextView
    private lateinit var metaBox: LinearLayout
    private val editBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(12)) } }
    private lateinit var playerBox: LinearLayout
    private lateinit var playIcon: IconView
    private lateinit var seek: SeekBar
    private lateinit var timeLabel: TextView
    private lateinit var stateBox: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var stateProgress: ProgressBar
    private lateinit var stateAction: TextView
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private val tabsBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL } }
    private var selectedTab = 0
    private lateinit var summaryBox: LinearLayout
    private lateinit var summaryText: TextView
    /** The app's outputs row (minutes, study notes, «+ پردازش»), in a box of its own so the «متن» tab alone shows it. */
    private var outputsRow: OutputsRow? = null
    private lateinit var outputsBox: LinearLayout
    private val sentences = ArrayList<TextView>()
    private var activeSentence = -1

    private val tick = object : Runnable {
        override fun run() {
            updatePlayer()
            if (player?.isPlaying == true) main.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        host = LibraryHost.get()
        if (host == null || key == null) { finish(); return }
        setContentView(buildUi())
        load()
        Monitoring.screen("library_file")
    }

    override fun onPause() {
        if (player?.isPlaying == true) togglePlay()
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { player?.release() }
        player = null
        outputsRow?.release()
        io.shutdown()
        super.onDestroy()
    }

    private val key: String? get() = intent.getStringExtra(EXTRA_KEY)

    // ---------------------------------------------------------------- the page

    private fun buildUi(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { finish() })
        titleView = text("", MirzaTokens.Type.subtitle1).singleLine()
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconButton(Icon.MORE, tr("گزینه‌های بیشتر", "More options")) { menu() })
        column.addView(bar)

        playerBox = playerCard()
        column.addView(playerBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
        column.addView(tabs(), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        outputsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        outputsRow = key?.let { k -> host?.outputsRow(this, k) { if (!isDestroyed) load() } }
        outputsRow?.let { outputsBox.addView(it.view, LinearLayout.LayoutParams(MATCH, WRAP)) }
        column.addView(outputsBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })

        stateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        stateText = text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
        stateProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; styleMirza() }
        stateAction = textButton("") { }
        stateBox.addView(stateText)
        stateBox.addView(stateProgress, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        stateBox.addView(stateAction, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        column.addView(stateBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        summaryText = text("", MirzaTokens.Type.body1).apply { setLineSpacing(dp(3).toFloat(), 1f); setTextIsSelectable(true) }
        summaryBox = card(padV = 16) { addView(summaryText) }.apply { visibility = View.GONE }
        column.addView(summaryBox, LinearLayout.LayoutParams(MATCH, WRAP))
        metaBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, dp(12)) }
        column.addView(metaBox)
        column.addView(editBox, LinearLayout.LayoutParams(MATCH, WRAP))

        scroll = ScrollView(this).apply { isFillViewport = true; addView(column) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(actionBar(), LinearLayout.LayoutParams(MATCH, WRAP))
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    top = b.top; bottom = b.bottom
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
                }
                v.setPadding(0, top, 0, bottom)
                insets
            }
        }
        return root
    }

    /** The player: play/pause, the position bar and the clock. Hidden when the audio is not on this phone. */
    private fun playerCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
        setPadding(dp(12), dp(8), dp(16), dp(8))
        visibility = View.GONE
        playIcon = IconView(context, Icon.PLAY, MirzaTokens.Accent.primary).apply {
            isClickable = true
            background = pressable(context)
            contentDescription = tr("پخش", "Play")
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { togglePlay() }
        }
        addView(playIcon, LinearLayout.LayoutParams(dp(48), dp(48)))
        seek = SeekBar(context).apply {
            styleMirza()
            max = 1000
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    val mp = player ?: return
                    if (fromUser && prepared && mp.duration > 0) { mp.seekTo(mp.duration * p / 1000); updatePlayer() }
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        }
        addView(seek, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4); marginEnd = dp(8) })
        timeLabel = text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_LTR }
        addView(timeLabel)
    }

    /** «متن» is the page; «خلاصه» shows a summary the file already has, else says «به‌زودی»; «پرسش» comes in a later stage. Nothing is faked. */
    private fun tabs(): View = tabsBox.also { drawTabs() }

    private fun drawTabs() {
        tabsBox.removeAllViews()
        val summaryHere = !info?.summary.isNullOrBlank()
        fun tab(label: String, on: Boolean, soon: Boolean, onTap: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = dp(48)
            setPadding(0, dp(6), 0, 0)
            isClickable = true
            val color = if (on) MirzaTokens.Accent.primary else MirzaTokens.textSecondary
            addView(text(label, MirzaTokens.Type.subtitle2, color).apply { gravity = Gravity.CENTER })
            if (soon) addView(text(tr("به‌زودی", "Soon"), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER })
            if (on) addView(View(context).apply { setBackgroundColor(MirzaTokens.Accent.primary) }, LinearLayout.LayoutParams(MATCH, dp(2)).apply { topMargin = dp(4) })
            setOnClickListener { onTap() }
            contentDescription = if (soon) "$label — ${tr("به‌زودی", "soon")}" else label
        }
        val soonTap = { Snack.show(this, tr("این برگه در مرحلهٔ بعد ساخته می‌شود.", "This tab is built in the next stage.")) }
        tabsBox.addView(tab(tr("متن", "Text"), selectedTab == 0, false) { selectTab(0) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        tabsBox.addView(tab(tr("خلاصه", "Summary"), selectedTab == 1, !summaryHere) { if (summaryHere) selectTab(1) else soonTap() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        tabsBox.addView(tab(tr("پرسش", "Ask"), false, true, soonTap), LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun selectTab(n: Int) {
        selectedTab = n
        drawTabs()
        body.visibility = if (n == 0) View.VISIBLE else View.GONE
        outputsBox.visibility = if (n == 0) View.VISIBLE else View.GONE
        summaryBox.visibility = if (n == 1) View.VISIBLE else View.GONE
        if (n == 1) summaryText.text = info?.summary.orEmpty()
    }

    /** Share, copy, export, move: acting on the whole text / the file. */
    private fun actionBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(MirzaTokens.paper)
        fun item(icon: Icon, label: String, onTap: () -> Unit) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            background = pressable(context)
            minimumHeight = dp(64)
            contentDescription = label
            addView(IconView(context, icon, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(text(label, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER })
            setOnClickListener { onTap() }
        }
        addView(item(Icon.SHARE, tr("اشتراک", "Share")) { share() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(item(Icon.COPY, tr("کپی همه", "Copy all")) { copy() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(item(Icon.DOWNLOAD, tr("خروجی", "Export")) { export() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(item(Icon.MOVE, tr("انتقال", "Move")) { askMove() }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    // ---------------------------------------------------------------- loading

    private fun load() {
        val k = key ?: return
        io.execute {
            val file = host?.info(k)
            main.post {
                if (isDestroyed) return@post
                if (file == null) { Snack.show(this, tr("این پرونده پیدا نشد", "This file was not found")); finish(); return@post }
                info = file
                drawTabs()
                outputsRow?.refresh()
                showHeader(file)
                loadText(file)
            }
        }
    }

    private fun showHeader(file: FileInfo) {
        titleView.text = file.title
        metaBox.removeAllViews()
        val parts = ArrayList<Pair<String, Tone>>()
        parts += file.state.word to file.state.tone
        if (file.durationMs > 0) parts += Dates.duration(file.durationMs) to Tone.MUTED
        parts.forEach { (label, tone) -> metaBox.addView(chip(label, tone), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) }) }
        editBox.removeAllViews()
        file.editLabel?.let { label -> editBox.addView(secondaryButton(label, Icon.PENCIL) { host?.openEditor(this, file.key) }, LinearLayout.LayoutParams(MATCH, WRAP)) }
        if (file.audio != null) preparePlayer(file) else {
            playerBox.visibility = View.GONE
        }
    }

    private fun loadText(file: FileInfo) {
        io.execute {
            val local = file.localText?.takeIf { it.segments.isNotEmpty() }
            val outcome: TextOutcome = when {
                local != null -> TextOutcome.Found(local, fromCopy = true)
                file.serverId != null -> LibraryText(this, host!!.api(), trace).read(file.serverId)
                // Not in the account yet: the text, if any, is the one being made on the phone.
                file.state == FileState.SENDING || file.state == FileState.EXTRACTING || file.state == FileState.WAITING -> TextOutcome.NotReady(TextState.PENDING)
                file.state == FileState.FAILED -> TextOutcome.NotReady(TextState.FAILED)
                else -> TextOutcome.Missing
            }
            main.post { if (!isDestroyed) showOutcome(file, outcome) }
        }
    }

    private fun showOutcome(file: FileInfo, outcome: TextOutcome) {
        body.removeAllViews()
        sentences.clear()
        activeSentence = -1
        shown = null
        stateBox.visibility = View.GONE
        when (outcome) {
            is TextOutcome.Found -> { shown = outcome.text; drawText(outcome.text, file) }
            is TextOutcome.NotReady -> {
                if (outcome.state == TextState.FAILED) state(failedWords(outcome.reason), error = true)
                else {
                    state(tr("متن در حال آماده شدن است؛ می‌توانید صفحه را ببندید، خودش می‌آید.", "The text is being made; you can close this page, it will come by itself."), progress = true)
                    if (polls++ < MAX_POLLS) main.postDelayed({ if (!isDestroyed) load() }, POLL_MS)
                }
            }
            TextOutcome.NoText -> state(noTextWords())
            TextOutcome.Missing -> state(
                if (file.serverId == null) noTextWords() else tr("این پرونده دیگر در حساب شما نیست.", "This file is no longer in your account."),
            )
            TextOutcome.Unreachable -> state(tr("الان نمی‌شود متن را از حساب گرفت؛ اتصال را بررسی کنید.", "Can't get the text from your account now; check the connection."), retry = true)
            TextOutcome.SignedOut -> state(tr("برای دیدن متن این پرونده وارد حساب شوید.", "Sign in to see this file's text."), signIn = true)
        }
    }

    private fun noTextWords() = tr("برای این پرونده هنوز متنی نیست.", "This file has no text yet.") +
        if (info?.editLabel != null) " " + tr("از منوی بالا می‌توانید آن را بخواهید.", "You can ask for it from the menu above.") else ""

    private fun failedWords(reason: String?) =
        (reason?.takeIf { it.isNotBlank() } ?: tr("متن این پرونده ساخته نشد.", "This file's text could not be made.")) +
            if (info?.editLabel != null) " " + tr("از منوی بالا می‌توانید دوباره بخواهید.", "You can ask again from the menu above.") else ""

    private fun state(words: String, error: Boolean = false, progress: Boolean = false, retry: Boolean = false, signIn: Boolean = false) {
        stateBox.visibility = View.VISIBLE
        stateText.text = words
        stateText.setTextColor(if (error) MirzaTokens.Accent.error else MirzaTokens.textSecondary)
        stateProgress.visibility = if (progress) View.VISIBLE else View.GONE
        stateAction.visibility = if (retry || signIn) View.VISIBLE else View.GONE
        stateAction.text = if (signIn) tr("ورود", "Sign in") else tr("دوباره", "Try again")
        stateAction.setOnClickListener {
            if (signIn) host?.api()?.let { SignIn.start(this, it) } else info?.let { loadText(it) }
        }
    }

    // ---------------------------------------------------------------- the text

    private fun drawText(text: SourceText, file: FileInfo) {
        val order = text.speakers
        val multiple = order.size > 1
        text.segments.forEachIndexed { i, seg ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                isClickable = true
                setOnClickListener { tapped(i) }
            }
            if (TextLogic.showsSpeaker(text.segments, i, multiple)) {
                val name = Dates.persianDigits(TextLogic.speakerName(seg.speaker.orEmpty(), order))
                val at = seg.startMs?.let { "  ${TextLogic.clock(it)}" }.orEmpty()
                row.addView(text(name + at, MirzaTokens.Type.caption, MirzaTokens.Accent.primary).apply { setPadding(0, dp(6), 0, 0) })
            } else if (seg.startMs != null) {
                row.addView(text(TextLogic.clock(seg.startMs), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }
            val sentence = text(seg.text, MirzaTokens.Type.body1).apply {
                // Holding a word selects part of the sentence to copy; a short tap still plays from it.
                setTextIsSelectable(true)
                setLineSpacing(dp(3).toFloat(), 1f)
                setOnClickListener { tapped(i) }
            }
            row.addView(sentence)
            row.contentDescription = seg.text
            sentences += sentence
            body.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            row.tag = i
        }
        updatePlayer()
    }

    private fun tapped(index: Int) {
        val seg = shown?.segments?.getOrNull(index) ?: return
        val mp = player
        val at = seg.startMs
        when {
            mp == null || !prepared -> if (info?.audio == null) Snack.show(this, tr("صدای این پرونده روی این گوشی نیست.", "This file's audio is not on this phone."))
            at == null -> Snack.show(this, tr("برای این جمله زمانی ثبت نشده.", "No time was recorded for this sentence."))
            else -> {
                mp.seekTo(at.toInt())
                if (!mp.isPlaying) togglePlay() else updatePlayer()
                Monitoring.event("library_sentence_played", emptyMap())
            }
        }
    }

    private fun highlight(index: Int) {
        if (index == activeSentence) return
        activeSentence = index
        sentences.forEachIndexed { i, tv ->
            (tv.parent as? View)?.background = if (i == index) UiStyle.rect(MirzaTokens.alpha(MirzaTokens.Accent.primary, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.CHIP)) else null
        }
        if (index >= 0 && player?.isPlaying == true) {
            val row = sentences[index].parent as? View ?: return
            val top = row.top - dp(40)
            if (row.top < scroll.scrollY || row.bottom > scroll.scrollY + scroll.height * 3 / 4) scroll.smoothScrollTo(0, top.coerceAtLeast(0))
        }
    }

    // ---------------------------------------------------------------- the player

    private fun preparePlayer(file: FileInfo) {
        val uri = file.audio ?: return
        playerBox.visibility = View.VISIBLE
        if (player != null) return
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
            mp.setDataSource(this, uri)
            mp.setOnPreparedListener { prepared = true; updatePlayer() }
            mp.setOnCompletionListener { setPlayIcon(false); updatePlayer() }
            mp.setOnErrorListener { _, _, _ -> prepared = false; playerBox.visibility = View.GONE; true }
            mp.prepareAsync()
        }.onFailure { playerBox.visibility = View.GONE }
    }

    private fun togglePlay() {
        val mp = player ?: return
        if (!prepared) return
        if (mp.isPlaying) { mp.pause(); setPlayIcon(false) } else { mp.start(); setPlayIcon(true); main.post(tick) }
    }

    private fun setPlayIcon(playing: Boolean) {
        playIcon.icon = if (playing) Icon.PAUSE else Icon.PLAY
        playIcon.contentDescription = if (playing) tr("مکث", "Pause") else tr("پخش", "Play")
        playIcon.invalidate()
    }

    private fun updatePlayer() {
        val mp = player ?: return
        if (!prepared) return
        val duration = mp.duration.coerceAtLeast(0)
        val position = mp.currentPosition.coerceIn(0, duration.coerceAtLeast(1))
        if (duration > 0) seek.progress = (position * 1000L / duration).toInt()
        timeLabel.text = "${TextLogic.clock(position.toLong())} / ${TextLogic.clock(duration.toLong())}"
        // Nothing is lit until the sound has started or been moved: the first sentence is not "being said" yet.
        val started = mp.isPlaying || position > 0
        shown?.let { highlight(if (started) TextLogic.activeIndex(it.segments, position.toLong()) else -1) }
    }

    // ---------------------------------------------------------------- actions

    private fun plainOrTell(): String? {
        val text = shown?.plain
        if (text.isNullOrBlank()) Snack.show(this, tr("هنوز متنی برای این پرونده نیست.", "There is no text for this file yet."))
        return text?.takeIf { it.isNotBlank() }
    }

    private fun share() {
        val text = plainOrTell() ?: return
        Monitoring.event("library_share", emptyMap())
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, info?.title), null))
    }

    /** «کپی همه»: the whole of what the open tab shows (the text, or the summary on its tab). A part: hold a word. */
    private fun copy() {
        val summary = info?.summary?.takeIf { selectedTab == 1 && it.isNotBlank() }
        val text = summary ?: plainOrTell() ?: return
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(info?.title ?: tr("متن", "Text"), text))
        Monitoring.event("library_copy_all", mapOf("tab" to if (summary != null) "summary" else "text", "chars" to text.length))
        Snack.show(this, if (summary != null) tr("همهٔ خلاصه کپی شد", "The whole summary was copied") else tr("همهٔ متن کپی شد", "The whole text was copied"))
    }

    private fun export() {
        val text = plainOrTell() ?: return
        Monitoring.event("library_export", emptyMap())
        host?.exportText(this, info?.title.orEmpty(), text)
    }

    private fun menu() {
        val file = info ?: return
        val items = ArrayList<SheetItem>()
        file.editLabel?.let { label -> items += SheetItem(Icon.PENCIL, label) { host?.openEditor(this, file.key) } }
        items += SheetItem(Icon.MOVE, tr("انتقال به کتابخانهٔ دیگر", "Move to another library")) { askMove() }
        if (file.canRemove) items += SheetItem(Icon.TRASH, tr("برداشتن از کتابخانه", "Remove from library"), tr("فایل و متن پاک نمی‌شود", "No file or text is deleted"), danger = true) { confirmRemove() }
        MirzaSheet.show(this, file.title, items)
    }

    private fun confirmRemove() {
        val file = info ?: return
        MirzaDialog.show(this, tr("از کتابخانه برداشته شود؟", "Remove from the library?"),
            tr("فقط از فهرست کتابخانه برداشته می‌شود. هیچ فایل یا متنی پاک نمی‌شود.", "It only leaves the library list. No file or text is deleted."), listOf(
                DialogButton(tr("نه", "No")),
                DialogButton(tr("برداشتن", "Remove"), DialogButton.Style.DANGER) {
                    io.execute { host?.removeFromLibrary(file.key); main.post { if (!isDestroyed) finish() } }
                },
            ))
    }

    private fun askMove() {
        val file = info ?: return
        val h = host ?: return
        if (!h.api().auth.isSignedIn) return SignIn.start(this, h.api())
        Snack.show(this, tr("در حال گرفتن کتابخانه‌ها…", "Getting your libraries…"))
        io.execute {
            val libraries = LibraryApi(h.api()).libraries()
            main.post {
                if (isDestroyed) return@post
                if (libraries == null) return@post Snack.show(this, tr("برای انتقال باید به اینترنت وصل باشید.", "You need to be online to move a file."), long = true)
                val items = libraries.filter { !it.archived }.map { lib ->
                    val here = lib.id == file.libraryId || (file.libraryId.isEmpty() && lib.isDefault)
                    SheetItem(if (here) Icon.CHECK else Icon.FILES, lib.name, if (here) tr("اینجاست", "It is here") else null) { if (!here) move(file, lib.id, lib.name) }
                } + SheetItem(Icon.PLUS, tr("کتابخانهٔ تازه…", "New library…")) { askNewLibrary(file) }
                MirzaSheet.show(this, tr("انتقال «${file.title}» به", "Move “${file.title}” to"), items)
            }
        }
    }

    private fun askNewLibrary(file: FileInfo) {
        MirzaDialog.askText(this, tr("کتابخانهٔ تازه", "New library"), "", tr("ساخت و انتقال", "Create and move")) { name ->
            io.execute {
                val made = host?.let { LibraryApi(it.api()).create(name) }
                main.post {
                    if (isDestroyed) return@post
                    if (made == null) Snack.show(this, tr("کتابخانه ساخته نشد؛ اتصال و نام را بررسی کنید.", "The library could not be made; check the connection and the name."), long = true)
                    else move(file, made.id, made.name)
                }
            }
        }
    }

    private fun move(file: FileInfo, libraryId: String, libraryName: String) {
        io.execute {
            val result = host?.let { LibraryApi(it.api()).move(file.clientRef, libraryId) }
            if (result == MoveResult.Done) host?.moved(file.key, libraryId)
            main.post {
                if (isDestroyed) return@post
                when (result) {
                    MoveResult.Done -> {
                        info = file.copy(libraryId = libraryId)
                        Monitoring.event("library_moved", emptyMap())
                        Snack.show(this, tr("به «$libraryName» منتقل شد.", "Moved to “$libraryName”."))
                    }
                    MoveResult.NotMovable -> Snack.show(this, tr("این پرونده را از اینجا نمی‌شود منتقل کرد.", "This file can't be moved from here."), long = true)
                    else -> Snack.show(this, tr("انتقال انجام نشد؛ اتصال را بررسی کنید.", "The move did not go through; check the connection."), long = true)
                }
            }
        }
    }

    companion object {
        const val EXTRA_KEY = "file_key"
        private const val POLL_MS = 6000L
        private const val MAX_POLLS = 20

        fun intent(context: Context, key: String): Intent = Intent(context, LibraryFileActivity::class.java).putExtra(EXTRA_KEY, key)
    }
}

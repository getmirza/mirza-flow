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
import kotlin.math.abs
import android.view.MotionEvent
import android.view.GestureDetector
import android.graphics.Rect
import android.widget.TextView
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.FastScrollThumb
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
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.iconButton
import app.getmirza.qalam.pressable
import app.getmirza.qalam.singleLine
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The one page of a file («پرونده»), the same for a recording, a link, a document and a file only in the account:
 * at the top its name and the tabs (متن، خلاصه، بپرس), at the bottom the player (when the audio is on this phone) and
 * the actions (edit, copy, share); only what is between them scrolls. Everything else is in «⋯», in the same order
 * for every file. A tap on a sentence plays from that moment.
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
    private var downloading = false

    private lateinit var titleView: TextView
    private lateinit var originalView: TextView
    /** The app's card with the original picture or PDF, where a recording has its player; hidden while empty. */
    private var originalCard: View? = null
    private val originalBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private lateinit var metaView: TextView
    private val noticeBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private lateinit var playerBox: LinearLayout
    private lateinit var playIcon: IconView
    private lateinit var seek: SeekBar
    private lateinit var timeLabel: TextView
    private lateinit var stateBox: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var stateProgress: ProgressBar
    private lateinit var stateAction: TextView
    /** The buttons of a file without a text ([FileInfo.textAsk]). */
    private lateinit var stateMain: TextView
    private lateinit var stateSecond: TextView
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private val tabsBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL } }
    private var selectedTab = 0
    private lateinit var summaryBox: LinearLayout
    private lateinit var summaryText: TextView
    private lateinit var summaryAskText: TextView
    private lateinit var summaryAskButton: TextView
    private lateinit var summaryAskNote: TextView
    /** The app's outputs row (minutes, study notes, «+ پردازش»), in a box of its own so the «متن» tab alone shows it. */
    private var outputsRow: OutputsRow? = null
    private lateinit var outputsBox: LinearLayout
    /** The «پرسش» tab: the conversation sits in the page's column, the box to ask in replaces the action bar. */
    private var askPanel: AskPanel? = null
    private lateinit var askBox: LinearLayout
    private lateinit var askInputBox: LinearLayout
    private lateinit var actionBarView: View
    private lateinit var editItem: View
    /** Where each tab was scrolled to: the tabs stay in sight, so one goes back and forth between them. */
    private val tabScroll = IntArray(3)
    /** Opened from a citation of the library's answer: play from this moment once the sound is ready. */
    private var startAtMs: Long? = null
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
        startAtMs = intent.getLongExtra(EXTRA_START_MS, -1).takeIf { it >= 0 }
        setContentView(buildUi())
        if (intent.getBooleanExtra(EXTRA_ASK, false)) selectTab(2)
        // Downloaded to be edited: once, not again after a rotation.
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_EDIT, false)) key?.let { host?.editText(this, it, summary = false) }
        intent.getStringExtra(EXTRA_NOTICE)?.let { Snack.show(this, it, long = true) }
        load()
        Monitoring.screen("library_file")
    }

    /** Back from the editor, a renamed or deleted recording, or another app: the page reads the file again. */
    override fun onRestart() {
        super.onRestart()
        stopped = false
        polls = 0
        load()
    }

    override fun onPause() {
        if (player?.isPlaying == true) togglePlay()
        super.onPause()
    }

    /** The editor may write this recording again meanwhile, so the player opens the file afresh, at the same place. */
    override fun onStop() {
        player?.let { mp -> if (prepared) keptMs = mp.currentPosition; runCatching { mp.release() } }
        player = null
        prepared = false
        stopped = true
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        runCatching { player?.release() }
        player = null
        outputsRow?.release()
        askPanel?.release()
        io.shutdown()
        super.onDestroy()
    }

    private val key: String? get() = intent.getStringExtra(EXTRA_KEY)

    // ---------------------------------------------------------------- the page

    private fun buildUi(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { finish() })
        titleView = text("", MirzaTokens.Type.subtitle1).singleLine().apply {
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                if (info?.changeable == true) outputsRow?.rename()
                else if (info != null) Snack.show(this@LibraryFileActivity, tr("این پرونده‌ی قدیمی از حساب شما آمده و نامش را از اینجا نمی‌شود عوض کرد.", "This older file comes from your account and can't be renamed from here."), long = true)
            }
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconButton(Icon.MORE, tr("گزینه‌های بیشتر", "More options")) { menu() })
        header.addView(bar)
        metaView = text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).singleLine().apply { setPadding(dp(4), 0, dp(4), 0) }
        // The original file, one tap from the top (owner, 9 Azar 1405: it was there but hard to find).
        originalView = text(tr("فایل اصلی", "Original file"), MirzaTokens.Type.caption, MirzaTokens.Accent.primary).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(32)
            setPadding(dp(8), 0, dp(8), 0)
            background = pressable(this@LibraryFileActivity)
            visibility = View.GONE
            setOnClickListener { key?.let { k -> Monitoring.event("library_original", emptyMap()); host?.showOriginal(this@LibraryFileActivity, k) } }
        }
        header.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(metaView, LinearLayout.LayoutParams(WRAP, WRAP))
            addView(originalView, LinearLayout.LayoutParams(WRAP, WRAP))
        })
        header.addView(tabs(), LinearLayout.LayoutParams(MATCH, WRAP))
        column.addView(noticeBox, LinearLayout.LayoutParams(MATCH, WRAP))
        originalCard = key?.let { k -> host?.originalCard(this, k) }
        originalCard?.let { originalBox.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }) }
        column.addView(originalBox, LinearLayout.LayoutParams(MATCH, WRAP))
        playerBox = playerCard()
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
        stateMain = primaryButton("") { getText(second = false) }.apply { visibility = View.GONE }
        stateSecond = textButton("") { getText(second = true) }.apply { visibility = View.GONE; gravity = Gravity.CENTER }
        stateBox.addView(stateMain, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        stateBox.addView(stateSecond, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
        column.addView(stateBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        summaryText = text("", MirzaTokens.Type.body1).apply { setLineSpacing(dp(3).toFloat(), 1f); setTextIsSelectable(true) }
        summaryAskText = text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }
        summaryAskButton = textButton("") { outputsRow?.makeSummary(); drawSummary() }
        summaryAskNote = text(tr("متن به سرور میرزا فرستاده می‌شود و از اعتبارتان کم می‌شود.", "The text is sent to Mirza's server and uses your credit."), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }
        summaryBox = card(padV = 16) {
            addView(summaryText)
            addView(summaryAskText, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(summaryAskButton, LinearLayout.LayoutParams(WRAP, WRAP).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(12) })
            addView(summaryAskNote, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }.apply { visibility = View.GONE }
        column.addView(summaryBox, LinearLayout.LayoutParams(MATCH, WRAP))
        askBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        column.addView(askBox, LinearLayout.LayoutParams(MATCH, WRAP))
        askInputBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        actionBarView = actionBar()

        scroll = ScrollView(this).apply { isFillViewport = true; addView(column) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(FastScrollThumb.wrap(scroll), LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(playerBox, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(askInputBox, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(actionBarView, LinearLayout.LayoutParams(MATCH, WRAP))
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    // The keyboard counts too, so the box to ask in stays above it.
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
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

    // ---------------------------------------------------------------- asking this file

    /** What «پرسش» sends: the text this page shows when it is on the phone, else the account's copy by its id. */
    private fun askScope(): AskScope.OneFile {
        val file = info
        val local = file?.localText?.segments?.takeIf { it.isNotEmpty() }
        val shownHere = shown?.segments?.takeIf { it.isNotEmpty() && file?.serverId == null }
        return AskScope.OneFile(key.orEmpty(), file?.title.orEmpty(), file?.serverId, local ?: shownHere)
    }

    private fun ensureAskPanel(): AskPanel {
        askPanel?.let { return it }
        val panel = AskPanel(this, host!!.api(), askScope(), onCitation = { c -> openCitation(c) }, onChanged = {
            if (selectedTab == 2) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        })
        // Says what the answers come from; ✕ asks every file instead.
        askBox.addView(chip(tr("فقط همین پرونده ✕", "This file only ✕"), Tone.ACTIVE).apply {
            isClickable = true
            minHeight = dp(32)
            gravity = Gravity.CENTER
            contentDescription = tr("پرسیدن از همه‌ی پرونده‌ها", "Ask all files instead")
            setOnClickListener {
                Monitoring.event("ask_scope_widened")
                startActivity(AskActivity.intent(this@LibraryFileActivity).putExtra("new", true))
            }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { bottomMargin = dp(8) })
        askBox.addView(panel.messagesView, LinearLayout.LayoutParams(MATCH, WRAP))
        askInputBox.addView(panel.inputView, LinearLayout.LayoutParams(MATCH, WRAP))
        askPanel = panel
        return panel
    }

    /** A citation of this file: play from its moment; without one (a document) show the quoted piece. */
    private fun openCitation(c: AskCitation) {
        val at = c.startMs
        val mp = player
        if (at != null && mp != null && prepared) {
            mp.seekTo(at.toInt())
            if (!mp.isPlaying) togglePlay() else updatePlayer()
            Snack.show(this, tr("از ${Dates.persianDigits(TextLogic.clock(at))} پخش می‌شود", "Playing from ${TextLogic.clock(at)}"))
            return
        }
        MirzaDialog.show(this, c.title.ifBlank { tr("نشانی", "Source") }, c.quote, listOf(DialogButton(tr("باشد", "OK"), DialogButton.Style.PRIMARY)))
    }

    /**
     * The player, always in sight over the actions: play/pause, back 15 seconds, the position bar, the clock and the
     * app's own tool for the sound. Hidden when the audio is not on this phone.
     */
    private fun playerCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(MirzaTokens.paper)
        setPadding(dp(8), dp(4), dp(8), dp(4))
        visibility = View.GONE
        playIcon = IconView(context, Icon.PLAY, MirzaTokens.Accent.primary).apply {
            isClickable = true
            background = pressable(context)
            contentDescription = tr("پخش", "Play")
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { togglePlay() }
        }
        addView(playIcon, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(iconButton(Icon.BACK15, tr("۱۵ ثانیه عقب", "Back 15 seconds"), MirzaTokens.textSecondary) {
            player?.takeIf { prepared }?.let { it.seekTo((it.currentPosition - 15_000).coerceAtLeast(0)); updatePlayer() }
        })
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
        toolIcon = iconButton(Icon.WAVE, "", MirzaTokens.textSecondary) { openTool() }.apply { visibility = View.GONE }
        addView(toolIcon)
    }

    private lateinit var toolIcon: IconView

    private fun openTool() {
        val k = key ?: return
        host?.openTool(this, k, player?.takeIf { prepared }?.currentPosition?.toLong() ?: 0)
    }

    /** «متن» is the page; «خلاصه» shows a summary the file already has, else says «به‌زودی»; «پرسش» comes in a later stage. Nothing is faked. */
    private fun tabs(): View = tabsBox.also { drawTabs() }

    private fun drawTabs() {
        tabsBox.removeAllViews()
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
        tabsBox.addView(tab(tr("متن", "Text"), selectedTab == 0, false) { selectTab(0) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        tabsBox.addView(tab(tr("خلاصه", "Summary"), selectedTab == 1, false) { selectTab(1) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        tabsBox.addView(tab(tr("بپرس", "Ask"), selectedTab == 2, false) { selectTab(2) }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private var tabShown = 0
    private val tabContent get() = listOf(body, noticeBox, originalBox, outputsBox, summaryBox, askBox, askInputBox)

    /** The page slides out toward the side it leaves by, then the next one slides in from the other side. */
    private fun selectTab(n: Int) {
        val step = n - selectedTab
        tabContent.forEach { it.animate().cancel(); it.translationX = 0f; it.alpha = 1f }
        val leaving = tabContent.filter { it.visibility == View.VISIBLE }
        if (step == 0 || scroll.width == 0 || leaving.isEmpty()) { applyTab(n); return }
        selectedTab = n
        drawTabs()
        val rtl = appLayoutDirection == View.LAYOUT_DIRECTION_RTL
        val dir = (if (rtl) -1 else 1) * Integer.signum(step)
        leaving.forEachIndexed { i, v ->
            val a = v.animate().translationX(-dir * scroll.width * 0.3f).alpha(0f).setDuration(130)
            a.withEndAction {
                v.translationX = 0f; v.alpha = 1f
                if (i == 0 && selectedTab == n) applyTab(n)
            }
            a.start()
        }
    }

    private fun applyTab(n: Int) {
        val before = tabShown
        if (before != n) tabScroll[before] = scroll.scrollY
        tabShown = n
        selectedTab = n
        val entering = tabContent.filter { it.visibility != View.VISIBLE }
        drawTabs()
        body.visibility = if (n == 0) View.VISIBLE else View.GONE
        outputsBox.visibility = if (n == 0) View.VISIBLE else View.GONE
        noticeBox.visibility = outputsBox.visibility
        originalBox.visibility = outputsBox.visibility
        summaryBox.visibility = if (n == 1) View.VISIBLE else View.GONE
        if (n == 1) drawSummary()
        // «پرسش»: the conversation in the page, the box to ask in where the action bar was.
        if (n == 2) ensureAskPanel().update(askScope())
        askBox.visibility = if (n == 2) View.VISIBLE else View.GONE
        askInputBox.visibility = if (n == 2) View.VISIBLE else View.GONE
        drawActions()
        if (before != n) scroll.post { scroll.scrollTo(0, tabScroll[n]) }
        if (n == 2) Monitoring.event("ask_open", mapOf("scope" to "file"))
        slideIn(entering.filter { it.visibility == View.VISIBLE }, n - before)
    }

    /** The tab's content comes in from the side its tab is on, as the swipe moves it. */
    private fun slideIn(views: List<View>, step: Int) {
        if (step == 0 || scroll.width == 0) return
        val rtl = appLayoutDirection == View.LAYOUT_DIRECTION_RTL
        val from = (if (rtl) -1 else 1) * Integer.signum(step) * scroll.width * 0.3f
        views.forEach { v ->
            v.animate().cancel()
            v.translationX = from
            v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
    }

    /** The «خلاصه» tab: the summary, or that there is none yet with the button that makes it. */
    private fun drawSummary() {
        val summary = info?.summary?.takeIf { it.isNotBlank() }
        summaryText.visibility = if (summary != null) View.VISIBLE else View.GONE
        if (summary != null) showMarkdown(summaryText, summary)
        val ask = outputsRow?.summaryAsk() ?: SummaryAsk()
        val offer = summary == null && outputsRow != null && !ask.making
        summaryAskText.visibility = if (summary == null) View.VISIBLE else View.GONE
        summaryAskText.text = when {
            ask.making -> tr("خلاصه در حال ساختن است؛ می‌توانید صفحه را ببندید.", "The summary is being made; you can close this page.")
            ask.error != null -> tr("خلاصه ساخته نشد: ", "The summary was not made: ") + ask.error
            else -> tr("خلاصه هنوز آماده نیست.", "There is no summary yet.")
        }
        summaryAskButton.visibility = if (offer) View.VISIBLE else View.GONE
        summaryAskButton.text = if (ask.error != null) tr("دوباره بساز", "Try again") else tr("ساختن خلاصه", "Make the summary")
        summaryAskNote.visibility = summaryAskButton.visibility
    }

    /** A sideways swipe over the page moves between the tabs, in the direction they are laid out. */
    private val swipes by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                val from = e1 ?: return false
                val dx = e2.rawX - from.rawX
                if (abs(dx) < dp(72) || abs(dx) < 2 * abs(e2.rawY - from.rawY)) return false
                // The outputs chips scroll sideways and the player's bar is dragged: those keep their own swipe, and the original's card its tap.
                if (!from.isOn(scroll) || from.isOn(outputsBox) || from.isOn(playerBox)) return false
                val forward = if (appLayoutDirection == View.LAYOUT_DIRECTION_RTL) dx > 0 else dx < 0
                if (bare) return false
                val next = selectedTab + if (forward) 1 else -1
                if (next !in 0..2) return false
                selectTab(next)
                return true
            }
        })
    }

    private fun MotionEvent.isOn(view: View): Boolean {
        val area = Rect()
        return view.isShown && view.getGlobalVisibleRect(area) && area.contains(rawX.toInt(), rawY.toInt())
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!swipes.onTouchEvent(event)) return super.dispatchTouchEvent(event)
        // The swipe was ours: what is under the finger must not take it for a tap.
        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        return true
    }

    /** The actions are there when the open tab has something to act on. */
    private fun drawActions() {
        val summary = !info?.summary.isNullOrBlank()
        actionBarView.visibility = if (bare || selectedTab == 2 || (selectedTab == 1 && !summary)) View.GONE else View.VISIBLE
        // A file only in the account is brought to the phone first ([edit]).
        editItem.visibility = if (info?.let { it.canEdit || it.canDownload || selectedTab == 1 } == true) View.VISIBLE else View.GONE
    }

    /** «ویرایش»، «کپی همه»، «اشتراک»: for what the open tab shows, whole. */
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
        editItem = item(Icon.PENCIL, tr("ویرایش", "Edit")) { edit() }
        addView(editItem, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(item(Icon.COPY, tr("کپی همه", "Copy all")) { copy() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(item(Icon.SHARE, tr("اشتراک", "Share")) { share() }, LinearLayout.LayoutParams(0, WRAP, 1f))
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
                if (selectedTab == 1) drawSummary()
                askPanel?.update(askScope())
                showHeader(file)
                loadText(file)
            }
        }
    }

    private fun showHeader(file: FileInfo) {
        titleView.text = file.title
        metaView.text = file.meta
        originalView.visibility = if (file.original == null) View.GONE else View.VISIBLE
        originalView.contentDescription = file.original?.let { tr("فایل اصلی: $it", "Original file: $it") }
        toolIcon.visibility = if (file.toolLabel == null) View.GONE else View.VISIBLE
        toolIcon.contentDescription = file.toolLabel
        drawNotices(file)
        drawActions()
        if (file.audio != null) preparePlayer(file) else {
            playerBox.visibility = View.GONE
        }
    }

    private fun drawNotices(file: FileInfo) {
        noticeBox.removeAllViews()
        file.notices.forEach { notice ->
            fun answer(closed: Boolean) = host?.answerNotice(this, file.key, notice, closed) { if (!isDestroyed) load() }
            noticeBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyle.rect(MirzaTokens.neutral, dp(MirzaTokens.Radius.SHAPE))
                setPaddingRelative(dp(12), 0, dp(4), 0)
                minimumHeight = dp(48)
                addView(text(notice.words, MirzaTokens.Type.body2, if (notice.error) MirzaTokens.Accent.error else MirzaTokens.textSecondary), LinearLayout.LayoutParams(0, WRAP, 1f))
                notice.action?.let { addView(textButton(it) { answer(closed = false) }) }
                if (notice.closable) addView(iconButton(Icon.CLOSE, tr("بستن", "Close"), MirzaTokens.textSecondary) { answer(closed = true) })
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
    }

    private fun loadText(file: FileInfo) {
        // The text is being made on this phone or by its own request: nothing to look for in the account.
        if (file.textAsk?.progress == true) return showOutcome(file, TextOutcome.Missing)
        if (file.textAsk != null && file.serverId != null && shown == null && stateBox.visibility != View.VISIBLE) {
            showParts(bare = true, coming = false)
            state(tr("در حال نگاه کردن به حساب شما…", "Looking in your account…"), progress = true)
        }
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
        val ask = file.textAsk?.takeIf { outcome !is TextOutcome.Found && !(file.textInAccount && (outcome is TextOutcome.Unreachable || outcome is TextOutcome.SignedOut)) }
        // Minutes need the account; a text the phone writes for someone without one promises none.
        showParts(bare = ask != null, coming = ask?.progress == true && host?.api()?.auth?.isSignedIn == true)
        if (ask != null) {
            state(ask.words, error = ask.error, progress = ask.progress)
            stateMain.visibility = if (ask.action != null) View.VISIBLE else View.GONE
            stateMain.text = ask.action
            stateSecond.visibility = if (ask.second != null) View.VISIBLE else View.GONE
            stateSecond.text = ask.second
            // The app says when the text moves; this look is the net under it.
            if (ask.progress && polls++ < MAX_POLLS) main.postDelayed({ if (!isDestroyed) load() }, POLL_MS)
            return
        }
        when (outcome) {
            is TextOutcome.Found -> { shown = outcome.text; drawText(outcome.text, file); askPanel?.update(askScope()); outputsRow?.text(file.title, outcome.text.spoken) }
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

    private var bare = false

    /**
     * Without a text there is nothing to read, sum up, ask, copy or export: the page shows the one next step alone
     * (owner, 27 Dec). While the text is on its way the minutes and study notes can already be asked for.
     */
    private fun showParts(bare: Boolean, coming: Boolean) {
        if (bare && selectedTab != 0) applyTab(0)
        this.bare = bare
        tabsBox.visibility = if (bare) View.GONE else View.VISIBLE
        if (selectedTab == 0) outputsBox.visibility = if (bare && !coming) View.GONE else View.VISIBLE
        drawActions()
    }

    private fun getText(second: Boolean) {
        val k = key ?: return
        polls = 0
        host?.getText(this, k, second) { if (!isDestroyed) load() }
    }

    @Deprecated("Activity-based result API; this screen is a plain Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        outputsRow?.onActivityResult(requestCode, resultCode)
    }

    private fun noTextWords() = tr("برای این پرونده هنوز متنی نیست.", "This file has no text yet.")

    private fun failedWords(reason: String?) =
        reason?.takeIf { it.isNotBlank() } ?: tr("متن این پرونده ساخته نشد.", "This file's text could not be made.")

    private fun state(words: String, error: Boolean = false, progress: Boolean = false, retry: Boolean = false, signIn: Boolean = false) {
        stateBox.visibility = View.VISIBLE
        stateText.text = words
        stateText.setTextColor(if (error) MirzaTokens.Accent.error else MirzaTokens.textSecondary)
        stateProgress.visibility = if (progress) View.VISIBLE else View.GONE
        stateMain.visibility = View.GONE
        stateSecond.visibility = View.GONE
        stateAction.visibility = if (retry || signIn) View.VISIBLE else View.GONE
        stateAction.text = if (signIn) tr("ورود", "Sign in") else tr("دوباره", "Try again")
        stateAction.setOnClickListener {
            if (signIn) host?.api()?.let { SignIn.start(this, it) { SignIn.signedInTasks(this); if (!isDestroyed) load() } } else info?.let { loadText(it) }
        }
    }

    // ---------------------------------------------------------------- the text

    private fun showMarkdown(view: TextView, markdown: String) {
        LibraryHost.get()?.showMarkdown(view, markdown) ?: run { view.text = markdown }
    }

    private fun drawText(text: SourceText, file: FileInfo) {
        // A document (no times, no voices) is one Markdown page; only speech is shown sentence by sentence.
        if (!text.timed && text.speakers.isEmpty()) {
            val page = text("", MirzaTokens.Type.body1).apply {
                setTextIsSelectable(true)
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            showMarkdown(page, TextLogic.markdown(text.segments))
            body.addView(page, LinearLayout.LayoutParams(MATCH, WRAP))
            updatePlayer()
            return
        }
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
            // Bold, headings and checklists put in by hand read as they do in the editor.
            if (MARKS.containsMatchIn(seg.text)) showMarkdown(sentence, seg.text)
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
            // Only the text's own tab follows the sound; the row's place counts from the top of what scrolls.
            if (selectedTab != 0) return
            val top = body.top + row.top - dp(40)
            if (body.top + row.top < scroll.scrollY || body.top + row.bottom > scroll.scrollY + scroll.height * 3 / 4) scroll.smoothScrollTo(0, top.coerceAtLeast(0))
        }
    }

    // ---------------------------------------------------------------- the player

    private var keptMs = 0
    private var stopped = false

    private fun preparePlayer(file: FileInfo) {
        val uri = file.audio ?: return
        playerBox.visibility = View.VISIBLE
        if (player != null || stopped) return
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
            mp.setDataSource(this, uri)
            mp.setOnPreparedListener { prepared = true; if (keptMs in 1 until mp.duration) mp.seekTo(keptMs); keptMs = 0; updatePlayer(); playStartAt() }
            mp.setOnCompletionListener { setPlayIcon(false); updatePlayer() }
            mp.setOnErrorListener { _, _, _ -> prepared = false; playerBox.visibility = View.GONE; true }
            mp.prepareAsync()
        }.onFailure { playerBox.visibility = View.GONE }
    }

    /** Opened from a citation: once, play from the cited moment. */
    private fun playStartAt() {
        val at = startAtMs ?: return
        val mp = player ?: return
        startAtMs = null
        mp.seekTo(at.toInt())
        if (!mp.isPlaying) togglePlay() else updatePlayer()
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

    /** Before there is a text, «اشتراک» hands over the original file: it is ready from the start. */
    private fun offeredOriginal(): Boolean {
        val k = key ?: return false
        if (!shown?.plain.isNullOrBlank() || info?.original == null) return false
        host?.showOriginal(this, k) ?: return false
        return true
    }

    /** «ویرایش»: the text or, on its tab, the summary. A text only in the account becomes a file of this phone first. */
    private fun edit() {
        val file = info ?: return
        val summary = selectedTab == 1
        Monitoring.event("library_edit", mapOf("tab" to if (summary) "summary" else "text", "download" to (!summary && file.canDownload)))
        if (summary || !file.canDownload) { host?.editText(this, file.key, summary); return }
        MirzaDialog.show(this, tr("متن روی گوشی ذخیره شود؟", "Save the text on the phone?"),
            tr("ویرایش روی نسخه‌ی گوشی انجام می‌شود. صدا یا عکس اصلی در حساب می‌ماند.", "The copy on the phone is what you edit. The original audio or picture stays in your account."), listOf(
                DialogButton(tr("لغو", "Cancel")),
                DialogButton(tr("ذخیره و ویرایش", "Save and edit"), DialogButton.Style.PRIMARY) { download(edit = true) },
            ))
    }

    /** «کپی همه»: the whole of what the open tab shows (the text, or the summary on its tab). A part: hold a word. */
    private fun copy() {
        val summary = info?.summary?.takeIf { selectedTab == 1 && it.isNotBlank() }
        val text = summary ?: plainOrTell() ?: return
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(info?.title ?: tr("متن", "Text"), text))
        Monitoring.event("library_copy_all", mapOf("tab" to if (summary != null) "summary" else "text", "chars" to text.length))
        Snack.show(this, if (summary != null) tr("همه‌ی خلاصه کپی شد", "The whole summary was copied") else tr("همه‌ی متن کپی شد", "The whole text was copied"))
    }

    /** «اشتراک»: what the open tab shows (the text, or the summary on its tab), in the form the user picks: text, PDF, picture… */
    private fun share() {
        val summary = info?.summary?.takeIf { selectedTab == 1 && it.isNotBlank() }
        if (summary == null && offeredOriginal()) return
        val text = summary ?: plainOrTell() ?: return
        Monitoring.event("library_export", mapOf("tab" to if (summary != null) "summary" else "text"))
        val k = key ?: return
        host?.export(this, k, info?.title.orEmpty(), text)
    }

    private fun menu() {
        val file = info ?: return
        val items = ArrayList<SheetItem>()
        if (selectedTab == 2 && askPanel?.hasMessages == true) items += SheetItem(Icon.REFRESH, tr("گفت‌وگوی تازه", "New conversation"), tr("پرسش‌های قبلی این پرونده پاک می‌شود", "This file's earlier questions are cleared")) { askPanel?.clear() }
        if (file.changeable) outputsRow?.let { row -> items += SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) { row.rename() } }
        if (file.changeable) items += SheetItem(Icon.MOVE, tr("انتقال به کتابخانه‌ی دیگر", "Move to another library")) { askMove() }
        file.toolLabel?.let { label -> items += SheetItem(Icon.WAVE, label) { openTool() } }
        if (file.canDownload) items += SheetItem(Icon.DOWNLOAD, tr("دانلود روی گوشی", "Download to phone"), tr("فقط متن و عنوان؛ صدا یا عکس اصلی در حساب می‌ماند", "Only the text and the title; the original audio or picture stays in your account")) { download() }
        items += outputsRow?.menuItems(gone = { if (!isDestroyed) finish() }).orEmpty()
        if (file.canRemove) items += SheetItem(Icon.TRASH, tr("برداشتن از کتابخانه", "Remove from library"), tr("فایل و متن پاک نمی‌شود", "No file or text is deleted"), danger = true) { confirmRemove() }
        MirzaSheet.show(this, file.title, items)
    }

    /**
     * «دانلود روی گوشی»: the text and the title become a file of this phone. The page then opens again on that file
     * (its key changed). A second tap while one runs does nothing; a failed one changes nothing and can be tried again.
     */
    private fun download(edit: Boolean = false) {
        val file = info ?: return
        val h = host ?: return
        if (downloading) return
        downloading = true
        state(tr("در حال دانلود متن روی گوشی…", "Downloading the text to the phone…"), progress = true)
        io.execute {
            val result = runCatching { h.download(file.key) }.getOrDefault(DownloadResult.Failed)
            Monitoring.event("remote_download", mapOf("from" to "page", "result" to result::class.java.simpleName, "trace_id" to trace))
            main.post {
                if (isDestroyed) return@post
                downloading = false
                if (result is DownloadResult.Done) {
                    val saved = tr("روی گوشی ذخیره شد: متن و عنوان. صدا یا عکس اصلی در حساب می‌ماند.", "Saved on the phone: the text and the title. The original audio or picture stays in your account.")
                    val copy = if (result.fromCopy) " " + tr("حساب در دسترس نبود؛ آخرین متنی که روی گوشی بود ذخیره شد.", "Your account couldn't be reached; the text last read on this phone was saved.") else ""
                    startActivity(intent(this, result.key).putExtra(EXTRA_NOTICE, saved + copy).putExtra(EXTRA_EDIT, edit))
                    finish()
                    overridePendingTransition(0, 0)
                    return@post
                }
                // The page as it was (the text read from the account, or why there is none), then why it did not work.
                load()
                Snack.show(this, when (result) {
                    DownloadResult.NoText -> tr("متن این پرونده هنوز آماده نیست؛ چیزی برای دانلود نیست.", "This file's text is not ready yet; there is nothing to download.")
                    DownloadResult.SignedOut -> tr("برای دانلود وارد حساب شوید.", "Sign in to download.")
                    DownloadResult.Failed -> tr("روی گوشی ذخیره نشد؛ دوباره بزنید.", "It could not be saved on the phone; tap again.")
                    else -> tr("دانلود نشد؛ اتصال را بررسی کنید و دوباره بزنید.", "Not downloaded; check the connection and tap again.")
                }, long = true)
            }
        }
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
                } + SheetItem(Icon.PLUS, tr("کتابخانه‌ی تازه…", "New library…")) { askNewLibrary(file) }
                MirzaSheet.show(this, tr("انتقال «${file.title}» به", "Move “${file.title}” to"), items)
            }
        }
    }

    private fun askNewLibrary(file: FileInfo) {
        MirzaDialog.askText(this, tr("کتابخانه‌ی تازه", "New library"), "", tr("ساخت و انتقال", "Create and move")) { name ->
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
        private const val EXTRA_START_MS = "start_ms"
        private const val EXTRA_ASK = "open_ask"
        /** A line to say once when the page opens (the download that led here). */
        private const val EXTRA_NOTICE = "notice"
        /** Open the editor of the text at once (it was downloaded for that). */
        private const val EXTRA_EDIT = "open_edit"
        private val MARKS = Regex("""\*\*|^#{1,6} |^[-*] """)
        private const val POLL_MS = 6000L
        private const val MAX_POLLS = 20

        /** The page of file [key]; [startMs]: play from that moment (a citation); [ask]: open on «پرسش». */
        fun intent(context: Context, key: String, startMs: Long? = null, ask: Boolean = false): Intent =
            Intent(context, LibraryFileActivity::class.java).putExtra(EXTRA_KEY, key).putExtra(EXTRA_ASK, ask).apply {
                startMs?.let { putExtra(EXTRA_START_MS, it) }
            }
    }
}

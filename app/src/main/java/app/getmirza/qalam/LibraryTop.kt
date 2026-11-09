package app.getmirza.qalam

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * What sits above the library list on the first page (owner, 9 Nov: the library is the first page, there is no
 * separate Home). From the top, each only while it has something to say:
 * 1. a short bar for the recording in progress (back to it, or end it);
 * 2. the update: offer, a progress bar while it downloads, «نصب» when it is ready, «دوباره» when it failed;
 * 3. one line about the library and the account (what is only on the phone, what is waiting);
 * 4. one setup row for the bubble and the keyboard, until done or closed (also in «تنظیمات»).
 * The credit chip (or «ورود») is the page header's end; [creditHost] is handed to the header.
 *
 * It only draws. The Activity hands it the state with the show… functions and decides what a tap does.
 */
class LibraryTop(
    private val context: Context,
    private val actions: Actions,
) {
    interface Actions {
        fun openRecording()
        fun stopRecording()
        fun signIn()
        fun openKeyboardPage()
        fun closeSetupCard()
        fun update()
        /** «نصب» once the download is ready. */
        fun installUpdate()
        /** «لغو» while the update downloads. */
        fun cancelUpdate()
    }

    /** The header's end: the credit when signed in, a sign-in link otherwise. */
    val creditHost = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    private val recordingBar: LinearLayout
    private val recordingTitle: TextView
    private val recordingClock: TextView

    private val updateCard: LinearLayout
    private val updateLine: TextView
    private val updateBar = android.widget.ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; styleMirza(); visibility = View.GONE }
    private lateinit var updateButton: TextView
    private lateinit var updateCancel: TextView
    private var updateOffer: UpdateCheck.Offer? = null
    private var updateState = UpdateDownloads.State()

    private val summaryLine: TextView
    private val setupBar: LinearLayout
    private val setupText: TextView

    /** The stack of bars; the library page puts it under its title. */
    val view: LinearLayout

    init {
        // 1. Recording in progress: one row.
        recordingTitle = context.text("", MirzaTokens.Type.subtitle2, MirzaTokens.Accent.error).singleLine()
        recordingClock = context.text("", MirzaTokens.Type.subtitle2).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        recordingBar = context.card(padV = 8) {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            contentDescription = tr("برگشت به ضبط", "Back to the recording")
            setOnClickListener { actions.openRecording() }
            addView(View(context).apply { background = UiStyle.oval(MirzaTokens.record) }, LinearLayout.LayoutParams(context.dp(8), context.dp(8)).apply { marginEnd = context.dp(8) })
            addView(recordingTitle, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(recordingClock, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8); marginEnd = context.dp(8) })
            addView(context.primaryButton(tr("پایان", "Stop"), Icon.STOP) { actions.stopRecording() }.apply {
                background = UiStyle.filledBg(context, MirzaTokens.record, MirzaTokens.error.dark)
                setTextColor(MirzaTokens.white)
                startIcon(Icon.STOP, MirzaTokens.white)
                minHeight = context.dp(36)
            }, LinearLayout.LayoutParams(WRAP, WRAP))
            visibility = View.GONE
        }

        // 2. A newer version (only while there is one).
        updateLine = context.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
        updateCard = context.card(padV = 12) {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(IconView(context, Icon.CLOUD_DOWNLOAD, MirzaTokens.Accent.info), LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(8) })
                addView(context.text(tr("نسخهٔ تازهٔ میرزا آماده است", "A new version of Mirza is ready"), MirzaTokens.Type.subtitle2), LinearLayout.LayoutParams(0, WRAP, 1f))
            })
            addView(updateLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
            addView(updateBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
            updateButton = context.primaryButton(tr("به‌روزرسانی", "Update"), Icon.DOWNLOAD) { if (updateState.phase == UpdateDownloads.Phase.READY) actions.installUpdate() else actions.update() }
            addView(updateButton, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
            updateCancel = context.textButton(tr("لغو دریافت", "Cancel download")) { actions.cancelUpdate() }.apply { visibility = View.GONE }
            addView(updateCancel, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(4) })
            visibility = View.GONE
        }

        // 3. One line about the library and the account.
        summaryLine = context.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).singleLine().apply { visibility = View.GONE }

        // 4. Setup: one row.
        setupText = context.text("", MirzaTokens.Type.body2).singleLine()
        setupBar = context.card(padV = 4) {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(48)
            isClickable = true
            background = DashedCard(context)
            elevation = 0f
            setOnClickListener { actions.openKeyboardPage() }
            addView(setupText, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(context.iconButton(Icon.CLOSE, tr("بستن", "Close"), MirzaTokens.textSecondary) { actions.closeSetupCard() })
            visibility = View.GONE
        }

        view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(recordingBar)
            addView(updateCard)
            addView(summaryLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(8) })
            addView(setupBar)
        }
    }

    // ---- What the Activity hands in --------------------------------------------------------------

    /** The recording in progress (or none). */
    fun showRecorder(state: RecorderHub.State) {
        val active = state.phase != RecorderHub.Phase.IDLE
        recordingBar.visibility = if (active) View.VISIBLE else View.GONE
        if (!active) return
        val paused = state.phase == RecorderHub.Phase.PAUSED
        val kind = if (state.online) tr("صدای ویدیو", "Video audio") else tr("جلسهٔ حضوری", "In-person meeting")
        recordingTitle.text = (if (paused) tr("مکث · ", "Paused · ") else tr("در حال ضبط · ", "Recording · ")) + kind
        recordingTitle.setTextColor(if (paused) MirzaTokens.Accent.warning else MirzaTokens.Accent.error)
        recordingClock.text = Dates.clock(state.elapsedMs)
    }

    /** The one line about the library and the account (or none). */
    fun showSummary(line: String?) {
        summaryLine.text = line.orEmpty()
        summaryLine.visibility = if (line == null) View.GONE else View.VISIBLE
    }

    /** The header's other side: the credit when signed in, a sign-in link otherwise. */
    fun showAccount(signedIn: Boolean, credit: String?) {
        creditHost.removeAllViews()
        if (signedIn) {
            if (credit != null) creditHost.addView(context.chip(credit, Tone.MUTED).apply { startIcon(Icon.CREDIT, MirzaTokens.textSecondary, 14) })
        } else {
            creditHost.addView(context.textButton(tr("ورود", "Sign in")) { actions.signIn() })
        }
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
            tr(" · بی‌آنکه چیزی از فایل‌هایتان پاک شود.", " · none of your files are removed.")
    }

    /** The setup row: hidden once closed or once both are on; it names what is still off. */
    fun showSetup(closed: Boolean, bubbleOn: Boolean, keyboardOn: Boolean) {
        setupBar.visibility = if (closed || (bubbleOn && keyboardOn)) View.GONE else View.VISIBLE
        setupText.text = when {
            !bubbleOn -> tr("حباب دیکته را روشن کنید؛ روی هر برنامه حرف بزنید", "Turn on the dictation bubble; speak over any app")
            else -> tr("کیبرد میرزا را روشن کنید (اختیاری)", "Turn on the Mirza keyboard (optional)")
        }
    }
}

/** The setup row's dashed outline (it is a suggestion, not content). */
private class DashedCard(private val context: Context) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = context.dp(1).toFloat()
        color = MirzaTokens.buttonOutlined
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(context.dp(6).toFloat(), context.dp(4).toFloat()), 0f)
    }
    private val rect = android.graphics.RectF()

    override fun draw(c: android.graphics.Canvas) {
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

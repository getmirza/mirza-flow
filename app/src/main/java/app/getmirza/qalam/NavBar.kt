package app.getmirza.qalam

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * The app's pages. The menu (owner, 9 Nov) shows FILES as «کتابخانه» (the first page; there is no Home any more),
 * «اسکن» and «بپرس» (not pages: the scanner, and the chat with the library, built in stage C), the record button in the exact middle,
 * and ACCOUNT as «تنظیمات». KEYBOARD is no longer in the menu: it opens from «تنظیمات», and the
 * menu then marks «تنظیمات». [screen] stays as before, so the usage numbers continue.
 */
enum class Page(private val fa: String, private val en: String, val icon: Icon, val screen: String) {
    FILES("کتابخانه", "Library", Icon.FILES, "files"),
    KEYBOARD("کیبرد و حباب", "Keyboard & bubble", Icon.KEYBOARD, "keyboard"),
    ACCOUNT("تنظیمات", "Settings", Icon.SETTINGS, "account");

    /** The name in the app's language. */
    val label: String get() = tr(fa, en)
}

/** The page whose menu item is marked while [page] shows (a page opened from another marks that one). */
fun menuPageOf(page: Page) = if (page == Page.KEYBOARD) Page.ACCOUNT else page

/** What the record button shows, from the recorder's state. Pure, so it is unit-tested. */
enum class RecordButtonLook(private val fa: String, private val en: String) {
    READY("ضبط", "Record"),
    RECORDING("در حال ضبط", "Recording"),
    PAUSED("مکث", "Paused");

    val label: String get() = tr(fa, en)

    companion object {
        fun of(phase: RecorderHub.Phase) = when (phase) {
            RecorderHub.Phase.IDLE -> READY
            RecorderHub.Phase.RECORDING -> RECORDING
            RecorderHub.Phase.PAUSED -> PAUSED
        }
    }
}

/**
 * The bottom menu: کتابخانه، اسکن، ● ضبط، بپرس، تنظیمات (right to left; the button is in the exact middle). «اسکن» opens the scanner
 * straight away, like a camera; the others are pages.
 *
 * The middle is not a page but the record button: a red circle that rises above the menu. A tap starts a
 * recording; holding it asks what to record. While a recording runs, the same button turns into a red ring
 * with the timer inside and its label says "در حال ضبط", so every page shows that a recording is going on;
 * then a tap goes back to the recording. The button never ends a recording.
 */
class NavBar(
    context: Context,
    private val onPage: (Page) -> Unit,
    private val onRecordTap: () -> Unit,
    private val onRecordHold: () -> Unit,
    private val onScan: () -> Unit,
    private val onAsk: () -> Unit,
) : FrameLayout(context) {
    private val items = HashMap<Page, Pair<IconView, TextView>>()
    private val recordButton = RecordButton(context)
    private val recordLabel = context.text("", MirzaTokens.Type.navLabel, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }

    init {
        layoutDirection = appLayoutDirection
        clipChildren = false
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(MirzaTokens.paper)
            elevation = context.dp(8).toFloat()
        }
        bar.addView(item(Page.FILES), slot())
        bar.addView(button(tr("اسکن", "Scan"), Icon.SCAN, tr("اسکن سند با دوربین", "Scan a document with the camera")) { onScan() }, slot())
        bar.addView(FrameLayout(context).apply {
            addView(recordLabel, LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { bottomMargin = context.dp(8) })
        }, slot())
        bar.addView(button(tr("بپرس", "Ask"), Icon.CHAT, tr("چت با کتابخانه (به‌زودی)", "Chat with the library (soon)")) { onAsk() }, slot())
        bar.addView(item(Page.ACCOUNT), slot())
        addView(bar, LayoutParams(MATCH, context.dp(MirzaTokens.Size.NAV_BAR), Gravity.BOTTOM))
        // A thin line on top of the bar, like the design.
        addView(View(context).apply { setBackgroundColor(MirzaTokens.divider); elevation = context.dp(8).toFloat() },
            LayoutParams(MATCH, context.dp(1), Gravity.BOTTOM).apply { bottomMargin = context.dp(MirzaTokens.Size.NAV_BAR) })

        recordButton.elevation = context.dp(9).toFloat()
        recordButton.setOnClickListener { onRecordTap() }
        recordButton.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onRecordHold()
            true
        }
        addView(recordButton, LayoutParams(context.dp(RecordButton.SIZE_DP), context.dp(RecordButton.SIZE_DP), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        showRecorder(RecorderHub.State())
    }

    /** Total height: the bar plus the part of the button's box above it. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = context.dp(MirzaTokens.Size.NAV_BAR + RecordButton.SIZE_DP / 2)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    fun select(page: Page) {
        val marked = menuPageOf(page)
        for ((p, views) in items) {
            val on = p == marked
            val color = if (on) MirzaTokens.Accent.primary else MirzaTokens.textSecondary
            views.first.set(p.icon, color)
            views.second.setTextColor(color)
            views.second.typeface = UiStyle.typeface(if (on) 600 else 500)
        }
    }

    /** Called on every change of the recorder (throttled by the Activity). */
    fun showRecorder(state: RecorderHub.State) {
        val look = RecordButtonLook.of(state.phase)
        recordButton.show(look, state.elapsedMs)
        recordLabel.text = look.label
        recordLabel.setTextColor(
            when (look) {
                RecordButtonLook.READY -> MirzaTokens.textSecondary
                RecordButtonLook.RECORDING -> MirzaTokens.Accent.error
                RecordButtonLook.PAUSED -> MirzaTokens.Accent.warning
            },
        )
        recordButton.contentDescription = if (look == RecordButtonLook.READY) tr("شروع ضبط؛ نگه دارید تا نوع ضبط را انتخاب کنید", "Start recording; hold to choose what to record") else tr("برگشت به ضبط", "Back to the recording")
    }

    private fun item(page: Page): View {
        val iconView = IconView(context, page.icon, MirzaTokens.textSecondary).apply { isClickable = false }
        val label = context.text(page.label, MirzaTokens.Type.navLabel, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }
        items[page] = iconView to label
        return button(iconView, label, page.label) { onPage(page) }
    }

    /** «اسکن»: not a page, so it is never marked. */
    private fun button(name: String, icon: Icon, description: String, onTap: () -> Unit): View =
        button(
            IconView(context, icon, MirzaTokens.textSecondary).apply { isClickable = false },
            context.text(name, MirzaTokens.Type.navLabel, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
            description, onTap,
        )

    /** One place in the menu: an icon over its name. */
    private fun button(iconView: IconView, label: TextView, description: String, onTap: () -> Unit): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            background = pressable(context)
            contentDescription = description
            setOnClickListener { onTap() }
            addView(iconView, LinearLayout.LayoutParams(context.dp(MirzaTokens.Size.NAV_ICON), context.dp(MirzaTokens.Size.NAV_ICON)))
            addView(label, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = context.dp(2) })
        }

    private fun slot() = LinearLayout.LayoutParams(0, MATCH, 1f)
}

/**
 * The round record button. Ready: a red circle with a white microphone. Recording: a paper circle with a red
 * ring, a soft red halo that breathes, and the timer in red. Paused: the same without the halo, in amber.
 * The box is larger than the circle so the halo has room; the circle's centre is the menu's top line.
 */
class RecordButton(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mic = context.getDrawable(R.drawable.sol_mic)!!.mutate()
    private var look = RecordButtonLook.READY
    private var clock = ""
    private var halo = 0f
    private val breathing = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1200
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { halo = it.animatedValue as Float; invalidate() }
    }

    init {
        isClickable = true
        isFocusable = true
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    fun show(look: RecordButtonLook, elapsedMs: Long) {
        val text = if (look == RecordButtonLook.READY) "" else Dates.clock(elapsedMs)
        if (look == this.look && text == clock) return
        this.look = look
        clock = text
        if (look == RecordButtonLook.RECORDING) { if (!breathing.isStarted) breathing.start() } else { breathing.cancel(); halo = 0f }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        breathing.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = context.dp(MirzaTokens.Size.RECORD_BUTTON / 2).toFloat()
        val border = context.dp(4).toFloat()
        val red = MirzaTokens.record
        val accent = if (look == RecordButtonLook.PAUSED) MirzaTokens.warning.main else red

        if (look == RecordButtonLook.RECORDING) {
            paint.style = Paint.Style.FILL
            paint.color = MirzaTokens.alpha(red, 0.12f + 0.10f * halo)
            c.drawCircle(cx, cy, r + border + context.dp(6) * halo, paint)
        }
        // The ring in the page's background colour that separates the button from the menu line.
        paint.style = Paint.Style.FILL
        paint.color = MirzaTokens.background
        c.drawCircle(cx, cy, r + border, paint)

        if (look == RecordButtonLook.READY) {
            paint.color = red
            c.drawCircle(cx, cy, r, paint)
            val s = context.dp(26)
            mic.setBounds((cx - s / 2).toInt(), (cy - s / 2).toInt(), (cx + s / 2).toInt(), (cy + s / 2).toInt())
            mic.setTint(MirzaTokens.white)
            mic.draw(c)
            return
        }
        paint.color = MirzaTokens.paper
        c.drawCircle(cx, cy, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = border
        paint.color = accent
        c.drawCircle(cx, cy, r - border / 2, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = UiStyle.typeface(600)
        paint.textSize = context.resources.displayMetrics.scaledDensity * (if (clock.length > 5) 10f else 12f)
        c.drawText(clock, cx, cy - (paint.descent() + paint.ascent()) / 2, paint)
    }

    companion object {
        /** The box: the 56 dp circle, its 4 dp ring and room for the halo. */
        const val SIZE_DP = 80
    }
}

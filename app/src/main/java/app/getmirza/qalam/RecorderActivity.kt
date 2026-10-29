package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.getmirza.qalam.UiStyle.applyType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The voice recorder: record into a visible folder, play, rename, move, share, delete. The recording
 * itself lives in [RecorderService], so closing this screen never stops it. Text extraction is a
 * further action on a recording, not the point of the screen.
 */
class RecorderActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var library: RecordingLibrary

    private lateinit var timer: TextView
    private lateinit var status: TextView
    private lateinit var wave: WaveView
    private lateinit var recordButton: Button
    private lateinit var stopButton: Button
    private lateinit var listHost: LinearLayout

    private var items: List<LibraryItem> = emptyList()
    /** Keyed by id and size, so an edited recording is measured again. */
    private val durations = ConcurrentHashMap<String, Long>()
    private fun LibraryItem.durationKey() = "$id:$sizeBytes"
    private var lastPhase = RecorderHub.Phase.IDLE

    private val listener: (RecorderHub.State) -> Unit = { s -> main.post { render(s) } }
    private val texts by lazy { LibraryTranscriber.get(this) }
    private val textListener: () -> Unit = { main.post { renderList() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        library = RecordingLibrary(this)
        io.execute { runCatching { RecordingEditor(this, library).recover() } }
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
        RecorderHub.addListener(listener)
        texts.addListener(textListener)
        io.execute { runCatching { texts.resumePending() } }
        render(RecorderHub.state)
        refreshList()
    }

    override fun onResume() {
        super.onResume()
        render(RecorderHub.state)
        refreshList()
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onDestroy() {
        RecorderHub.removeListener(listener)
        texts.removeListener(textListener)
        io.shutdown()
        super.onDestroy()
    }

    // ---- UI -------------------------------------------------------------------------------

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        col.addView(label("ضبط‌کننده", MirzaTokens.Type.h4, TEXT))
        col.addView(label("ضبط مستقیم در پوشهٔ «${RecordingLibrary.APP_FOLDER}»؛ فایل‌ها را در برنامهٔ Files هم می‌بینید.", MirzaTokens.Type.body2, MUTED).apply {
            setPadding(0, dp(4), 0, 0)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        timer = TextView(this).apply {
            textSize = 44f
            typeface = Typeface.MONOSPACE
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            text = formatClock(0)
        }
        card.addView(timer, LinearLayout.LayoutParams(MATCH, WRAP))
        status = label("آمادهٔ ضبط", MirzaTokens.Type.body2, MUTED).apply { gravity = Gravity.CENTER }
        card.addView(status, LinearLayout.LayoutParams(MATCH, WRAP))
        wave = WaveView(this, MirzaTokens.primary.light)
        card.addView(wave, LinearLayout.LayoutParams(MATCH, dp(56)).apply { setMargins(0, dp(8), 0, dp(12)) })
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recordButton = filled("🎙️ شروع ضبط") { onRecordTapped() }
        stopButton = outlined("■ پایان و ذخیره") { RecorderService.stop(this) }
        controls.addView(recordButton, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        controls.addView(stopButton, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        card.addView(controls)
        col.addView(card, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(16), 0, 0) })

        col.addView(label("ضبط‌های من", MirzaTokens.Type.h6, TEXT).apply { setPadding(0, dp(24), 0, dp(4)) })
        listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listHost)
        return ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            clipToPadding = false
            // Edge-to-edge on Android 15+: keep the title clear of the status bar and the list clear of the gesture bar.
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int
                val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    top = bars.top; bottom = bars.bottom
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
                }
                v.setPadding(0, top, 0, bottom)
                insets
            }
            addView(col)
        }
    }

    private fun render(s: RecorderHub.State) {
        val recording = s.phase == RecorderHub.Phase.RECORDING
        val paused = s.phase == RecorderHub.Phase.PAUSED
        timer.text = formatClock(s.elapsedMs)
        if (recording) wave.push(s.level) else if (!paused) wave.clear()
        recordButton.text = when {
            recording -> "⏸ مکث"
            paused -> "▶ ادامه"
            else -> "🎙️ شروع ضبط"
        }
        stopButton.visibility = if (s.phase == RecorderHub.Phase.IDLE) View.GONE else View.VISIBLE
        status.text = s.notice ?: when {
            recording -> if (s.edit != null) "در حال ضبط برای افزودن به ضبط قبلی…" else "در حال ضبط… (با بستن صفحه ضبط قطع نمی‌شود)"
            paused -> "مکث؛ «ادامه» همان فایل را ادامه می‌دهد"
            s.lastSaved != null -> "ذخیره شد: ${isolateDigits(s.lastSaved.name.removeSuffix(".ogg"))}"
            else -> "آمادهٔ ضبط"
        }
        if (lastPhase != RecorderHub.Phase.IDLE && s.phase == RecorderHub.Phase.IDLE) refreshList()
        lastPhase = s.phase
    }

    private fun onRecordTapped() {
        when (RecorderHub.state.phase) {
            RecorderHub.Phase.RECORDING -> RecorderService.pause(this)
            RecorderHub.Phase.PAUSED -> RecorderService.resume(this)
            RecorderHub.Phase.IDLE -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                    return
                }
                RecorderService.start(this)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) onRecordTapped()
        else toast("برای ضبط، دسترسی به میکروفون لازم است")
    }

    // ---- List -----------------------------------------------------------------------------

    private fun refreshList() {
        io.execute {
            val found = runCatching { library.list() }.getOrDefault(emptyList())
            found.forEach { if (!durations.containsKey(it.durationKey())) durations[it.durationKey()] = library.durationMs(it) }
            main.post { items = found; renderList() }
        }
    }

    private fun renderList() {
        listHost.removeAllViews()
        if (items.isEmpty()) {
            listHost.addView(label("هنوز ضبطی ندارید.", MirzaTokens.Type.body2, MUTED).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        items.forEach { listHost.addView(row(it)) }
    }

    /** One line per recording; opening it shows the review screen (timeline, marks, text, share, rename, delete). */
    private fun row(item: LibraryItem): View {
        val active = RecorderHub.state.item?.id == item.id && RecorderHub.state.phase != RecorderHub.Phase.IDLE
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val name = isolateDigits(item.name.removeSuffix(".ogg"))
        card.addView(label(name, MirzaTokens.Type.subtitle2, TEXT))
        val dur = durations[item.durationKey()]?.takeIf { it > 0 }?.let { formatClock(it) + " · " }.orEmpty()
        val where = item.folder.trimEnd('/').substringAfterLast('/') // the folder's own name reads cleanly in RTL
        card.addView(label(if (active) "در حال ضبط…" else "$dur${formatFileSize(item.sizeBytes)} · $where", MirzaTokens.Type.caption, MUTED))
        val job = if (active) TextJob() else texts.job(item)
        val busy = texts.isRunning(item)
        val textStatus = when {
            job.done -> "📄 متن آماده است"
            busy -> "در حال گرفتن متن…"
            job.error != null -> job.error
            else -> null
        }
        if (textStatus != null) card.addView(label(textStatus, MirzaTokens.Type.caption, if (job.error != null && !busy) MirzaTokens.error.main else MUTED))
        if (!active) {
            card.isClickable = true
            card.setOnClickListener {
                startActivity(Intent(this, RecordingReviewActivity::class.java).putExtra(RecordingReviewActivity.EXTRA_ID, item.id))
            }
        }
        return card.apply { layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(8), 0, 0) } }
    }

    // ---- Small helpers --------------------------------------------------------------------

    private fun label(text: String, style: MirzaTokens.TextStyle, color: Int) = TextView(this).apply {
        this.text = text
        applyType(style)
        setTextColor(color)
    }

    private fun filled(text: String, onClick: () -> Unit) = button(text, onClick).apply {
        setTextColor(Color.WHITE)
        background = UiStyle.filledBg(this@RecorderActivity)
    }

    private fun outlined(text: String, onClick: () -> Unit) = button(text, onClick).apply {
        setTextColor(TEXT)
        background = UiStyle.outlinedBg(this@RecorderActivity)
    }


    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        applyType(MirzaTokens.Type.button)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }


    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_MIC = 11
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val BG = MirzaTokens.background
        private val CARD = MirzaTokens.paper
        private val TEXT = MirzaTokens.textPrimary
        private val MUTED = MirzaTokens.textSecondary

        private val LRI = String(Character.toChars(0x2066)) // left-to-right isolate
        private val PDI = String(Character.toChars(0x2069)) // pop directional isolate

        /** Keeps runs of digits, dots and dashes (dates, times, "(1)") in reading order inside Persian text. */
        fun isolateDigits(text: String): String =
            Regex("[0-9][0-9 .:()\\-]*[0-9)]|[0-9]").replace(text) { LRI + it.value + PDI }

        fun formatClock(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}

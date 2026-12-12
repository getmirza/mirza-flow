package app.getmirza.qalam

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType
import java.io.File
import java.util.concurrent.Executors

/** «گوشه‌ها» (design screen ت): drag the page's corners on one photo. Opened from [ScanEditActivity]. */
class ScanCornersActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var session: ScanSession
    private lateinit var pageName: String
    private lateinit var editor: CornerEditorView
    private var page: ScanPage? = null
    private var shown: ScanPhotos.Upright? = null
    private var toSmall = 1f // full photo pixels -> the shown copy's pixels
    /** «صاف‌کردن خودکار خمیدگی» for this page; the model does it, so a bend set by hand switches it off. */
    private var autoBend = true
    private lateinit var bendRow: LinearLayout
    private val modelChanged: () -> Unit = { if (!isDestroyed) drawBendRow() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = CAMERA_BLACK
        window.navigationBarColor = CAMERA_BLACK
        Appearance.styleBars(window, dark = true)
        session = ScanSession.at(File(intent.getStringExtra(EXTRA_DIR) ?: return finish()))
        pageName = intent.getStringExtra(EXTRA_PAGE) ?: return finish()
        setContentView(buildUi())
        Monitoring.screen("scan_corners")
        UvDocModel.listen(modelChanged)
        io.execute {
            val p = session.pages().firstOrNull { it.name == pageName } ?: return@execute runOnUiThread { finish() }
            val upright = ScanPhotos.loadUpright(p.photo, SHOW_SIDE) ?: return@execute runOnUiThread { finish() }
            toSmall = upright.bitmap.width.toFloat() / upright.fullWidth
            val start = (p.corners ?: wholePhoto(upright.fullWidth, upright.fullHeight)).map { PagePoint(it.x * toSmall, it.y * toSmall) }
            runOnUiThread {
                page = p
                shown = upright
                autoBend = p.unwarp && p.bend.isFlat
                drawBendRow()
                editor.show(upright.bitmap, start, p.bend.scaled(toSmall))
            }
        }
    }

    override fun onDestroy() {
        UvDocModel.unlisten(modelChanged)
        io.shutdown()
        super.onDestroy()
    }

    /** «خودکار»: back to what the finder found (or the whole photo when it found nothing). */
    private fun reset() {
        val p = page ?: return
        val shown = this.shown ?: return
        val auto = p.autoCorners ?: wholePhoto(shown.fullWidth, shown.fullHeight)
        editor.show(shown.bitmap, auto.map { PagePoint(it.x * toSmall, it.y * toSmall) })
    }

    private fun done() {
        if (page == null) return finish()
        val full = editor.corners().map { PagePoint(it.x / toSmall, it.y / toSmall) }
        val ordered = PageCorners.order(full)
        val bend = if (ordered == full) editor.bend().scaled(1 / toSmall) else PageCorners.Bend.NONE
        runCatching {
            session.setCorners(pageName, ordered, bend)
            session.setUnwarp(pageName, autoBend)
        }.onFailure {
            AppLog.e("scan", "corners not saved", it)
            return Snack.show(this, tr("ذخیره نشد؛ دوباره بزنید.", "Not saved; tap again."))
        }
        Monitoring.event("scan_corners_moved", mapOf("bent" to !editor.bend().isFlat, "auto_bend" to autoBend))
        setResult(RESULT_OK)
        finish()
    }

    private fun setAutoBend(on: Boolean) {
        autoBend = on
        // Switched on: the edges go straight again, the model sees the bend itself.
        val shown = this.shown
        if (on && shown != null && !editor.bend().isFlat) editor.show(shown.bitmap, editor.corners())
        drawBendRow()
    }

    /** On Wi-Fi the model comes at once; on mobile data only after a yes. */
    private fun downloadModel() {
        val metered = getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered == true
        if (!metered) return UvDocModel.download(this)
        val size = Dates.persianDigits(tr("${UvDocModel.megabytes} مگابایت", "${UvDocModel.megabytes} MB"))
        MirzaDialog.show(this, tr("با اینترنت همراه دانلود شود؟", "Download on mobile data?"),
            tr("وای‌فای وصل نیست؛ $size از اینترنت همراه شما مصرف می‌شود.", "Wi-Fi is not connected; this uses $size of your mobile data."), listOf(
                DialogButton(tr("دانلود", "Download"), DialogButton.Style.PRIMARY) { UvDocModel.download(this) },
                DialogButton(tr("نه", "No")),
            ))
    }

    /** «صاف‌کردن خودکار خمیدگی»: its switch once the model is on the phone, before that its download. */
    private fun drawBendRow() {
        bendRow.removeAllViews()
        val busy = UvDocModel.state
        val look = PageUnwarp.choice(UvDocModel.isSupported(), UvDocModel.isReady(this), busy != null, autoBend)
        bendRow.visibility = if (look == PageUnwarp.Choice.HIDDEN || page == null) View.GONE else View.VISIBLE
        if (bendRow.visibility == View.GONE) return
        fun caption(value: String, color: Int) = TextView(this).apply {
            text = value
            applyType(MirzaTokens.Type.caption)
            setTextColor(color)
        }
        fun action(label: String, filled: Boolean, onClick: () -> Unit) = TextView(this).apply {
            text = label
            applyType(MirzaTokens.Type.button)
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            setTextColor(if (filled) 0xFF1E293B.toInt() else MirzaTokens.primary.light)
            background = if (filled) UiStyle.rect(Color.WHITE, dp(MirzaTokens.Radius.SHAPE)) else UiStyle.rect(0, dp(MirzaTokens.Radius.SHAPE), MirzaTokens.primary.light, dp(1))
            setOnClickListener { onClick() }
        }
        val size = Dates.persianDigits(tr("${UvDocModel.megabytes} مگابایت", "${UvDocModel.megabytes} MB"))
        val title = if (look == PageUnwarp.Choice.DOWNLOADING) {
            Dates.persianDigits(tr("دانلود صاف‌کردن خمیدگی: ${((busy?.fraction ?: 0f) * 100).toInt()}٪", "Downloading bend fixing: ${((busy?.fraction ?: 0f) * 100).toInt()}%"))
        } else tr("صاف‌کردن خودکار خمیدگی", "Fix page bend automatically")
        bendRow.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@ScanCornersActivity).apply {
                text = title
                applyType(MirzaTokens.Type.body2)
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(when (look) {
                PageUnwarp.Choice.OFFER -> action(tr("دانلود ($size)", "Download ($size)"), filled = false) { downloadModel() }
                PageUnwarp.Choice.DOWNLOADING -> action(tr("توقف", "Stop"), filled = false) { UvDocModel.stop() }
                PageUnwarp.Choice.ON -> action(tr("روشن", "On"), filled = true) { setAutoBend(false) }
                else -> action(tr("خاموش", "Off"), filled = false) { setAutoBend(true) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))
        })
        UvDocModel.error?.let { bendRow.addView(caption(it, MirzaTokens.error.light)) }
        // The licence asks for the author's name beside the model.
        bendRow.addView(caption(UvDocModel.CREDIT, 0xFF94A3B8.toInt()))
    }

    /** No corners found: start from the whole photo, a little inside its edges. */
    private fun wholePhoto(w: Int, h: Int): List<PagePoint> {
        val dx = w * 0.05f
        val dy = h * 0.05f
        return listOf(PagePoint(dx, dy), PagePoint(w - dx, dy), PagePoint(w - dx, h - dy), PagePoint(dx, h - dy))
    }

    private fun buildUi(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        setBackgroundColor(CAMERA_BLACK)
        addView(LinearLayout(this@ScanCornersActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            addView(IconView(this@ScanCornersActivity, Icon.ARROW_START, Color.WHITE).apply {
                contentDescription = tr("برگشت", "Back")
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { finish() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(TextView(this@ScanCornersActivity).apply {
                text = tr("گوشه‌ها و خمیدگی", "Corners and bend")
                applyType(MirzaTokens.Type.subtitle2)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(this@ScanCornersActivity).apply {
                text = tr("خودکار", "Auto")
                applyType(MirzaTokens.Type.button)
                setTextColor(MirzaTokens.primary.light)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { reset() }
            })
        }, LinearLayout.LayoutParams(MATCH, dp(56)))
        editor = CornerEditorView(this@ScanCornersActivity).apply { onBend = { if (autoBend) setAutoBend(false) } }
        addView(editor, LinearLayout.LayoutParams(MATCH, 0, 1f))
        bendRow = LinearLayout(this@ScanCornersActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        addView(bendRow, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(FrameLayout(this@ScanCornersActivity).apply {
            addView(TextView(this@ScanCornersActivity).apply {
                text = tr("تمام", "Done")
                applyType(MirzaTokens.Type.button)
                setTextColor(0xFF1E293B.toInt())
                gravity = Gravity.CENTER
                background = UiStyle.rect(Color.WHITE, dp(MirzaTokens.Radius.SHAPE))
                setOnClickListener { done() }
            }, FrameLayout.LayoutParams(dp(200), dp(48), Gravity.CENTER))
        }, LinearLayout.LayoutParams(MATCH, dp(96)))
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
    }

    companion object {
        const val EXTRA_DIR = "dir"
        const val EXTRA_PAGE = "page"
        private const val SHOW_SIDE = 2000
        private const val CAMERA_BLACK = 0xFF0B1220.toInt()
    }
}

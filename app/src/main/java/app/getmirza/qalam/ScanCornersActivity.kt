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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = CAMERA_BLACK
        window.navigationBarColor = CAMERA_BLACK
        Appearance.styleBars(window, dark = true)
        session = ScanSession.at(File(intent.getStringExtra(EXTRA_DIR) ?: return finish()))
        pageName = intent.getStringExtra(EXTRA_PAGE) ?: return finish()
        setContentView(buildUi())
        Monitoring.screen("scan_corners")
        io.execute {
            val p = session.pages().firstOrNull { it.name == pageName } ?: return@execute runOnUiThread { finish() }
            val upright = ScanPhotos.loadUpright(p.photo, SHOW_SIDE) ?: return@execute runOnUiThread { finish() }
            toSmall = upright.bitmap.width.toFloat() / upright.fullWidth
            val start = (p.corners ?: wholePhoto(upright.fullWidth, upright.fullHeight)).map { PagePoint(it.x * toSmall, it.y * toSmall) }
            runOnUiThread {
                page = p
                shown = upright
                editor.show(upright.bitmap, start, p.bend.scaled(toSmall))
            }
        }
    }

    override fun onDestroy() {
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
        runCatching { session.setCorners(pageName, ordered, bend) }.onFailure {
            AppLog.e("scan", "corners not saved", it)
            return Snack.show(this, tr("ذخیره نشد؛ دوباره بزنید.", "Not saved; tap again."))
        }
        Monitoring.event("scan_corners_moved", mapOf("bent" to !editor.bend().isFlat))
        setResult(RESULT_OK)
        finish()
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
        editor = CornerEditorView(this@ScanCornersActivity)
        addView(editor, LinearLayout.LayoutParams(MATCH, 0, 1f))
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

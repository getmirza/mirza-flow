package app.getmirza.qalam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import app.getmirza.library.LibraryHost
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * The original of a document on the whole screen: a picture that can be pinched and dragged, or a PDF as a column of
 * pages that are drawn as they come into view (a tap on a page opens it to pinch). Start it with [intent].
 */
class OriginalViewerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    /** Everything that touches the opened file runs here, one at a time (a PDF reader allows one page at a time). */
    private val work = Executors.newSingleThreadExecutor()
    private var pages: OriginalView.Pages? = null
    @Volatile private var closed = false
    private lateinit var content: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var zoomView: ZoomView
    private lateinit var backButton: IconView
    private var list: ListView? = null

    private val key: String? get() = intent.getStringExtra(EXTRA_KEY)

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        val id = key?.let { OriginalView.sourceId(it) }
        if (id == null) { finish(); return }
        setContentView(buildUi())
        // Android 13+ delivers back through this callback (the app opts into predictive back).
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        work.execute {
            val item = Sources.get(this).get(id)
            val opened = item?.let { OriginalView.open(this, it) }
            if (closed) { opened?.close(); return@execute }
            pages = opened
            // A picture is drawn once, here; a PDF's pages are drawn as the list asks for them.
            val picture = if (opened != null && !opened.pdf) runCatching { opened.render(0, 0, OriginalView.MAX_SIDE) }.getOrNull() else null
            main.post {
                if (isDestroyed) { picture?.recycle(); return@post }
                if (opened == null || (!opened.pdf && picture == null)) {
                    Snack.show(this, tr("فایل اصلی روی این گوشی پیدا نشد", "The original file was not found on this phone"), long = true)
                    finish()
                    return@post
                }
                titleView.text = item.title
                Monitoring.event("original_view_shown", mapOf("pdf" to opened.pdf, "pages" to opened.count))
                if (picture != null) { zoomView.show(picture); zoomView.visibility = View.VISIBLE } else showPdf(opened)
            }
        }
        Monitoring.screen("original_view")
    }

    override fun onDestroy() {
        closed = true
        main.removeCallbacksAndMessages(null)
        work.execute { pages?.close(); pages = null }
        work.shutdown()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "GestureBackNavigation")
    override fun onBackPressed() = back()

    /** Back leaves a page that was opened to pinch first, then the viewer. */
    private fun back() {
        if (!closeZoomedPage()) finish()
    }

    private fun buildUi(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        backButton = iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { back() }
        bar.addView(backButton)
        titleView = text(tr("اصل سند", "Original document"), MirzaTokens.Type.subtitle1).singleLine()
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconButton(Icon.SHARE, tr("اشتراک‌گذاری یا باز کردن با برنامه‌ی دیگر", "Share or open in another app")) {
            key?.let { k -> Monitoring.event("library_original", mapOf("from" to "viewer")); LibraryHost.get()?.showOriginal(this, k) }
        })
        zoomView = ZoomView(this).apply { visibility = View.GONE; setBackgroundColor(MirzaTokens.background) }
        content = FrameLayout(this).apply { addView(zoomView, FrameLayout.LayoutParams(MATCH, MATCH)) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            addView(bar)
            addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else {
                    @Suppress("DEPRECATION") v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
    }

    // ---------------------------------------------------------------- a PDF: pages drawn as they come into view

    private fun showPdf(opened: OriginalView.Pages) {
        val pageList = ListView(this).apply {
            divider = ColorDrawable(Color.TRANSPARENT)
            dividerHeight = dp(8)
            selector = ColorDrawable(Color.TRANSPARENT)
            // A page that left the screen gives its memory back.
            setRecyclerListener { release(it as ImageView) }
            adapter = PageAdapter(opened.count)
            setOnItemClickListener { _, _, position, _ -> zoomPage(position) }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) = Unit
                override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {
                    if (total > 1 && zoomView.visibility != View.VISIBLE) titleView.text = pageOf(first, total)
                }
            })
        }
        list = pageList
        content.addView(pageList, 0, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun pageOf(index: Int, total: Int) =
        tr("صفحه‌ی ${Dates.persianDigits((index + 1).toString())} از ${Dates.persianDigits(total.toString())}", "Page ${index + 1} of $total")

    private fun release(view: ImageView) {
        view.tag = null
        val old = (view.drawable as? BitmapDrawable)?.bitmap
        view.setImageDrawable(null)
        old?.recycle()
    }

    private inner class PageAdapter(private val count: Int) : BaseAdapter() {
        /** A page's height before it is drawn: the last drawn page's shape (most documents have one page size). */
        private var shape = 1.414f

        override fun getCount() = count
        override fun getItem(position: Int) = position
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val width = parent.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val view = (convertView as? ImageView)?.also { release(it) } ?: ImageView(this@OriginalViewerActivity).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                setBackgroundColor(Color.WHITE)
            }
            view.layoutParams = AbsListView.LayoutParams(MATCH, (width * shape).toInt())
            view.contentDescription = tr("صفحه‌ی ${Dates.persianDigits((position + 1).toString())}", "Page ${position + 1}")
            view.tag = position
            runCatching { work.execute {
                // Scrolled past before its turn came: not drawn at all.
                if (closed || view.tag != position) return@execute
                val bitmap = runCatching { pages?.render(position, width, OriginalView.MAX_SIDE) }.getOrNull() ?: return@execute
                main.post {
                    if (isDestroyed || view.tag != position) { bitmap.recycle(); return@post }
                    shape = bitmap.height.toFloat() / bitmap.width
                    val height = (width * shape).toInt()
                    if (view.layoutParams.height != height) view.layoutParams = AbsListView.LayoutParams(MATCH, height)
                    view.setImageBitmap(bitmap)
                }
            } }
            return view
        }
    }

    /**
     * One PDF page at full size over the list, to pinch and drag. Back returns to the pages, and so does dragging the
     * page up or down while it is not enlarged: someone who only meant to scroll is not left on one page.
     */
    private fun zoomPage(position: Int) {
        work.execute {
            if (closed) return@execute
            val bitmap = runCatching { pages?.render(position, OriginalView.MAX_SIDE, OriginalView.MAX_SIDE) }.getOrNull() ?: return@execute
            main.post {
                if (isDestroyed) { bitmap.recycle(); return@post }
                Monitoring.event("original_view_zoom", mapOf("page" to position + 1))
                zoomView.onLeave = { closeZoomedPage() }
                zoomView.show(bitmap)
                zoomView.visibility = View.VISIBLE
                backButton.set(Icon.CLOSE)
                titleView.text = tr("صفحه‌ی ${Dates.persianDigits((position + 1).toString())} · بزرگ‌نمایی با دو انگشت", "Page ${position + 1} · pinch to zoom")
            }
        }
    }

    private fun closeZoomedPage(): Boolean {
        if (list == null || zoomView.visibility != View.VISIBLE) return false
        zoomView.visibility = View.GONE
        zoomView.show(null)
        backButton.set(Icon.ARROW_START)
        list?.let { titleView.text = pageOf(it.firstVisiblePosition, it.count) }
        return true
    }

    companion object {
        private const val EXTRA_KEY = "key"

        /** [key] is the library page's key of the file (`source:<id>`). */
        fun intent(context: Context, key: String): Intent = Intent(context, OriginalViewerActivity::class.java).putExtra(EXTRA_KEY, key)
    }
}

/** One picture, whole at first; two fingers change its size, one finger moves it, a double tap goes in and back out. */
class ZoomView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private var zoom = 1f
    private var x = 0f
    private var y = 0f
    /** Called when the picture, not enlarged, is dragged up or down (there is nothing to move then). */
    var onLeave: (() -> Unit)? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = RectF()

    /** Shows [next] (null for nothing) and gives the picture before it back to memory. */
    fun show(next: Bitmap?) {
        val old = bitmap
        bitmap = next
        zoom = 1f; x = 0f; y = 0f
        if (old !== next) old?.recycle()
        invalidate()
    }

    private fun scale(b: Bitmap) = ZoomMaths.fit(b.width, b.height, width, height) * zoom

    private fun settle() {
        val b = bitmap ?: return
        val s = scale(b)
        x = ZoomMaths.place(x, b.width * s, width.toFloat())
        y = ZoomMaths.place(y, b.height * s, height.toFloat())
        invalidate()
    }

    private fun zoomTo(next: Float, focusX: Float, focusY: Float) {
        val to = ZoomMaths.zoom(next)
        // From where it is drawn now (centred when it is smaller than the view), not from the stored edge.
        val b = bitmap ?: return
        val s = scale(b)
        val fromX = ZoomMaths.place(x, b.width * s, width.toFloat())
        val fromY = ZoomMaths.place(y, b.height * s, height.toFloat())
        x = ZoomMaths.around(fromX, focusX, to / zoom)
        y = ZoomMaths.around(fromY, focusY, to / zoom)
        zoom = to
        settle()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomTo(zoom * d.scaleFactor, d.focusX, d.focusY); return true }
    })

    private val moves = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val moved = if (e1 == null) 0f else e2.y - e1.y
            if (zoom <= 1.01f && abs(moved) > height / 10f && abs(moved) > 2 * abs(e2.x - (e1?.x ?: e2.x))) { onLeave?.invoke(); return true }
            x -= dx; y -= dy; settle(); return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { zoomTo(if (zoom > 1.01f) 1f else 2.5f, e.x, e.y); return true }
    })

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        if (!pinch.isInProgress) moves.onTouchEvent(event)
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = settle()

    override fun onDraw(canvas: Canvas) {
        val b = bitmap?.takeIf { !it.isRecycled } ?: return
        val s = scale(b)
        val left = ZoomMaths.place(x, b.width * s, width.toFloat())
        val top = ZoomMaths.place(y, b.height * s, height.toFloat())
        area.set(left, top, left + b.width * s, top + b.height * s)
        canvas.drawBitmap(b, null, area, paint)
    }
}

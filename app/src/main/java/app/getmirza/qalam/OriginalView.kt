package app.getmirza.qalam

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import java.io.Closeable
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * The original of a document seen inside the app (owner, 21 Azar 1405: «نمی‌توانم عکس یا PDF خام را ببینم»): which
 * file is shown, its pages as pictures, and the card at the top of the library page that opens [OriginalViewerActivity].
 * Only a picture or a PDF that is on this phone; anything else keeps the «فایل اصلی» line alone.
 */
object OriginalView {
    /** The longest side of a page at full size (the same limit the phone's reading uses). */
    const val MAX_SIDE = 2600

    /** Where a page's pixels come from: a file inside the app, or a file in the phone's shared storage ([uri]). */
    data class Place(val pdf: Boolean, val file: String? = null, val uri: String? = null)

    /**
     * The places to look, best first. A scan's kept PDF comes before the copy that was sent for reading; a file that
     * is neither a picture nor a PDF, or is no longer there, is no place at all.
     */
    fun places(item: SourceItem, exists: (String) -> Boolean = { File(it).exists() }): List<Place> {
        val out = ArrayList<Place>()
        item.pdfUri?.let { out += Place(pdf = true, uri = it) }
        val mime = item.mime
        if (item.file != null && OcrPages.canRead(mime) && exists(item.file)) out += Place(pdf = mime == "application/pdf", file = item.file)
        return out
    }

    /** The source behind a library page key; a recording and an entry that is only in the account have none. */
    fun sourceId(key: String): Long? = if (key.startsWith("source:")) key.removePrefix("source:").toLongOrNull() else null

    /**
     * The pixels a PDF page gets: as wide as [width], but no side longer than [maxSide] (a very tall page would not
     * fit in memory), and never less than one pixel.
     */
    fun pageSize(pageWidth: Int, pageHeight: Int, width: Int, maxSide: Int): Pair<Int, Int> {
        if (pageWidth <= 0 || pageHeight <= 0) return 1 to 1
        val scale = minOf(width.toFloat() / pageWidth, maxSide.toFloat() / max(pageWidth, pageHeight))
        return max(1, (pageWidth * scale).toInt()) to max(1, (pageHeight * scale).toInt())
    }

    fun pagesLabel(pdf: Boolean, count: Int): String = when {
        !pdf -> tr("عکس", "Picture")
        count == 1 -> tr("۱ صفحه", "1 page")
        else -> tr("${Dates.persianDigits(count.toString())} صفحه", "$count pages")
    }

    /** An opened original. Not safe across threads: use it from one thread, and [close] it there. */
    class Pages(val pdf: Boolean, private val picture: File?, private val fd: ParcelFileDescriptor?, private val renderer: PdfRenderer?) : Closeable {
        val count: Int = renderer?.pageCount ?: 1

        /** Page [index] on white: a PDF page [width] wide, a picture with its longest side at most [maxSide]. */
        fun render(index: Int, width: Int, maxSide: Int): Bitmap {
            val pdf = renderer ?: return OcrPages.bitmap(picture!!, maxSide)
            return pdf.openPage(index).use { p ->
                val (w, h) = pageSize(p.width, p.height, width, maxSide)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }

        override fun close() {
            runCatching { renderer?.close() }
            runCatching { fd?.close() }
        }
    }

    /**
     * Blocking. Opens the first place that can really be read, or null: a deleted file, a lost permission, a locked
     * or broken PDF and a picture format the phone cannot draw all end here, and the page then shows no card.
     */
    fun open(context: Context, item: SourceItem): Pages? {
        for (place in places(item)) {
            val pages = runCatching {
                if (!place.pdf) return@runCatching Pages(false, File(place.file!!), null, null).also { it.render(0, 16, 16).recycle() }
                val fd = (if (place.file != null) ParcelFileDescriptor.open(File(place.file), ParcelFileDescriptor.MODE_READ_ONLY)
                else context.contentResolver.openFileDescriptor(Uri.parse(place.uri), "r")) ?: throw java.io.IOException("no file")
                val renderer = try { PdfRenderer(fd) } catch (e: Throwable) { runCatching { fd.close() }; throw e }
                if (renderer.pageCount < 1) { renderer.close(); fd.close(); throw java.io.IOException("no pages") }
                Pages(true, null, fd, renderer)
            }.onFailure { Monitoring.event("original_view_unreadable", mapOf("pdf" to place.pdf, "reason" to it::class.java.simpleName)) }.getOrNull()
            if (pages != null) return pages
        }
        return null
    }

    /**
     * The «اصل سند» card for the top of the library page: a small picture of the first page and what it is. It stays
     * hidden until the original has really been read; a tap opens the viewer. Null when [key] has no such original.
     */
    fun card(activity: Activity, key: String): View? {
        val id = sourceId(key) ?: return null
        val thumb = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = UiStyle.rect(Color.WHITE, activity.dp(6))
            clipToOutline = true
        }
        val label = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD))
            setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
            visibility = View.GONE
            addView(thumb, LinearLayout.LayoutParams(activity.dp(54), activity.dp(72)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(tr("اصل سند", "Original document"), MirzaTokens.Type.subtitle2))
                addView(label)
                addView(context.text(tr("برای دیدن بزنید", "Tap to view"), MirzaTokens.Type.caption, MirzaTokens.Accent.primary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(12) })
            addView(IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
            // A sideways swipe over the card is neither a tap nor a change of tab.
            var downX = 0f
            var swiped = false
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.rawX; swiped = false }
                else if (abs(e.rawX - downX) > activity.dp(24)) swiped = true
                false
            }
            setOnClickListener {
                if (swiped) { swiped = false; return@setOnClickListener }
                Monitoring.event("original_view_open", mapOf("from" to "card"))
                activity.startActivity(OriginalViewerActivity.intent(activity, key))
            }
        }
        val width = activity.dp(108)
        Thread {
            val item = Sources.get(activity).get(id) ?: return@Thread
            val pages = open(activity, item) ?: return@Thread
            val first = pages.use { p -> runCatching { Triple(p.render(0, width, width * 2), p.pdf, p.count) }.getOrNull() } ?: return@Thread
            activity.runOnUiThread {
                if (activity.isDestroyed) { first.first.recycle(); return@runOnUiThread }
                thumb.setImageBitmap(first.first)
                label.text = pagesLabel(first.second, first.third)
                card.contentDescription = tr("اصل سند، ${label.text}", "Original document, ${label.text}")
                card.visibility = View.VISIBLE
            }
        }.start()
        return card
    }
}

/** Where a picture sits in its view while it is zoomed and dragged. */
object ZoomMaths {
    const val MAX_ZOOM = 6f

    /** The scale at which the whole picture just fits the view. */
    fun fit(pictureWidth: Int, pictureHeight: Int, viewWidth: Int, viewHeight: Int): Float =
        if (pictureWidth <= 0 || pictureHeight <= 0) 1f else minOf(viewWidth.toFloat() / pictureWidth, viewHeight.toFloat() / pictureHeight)

    /** The start edge of a picture [content] long in a view [view] long: centred when it fits, else never past an edge. */
    fun place(offset: Float, content: Float, view: Float): Float =
        if (content <= view) (view - content) / 2f else offset.coerceIn(view - content, 0f)

    /** The start edge after the size changed by [ratio], so the point under the fingers ([focus]) stays under them. */
    fun around(offset: Float, focus: Float, ratio: Float): Float = focus - (focus - offset) * ratio

    fun zoom(value: Float): Float = value.coerceIn(1f, MAX_ZOOM)
}

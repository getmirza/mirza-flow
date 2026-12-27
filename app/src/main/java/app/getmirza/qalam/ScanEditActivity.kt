package app.getmirza.qalam

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType
import java.io.File
import java.util.concurrent.Executors

/**
 * «ویرایش صفحه‌ها» (design screen پ): every page already cut out and flat; filters, corners, turning,
 * retaking, deleting, and the page strip (tap to pick, hold and drag to reorder, «+» for more pages).
 * Every change is written to the [ScanSession] at once. Saving as PDF comes in the next step.
 */
class ScanEditActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var session: ScanSession
    private var pages: List<ScanPage> = emptyList()
    private var current = 0
    private var appliedDark = false
    /** Flat, turned pages by name at screen size: only the last few seen, to spare memory. */
    private val flat = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 3
    }
    /** Small previews of every page for the strip. */
    private val thumbs = HashMap<String, Bitmap>()
    /** Pages whose preview could not be made; not tried again until they change. */
    private val noThumb = HashSet<String>()
    private var thumbing = false
    /** Each page's paper colour, so the filters can make that paper white. */
    private val papers = HashMap<String, FloatArray>()

    /** Goes up whenever pictures are thrown away: one still being drawn for the old state is not shown. */
    private var round = 0

    private fun forgetAll() {
        round++
        flat.clear(); thumbs.clear(); papers.clear(); noThumb.clear()
    }

    /** A page changed (corners, turn, new photo): its pictures are drawn again. */
    private fun forget(name: String) {
        round++
        noThumb.remove(name)
        flat.remove(name)
        thumbs.remove(name)
        papers.remove(name)
    }

    private lateinit var title: TextView
    private lateinit var big: ImageView
    private lateinit var chips: LinearLayout
    private lateinit var strip: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.paper
        session = ScanSession.at(File(intent.getStringExtra(EXTRA_DIR) ?: return finish()))
        setContentView(buildUi())
        Monitoring.screen("scan_edit")
        modelReady = UvDocModel.isReady(this)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
        }
        UvDocModel.listen(modelChanged)
        reload()
    }

    /** The bend model arrived (or went) while the pages are open: they are drawn again, with it or without. */
    private var modelReady = false
    private val modelChanged: () -> Unit = {
        val ready = UvDocModel.isReady(this)
        if (ready != modelReady && !isDestroyed) {
            modelReady = ready
            forgetAll()
            reload()
        }
    }

    override fun onDestroy() {
        UvDocModel.unlisten(modelChanged)
        io.execute { PageUnwarp.close() } // after the pages still being drawn or saved
        io.shutdown()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "GestureBackNavigation")
    override fun onBackPressed() = leave()

    // ---- Pages -----------------------------------------------------------------------------------

    /** Reads the pages again (after the camera, the corner screen or a change) and redraws. */
    private fun reload(select: String? = null) {
        val keep = select ?: pages.getOrNull(current)?.name
        io.execute {
            val now = session.pages()
            runOnUiThread {
                if (now.isEmpty()) { finish(); return@runOnUiThread }
                pages = now
                current = now.indexOfFirst { it.name == keep }.takeIf { it >= 0 } ?: current.coerceIn(0, now.size - 1)
                drawStrip()
                showCurrent()
                makeThumbs()
            }
        }
    }

    /**
     * Previews for the strip, in the background. One page a task, the next queued only when that one is done: a tap
     * on another page or on «ذخیره» waits for one preview at most, not for all of them (each may run the bend model).
     */
    private fun makeThumbs() {
        if (thumbing || isDestroyed) return
        val page = pages.firstOrNull { it.name !in thumbs && it.name !in noThumb } ?: return
        thumbing = true
        val asked = round
        io.execute {
            val small = flatPage(page, THUMB_SIDE)
            val paper = small?.let { ScanPhotos.paperColour(it) }
            runOnUiThread {
                thumbing = false
                if (asked == round) {
                    if (small == null) noThumb += page.name else { thumbs[page.name] = small; papers.putIfAbsent(page.name, paper!!); drawStrip() }
                }
                makeThumbs()
            }
        }
    }

    private fun showCurrent() {
        val page = pages.getOrNull(current) ?: return
        title.text = tr("صفحه‌ی ${Dates.persianDigits((current + 1).toString())} از ${Dates.persianDigits(pages.size.toString())}", "Page ${Dates.persianDigits((current + 1).toString())} of ${Dates.persianDigits(pages.size.toString())}")
        big.colorFilter = filterFor(pages.getOrNull(current)?.name)
        val ready = flat[page.name]
        if (ready != null) { big.setImageBitmap(ready); return }
        big.setImageDrawable(null)
        val asked = round
        io.execute {
            val bitmap = flatPage(page, SHOW_SIDE) ?: return@execute
            val paper = ScanPhotos.paperColour(bitmap)
            runOnUiThread {
                // Made for a state that is gone (the bend model arrived meanwhile, the corners moved); what changed it asked again.
                if (asked != round) return@runOnUiThread
                flat[page.name] = bitmap
                papers[page.name] = paper
                if (pages.getOrNull(current)?.name == page.name) {
                    big.setImageBitmap(bitmap)
                    big.colorFilter = filterFor(page.name)
                }
                drawStrip()
            }
        }
    }

    /** On the worker: the page cut out of its photo, made flat and turned. */
    private fun flatPage(page: ScanPage, side: Int): Bitmap? {
        val upright = ScanPhotos.loadUpright(page.photo, side) ?: return null
        val scale = upright.bitmap.width.toFloat() / upright.fullWidth
        val corners = page.corners?.map { PagePoint(it.x * scale, it.y * scale) }
        val cut = if (corners != null) {
            PageUnwarp.flatten(applicationContext, page, upright.bitmap, scale) ?: PageFlattener.flatten(upright.bitmap, corners, page.bend.scaled(scale))
        } else upright.bitmap
        if (page.rotation == 0) return cut
        return Bitmap.createBitmap(cut, 0, 0, cut.width, cut.height, Matrix().apply { postRotate(page.rotation.toFloat()) }, true)
    }

    private fun filterFor(name: String?) = ColorMatrixColorFilter(ScanFilters.matrix(session.filter, papers[name]))

    private fun pick(filter: ScanFilter) {
        session.filter = filter
        Monitoring.event("scan_filter", mapOf("filter" to filter.name.lowercase()))
        drawChips()
        big.colorFilter = filterFor(pages.getOrNull(current)?.name)
        drawStrip()
    }

    private fun rotate() {
        val page = pages.getOrNull(current) ?: return
        session.rotate(page.name)
        forget(page.name)
        reload()
    }

    private fun delete() {
        val page = pages.getOrNull(current) ?: return
        MirzaDialog.show(this, tr("این صفحه حذف شود؟", "Delete this page?"), null, listOf(
            DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
                io.execute {
                    session.deletePage(page.name)
                    runOnUiThread { forget(page.name); reload() }
                }
            },
            DialogButton(tr("نه", "No")),
        ))
    }

    private fun corners() {
        val page = pages.getOrNull(current) ?: return
        startActivityForResult(Intent(this, ScanCornersActivity::class.java)
            .putExtra(ScanCornersActivity.EXTRA_DIR, session.dir.path)
            .putExtra(ScanCornersActivity.EXTRA_PAGE, page.name), REQ_CORNERS)
    }

    private fun retake() {
        val page = pages.getOrNull(current) ?: return
        startActivityForResult(Intent(this, ScanActivity::class.java)
            .putExtra(ScanActivity.EXTRA_DIR, session.dir.path)
            .putExtra(ScanActivity.EXTRA_RETAKE, page.name), REQ_CAMERA)
    }

    private fun addPages() {
        startActivityForResult(Intent(this, ScanActivity::class.java)
            .putExtra(ScanActivity.EXTRA_DIR, session.dir.path)
            .putExtra(ScanActivity.EXTRA_ADD, true), REQ_CAMERA)
    }

    @Deprecated("startActivityForResult is what the rest of the app uses")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CORNERS && resultCode == RESULT_OK) pages.getOrNull(current)?.let { forget(it.name) }
        if (requestCode == REQ_CAMERA) {
            val retaken = data?.getStringExtra(ScanActivity.RESULT_PAGE)
            forgetAll()
            reload(select = retaken)
            return
        }
        reload()
    }

    /** «ذخیره»: the document goes into Files ([ScanSaver]); its text follows by itself. */
    private fun save() {
        if (saving) return
        saving = true
        val wait = MirzaDialog.show(this, tr("در حال ذخیره…", "Saving…"), tr("${Dates.persianDigits(pages.size.toString())} صفحه صاف و PDF می‌شود.", "${Dates.persianDigits(pages.size.toString())} pages are being straightened and made into a PDF."), emptyList(), cancelable = false)
        val jalali = Prefs(this).usesJalali()
        io.execute {
            val result = runCatching { ScanSaver.save(applicationContext, session, jalali) }
            runOnUiThread {
                saving = false
                runCatching { wait.dismiss() }
                result.onSuccess { saved ->
                    val it = saved.item
                    val count = Dates.persianDigits(saved.notUnbent.toString())
                    // The page looked flat in the preview and is saved with its bend: the user hears it, once.
                    val notUnbent = if (saved.notUnbent == 0) "" else tr(" خمیدگی $count صفحه خودکار صاف نشد؛ همان‌طور که بود ذخیره شد.", " The bend of $count page(s) could not be fixed automatically; saved as it was.")
                    android.widget.Toast.makeText(this, tr("«${it.title}» در کتابخانه ذخیره شد؛ متنش خودش می‌آید.", "“${it.title}” was saved in the library; its text will arrive by itself.") + notUnbent, android.widget.Toast.LENGTH_LONG).show()
                    setResult(RESULT_OK)
                    // To the document itself: its PDF and photos can be shared now, before any text.
                    startActivity(app.getmirza.library.LibraryFileActivity.intent(this, "source:${it.id}"))
                    finish()
                }.onFailure {
                    AppLog.e("scan", "save failed", it)
                    Snack.show(this, tr("ذخیره نشد؛ صفحه‌ها سر جایشان هستند. دوباره بزنید.", "Not saved; the pages are still here. Tap again."), long = true)
                }
            }
        }
    }

    private var saving = false

    /** Back: the same question as the camera's ×; nothing goes without a yes. */
    private fun leave() {
        if (saving) return // the pages are being saved; going back now could throw them away mid-way
        MirzaDialog.show(this, tr("${Dates.persianDigits(pages.size.toString())} صفحه دور ریخته شود؟", "Discard ${Dates.persianDigits(pages.size.toString())} pages?"), tr("اگر نگه دارید، دفعه‌ی بعد که «اسکن سند» را بزنید برمی‌گردند.", "If you keep them, they come back the next time you tap “Scan document”."), listOf(
            DialogButton(tr("دور ریختن", "Discard"), DialogButton.Style.DANGER) {
                Monitoring.event("scan_discard", mapOf("pages" to pages.size))
                io.execute { session.discard() }
                finish()
            },
            DialogButton(tr("نگه داشتن", "Keep")) { finish() },
        ))
    }

    // ---- Page strip: tap to pick, hold and drag to reorder ----------------------------------------

    private fun drawStrip() {
        strip.removeAllViews()
        pages.forEachIndexed { index, page -> strip.addView(thumb(index, page), LinearLayout.LayoutParams(dp(48), dp(64)).apply { marginEnd = dp(8) }) }
        strip.addView(FrameLayout(this).apply {
            contentDescription = tr("افزودن صفحه", "Add page")
            background = UiStyle.rect(0, dp(6), MirzaTokens.buttonOutlined, dp(1))
            isClickable = true
            setOnClickListener { addPages() }
            addView(IconView(this@ScanEditActivity, Icon.PLUS, MirzaTokens.textSecondary).apply { isClickable = false },
                FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(48), dp(64)))
    }

    private fun thumb(index: Int, page: ScanPage) = ImageView(this).apply {
        contentDescription = tr("صفحه‌ی ${index + 1}", "Page ${index + 1}")
        scaleType = ImageView.ScaleType.CENTER_CROP
        val selected = index == current
        background = UiStyle.rect(MirzaTokens.paper, dp(6), if (selected) MirzaTokens.Accent.primary else MirzaTokens.divider, dp(if (selected) 2 else 1))
        setPadding(dp(2), dp(2), dp(2), dp(2))
        thumbs[page.name]?.let { setImageBitmap(it) }
        colorFilter = filterFor(page.name)
        setOnClickListener { current = index; drawStrip(); showCurrent() }
        setOnLongClickListener {
            startDragAndDrop(ClipData.newPlainText("page", page.name), View.DragShadowBuilder(this), page.name, 0)
            true
        }
        setOnDragListener { _, event ->
            if (event.action == DragEvent.ACTION_DROP) move(event.localState as? String ?: return@setOnDragListener false, index)
            true
        }
    }

    /** Moves page [name] to place [to] in the order. */
    private fun move(name: String, to: Int) {
        val names = pages.map { it.name }.toMutableList()
        if (!names.remove(name)) return
        names.add(to.coerceIn(0, names.size), name)
        session.setOrder(names)
        Monitoring.event("scan_reorder", emptyMap())
        reload(select = name)
    }

    // ---- Layout ------------------------------------------------------------------------------------

    private fun buildUi(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        setBackgroundColor(MirzaTokens.background)

        addView(LinearLayout(this@ScanEditActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(16), 0)
            addView(iconButton(Icon.ARROW_START, tr("برگشت", "Back")) { leave() })
            title = TextView(this@ScanEditActivity).apply {
                applyType(MirzaTokens.Type.subtitle2)
                setTextColor(MirzaTokens.textPrimary)
                gravity = Gravity.CENTER
            }
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(primaryButton(tr("ذخیره", "Save")) { save() }.apply { minHeight = dp(36) }, LinearLayout.LayoutParams(WRAP, dp(36)))
        }, LinearLayout.LayoutParams(MATCH, dp(56)))

        addView(FrameLayout(this@ScanEditActivity).apply {
            setBackgroundColor(MirzaTokens.neutral)
            big = ImageView(this@ScanEditActivity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = tr("صفحه", "Page")
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            addView(big, FrameLayout.LayoutParams(MATCH, MATCH))
        }, LinearLayout.LayoutParams(MATCH, 0, 1f))

        chips = LinearLayout(this@ScanEditActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(MirzaTokens.neutral)
            setPadding(0, dp(8), 0, dp(8))
        }
        addView(chips, LinearLayout.LayoutParams(MATCH, WRAP))
        drawChips()

        addView(LinearLayout(this@ScanEditActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(MirzaTokens.paper)
            setPadding(0, dp(8), 0, dp(8))
            addView(tool(Icon.CROP, tr("گوشه‌ها", "Corners")) { corners() }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(tool(Icon.ROTATE, tr("چرخش", "Rotate")) { rotate() }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(tool(Icon.RETAKE, tr("عکس دوباره", "Retake")) { retake() }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(tool(Icon.TRASH, tr("حذف", "Delete")) { delete() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        strip = LinearLayout(this@ScanEditActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        addView(HorizontalScrollView(this@ScanEditActivity).apply {
            setBackgroundColor(MirzaTokens.paper)
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }, LinearLayout.LayoutParams(MATCH, WRAP))

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
    }

    private fun drawChips() {
        chips.removeAllViews()
        val now = session.filter
        ScanFilter.entries.forEach { f ->
            chips.addView(choiceChip(f.label, f == now) { pick(f) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
        }
    }

    private fun tool(icon: Icon, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        contentDescription = label
        background = pressable(this@ScanEditActivity)
        setPadding(0, dp(4), 0, dp(4))
        setOnClickListener { onClick() }
        addView(IconView(this@ScanEditActivity, icon, MirzaTokens.textPrimary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(TextView(this@ScanEditActivity).apply {
            text = label
            applyType(MirzaTokens.Type.caption)
            setTextColor(MirzaTokens.textSecondary)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
    }

    companion object {
        const val EXTRA_DIR = "dir"
        private const val REQ_CORNERS = 61
        private const val REQ_CAMERA = 62
        private const val SHOW_SIDE = 2000
        private const val THUMB_SIDE = 400
    }
}

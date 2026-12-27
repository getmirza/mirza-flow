package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import app.getmirza.qalam.UiStyle.applyType
import java.io.File
import java.util.concurrent.Executors

/**
 * «اسکن سند»: the camera with the live blue page box (plan §5.12, step 10b-2; design `qalam-scanner.html`,
 * screens الف and ب). The shutter takes a page; pages stay on disk in a [ScanSession] at once.
 * Editing and saving come in the next steps; for now «تمام» keeps the pages for them.
 *
 * Threads: the camera's frames and every photo go through one worker thread, because [PageFinder]
 * is used by one thread at a time. The screen only draws what the worker reports.
 */
class ScanActivity : Activity(), LifecycleOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var session: ScanSession
    private var finder: PageFinder? = null // made and used on the worker only

    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var torchOn = false
    private var taking = false
    private var pageCount = 0
    private var missedFrames = 0
    private val live = LiveStats()
    private val auto = AutoCapture()
    private var autoOn = true
    private var lastGood: List<PagePoint>? = null

    /** Opened from the edit screen: «+» adds pages ([adding]), «عکس دوباره» replaces one ([retaking]). */
    private var adding = false
    private var retaking: String? = null

    private lateinit var preview: PreviewView
    private lateinit var pageBox: PageOverlayView
    private lateinit var hint: TextView
    private lateinit var torchButton: IconView
    private lateinit var shutter: ShutterView
    private lateinit var thumb: ImageView
    private lateinit var badge: TextView
    private lateinit var counter: TextView
    private lateinit var counterBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = CAMERA_BLACK
        Appearance.styleBars(window, dark = true)
        adding = intent.getBooleanExtra(EXTRA_ADD, false)
        retaking = intent.getStringExtra(EXTRA_RETAKE)
        autoOn = prefs().getBoolean(PREF_AUTO, true)
        setContentView(buildUi())
        Monitoring.screen("scan")
        lifecycleRegistry.currentState = Lifecycle.State.CREATED

        session = intent.getStringExtra(EXTRA_DIR)?.let { ScanSession.at(File(it)) }
            ?: ScanSession.openOrContinue(File(filesDir, "scan"))
        worker.execute {
            finder = runCatching { PageFinder(this) }.onFailure { AppLog.e(TAG, "page finder did not start", it) }.getOrNull()
            restorePages()
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { close() }
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
    }

    override fun onStart() { super.onStart(); lifecycleRegistry.currentState = Lifecycle.State.STARTED }
    override fun onResume() { super.onResume(); lifecycleRegistry.currentState = Lifecycle.State.RESUMED }
    override fun onPause() { lifecycleRegistry.currentState = Lifecycle.State.STARTED; super.onPause() }
    override fun onStop() { lifecycleRegistry.currentState = Lifecycle.State.CREATED; super.onStop() }

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        reportSpeed(final = true)
        main.removeCallbacksAndMessages(null)
        worker.execute { finder?.close() }
        worker.shutdown()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "GestureBackNavigation")
    override fun onBackPressed() = close()

    // ---- Camera --------------------------------------------------------------------------------------

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            runCatching {
                val provider = future.get()
                // Preview, live frames and photos all 4:3, so the box drawn from a frame fits the picture.
                val fourByThree = AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
                val shown = Preview.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(fourByThree).build())
                    .build().also { it.surfaceProvider = preview.surfaceProvider }
                val frames = ImageAnalysis.Builder()
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(fourByThree)
                        .setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build())
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST) // never queue up old frames
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build().also { it.setAnalyzer(worker, ::analyze) }
                capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY) // text must stay sharp for OCR
                    .setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(fourByThree).build())
                    .build()
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, shown, frames, capture)
                torchButton.visibility = if (camera?.cameraInfo?.hasFlashUnit() == true) View.VISIBLE else View.INVISIBLE
            }.onFailure {
                AppLog.e(TAG, "camera did not open", it)
                hint.text = tr("دوربین باز نشد. از «گالری» عکس بیاورید.", "The camera didn't open. Bring a photo from “Gallery”.")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** One camera frame, on the worker: find the page, then tell the screen. */
    private fun analyze(image: ImageProxy) {
        val frame = image.use { it.toBitmap() to it.imageInfo.rotationDegrees }
        val (bitmap, rotation) = frame
        val started = SystemClock.elapsedRealtime()
        val found = finder?.find(bitmap)
        live.add(SystemClock.elapsedRealtime() - started)
        val brightness = meanBrightness(bitmap)
        val turned = rotation == 90 || rotation == 270
        val width = if (turned) bitmap.height else bitmap.width
        val height = if (turned) bitmap.width else bitmap.height
        val upright = found?.map { PageCorners.rotate(it, bitmap.width, bitmap.height, rotation) }
        main.post { onFrame(upright, width, height, brightness) }
    }

    private fun onFrame(corners: List<PagePoint>?, width: Int, height: Int, brightness: Int) {
        if (isFinishing) return
        // One frame without a page does not hide the box: it flickered too much.
        missedFrames = if (corners == null) missedFrames + 1 else 0
        if (corners != null) {
            pageBox.show(corners.map { PageCorners.fillCenter(it, width, height, pageBox.width, pageBox.height) })
        } else if (missedFrames >= HIDE_AFTER_MISSES) {
            pageBox.show(null)
        }
        if (corners != null || missedFrames >= HIDE_AFTER_MISSES) {
            val line = ScanHints.hint(corners, width, height, brightness, torchOn)
            // Only a page that is near enough and not cut off counts as a page to take.
            val good = if (line == ScanHints.FOUND) corners else null
            lastGood = good
            shutter.pageSeen = corners != null
            val progress = if (autoOn && !taking) auto.feed(good, width, height, SystemClock.elapsedRealtime()) else 0f
            shutter.progress = if (progress < 1f) progress else 0f
            hint.text = if (progress > 0f && progress < 1f) HOLD_STILL else line
            if (progress >= 1f) takePhoto(automatic = true)
        }
        reportSpeed(final = false)
    }

    private fun setAuto(on: Boolean) {
        autoOn = on
        prefs().edit().putBoolean(PREF_AUTO, on).apply()
        shutter.progress = 0f
        Monitoring.event("scan_auto", mapOf("on" to on))
    }

    private fun prefs() = getSharedPreferences("scan", MODE_PRIVATE)

    private fun toggleTorch() {
        val cam = camera ?: return
        torchOn = !torchOn
        cam.cameraControl.enableTorch(torchOn)
        torchButton.icon = if (torchOn) Icon.FLASH_ON else Icon.FLASH
        torchButton.contentDescription = if (torchOn) tr("خاموش کردن چراغ", "Turn off the flash") else tr("روشن کردن چراغ", "Turn on the flash")
        torchButton.invalidate()
    }

    // ---- Pages ---------------------------------------------------------------------------------------

    private fun takePhoto(automatic: Boolean = false) {
        val shooter = capture ?: return
        if (taking) return
        taking = true
        auto.taken(lastGood) // either way, the next automatic photo waits for a new page
        Monitoring.event("scan_photo", mapOf("auto" to automatic))
        preview.animate().alpha(0.3f).setDuration(80).withEndAction { preview.animate().alpha(1f).setDuration(160) }
        val file = session.nextPhotoFile()
        val started = SystemClock.elapsedRealtime()
        shooter.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), worker, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                val savedMs = SystemClock.elapsedRealtime() - started
                addPage(file, fromGallery = false)
                AppLog.d(TAG, "page taken: saved in $savedMs ms, ready in ${SystemClock.elapsedRealtime() - started} ms")
            }

            override fun onError(error: ImageCaptureException) {
                AppLog.e(TAG, "photo failed", error)
                file.delete()
                main.post { taking = false; Snack.show(this@ScanActivity, tr("عکس گرفته نشد؛ دوباره بزنید.", "The photo wasn't taken; tap again.")) }
            }
        })
    }

    private fun pickFromGallery() {
        val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { startActivityForResult(pick, REQ_GALLERY) }.onFailure { Snack.show(this, tr("گالری باز نشد", "The gallery didn't open")) }
    }

    @Deprecated("startActivityForResult is what the rest of the app uses")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_GALLERY || resultCode != RESULT_OK || data == null) return
        val picked = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        worker.execute {
            picked.forEach { uri ->
                val file = session.nextPhotoFile()
                if (ScanPhotos.copy(contentResolver, uri, file)) addPage(file, fromGallery = true)
                else main.post { Snack.show(this, tr("یکی از عکس‌ها خوانده نشد", "One of the photos couldn't be read")) }
            }
        }
    }

    /** On the worker: find the page on a fresh photo, record it, and show it on the counter. */
    private fun addPage(file: File, fromGallery: Boolean) {
        val upright = ScanPhotos.loadUpright(file, WORK_SIDE)
        if (upright == null) {
            AppLog.w(TAG, "photo unreadable: ${file.name}")
            file.delete()
            main.post { taking = false; Snack.show(this, tr("عکس خوانده نشد", "The photo couldn't be read")) }
            return
        }
        val small = upright.bitmap
        val onSmall = finder?.find(small)
        val scale = upright.fullWidth.toFloat() / small.width
        val corners = onSmall?.map { PagePoint(it.x * scale, it.y * scale) }
        val page = runCatching { session.addPage(file, corners, fromGallery) }.getOrElse {
            AppLog.e(TAG, "page not recorded", it)
            main.post { taking = false; Snack.show(this, tr("صفحه ذخیره نشد؛ دوباره بگیرید.", "The page wasn't saved; take it again.")) }
            return
        }
        val old = retaking
        if (old != null) {
            // «عکس دوباره»: the new photo is safely recorded, so the old one may go now.
            session.replacePage(old, page)
            main.post {
                setResult(RESULT_OK, Intent().putExtra(RESULT_PAGE, page.name))
                finish()
            }
            return
        }
        val pageThumb = ScanPhotos.thumbnail(small, onSmall, dp(56))
        main.post {
            taking = false
            showCount(pageCount + 1, pageThumb)
        }
    }

    /** Pages of an unfinished scan come back on the counter. */
    private fun restorePages() {
        val pages = session.pages()
        if (pages.isEmpty()) return
        val last = pages.last()
        val upright = ScanPhotos.loadUpright(last.photo, THUMB_SIDE) ?: return
        val scale = upright.bitmap.width.toFloat() / upright.fullWidth
        val pageThumb = ScanPhotos.thumbnail(upright.bitmap, last.corners?.map { PagePoint(it.x * scale, it.y * scale) }, dp(56))
        main.post { showCount(pages.size, pageThumb) }
    }

    private fun showCount(count: Int, preview: Bitmap?) {
        pageCount = count
        if (preview != null) thumb.setImageBitmap(preview)
        badge.text = Dates.persianDigits(count.toString())
        badge.visibility = if (count > 0) View.VISIBLE else View.GONE
        counter.text = if (count == 0) tr("${Dates.persianDigits(0.toString())} صفحه", "${Dates.persianDigits(0.toString())} pages") else tr("${Dates.persianDigits(count.toString())} صفحه · تمام", "${Dates.persianDigits(count.toString())} pages · Done")
        counterBox.alpha = if (count == 0) 0.4f else 1f
    }

    /** «تمام»: on to the edit screen (or back to it, when it sent us for more pages). */
    private fun done() {
        if (pageCount == 0) return
        Monitoring.event("scan_done", mapOf("pages" to pageCount))
        if (adding) setResult(RESULT_OK)
        else startActivity(Intent(this, ScanEditActivity::class.java).putExtra(ScanEditActivity.EXTRA_DIR, session.dir.path))
        finish()
    }

    /** ×: with pages taken, ask first; they are never thrown away without a yes. */
    private fun close() {
        // Sent by the edit screen: its pages are its business; just go back.
        if (adding || retaking != null) { setResult(RESULT_OK); finish(); return }
        if (pageCount == 0) { session.discard(); finish(); return }
        MirzaDialog.show(this, tr("${Dates.persianDigits(pageCount.toString())} صفحه دور ریخته شود؟", "Discard ${Dates.persianDigits(pageCount.toString())} pages?"), tr("اگر نگه دارید، دفعه‌ی بعد که «اسکن سند» را بزنید برمی‌گردند.", "If you keep them, they come back the next time you tap “Scan document”."), listOf(
            DialogButton(tr("دور ریختن", "Discard"), DialogButton.Style.DANGER) {
                Monitoring.event("scan_discard", mapOf("pages" to pageCount))
                worker.execute { session.discard() }
                finish()
            },
            DialogButton(tr("نگه داشتن", "Keep")) { finish() },
        ))
    }

    // ---- Permission ----------------------------------------------------------------------------------

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) { startCamera(); return }
        hint.text = tr("برای اسکن، اجازه‌ی دوربین لازم است. اینجا را بزنید.", "Scanning needs camera access. Tap here.")
        hint.setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
        }
    }

    // ---- Speed, for the real-phone measurement (plan §5.12: the box must move ≥ 15 times a second) ----

    private var lastReport = SystemClock.elapsedRealtime()

    private fun reportSpeed(final: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!final && now - lastReport < REPORT_EVERY_MS) return
        lastReport = now
        val summary = live.takeSummary() ?: return
        AppLog.d(TAG, "live box: ${summary.frames} frames, median ${summary.medianMs} ms, slowest tenth ${summary.p90Ms} ms")
        if (final) Monitoring.event("scan_speed", mapOf("frames" to summary.frames, "median_ms" to summary.medianMs, "p90_ms" to summary.p90Ms))
    }

    // ---- Layout --------------------------------------------------------------------------------------

    private fun buildUi(): View = FrameLayout(this).apply {
        layoutDirection = appLayoutDirection
        setBackgroundColor(CAMERA_BLACK)
        val barHeight = dp(140)

        preview = PreviewView(this@ScanActivity).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        addView(preview, FrameLayout.LayoutParams(MATCH, MATCH).apply { bottomMargin = barHeight })
        pageBox = PageOverlayView(this@ScanActivity)
        addView(pageBox, FrameLayout.LayoutParams(MATCH, MATCH).apply { bottomMargin = barHeight })

        // Top: close and the light.
        addView(LinearLayout(this@ScanActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), 0)
            addView(roundIcon(Icon.CLOSE, tr("بستن", "Close")) { close() })
            addView(View(this@ScanActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(autoSwitch())
            addView(View(this@ScanActivity), LinearLayout.LayoutParams(0, 1, 1f))
            torchButton = roundIcon(Icon.FLASH, tr("روشن کردن چراغ", "Turn on the flash")) { toggleTorch() }.apply { visibility = View.INVISIBLE }
            addView(torchButton)
        }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        hint = TextView(this@ScanActivity).apply {
            text = ScanHints.FIND
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(Color.WHITE)
            background = UiStyle.rect(MirzaTokens.alpha(0xFF0F172A.toInt(), 0.72f), dp(16))
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        addView(hint, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(72) })

        // Bottom: gallery, shutter, page counter.
        addView(LinearLayout(this@ScanActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CAMERA_BLACK)
            setPadding(dp(24), 0, dp(24), 0)
            addView(sideButton(Icon.GALLERY, tr("گالری", "Gallery")) { pickFromGallery() }, LinearLayout.LayoutParams(dp(80), WRAP))
            addView(View(this@ScanActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(shutterButton(), LinearLayout.LayoutParams(dp(72), dp(72)))
            addView(View(this@ScanActivity), LinearLayout.LayoutParams(0, 1, 1f))
            // Retaking one page has nothing to count.
            addView(pageCounter().apply { if (retaking != null) visibility = View.INVISIBLE }, LinearLayout.LayoutParams(dp(80), WRAP))
        }, FrameLayout.LayoutParams(MATCH, barHeight, Gravity.BOTTOM))
        showCount(0, null)
        // Android draws apps under the status and navigation bars: keep the buttons clear of them.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
    }

    /** White ring with a white disc: the photo button. White, because red means recording. */
    private fun shutterButton() = ShutterView(this).apply {
        shutter = this
        setOnClickListener { takePhoto() }
    }

    /** «خودکار | دستی», light on the dark camera like the design. */
    private fun autoSwitch() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = UiStyle.rect(MirzaTokens.alpha(0xFF0F172A.toInt(), 0.6f), dp(MirzaTokens.Radius.SHAPE))
        val options = listOf(tr("خودکار", "Auto") to true, tr("دستی", "Manual") to false)
        val views = options.map { (label, on) ->
            TextView(this@ScanActivity).apply {
                text = label
                applyType(MirzaTokens.Type.caption)
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                isClickable = true
            }
        }
        fun paint() = views.forEachIndexed { i, v ->
            val chosen = options[i].second == autoOn
            v.setTextColor(if (chosen) 0xFF1E293B.toInt() else 0xFFCBD5E1.toInt())
            v.background = if (chosen) UiStyle.rect(Color.WHITE, dp(MirzaTokens.Radius.SHAPE)) else null
        }
        views.forEachIndexed { i, v ->
            v.setOnClickListener { setAuto(options[i].second); paint() }
            addView(v, LinearLayout.LayoutParams(WRAP, dp(32)))
        }
        paint()
    }

    private fun pageCounter() = LinearLayout(this).apply {
        counterBox = this
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        contentDescription = tr("تمام", "Done")
        setOnClickListener { done() }
        addView(FrameLayout(this@ScanActivity).apply {
            thumb = ImageView(this@ScanActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = UiStyle.rect(0xFF334155.toInt(), dp(6), Color.WHITE, dp(2))
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            addView(thumb, FrameLayout.LayoutParams(dp(48), dp(60), Gravity.CENTER))
            badge = TextView(this@ScanActivity).apply {
                applyType(MirzaTokens.Type.caption)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = UiStyle.rect(MirzaTokens.primary.main, dp(11))
                minWidth = dp(22)
            }
            addView(badge, FrameLayout.LayoutParams(WRAP, dp(22), Gravity.TOP or Gravity.START))
        }, LinearLayout.LayoutParams(dp(64), dp(68)))
        counter = TextView(this@ScanActivity).apply {
            applyType(MirzaTokens.Type.caption)
            setTextColor(0xFFCBD5E1.toInt())
            gravity = Gravity.CENTER
            maxLines = 1
        }
        addView(counter, LinearLayout.LayoutParams(WRAP, WRAP))
    }

    private fun sideButton(icon: Icon, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        contentDescription = label
        setOnClickListener { onClick() }
        addView(IconView(this@ScanActivity, icon, Color.WHITE).apply { isClickable = false }, LinearLayout.LayoutParams(dp(28), dp(28)))
        addView(TextView(this@ScanActivity).apply {
            text = label
            gravity = Gravity.CENTER
            applyType(MirzaTokens.Type.caption)
            setTextColor(0xFFCBD5E1.toInt())
        })
    }

    private fun roundIcon(icon: Icon, description: String, onClick: () -> Unit) = IconView(this, icon, Color.WHITE).apply {
        contentDescription = description
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = UiStyle.rect(MirzaTokens.alpha(0xFF0F172A.toInt(), 0.6f), dp(20))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
    }

    /** Mean brightness 0..255 from a sparse grid of pixels: enough to say "too dark". */
    private fun meanBrightness(bitmap: Bitmap): Int {
        var sum = 0L
        var n = 0
        for (gy in 1..15) for (gx in 1..15) {
            val c = bitmap.getPixel(bitmap.width * gx / 16, bitmap.height * gy / 16)
            sum += (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
            n++
        }
        return (sum / n).toInt()
    }

    companion object {
        const val EXTRA_DIR = "dir"
        const val EXTRA_ADD = "add"
        const val EXTRA_RETAKE = "retake"
        const val RESULT_PAGE = "page"
        private const val PREF_AUTO = "auto"
        private val HOLD_STILL: String get() = tr("ثابت نگه دارید…", "Hold still…")
        private const val TAG = "scan"
        private const val REQ_CAMERA = 51
        private const val REQ_GALLERY = 52
        private const val CAMERA_BLACK = 0xFF0B1220.toInt()
        private const val HIDE_AFTER_MISSES = 3
        private const val REPORT_EVERY_MS = 10_000L
        /** Photos are searched at this long side; the corners are then scaled to the full photo. */
        private const val WORK_SIDE = 1600
        private const val THUMB_SIDE = 400
    }
}

/** Times of the live page search, summed up now and then for the log. */
class LiveStats {
    class Summary(val frames: Int, val medianMs: Long, val p90Ms: Long)

    private val times = ArrayList<Long>()

    @Synchronized fun add(ms: Long) { times += ms }

    /** The summary since the last call, or null when no frame came. */
    @Synchronized fun takeSummary(): Summary? {
        if (times.isEmpty()) return null
        val sorted = times.sorted()
        times.clear()
        return Summary(sorted.size, sorted[sorted.size / 2], sorted[(sorted.size * 9) / 10])
    }
}

package app.getmirza.qalam

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TablePlugin
import java.util.concurrent.Executors

/**
 * One output of a recording (minutes, booklet, translation), read from the recording's text file and shown as
 * formatted text, with copy, share, «از نو» (make it again) and delete. It only reads; making is [FileOutputs].
 */
class OutputActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var appliedDark = true
    /** The recording or source this output belongs to, once loaded. */
    private var fileId: Long? = null
    private var key = ""
    private var label = ""
    private var content = ""

    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView

    private val markwon by lazy {
        Markwon.builder(this)
            .usePlugin(TablePlugin.create(this))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
                    // Headings a little larger than the text, not poster-sized, and no line under them.
                    builder.headingBreakHeight(0).headingTextSizeMultipliers(floatArrayOf(1.3f, 1.18f, 1.08f, 1f, 1f, 1f))
                }
            }).build()
    }

    private val changed: () -> Unit = { main.post { if (!isDestroyed) load() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        key = intent.getStringExtra(EXTRA_KEY).orEmpty()
        label = OutputRequest.fromKey(key)?.label ?: ""
        setContentView(buildUi())
        FileOutputs.get(this).addListener(changed)
        load()
        Monitoring.screen("output")
    }

    override fun onDestroy() {
        FileOutputs.get(this).removeListener(changed)
        io.shutdown()
        super.onDestroy()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(MirzaTokens.background)
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    top = b.top; bottom = b.bottom
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
                }
                v.setPadding(dp(8), top, dp(8), bottom)
                insets
            }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, "بازگشت") { finish() })
        titleView = text(label, MirzaTokens.Type.subtitle1).singleLine()
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconButton(Icon.COPY, "کپی") { copy() })
        bar.addView(iconButton(Icon.SHARE, "اشتراک") { share() })
        bar.addView(iconButton(Icon.MORE, "گزینه‌های بیشتر") { menu() })
        root.addView(bar)
        bodyView = text("", MirzaTokens.Type.body1).apply {
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(8), dp(8), dp(8), dp(24))
        }
        root.addView(ScrollView(this).apply { addView(bodyView) }, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return root
    }

    private fun load() {
        val id = intent.getLongExtra(EXTRA_ID, -1)
        io.execute {
            // The file is a recording or a link/document; its name comes from whichever it is.
            val recording = RecordingLibrary(this).get(id)
            val name = recording?.let { FileMeta.title(it.name, Prefs(this).usesJalali(), madeSec = it.createdSec) }
                ?: Sources.get(this).get(id)?.title
            val uri = FileOutputs.get(this).textUri(id)
            val doc = uri?.let { TextFiles.read(this, it) }
            val output = doc?.let { TranscriptDoc.outputs(it).firstOrNull { o -> o.key == key } }
            val remaking = FileOutputs.get(this).pending(id).any { it.key == key && it.error == null }
            main.post {
                if (isDestroyed) return@post
                if (name == null || output == null) {
                    if (!remaking) { Snack.show(this, "این خروجی پیدا نشد"); finish() }
                    return@post
                }
                fileId = id
                label = output.label
                content = output.markdown
                titleView.text = "${output.label} · $name"
                // Only the drawing is mirrored; copy and share keep the text as written.
                markwon.setMarkdown(bodyView, RtlTables.mirror(content))
                if (remaking) Snack.show(this, "نسخهٔ تازه در حال ساختن است")
            }
        }
    }

    private fun copy() {
        if (content.isBlank()) return
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, content))
        Snack.show(this, "کپی شد")
    }

    private fun share() {
        if (content.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, content)
            .putExtra(Intent.EXTRA_SUBJECT, titleView.text.toString())
        startActivity(Intent.createChooser(send, "اشتراک $label"))
    }

    private fun menu() {
        val it = fileId ?: return
        val request = OutputRequest.fromKey(key) ?: return
        MirzaSheet.show(this, label, listOf(
            SheetItem(Icon.REFRESH, "از نو بساز", "نسخهٔ تازه جای این می‌نشیند؛ از اعتبارتان کم می‌شود") {
                FileOutputs.get(this).request(it, request, fresh = true)
                Snack.show(this, "نسخهٔ تازه در حال ساختن است؛ می‌توانید صفحه را ببندید.")
            },
            SheetItem(Icon.TRASH, "حذف این خروجی", danger = true) { confirmDelete(it) },
        ))
    }

    private fun confirmDelete(it: Long) {
        MirzaDialog.show(this, "حذف «$label»؟", "فقط همین خروجی پاک می‌شود؛ خود فایل و متنش می‌مانند.", listOf(
            DialogButton("لغو"),
            DialogButton("حذف", DialogButton.Style.DANGER) {
                io.execute {
                    val ok = runCatching {
                        val uri = FileOutputs.get(this).textUri(it) ?: error("no text file")
                        TextFiles.update(this, uri) { doc -> TranscriptDoc.withoutOutput(doc, key) }
                    }.isSuccess
                    Monitoring.event("output_delete", mapOf("ok" to ok))
                    main.post {
                        if (isDestroyed) return@post
                        if (ok) finish() else Snack.show(this, "حذف نشد؛ دوباره امتحان کنید.")
                    }
                }
            },
        ))
    }

    companion object {
        private const val EXTRA_ID = "recording_id"
        private const val EXTRA_KEY = "output_key"

        fun intent(context: Context, id: Long, key: String): Intent =
            Intent(context, OutputActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_KEY, key)
    }
}

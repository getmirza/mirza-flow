package app.getmirza.qalam

import android.app.Activity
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TablePlugin
import java.util.concurrent.Executors

/**
 * The page of a link or a document the user added: its title and where it came from, how its reading stands, then —
 * once the text is there — the summary, «پردازش» with its outputs (the same as a meeting's), and the text itself.
 */
class SourceActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var appliedDark = true
    private val sources by lazy { Sources.get(this) }
    private var source: SourceItem? = null
    private var body = ""
    private var summary: String? = null
    private var summaryOpen = false

    private lateinit var titleView: TextView
    private lateinit var originView: TextView
    private lateinit var stateBox: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var stateProgress: ProgressBar
    private lateinit var stateAction: TextView
    private lateinit var summaryCard: LinearLayout
    private lateinit var summaryView: TextView
    private lateinit var summaryToggle: TextView
    private lateinit var panel: OutputsPanel
    private lateinit var bodyView: TextView

    private val markwon by lazy {
        Markwon.builder(this)
            .usePlugin(TablePlugin.create(this))
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureTheme(builder: MarkwonTheme.Builder) {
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
        setContentView(buildUi())
        sources.addListener(changed)
        FileOutputs.get(this).addListener(changed)
        load()
        Monitoring.screen("source")
    }

    override fun onDestroy() {
        sources.removeListener(changed)
        FileOutputs.get(this).removeListener(changed)
        io.shutdown()
        super.onDestroy()
    }

    private val id get() = intent.getLongExtra(EXTRA_ID, -1)

    private fun buildUi(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(24))
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, "بازگشت") { finish() })
        titleView = text("", MirzaTokens.Type.subtitle1).singleLine().apply {
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setOnClickListener { askRename() }
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconButton(Icon.SHARE, "اشتراک") { share() })
        bar.addView(iconButton(Icon.MORE, "گزینه‌های بیشتر") { menu() })
        column.addView(bar)
        originView = text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(4), 0, dp(4), dp(8))
            setOnClickListener { source?.url?.let { link -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } } }
        }
        column.addView(originView)

        stateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        stateText = text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
        stateProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; styleMirza() }
        stateAction = textButton("دوباره امتحان کنید") { retry() }
        stateBox.addView(stateText)
        stateBox.addView(stateProgress, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        stateBox.addView(stateAction, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        column.addView(stateBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), dp(MirzaTokens.Radius.CARD))
            setPadding(dp(12), dp(8), dp(4), dp(12))
            visibility = View.GONE
            setOnClickListener { toggleSummary() }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text("خلاصه", MirzaTokens.Type.subtitle2, MirzaTokens.Accent.primary), LinearLayout.LayoutParams(0, WRAP, 1f))
        summaryToggle = textButton("بیشتر") { toggleSummary() }
        head.addView(summaryToggle)
        summaryCard.addView(head)
        summaryView = text("", MirzaTokens.Type.body2).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; setPadding(0, 0, dp(8), 0) }
        summaryCard.addView(summaryView)
        column.addView(summaryCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })

        panel = OutputsPanel(this)
        column.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        bodyView = text("", MirzaTokens.Type.body1).apply {
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        column.addView(card(padV = 16) { addView(bodyView) }, LinearLayout.LayoutParams(MATCH, WRAP))

        return ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(MirzaTokens.background)
            addView(column)
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    top = b.top; bottom = b.bottom
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
                }
                v.setPadding(0, top, 0, bottom)
                insets
            }
        }
    }

    private fun load() {
        io.execute {
            val item = sources.get(id)
            val markdown = item?.mdUri?.let { TextFiles.read(this, Uri.parse(it)) }
            val working = sources.isWorking(id)
            main.post {
                if (isDestroyed) return@post
                if (item == null) { Snack.show(this, "این فایل پیدا نشد"); finish(); return@post }
                source = item
                show(item, markdown, working)
            }
        }
    }

    private fun show(item: SourceItem, markdown: String?, working: Boolean) {
        titleView.text = item.title
        val at = Dates.dayLabel(item.createdSec, Dates.now(), Prefs(this).usesJalali())
        val origin = item.url?.let { SourceLinks.host(it) } ?: item.fileName.orEmpty()
        originView.text = listOf(if (item.kind == SourceKind.LINK) "لینک" else "سند", origin, at).filter { it.isNotBlank() }.joinToString(Dates.SEPARATOR)
        originView.setTextColor(if (item.url != null) MirzaTokens.Accent.primary else MirzaTokens.textSecondary)

        // Where the reading stands, until there is a text.
        stateBox.visibility = if (item.done) View.GONE else View.VISIBLE
        when {
            item.done -> Unit
            item.error != null -> {
                stateText.text = item.error
                stateText.setTextColor(MirzaTokens.Accent.error)
                stateProgress.visibility = View.GONE
                stateAction.visibility = View.VISIBLE
                stateAction.text = if (item.error == LibraryTranscriber.SIGN_IN_ERROR) "ورود" else "دوباره امتحان کنید"
            }
            else -> {
                stateText.text = if (working) "در حال خواندن… می‌توانید صفحه را ببندید؛ متن خودش می‌آید." else "منتظر اینترنت. وقتی وصل شوید، متن خودش می‌آید."
                stateText.setTextColor(MirzaTokens.textSecondary)
                stateProgress.visibility = View.VISIBLE
                stateAction.visibility = View.GONE
            }
        }

        body = markdown?.let { TranscriptDoc.body(it) }.orEmpty()
        summary = markdown?.let { TranscriptDoc.summary(it) }
        panel.update(item.id, markdown)
        renderSummary()
        bodyView.visibility = if (body.isBlank()) View.GONE else View.VISIBLE
        (bodyView.parent as? View)?.visibility = bodyView.visibility
        if (body.isNotBlank()) markwon.setMarkdown(bodyView, RtlTables.mirror(body))
    }

    private fun renderSummary() {
        val text = summary
        val waiting = text == null && panel.summaryPending()
        summaryCard.visibility = if (text != null || waiting) View.VISIBLE else View.GONE
        summaryToggle.visibility = if (text != null) View.VISIBLE else View.GONE
        if (text == null) {
            summaryView.text = "خلاصه در راه است…"
            summaryView.setTextColor(MirzaTokens.textSecondary)
            summaryView.maxLines = 1
            return
        }
        markwon.setMarkdown(summaryView, text)
        summaryView.setTextColor(MirzaTokens.textPrimary)
        summaryView.maxLines = if (summaryOpen) Int.MAX_VALUE else 4
        summaryView.ellipsize = if (summaryOpen) null else android.text.TextUtils.TruncateAt.END
        summaryToggle.text = if (summaryOpen) "کمتر" else "بیشتر"
    }

    private fun toggleSummary() {
        if (summary == null) return
        summaryOpen = !summaryOpen
        renderSummary()
    }

    private fun retry() {
        val item = source ?: return
        if (item.error == LibraryTranscriber.SIGN_IN_ERROR && !MirzaApi(Prefs(this)).auth.isSignedIn) {
            SignIn.start(this, MirzaApi(Prefs(this)))
            return
        }
        io.execute { sources.start(item.id) }
    }

    private fun askRename() {
        val item = source ?: return
        MirzaDialog.askText(this, "تغییر نام", item.title, "ذخیره") { name -> io.execute { sources.rename(item.id, name) } }
    }

    private fun share() {
        val item = source ?: return
        val text = body.ifBlank { item.url.orEmpty() }
        if (text.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, item.title)
        startActivity(Intent.createChooser(send, "اشتراک"))
    }

    private fun menu() {
        val item = source ?: return
        val items = ArrayList<SheetItem>()
        if (item.done) items += SheetItem(Icon.SPARKLES, "پردازش", "صورت‌جلسه، جزوه، ترجمه") { panel.showProcess() }
        items += SheetItem(Icon.RENAME, "تغییر نام") { askRename() }
        item.url?.let { link -> items += SheetItem(Icon.LINK_OUT, "باز کردن لینک") { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } } }
        if (body.isNotBlank()) items += SheetItem(Icon.COPY, "کپی متن") {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(item.title, body))
            Snack.show(this, "متن کپی شد")
        }
        items += SheetItem(Icon.TRASH, "حذف", danger = true) { confirmDelete(item) }
        MirzaSheet.show(this, item.title, items)
    }

    private fun confirmDelete(item: SourceItem) {
        MirzaDialog.show(this, "حذف؟", "«${item.title}» با متن و خروجی‌هایش از گوشی پاک می‌شود.", listOf(
            DialogButton("لغو"),
            DialogButton("حذف", DialogButton.Style.DANGER) {
                io.execute {
                    runCatching { sources.delete(item.id) }
                    main.post { if (!isDestroyed) finish() }
                }
            },
        ))
    }

    companion object {
        private const val EXTRA_ID = "source_id"

        fun intent(context: Context, id: Long): Intent = Intent(context, SourceActivity::class.java).putExtra(EXTRA_ID, id)
    }
}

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
import io.noties.markwon.Markwon
import java.util.concurrent.Executors

/**
 * The page of a link or a document the user added: its title and where it came from, how its reading stands, then —
 * once the text is there — one row of buttons (the summary and other outputs, each on a page of its own, and «+ پردازش»;
 * the same as a meeting's), and the text itself.
 */
class SourceActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var appliedDark = true
    private val sources by lazy { Sources.get(this) }
    private var source: SourceItem? = null
    private var body = ""

    private lateinit var titleView: TextView
    private lateinit var originView: TextView
    private lateinit var originalRow: TextView
    private lateinit var stateBox: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var stateProgress: ProgressBar
    private lateinit var stateAction: TextView
    private lateinit var stateOffer: TextView
    private lateinit var panel: OutputsPanel
    private lateinit var bodyView: TextView

    private val markwon by lazy {
        ReadingMarkdown.create(this)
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
        OcrModel.listen(changed)
        FileOutputs.get(this).addListener(changed)
        load()
        Monitoring.screen("source")
    }

    override fun onDestroy() {
        sources.removeListener(changed)
        OcrModel.unlisten(changed)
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
        bar.addView(iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { finish() })
        titleView = text("", MirzaTokens.Type.subtitle1).singleLine().apply {
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setOnClickListener { askRename() }
        }
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        bar.addView(iconButton(Icon.SHARE, tr("اشتراک", "Share")) { share() })
        bar.addView(iconButton(Icon.MORE, tr("گزینه‌های بیشتر", "More options")) { menu() })
        column.addView(bar)
        originView = text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(4), 0, dp(4), dp(8))
            setOnClickListener { source?.url?.let { link -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } } }
        }
        column.addView(originView)
        originalRow = OriginalFile.row(this).apply { setPadding(dp(4), 0, dp(4), dp(8)) }
        column.addView(originalRow)

        stateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(MirzaTokens.paper, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        stateText = text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
        stateProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true; styleMirza() }
        stateAction = textButton(tr("دوباره امتحان کنید", "Try again")) { retry() }
        stateOffer = textButton("") { OcrModel.download(this) }
        stateBox.addView(stateText)
        stateBox.addView(stateProgress, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        stateBox.addView(stateAction, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        stateBox.addView(stateOffer, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        column.addView(stateBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        panel = OutputsPanel(this)
        panel.onNewTitle = { name -> source?.let { io.execute { sources.rename(it.id, name) } } }
        column.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        bodyView = text("", MirzaTokens.Type.body1).apply {
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        column.addView(card(padV = 16) { addView(bodyView) }, LinearLayout.LayoutParams(MATCH, WRAP))

        // The whole page scrolls (the text is at its end), so a long text gets the fast-scroll thumb here too.
        return FastScrollThumb.wrap(ScrollView(this).apply {
            layoutDirection = appLayoutDirection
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
        })
    }

    private fun load() {
        io.execute {
            val item = sources.get(id)
            val markdown = item?.mdUri?.let { TextFiles.read(this, Uri.parse(it)) }
            val working = sources.isWorking(id)
            main.post {
                if (isDestroyed) return@post
                if (item == null) { Snack.show(this, tr("این فایل پیدا نشد", "This file was not found")); finish(); return@post }
                source = item
                show(item, markdown, working)
            }
        }
    }

    private fun show(item: SourceItem, markdown: String?, working: Boolean) {
        titleView.text = item.title
        val at = Dates.dayLabel(item.createdSec, Dates.now(), Prefs(this).usesJalali())
        val origin = item.url?.let { SourceLinks.host(it) } ?: item.fileName.orEmpty()
        originView.text = listOf(if (item.kind == SourceKind.LINK) tr("لینک", "Link") else tr("سند", "Document"), origin, at).filter { it.isNotBlank() }.joinToString(Dates.SEPARATOR)
        originView.setTextColor(if (item.url != null) MirzaTokens.Accent.primary else MirzaTokens.textSecondary)
        OriginalFile.bind(originalRow, OriginalFile.sourceLabel(item)) {
            MirzaSheet.show(this, tr("فایل اصلی", "Original file"), OriginalFile.sourceItems(this, item))
        }

        // Where the reading stands, until there is a text.
        stateBox.visibility = if (item.done) View.GONE else View.VISIBLE
        when {
            item.done -> Unit
            item.error != null -> {
                stateText.text = item.error
                stateText.setTextColor(MirzaTokens.Accent.error)
                stateProgress.visibility = View.GONE
                stateAction.visibility = View.VISIBLE
                stateAction.text = if (needsSignIn(item)) tr("ورود", "Sign in") else tr("دوباره امتحان کنید", "Try again")
            }
            else -> {
                val page = sources.phoneReading(item.id)
                stateText.text = if (page != null) Dates.persianDigits(tr("در حال خواندن روی همین گوشی، صفحه‌ی ${page.first} از ${page.second}", "Reading on this phone, page ${page.first} of ${page.second}"))
                else if (working) tr("در حال خواندن… می‌توانید صفحه را ببندید؛ متن خودش می‌آید.", "Reading… You can close this page; the text will arrive by itself.") else tr("منتظر اینترنت. وقتی وصل شوید، متن خودش می‌آید.", "Waiting for internet. The text will arrive once you are connected.")
                stateText.setTextColor(MirzaTokens.textSecondary)
                stateProgress.visibility = View.VISIBLE
                stateAction.visibility = View.GONE
            }
        }

        offerPhoneReading(item, working)

        body = markdown?.let { TranscriptDoc.body(it) }.orEmpty()
        panel.update(item.id, markdown)
        bodyView.visibility = if (body.isBlank()) View.GONE else View.VISIBLE
        (bodyView.parent as? View)?.visibility = bodyView.visibility
        if (body.isNotBlank()) markwon.setMarkdown(bodyView, RtlTables.mirror(body))
    }

    private fun retry() {
        val item = source ?: return
        if (needsSignIn(item)) {
            SignIn.start(this, MirzaApi(Prefs(this)))
            return
        }
        io.execute { sources.start(item.id) }
    }

    /** Stopped for want of an account, and the phone cannot read it by itself. */
    private fun needsSignIn(item: SourceItem) = FileStates.isSignInError(item.error) && !MirzaApi(Prefs(this)).auth.isSignedIn &&
        !(sources.isPhoneReadable(item) && OcrModel.isReady(this))

    /** A picture or PDF that cannot go to the server now, and the model is not here yet: offer it. */
    private fun offerPhoneReading(item: SourceItem, working: Boolean) {
        val busy = OcrModel.state
        val stuck = !MirzaApi(Prefs(this)).auth.isSignedIn || !OcrPages.isOnline(this)
        val offer = !working && stuck && sources.isPhoneReadable(item) && OcrModel.isSupported() && !OcrModel.isReady(this)
        stateOffer.visibility = if (offer) View.VISIBLE else View.GONE
        if (!offer) return
        stateOffer.isEnabled = busy == null
        stateOffer.text = Dates.persianDigits(
            if (busy != null) tr("در حال دانلود: ${(busy.fraction * 100).toInt()}٪", "Downloading: ${(busy.fraction * 100).toInt()}%")
            else tr("خواندن روی گوشی: دانلود رایگان (${OcrModel.megabytes} مگابایت)", "Read on this phone: free download (${OcrModel.megabytes} MB)"),
        )
        OcrModel.error?.let { stateText.text = it }
        // Waiting for internet only: the spinner would suggest something is moving.
        if (busy == null && item.error == null) stateProgress.visibility = View.GONE
    }

    private fun askRename() {
        val item = source ?: return
        MirzaDialog.askText(this, tr("تغییر نام", "Rename"), item.title, tr("ذخیره", "Save")) { name -> io.execute { sources.rename(item.id, name) } }
    }

    /** The text as text, PDF, picture or audio, then the original file (the scan's PDF and page photos). */
    private fun share() {
        val item = source ?: return
        TextExport(this).sheet(item.title, body.ifBlank { item.url.orEmpty() }, OriginalFile.sourceItems(this, item))
    }

    private fun menu() {
        val item = source ?: return
        val items = ArrayList<SheetItem>()
        if (item.done) items += SheetItem(Icon.SPARKLES, tr("پردازش", "Process"), tr("صورت‌جلسه، جزوه، ترجمه", "Minutes, study notes, translation")) { panel.showProcess() }
        items += SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) { askRename() }
        item.url?.let { link -> items += SheetItem(Icon.LINK_OUT, tr("باز کردن لینک", "Open link")) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } } }
        item.pdfUri?.let { pdf ->
            val uri = Uri.parse(pdf)
            items += SheetItem(Icon.TEXT, tr("باز کردن PDF", "Open PDF")) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                    .onFailure { Snack.show(this, tr("برنامه‌ای برای باز کردن PDF پیدا نشد", "No app found to open the PDF")) }
            }
            items += SheetItem(Icon.SHARE, tr("اشتراک PDF", "Share PDF")) {
                val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, tr("اشتراک PDF", "Share PDF")))
            }
        }
        if (body.isNotBlank()) items += SheetItem(Icon.COPY, tr("کپی همهٔ متن", "Copy the whole text")) {
            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(item.title, body))
            Snack.show(this, tr("همهٔ متن کپی شد", "The whole text was copied"))
        }
        items += SheetItem(Icon.TRASH, tr("حذف", "Delete"), danger = true) { confirmDelete(item) }
        MirzaSheet.show(this, item.title, items)
    }

    private fun confirmDelete(item: SourceItem) {
        val what = if (item.pdfUri != null) tr("با PDF، عکس صفحه‌ها، متن و خروجی‌هایش", "with its PDF, page photos, text and outputs") else tr("با متن و خروجی‌هایش", "with its text and outputs")
        MirzaDialog.show(this, tr("حذف؟", "Delete?"), tr("«${item.title}» $what از گوشی پاک می‌شود.", "“${item.title}” $what will be removed from the phone."), listOf(
            DialogButton(tr("لغو", "Cancel")),
            DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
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

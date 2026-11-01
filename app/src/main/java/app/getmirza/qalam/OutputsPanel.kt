package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * Under a file's summary: the «پردازش» button (full width and filled, so it is seen — a small text link was missed),
 * then one row per output: ready ones open, ones being made say so, stopped ones say why. Used by the meeting page and
 * the page of a link or document, so both behave the same. The page tells it what the file has ([update]) and draws
 * it again when something changes ([render]).
 */
class OutputsPanel(private val activity: Activity) {
    private val outputs = FileOutputs.get(activity)
    private val api = MirzaApi(Prefs(activity))

    private var id: Long? = null
    private var saved: List<TranscriptDoc.Output> = emptyList()
    private var summary: String? = null
    private var body = ""
    private var hasTextFile = false
    private var withNotes = false
    private var hidden = false

    private val processButton: TextView = activity.primaryButton("پردازش: صورت‌جلسه، جزوه، ترجمه", Icon.SPARKLES) { showProcess() }.apply {
        minHeight = activity.dp(48)
        visibility = View.GONE
        contentDescription = "پردازش"
    }
    private val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }

    val view: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(processButton, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(rows, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    /**
     * What the file has now. [markdown]: its text file (null while there is none); [withNotes]: the user's marks and
     * notes go along (recordings); [hidden]: while the text is being edited.
     */
    fun update(id: Long, markdown: String?, withNotes: Boolean = false, hidden: Boolean = false) {
        this.id = id
        this.hasTextFile = markdown != null
        this.saved = markdown?.let { TranscriptDoc.outputs(it) }.orEmpty()
        this.summary = markdown?.let { TranscriptDoc.summary(it) }
        this.body = markdown?.let { TranscriptDoc.body(it) }.orEmpty()
        this.withNotes = withNotes
        this.hidden = hidden
        render()
    }

    fun setHidden(hidden: Boolean) {
        this.hidden = hidden
        render()
    }

    /** Opens the «پردازش» sheet (also from a page's «⋯» menu). */
    fun showProcess() {
        if (body.isBlank() || !hasTextFile) return Snack.show(activity, "اول باید متن این فایل بیاید")
        val items = ArrayList<SheetItem>()
        if (summary == null) items += requestItem(OutputRequest(OutputKind.SUMMARY), "چند جملهٔ اصلی، بالای متن")
        items += requestItem(OutputRequest(OutputKind.MINUTES), "تصمیم‌ها، کارها و مسئول هرکدام")
        items += requestItem(OutputRequest(OutputKind.BOOKLET), "مرتب و درس‌وار، با تیتر و فهرست")
        items += SheetItem(Icon.TRANSLATE, "ترجمه", "زبانش را انتخاب می‌کنید") { askTranslate() }
        MirzaSheet.show(
            activity, "پردازش", items,
            subtitle = "متن" + (if (withNotes) "، با نشانه‌ها و یادداشت‌هایتان،" else "") + " به سرور میرزا فرستاده می‌شود و از اعتبارتان کم می‌شود.",
        )
    }

    fun render() {
        val id = id
        processButton.visibility = if (id != null && hasTextFile && body.isNotBlank() && !hidden) View.VISIBLE else View.GONE
        rows.removeAllViews()
        if (id == null || hidden) { rows.visibility = View.GONE; return }
        val pending = outputs.pending(id).associateBy { p -> p.key }
        val list = ArrayList<View>()
        saved.forEach { out ->
            val again = pending[out.key]
            val status = when {
                again == null -> null
                again.error != null -> again.error
                else -> "در حال ساختن دوباره…"
            }
            list += row(OutputRequest.fromKey(out.key)?.kind?.icon ?: Icon.TEXT, out.label, status, again?.error != null, onClose = null) { open(out.key) }
        }
        pending.values.filter { p -> saved.none { s -> s.key == p.key } }.forEach { p ->
            val request = OutputRequest.fromKey(p.key) ?: return@forEach
            // A summary in the making shows in the summary card, not here.
            if (request.kind == OutputKind.SUMMARY && p.error == null) return@forEach
            if (p.error == null) {
                val status = if (outputs.isWorking(id, p.key)) "در حال نوشتن…" else "منتظر اینترنت…"
                list += row(request.kind.icon, request.label, status, failed = false, onClose = null) {
                    Snack.show(activity, "«${request.label}» در حال ساختن است؛ می‌توانید صفحه را ببندید.")
                }
            } else {
                list += row(request.kind.icon, request.label, p.error.trimEnd('.', ' ') + " · دوباره بزنید", failed = true, onClose = { outputs.dismiss(id, p.key) }) { make(request) }
            }
        }
        list.forEachIndexed { n, r -> rows.addView(r, LinearLayout.LayoutParams(MATCH, WRAP).apply { if (n > 0) topMargin = activity.dp(6) }) }
        rows.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
    }

    /** True while a summary for this file is being made (the summary card says «خلاصه در راه است…»). */
    fun summaryPending(): Boolean = id?.let { outputs.pending(it).any { p -> p.key == OutputKind.SUMMARY.id && p.error == null } } == true

    private fun row(icon: Icon, title: String, status: String?, failed: Boolean, onClose: (() -> Unit)?, onClick: () -> Unit): View {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(48)
            isClickable = true
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), activity.dp(MirzaTokens.Radius.SHAPE))
            setPadding(activity.dp(12), activity.dp(4), activity.dp(4), activity.dp(4))
            contentDescription = title
            setOnClickListener { onClick() }
        }
        row.addView(IconView(activity, icon, MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(12) })
        val words = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        words.addView(TextView(activity).apply { text = title; applyType(MirzaTokens.Type.subtitle2); setTextColor(MirzaTokens.textPrimary); maxLines = 1 })
        if (status != null) words.addView(TextView(activity).apply {
            text = status; applyType(MirzaTokens.Type.caption); setTextColor(if (failed) MirzaTokens.Accent.error else MirzaTokens.textSecondary); maxLines = 2
        })
        row.addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (onClose != null) row.addView(activity.iconButton(Icon.CLOSE, "بستن", MirzaTokens.textSecondary) { onClose() })
        else row.addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(8) })
        return row
    }

    private fun askTranslate() {
        val items = TargetLanguage.offeredFor(body).map { target -> requestItem(OutputRequest(OutputKind.TRANSLATE, target), null, Icon.TRANSLATE) }
        MirzaSheet.show(activity, "ترجمه به", items)
    }

    /** A sheet row for [request]: a ready one opens, one being made says so, otherwise it is made. */
    private fun requestItem(request: OutputRequest, hint: String?, icon: Icon = request.kind.icon): SheetItem {
        val id = id
        val busy = id != null && outputs.pending(id).any { p -> p.key == request.key && p.error == null }
        val ready = saved.any { o -> o.key == request.key }
        val title = if (request.kind == OutputKind.TRANSLATE) request.target?.label ?: request.label else request.label
        return SheetItem(icon, title, when { busy -> "در حال ساختن…"; ready -> "آماده است؛ باز می‌شود"; else -> hint }) {
            when {
                busy -> Snack.show(activity, "«${request.label}» در حال ساختن است")
                ready -> open(request.key)
                else -> make(request)
            }
        }
    }

    private fun make(request: OutputRequest) {
        val id = id ?: return
        if (!api.auth.isSignedIn) return Snack.show(activity, "برای ساختن «${request.label}» وارد حساب میرزا شوید.")
        outputs.request(id, request)
        render()
        Snack.show(activity, "«${request.label}» در حال ساختن است؛ می‌توانید صفحه را ببندید.")
    }

    private fun open(key: String) {
        val id = id ?: return
        activity.startActivity(OutputActivity.intent(activity, id, key))
    }
}

package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * One row of buttons above a file's text: «خلاصه», then each output (صورت‌جلسه، جزوه، ترجمه…), then «+ پردازش».
 * A ready one opens on its own full page ([OutputActivity]: read, edit, share); one being made says «…»; one that
 * stopped is red and a tap says why and offers to try again. The row scrolls sideways when there are many, so the
 * page itself stays quiet: the text of the meeting starts right under it.
 *
 * Used by the meeting page and the page of a link or document, so both behave the same. The page tells it what the
 * file has ([update]) and draws it again when something changes ([render]).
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
    private var summaryComing = false

    private val chips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    /** «+ پردازش» stays at the end of the row, outside the part that scrolls, so it is never pushed off screen. */
    private val processChip: TextView = chip(Icon.SPARKLES, "+ پردازش", Style.ACTION) { showProcess() }.apply {
        contentDescription = "پردازش: صورت‌جلسه، جزوه، ترجمه"
    }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        visibility = View.GONE
        addView(HorizontalScrollView(activity).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(processChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, activity.dp(40)).apply { marginStart = activity.dp(8) })
    }

    /**
     * What the file has now. [markdown]: its text file (null while there is none); [withNotes]: the user's marks and
     * notes go along (recordings); [hidden]: while the text is being edited; [summaryComing]: the automatic summary
     * is on its way (it is not one the user asked for, so [FileOutputs] does not know it).
     */
    fun update(id: Long, markdown: String?, withNotes: Boolean = false, hidden: Boolean = false, summaryComing: Boolean = false) {
        this.id = id
        this.summaryComing = summaryComing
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
        if (summary == null) items += requestItem(OutputRequest(OutputKind.SUMMARY), "چند جملهٔ اصلی")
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
        chips.removeAllViews()
        if (id == null || hidden || !hasTextFile || body.isBlank()) { view.visibility = View.GONE; return }
        val pending = outputs.pending(id).associateBy { p -> p.key }

        // The summary first: it is the one most people want.
        val summaryJob = pending[OutputKind.SUMMARY.id]
        when {
            summary != null -> add(ready(OutputKind.SUMMARY.icon, OutputKind.SUMMARY.label, again = summaryJob) { open(OutputKind.SUMMARY.id) })
            summaryJob != null -> add(waitingOrFailed(OutputRequest(OutputKind.SUMMARY), summaryJob, id))
            summaryComing -> add(chip(OutputKind.SUMMARY.icon, "${OutputKind.SUMMARY.label}…", Style.WORKING) {
                Snack.show(activity, "خلاصه در راه است؛ می‌توانید صفحه را ببندید.")
            })
        }
        saved.forEach { out ->
            add(ready(OutputRequest.fromKey(out.key)?.kind?.icon ?: Icon.TEXT, out.label, again = pending[out.key]) { open(out.key) })
        }
        pending.values
            .filter { p -> p.key != OutputKind.SUMMARY.id && saved.none { s -> s.key == p.key } }
            .forEach { p -> OutputRequest.fromKey(p.key)?.let { add(waitingOrFailed(it, p, id)) } }
        view.visibility = View.VISIBLE
    }

    /** True while a summary for this file is being made. */
    fun summaryPending(): Boolean = id?.let { outputs.pending(it).any { p -> p.key == OutputKind.SUMMARY.id && p.error == null } } == true

    // ---- The buttons --------------------------------------------------------------------------------

    private enum class Style { READY, WORKING, FAILED, ACTION }

    private fun add(chip: View) {
        chips.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, activity.dp(40)).apply {
            if (chips.childCount > 0) marginStart = activity.dp(8)
        })
    }

    /** A ready output; while a new version of it is made the label says so, and a failed new version is red. */
    private fun ready(icon: Icon, label: String, again: PendingOutput?, onClick: () -> Unit): View = when {
        again == null -> chip(icon, label, Style.READY, onClick)
        again.error != null -> chip(icon, label, Style.FAILED, onClick)
        else -> chip(icon, "$label…", Style.WORKING, onClick)
    }

    private fun waitingOrFailed(request: OutputRequest, p: PendingOutput, id: Long): View {
        if (p.error == null) {
            val words = if (outputs.isWorking(id, p.key)) "در حال نوشتن" else "منتظر اینترنت"
            return chip(request.kind.icon, "${request.label}…", Style.WORKING) {
                Snack.show(activity, "«${request.label}» $words است؛ می‌توانید صفحه را ببندید.")
            }
        }
        return chip(request.kind.icon, request.label, Style.FAILED) {
            MirzaDialog.show(activity, "«${request.label}» ساخته نشد", p.error, listOf(
                DialogButton("کنار گذاشتن") { outputs.dismiss(id, p.key); render() },
                DialogButton("دوباره", DialogButton.Style.PRIMARY) { make(request) },
            ))
        }
    }

    private fun chip(icon: Icon, label: String, style: Style, onClick: () -> Unit): TextView {
        val (fill, ink) = when (style) {
            Style.READY -> MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG) to MirzaTokens.Accent.primary
            Style.WORKING -> MirzaTokens.neutral to MirzaTokens.textSecondary
            Style.FAILED -> MirzaTokens.alpha(MirzaTokens.error.main, MirzaTokens.SOFT_BG) to MirzaTokens.Accent.error
            Style.ACTION -> MirzaTokens.neutral to MirzaTokens.textPrimary
        }
        return TextView(activity).apply {
            text = label
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(ink)
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(activity.dp(14), 0, activity.dp(14), 0)
            background = UiStyle.rect(fill, activity.dp(20))
            startIcon(icon, ink, 18)
            compoundDrawablePadding = activity.dp(6)
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    // ---- Making ---------------------------------------------------------------------------------------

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

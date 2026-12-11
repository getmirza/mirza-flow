package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * One row of buttons above a file's text: «خلاصه», «صورت‌جلسه», «جزوه», the other outputs (ترجمه…), then «+ پردازش».
 * Minutes and study notes always have their chip; before the file's text has arrived they show too, and an ask
 * waits for the text (see [FileOutputs.requestOrWait]). A ready one opens on its own full page ([OutputActivity]:
 * read, edit, share); one being made says «…»; one that stopped is red and a tap says why and offers to try again.
 * The row scrolls sideways when there are many, so the page itself stays quiet: the text starts right under it.
 *
 * Used by the meeting page and the page of a link or document, so both behave the same. The page tells it what the
 * file has ([update]) and draws it again when something changes ([render]).
 */
class OutputsPanel(
    private val activity: Activity,
    /** False on a page that shows a ready summary in a tab of its own (the library page); one being made still shows. */
    private val readySummaryChip: Boolean = true,
) {
    private val outputs = FileOutputs.get(activity)
    private val api = MirzaApi(Prefs(activity))

    private var id: Long? = null

    /** Set by the page: renames its file to the title the server made. Without it «عنوان تازه» is not offered. */
    var onNewTitle: ((String) -> Unit)? = null
    private var saved: List<TranscriptDoc.Output> = emptyList()
    private var summary: String? = null
    private var body = ""
    private var hasTextFile = false
    private var withNotes = false
    private var hidden = false
    private var summaryComing = false

    private val chips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    /** «+ پردازش» stays at the end of the row, outside the part that scrolls, so it is never pushed off screen. */
    private val processChip: TextView = chip(Icon.SPARKLES, tr("+ پردازش", "+ Process"), Style.ACTION) { showProcess() }.apply {
        contentDescription = tr("پردازش: صورت‌جلسه، جزوه، ترجمه", "Process: minutes, study notes, translation")
    }

    /** Under the row while the file has no text yet: the chips wait for it. */
    private val note: TextView = TextView(activity).apply {
        applyType(MirzaTokens.Type.caption)
        setTextColor(MirzaTokens.textSecondary)
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        text = tr("بعد از آمدن متن نوشته می‌شود", "Written once the text arrives")
        visibility = View.GONE
    }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        visibility = View.GONE
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(HorizontalScrollView(activity).apply {
                layoutDirection = appLayoutDirection
                isHorizontalScrollBarEnabled = false
                addView(chips)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(processChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, activity.dp(40)).apply { marginStart = activity.dp(8) })
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(note, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(4) })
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
        if (body.isBlank() || !hasTextFile) return Snack.show(activity, tr("اول باید متن این فایل بیاید", "This file's text has to arrive first"))
        ProcessCatalogStore.refresh(activity) // a newer list shows the next time
        val items = ArrayList<SheetItem>()
        OutputKind.actions.filter { it != OutputKind.SUMMARY || summary == null }.forEach { items += requestItem(OutputRequest(it), it.hint) }
        onNewTitle?.let { items += SheetItem(Icon.RENAME, tr("عنوان تازه", "New title"), tr("از روی متن همین فایل", "From this file's text")) { newTitle(it) } }
        items += SheetItem(Icon.TRANSLATE, tr("ترجمه", "Translation"), tr("زبانش را انتخاب می‌کنید", "You choose the language")) { askTranslate() }
        MirzaSheet.show(activity, tr("پردازش", "Process"), items, subtitle = creditNote(withText = true))
    }

    /** The notice every ask shows: the text goes to the server and uses credit (and the marks, when there are any). */
    private fun creditNote(withText: Boolean): String {
        val waits = if (withText) "" else tr("بعد از آمدن متن نوشته می‌شود. ", "It is written once the text arrives. ")
        return waits + tr("متن", "Text") + (if (withNotes) tr("، با نشانه‌ها و یادداشت‌هایتان،", ", with your marks and notes,") else "") +
            tr(" به سرور میرزا فرستاده می‌شود و از اعتبارتان کم می‌شود.", " is sent to Mirza's server and uses your credit.")
    }

    fun render() {
        val id = id
        chips.removeAllViews()
        if (id == null || hidden) { view.visibility = View.GONE; return }
        val withText = hasTextFile && body.isNotBlank()
        val pending = outputs.pending(id).associateBy { p -> p.key }
        processChip.visibility = if (withText) View.VISIBLE else View.GONE
        note.visibility = if (withText) View.GONE else View.VISIBLE

        if (withText) {
            // The summary first: it is the one most people want.
            val summaryJob = pending[OutputKind.SUMMARY.id]
            when {
                summary != null -> if (readySummaryChip || summaryJob != null) add(ready(OutputKind.SUMMARY.icon, OutputKind.SUMMARY.label, again = summaryJob) { open(OutputKind.SUMMARY.id) })
                summaryJob != null -> add(waitingOrFailed(OutputRequest(OutputKind.SUMMARY), summaryJob, id))
                summaryComing -> add(chip(OutputKind.SUMMARY.icon, "${OutputKind.SUMMARY.label}…", Style.WORKING) {
                    Snack.show(activity, tr("خلاصه در راه است؛ می‌توانید صفحه را ببندید.", "The summary is on its way; you can close this page."))
                })
            }
        }
        // Minutes and study notes always have their own chip, also before the text is there.
        FIXED_KINDS.forEach { kind ->
            val request = OutputRequest(kind)
            val job = pending[kind.id]
            when {
                saved.any { o -> o.key == kind.id } -> add(ready(kind.icon, kind.label, again = job) { open(kind.id) })
                job != null -> add(waitingOrFailed(request, job, id))
                else -> add(chip(kind.icon, kind.label, Style.IDLE) { askFirst(request) })
            }
        }
        val shown = FIXED_KINDS.map { it.id }.toSet() + OutputKind.SUMMARY.id
        saved.filter { out -> out.key !in shown }.forEach { out ->
            add(ready(OutputRequest.fromKey(out.key)?.kind?.icon ?: Icon.TEXT, out.label, again = pending[out.key]) { open(out.key) })
        }
        pending.values
            .filter { p -> p.key !in shown && saved.none { s -> s.key == p.key } }
            .forEach { p -> OutputRequest.fromKey(p.key)?.let { add(waitingOrFailed(it, p, id)) } }
        view.visibility = View.VISIBLE
    }

    /** True while a summary for this file is being made. */
    fun summaryPending(): Boolean = id?.let { outputs.pending(it).any { p -> p.key == OutputKind.SUMMARY.id && p.error == null } } == true

    /** The summary asked for and not here yet, if any. */
    fun summaryJob(): PendingOutput? = id?.let { outputs.pending(it).firstOrNull { p -> p.key == OutputKind.SUMMARY.id } }

    fun makeSummary() = make(OutputRequest(OutputKind.SUMMARY))

    // ---- The buttons --------------------------------------------------------------------------------

    private enum class Style { READY, WORKING, FAILED, ACTION, IDLE }

    private companion object {
        /** The outputs with a chip of their own, in this order (the summary has its own place first). */
        val FIXED_KINDS = listOf(OutputKind.MINUTES, OutputKind.BOOKLET)
    }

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
        if (p.waitingText) {
            return chip(request.kind.icon, "${request.label}…", Style.WORKING) {
                MirzaDialog.show(
                    activity, tr("«${request.label}» بعد از متن نوشته می‌شود", "“${request.label}” is written once the text arrives"),
                    tr("متن این فایل هنوز نیامده. وقتی آمد، خودش ساخته می‌شود.", "This file's text has not arrived yet. It is made by itself once it does."),
                    listOf(
                        DialogButton(tr("کنار گذاشتن", "Dismiss")) { outputs.dismiss(id, p.key); render() },
                        DialogButton(tr("باشد", "OK"), DialogButton.Style.PRIMARY),
                    ),
                )
            }
        }
        if (p.error == null) {
            val words = if (outputs.isWorking(id, p.key)) tr("در حال نوشتن", "being written") else tr("منتظر اینترنت", "waiting for internet")
            return chip(request.kind.icon, "${request.label}…", Style.WORKING) {
                Snack.show(activity, tr("«${request.label}» $words است؛ می‌توانید صفحه را ببندید.", "“${request.label}” is $words; you can close this page."))
            }
        }
        return chip(request.kind.icon, request.label, Style.FAILED) {
            MirzaDialog.show(activity, tr("«${request.label}» ساخته نشد", "“${request.label}” was not made"), p.error, listOf(
                DialogButton(tr("کنار گذاشتن", "Dismiss")) { outputs.dismiss(id, p.key); render() },
                DialogButton(tr("دوباره", "Retry"), DialogButton.Style.PRIMARY) { make(request) },
            ))
        }
    }

    private fun chip(icon: Icon, label: String, style: Style, onClick: () -> Unit): TextView {
        val (fill, ink) = when (style) {
            Style.READY -> MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG) to MirzaTokens.Accent.primary
            Style.WORKING -> MirzaTokens.neutral to MirzaTokens.textSecondary
            Style.FAILED -> MirzaTokens.alpha(MirzaTokens.error.main, MirzaTokens.SOFT_BG) to MirzaTokens.Accent.error
            Style.ACTION -> MirzaTokens.neutral to MirzaTokens.textPrimary
            Style.IDLE -> MirzaTokens.neutral to MirzaTokens.Accent.primary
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

    /** A title from the content, asked for by the user; [apply] renames the file (this page knows only its text). */
    private fun newTitle(apply: (String) -> Unit) {
        if (!api.auth.isSignedIn) return Snack.show(activity, tr("برای عنوان تازه وارد حساب میرزا شوید.", "Sign in to Mirza for a new title."))
        Snack.show(activity, tr("در حال ساختن عنوان…", "Making a title…"))
        val text = body
        Thread {
            val title = runCatching { api.title(text) }.getOrNull()?.trim()
            Monitoring.event("title_asked", mapOf("ok" to !title.isNullOrBlank()))
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                if (title.isNullOrBlank()) Snack.show(activity, tr("عنوان ساخته نشد؛ کمی بعد دوباره بزنید.", "No title was made; try again a little later."))
                else apply(title)
            }
        }.start()
    }

    private fun askTranslate() {
        val items = TargetLanguage.offeredFor(body).map { target -> requestItem(OutputRequest(OutputKind.TRANSLATE, target), null, Icon.TRANSLATE) }
        MirzaSheet.show(activity, tr("ترجمه به", "Translate into"), items)
    }

    /** A sheet row for [request]: a ready one opens, one being made says so, otherwise it is made. */
    private fun requestItem(request: OutputRequest, hint: String?, icon: Icon = request.kind.icon): SheetItem {
        val id = id
        val busy = id != null && outputs.pending(id).any { p -> p.key == request.key && p.error == null && !p.waitingText }
        val ready = saved.any { o -> o.key == request.key }
        val title = if (request.kind == OutputKind.TRANSLATE) request.target?.label ?: request.label else request.label
        return SheetItem(icon, title, when { busy -> tr("در حال ساختن…", "Being made…"); ready -> tr("آماده است؛ باز می‌شود", "Ready; opens"); else -> hint }) {
            when {
                busy -> Snack.show(activity, tr("«${request.label}» در حال ساختن است", "“${request.label}” is being made"))
                ready -> open(request.key)
                else -> make(request)
            }
        }
    }

    /** Asks first, with the credit notice: the output is made on the server and uses credit. */
    private fun askFirst(request: OutputRequest) {
        MirzaSheet.show(
            activity, null,
            listOf(SheetItem(request.kind.icon, tr("ساختن «${request.label}»", "Make “${request.label}”")) { make(request) }),
            subtitle = creditNote(withText = hasTextFile && body.isNotBlank()),
        )
    }

    private fun make(request: OutputRequest) {
        val id = id ?: return
        if (!api.auth.isSignedIn) return Snack.show(activity, tr("برای ساختن «${request.label}» وارد حساب میرزا شوید.", "Sign in to Mirza to make “${request.label}”."))
        val now = outputs.requestOrWait(id, request)
        render()
        Snack.show(
            activity,
            if (now) tr("«${request.label}» در حال ساختن است؛ می‌توانید صفحه را ببندید.", "“${request.label}” is being made; you can close this page.")
            else tr("«${request.label}» بعد از آمدن متن نوشته می‌شود.", "“${request.label}” will be written once the text arrives."),
        )
    }

    private fun open(key: String) {
        val id = id ?: return
        activity.startActivity(OutputActivity.intent(activity, id, key))
    }
}

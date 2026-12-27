package app.getmirza.library

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.SignIn
import app.getmirza.qalam.UiStyle
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.appLayoutDirection
import app.getmirza.qalam.dp
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The conversation with a file or with the library: the questions and answers ([messagesView], which the page puts
 * in its own scrolling column) and the box to ask in ([inputView], which the page keeps at the bottom). An answer
 * lists what it cites under it; a tap on one calls [onCitation] (the page plays that moment or opens that file).
 * A file's conversation is kept on the phone ([AskHistory]) until «گفت‌وگوی تازه». The library's are saved
 * conversations ([threadRef], [AskSync]): kept in the account, shown from the phone's copy, and a question asked
 * without internet waits and is asked later.
 */
class AskPanel(
    private val activity: Activity,
    private val api: MirzaApi,
    scope: AskScope,
    private val onCitation: (AskCitation) -> Unit,
    /** Something was added: the page scrolls to the newest line. */
    private val onChanged: () -> Unit = {},
    /** The library's saved conversation shown; null = a new one, made by the first question. */
    threadRef: String? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val store = AskHistory(File(activity.filesDir, "ask"))
    private val asker = LibraryAsker(api)
    private val messages = ArrayList<AskMessage>()
    private var busy = false
    private val threaded = scope is AskScope.Library
    private var stored: List<StoredMessage> = emptyList()
    private val onStoreChanged: () -> Unit = { if (!activity.isDestroyed) load() }

    /** The library's saved conversation (null until the first question of a new one). */
    var threadRef: String? = threadRef
        private set

    var scope: AskScope = scope
        private set

    val messagesView: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
    }

    private val field: EditText = EditText(activity).apply {
        applyType(MirzaTokens.Type.body1)
        setTextColor(MirzaTokens.textPrimary)
        setHintTextColor(MirzaTokens.textSecondary)
        background = UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.SHAPE))
        setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_ACTION_SEND
        maxLines = 4
        setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
    }
    private val sendButton: TextView = activity.primaryButton(tr("بپرس", "Ask")) { send() }
    private val waiting: View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        addView(ProgressBar(activity).apply { isIndeterminate = true; styleMirza() }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
        addView(activity.text(tr("در حال خواندن پرونده‌ها و نوشتن پاسخ…", "Reading the files and writing the answer…"), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = activity.dp(8) })
    }
    private val note: TextView = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL }

    val inputView: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        setBackgroundColor(MirzaTokens.background)
        setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(field, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(sendButton, LinearLayout.LayoutParams(WRAP, activity.dp(48)).apply { marginStart = activity.dp(8) })
        })
        addView(note, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
    }

    init {
        if (threaded) {
            AskSyncRunner.start(activity, api)
            AskSyncRunner.listen(onStoreChanged)
        }
        load()
    }

    /** The page's file changed (its text arrived, or it moved to the account): same conversation, new text to send. */
    fun update(scope: AskScope) {
        val sameConversation = scope.name == this.scope.name
        this.scope = scope
        if (!sameConversation) load() else render()
    }

    /** «گفت‌وگوی تازه»: forgets this conversation. */
    fun clear() {
        if (busy) return
        messages.clear()
        store.clear(scope)
        Monitoring.event("ask_cleared", mapOf("scope" to kind()))
        render()
    }

    val hasMessages: Boolean get() = messages.isNotEmpty()

    fun release() {
        if (threaded) AskSyncRunner.unlisten(onStoreChanged)
        io.shutdown()
    }

    private fun load() {
        messages.clear()
        if (threaded) {
            stored = threadRef?.let { AskSyncRunner.store?.messages(it) }.orEmpty()
            messages += stored.map { it.message }
            busy = AskSyncRunner.asking && stored.any { it.state == StoredMessage.State.PENDING }
        } else {
            messages += store.load(scope)
        }
        render()
    }

    private fun kind() = if (scope is AskScope.Library) "library" else "file"

    // ---- asking

    /** The first question of a new conversation, typed on the library page. */
    fun ask(question: String) = send(question)

    private fun send(question: String = field.text.toString()) {
        val q = question.trim()
        if (q.isEmpty() || busy || io.isShutdown) return
        val s = scope
        if (s is AskScope.OneFile && !s.askable) return
        if (!api.auth.isSignedIn) return SignIn.start(activity, api)
        if (threaded) return sendSaved(q)
        val history = messages.toList()
        messages += AskMessage(fromUser = true, text = q)
        field.setText("")
        busy = true
        store.save(s, messages)
        render()
        val trace = "ask-" + UUID.randomUUID().toString().take(8)
        val started = System.currentTimeMillis()
        Monitoring.event("ask_sent", mapOf("scope" to kind(), "chars" to q.length, "turns" to history.size, "trace" to trace))
        io.execute {
            val outcome = asker.ask(s, q, history, trace)
            main.post {
                busy = false
                if (activity.isDestroyed) return@post
                val reply = when (outcome) {
                    is AskOutcome.Answered -> outcome.message
                    is AskOutcome.Failed -> AskMessage(fromUser = false, text = outcome.reason, failed = true)
                }
                when (outcome) {
                    is AskOutcome.Answered -> Monitoring.event("ask_answered", mapOf(
                        "scope" to kind(), "found" to reply.found, "cited" to reply.citations.size,
                        "skipped" to reply.skippedCount, "ms" to System.currentTimeMillis() - started, "trace" to trace,
                    ))
                    is AskOutcome.Failed -> Monitoring.event("ask_failed", mapOf("scope" to kind(), "code" to outcome.code, "trace" to trace))
                }
                // The conversation belongs to the scope it was asked in, even if the page moved on meanwhile.
                if (s.name == scope.name) {
                    messages += reply
                    store.save(s, messages)
                    render()
                } else {
                    store.save(s, history + AskMessage(true, q) + reply)
                }
            }
        }
    }

    /** The library: the question is kept first (it survives no internet and closing the page), then asked. */
    private fun sendSaved(q: String) {
        val libraryId = (scope as? AskScope.Library)?.libraryId
        val create = threadRef == null
        val ref = threadRef ?: AskSync.newRef("t")
        threadRef = ref
        Monitoring.event("ask_sent", mapOf("scope" to kind(), "chars" to q.length, "turns" to messages.size, "saved" to true))
        var kept = false
        AskSyncRunner.change { sync -> kept = sync.ask(libraryId, ref, q, create) }
        if (kept) {
            field.setText("")
        } else {
            Monitoring.event("ask_thread_gone", mapOf("scope" to kind()))
            app.getmirza.qalam.Snack.show(activity, tr("این گفت‌وگو در گوشی دیگری پاک شده است؛ گفت‌وگوی تازه‌ای شروع کنید.", "This conversation was deleted on another phone; start a new one."))
        }
        load()
    }

    // ---- drawing

    private fun render() {
        messagesView.removeAllViews()
        val s = scope
        val askable = s !is AskScope.OneFile || s.askable
        field.isEnabled = askable && !busy
        sendButton.isEnabled = askable && !busy
        sendButton.alpha = if (askable && !busy) 1f else 0.5f
        field.hint = if (s is AskScope.Library) tr("از کتابخانه‌تان بپرسید…", "Ask your library…") else tr("از این پرونده بپرسید…", "Ask this file…")
        note.text = if (!askable) tr("وقتی متن این پرونده آمد، می‌توانید از آن بپرسید.", "Once this file's text arrives, you can ask it.")
        else tr("پاسخ فقط از متن پرونده‌هایتان است، با نشانی جایش. هر پرسش از اعتبار حسابتان کم می‌شود.", "Answers come only from your files' text, with where. Each question uses your account's credit.")
        if (messages.isEmpty()) messagesView.addView(intro(askable))
        messages.forEachIndexed { i, m -> messagesView.addView(bubble(m, last = i == messages.lastIndex), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = activity.dp(10) }) }
        if (busy) messagesView.addView(waiting)
        else if (threaded && stored.any { it.state == StoredMessage.State.PENDING }) {
            messagesView.addView(activity.text(
                if (AskSyncRunner.offline) tr("بدون اینترنت: پرسش نگه داشته شد و با وصل شدن پرسیده می‌شود.", "No internet: the question is kept and asked once you are online.")
                else tr("در صف پرسیدن…", "Waiting to be asked…"),
                MirzaTokens.Type.caption, MirzaTokens.textSecondary,
            ).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; setPadding(0, activity.dp(6), 0, activity.dp(6)) })
        }
        onChanged()
    }

    private fun intro(askable: Boolean): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(4), activity.dp(8), activity.dp(4), activity.dp(8))
        val library = scope is AskScope.Library
        addView(activity.text(
            if (library) tr("از میان همه‌ی پرونده‌هایتان بپرسید. پاسخ می‌گوید از کدام پرونده و کدام لحظه آمده؛ اگر جواب در پرونده‌ها نباشد، همین را می‌گوید.",
                "Ask across all your files. The answer says which file and moment it came from; if the answer is not in your files, it says so.")
            else tr("از همین پرونده بپرسید. پاسخ می‌گوید از کدام لحظه آمده؛ روی آن بزنید تا همان‌جا پخش شود.",
                "Ask this file. The answer says which moment it came from; tap it to play from there."),
            MirzaTokens.Type.body2, MirzaTokens.textSecondary,
        ).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL })
        if (!askable) return@apply
        val examples = if (library) listOf(tr("آخرین بار درباره‌ی بودجه چه گفتیم؟", "What did we last say about the budget?"), tr("کارهای باز من چیست؟", "What are my open tasks?"))
        else listOf(tr("چه تصمیم‌هایی گرفته شد؟", "What was decided?"), tr("کارها با چه کسی است؟", "Who owns which task?"), tr("نکته‌های اصلی چه بود؟", "What were the main points?"))
        examples.forEach { q ->
            addView(activity.textButton(q) { send(q) }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                textDirection = View.TEXT_DIRECTION_ANY_RTL
            }, LinearLayout.LayoutParams(MATCH, activity.dp(40)).apply { topMargin = activity.dp(4) })
        }
    }

    private fun bubble(m: AskMessage, last: Boolean): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = if (m.fromUser) Gravity.START else Gravity.END
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
            background = UiStyle.rect(
                when {
                    m.fromUser -> MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG)
                    m.failed -> MirzaTokens.alpha(MirzaTokens.error.main, MirzaTokens.SOFT_BG)
                    else -> MirzaTokens.paper
                },
                activity.dp(MirzaTokens.Radius.CARD),
            )
            // «[1]» reads «[۱]» in Persian, like every number in the app.
            val shown = if (m.fromUser) m.text else Dates.persianDigits(m.text)
            addView(activity.text(shown, MirzaTokens.Type.body1, if (m.failed) MirzaTokens.Accent.error else MirzaTokens.textPrimary).apply {
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setLineSpacing(activity.dp(3).toFloat(), 1f)
                setTextIsSelectable(true)
            })
            m.citations.forEach { c -> addView(citationRow(c), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(6) }) }
            if (m.skippedCount > 0) addView(skippedRow(m), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(6) })
            if (m.failed && last) addView(activity.textButton(tr("دوباره بپرس", "Ask again")) { retry() }, LinearLayout.LayoutParams(WRAP, activity.dp(40)))
        }
        addView(box, LinearLayout.LayoutParams(if (m.fromUser) WRAP else MATCH, WRAP))
    }

    /**
     * «۲ — ۰۰:۵۹ — همه موافقت کردند…» for this file; «۲ — جلسهٔ بودجه — ۰۰:۵۹» across the library. (A middle dot
     * reads as a Persian zero next to digits, so the parts are set apart with dashes.)
     */
    private fun citationRow(c: AskCitation): View {
        val parts = ArrayList<String>()
        parts += Dates.persianDigits("${c.n}")
        if (scope is AskScope.Library) parts += c.title.ifBlank { tr("بی‌نام", "Untitled") }
        c.startMs?.let { parts += Dates.persianDigits(TextLogic.clock(it)) }
        if (scope !is AskScope.Library) parts += c.quote.take(80)
        val label = parts.joinToString(" — ")
        return TextView(activity).apply {
            text = label
            applyType(MirzaTokens.Type.caption)
            setTextColor(MirzaTokens.Accent.primary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG), activity.dp(MirzaTokens.Radius.CHIP))
            contentDescription = tr("نشانی ${c.n}: ${c.title}", "Source ${c.n}: ${c.title}")
            isClickable = true
            setOnClickListener {
                Monitoring.event("ask_citation_open", mapOf("scope" to kind(), "timed" to (c.startMs != null)))
                onCitation(c)
            }
        }
    }

    /** «۳ پرونده کنار رفت»: the files the question could not use; a tap lists them with why (definition rule 3). */
    private fun skippedRow(m: AskMessage): View = activity.text(
        tr("${Dates.persianDigits(m.skippedCount.toString())} پرونده متن آماده نداشت و کنار رفت", "${m.skippedCount} files had no ready text and were left out"),
        MirzaTokens.Type.caption, MirzaTokens.textSecondary,
    ).apply {
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        isClickable = true
        setPadding(0, activity.dp(6), 0, activity.dp(6))
        setOnClickListener {
            val lines = m.skipped.joinToString("\n") { s -> "• " + s.title.ifBlank { tr("بی‌نام", "Untitled") } + " — " + reasonWord(s.reason) }
            val more = m.skippedCount - m.skipped.size
            MirzaDialog.show(activity, tr("پرونده‌هایی که کنار رفتند", "Files left out"),
                lines + if (more > 0) "\n" + tr("و ${Dates.persianDigits(more.toString())} پرونده‌ی دیگر", "and $more more") else "",
                listOf(DialogButton(tr("باشد", "OK"), DialogButton.Style.PRIMARY)))
        }
    }

    private fun reasonWord(reason: String) = when (reason) {
        "pending" -> tr("متنش در راه است", "its text is on the way")
        "failed" -> tr("متنش ساخته نشد", "its text could not be made")
        "too_much" -> tr("کتابخانه بیش از اندازه‌ی یک پرسش است", "the library is larger than one question can read")
        else -> tr("متنی ندارد", "has no text")
    }

    private fun retry() {
        if (threaded) {
            val failed = stored.lastOrNull { it.state == StoredMessage.State.FAILED && it.message.fromUser } ?: return
            AskSyncRunner.change { it.retry(failed.ref) }
            return
        }
        val lastQuestion = messages.lastOrNull { it.fromUser } ?: return
        // Take the failed answer and its question off; the question is asked again as new.
        while (messages.isNotEmpty() && messages.last() !== lastQuestion) messages.removeAt(messages.lastIndex)
        if (messages.isNotEmpty()) messages.removeAt(messages.lastIndex)
        send(lastQuestion.text)
    }
}

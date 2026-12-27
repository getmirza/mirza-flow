package app.getmirza.library

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.getmirza.qalam.Dates
import app.getmirza.qalam.Icon
import app.getmirza.qalam.IconView
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Snack
import app.getmirza.qalam.UiStyle
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.appLayoutDirection
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.iconTile
import app.getmirza.qalam.navRow
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.singleLine
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr

/**
 * The talk with Mirza's agent ([AgentChat]): what was said, the files it made (open, send), its yes/no questions,
 * and what it is making now. The page puts [messagesView] in its scrolling column and keeps [inputView] at the bottom.
 */
class AgentPanel(
    private val activity: Activity,
    private val host: LibraryHost,
    private val chat: AgentChat,
    /** A file an answer names, and the moment in it (milliseconds). */
    private val onFile: (String, Long?) -> Unit,
    /** The end is to be shown: the page just opened, or the user said something. */
    private val onAdded: () -> Unit = {},
    /** The account's session ended while the talk is open; [onSignIn] opens the sign-in. */
    private val signedOut: () -> Boolean = { false },
    private val onSignIn: () -> Unit = {},
    private val onOrders: () -> Unit = {},
) {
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
        maxLines = 5
        filters = arrayOf(InputFilter.LengthFilter(AgentChat.MAX_CHARS))
        hint = tr("به میرزا بگویید…", "Tell Mirza…")
        setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
    }
    val inputView: View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutDirection = appLayoutDirection
        gravity = Gravity.BOTTOM
        setBackgroundColor(MirzaTokens.background)
        setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(12))
        addView(field, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(activity.primaryButton(tr("بفرست", "Send")) { send() }, LinearLayout.LayoutParams(WRAP, activity.dp(48)).apply { marginStart = activity.dp(8) })
    }

    /** Only what changed is drawn again, so nothing jumps while the user reads. */
    private val drawn = HashMap<AgentMessage, View>()
    private var shown: List<Any> = emptyList()
    private var limit = PAGE
    private val talk = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    /** By itself, so a new step does not touch the text the user reads or selects above it. */
    private val doing = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var doingShown: List<Any> = emptyList()

    init {
        messagesView.addView(talk)
        messagesView.addView(doing)
    }
    private val answering = HashSet<String>()
    private val opened = HashSet<String>()

    fun ask(question: String) {
        if (question.isBlank()) return
        AgentRunner.ask(question)
    }

    private fun send() {
        val q = field.text.toString()
        if (q.isBlank()) return
        field.setText("")
        ask(q)
    }

    /** Draws the conversation as it is now. */
    fun render() {
        renderOrders()
        val all = chat.messages
        val waiting: List<Any> = listOf(all, chat.jobs, chat.offline, chat.down, chat.steps, signedOut())
        if (waiting != doingShown) {
            doingShown = waiting
            doing.removeAllViews()
            status()?.let { doing.addView(it) }
        }
        val now: List<Any> = listOf(all, limit, answering.toSet(), opened.toSet())
        if (now == shown) return
        val last = (shown.firstOrNull() as? List<*>)?.lastOrNull()
        shown = now
        talk.removeAllViews()
        if (all.isEmpty()) talk.addView(intro())
        if (all.size > limit) talk.addView(activity.textButton(tr("پیام‌های قبلی", "Earlier messages")) { limit += PAGE; render() })
        val visible = all.takeLast(limit)
        drawn.keys.retainAll(visible.toSet())
        visible.forEach { m ->
            // A question or a long text changes with what the user does here, not only with the message.
            val view = if (m.state == AgentMessage.State.OPEN || m.kind == AgentMessage.Kind.RESULT) draw(m) else drawn.getOrPut(m) { draw(m) }
            talk.addView(view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = activity.dp(10) })
        }
        // The first drawing, or what the user just said. An answer or an order's work does not move who reads above.
        val end = all.lastOrNull()
        if (end != last && (last == null || (end?.fromUser == true && end.order.isEmpty()))) onAdded()
    }

    /** What the user is waiting for, in words: the step, or why nothing moves. */
    private fun status(): View? {
        if (signedOut()) return activity.card {
            addView(line(if (chat.messages.any { it.state == AgentMessage.State.LOCAL }) tr("از حسابتان بیرون آمده‌اید. پیام نگه داشته شد و بعد از ورود فرستاده می‌شود.", "You are signed out. The message is kept and sent after you sign in.")
                else tr("از حسابتان بیرون آمده‌اید. برای ادامه‌ی گفت‌وگو وارد شوید.", "You are signed out. Sign in to go on.")))
            addView(activity.primaryButton(tr("ورود", "Sign in")) { onSignIn() }, LinearLayout.LayoutParams(MATCH, activity.dp(48)).apply { topMargin = activity.dp(8) })
        }
        val waits = chat.messages.any { it.state == AgentMessage.State.LOCAL }
        val doing = AgentWords.lines(chat.steps)
        val lines = chat.jobs.map { tr("در حال ساخت ${it.label} از «${it.title}»…", "Making ${it.label} of “${it.title}”…") } +
            when {
                waits && chat.offline -> listOf(tr("اینترنت نیست. پیام نگه داشته شد و با وصل شدن فرستاده می‌شود.", "No internet. The message is kept and sent once you are online."))
                waits && chat.down -> listOf(tr("میرزا الان در دسترس نیست. پیام نگه داشته شد و دوباره فرستاده می‌شود.", "Mirza cannot be reached now. The message is kept and will be sent again."))
                waits || chat.messages.any { it.state == AgentMessage.State.WORKING } -> listOf(tr("میرزا دارد کار می‌کند…", "Mirza is working on it…"))
                else -> emptyList()
            }
        if (lines.isEmpty()) return null
        val wait = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, activity.dp(4), 0, activity.dp(8))
            if (!(waits && (chat.offline || chat.down))) addView(ProgressBar(activity).apply { isIndeterminate = true; styleMirza() },
                LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(8) })
            addView(line(lines.joinToString("\n")), LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        if (doing.isEmpty() || waits) return wait
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(steps(doing.takeLast(LIVE_STEPS)))
            addView(wait)
        }
    }

    /** What was done, line by line: done, failed, or going on. */
    private fun steps(lines: List<Pair<String, AgentStep.State>>): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        lines.forEach { (words, state) ->
            val (icon, said) = when (state) {
                AgentStep.State.DONE -> Icon.CHECK to words
                AgentStep.State.FAILED -> Icon.CLOSE to tr("$words — نشد", "$words — did not work")
                AgentStep.State.RUNNING -> Icon.MORE to words
            }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, activity.dp(3), 0, activity.dp(3))
                addView(IconView(activity, icon, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(14), activity.dp(14)).apply { marginEnd = activity.dp(8) })
                addView(line(said).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP, 1f))
            })
        }
    }

    /** The way to what Mirza does by itself; empty until the account told it. */
    val ordersRow: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        setPadding(activity.dp(16), 0, activity.dp(16), 0)
    }
    private var ordersShown: String? = null

    private fun renderOrders() {
        val orders = chat.orders ?: return ordersRow.run { removeAllViews(); ordersShown = null }
        val on = orders.count { it.on }
        val value = when {
            orders.isEmpty() -> tr("ندارید", "None")
            on == 0 -> tr("خاموش", "Off")
            else -> tr("${Dates.persianDigits(on.toString())} روشن", "$on on")
        }
        if (value == ordersShown) return
        ordersShown = value
        ordersRow.removeAllViews()
        ordersRow.addView(navRow(activity, Icon.REFRESH, tr("دستورهای همیشگی", "Standing orders"), value) { onOrders() })
    }

    private fun intro(): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(4), activity.dp(8), activity.dp(4), activity.dp(8))
        addView(activity.text(
            tr("هر کاری با پرونده‌هایتان دارید بگویید: پیدا کردن، خلاصه، صورت‌جلسه، پی‌دی‌اف، ترجمه. میرزا گفت‌وگوی شما در بات را هم به یاد دارد.",
                "Say what you need from your files: find, summarise, minutes, PDF, translate. Mirza also remembers your talk in the bot."),
            MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL })
        listOf(
            tr("آخرین جلسه‌ام درباره‌ی چه بود؟", "What was my last meeting about?"),
            tr("از آخرین ضبطم صورت‌جلسه‌ی پی‌دی‌اف بساز", "Make PDF minutes of my last recording"),
            tr("از این به بعد هر جلسه‌ی تازه را صورت‌جلسه کن", "From now on, write minutes of every new meeting"),
        ).forEach { q ->
            addView(activity.textButton(q) { ask(q) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; textDirection = View.TEXT_DIRECTION_ANY_RTL },
                LinearLayout.LayoutParams(MATCH, activity.dp(48)).apply { topMargin = activity.dp(4) })
        }
        addView(line(tr("هر کار از سکه‌های حسابتان کم می‌شود.", "Each task uses coins of your account.")), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private fun draw(m: AgentMessage): View = when {
        m.order.isNotEmpty() -> order(m)
        m.fromUser -> question(m)
        m.kind == AgentMessage.Kind.FILE -> file(m)
        m.kind == AgentMessage.Kind.RESULT -> result(m)
        m.kind == AgentMessage.Kind.CONFIRM -> confirm(m)
        else -> box(MirzaTokens.paper) { addView(markdown(m.text)) }
    }

    private fun question(m: AgentMessage): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.START
        addView(box(MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG)) {
            addView(activity.text(AgentChat.plainLinks(m.text), MirzaTokens.Type.body1).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; setTextIsSelectable(true) })
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        ending(m)
    }

    /** What follows a question once it is over: what was done for it, or why it failed. */
    private fun LinearLayout.ending(m: AgentMessage) {
        if (m.steps.isNotEmpty() && m.state != AgentMessage.State.WORKING) stepsOf(m)
        if (m.state == AgentMessage.State.FAILED) {
            addView(line(why(m.reason, m.order.isNotEmpty()), MirzaTokens.Accent.error), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            addView(activity.textButton(tr("دوباره بفرست", "Send again")) { AgentRunner.retry(m.ref) }, LinearLayout.LayoutParams(WRAP, activity.dp(48)))
        }
    }

    /** Folded: «۳ کار انجام شد»; a tap shows them. */
    private fun LinearLayout.stepsOf(m: AgentMessage) {
        val lines = AgentWords.lines(m.steps)
        val list = steps(lines).apply { visibility = if (m.ref in opened) View.VISIBLE else View.GONE }
        val n = Dates.persianDigits(lines.size.toString())
        fun label() = if (list.visibility == View.VISIBLE) tr("بستن گام‌ها", "Hide steps") else tr("چه کرد؟ $n گام", if (lines.size == 1) "What it did: 1 step" else "What it did: ${lines.size} steps")
        val button = activity.textButton(label()) {}
        button.applyType(MirzaTokens.Type.caption)
        button.setTextColor(MirzaTokens.textSecondary)
        button.setOnClickListener {
            val open = list.visibility != View.VISIBLE
            if (open) { opened += m.ref; Monitoring.event("agent_steps_open", mapOf("steps" to lines.size, "failed" to m.steps.count { it.state == AgentStep.State.FAILED })) } else opened -= m.ref
            list.visibility = if (open) View.VISIBLE else View.GONE
            button.text = label()
        }
        addView(button, LinearLayout.LayoutParams(WRAP, activity.dp(40)))
        addView(list, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    /** Started by a standing order: says so, and is not drawn as something the user said. */
    private fun order(m: AgentMessage): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        // The account writes the work, then the file in its own line.
        val file = m.text.substringAfterLast('\n', "").takeIf { it.startsWith("«") }.orEmpty()
        val task = if (file.isEmpty()) m.text else m.text.substringBeforeLast('\n')
        if (m.reason == "not_meant") {
            addView(line(if (file.isEmpty()) tr("دستور همیشگی شما این بار کاری نداشت.", "Your standing order had nothing to do this time.")
                else tr("دستور همیشگی: $file به این دستور مربوط نبود؛ کاری نشد.", "Standing order: $file was not what the order means; nothing was done.")))
            return@apply
        }
        if (m.reason == "switched_off") {
            addView(line(if (file.isEmpty()) tr("دستور همیشگی پیش از اجرا خاموش شد؛ کاری نشد.", "The standing order was switched off before it ran; nothing was done.")
                else tr("دستور همیشگی برای $file: پیش از اجرا خاموش شد؛ کاری نشد.", "Standing order for $file: switched off before it ran; nothing was done.")))
            return@apply
        }
        addView(line(if (file.isEmpty()) tr("دستور همیشگی شما", "Your standing order") else tr("دستور همیشگی شما برای $file", "Your standing order for $file")).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        addView(activity.text(task, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        ending(m)
    }

    private fun why(reason: String?, order: Boolean) = if (order && reason == "no_credit")
        tr("سکه‌ی حسابتان کافی نبود و این دستور خاموش شد. از «حساب» سکه بگیرید؛ بعد برای همین کار «دوباره بفرست» را بزنید و دستور را در «دستورهای همیشگی» روشن کنید.", "Your account had too few coins and this order was switched off. Get coins under “Account”; then tap “Send again” for this one, and switch the order on under “Standing orders”.")
    else when (reason) {
        "no_credit" -> tr("سکه‌ی حسابتان برای این کار کافی نیست. از «حساب» سکه بگیرید و دوباره بفرستید.", "Your account has too few coins for this. Get coins under “Account”, then send again.")
        "interrupted" -> tr("کار وسط راه قطع شد.", "This was cut off half-way.")
        "timeout" -> tr("جواب بیش از اندازه طول کشید.", "The answer took too long.")
        else -> tr("این بار نشد؛ مشکل از سمت ما بود.", "It did not work this time; the fault was ours.")
    }

    private fun result(m: AgentMessage): View = activity.card {
        val long = m.text.length > LONG && m.ref !in opened
        addView(activity.text(m.title, MirzaTokens.Type.subtitle1).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL })
        addView(markdown(m.text).apply { if (long) { maxLines = 12; ellipsize = TextUtils.TruncateAt.END } }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            if (long) addView(activity.textButton(tr("نمایش کامل", "Show all")) { opened += m.ref; render() }, action())
            addView(activity.textButton(tr("کپی", "Copy")) { copy(m) }, action())
            addView(activity.textButton(tr("خروجی", "Export")) { used(m, "export"); host.export(activity, "", m.title, m.text) }, action())
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
    }

    private fun file(m: AgentMessage): View = activity.card {
        val name = activity.text(m.title.substringBeforeLast('.'), MirzaTokens.Type.subtitle1).singleLine().apply { textDirection = View.TEXT_DIRECTION_ANY_RTL }
        val sort = when (m.fileKind) {
            "voice" -> tr("صدا", "Audio")
            "video" -> tr("ویدئو", "Video")
            else -> m.title.substringAfterLast('.', "").uppercase()
        }
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.iconTile(if (m.fileKind == "document") Icon.TEXT else Icon.AUDIO_FILE), LinearLayout.LayoutParams(activity.dp(40), activity.dp(40)).apply { marginEnd = activity.dp(12) })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(name)
                addView(line("${size(m.fileBytes)} — $sort"))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(activity.textButton(tr("باز کن", "Open")) { openMade(m, share = false) }, action())
            addView(activity.textButton(tr("اشتراک", "Share")) { openMade(m, share = true) }, action())
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
    }

    private fun confirm(m: AgentMessage): View = box(MirzaTokens.paper) {
        addView(activity.text(m.text, MirzaTokens.Type.body1).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; setLineSpacing(activity.dp(3).toFloat(), 1f) })
        if (m.state != AgentMessage.State.OPEN) return@box
        val busy = m.ref in answering
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            alpha = if (busy) 0.5f else 1f
            addView(activity.primaryButton(tr("بله", "Yes")) { tap(m, true) }, LinearLayout.LayoutParams(0, activity.dp(48), 1f))
            addView(activity.secondaryButton(tr("نه", "No")) { tap(m, false) }, LinearLayout.LayoutParams(0, activity.dp(48), 1f).apply { marginStart = activity.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(10) })
    }

    private fun tap(m: AgentMessage, yes: Boolean) {
        if (!answering.add(m.ref)) return
        render()
        AgentRunner.answer(m.ref, yes) { ok ->
            answering -= m.ref
            if (activity.isDestroyed) return@answer
            if (!ok) Snack.show(activity, tr("جواب شما نرسید؛ دوباره بزنید.", "Your answer did not arrive; tap again."))
            render()
        }
    }

    private fun openMade(m: AgentMessage, share: Boolean) {
        if (!answering.add(m.ref)) return
        val started = System.currentTimeMillis()
        AgentRunner.open(activity, m) { file ->
            answering -= m.ref
            used(m, if (share) "share" else "open", mapOf("ok" to (file != null), "ms" to System.currentTimeMillis() - started))
            if (activity.isDestroyed) return@open
            if (file == null) Snack.show(activity, tr("فایل نیامد؛ اینترنت را ببینید و دوباره بزنید.", "The file did not arrive; check the internet and tap again."))
            else host.openMade(activity, file, share)
        }
    }

    private fun copy(m: AgentMessage) {
        used(m, "copy")
        activity.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(m.title, m.text))
        Snack.show(activity, tr("کپی شد", "Copied"))
    }

    private fun used(m: AgentMessage, action: String, more: Map<String, Any> = emptyMap()) =
        Monitoring.event("agent_use", mapOf("kind" to m.kind.name.lowercase(), "action" to action) + more)

    private fun markdown(text: String): TextView = activity.text("", MirzaTokens.Type.body1).apply {
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        setLineSpacing(activity.dp(3).toFloat(), 1f)
        host.showMarkdown(this, text)
        setTextIsSelectable(true)
        linkFiles(this)
    }

    /** Links of an answer to library files open the file here, at the moment they name. */
    private fun linkFiles(view: TextView) {
        val text = SpannableStringBuilder(view.text)
        val links = text.getSpans(0, text.length, URLSpan::class.java)
        if (links.isEmpty()) return
        links.forEach { link ->
            if (!link.url.startsWith("file:")) return@forEach
            val from = text.getSpanStart(link); val to = text.getSpanEnd(link)
            text.removeSpan(link)
            // Not a link we know (a slip of the model): plain text. Android stops an app that opens a «file:» address.
            val file = AgentChat.fileLink(link.url) ?: return@forEach
            // A file only the bot keeps has no page here: its name stays plain text.
            if (file.first.startsWith("doc-") || BOT_MADE.matches(file.first)) return@forEach
            val clock = file.second?.let { " (" + Dates.persianDigits(TextLogic.clock(it)) + ")" }.orEmpty()
            text.insert(to, clock)
            text.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) = onFile(file.first, file.second)
            }, from, to + clock.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.setLinkTextColor(MirzaTokens.Accent.primary)
        view.text = text
        view.movementMethod = LinkMovementMethod.getInstance()
    }

    private fun box(color: Int, build: LinearLayout.() -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(14), activity.dp(10), activity.dp(14), activity.dp(10))
        background = UiStyle.rect(color, activity.dp(MirzaTokens.Radius.CARD))
        build()
    }

    private fun line(text: String, color: Int = MirzaTokens.textSecondary) =
        activity.text(text, MirzaTokens.Type.caption, color).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL }

    private fun action() = LinearLayout.LayoutParams(WRAP, activity.dp(48)).apply { marginEnd = activity.dp(8) }

    private fun size(bytes: Long): String {
        val kb = maxOf(1, bytes / 1024)
        return if (kb < 1024) tr("${Dates.persianDigits(kb.toString())} کیلوبایت", "$kb KB")
        else "%.1f".format(java.util.Locale.US, kb / 1024.0).let { tr("${Dates.persianDigits(it)} مگابایت", "$it MB") }
    }

    companion object {
        private const val PAGE = 60
        /** Only the latest are shown while Mirza works. */
        private const val LIVE_STEPS = 4
        /** A result longer than this starts folded. */
        private const val LONG = 900
        private val BOT_MADE = Regex("[om]\\d+")
    }
}

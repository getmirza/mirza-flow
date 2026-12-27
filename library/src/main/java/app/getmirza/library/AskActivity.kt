package app.getmirza.library

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.Icon
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.MirzaSheet
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.SheetItem
import app.getmirza.qalam.SignIn
import app.getmirza.qalam.Snack
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.appLayoutDirection
import app.getmirza.qalam.Tone
import app.getmirza.qalam.card
import app.getmirza.qalam.chip
import app.getmirza.qalam.dp
import app.getmirza.qalam.iconButton
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.singleLine
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.time.ZonedDateTime
import java.util.concurrent.Executors

/**
 * «بپرس»: conversations with the whole library (definition row 6), kept like a messenger's chats (owner, 27 Nov).
 * Opened plain, it lists the saved conversations, newest first, with «گفت‌وگوی تازه» (none yet: a new one at once).
 * Opened with [EXTRA_THREAD] (or [EXTRA_NEW]), it is one conversation. The answer cites files and moments; a tap on
 * one opens that file's page and plays from the moment. It needs the internet to answer; a question asked without
 * it waits.
 */
class AskActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var host: LibraryHost? = null
    private var panel: AskPanel? = null
    private lateinit var scroll: ScrollView
    private var list: LinearLayout? = null
    private var onAgentChanged: (() -> Unit)? = null
    private var loadingOlder = false
    private var olderMore = true
    private val onStoreChanged: () -> Unit = { if (!isDestroyed) list?.let(::fillList) }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        val h = LibraryHost.get() ?: return finish()
        host = h
        // Conversations from before stay on the old page. A question typed over one library goes to Mirza too, who
        // knows every file of the user.
        val old = intent.hasExtra(EXTRA_THREAD) || intent.getBooleanExtra(EXTRA_LIST, false)
        if (intent.getBooleanExtra(EXTRA_ORDERS, false)) return showOrders(h)
        if (!old && AgentRunner.offered(this, h.api())) return showAgent(h, fresh = savedInstanceState == null)
        AskSyncRunner.start(this, h.api())
        // Rebuilt by the system: the conversation that was open, not a new empty one.
        val threadRef = savedInstanceState?.getString(EXTRA_THREAD) ?: intent.getStringExtra(EXTRA_THREAD)
        val wantsNew = intent.getBooleanExtra(EXTRA_NEW, false)
        val hasSaved = AskSyncRunner.store?.threads(null)?.isNotEmpty() == true
        val wantsList = intent.getBooleanExtra(EXTRA_LIST, false)
        if (!wantsList && (threadRef != null || wantsNew || !hasSaved)) showConversation(threadRef) else showList()
        // Typed on the library page: asked once, not again when the screen is rebuilt.
        if (savedInstanceState == null) intent.getStringExtra(EXTRA_QUESTION)?.let { panel?.ask(it) }
        // After the refresh (same queue), so messages asked on another phone are already known when the end is read.
        AskSyncRunner.refresh()
        loadOlder()
        Monitoring.screen("library_ask")
        Monitoring.event("ask_open", mapOf("scope" to "library", "view" to if (panel != null) "conversation" else "list"))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_THREAD, panel?.threadRef)
    }

    override fun onDestroy() {
        AskSyncRunner.unlisten(onStoreChanged)
        onAgentChanged?.let(AgentRunner::unlisten)
        panel?.release()
        io.shutdown()
        super.onDestroy()
    }

    // ---- the talk with Mirza's agent

    private fun showAgent(h: LibraryHost, fresh: Boolean) {
        val chat = AgentRunner.start(this, h.api())
        val p = AgentPanel(this, h, chat, onFile = { id, ms ->
            Monitoring.event("agent_link_open", mapOf("timed" to (ms != null)))
            openFile(id, ms) { Snack.show(this, tr("این پرونده در کتابخانه‌ی این گوشی نیست.", "This file is not in this phone's library.")) }
        }, onAdded = ::toEnd,
            signedOut = { !h.api().auth.isSignedIn }, onSignIn = { SignIn.start(this, h.api()) },
            onOrders = { startActivity(intent(this).putExtra(EXTRA_ORDERS, true)) })
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@AskActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(16))
                addView(p.messagesView, LinearLayout.LayoutParams(MATCH, WRAP))
            })
        }
        val earlier = iconButton(Icon.HISTORY, tr("گفت‌وگوهای قبلی", "Earlier conversations")) { startActivity(Intent(this, AskActivity::class.java).putExtra(EXTRA_LIST, true)) }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar(tr("میرزا", "Mirza"), earlier))
            addView(p.ordersRow)
        }
        setContentView(page(top, scroll, p.inputView))
        val changed = {
            if (isDestroyed || isFinishing) Unit
            // This account has no agent: the old page, with what was not taken here.
            else if (!chat.offered) { startActivity(intent(this).apply { chat.untaken.ifEmpty { null }?.let { putExtra(EXTRA_NEW, true).putExtra(EXTRA_QUESTION, it) } }); finish() }
            else {
                // Who is at the end stays there while steps and answers are added; who reads above is not moved.
                val atEnd = !scroll.canScrollVertically(1)
                p.render()
                if (atEnd) toEnd()
            }
        }
        onAgentChanged = changed
        p.render()
        if (fresh) intent.getStringExtra(EXTRA_QUESTION)?.let(p::ask)
        Monitoring.screen("agent")
        Monitoring.event("agent_open", mapOf("messages" to chat.messages.size))
    }

    /** Without taking the cursor out of the box the user types in, as fullScroll does. */
    private fun toEnd() { scroll.post { scroll.scrollTo(0, scroll.getChildAt(0).height) } }

    /** What Mirza does by itself for this user, each with its switch. */
    private fun showOrders(h: LibraryHost) {
        val chat = AgentRunner.start(this, h.api())
        val p = OrdersPanel(this, h.jalali(), chat, onAsk = { AgentRunner.ask(it); finish() },
            signedOut = { !h.api().auth.isSignedIn }, onSignIn = { SignIn.start(this, h.api()) })
        val body = ScrollView(this).apply { addView(p.view) }
        setContentView(page(bar(tr("دستورهای همیشگی", "Standing orders"), null), body, View(this)))
        val changed = { if (isDestroyed || isFinishing) Unit else if (!chat.offered) finish() else p.render() }
        onAgentChanged = changed
        p.render()
        Monitoring.screen("agent_orders")
        Monitoring.event("agent_orders_open", mapOf("orders" to (chat.orders?.size ?: -1), "on" to (chat.orders?.count { it.on } ?: -1)))
    }

    override fun onStart() {
        super.onStart()
        onAgentChanged?.let { it(); AgentRunner.listen(it) } // what was said or switched on another page is there at once
    }

    override fun onStop() {
        onAgentChanged?.let(AgentRunner::unlisten)
        super.onStop()
    }

    // ---- the list of conversations

    private fun showList() {
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list = rows
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@AskActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(16))
                addView(rows, LinearLayout.LayoutParams(MATCH, WRAP))
            })
        }
        val newButton = primaryButton(tr("گفت‌وگوی تازه", "New conversation")) { openConversation(null) }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            addView(newButton, LinearLayout.LayoutParams(MATCH, dp(48)))
        }
        setContentView(page(bar(tr("گفت‌وگوها با کتابخانه", "Conversations with the library"), null), scroll, bottom))
        fillList(rows)
        AskSyncRunner.listen(onStoreChanged)
    }

    private fun fillList(rows: LinearLayout) {
        rows.removeAllViews()
        val threads = AskSyncRunner.store?.threads(null).orEmpty()
        if (threads.isEmpty()) {
            rows.addView(text(tr("هنوز گفت‌وگویی نیست. «گفت‌وگوی تازه» را بزنید و از پرونده‌هایتان بپرسید.", "No conversations yet. Tap “New conversation” and ask your files."),
                MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; setPadding(dp(4), dp(16), dp(4), dp(16)) })
            return
        }
        val now = ZonedDateTime.now()
        val jalali = host?.jalali() ?: true
        threads.forEach { t ->
            rows.addView(card {
                orientation = LinearLayout.VERTICAL
                addView(text(t.title.ifBlank { tr("گفت‌وگو", "Conversation") }, MirzaTokens.Type.subtitle1).singleLine().apply { textDirection = View.TEXT_DIRECTION_ANY_RTL })
                addView(text(Dates.whenLabel(t.updatedMs / 1000, now, jalali), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL })
                isClickable = true
                setOnClickListener { openConversation(t.ref) }
                setOnLongClickListener { threadMenu(t); true }
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }
    }

    private fun openConversation(ref: String?) {
        startActivity(Intent(this, AskActivity::class.java).apply { if (ref == null) putExtra(EXTRA_NEW, true) else putExtra(EXTRA_THREAD, ref) })
    }

    /** Holding a conversation: rename it, or delete it (from every phone). */
    private fun threadMenu(t: AskThread) {
        MirzaSheet.show(this, t.title, listOf(
            SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) {
                MirzaDialog.askText(this, tr("نام گفت‌وگو", "Conversation name"), t.title, tr("ذخیره", "Save")) { name ->
                    if (name.isNotBlank()) AskSyncRunner.change { it.rename(t.ref, name) }
                }
            },
            SheetItem(Icon.TRASH, tr("پاک کردن گفت‌وگو", "Delete conversation"), tr("از همه‌ی گوشی‌ها پاک می‌شود؛ پرونده‌ها دست نمی‌خورند", "Deleted on every phone; your files are untouched"), danger = true) {
                MirzaDialog.show(this, tr("این گفت‌وگو پاک شود؟", "Delete this conversation?"), tr("پرسش‌ها و پاسخ‌هایش از حسابتان پاک می‌شود.", "Its questions and answers are deleted from your account."), listOf(
                    DialogButton(tr("نه", "No")),
                    DialogButton(tr("پاک کن", "Delete"), DialogButton.Style.PRIMARY) {
                        Monitoring.event("ask_thread_deleted", mapOf("messages" to t.messageCount))
                        AskSyncRunner.change { it.delete(t.ref) }
                    },
                ))
            },
        ))
    }

    // ---- one conversation

    private fun showConversation(threadRef: String?) {
        val h = host ?: return
        val libraryId = if (threadRef != null) AskSyncRunner.store?.thread(threadRef)?.libraryId else intent.getStringExtra(EXTRA_LIBRARY)
        val p = AskPanel(this, h.api(), AskScope.Library(libraryId), onCitation = { c -> openCitation(c) }, onChanged = {
            if (::scroll.isInitialized && !loadingOlder) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }, threadRef = threadRef)
        panel = p
        val title = threadRef?.let { AskSyncRunner.store?.thread(it)?.title }?.ifBlank { null } ?: tr("بپرس", "Ask")
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@AskActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(16))
                addView(p.messagesView, LinearLayout.LayoutParams(MATCH, WRAP))
            })
            // Near the top: the conversation's older messages, a page at a time, from the account.
            setOnScrollChangeListener { _, _, y, _, _ -> if (y < dp(80)) loadOlder() }
        }
        val newButton = iconButton(Icon.PLUS, tr("گفت‌وگوی تازه", "New conversation")) { openConversation(null); if (p.threadRef != null) finish() }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(iconButton(Icon.HISTORY, tr("گفت‌وگوهای قبلی", "Earlier conversations")) { startActivity(Intent(this@AskActivity, AskActivity::class.java).putExtra(EXTRA_LIST, true)) })
            addView(newButton)
        }
        val name = intent.getStringExtra(EXTRA_LIBRARY_NAME)
        val scopeText = when {
            libraryId == null -> tr("همه‌ی پرونده‌ها", "All files")
            name != null -> tr("همه‌ی «$name»", "All of “$name”")
            else -> tr("یک کتابخانه", "One library")
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar(title, actions), LinearLayout.LayoutParams(MATCH, WRAP))
            addView(chip(scopeText, Tone.MUTED), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(16); marginEnd = dp(16) })
        }
        setContentView(page(head, scroll, p.inputView))
    }

    private fun loadOlder() {
        val ref = panel?.threadRef ?: return
        if (loadingOlder || !olderMore) return
        loadingOlder = true
        AskSyncRunner.loadOlder(ref) { more ->
            loadingOlder = false
            if (more != null) olderMore = more
        }
    }

    // ---- shared

    private fun bar(title: String, action: View?) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8), 0, dp(8), 0)
        addView(iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { finish() })
        addView(text(title, MirzaTokens.Type.subtitle1).singleLine().apply { textDirection = View.TEXT_DIRECTION_ANY_RTL }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        action?.let { addView(it) }
    }

    private fun page(bar: View, body: View, bottom: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        setBackgroundColor(MirzaTokens.background)
        addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        addView(bottom, LinearLayout.LayoutParams(MATCH, WRAP))
        setOnApplyWindowInsetsListener { v, insets ->
            val top: Int; val bottomInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                top = b.top; bottomInset = b.bottom
            } else {
                @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottomInset = insets.systemWindowInsetBottom }
            }
            v.setPadding(0, top, 0, bottomInset)
            insets
        }
    }

    /** A citation: that file's page, playing from the cited moment. A file no longer in the list says so. */
    private fun openCitation(c: AskCitation) {
        openFile(c.sourceId ?: return showQuote(c), c.startMs) {
            Snack.show(this, tr("این پرونده دیگر در کتابخانه نیست.", "This file is no longer in the library."))
            showQuote(c)
        }
    }

    private fun openFile(sourceId: String, startMs: Long?, missing: () -> Unit) {
        val h = host ?: return
        io.execute {
            val key = h.keyForServerId(sourceId)
            main.post {
                if (isDestroyed) return@post
                if (key == null) missing() else startActivity(LibraryFileActivity.intent(this, key, startMs = startMs))
            }
        }
    }

    private fun showQuote(c: AskCitation) {
        MirzaDialog.show(this, c.title.ifBlank { tr("نشانی", "Source") }, c.quote, listOf(DialogButton(tr("باشد", "OK"), DialogButton.Style.PRIMARY)))
    }

    companion object {
        private const val EXTRA_THREAD = "thread"
        private const val EXTRA_NEW = "new"
        private const val EXTRA_LIST = "list"
        private const val EXTRA_ORDERS = "orders"
        private const val EXTRA_QUESTION = "question"
        private const val EXTRA_LIBRARY = "library"
        private const val EXTRA_LIBRARY_NAME = "library_name"

        fun intent(context: Context): Intent = Intent(context, AskActivity::class.java)

        /** A new conversation that starts with [question], over one library or (null) every file. */
        fun intent(context: Context, question: String, libraryId: String?, libraryName: String?): Intent =
            intent(context).putExtra(EXTRA_NEW, true).putExtra(EXTRA_QUESTION, question)
                .putExtra(EXTRA_LIBRARY, libraryId).putExtra(EXTRA_LIBRARY_NAME, libraryName)
    }
}

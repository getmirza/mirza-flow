package app.getmirza.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Runs [AgentChat] on one background thread for the whole app. While its page is open it looks for news, often when
 * something is being made; with the page closed nothing runs here (the work goes on in the account).
 */
object AgentRunner {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-agent-sync") }
    /** Files and taps do not wait behind a look for news. */
    private val hands = Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-agent-hands") }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val look = Runnable { sync() }
    private var busySince = 0L
    @Volatile private var chat: AgentChat? = null
    @Volatile private var prefs: Prefs? = null

    /** This build has an agent to talk to (test builds only, for now), and the account did not say no. */
    fun offered(context: Context, api: MirzaApi) = AppIdentity.agentUrl.isNotEmpty() && start(context, api).offered && mine()

    /**
     * What is kept here belongs to who is signed in now. Between another account's sign-in and [forgetAccount] it does
     * not: nothing is shown, and no waiting question is sent into the new account.
     */
    private fun mine(): Boolean = prefs?.let { it.userId.isNotBlank() && (it.dataOwner.isBlank() || it.dataOwner == it.userId) } == true

    @Synchronized
    fun start(context: Context, api: MirzaApi): AgentChat = chat ?: run {
        prefs = Prefs(context.applicationContext)
        AgentChat(store(context), AccountAgentServer(api)).also { chat = it; watchNetwork(context) }
    }

    /** App start, or just signed in: a question left waiting is sent now, and an open page looks for news again. */
    fun resume(context: Context, api: MirzaApi) {
        if (AppIdentity.agentUrl.isEmpty() || !api.auth.isSignedIn) return
        start(context, api)
        if (listeners.isEmpty()) sendWaiting() else sync()
    }

    private fun sendWaiting() {
        if (chat?.messages?.any { it.state == AgentMessage.State.LOCAL } == true) sync()
    }

    /** The internet came back: send what waits. Watched once for the app's life. */
    private fun watchNetwork(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = sendWaiting()
            })
        }
    }

    fun listen(listener: () -> Unit) { listeners += listener; sync() }
    fun unlisten(listener: () -> Unit) { listeners -= listener; if (listeners.isEmpty()) main.removeCallbacks(look) }

    fun ask(text: String) = change { it.ask(text) }
    fun retry(ref: String) = change { it.retry(ref) }

    private fun change(work: (AgentChat) -> List<AgentEvent>) {
        val c = chat ?: return
        work(c).forEach { (name, data) -> Monitoring.event(name, data) }
        changed()
        sync()
    }

    fun answer(ref: String, yes: Boolean, done: (Boolean) -> Unit) {
        val c = chat ?: return
        hands.execute {
            val ok = c.answer(ref, yes)
            Monitoring.event("agent_confirm", mapOf("yes" to yes, "ok" to ok))
            main.post { done(ok) }
            changed()
            sync()
        }
    }

    /** The user's switch of a standing order. */
    fun switch(order: AgentOrder, on: Boolean, done: (Boolean) -> Unit) {
        val c = chat ?: return
        hands.execute {
            // Orders are named the same in every account: a tap on the old account's list is not sent into the new one.
            val ok = mine() && c.switch(order.id, on)
            Monitoring.event("agent_order_switch", mapOf("on" to on, "ok" to ok, "why" to order.why.orEmpty()))
            main.post { done(ok) }
            // The account may have done it although its reply was lost: ask it.
            if (ok) changed() else sync()
        }
    }

    /** [done] gets the file on this phone, or null when it could not be brought. */
    fun open(context: Context, m: AgentMessage, done: (File?) -> Unit) {
        val c = chat ?: return
        val dir = files(context)
        hands.execute {
            val file = try { c.open(m, dir) } catch (e: IOException) { null }
            main.post { done(file) }
        }
    }

    /** Blocking. Signed out, or another account signed in: nothing of the old one stays on this phone. */
    fun forgetAccount(context: Context) {
        // Behind what is running in both threads, so a late answer or download cannot write the old account's back.
        hands.submit {
            io.submit { chat?.forget() ?: store(context).delete() }.get()
            files(context).deleteRecursively()
        }.get()
        changed()
    }

    private fun store(context: Context) = File(context.filesDir, "agent/chat.json")
    /** Inside the one folder of made files the app may share with other apps. */
    private fun files(context: Context) = File(context.filesDir, "exports/agent")

    private fun sync() {
        val c = chat ?: return
        main.removeCallbacks(look)
        io.execute {
            if (!mine()) { changed(); return@execute }
            runCatching { c.sync() }
                .onSuccess { list -> list.forEach { (name, data) -> Monitoring.event(name, data) } }
                .onFailure { Monitoring.event("agent_sync_failed", mapOf("error" to it::class.java.simpleName)) }
            changed()
            main.post { again(c) }
        }
    }

    private fun again(c: AgentChat) {
        main.removeCallbacks(look)
        if (listeners.isEmpty() || !c.offered) return
        val now = System.currentTimeMillis()
        if (!c.working) busySince = 0 else if (busySince == 0L) busySince = now
        main.postDelayed(look, when {
            c.offline || c.down -> 10_000L
            !c.working -> 20_000L
            now - busySince < 60_000 -> 2_000L
            else -> 5_000L
        })
    }

    private fun changed() = main.post { listeners.forEach { it() } }
}

package app.getmirza.library

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Monitoring
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs [AskSync] on one background thread for the whole app, so a question keeps going when its page is closed,
 * and tells open pages when the phone's copy changed. It syncs when a page opens, after each question, and when the
 * internet comes back.
 */
object AskSyncRunner {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-ask-sync") }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val watching = AtomicBoolean(false)
    @Volatile private var sync: AskSync? = null
    @Volatile var store: AskStore? = null
        private set
    /** A question is being asked right now (the page shows «در حال نوشتن پاسخ…»). */
    @Volatile var asking = false
        private set
    /** The last flush found no internet: waiting questions say so. */
    @Volatile var offline = false
        private set
    private var busyRetries = 0
    private const val BUSY_WAIT_MS = 20_000L
    private const val MAX_BUSY_RETRIES = 15

    fun start(context: Context, api: MirzaApi): AskSync {
        sync?.let { return it }
        synchronized(this) {
            sync?.let { return it }
            val db = AskDb.get(context)
            val s = AskSync(db, AccountAskServer(api))
            adoptOld(File(context.filesDir, "ask"), s)
            store = db
            sync = s
            watchNetwork(context)
            return s
        }
    }

    /**
     * Blocking. Another account signed in: the conversations kept here are removed on the sync thread itself, after
     * any flush in progress, so nothing of the old account is sent once this returns. Open pages are told.
     */
    fun forgetAccount(context: Context) {
        io.submit { AskDb.get(context).forgetAccount() }.get()
        changed()
    }

    fun listen(listener: () -> Unit) { listeners += listener }
    fun unlisten(listener: () -> Unit) { listeners -= listener }

    /** A local change, made at once on the caller's thread (a short database write), then told to the account. */
    fun change(work: (AskSync) -> Unit) {
        val s = sync ?: return
        runCatching { work(s) }
        changed()
        io.execute { flushNow(s) }
    }

    /**
     * App start: questions or changes left waiting when the app was closed are sent now, without opening «بپرس».
     * Does nothing when nothing waits.
     */
    fun resume(context: Context, api: MirzaApi) {
        if (!api.auth.isSignedIn) return
        io.execute {
            val s = start(context, api)
            val waiting = store?.inState(StoredMessage.State.PENDING)?.isNotEmpty() == true ||
                store?.dirtyThreads()?.isNotEmpty() == true || store?.inState(StoredMessage.State.LOCAL)?.isNotEmpty() == true
            if (waiting) flushNow(s)
        }
    }

    /** Brings the account's conversations, then sends what waits here. */
    fun refresh() {
        val s = sync ?: return
        io.execute { s.pull(); changed(); flushNow(s) }
    }

    /** Scrolling up in a conversation: its next older page from the account. [done] gets whether there is more. */
    fun loadOlder(threadRef: String, done: (Boolean?) -> Unit) {
        val s = sync ?: return
        io.execute {
            val more = s.loadOlder(threadRef)
            changed()
            main.post { done(more) }
        }
    }

    private fun flushNow(s: AskSync) {
        asking = store?.inState(StoredMessage.State.PENDING)?.isNotEmpty() == true
        changed()
        val result = runCatching { s.flush() }
            .onFailure { Monitoring.event("ask_sync_failed", mapOf("error" to (it::class.java.simpleName))) }
            .getOrNull()
        asking = false
        offline = result?.offline == true
        // Another request is still answering a question: look again shortly (it stores the answer; asking again
        // then returns it free).
        if (result?.busy == true && busyRetries++ < MAX_BUSY_RETRIES) main.postDelayed({ io.execute { flushNow(s) } }, BUSY_WAIT_MS)
        if (result?.busy != true) busyRetries = 0
        if (result != null && (result.asked > 0 || result.offline)) {
            Monitoring.event("ask_sync", mapOf("asked" to result.asked, "offline" to result.offline))
        }
        changed()
    }

    private fun changed() = main.post { listeners.forEach { it() } }

    /** The internet came back: send what waits. Watched once for the app's life. */
    private fun watchNetwork(context: Context) {
        if (!watching.compareAndSet(false, true)) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val waiting = store?.inState(StoredMessage.State.PENDING)?.isNotEmpty() == true || store?.dirtyThreads()?.isNotEmpty() == true
                    if (waiting) sync?.let { s -> io.execute { flushNow(s) } }
                }
            })
        }
    }

    /**
     * Before 0.23 the phone kept one conversation per library in `files/ask/library*.json`: each becomes a saved
     * conversation (and goes to the account), then the file is removed. A file's own conversation is left alone.
     */
    private fun adoptOld(dir: File, s: AskSync) {
        val files = dir.listFiles { f -> f.name.startsWith("library") && f.name.endsWith(".json") } ?: return
        for (f in files) {
            val messages = runCatching { AskJson.fromJson(f.readText()) }.getOrDefault(emptyList())
            val libraryId = f.name.removeSuffix(".json").removePrefix("library").removePrefix("-").ifBlank { null }
            s.adopt(f.name + ":" + f.lastModified(), libraryId, messages, f.lastModified())
            f.delete()
            Monitoring.event("ask_adopted", mapOf("messages" to messages.size))
        }
    }
}

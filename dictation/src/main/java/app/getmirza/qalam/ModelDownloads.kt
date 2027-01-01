package app.getmirza.qalam

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The offline model download, one at a time for the whole app (owner, 17 Nov: downloaded and missing models must
 * not get mixed up, a download comes in pieces because the user's internet may break, and the user can still choose
 * meanwhile). It lives outside the settings page, so leaving and coming back shows the same download, and the
 * other models stay usable while it runs. Stopping or a broken link keeps the pieces already on the phone; the
 * next try continues from there ([OfflineModel.download]).
 *
 * When a download ends, the model is used only if it is still the one the user wants for its language ([want]):
 * picking another model during the download keeps that choice. The spoken language is never changed by it.
 */
object ModelDownloads {
    /** [fraction] is 0..1, or null while the size is not known yet. */
    data class State(val modelId: String, val fraction: Float?, val fallback: Boolean = false)

    @Volatile var state: State? = null
        private set

    /** The last failure of each model, shown on its row until it is tried again. */
    val errors = ConcurrentHashMap<String, String>()

    /** The models whose last download the person stopped: it does not go on by itself, only when it is started again. */
    val stoppedByUser: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Called on the main thread after any change; [finished] is the model that just became ready, if any. */
    fun interface Listener { fun changed(finished: OfflineModelSpec?) }

    private val listeners = CopyOnWriteArraySet<Listener>()
    private val wanted = ConcurrentHashMap<String, String>()
    private val main = Handler(Looper.getMainLooper())
    private val slotLock = ReentrantLock()
    private val slotChanged = slotLock.newCondition()
    @Volatile private var stopping = false

    internal fun isStopping(): Boolean = stopping

    fun listen(l: Listener) = listeners.add(l)
    fun unlisten(l: Listener) = listeners.remove(l)

    /** The user picked [model] for its language (used now, or wanted once its download ends). */
    fun want(model: OfflineModelSpec) { wanted[model.language] = model.id }

    /** Starts [model]'s download; false when another one is running. [isCancelled] ends it without an error; what came stays. */
    fun start(context: Context, model: OfflineModelSpec, isCancelled: () -> Boolean = { false }): Boolean {
        val app = context.applicationContext
        val kept = acquire(app, model) ?: return false
        Thread({
            execute(app, model, kept, recordError = true, notifyFinished = true, isCancelled = isCancelled, onProgress = {})
        }, "mirza-offline-download").start()
        return true
    }

    internal sealed interface WorkerOutcome {
        data object BUSY : WorkerOutcome
        data object READY : WorkerOutcome
        data class STOPPED(val byUser: Boolean) : WorkerOutcome
        data class FAILED(val error: Exception) : WorkerOutcome
    }

    /** Blocking entry point for [OfflineFallbackWorker]; shares the single download slot with [start]. */
    internal fun runForWorker(
        context: Context,
        model: OfflineModelSpec,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): WorkerOutcome {
        val app = context.applicationContext
        val kept = acquire(app, model, waitForStoppingMs = 3_000L, isCancelled = isCancelled, fallback = true)
            ?: return if (isCancelled()) WorkerOutcome.STOPPED(byUser = false) else WorkerOutcome.BUSY
        return execute(app, model, kept, recordError = false, notifyFinished = false, isCancelled = isCancelled, onProgress = onProgress)
    }

    private fun acquire(
        app: Context,
        model: OfflineModelSpec,
        waitForStoppingMs: Long = 0L,
        isCancelled: () -> Boolean = { false },
        fallback: Boolean = false,
    ): Long? {
        val deadline = if (waitForStoppingMs > 0L) System.currentTimeMillis() + waitForStoppingMs else 0L
        slotLock.withLock {
            while (state != null) {
                val canWait = waitForStoppingMs > 0L && (stopping || state?.modelId == model.id) && !isCancelled()
                val remaining = deadline - System.currentTimeMillis()
                if (!canWait || remaining <= 0L) return null
                runCatching { slotChanged.await(minOf(remaining, 200L), TimeUnit.MILLISECONDS) }
            }
            state = State(model.id, null, fallback)
            stopping = false
        }
        errors.remove(model.id)
        stoppedByUser.remove(model.id)
        want(model)
        val kept = OfflineModel.bytesOnPhone(app, model)
        Monitoring.event("offline_download_start", mapOf("model" to model.id, "kept_bytes" to kept))
        post(null)
        return kept
    }

    private fun execute(
        app: Context,
        model: OfflineModelSpec,
        kept: Long,
        recordError: Boolean,
        notifyFinished: Boolean = true,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ): WorkerOutcome {
        val started = System.currentTimeMillis()
        var shown = -1
        var ready = false
        try {
            val failureOutcome = try {
                OfflineSetup.download(app, isCancelled = { stopping || isCancelled() }, model = model, andUse = false) { p ->
                    val percent = if (p < 0) -1 else (p * 100).toInt()
                    if (percent != shown) {
                        shown = percent
                        state = state?.copy(fraction = p.takeIf { it >= 0 })
                        post(null)
                    }
                    onProgress(p)
                }
                null
            } catch (e: Exception) {
                val cancelledByCaller = isCancelled()
                if (stopping || cancelledByCaller) {
                    if (stopping) {
                        Monitoring.event("offline_download_stopped", mapOf("model" to model.id, "kept_bytes" to OfflineModel.bytesOnPhone(app, model)))
                    }
                    WorkerOutcome.STOPPED(byUser = stopping)
                } else {
                    if (recordError) {
                        Report.problem("offline_download_failed", "model=${model.id}: ${e.message ?: e::class.java.simpleName}", e)
                        errors[model.id] = UserErrors.text(e, tr("دانلود نشد", "Download failed"))
                    }
                    WorkerOutcome.FAILED(e)
                }
            }
            if (failureOutcome != null) return failureOutcome
            ready = !stopping && !isCancelled() && OfflineModel.isReady(app, model)
            if (ready) {
                Monitoring.event("offline_download_done", mapOf("model" to model.id, "ms" to (System.currentTimeMillis() - started), "kept_bytes" to kept))
                // Used when the user still wants it, or when the language has nothing else on the phone.
                val inUse = OfflineModels.current(app, model.language)
                if (wanted[model.language] == model.id || !OfflineModel.isReady(app, inUse)) OfflineSetup.use(app, model, setLanguage = false)
                return WorkerOutcome.READY
            }
            return WorkerOutcome.STOPPED(byUser = stopping)
        } finally {
            slotLock.withLock {
                if (stopping && !ready) stoppedByUser += model.id
                state = null
                stopping = false
                slotChanged.signalAll()
            }
            post(model.takeIf { ready && notifyFinished })
        }
    }

    /** Stops the download in progress; what came stays on the phone for the next try. */
    fun stop() {
        slotLock.withLock {
            stopping = true
            slotChanged.signalAll()
        }
    }

    private fun post(finished: OfflineModelSpec?) = main.post { listeners.forEach { it.changed(finished) } }
}

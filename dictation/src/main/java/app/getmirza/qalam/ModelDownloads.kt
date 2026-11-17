package app.getmirza.qalam

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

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
    data class State(val modelId: String, val fraction: Float?)

    @Volatile var state: State? = null
        private set

    /** The last failure of each model, shown on its row until it is tried again. */
    val errors = ConcurrentHashMap<String, String>()

    /** Called on the main thread after any change; [finished] is the model that just became ready, if any. */
    fun interface Listener { fun changed(finished: OfflineModelSpec?) }

    private val listeners = CopyOnWriteArraySet<Listener>()
    private val wanted = ConcurrentHashMap<String, String>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var stopping = false

    fun listen(l: Listener) = listeners.add(l)
    fun unlisten(l: Listener) = listeners.remove(l)

    /** The user picked [model] for its language (used now, or wanted once its download ends). */
    fun want(model: OfflineModelSpec) { wanted[model.language] = model.id }

    /** Starts [model]'s download; false when another one is running. */
    fun start(context: Context, model: OfflineModelSpec): Boolean {
        synchronized(this) {
            if (state != null) return false
            state = State(model.id, null)
            stopping = false
        }
        val app = context.applicationContext
        errors.remove(model.id)
        want(model)
        val kept = OfflineModel.bytesOnPhone(app, model)
        Monitoring.event("offline_download_start", mapOf("model" to model.id, "kept_bytes" to kept))
        post(null)
        Thread({
            val started = System.currentTimeMillis()
            var shown = -1
            val error = try {
                OfflineSetup.download(app, isCancelled = { stopping }, model = model, andUse = false) { p ->
                    val percent = if (p < 0) -1 else (p * 100).toInt()
                    if (percent != shown) {
                        shown = percent
                        state = State(model.id, p.takeIf { it >= 0 })
                        post(null)
                    }
                }
                null
            } catch (e: Exception) {
                if (stopping) {
                    Monitoring.event("offline_download_stopped", mapOf("model" to model.id, "kept_bytes" to OfflineModel.bytesOnPhone(app, model)))
                    null
                } else {
                    Report.problem("offline_download_failed", "model=${model.id}: ${e.message ?: e::class.java.simpleName}", e)
                    UserErrors.text(e, tr("دانلود نشد", "Download failed"))
                }
            }
            val ready = error == null && !stopping && OfflineModel.isReady(app, model)
            if (ready) {
                Monitoring.event("offline_download_done", mapOf("model" to model.id, "ms" to (System.currentTimeMillis() - started), "kept_bytes" to kept))
                // Used when the user still wants it, or when the language has nothing else on the phone.
                val inUse = OfflineModels.current(app, model.language)
                if (wanted[model.language] == model.id || !OfflineModel.isReady(app, inUse)) OfflineSetup.use(app, model, setLanguage = false)
            }
            if (error != null) errors[model.id] = error
            state = null
            post(model.takeIf { ready })
        }, "mirza-offline-download").start()
        return true
    }

    /** Stops the download in progress; what came stays on the phone for the next try. */
    fun stop() { stopping = true }

    private fun post(finished: OfflineModelSpec?) = main.post { listeners.forEach { it.changed(finished) } }
}

package app.getmirza.qalam

import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Where the outbox keeps its items (app-private file in the app). */
interface QualityStore {
    fun read(): String?
    fun write(text: String)
    fun delete()
}

/** A file, written through a temporary file so a cut write never leaves half a file. */
class FileQualityStore(private val file: File) : QualityStore {
    override fun read(): String? = if (file.exists()) file.readText() else null

    override fun write(text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(file)
    }

    override fun delete() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }
}

/** The single daemon thread that runs the outbox and the telemetry sends. */
fun qualityWorker(): Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "quality-outbox").apply { isDaemon = true } }

/**
 * Summaries waiting for the server. Items are kept as their JSON strings, oldest first, bounded to [maxItems]
 * (the oldest go first), saved in [store] after every change. A send is `{"items":[...]}` with up to [batch] items,
 * the same items again after a failure (the ids are stable, so the server can drop duplicates).
 * Failed sends back off 30 s, 60 s, ... up to 1 h; a send is tried again only when a later [flush] finds it due.
 * [allowed] is checked before every send; a clear (consent or flag off) drops the items and the file.
 * Everything runs on [worker]; no call blocks or throws into the caller.
 */
class QualityOutbox(
    private val store: QualityStore,
    private val allowed: () -> Boolean,
    private val send: (json: String) -> Boolean,
    private val clock: QualityClock,
    private val worker: Executor = qualityWorker(),
    private val maxItems: Int = QualityConfig.MAX_QUEUE,
    private val batch: Int = QualityConfig.BATCH,
) {
    // Touched on the worker thread only.
    private val items = ArrayList<String>()
    private val dropped = java.util.concurrent.atomic.AtomicLong()
    private val failed = java.util.concurrent.atomic.AtomicLong()
    fun health() = mapOf("dropped" to dropped.getAndSet(0), "send_failures" to failed.getAndSet(0))
    private var failures = 0
    private var nextAttemptMs = 0L

    init {
        task { items.addAll(load()) }
    }

    fun add(item: String) = task {
        items += item
        while (items.size > maxItems) { items.removeAt(0); dropped.incrementAndGet() }
        persist()
    }

    /** Sends what waits, if allowed and due. */
    fun flush() = task { drain() }

    /** Drops every item and the saved file; nothing is sent afterwards until new items are added. */
    fun clear() = task {
        items.clear()
        health()
        failures = 0
        nextAttemptMs = 0L
        store.delete()
    }

    /** Drops the waiting items for which [match] is true (the detailed trace when its box is unticked). */
    fun drop(match: (String) -> Boolean) = task {
        if (items.removeAll(match)) persist()
    }

    private fun task(block: () -> Unit) {
        worker.execute {
            try {
                block()
            } catch (_: Exception) {
                // Telemetry never fails the keyboard: a broken file or a send that throws keeps the items.
            }
        }
    }

    private fun drain() {
        while (items.isNotEmpty() && allowed() && clock.nowMs() >= nextAttemptMs) {
            val part = items.take(batch)
            val ok = try {
                send("{\"items\":[" + part.joinToString(",") + "]}")
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                failed.incrementAndGet()
                failures++
                nextAttemptMs = clock.nowMs() + backoffMs(failures)
                return
            }
            failures = 0
            nextAttemptMs = 0L
            repeat(part.size) { items.removeAt(0) }
            persist()
        }
    }

    private fun backoffMs(n: Int): Long =
        minOf(QualityConfig.BACKOFF_MIN_MS * (1L shl minOf(n - 1, 20)), QualityConfig.BACKOFF_MAX_MS)

    private fun persist() {
        if (items.isEmpty()) store.delete() else store.write(JSONArray(items).toString())
    }

    private fun load(): List<String> = try {
        val raw = store.read() ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).map { arr.getString(it) }.takeLast(maxItems)
    } catch (_: Exception) {
        emptyList()
    }
}

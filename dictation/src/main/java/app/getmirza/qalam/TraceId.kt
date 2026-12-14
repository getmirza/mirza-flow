package app.getmirza.qalam

import java.util.UUID

/** Where the trace id is saved (the app's private preferences). */
interface TraceIdStorage {
    var id: String?
    var createdAtMs: Long
}

/**
 * The random id that ties one install's detailed traces together (docs/KEYBOARD_TRACE_V2_2026-12.md, section b). It is
 * not an account id, a device id or derived from either. It is made when first asked for, replaced after
 * [QualityConfig.TRACE_ID_MAX_AGE_MS], and deleted by [clear] when the person unticks the box (a later tick makes a
 * new, unrelated one). [now] is wall-clock time in ms.
 */
class TraceIdKeeper(
    private val storage: TraceIdStorage,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    fun current(): String {
        val t = now()
        val id = storage.id
        if (id != null && t - storage.createdAtMs in 0..QualityConfig.TRACE_ID_MAX_AGE_MS) return id
        return newId().also {
            storage.id = it
            storage.createdAtMs = t
        }
    }

    fun clear() {
        storage.id = null
        storage.createdAtMs = 0L
    }
}

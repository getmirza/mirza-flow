package app.getmirza.qalam

import java.util.UUID
import java.util.concurrent.Executor

/**
 * What the keyboards call. Every count and every send needs all of: [flagEnabled] (build flag, default off in the
 * keyboards), [consent] (the separate `mirza_quality_stats` switch) and [signedIn]. A period in a sensitive field is
 * never counted ([inputStarted] with true, or [fieldTurnedSensitive] mid-period, which discards the period).
 * Hooks are one-liners; a hook with a gate off does nothing.
 *
 * A typing period ends at [inputEnded] (keyboard closed, field changed) or after [QualityConfig.IDLE_FLUSH_MS] without
 * a hook: the idle check runs on the next hook, so no timer is needed.
 */
class QualityTelemetry(
    private val flagEnabled: () -> Boolean = { false },
    private val consent: () -> Boolean,
    private val signedIn: () -> Boolean,
    private val keyboard: String,
    private val appVersion: String,
    private val clock: QualityClock,
    store: QualityStore,
    send: (json: String) -> Boolean,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    worker: Executor = qualityWorker(),
) {
    private fun enabled(): Boolean = flagEnabled() && consent() && signedIn()

    private val outbox = QualityOutbox(store, ::enabled, send, clock, worker)
    private val acc = QualityAccumulator(clock, keyboard, appVersion, newId)
    private var blocked = false
    private var lastMs: Long? = null

    init {
        // Flag or consent off: the saved queue is deleted at once.
        if (!flagEnabled() || !consent()) outbox.clear()
    }

    /** A new input context (keyboard opened, field changed). The last period is summarised first. */
    fun inputStarted(sensitive: Boolean) {
        endPeriod()
        blocked = sensitive
    }

    /** Keyboard closed or field changed: summarise and send what waits. */
    fun inputEnded() {
        endPeriod()
        outbox.flush()
    }

    /** The field turned sensitive mid-period: the period is discarded, not sent. */
    fun fieldTurnedSensitive() {
        acc.sensitive()
        blocked = true
        lastMs = null
    }

    /** Signed out: memory and the saved queue are dropped; nothing more is sent until a new period is counted. */
    fun signedOut() {
        acc.sensitive()
        lastMs = null
        outbox.clear()
    }

    /** Call when the consent switch is turned off: memory and outbox are cleared and nothing more is sent. */
    fun setConsent(on: Boolean) {
        if (on) return
        acc.sensitive()
        lastMs = null
        outbox.clear()
    }

    fun typed(text: String) = act { typed(text) }
    fun deleted(count: Int) = act { deleted(count) }
    fun keyEvent() = act { keyEvent() }
    fun caretMoved() = act { caretMoved() }
    fun swipeAttempt() = act { swipeAttempt() }
    fun swipeInserted(chars: Int) = act { swipeInserted(chars) }
    fun swipePickedOther() = act { swipePickedOther() }
    fun swipeDeletedFirstBackspace() = act { swipeDeletedFirstBackspace() }
    fun pasted(text: String) = act { pasted(text) }
    fun voiceInserted(text: String) = act { voiceInserted(text) }
    fun mirzaEditorWordRewrite(before: String, after: String) = act { mirzaEditorWordRewrite(before, after) }

    /** One dictation turn. Its summary is kept only if the gates hold when the turn ends. */
    fun voiceTurn(): VoiceTurn = VoiceTurn(clock, keyboard, appVersion, newId) { s ->
        if (!blocked && enabled()) {
            QualityJson.serialise(s)?.let {
                outbox.add(it)
                outbox.flush()
            }
        }
    }

    private fun act(block: QualityAccumulator.() -> Unit) {
        if (blocked || !enabled()) return
        val now = clock.nowMs()
        lastMs?.let { if (now - it > QualityConfig.IDLE_FLUSH_MS) endPeriod() }
        lastMs = now
        acc.block()
        // A trace that reached its size goes out at once; the next one starts empty.
        if (acc.traceFull()) acc.takeTrace()?.let { queue(it) }
    }

    private fun endPeriod() {
        val trace = acc.takeTrace()
        val s = acc.flush()
        lastMs = null
        if (enabled()) {
            if (s != null) queue(s)
            if (trace != null) queue(trace)
        }
    }

    private fun queue(s: QualitySummary) {
        if (enabled()) QualityJson.serialise(s)?.let { outbox.add(it) }
    }
}

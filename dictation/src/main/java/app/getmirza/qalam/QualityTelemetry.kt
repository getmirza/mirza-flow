package app.getmirza.qalam

import java.util.UUID
import java.util.concurrent.Executor

/**
 * What the keyboards call. Every count and every send needs all of: [flagEnabled] (build flag, default off in the
 * keyboards), [consent] (the separate `mirza_quality_stats_v3_actions` switch) and [signedIn]. A period in a sensitive field is
 * never counted ([inputStarted] with true, or [fieldTurnedSensitive] mid-period, which discards the period).
 * Hooks are one-liners; a hook with a gate off does nothing.
 *
 * The detailed trace (docs/KEYBOARD_TRACE_V2_2026-12.md) has its own gates, all of: [flagEnabled], [detailConsent]
 * (the separate `mirza_quality_detail` box, default off), [signedIn] (only so the server can authenticate and rate limit;
 * the account is never part of the data) and a field [TraceFieldGate] allows (set by [inputStarted]). Nothing of it is
 * kept or sent when the box is not ticked; unticking it drops what is in memory and what waits in the outbox.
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
    private val detailConsent: () -> Boolean = { false },
    private val traceId: () -> String? = { null },
    envProvider: () -> TraceEnv? = { null },
    private val worker: Executor = qualityWorker(),
    private val aggregateOnly: Boolean = false,
    private val device: String = "unknown",
    private val os: Int = 0,
    private val model: String = "unknown",
    private val network: () -> String = { "unknown" },
) {
    private fun enabled(): Boolean = flagEnabled() && consent() && signedIn()
    private fun detailOn(): Boolean = !aggregateOnly && flagEnabled() && detailConsent() && signedIn()

    private val outbox = QualityOutbox(store, { enabled() || detailOn() }, send, clock, worker)
    private val acc = QualityAccumulator(clock, keyboard, appVersion, !aggregateOnly, newId).apply { if (aggregateOnly) actions = QualityActions(clock) }
    private val trace = KeyTraceAccumulator(clock, keyboard, appVersion, newId, traceId, envProvider)
    private var blocked = aggregateOnly
    private var session: QualitySession? = null
    private var debugUntil = 0L
    private val debug = QualityAccumulator(clock, keyboard, appVersion, false, newId)
    private val debugCounts = mutableMapOf<String, Long>()
    fun debugEnabled() = clock.nowMs() < debugUntil
    fun setDebug(on: Boolean) {
        debug.sensitive()
        debugCounts.clear()
        debugUntil = if (on) clock.nowMs() + 300_000 else 0
    }
    fun debugReport(): String {
        if (!debugEnabled()) { setDebug(false); return "" }
        saveDebug()
        return debugCounts.entries.joinToString("\n") { "${it.key}: ${it.value}" }
    }
    private fun saveDebug() {
        if (debugUntil == 0L) return
        if (!debugEnabled()) return setDebug(false)
        debug.flush()?.counts?.forEach { (key, count) ->
            if (count > 0) debugCounts[key] = (debugCounts[key] ?: 0) + count
        }
        debug.sensitive()
    }
    private var lastMs: Long? = null
    private var detailField: String? = null
    private var detailLastMs: Long? = null

    init {
        if (aggregateOnly) outbox.drop { !it.contains("\"schema\":3") }
        // Flag off: the saved queue is deleted at once. Consent or the detail box off: that part of it is.
        if (!flagEnabled()) outbox.clear() else {
            if (!consent()) outbox.drop { !isKeytrace(it) }
            if (!detailConsent()) outbox.drop(::isKeytrace)
        }
    }

    /**
     * A new input context (keyboard opened, field changed). The last period is summarised first. [detailField] is the
     * field class from [TraceFieldGate.fieldClass], null when the detailed trace may not record here; [lang] is the
     * letters page's language.
     */
    fun inputStarted(sensitive: Boolean, detailField: String? = null, lang: String = "other", hostPackage: String? = null, structured: Boolean = false) {
        endPeriod()
        blocked = sensitive
        acc.actions?.startField()
        session = if (aggregateOnly && !sensitive) QualitySession(newId(),
            when (lang) { "en", "fa", "unknown" -> lang; else -> "other" },
            if (structured) "structured" else "prose", device, os, model) else null
        session?.let { field ->
            if (enabled()) worker.execute {
                if (enabled()) field.network = runCatching(network).getOrDefault("unknown")
            }
        }
        this.detailField = if (aggregateOnly || sensitive) null else detailField
        this.detailField?.let { trace.context(lang, it, HostApps.classify(hostPackage)) }
    }

    /** Keyboard closed or field changed: summarise and send what waits. */
    fun inputEnded() {
        endPeriod()
        if (aggregateOnly) { blocked = true; session = null }
        outbox.flush()
    }

    /** The field turned sensitive mid-period: the period is discarded, not sent. */
    fun fieldTurnedSensitive() {
        session = null
        setDebug(false)
        acc.sensitive()
        trace.discard()
        blocked = true
        detailField = null
        lastMs = null
        detailLastMs = null
    }

    /** Signed out: memory and the saved queue are dropped; nothing more is sent until a new period is counted. */
    fun signedOut() {
        session = null
        setDebug(false)
        acc.sensitive()
        trace.discard()
        lastMs = null
        detailLastMs = null
        outbox.clear()
    }

    /** Call when the consent switch is turned off: memory and outbox are cleared and nothing more is sent. */
    fun setConsent(on: Boolean) {
        if (on) return
        session = null
        setDebug(false)
        acc.sensitive()
        lastMs = null
        if (detailConsent()) outbox.drop { !isKeytrace(it) } else outbox.clear()
    }

    /** Call when the detail box is unticked: the trace in memory and the detailed items in the outbox are deleted. */
    fun setDetailConsent(on: Boolean) {
        if (on) return
        trace.discard()
        detailLastMs = null
        outbox.drop(::isKeytrace)
    }

    fun typed(text: String) { act { typed(text) }; det { typed(text) } }
    fun deleted(count: Int, word: Boolean = false) { act { deleted(count, word) }; det { deleted(count) } }
    fun keyEvent() = act { keyEvent() }
    fun caretMoved() { act { caretMoved() }; det { caretMoved() } }
    fun autoApplied() = act { autoApplied() }
    fun confirmedRestore() = act { confirmedRestore() }
    fun returnToKeys() = act { returnToKeys() }
    fun autoReversed() = act { autoReversed() }
    fun suggestions(shown: Boolean) = act { suggestions(shown) }
    fun swipeAttempt() = act { swipeAttempt() }
    fun swipeInserted(chars: Int) { act { swipeInserted(chars) }; det { textChangedElsewhere() } }
    fun swipePickedOther() = act { swipePickedOther() }
    fun suggestionPicked(chars: Int) = act { suggestionPicked(chars) }
    fun swipeDeletedFirstBackspace() = act { swipeDeletedFirstBackspace() }
    fun redo(origin: String, outcome: String) = act { redo(origin, outcome) }
    fun pasted(text: String) { act { pasted(text) }; det { textChangedElsewhere() } }
    fun voiceInserted(text: String) { act { voiceInserted(text) }; det { textChangedElsewhere(voice = true) } }

    // The detailed trace only (key identity, where the finger was, suggestions, how long a key took).
    /** [dxPct] and [dyPct]: the touch's distance from the key's centre in percent of its size; null when not known. */
    fun keyTap(label: String, dxPct: Int?, dyPct: Int?) = det { keyTap(label, dxPct, dyPct) }
    fun keyLatency(ms: Long) = det { keyLatency(ms) }

    /** One UI action of a keyboard screen (emoji, language, clipboard, voice, settings, hide); see [UiTaxonomy.ACTIONS]. */
    fun uiAction(name: String) = det { uiAction(name) }
    fun suggestionAccepted() = det { suggestionAccepted() }
    fun suggestionRejected() = det { suggestionRejected() }

    /** A suggestion was put in the field: what the trace knows of the typed text is no longer true. */
    fun textChangedElsewhere() = det { textChangedElsewhere() }
    fun mirzaEditorWordRewrite(before: String, after: String) = act { mirzaEditorWordRewrite(before, after) }

    /** One dictation turn. Its summary is kept only if the gates hold when the turn ends. */
    fun voiceTurn(): VoiceTurn {
        val started = session
        val allowed = !blocked && enabled()
        if (aggregateOnly && allowed) act { voiceStarted() }
        return VoiceTurn(clock, keyboard, appVersion, newId, onStage = { uiAction(it) }) { s ->
            if (allowed && !blocked && enabled() && (!aggregateOnly || started != null && started === session)) {
                if (s.stages.last() in setOf("failed", "cancel")) act { voiceInterrupted() }
                queue(s)
                outbox.flush()
            }
        }
    }

    private fun act(block: QualityAccumulator.() -> Unit) {
        if (blocked) return
        if (debugUntil != 0L) { if (debugEnabled()) debug.block() else setDebug(false) }
        if (!enabled()) return
        val now = clock.nowMs()
        lastMs?.let { if (now - it > QualityConfig.IDLE_FLUSH_MS) endPeriod() }
        lastMs = now
        acc.block()
        if (acc.actions?.ready() == true) acc.flush(partial = true)?.let(::queue)
        // A trace that reached its size goes out at once; the next one starts empty.
        if (acc.traceFull()) acc.takeTrace()?.let { queue(it) }
    }

    /** Runs [block] on the detailed trace only when every gate of it holds. */
    private fun det(block: KeyTraceAccumulator.() -> Unit) {
        if (detailField == null || !detailOn()) return
        val now = clock.nowMs()
        detailLastMs?.let { if (now - it > QualityConfig.IDLE_FLUSH_MS) endDetail() }
        detailLastMs = now
        trace.block()
        if (trace.full()) endDetail()
    }

    private fun endDetail() {
        val s = trace.take()
        detailLastMs = null
        if (s != null && detailOn()) QualityJson.serialise(s)?.let { outbox.add(it) }
    }

    private fun endPeriod() {
        saveDebug()
        val s = acc.flush()
        val behaviour = acc.takeTrace()
        lastMs = null
        if (enabled()) {
            if (s != null) queue(s)
            if (behaviour != null) queue(behaviour)
        }
        endDetail()
    }

    private fun isKeytrace(item: String) = item.contains("\"kind\":\"keytrace\"")

    private fun queue(s: QualitySummary) {
        if (!enabled()) return
        if (aggregateOnly && (session == null || s.kind == "trace")) return
        val item = if (aggregateOnly && s.kind == "typing") s.copy(counts = s.counts + outbox.health()) else s
        QualityJson.serialise(item, session)?.let { outbox.add(it) }
    }
}

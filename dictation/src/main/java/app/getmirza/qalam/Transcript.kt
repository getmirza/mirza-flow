package app.getmirza.qalam

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.util.Locale

/** One message from `WS /transcribes/realtime` (see ai-toolkit transcribe README). */
sealed interface ServerMessage {
    data class Partial(val text: String, val pieces: List<TimedPiece>? = null) : ServerMessage
    /**
     * [pieces]: the recogniser's pieces of the text with their times (Soniox tokens, ms from the link's first audio),
     * when the server sent them; [OnlineVoiceFilter] leaves out the words of someone else.
     */
    data class Final(val text: String, val pieces: List<TimedPiece>? = null) : ServerMessage
    data class Finished(val taskUid: String?) : ServerMessage
    /** [code] is the server's `error_code` when it sent one ("insufficient_quota", "subscription_exhausted", ...). */
    data class Error(val detail: String, val code: String? = null) : ServerMessage {
        /** The dictation was refused because nothing pays for it: no hours of a package and no coins. */
        val noCredit: Boolean get() = code == "insufficient_quota" || code == "subscription_exhausted"
    }
    /**
     * How a dictation that said `purpose: "dictation"` is paid: `billing` is "subscription" (the user's hours) or
     * "coin"; [reason] says why not the subscription ("session_limit": two subscription dictations already run;
     * "no_seconds": no hours left).
     */
    data class Session(val billing: String, val reason: String?, val secondsLeft: Long?) : ServerMessage
    /** How much of this link's audio the server has received, in ms (sent every half second while audio comes). */
    data class Progress(val receivedMs: Long) : ServerMessage
    data object Unknown : ServerMessage
}

fun parseServerMessage(raw: String): ServerMessage {
    val json = try {
        JSONObject(raw)
    } catch (_: Exception) {
        return ServerMessage.Unknown
    }
    return when (json.optString("type")) {
        "partial" -> ServerMessage.Partial(json.optString("text"), timedPieces(json.optJSONArray("tokens")))
        "final" -> ServerMessage.Final(json.optString("text"), timedPieces(json.optJSONArray("tokens")))
        "progress" -> ServerMessage.Progress(json.optLong("received_ms"))
        "finished" -> ServerMessage.Finished(json.optString("task_uid").ifEmpty { null })
        "error" -> ServerMessage.Error(
            json.optString("detail").ifEmpty { "error" },
            json.optString("error_code").ifEmpty { null }.takeUnless { json.isNull("error_code") },
        )
        "session" -> ServerMessage.Session(
            billing = json.optString("billing"),
            reason = json.optString("reason").ifEmpty { null }.takeUnless { json.isNull("reason") },
            secondsLeft = if (json.has("seconds_left")) json.optLong("seconds_left") else null,
        )
        else -> ServerMessage.Unknown
    }
}

/** One piece of a final text and when it was said, in ms from the link's first audio. */
data class TimedPiece(val text: String, val startMs: Long, val endMs: Long)

private fun timedPieces(tokens: org.json.JSONArray?): List<TimedPiece>? {
    if (tokens == null || tokens.length() == 0) return null
    val out = ArrayList<TimedPiece>(tokens.length())
    for (i in 0 until tokens.length()) {
        val t = tokens.optJSONObject(i) ?: return null
        val text = t.optString("text")
        // Soniox's control pieces (<end>, [end]) carry no word; with or without a time they are left aside (review, 15 Dec 2026).
        if (text.isNotBlank() && OnlineVoiceFilter.clean(text).isBlank()) continue
        if (!t.has("start_ms") || !t.has("end_ms")) return null
        out += TimedPiece(text, t.optLong("start_ms"), t.optLong("end_ms"))
    }
    return out.ifEmpty { null }
}

/** Collects finalized text plus the current non-final tail. */
class TranscriptAccumulator {
    private val finals = StringBuilder()
    var partial: String = ""
        private set

    /** How much of [finals] an earlier link heard ([startFrom]). */
    private var before = 0
    /** The final pieces of this link with their times; null once it sent a final text without them. */
    private var pieces: MutableList<TimedPiece>? = mutableListOf()

    /** This link itself wrote something. */
    val hasNew: Boolean get() = finals.length > before || partial.isNotBlank()

    /** The first ms of this link's audio that count; what it hears before is the end of the text it goes on from. */
    private var fromMs = 0L
    /** A word that counts was heard, so all after it do. */
    private var started = true
    private var heardAny = false

    /**
     * The link writes its words without times (the backup recogniser does), so those of the warm-up cannot be told
     * from the new ones: nothing of it is taken, and the caller gives it the sound again without a warm-up.
     */
    var untimed = false
        private set

    /**
     * A new link goes on after [text]. The first [warmMs] of its audio were heard before and only let the recogniser
     * find its feet: without them it wrote wrong words at 5 of 8 joints, with 3 s of them at none (28 Dec 2026, Soniox,
     * public clips). Its words from there are left out.
     */
    fun startFrom(text: String, warmMs: Long = 0L) {
        reset()
        fromMs = warmMs
        started = warmMs <= 0
        if (text.isNotBlank()) finals.append(text.trimEnd()).append(' ')
        before = finals.length
    }

    /** Where another link can go on: the [text] heard for sure, the last [word], and the ms of this link's audio before it. */
    class Cut(val text: String, val word: String, val atMs: Long)

    /**
     * The final text without its last word, which is heard again whole: a final text may stop inside a word. Null: not
     * known (no times, or the text and its pieces do not agree on that word), or no more than what this link was given.
     */
    fun cut(): Cut? {
        val all = pieces ?: return null
        val at = all.indexOfLast { it.text.firstOrNull()?.isWhitespace() == true && it.text.isNotBlank() }
        if (at < 1) return null
        val text = finals.toString().trimEnd()
        val end = text.indexOfLast { it.isWhitespace() }
        val word = text.substring(end + 1)
        if (end <= before || all.drop(at).joinToString("") { it.text }.trim() != word) return null
        // A little earlier than the word is said to begin, never into the word before it.
        val from = maxOf(all[at - 1].endMs, all[at].startMs - CUT_MARGIN_MS)
        return if (from <= 0) null else Cut(text.substring(0, end), word, from)
    }

    /** [pieces] from the first word on that counts; empty when none does yet. */
    private fun counting(pieces: List<TimedPiece>): List<TimedPiece> {
        val at = pieces.withIndex().indexOfFirst { (i, p) ->
            (p.text.firstOrNull()?.isWhitespace() == true || (i == 0 && !heardAny)) && (p.startMs + p.endMs) / 2 >= fromMs
        }
        return if (at < 0) emptyList() else pieces.drop(at)
    }

    /** The link's own first words come without the space that parts them from the text before. */
    private fun joined(text: String) = if (before > 0 && finals.length == before) text.trimStart() else text

    val finalText: String get() = finals.toString()
    val liveText: String get() = finals.toString() + partial

    fun apply(message: ServerMessage) {
        when (message) {
            is ServerMessage.Final -> {
                partial = ""
                if (!started && message.pieces != null) {
                    val own = counting(message.pieces)
                    heardAny = true
                    if (own.isEmpty()) return
                    started = true
                    return apply(ServerMessage.Final(own.joinToString("") { it.text }, own))
                }
                // Blank: only a control piece («<end>») of the sound heard before, no word yet.
                if (!started && message.text.isNotBlank()) untimed = true
                if (!started) return
                finals.append(joined(message.text))
                if (message.pieces != null) pieces?.addAll(message.pieces) else if (message.text.isNotBlank()) pieces = null
            }
            is ServerMessage.Partial ->
                partial = joined(if (started) message.text else counting(message.pieces.orEmpty()).joinToString("") { it.text })
            else -> Unit
        }
    }

    fun reset() {
        finals.clear()
        partial = ""
        before = 0
        pieces = mutableListOf()
        fromMs = 0L
        started = true
        heardAny = false
        untimed = false
    }

    private companion object { const val CUT_MARGIN_MS = 100L }
}

/** Session config sent as the first WS message: raw 16 kHz mono PCM. */
/**
 * Says that each live link of one attempt carries new audio (a reconnect continues where the last one stopped),
 * so the server adds the links up. The Qalam app's live text while recording works so. The keyboard sends no mode: its
 * retry goes on from the last word heard, or replays the whole dictation when that is not known, so the person pays for
 * the longest part of a broken dictation, never twice for the same sound.
 */
const val ATTEMPT_SEGMENTS = "segments"

/** A dictation (keyboard or bubble): the server may pay it from the user's subscription hours. */
const val PURPOSE_DICTATION = "dictation"

/**
 * [attemptId] lets the server charge one dictation once, whatever links and fallbacks it used.
 * [attemptMode] is [ATTEMPT_SEGMENTS] or null; it is sent only with an [attemptId].
 * [purpose] is [PURPOSE_DICTATION] for a dictation; null for other live text (meetings stay on coins).
 */
fun realtimeConfigJson(
    sampleRate: Int,
    languageHints: List<String> = listOf("fa", "en"),
    attemptId: String? = null,
    attemptMode: String? = null,
    purpose: String? = null,
    /** Words the recogniser should expect (spec ص۸), sent as `context.terms`; see keyboard/VOICE_COMMANDS.md. */
    terms: List<String> = emptyList(),
    /**
     * The person's cleanup is on. Sent as `cleanup: true` only when no rewrite [style] is chosen. Toolkit 0.1.184
     * (app/apps/transcribe/realtime.py): the live link's text stays raw; the server cleans its finished parts while the
     * person speaks, and /dictation/cleanup named with the link's task returns those parts at once. The app still makes
     * that one cleanup call, unchanged.
     */
    cleanup: Boolean = false,
    style: String? = null,
    /**
     * A meeting's live link (owner, 15 Nov: its text becomes the final text): a new id per socket. The server then keeps
     * the link's words and no audio, so a long meeting is not cut at the audio buffer limit.
     */
    linkId: String? = null,
): String =
    JSONObject()
        .put("audio_format", "pcm_s16le")
        .put("sample_rate", sampleRate)
        .put("num_channels", 1)
        .put("language_hints", org.json.JSONArray(languageHints.ifEmpty { listOf("fa", "en") }))
        .put("enable_endpoint_detection", true)
        .apply {
            if (attemptId != null) {
                put("attempt_id", attemptId)
                if (attemptMode != null) put("attempt_mode", attemptMode)
                if (linkId != null) {
                    put("link_id", linkId)
                    put("save_audio", false)
                }
            }
            if (purpose != null) put("purpose", purpose)
            if (terms.isNotEmpty()) put("context", JSONObject().put("terms", org.json.JSONArray(terms)))
            if (cleanup && style == null) put("cleanup", true)
        }
        .toString()

/** Extracts system user languages and country/locale context into ISO language hints (e.g. ["fa", "en"]). */
/**
 * The languages the phone itself points to: its locale list in order, with Persian first when it is in that list
 * or the SIM or network country is Iran or Afghanistan. No fallbacks added (see [detectDeviceLanguageHints]).
 */
fun deviceSpokenLanguages(context: Context): List<String> {
    val hints = linkedSetOf<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val locales = LocaleList.getDefault()
        for (i in 0 until locales.size()) {
            val lang = locales.get(i).language.lowercase()
            if (lang.isNotEmpty()) hints.add(lang)
        }
    } else {
        val lang = Locale.getDefault().language.lowercase()
        if (lang.isNotEmpty()) hints.add(lang)
    }
    try {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val countries = setOfNotNull(tm?.simCountryIso?.lowercase(), tm?.networkCountryIso?.lowercase())
        if ("ir" in countries || "af" in countries) hints.add("fa")
    } catch (_: Exception) {}
    return (if ("fa" in hints) listOf("fa") + (hints - "fa") else hints.toList())
}

/** Language hints for online transcription: the phone's languages, then Persian and English as fallbacks. */
fun detectDeviceLanguageHints(context: Context): List<String> {
    val result = linkedSetOf<String>()
    result.addAll(deviceSpokenLanguages(context))
    result.add("fa")
    result.add("en")
    return result.toList()
}

/** `https://host/api/ai/v1` → `wss://host/api/ai/v1/transcribes/realtime`. */
fun realtimeUrl(apiBase: String): String {
    val base = apiBase.trimEnd('/')
    val ws = when {
        base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
        base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
        else -> base
    }
    return "$ws/transcribes/realtime"
}

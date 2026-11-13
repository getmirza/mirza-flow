package app.getmirza.qalam

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.util.Locale

/** One message from `WS /transcribes/realtime` (see ai-toolkit transcribe README). */
sealed interface ServerMessage {
    data class Partial(val text: String) : ServerMessage
    data class Final(val text: String) : ServerMessage
    data class Finished(val taskUid: String?) : ServerMessage
    data class Error(val detail: String) : ServerMessage
    data object Unknown : ServerMessage
}

fun parseServerMessage(raw: String): ServerMessage {
    val json = try {
        JSONObject(raw)
    } catch (_: Exception) {
        return ServerMessage.Unknown
    }
    return when (json.optString("type")) {
        "partial" -> ServerMessage.Partial(json.optString("text"))
        "final" -> ServerMessage.Final(json.optString("text"))
        "finished" -> ServerMessage.Finished(json.optString("task_uid").ifEmpty { null })
        "error" -> ServerMessage.Error(json.optString("detail").ifEmpty { "error" })
        else -> ServerMessage.Unknown
    }
}

/** Collects finalized text plus the current non-final tail. */
class TranscriptAccumulator {
    private val finals = StringBuilder()
    var partial: String = ""
        private set

    val finalText: String get() = finals.toString()
    val liveText: String get() = finals.toString() + partial

    fun apply(message: ServerMessage) {
        when (message) {
            is ServerMessage.Final -> {
                finals.append(message.text)
                partial = ""
            }
            is ServerMessage.Partial -> partial = message.text
            else -> Unit
        }
    }

    fun reset() {
        finals.clear()
        partial = ""
    }
}

/** Session config sent as the first WS message: raw 16 kHz mono PCM. */
/**
 * Says that each live link of one attempt carries new audio (a reconnect continues where the last one stopped),
 * so the server adds the links up. The Qalam app's live text while recording works so; the keyboard does not
 * (its retry replays the whole dictation) and sends no mode.
 */
const val ATTEMPT_SEGMENTS = "segments"

/**
 * [attemptId] lets the server charge one dictation once, whatever links and fallbacks it used.
 * [attemptMode] is [ATTEMPT_SEGMENTS] or null; it is sent only with an [attemptId].
 */
fun realtimeConfigJson(
    sampleRate: Int,
    languageHints: List<String> = listOf("fa", "en"),
    attemptId: String? = null,
    attemptMode: String? = null,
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
            }
        }
        .toString()

/** Extracts system user languages and country/locale context into ISO language hints (e.g. ["fa", "en"]). */
fun detectDeviceLanguageHints(context: Context): List<String> {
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

    // Check SIM / Telephony network country to bias primary language (e.g., IR -> fa)
    try {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val simCountry = tm?.simCountryIso?.lowercase()
        val netCountry = tm?.networkCountryIso?.lowercase()
        if (simCountry == "ir" || netCountry == "ir") {
            hints.add("fa")
        }
    } catch (_: Exception) {}

    // Ensure Persian is always available as top priority for Mirza Qalam
    val result = linkedSetOf<String>()
    if (hints.contains("fa")) result.add("fa")
    result.addAll(hints)
    if (!result.contains("fa")) result.add("fa")
    if (!result.contains("en")) result.add("en")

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

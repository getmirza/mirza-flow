package ir.getmirza.flow

import org.json.JSONObject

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
fun realtimeConfigJson(sampleRate: Int): String =
    JSONObject()
        .put("audio_format", "pcm_s16le")
        .put("sample_rate", sampleRate)
        .put("num_channels", 1)
        .put("language_hints", org.json.JSONArray(listOf("fa", "en")))
        .put("enable_endpoint_detection", true)
        .toString()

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

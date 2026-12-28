package app.getmirza.keyboard.full

import android.content.Context
import android.os.SystemClock
import app.getmirza.qalam.AppLog
import com.anysoftkeyboard.mirza.MirzaDiag
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * The keys' diagnostic log (owner, 14 Dec 2026; cards 120 and 105) on the app's side: where the ring is kept, its
 * switch, and the report the person sends with «ارسال گزارش مشکل». The engine's recorder is [MirzaDiag].
 *
 * Recording follows the existing «ثبت گزارش عیب‌یابی» switch ([AppLog.fileEnabled]: on in debug builds, off in a
 * release until the person turns it on), so nothing new starts tracking by itself. Sending is only by the button.
 * Report format: keyboard/QUALITY_TELEMETRY.md, «kind = kb_diag».
 */
object MirzaDiagLog {
    const val SCHEMA = 1
    const val KIND = "kb_diag"
    const val REPORT_NAME = "mirza-keyboard-report.json"

    /** The fields an event of each type may carry: the report builder and its test use the same list. */
    val FIELDS: Map<String, Set<String>> = mapOf(
        "key" to setOf("tc", "ec", "diff", "pop", "tk", "ek", "dx", "dy", "fx", "fy", "p", "s", "hold", "lay"),
        "popup_open" to setOf("open", "showing"),
        "popup_close" to setOf("open", "showing"),
        "preview_show" to setOf("shown"),
        "preview_hide" to setOf("shown"),
        "back_on" to setOf("which", "dialog", "popup"),
        "back_off" to setOf("which", "dialog", "popup"),
        "hide" to setOf("src", "result", "popups"),
        "window" to setOf("shown", "popups", "previews"),
        "layer" to setOf("layer", "lay"),
        "lang" to setOf("lay"),
        "voice" to setOf("on"),
        "power" to setOf("on"),
    )
    val TOP_LEVEL = setOf("schema", "kind", "id", "app_version", "android", "device", "recording", "capacity", "total", "layouts", "events")

    @Volatile private var installed = false

    /** Once per process (the keyboard service and the report screen both call it). */
    @Synchronized
    fun install(context: Context) {
        if (installed) return
        installed = true
        MirzaDiag.gate = MirzaDiag.Gate { AppLog.fileEnabled }
        MirzaDiag.install(File(context.applicationContext.filesDir, "diag/keys.bin"))
    }

    /** True when the log records now (the diagnostic-log switch is on). */
    val recording: Boolean get() = MirzaDiag.gate?.on() == true

    /**
     * The report of [snapshot] as JSON. Times are ms before the report (`t <= 0`), so no clock time of the phone is in it.
     * [id] is a new random id; no account, device id or app name is in it.
     */
    fun build(
        snapshot: MirzaDiag.Snapshot,
        appVersion: String,
        androidSdk: Int,
        device: String,
        recording: Boolean,
        now: Long = SystemClock.uptimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): JSONObject {
        val events = JSONArray()
        for (n in 0 until snapshot.count) events.put(event(snapshot, n, now))
        return JSONObject()
            .put("schema", SCHEMA)
            .put("kind", KIND)
            .put("id", id)
            .put("app_version", appVersion)
            .put("android", androidSdk)
            .put("device", device)
            .put("recording", recording)
            .put("capacity", MirzaDiag.CAPACITY)
            .put("total", snapshot.total)
            .put("layouts", JSONArray(snapshot.layouts.toList()))
            .put("events", events)
    }

    private fun event(s: MirzaDiag.Snapshot, n: Int, now: Long): JSONObject {
        val type = s.type[n]
        val o = JSONObject().put("t", s.time[n] - now).put("e", MirzaDiag.TYPE_NAMES[type])
        fun name(names: Array<String>, i: Int) = names.getOrElse(i) { "unknown" }
        when (type) {
            MirzaDiag.KEY -> {
                val packed = s.i(n, 0)
                val tc = packed and 0xF
                val ec = (packed shr 4) and 0xF
                val flags = packed shr 8
                o.put("tc", name(MirzaDiag.CLASS_NAMES, tc)).put("ec", name(MirzaDiag.CLASS_NAMES, ec))
                    .put("diff", flags and MirzaDiag.FLAG_DIFF != 0).put("pop", flags and MirzaDiag.FLAG_IN_POPUP != 0)
                if (tc == MirzaDiag.FUNCTION) o.put("tk", s.i(n, 1))
                if (ec == MirzaDiag.FUNCTION) o.put("ek", s.i(n, 2))
                o.put("dx", s.f(n, 0).toInt()).put("dy", s.f(n, 1).toInt())
                    .put("fx", round2(s.f(n, 2))).put("fy", round2(s.f(n, 3)))
                    .put("p", round2(s.f(n, 4))).put("s", round2(s.f(n, 5)))
                    .put("hold", s.i(n, 4)).put("lay", s.i(n, 3))
            }
            MirzaDiag.POPUP_OPEN, MirzaDiag.POPUP_CLOSE -> o.put("open", s.i(n, 0)).put("showing", s.i(n, 1) == 1)
            MirzaDiag.PREVIEW_SHOW, MirzaDiag.PREVIEW_HIDE -> o.put("shown", s.i(n, 0))
            MirzaDiag.BACK_ON, MirzaDiag.BACK_OFF ->
                o.put("which", name(MirzaDiag.BACK_NAMES, s.i(n, 0))).put("dialog", s.i(n, 1) == 1).put("popup", s.i(n, 2) == 1)
            MirzaDiag.HIDE ->
                o.put("src", name(MirzaDiag.SRC_NAMES, s.i(n, 0))).put("result", name(MirzaDiag.HIDE_NAMES, s.i(n, 1))).put("popups", s.i(n, 2))
            MirzaDiag.WINDOW -> o.put("shown", s.i(n, 0) == 1).put("popups", s.i(n, 1)).put("previews", s.i(n, 2))
            MirzaDiag.LAYER -> o.put("layer", name(MirzaDiag.LAYER_NAMES, s.i(n, 0))).put("lay", s.i(n, 1))
            MirzaDiag.LANG -> o.put("lay", s.i(n, 0))
            MirzaDiag.VOICE, MirzaDiag.POWER -> o.put("on", s.i(n, 0) == 1)
        }
        return o
    }

    private fun round2(v: Float): Double = Math.round(v * 100.0) / 100.0

    /**
     * Builds the report and writes it where the diagnostic log is shared from (the app's `logs` folder, shared by the
     * `<app id>.logs` FileProvider). Blocking: call it off the main thread. Null when there is nothing to send.
     */
    fun writeReport(context: Context): File? {
        MirzaDiag.awaitIo() // an earlier run's ring is read in first
        val snapshot = MirzaDiag.snapshot()
        if (snapshot.count == 0) return null
        val json = build(
            snapshot,
            appVersion = app.getmirza.qalam.AppIdentity.versionName,
            androidSdk = android.os.Build.VERSION.SDK_INT,
            device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            recording = recording,
        )
        val dir = context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs")
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val file = File(dir, REPORT_NAME)
        file.writeText(json.toString())
        return file
    }
}

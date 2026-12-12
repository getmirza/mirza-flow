package app.getmirza.qalam

import org.json.JSONObject
import java.io.File
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The text of a saved recording written on the phone itself, as the backup of the server when it cannot be reached
 * (owner, 12 Dec: the on-phone models are the automatic backup of the online ones). The server stays the first choice
 * whenever it can be reached: it is more accurate. Everything here is plain logic, without Android; the audio comes
 * from [RecordingPcm] and the steps are run by [LibraryTranscriber].
 */
object PhoneText {
    /**
     * The one place that decides whether a recording's text is written on the phone now. Only when the speech model
     * is on the phone, the text is not made yet, and the server cannot be asked (signed out, or no internet). A text
     * the server is already making ([TextJob.taskUid]) is waited for: it is paid for and better. With an account, a
     * text the phone already failed at ([TextJob.phoneGaveUp]) waits for the server too.
     *
     * "The model" is the one of the spoken language chosen in Settings ([OfflineModels.current]): a model of
     * another language on the phone does not count, so a recording is never written in a language nobody chose.
     */
    fun usesPhone(job: TextJob, modelReady: Boolean, signedIn: Boolean, online: Boolean): Boolean =
        modelReady && !job.done && job.taskUid == null && (!signedIn || (!online && !job.phoneGaveUp))

    /** How a text's job goes to the scheduler: which kind, whether it takes the place of the one there, and after how long. */
    data class Queue(val forPhone: Boolean, val replace: Boolean, val delaySec: Long)

    /**
     * A short loss of internet (a handover between Wi-Fi and mobile data, a sign-in page) must not send a signed-in
     * user's recording to the phone for good: the phone's job starts only after this wait, and asks again then.
     */
    const val BLIP_DELAY_SEC = 45L

    /**
     * The scheduler holds one job per recording, of one of two kinds: one that waits for internet (the server) and
     * one that needs none (the phone, with a battery that is not low). When the way a text should go ([usesPhone])
     * is not the kind that is waiting, the waiting job gives way to the other, in both directions: internet lost
     * with the model on the phone, and internet back while the phone's job still waits for the battery. A job that
     * is running is never replaced; it finds out by itself.
     */
    fun queue(job: TextJob, usesPhone: Boolean, running: Boolean, signedIn: Boolean): Queue {
        val switch = !running && (!job.queued || usesPhone != job.forPhone)
        val forPhone = if (switch) usesPhone else job.forPhone
        return Queue(forPhone, switch, if (switch && forPhone && signedIn) BLIP_DELAY_SEC else 0)
    }

    /** The row under a recording's title for a text the phone wrote: what it says, and its button when there is one. */
    data class Row(val label: String, val action: String?, val failed: Boolean = false)

    /**
     * «روی گوشی نوشته شد», with «دوباره با مدل آنلاین» once the server can be asked (signed in, with internet). While
     * the server writes it again the phone's text stays and the row says so; when that did not work it says why and
     * the button is still there.
     */
    fun row(job: TextJob, signedIn: Boolean, online: Boolean): Row? = when {
        !job.done || !job.onPhone -> null
        job.redo -> Row(tr("در حال نوشتن دوباره با مدل آنلاین…", "Writing it again with the online model…"), null)
        else -> Row(
            label = job.error ?: tr("روی گوشی نوشته شد", "Written on the phone"),
            action = if (signedIn && online) tr("دوباره با مدل آنلاین", "Again with the online model") else null,
            failed = job.error != null,
        )
    }

    /** One finished piece of a recording and the pieces before it, joined as the recording's text. */
    fun join(pieces: List<String>): String = pieces.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")

    const val SAMPLE_RATE = 16_000

    /** Audio shorter than this (a fifth of a second) holds no word; the model is not asked. */
    const val MIN_PIECE_SAMPLES = SAMPLE_RATE / 5

    /** 16 kHz mono audio of a recording, from a place in it. */
    fun interface Pcm {
        /** Hands the audio from [fromMs] on to [onSamples] (an array and how much of it is filled) until it answers false. */
        fun read(fromMs: Long, onSamples: (ShortArray, Int) -> Boolean)
    }

    sealed interface Result {
        /** The whole recording is written. */
        data class Done(val text: String) : Result
        /** Stopped before the end; what is written is saved and the next run goes on from there. */
        data object Paused : Result
    }

    /**
     * Writes the text piece by piece. Every finished piece is saved before the next one starts ([Progress]), so a
     * run that is stopped (the phone's time for one job is over, the battery, a closed app) loses at most the piece
     * it was on, and no piece is ever written twice. [shouldPause] is asked before each piece. [onMs] gets how far
     * into the recording the text has come.
     */
    fun write(
        pcm: Pcm,
        progress: Progress,
        decode: (FloatArray) -> String,
        shouldPause: () -> Boolean,
        cutter: PieceCutter = PieceCutter(),
        onMs: (Long) -> Unit = {},
    ): Result {
        val saved = progress.load()
        val texts = ArrayList(saved.texts)
        var endMs = saved.endMs
        var paused = false
        fun piece(samples: ShortArray) {
            val text = if (samples.size < MIN_PIECE_SAMPLES) "" else decode(FloatArray(samples.size) { samples[it] / 32768f }).trim()
            endMs += samples.size * 1000L / SAMPLE_RATE
            progress.add(endMs, text)
            texts += text
            onMs(endMs)
        }
        pcm.read(endMs) { samples, count ->
            cutter.feed(samples, count) { if (!paused) { if (shouldPause()) paused = true else piece(it) } }
            !paused
        }
        if (paused || shouldPause()) return Result.Paused
        cutter.flush()?.let { piece(it) }
        return Result.Done(join(texts))
    }

    /**
     * What is written of one recording so far, in one small file: a first line that names the audio it belongs to,
     * then one line per finished piece (where it ends, and its text), added as each is done. A line cut short by a
     * killed app is dropped when the file is read; a file of another audio (the recording was edited) starts again.
     */
    class Progress(private val file: File, private val audioBytes: Long) {
        data class State(val endMs: Long, val texts: List<String>)

        fun load(): State {
            val all = runCatching { file.readText() }.getOrDefault("")
            // The last line counts only with its line end: without it the app was killed while writing it.
            val lines = all.split('\n').dropLast(1)
            val mine = lines.firstOrNull()?.let { runCatching { JSONObject(it).optLong("audio_bytes", -1) }.getOrNull() } == audioBytes
            val good = ArrayList<JSONObject>()
            if (mine) for (line in lines.drop(1)) {
                val piece = runCatching { JSONObject(line) }.getOrNull()?.takeIf { it.has("end_ms") && it.has("text") } ?: break
                good += piece
            }
            // Written again whenever something was dropped, so the next piece is never added after half a line.
            if (!mine || good.size != lines.size - 1 || !all.endsWith("\n")) rewrite(good)
            return State(good.lastOrNull()?.getLong("end_ms") ?: 0L, good.map { it.getString("text") })
        }

        fun add(endMs: Long, text: String) {
            file.appendText(JSONObject().put("end_ms", endMs).put("text", text).toString() + "\n")
        }

        fun clear() { file.delete() }

        private fun rewrite(pieces: List<JSONObject>) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText((listOf(JSONObject().put("audio_bytes", audioBytes)) + pieces).joinToString("") { "$it\n" })
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}

/**
 * Cuts a long recording into pieces the on-phone model can take: none longer than [maxMs], each cut at the quietest
 * place in its last [searchMs], so a word is rarely cut in two. It holds one piece of audio at most, however long the
 * recording is. Nothing is dropped or repeated: the pieces, end to end, are the audio that came in.
 */
class PieceCutter(maxMs: Int = 25_000, searchMs: Int = 5_000, sampleRate: Int = PhoneText.SAMPLE_RATE) {
    private val max = sampleRate / 1000 * maxMs
    private val window = sampleRate / 50
    private val search = (sampleRate / 1000 * searchMs).coerceIn(window, max - window)
    private val buffer = ShortArray(max)
    private var size = 0

    fun feed(samples: ShortArray, count: Int, emit: (ShortArray) -> Unit) {
        var from = 0
        while (from < count) {
            val n = minOf(count - from, max - size)
            System.arraycopy(samples, from, buffer, size, n)
            size += n
            from += n
            if (size == max) emit(cut())
        }
    }

    /** The audio left at the end of the recording, or null when there is none. */
    fun flush(): ShortArray? = if (size == 0) null else buffer.copyOf(size).also { size = 0 }

    private fun cut(): ShortArray {
        var at = max
        var quietest = Long.MAX_VALUE
        var start = max - search
        while (start + window <= max) {
            var energy = 0L
            for (i in start until start + window) energy += buffer[i].toLong() * buffer[i]
            if (energy < quietest) { quietest = energy; at = start + window / 2 }
            start += window
        }
        val piece = buffer.copyOf(at)
        System.arraycopy(buffer, at, buffer, 0, max - at)
        size = max - at
        return piece
    }
}

/**
 * Turns decoded audio of any rate and channel count into the 16 kHz mono the speech model reads, block by block.
 * Rates above 16 kHz are first averaged down by a whole number (so high sounds do not fold into the speech), then
 * the rest of the way is a straight line between neighbours.
 */
class Mono16k(rate: Int, channels: Int) {
    private val whole = (rate / PhoneText.SAMPLE_RATE).coerceAtLeast(1)
    private val group = whole * channels.coerceAtLeast(1)
    private val step = rate.toDouble() / whole / PhoneText.SAMPLE_RATE
    private var sum = 0
    private var summed = 0
    private var frames = FloatArray(4096)
    /** Where the next output sample falls, counted in frames from the start of the block being read. */
    private var pos = 0.0
    private var last = 0f

    /** The 16 kHz mono samples of the first [count] values of [input] (interleaved channels). */
    fun convert(input: ShortArray, count: Int): ShortArray {
        if (frames.size < count / group + 1) frames = FloatArray(count / group + 1)
        var n = 0
        for (i in 0 until count) {
            sum += input[i]
            if (++summed == group) { frames[n++] = sum.toFloat() / group; sum = 0; summed = 0 }
        }
        if (n == 0) return ShortArray(0)
        val out = ShortArray(((n - pos) / step).toInt() + 2)
        var made = 0
        while (true) {
            val i = floor(pos).toInt()
            if (i + 1 >= n) break
            val a = if (i < 0) last else frames[i]
            out[made++] = (a + (frames[i + 1] - a) * (pos - i)).roundToInt().toShort()
            pos += step
        }
        last = frames[n - 1]
        pos -= n
        return out.copyOf(made)
    }
}

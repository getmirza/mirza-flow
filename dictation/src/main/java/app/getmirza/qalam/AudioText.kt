package app.getmirza.qalam

/** Drops `<end>`-style tags and a trailing "end" marker the speech engine can emit. */
fun cleanTranscript(text: String): String = text
    .replace(Regex("<[^>]+>|\\[[^\\]]+\\]"), "")
    .replace(Regex("(?i)\\b(?:end)\\b[.\\s]*$"), "")
    .trim()

/** Downmixes interleaved PCM16 to mono and linearly resamples to 16 kHz (the meeting sound of an online recording). */
fun toMono16k(pcm: ShortArray, channels: Int, sampleRate: Int): ShortArray {
    val ch = channels.coerceAtLeast(1)
    val frames = pcm.size / ch
    val mono = ShortArray(frames) { f ->
        var acc = 0
        for (c in 0 until ch) acc += pcm[f * ch + c]
        (acc / ch).toShort()
    }
    if (sampleRate == MicRecorder.SAMPLE_RATE || frames == 0) return mono
    val outLen = (frames.toLong() * MicRecorder.SAMPLE_RATE / sampleRate).toInt()
    val step = sampleRate.toDouble() / MicRecorder.SAMPLE_RATE
    return ShortArray(outLen) { i ->
        val pos = i * step
        val i0 = pos.toInt().coerceAtMost(frames - 1)
        val i1 = (i0 + 1).coerceAtMost(frames - 1)
        val frac = pos - i0
        (mono[i0] * (1 - frac) + mono[i1] * frac).toInt().toShort()
    }
}

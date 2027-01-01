package app.getmirza.qalam

import org.json.JSONArray

/** A model that can open live streams ([SherpaStreamingBridge], [TinyAsrBridge]). */
interface LiveBridge {
    fun openStream(): LiveStream
}

/**
 * Builds the text of a tinyasr session from its events: `commit` words are final and appended; `partial` words
 * (the open sentence and its streaming tail) replace the previous partial. Pure, so it is tested on the JVM.
 */
class TinyAsrText {
    /** A word; [join] is true when it is written without a space before it (Chinese, Japanese, Thai). */
    private class Word(val text: String, val join: Boolean)

    private val committed = ArrayList<Word>()
    private var open = emptyList<Word>()

    fun apply(eventsJson: String) {
        val events = JSONArray(eventsJson)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            when (event.optString("type")) {
                "commit" -> {
                    committed += words(event.getJSONArray("words"))
                    open = emptyList()
                }
                "partial" -> open = words(event.optJSONArray("open")) + words(event.optJSONArray("tail"))
            }
        }
    }

    /** Everything the speaker said so far, final and not yet final. */
    fun text(): String = buildString {
        for (w in committed + open) {
            if (isNotEmpty() && !w.join) append(' ')
            append(w.text)
        }
    }.trim()

    /** After the audio ended: no word is left open. */
    fun settle() {
        committed += open
        open = emptyList()
    }

    private fun words(array: JSONArray?): List<Word> =
        if (array == null) emptyList() else List(array.length()) { i -> array.getJSONObject(i).let { Word(it.getString("text"), it.optBoolean("join")) } }
}

/** A model on the tinyasr engine ([ModelRuntime.TINYASR]), heard in [language]: live text, no engine pack. */
class TinyAsrBridge(modelPath: String, vadPath: String, private val language: String) : SpeechBridge, LiveBridge {
    private val models: Long = TinyAsr.load(modelPath, vadPath, THREADS)

    override fun openStream(): LiveStream = Live()

    override fun decode(samples: FloatArray): String = Live().use { live ->
        val step = MicRecorder.SAMPLE_RATE / 10
        var i = 0
        while (i < samples.size) {
            live.accept(samples.copyOfRange(i, minOf(i + step, samples.size)))
            i += step
        }
        live.finish()
    }

    private inner class Live : LiveStream {
        private val session = TinyAsr.sessionNew(models, language, 1)
        private val words = TinyAsrText()

        override fun accept(samples: FloatArray) = words.apply(TinyAsr.push(session, samples))

        override fun text(): String = words.text()

        override fun finish(): String {
            words.apply(TinyAsr.finish(session))
            words.settle()
            return words.text()
        }

        override fun close() = TinyAsr.sessionFree(session)
    }

    override fun close() = TinyAsr.free(models)

    private companion object {
        const val THREADS = 2
    }
}

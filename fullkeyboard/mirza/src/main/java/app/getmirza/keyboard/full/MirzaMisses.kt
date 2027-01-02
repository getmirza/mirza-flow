package app.getmirza.keyboard.full

import java.util.UUID

/**
 * The places the keyboard did not serve the person (owner, 1 Jan 2027): a word the bar did not offer, a swipe read
 * wrong, a dictation changed with the keys. Pure logic: each function gives the JSON object of one miss, or null when
 * its rule says nothing goes. [WordReporter.reportMiss] keeps it under the gates of the word reports; only a test
 * build, after the person accepted the misses notice, has such a reporter ([MirzaWordReports.misses]).
 * Contract with the server, and the exact meaning of every field: keyboard/WORD_REPORTING.md ("Misses").
 */
object MirzaMisses {
    const val MAX_WORDS = 10
    const val MAX_STRIPS = 12
    /** A word of this many letters or more should have been offered by this letter. */
    const val EARLY = 5
    const val MAX_POINTS = 64
    const val MAX_KEYS = 60
    const val MAX_TEXT = 1000
    const val MAX_MS = 3_600_000L
    /** The coordinates of a swipe and of the keys go from 0 to this, whatever the screen. */
    const val UNIT = 1000

    fun lang(language: String): String = language.take(2).lowercase().let { if (it == "fa" || it == "en" || it == "ar") it else "other" }

    private fun open(kind: String, lang: String, at: Long, id: String) = StringBuilder(256)
        .append("{\"id\":\"").append(id).append("\",\"at\":").append(at).append(",\"lang\":\"").append(lang).append("\",\"kind\":\"").append(kind).append('"')

    private fun StringBuilder.words(name: String, words: List<String>) = apply {
        append(",\"").append(name).append("\":[")
        var n = 0
        for (w in words) if (n < MAX_WORDS && WordReporter.isWord(w)) append(if (n++ > 0) "," else "").append('"').append(WordReporter.json(w)).append('"')
        append(']')
    }

    private fun StringBuilder.word(name: String, word: String) = append(",\"").append(name).append("\":\"").append(WordReporter.json(word)).append('"')

    /** [strips]: the bar's words after each count of letters, in the order of the counts. */
    fun noOffer(word: String, letters: Int, offeredAt: Int?, strips: List<Pair<Int, List<String>>>, lang: String, at: Long, id: String = newId()): String? {
        if (!WordReporter.isWord(word) || letters !in 1..WordReporter.MAX_WORD) return null
        val json = open("no_offer", lang, at, id).word("word", word).append(",\"letters\":").append(letters).append(",\"offered_at\":").append(offeredAt).append(",\"strips\":[")
        strips.take(MAX_STRIPS).forEachIndexed { i, (count, words) ->
            if (i > 0) json.append(',')
            json.append("{\"letters\":").append(count).words("words", words).append('}')
        }
        return json.append("]}").toString()
    }

    /** [path]: x, y, milliseconds for each point, already scaled ([MirzaSwipePath.end]); [keys]: the JSON of [keys]. */
    fun swipeFix(written: String, guesses: List<String>, chosen: String, via: String, path: IntArray, keys: String, lang: String, at: Long, id: String = newId()): String? {
        if (!WordReporter.isWord(written) || !WordReporter.isWord(chosen) || written == chosen || path.size < 6) return null
        val json = open("swipe_fix", lang, at, id).word("written", written).words("guesses", guesses).word("chosen", chosen).word("via", via).append(",\"path\":[")
        for (i in 0 until path.size / 3) json.append(if (i > 0) ",[" else "[").append(path[i * 3]).append(',').append(path[i * 3 + 1]).append(',').append(path[i * 3 + 2]).append(']')
        return json.append("],\"keys\":").append(keys).append('}').toString()
    }

    /** The letter keys as `[[label, x, y], …]`: each key's middle, scaled to [UNIT] of the keyboard's width and height. */
    fun keys(keys: List<Triple<String, Int, Int>>, width: Int, height: Int): String = buildString {
        append('[')
        var n = 0
        if (width > 0 && height > 0) for ((label, x, y) in keys) {
            if (n == MAX_KEYS || label.length !in 1..4) continue
            append(if (n++ > 0) ",[\"" else "[\"").append(WordReporter.json(label)).append("\",").append(unit(x, width)).append(',').append(unit(y, height)).append(']')
        }
        append(']')
    }

    fun unit(value: Int, size: Int) = (value.toLong() * UNIT / size).toInt().coerceIn(0, UNIT)

    /**
     * A dictation and what the keys made of it. Every digit goes as «#»; a text with an e-mail or a link, or one that
     * is too long, is not sent at all. An empty [before]: voice gave nothing, and [after] is what the keys wrote.
     */
    fun voiceFix(before: String, after: String, ms: Long, lang: String, at: Long, id: String = newId()): String? {
        if (before.length > MAX_TEXT || after.length > MAX_TEXT || secret(before) || secret(after)) return null
        val was = masked(before)
        val now = masked(after)
        if (was.isEmpty() && now.isEmpty()) return null // a failed dictation with nothing typed in its place shows nothing
        if (was.isNotEmpty() && was == now) return null
        return open("voice_fix", lang, at, id).word("before", was).word("after", now).append(",\"ms\":").append(ms.coerceIn(0, MAX_MS)).append('}').toString()
    }

    fun masked(text: String): String = buildString(text.length) { text.codePoints().forEach { if (Character.isDigit(it)) append('#') else appendCodePoint(it) } }

    private val addressHint = Regex("آدرس|ادرس|نشانی|address", RegexOption.IGNORE_CASE)

    /** A field for a postal address, by its type or its label: no miss is taken there. */
    fun addressField(info: android.view.inputmethod.EditorInfo?): Boolean {
        if (info == null) return false
        val postal = info.inputType and (android.text.InputType.TYPE_MASK_CLASS or android.text.InputType.TYPE_MASK_VARIATION) ==
            (android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS)
        return postal || info.hintText?.let { addressHint.containsMatchIn(it) } == true
    }

    private val address = Regex("@|://|www\\.|[a-z0-9-]\\.[a-z]{2,}", RegexOption.IGNORE_CASE)

    /** An e-mail address or a link is in [text]. */
    fun secret(text: String) = address.containsMatchIn(text)

    private fun newId() = UUID.randomUUID().toString()
}

/**
 * Was the word the person wrote offered while they typed it? The bar's words are kept by the count of letters typed,
 * for the one word being typed from the keys. The typing thread only; [strip] keeps a reference and allocates nothing.
 */
class MirzaNoOffer {
    private val strips = arrayOfNulls<List<String>>(WordReporter.MAX_WORD + 1)
    private var typing = false

    /** A new word starts from a letter key. */
    fun start() {
        typing = true
        strips.fill(null)
    }

    /** The word is not the keys' own (a swipe, a paste, the cursor put on a word, an auto-correction). */
    fun cancel() { typing = false }

    /** The bar shows [words] with [letters] letters typed. What it showed for more letters (erased since) goes. */
    fun strip(letters: Int, words: List<String>) {
        if (!typing || letters !in 1..WordReporter.MAX_WORD) return
        strips[letters] = words
        for (i in letters + 1..WordReporter.MAX_WORD) strips[i] = null
    }

    /**
     * The word ended as [word] with [typed] in the keys ([word] is [typed], or the bar's word the person tapped).
     * The miss, or null: the bar offered it in time, it never showed anything before the word was whole, or the
     * word is one letter.
     */
    fun finish(word: String, typed: String, lang: String, at: Long, sendable: (String) -> Boolean = { true }): String? {
        if (!typing) return null
        typing = false
        val letters = typed.length
        if (letters !in 2..WordReporter.MAX_WORD) return null
        // The bar's copy of the whole typed word is not an offer: for a word typed to its end, only the letters before.
        val last = if (word == typed) letters - 1 else letters
        var offeredAt: Int? = null
        val shown = ArrayList<Pair<Int, List<String>>>()
        for (n in 1..letters) {
            val words = strips[n] ?: continue
            shown += n to words
            if (offeredAt == null && n <= last && word in words) offeredAt = n
        }
        if (shown.none { it.first <= last }) return null
        if (offeredAt != null && (letters < MirzaMisses.EARLY || offeredAt <= MirzaMisses.EARLY)) return null
        val kept = shown.map { (n, words) -> n to words.filter(sendable) }.filter { it.second.isNotEmpty() }
        return MirzaMisses.noOffer(word, letters, offeredAt, kept, lang, at)
    }
}

/**
 * The finger's way in one swipe, at most [MirzaMisses.MAX_POINTS] points however long it is: when the room is full,
 * every second point goes and from then on half as many are kept. [add] runs for every touch move: a few integer
 * writes, no allocation.
 */
class MirzaSwipePath {
    private val points = IntArray(MirzaMisses.MAX_POINTS * 3)
    private var count = 0
    private var every = 1
    private var skip = 0
    private var startedAt = 0L
    private var lastX = 0
    private var lastY = 0
    private var lastMs = 0

    fun start(time: Long) {
        count = 0
        every = 1
        skip = 0
        startedAt = time
    }

    fun add(x: Int, y: Int, time: Long) {
        lastX = x
        lastY = y
        lastMs = (time - startedAt).coerceIn(0, MirzaMisses.MAX_MS).toInt()
        if (skip > 0) {
            skip--
            return
        }
        if (count == MirzaMisses.MAX_POINTS) {
            count /= 2
            for (i in 0 until count * 3) points[i] = points[(i / 3) * 6 + i % 3]
            every *= 2
        }
        put(count++, x, y, lastMs)
        skip = every - 1
    }

    private fun put(at: Int, x: Int, y: Int, ms: Int) {
        points[at * 3] = x
        points[at * 3 + 1] = y
        points[at * 3 + 2] = ms
    }

    /** The way as x, y, milliseconds from the start, x and y scaled to the keyboard's [width] and [height]; always with the last point. */
    fun end(width: Int, height: Int): IntArray? {
        if (count == 0 || width <= 0 || height <= 0) return null
        val at = count - 1
        if (points[at * 3 + 2] != lastMs) if (count < MirzaMisses.MAX_POINTS) put(count++, lastX, lastY, lastMs) else put(at, lastX, lastY, lastMs)
        if (count < 2) return null
        return IntArray(count * 3) { i -> when (i % 3) { 0 -> MirzaMisses.unit(points[i], width); 1 -> MirzaMisses.unit(points[i], height); else -> points[i] } }
    }
}

/**
 * Did the person change a dictation with the keys? The last dictation is marked in the field when the person goes from
 * the voice screen to the keys; the field is read again when they pause ([seen]), and the answer is taken when they
 * leave ([take]). Only the stretch the dictation wrote is compared: text written after it is cut off, and a field that
 * no longer holds most of it (sent, cleared) ends the watch with the last reading. Memory only.
 */
class MirzaVoiceFix {
    class Fix(val before: String, val after: String, val ms: Long)

    private class Mark(val start: Int, val tail: Int, val head: String, val before: String, val at: Long) {
        var after: String? = null
        var ms = 0L
        var closed = false
        var keyed = false
    }

    /** A dictation waits to be marked. */
    val pending: Boolean get() = dictated != null

    /** A key was pressed since the mark: only then is a text in an empty dictation's place the person's own. */
    fun keyed() { mark?.keyed = true }

    private var dictated: String? = null
    private var dictatedAt = 0L
    private var mark: Mark? = null

    /** The voice screen wrote [text] into the field; empty: the dictation ended with nothing written. */
    fun dictated(text: String, now: Long) {
        dictated = text.trim()
        dictatedAt = now
        mark = null
    }

    /** The person went to the keys: the dictation is marked when [field] holds it right before [cursor]. */
    fun toKeys(field: String, cursor: Int) {
        val text = dictated ?: return
        dictated = null
        if (text.length > MirzaMisses.MAX_TEXT || cursor !in 0..field.length) return
        var end = cursor
        if (text.isNotEmpty()) while (end > 0 && field[end - 1].isWhitespace()) end--
        val start = end - text.length
        if (start < 0 || !field.startsWith(text, start)) return
        mark = Mark(start, field.length - end, field.substring(maxOf(0, start - HEAD), start), text, dictatedAt)
    }

    /** A reading is still wanted. */
    val watching: Boolean get() = mark?.closed == false

    /** The keyboard itself put text in (a paste, an emoji, «مرتب کن»): what the field holds now is not the keys' work. */
    fun edited() { mark = null }

    /** The field as it is now, read while the person pauses. */
    fun seen(field: String, now: Long) {
        val m = mark?.takeIf { !it.closed } ?: return
        val end = field.length - m.tail
        if (end < m.start || !field.startsWith(m.head, m.start - m.head.length)) return close(m)
        var after = field.substring(m.start, end).trim()
        if (m.before.isEmpty()) {
            // Voice gave nothing: what the keys write in its place, while it only grows. Never a text the app put there.
            if (!m.keyed) return
            val had = m.after
            when {
                after.isEmpty() -> if (had != null) close(m)
                had == null || after.startsWith(had) -> keep(m, after.take(NOTHING_MAX), now)
                else -> close(m)
            }
            return
        }
        // The dictation still stands whole: whatever follows it is new writing.
        if (after.startsWith(m.before)) {
            m.after = null
            return
        }
        // Text written after the dictation is not a change of it: cut at the dictation's own end, where it still stands.
        val ending = m.before.takeLast(ENDING)
        val at = after.lastIndexOf(ending)
        if (at >= 0) after = after.substring(0, at + ending.length)
        if (after == m.before) {
            m.after = null
            return
        }
        val same = after.commonPrefixWith(m.before).length.let { it + minOf(after.commonSuffixWith(m.before).length, minOf(after.length, m.before.length) - it) }
        if (same * 2 < m.before.length) return close(m)
        keep(m, after.take(m.before.length + SLACK), now)
    }

    private fun keep(m: Mark, after: String, now: Long) {
        m.after = after
        m.ms = now - m.at
    }

    private fun close(m: Mark) { m.closed = true }

    /** The watch ends (back to voice, the field closes): the change, or null when the dictation stands as written. */
    fun take(): Fix? {
        val m = mark ?: return null
        mark = null
        val after = m.after ?: if (m.before.isEmpty()) "" else return null
        return Fix(m.before, after, m.ms)
    }

    /** Another field, private mode: nothing is kept. */
    fun reset() {
        dictated = null
        mark = null
    }

    private companion object {
        const val HEAD = 8
        const val ENDING = 12
        const val SLACK = 64
        const val NOTHING_MAX = 200
    }
}

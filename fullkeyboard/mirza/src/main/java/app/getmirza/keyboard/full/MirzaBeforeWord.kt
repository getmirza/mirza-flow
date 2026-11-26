package app.getmirza.keyboard.full

import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * The text before the word being typed, for [MirzaMixedScript] (spec پ۷), read off the main thread (WP F2, spec س۳).
 *
 * A5 read it on the main thread inside the word's first suggestion update. The app answers that read in 7 ms
 * typically but up to 120 ms (emulator, 26 Nov), so suggestions p95 went from 8 ms to about 60 ms. Now the read
 * starts when the word starts and runs on [reader]; the main thread only takes the answer when it comes back.
 *
 * The read may land after one or more letters of the word reached the field, so the answer is "text before the word"
 * plus a beginning of the word: [beforeWord] takes that beginning off. Used on the main thread only; [read] runs on
 * [reader], [post] brings its answer back to the main thread.
 */
class MirzaBeforeWord(private val reader: Executor, private val post: (Runnable) -> Unit) {
    private var generation = 0
    private var state = NONE
    private var edited = false

    /** The text before the word (at most [MirzaMixedScript.LOOK_BEHIND] characters); null: not known yet, or the app does not say. */
    var text: CharSequence? = null
        private set

    val ready get() = state == READY
    val started get() = state != NONE

    /** A new word, field or cursor place: an answer still on its way is dropped. */
    fun reset() {
        generation++
        state = NONE
        text = null
    }

    /**
     * Starts a read; [from] letters of the word are before the cursor now. [read] runs on [reader] and returns the
     * characters before the cursor; [wordBeforeCursor] gives the word's letters before the cursor when the answer is
     * back; [onReady] runs on the main thread once [text] is known.
     */
    fun start(from: Int, read: () -> CharSequence?, wordBeforeCursor: () -> CharSequence, onReady: () -> Unit) {
        val gen = ++generation
        state = PENDING
        text = null
        edited = false
        reader.execute {
            val answer = runCatching(read).getOrNull()
            post(Runnable {
                if (gen != generation) return@Runnable
                // The word lost letters under the read (a backspace): what reached the field is unknown, read again.
                if (edited) { state = NONE; return@Runnable }
                if (answer == null) { state = READY; onReady(); return@Runnable }
                val before = beforeWord(answer, wordBeforeCursor(), from)
                // The answer does not end with the word's first letters (only possible when from > 0): read again.
                if (before == null) { state = NONE; return@Runnable }
                text = before
                state = READY
                onReady()
            })
        }
    }

    /** A backspace in the word while a read is on its way: its answer is dropped and the word is read again. */
    fun wordEdited() {
        if (state == PENDING) edited = true
    }

    /** Answers synchronously (space came before the answer): [text] is [value]. */
    fun set(value: CharSequence?) {
        generation++
        text = value
        state = READY
    }

    companion object {
        private const val NONE = 0
        private const val PENDING = 1
        private const val READY = 2

        /** Characters read beyond [MirzaMixedScript.LOOK_BEHIND]: room for letters of the word that reached the field first. */
        const val SLACK = 16

        /** One worker thread for the keyboard's reads of the field. */
        val defaultReader: Executor by lazy {
            Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-before-word").apply { isDaemon = true } }
        }

        /**
         * [answer] is the text before the word followed by the first k letters of [word] (k from [from] up to all of
         * them, as many as reached the field before the read). Returns the text before the word, its last
         * [MirzaMixedScript.LOOK_BEHIND] characters; null when [answer] does not end with a beginning of [word] at
         * least [from] long, which needs [from] > 0 (with [from] = 0 the empty beginning always matches; a backspace
         * during the read is caught by [wordEdited] instead). The longest matching beginning is taken: it differs from
         * the true one only when the text before the word ends with the word's own first letters, glued to it.
         */
        fun beforeWord(answer: CharSequence, word: CharSequence, from: Int): CharSequence? {
            for (k in word.length downTo from) {
                if (k > answer.length) continue
                if (answer.regionMatches(answer.length - k, word, 0, k)) {
                    val end = answer.length - k
                    return answer.subSequence(maxOf(0, end - MirzaMixedScript.LOOK_BEHIND), end)
                }
            }
            return null
        }

        private fun CharSequence.regionMatches(start: Int, other: CharSequence, otherStart: Int, len: Int): Boolean {
            for (i in 0 until len) if (this[start + i] != other[otherStart + i]) return false
            return true
        }
    }
}

package app.getmirza.keyboard.full.bench

import java.io.File

/**
 * The monkeytype word lists of the typing bench (keyboard/TYPING_BENCH.md): «english» and «english_1k» (English) and
 * «persian» and «persian_1k» (Persian), from monkeytype's frontend/static/languages (GPL-3.0). They are fetched by
 * scripts/typing_bench/fetch_monkeytype.py into mirza/build/typing-bench/monkeytype/ and never committed or shipped.
 * Without the files the bench skips this part.
 */
object MonkeytypeSets {
    val NAMES = listOf("english", "english_1k", "persian", "persian_1k")

    /** Name to words, or null when a file is missing. */
    fun load(dir: File): Map<String, List<String>>? {
        val out = LinkedHashMap<String, List<String>>()
        for (name in NAMES) {
            val file = File(dir, "$name.txt")
            if (!file.isFile) return null
            out[name] = file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        return out
    }

    /**
     * The words the keyboard can type as written: lower-case English; Persian with Arabic ي and ك as the keyboard
     * writes them (ی, ک). A word with a letter the layout does not have is left out (the count is in the report).
     */
    fun typeable(words: List<String>, engine: PersianTypingBench.Engine): List<String> = words.map { word ->
        if (engine.persian) word.replace('ي', 'ی').replace('ك', 'ک') else word.lowercase()
    }.filter { word -> word.all { engine.keyFor(it) != null } }
}

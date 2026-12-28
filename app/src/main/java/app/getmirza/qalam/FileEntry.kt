package app.getmirza.qalam

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What a row in the file lists is. A link and a document (or picture, or text) are sources the user added. */
enum class FileKind(private val fa: String, private val en: String, val icon: Icon) {
    RECORDING("جلسه", "Meeting", Icon.AUDIO_FILE),
    DICTATION("دیکته", "Dictation", Icon.KEYBOARD),
    LINK("لینک", "Link", Icon.GLOBE),
    DOCUMENT("سند", "Document", Icon.TEXT);

    /** The name in the app's language. */
    val label: String get() = tr(fa, en)
}

/** Where a recording's text stands. NONE: the recording is only on the phone, no text was made. */
enum class FileStatus { NONE, WORKING, READY, FAILED }

/**
 * One row of the Files list and of "آخرین فایل‌ها" on Home, whatever it is.
 * Exactly one of [recording], [dictation], [source] and [remote] is set: it is what a tap opens.
 */
data class FileEntry(
    val kind: FileKind,
    val title: String,
    val whenSec: Long,
    val status: FileStatus = FileStatus.NONE,
    val durationMs: Long = 0,
    /** Upload percent while the recording is being sent for its text. */
    val percent: Int? = null,
    /** The words of the text, used only for search. Empty while a recording has no text yet. */
    val text: String = "",
    val recording: LibraryItem? = null,
    val dictation: DictationItem? = null,
    val source: SourceItem? = null,
    /** An entry that is only in the account (no file on this phone): what a tap opens is its text from the account. */
    val remote: SyncRow? = null,
    /** Where the entry stands in the library ([SyncState]); null for a dictation (not a library file). */
    val sync: SyncState? = null,
    /** The account's library the entry is in; null/empty = the main one. */
    val libraryId: String? = null,
)

/** The rules for building and filtering entries. Pure, so the unit tests cover them. */
object FileEntries {
    private const val DICTATION_TITLE_CHARS = 48

    /** A dictation has no name, so its title is the start of what was said. */
    fun dictationTitle(text: String): String {
        val firstLine = text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (firstLine.length <= DICTATION_TITLE_CHARS) return firstLine.ifEmpty { tr("دیکته", "Dictation") }
        return firstLine.take(DICTATION_TITLE_CHARS).substringBeforeLast(' ').ifBlank { firstLine.take(DICTATION_TITLE_CHARS) } + "…"
    }

    /** "2026-10-08T12:34:56.789Z" (the account's format) → seconds since 1970; 0 when it cannot be read. */
    fun secondsFromIso(iso: String): Long = runCatching { Instant.parse(iso).epochSecond }.getOrDefault(0L)

    /** Newest first. */
    fun newestFirst(entries: List<FileEntry>) = entries.sortedByDescending { it.whenSec }

    /**
     * Keeps the entries of [kind] (all kinds when null) that have every word of [query] in their title, text or date:
     * the words in any order, and a date by its month, year, «امسال», «پارسال», «امروز» or «دیروز» (owner, 9 Azar
     * 1405: "find what came of that test I did last year"). An empty query keeps everything.
     */
    fun filter(
        entries: List<FileEntry>,
        kind: FileKind?,
        query: String,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        /** For each word, the files of the account whose text has it ([TextIndex.having]): their text is not in the entry. */
        inAccountTexts: Map<String, Set<String>> = emptyMap(),
    ): List<FileEntry> {
        val words = words(query)
        return entries.filter { entry ->
            (kind == null || entry.kind == kind) && (words.isEmpty() || run {
                val all = normalize(entry.title) + " " + normalize(entry.text) + " " + normalize(Dates.searchWords(entry.whenSec, today, zone))
                words.all { all.contains(it) || entry.remote?.serverId?.let { id -> id in inAccountTexts[it].orEmpty() } == true }
            })
        }
    }

    /** The words of a search, [normalize]d. */
    fun words(query: String): List<String> = normalize(query).split(' ').filter { it.isNotEmpty() }

    /**
     * Makes two spellings of the same Persian word equal: Arabic ي and ك, the half-space, the
     * stretching line, Persian and Arabic digits, and capital letters all become the plain form.
     */
    fun normalize(text: String): String = buildString(text.length) {
        for (c in text.trim()) plain(c)?.let { append(it) }
    }

    private fun plain(c: Char): Char? = when (c) {
        'ي', 'ى' -> 'ی'
        'ك' -> 'ک'
        '‌', 'ـ' -> null
        in '۰'..'۹' -> '0' + (c - '۰')
        in '٠'..'٩' -> '0' + (c - '٠')
        else -> c.lowercaseChar()
    }

    /** A few words around the first place [word] (already [normalize]d) is in [text], as it is written there; null when it is not. */
    fun around(text: String, word: String): String? {
        val plain = StringBuilder(text.length)
        val places = IntArray(text.length)
        text.forEachIndexed { i, c -> plain(c)?.let { places[plain.length] = i; plain.append(it) } }
        val at = plain.indexOf(word).takeIf { it >= 0 && word.isNotEmpty() } ?: return null
        val from = (places[at] - AROUND_BEFORE).coerceAtLeast(0)
        val to = (from + AROUND_CHARS).coerceAtMost(text.length)
        // Only whole words: one cut at either end is left out (never the found one).
        val start = if (from == 0) 0 else text.indexOf(' ', from).takeIf { it in from..places[at] }?.plus(1) ?: places[at]
        val end = if (to == text.length) to else text.lastIndexOf(' ', to).takeIf { it > places[at + word.length - 1] } ?: to
        return (if (start > 0) "…" else "") + text.substring(start, end).replace(Regex("\\s+"), " ").trim() + (if (end < text.length) "…" else "")
    }

    private const val AROUND_BEFORE = 30
    private const val AROUND_CHARS = 110
}

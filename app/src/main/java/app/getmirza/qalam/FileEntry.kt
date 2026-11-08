package app.getmirza.qalam

import java.time.Instant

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
     * Keeps the entries of [kind] (all kinds when null) whose title or text contains [query].
     * An empty query keeps everything.
     */
    fun filter(entries: List<FileEntry>, kind: FileKind?, query: String): List<FileEntry> {
        val wanted = normalize(query)
        return entries.filter { entry ->
            (kind == null || entry.kind == kind) &&
                (wanted.isEmpty() || normalize(entry.title).contains(wanted) || normalize(entry.text).contains(wanted))
        }
    }

    /**
     * Makes two spellings of the same Persian word equal: Arabic ي and ك, the half-space, the
     * stretching line, Persian and Arabic digits, and capital letters all become the plain form.
     */
    fun normalize(text: String): String = buildString(text.length) {
        for (c in text.trim()) {
            when (c) {
                'ي', 'ى' -> append('ی')
                'ك' -> append('ک')
                '‌', 'ـ' -> Unit
                in '۰'..'۹' -> append('0' + (c - '۰'))
                in '٠'..'٩' -> append('0' + (c - '٠'))
                else -> append(c.lowercaseChar())
            }
        }
    }
}

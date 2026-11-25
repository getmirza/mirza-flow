package app.getmirza.keyboard.full

import java.util.Base64

/**
 * One clipboard item. [copiedAt] is wall-clock time (ms), so expiry survives a reboot. [formatted]: the copy had
 * styling (bold, links), so «متن ساده» is offered. [uri] is for an image item (B4); text items leave it null.
 */
data class ClipItem(
    val id: Long,
    val text: String,
    val kind: ClipKind,
    val copiedAt: Long,
    val pinned: Boolean = false,
    val formatted: Boolean = false,
    val uri: String? = null,
)

/**
 * The clipboard history's rules (spec ک۱), as pure functions on an immutable list, newest first.
 * Defaults (chosen for B3): unpinned items expire after 1 hour (like Gboard); at most 30 unpinned and 30 pinned
 * items; one item at most 5,000 characters (longer copies are not kept, they still paste from the system clipboard);
 * at most 60,000 characters in all.
 */
object MirzaClipHistory {
    const val EXPIRY_MS = 60 * 60 * 1000L
    const val MAX_ITEMS = 30
    const val MAX_PINNED = 30
    const val MAX_ITEM_CHARS = 5_000
    const val MAX_TOTAL_CHARS = 60_000

    fun add(items: List<ClipItem>, raw: String, now: Long, formatted: Boolean = false): List<ClipItem> {
        val text = raw.trim()
        if (text.isEmpty() || text.length > MAX_ITEM_CHARS) return items
        val old = items.firstOrNull { it.text == text }
        val item = ClipItem(
            id = old?.id ?: ((items.maxOfOrNull { it.id } ?: 0) + 1),
            text = text,
            kind = MirzaClipClassifier.classify(text),
            copiedAt = now,
            pinned = old?.pinned ?: false,
            formatted = formatted || (old?.formatted ?: false),
        )
        return prune(listOf(item) + items.filter { it.text != text }, now)
    }

    /** Drops expired unpinned items, then the oldest unpinned items over the count and size caps. */
    fun prune(items: List<ClipItem>, now: Long): List<ClipItem> {
        val alive = items.filter { it.pinned || it.uri != null || now - it.copiedAt < EXPIRY_MS }
        val kept = mutableListOf<ClipItem>()
        var unpinned = 0
        var chars = 0
        for (item in alive) {
            if (!item.pinned) {
                if (unpinned >= MAX_ITEMS || chars + item.text.length > MAX_TOTAL_CHARS) continue
                unpinned++
            }
            chars += item.text.length
            kept += item
        }
        return kept
    }

    fun canPin(items: List<ClipItem>) = items.count { it.pinned } < MAX_PINNED

    /** Pins or unpins [id]; a pin past [MAX_PINNED] is refused and the list is returned unchanged. */
    fun pin(items: List<ClipItem>, id: Long, on: Boolean): List<ClipItem> {
        if (on && !canPin(items)) return items
        return items.map { if (it.id == id) it.copy(pinned = on) else it }
    }

    fun delete(items: List<ClipItem>, id: Long) = items.filter { it.id != id }

    /** «پاک کردن همه»: pinned items stay. */
    fun deleteUnpinned(items: List<ClipItem>) = items.filter { it.pinned }

    fun filter(items: List<ClipItem>, kind: ClipKind?) = if (kind == null) items else items.filter { it.kind == kind }

    /** The kinds in [items], in [ClipKind] order: the page shows a filter only for these. */
    fun kindsPresent(items: List<ClipItem>): List<ClipKind> = ClipKind.entries.filter { k -> items.any { it.kind == k } }
}

/**
 * The history file's format: one line per item, tab-separated: id, copiedAt, pinned, kind, formatted, base64(text),
 * base64(uri). A line that does not read (a broken file, a kind from a newer version) is skipped.
 */
object MirzaClipCodec {
    private val enc = Base64.getEncoder()
    private val dec = Base64.getDecoder()

    fun encode(items: List<ClipItem>): String = items.joinToString("\n") {
        listOf(
            it.id, it.copiedAt, if (it.pinned) 1 else 0, it.kind.name, if (it.formatted) 1 else 0,
            enc.encodeToString(it.text.toByteArray()), it.uri?.let { u -> enc.encodeToString(u.toByteArray()) }.orEmpty(),
        ).joinToString("\t")
    }

    fun decode(data: String): List<ClipItem> = data.lineSequence().mapNotNull { line ->
        runCatching {
            val f = line.split('\t')
            if (f.size < 7) return@runCatching null
            ClipItem(
                id = f[0].toLong(),
                copiedAt = f[1].toLong(),
                pinned = f[2] == "1",
                kind = ClipKind.valueOf(f[3]),
                formatted = f[4] == "1",
                text = String(dec.decode(f[5])),
                uri = f[6].takeIf { it.isNotEmpty() }?.let { String(dec.decode(it)) },
            )
        }.getOrNull()
    }.toList()
}

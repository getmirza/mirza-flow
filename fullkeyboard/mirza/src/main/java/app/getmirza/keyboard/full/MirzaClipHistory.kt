package app.getmirza.keyboard.full

import java.util.Base64

/**
 * One clipboard item. [copiedAt] is wall-clock time (ms), so expiry survives a reboot. [formatted]: the copy had
 * styling (bold, links), so «متن ساده» is offered. [uri] is for an image item (B4); text items leave it null.
 * A copied file ([ClipKind.FILE], [MirzaClipFiles]): [text] is its name, [mime] its type, [size] its bytes.
 */
data class ClipItem(
    val id: Long,
    val text: String,
    val kind: ClipKind,
    val copiedAt: Long,
    val pinned: Boolean = false,
    val formatted: Boolean = false,
    val uri: String? = null,
    val mime: String? = null,
    val size: Long = 0,
)

/**
 * The clipboard history's rules (spec ک۱), as pure functions on an immutable list, newest first.
 * Defaults (chosen for B3): unpinned items expire after 24 hours (owner, 1 Dec: 1 hour, like Gboard, looked like a
 * wiped history after each install); at most 30 unpinned and 30 pinned
 * items; one item at most 5,000 characters (longer copies are not kept, they still paste from the system clipboard);
 * at most 60,000 characters in all.
 */
object MirzaClipHistory {
    const val EXPIRY_MS = 24 * 60 * 60 * 1000L
    const val MAX_ITEMS = 30
    const val MAX_PINNED = 30
    const val MAX_ITEM_CHARS = 5_000
    const val MAX_TOTAL_CHARS = 60_000
    /** Copied pictures and files, all together (review of 1.2.6: 60 items of up to 25 MB could fill the phone). */
    const val MAX_TOTAL_BYTES = 200L * 1024 * 1024

    /**
     * Adds [raw] as the newest item. The text is kept exactly as copied (spaces, line breaks: C5); the same text with
     * other spaces around it is the same item.
     */
    fun add(items: List<ClipItem>, raw: String, now: Long, formatted: Boolean = false): List<ClipItem> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || raw.length > MAX_ITEM_CHARS) return items
        val old = items.firstOrNull { it.uri == null && it.text.trim() == trimmed }
        val item = ClipItem(
            id = old?.id ?: ((items.maxOfOrNull { it.id } ?: 0) + 1),
            text = raw,
            kind = MirzaClipClassifier.classify(trimmed),
            copiedAt = now,
            pinned = old?.pinned ?: false,
            formatted = formatted || (old?.formatted ?: false),
        )
        return prune(listOf(item) + items.filter { it.uri != null || it.text.trim() != trimmed }, now)
    }

    /**
     * A screenshot kept on the page with its bookmark (owner, 28 Nov): a pinned picture item, [label] its name for the
     * screen reader. The same picture twice is one item. Refused, like any pin, past the pinned caps.
     */
    /**
     * A new screenshot comes into the history like a copy (owner, 28 Nov: "a screenshot is a copy too; it goes back as
     * new ones come"): unpinned, at its time, and it expires like the others. One already there stays as it is.
     */
    fun addShot(items: List<ClipItem>, uri: String, label: String, takenAt: Long): List<ClipItem> {
        if (items.any { it.uri == uri }) return items
        val item = ClipItem((items.maxOfOrNull { it.id } ?: 0) + 1, label, ClipKind.IMAGE, takenAt, uri = uri)
        // Newest first, as the copies are: before the first unpinned item that is older.
        val at = items.indexOfFirst { !it.pinned && it.copiedAt <= takenAt }.let { if (it < 0) items.size else it }
        return items.take(at) + item + items.drop(at)
    }

    /**
     * A picture or a file copied in another app ([MirzaClipFiles]) comes in as the newest item. The same one copied
     * again (the same bytes, so the same [ClipItem.uri]) is one item: it moves to the front, and a pinned one stays as
     * it is.
     */
    fun addCopied(items: List<ClipItem>, item: ClipItem): List<ClipItem> {
        if (items.any { it.uri == item.uri && it.pinned }) return items
        return listOf(item.copy(id = (items.maxOfOrNull { it.id } ?: 0) + 1, pinned = false)) + items.filter { it.uri != item.uri }
    }

    fun addImage(items: List<ClipItem>, uri: String, label: String, takenAt: Long): List<ClipItem> {
        items.firstOrNull { it.uri == uri }?.let { old -> return pin(items, old.id, true) }
        if (!canPin(items)) return items
        val item = ClipItem((items.maxOfOrNull { it.id } ?: 0) + 1, label, ClipKind.IMAGE, takenAt, pinned = true, uri = uri)
        return listOf(item) + items
    }

    /**
     * Drops expired unpinned items, then the oldest unpinned items over the count and size caps. Pinned items are
     * counted first (C4): the unpinned ones only get what is left of [MAX_TOTAL_CHARS].
     */
    fun prune(items: List<ClipItem>, now: Long): List<ClipItem> {
        val alive = items.filter { it.pinned || now - it.copiedAt < EXPIRY_MS }
        var chars = alive.filter { it.pinned }.sumOf { it.text.length }
        var bytes = alive.filter { it.pinned }.sumOf { it.size }
        var unpinned = 0
        return alive.filter { item ->
            if (item.pinned) return@filter true
            if (unpinned >= MAX_ITEMS || chars + item.text.length > MAX_TOTAL_CHARS || bytes + item.size > MAX_TOTAL_BYTES) return@filter false
            unpinned++
            chars += item.text.length
            bytes += item.size
            true
        }
    }

    /** A pin is allowed while fewer than [MAX_PINNED] are pinned and the pinned texts stay within [MAX_TOTAL_CHARS]. */
    fun canPin(items: List<ClipItem>, id: Long? = null): Boolean {
        val pinned = items.filter { it.pinned }
        val target = items.firstOrNull { it.id == id && !it.pinned }
        val extra = target?.text?.length ?: 0
        return pinned.size < MAX_PINNED && pinned.sumOf { it.text.length } + extra <= MAX_TOTAL_CHARS &&
            pinned.sumOf { it.size } + (target?.size ?: 0) <= MAX_TOTAL_BYTES
    }

    /**
     * Pins or unpins [id]; a pin past the caps is refused and the list is returned unchanged. An unpin starts the
     * item's life again at [now] (owner's phone, 1 Dec: an item older than the expiry, kept only by its pin, vanished
     * at once after the unpin). [now] null leaves its time as it was.
     */
    fun pin(items: List<ClipItem>, id: Long, on: Boolean, now: Long? = null): List<ClipItem> {
        if (on && !canPin(items, id)) return items
        return items.map {
            when {
                it.id != id -> it
                !on && it.pinned && now != null -> it.copy(pinned = false, copiedAt = now)
                else -> it.copy(pinned = on)
            }
        }
    }

    /** The pinned texts in the page's order (pictures stay on the phone): what [MirzaPinSync] keeps on the account. */
    fun pinnedTexts(items: List<ClipItem>): List<String> = items.filter { it.pinned && it.uri == null }.map { it.text }

    /**
     * Makes the pinned texts exactly [texts], in that order (the account's merged pins, [MirzaPinSync]): a text pinned
     * here but not in [texts] is unpinned (its life starts again at [now], as an unpin does), a text in the history is
     * pinned, a new one is added pinned. Pictures and unpinned items keep their place.
     */
    fun syncPins(items: List<ClipItem>, texts: List<String>, now: Long): List<ClipItem> {
        val order = texts.map { it.trim() }.withIndex().associate { (i, t) -> t to i }
        var list = items.map {
            when {
                it.uri != null -> it
                it.pinned && it.text.trim() !in order -> it.copy(pinned = false, copiedAt = now)
                !it.pinned && it.text.trim() in order -> it.copy(pinned = true)
                else -> it
            }
        }
        val present = list.filter { it.pinned && it.uri == null }.map { it.text.trim() }.toSet()
        var nextId = (list.maxOfOrNull { it.id } ?: 0) + 1
        list = list + texts.filter { it.trim() !in present }.map {
            ClipItem(nextId++, it, MirzaClipClassifier.classify(it.trim()), now, pinned = true)
        }
        val slots = list.indices.filter { list[it].pinned && list[it].uri == null }
        val ordered = slots.map { list[it] }.sortedBy { order[it.text.trim()] ?: Int.MAX_VALUE }
        return list.toMutableList().also { out -> slots.zip(ordered).forEach { (slot, item) -> out[slot] = item } }
    }

    fun delete(items: List<ClipItem>, id: Long) = items.filter { it.id != id }

    /** «پاک کردن همه»: pinned items stay. */
    fun deleteUnpinned(items: List<ClipItem>) = items.filter { it.pinned }

    /** The page's order (owner, 5 Dec): recent unpinned items first (newest first), then pinned items at the end. */
    fun pinnedLast(items: List<ClipItem>): List<ClipItem> = items.filter { !it.pinned } + items.filter { it.pinned }

    /** Kept for compatibility where callers explicitly want pinned first. */
    fun pinnedFirst(items: List<ClipItem>): List<ClipItem> = items.filter { it.pinned } + items.filter { !it.pinned }

    fun filter(items: List<ClipItem>, kind: ClipKind?) = if (kind == null) items else items.filter { it.kind == kind }

    /** The kinds in [items], in [ClipKind] order: the page shows a filter only for these. */
    fun kindsPresent(items: List<ClipItem>): List<ClipKind> = ClipKind.entries.filter { k -> items.any { it.kind == k } }
}

/**
 * The history file's format: one line per item, tab-separated: id, copiedAt, pinned, kind, formatted, base64(text),
 * base64(uri); a copied file's line has two more: base64(mime), size. A line that does not read (a broken file, a kind
 * from a newer version) is skipped; a line without the last two (written before files were kept) reads as before.
 */
object MirzaClipCodec {
    private val enc = Base64.getEncoder()
    private val dec = Base64.getDecoder()

    fun encode(items: List<ClipItem>): String = items.joinToString("\n") {
        (listOf(
            it.id, it.copiedAt, if (it.pinned) 1 else 0, it.kind.name, if (it.formatted) 1 else 0,
            enc.encodeToString(it.text.toByteArray()), it.uri?.let { u -> enc.encodeToString(u.toByteArray()) }.orEmpty(),
        ) + if (it.mime == null && it.size == 0L) emptyList() else listOf(enc.encodeToString(it.mime.orEmpty().toByteArray()), it.size)).joinToString("\t")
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
                mime = f.getOrNull(7)?.takeIf { it.isNotEmpty() }?.let { String(dec.decode(it)) },
                size = f.getOrNull(8)?.toLongOrNull() ?: 0,
            )
        }.getOrNull()
    }.toList()
}

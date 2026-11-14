package app.getmirza.keyboard

import app.getmirza.qalam.DictationItem

/**
 * The whole history of the account's dictations, a page at a time. The server's history call has no page number, only
 * `limit`, so each «more» asks for a longer list and the newest [step] more items show up at the end.
 */
class WritingsPager(
    private val fetch: (query: String, limit: Int) -> List<DictationItem>,
    private val step: Int = STEP,
) {
    var items: List<DictationItem> = emptyList()
        private set
    var hasMore = false
        private set
    private var limit = 0

    /** Starts again (a new search, or a refresh) with one page. */
    fun first(query: String) {
        limit = step
        load(query, previous = 0)
    }

    fun more(query: String) {
        limit += step
        load(query, previous = items.size)
    }

    private fun load(query: String, previous: Int) {
        val got = fetch(query, limit).distinctBy { it.uid }
        items = got
        // A short answer means the end. Blank texts are dropped on the way, so a full answer is not proof of more:
        // a longer ask that brings nothing new ends it too.
        hasMore = got.size >= limit && got.size > previous
    }

    companion object {
        const val STEP = 30
    }
}

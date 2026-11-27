package app.getmirza.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AskSyncTest {
    private class MemoryStore : AskStore {
        val threads = LinkedHashMap<String, AskThread>()
        val messages = LinkedHashMap<String, StoredMessage>()
        val meta = HashMap<String, String>()
        override fun threads(libraryId: String?) = threads.values.filter { !it.deleted && it.libraryId == libraryId }.sortedByDescending { it.updatedMs }
        override fun thread(ref: String) = threads[ref]
        override fun putThread(thread: AskThread) { threads[thread.ref] = thread }
        override fun messages(threadRef: String) = messages.values.filter { it.threadRef == threadRef }.sortedBy { it.atMs }
        override fun putMessage(message: StoredMessage) { messages[message.ref] = message }
        override fun removeMessage(ref: String) { messages.remove(ref) }
        override fun removeThread(ref: String) { threads.remove(ref); messages.values.removeAll { it.threadRef == ref } }
        override fun inState(state: StoredMessage.State) = messages.values.filter { it.state == state }.sortedBy { it.atMs }
        override fun dirtyThreads() = threads.values.filter { it.dirty }
        override fun meta(key: String) = meta[key]
        override fun setMeta(key: String, value: String?) { if (value == null) meta.remove(key) else meta[key] = value }
    }

    /** The account: keeps what it is sent, answers by the phone's ids like the real one. */
    private class FakeServer : AskServer {
        var online = true
        var refuse: Int? = null
        val threads = LinkedHashMap<String, AskThread>()
        val messages = LinkedHashMap<String, StoredMessage>()
        var modelCalls = 0
        val histories = ArrayList<List<AskMessage>>()
        var changesPages: MutableList<ThreadPage> = mutableListOf()
        var olderPages: MutableList<MessagePage> = mutableListOf()
        val olderAsked = ArrayList<String?>()

        private fun reach() { if (!online) throw IOException("offline") }
        override fun changes(since: String?): ThreadPage { reach(); return changesPages.removeAt(0) }
        override fun putThread(thread: AskThread) { reach(); threads[thread.ref] = thread }
        override fun putMessage(message: StoredMessage) { reach(); messages[message.ref] = message }
        override fun olderMessages(threadRef: String, before: String?): MessagePage { reach(); olderAsked += before; return olderPages.removeAt(0) }
        override fun ask(thread: AskThread, question: StoredMessage, answerRef: String, history: List<AskMessage>, traceId: String): AskOutcome {
            if (!online) return AskOutcome.Failed("no internet", offline = true)
            refuse?.let { return AskOutcome.Failed("no credit", it) }
            messages[answerRef]?.let { return AskOutcome.Answered(it.message) }
            modelCalls++
            histories += history
            val answer = AskMessage(fromUser = false, text = "answer to " + question.message.text)
            messages[question.ref] = question
            messages[answerRef] = StoredMessage(thread.ref, answerRef, answer, 0, StoredMessage.State.SENT)
            return AskOutcome.Answered(answer)
        }
    }

    private var clock = 1_000L
    private val store = MemoryStore()
    private val server = FakeServer()
    private val sync = AskSync(store, server) { clock++ }

    @Test fun `a new conversation does not replace the one before`() {
        val first = sync.ask(null, null, "What did we decide?")
        sync.flush()
        val second = sync.ask(null, null, "Who owns the budget?")
        sync.flush()
        assertTrue(first != second)
        assertEquals(listOf(second, first), store.threads(null).map { it.ref })
        assertEquals(2, store.messages(first).size)
        assertEquals("What did we decide?", store.thread(first)!!.title)
    }

    @Test fun `a question asked offline waits on the phone and is asked once online`() {
        server.online = false
        val ref = sync.ask(null, null, "Open tasks?")
        assertTrue(sync.flush().offline)
        val waiting = store.messages(ref).single()
        assertEquals(StoredMessage.State.PENDING, waiting.state)
        assertTrue(waiting.message.pending)

        server.online = true
        assertEquals(1, sync.flush().asked)
        assertEquals(listOf(StoredMessage.State.SENT, StoredMessage.State.SENT), store.messages(ref).map { it.state })
        assertEquals("answer to Open tasks?", store.messages(ref).last().message.text)
        assertTrue(ref in server.threads)
    }

    @Test fun `asking again after a lost answer does not ask the model twice`() {
        val ref = sync.ask(null, null, "Budget?")
        val q = store.messages(ref).single()
        // The account answered, but the phone never heard back: the question is still waiting here.
        server.ask(store.thread(ref)!!, q, AskSync.answerRef(q.ref), emptyList(), "t")
        sync.flush()
        assertEquals(1, server.modelCalls)
        assertEquals("answer to Budget?", store.messages(ref).last().message.text)
    }

    @Test fun `a follow-up carries the conversation so far, not other conversations`() {
        val ref = sync.ask(null, null, "First?")
        sync.flush()
        sync.ask(null, null, "Elsewhere?")
        sync.flush()
        sync.ask(null, ref, "And then?")
        sync.flush()
        assertEquals(listOf("First?", "answer to First?"), server.histories.last().map { it.text })
    }

    @Test fun `a refused question shows why and can be asked again`() {
        server.refuse = 402
        val ref = sync.ask(null, null, "Q?")
        sync.flush()
        val (q, reason) = store.messages(ref)
        assertEquals(StoredMessage.State.FAILED, q.state)
        assertTrue(reason.message.failed)

        server.refuse = null
        sync.retry(q.ref)
        sync.flush()
        assertEquals(listOf("Q?", "answer to Q?"), store.messages(ref).map { it.message.text })
        assertTrue(store.messages(ref).none { it.message.failed })
    }

    @Test fun `signed out, the question keeps waiting instead of failing`() {
        server.refuse = 401
        val ref = sync.ask(null, null, "Q?")
        sync.flush()
        assertEquals(StoredMessage.State.PENDING, store.messages(ref).single().state)
    }

    @Test fun `a delete leaves the list at once and reaches the account later`() {
        val ref = sync.ask(null, null, "Q?")
        sync.flush()
        server.online = false
        sync.delete(ref)
        assertTrue(store.threads(null).isEmpty())
        sync.flush()
        server.online = true
        sync.flush()
        assertTrue(server.threads[ref]!!.deleted)
        assertNull(store.thread(ref))
        assertTrue(store.messages(ref).isEmpty())
    }

    @Test fun `conversations from the account arrive page by page and deletes elsewhere remove them here`() {
        store.putThread(AskThread("t-gone-elsewhere", null, "Old", 5))
        server.changesPages = mutableListOf(
            ThreadPage(listOf(AskThread("t-from-other-phone", null, "From the other phone", 10, 4)), "c1", hasMore = true),
            ThreadPage(listOf(AskThread("t-gone-elsewhere", null, "Old", 11, deleted = true)), "c2", hasMore = false),
        )
        assertTrue(sync.pull())
        assertEquals(listOf("t-from-other-phone"), store.threads(null).map { it.ref })
        assertEquals("c2", store.meta("threads_cursor"))
    }

    @Test fun `a rename made here offline is not undone by the account's older copy`() {
        store.putThread(AskThread("t-renamed-here", null, "Old name", 5))
        server.online = false
        sync.rename("t-renamed-here", "New name")
        server.online = true
        server.changesPages = mutableListOf(ThreadPage(listOf(AskThread("t-renamed-here", null, "Old name", 6)), "c1", hasMore = false))
        sync.pull()
        assertEquals("New name", store.thread("t-renamed-here")!!.title)
        sync.flush()
        assertEquals("New name", server.threads["t-renamed-here"]!!.title)
    }

    @Test fun `older messages come a page at a time and stop at the start`() {
        val ref = "t-long-conversation"
        store.putThread(AskThread(ref, null, "Long", 5))
        fun msg(n: Int) = StoredMessage(ref, "m-$n", AskMessage(n % 2 == 0, "line $n"), n.toLong(), StoredMessage.State.SENT)
        server.olderPages = mutableListOf(
            MessagePage(listOf(msg(3), msg(4)), "older-1", hasMore = true),
            MessagePage(listOf(msg(1), msg(2)), null, hasMore = false),
        )
        assertEquals(true, sync.loadOlder(ref))
        assertEquals(false, sync.loadOlder(ref))
        assertEquals(false, sync.loadOlder(ref))
        assertEquals(listOf(null, "older-1"), server.olderAsked)
        assertEquals(listOf("line 1", "line 2", "line 3", "line 4"), store.messages(ref).map { it.message.text })
    }

    @Test fun `offline, older messages say so and try again later`() {
        server.online = false
        assertNull(sync.loadOlder("t-any-conversation"))
        assertFalse(store.meta.containsKey("older_done:t-any-conversation"))
    }

    @Test fun `the conversation kept before becomes a saved one and goes to the account`() {
        sync.adopt(null, listOf(AskMessage(true, "Old question"), AskMessage(false, "Old answer"), AskMessage(false, "no internet", failed = true)), 50_000)
        val t = store.threads(null).single()
        assertEquals("Old question", t.title)
        assertEquals(listOf("Old question", "Old answer"), store.messages(t.ref).map { it.message.text })
        sync.flush()
        assertEquals(2, server.messages.size)
        assertTrue(store.messages(t.ref).all { it.state == StoredMessage.State.SENT })
        assertFalse(store.thread(t.ref)!!.dirty)
    }

    @Test fun `ids fit what the account accepts`() {
        val ref = AskSync.newRef("t")
        assertTrue(ref.matches(Regex("^[A-Za-z0-9._:-]{8,80}$")))
        assertTrue(AskSync.answerRef(AskSync.newRef("m")).matches(Regex("^[A-Za-z0-9._:-]{8,80}$")))
    }

    @Test fun `server times read with or without the zone`() {
        assertEquals(0L, AccountAskServer.millis(""))
        assertEquals(1_700_000_000_000L, AccountAskServer.millis("2023-11-14T22:13:20Z"))
        assertEquals(1_700_000_000_000L, AccountAskServer.millis("2023-11-14T22:13:20"))
        assertEquals(1_700_000_000_000L, AccountAskServer.millis("2023-11-14T22:13:20+00:00"))
    }

}

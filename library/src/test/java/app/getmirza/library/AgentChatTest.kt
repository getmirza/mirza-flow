package app.getmirza.library

import app.getmirza.qalam.ApiException
import app.getmirza.library.AgentMessage.Kind
import app.getmirza.library.AgentMessage.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AgentChatTest {
    /** The account: one question is asked once, whatever is repeated. */
    private inner class Account : AgentServer {
        var online = true
        var refuse: Int? = null
        val kept = LinkedHashMap<String, Pair<Long, AgentMessage>>()
        var jobs = emptyList<AgentJob>()
        val asked = ArrayList<String>()
        var downloads = 0
        private var rev = 0L

        private fun reach() {
            if (!online) throw IOException("offline")
            refuse?.let { throw ApiException(it, "refused") }
        }
        fun put(m: AgentMessage) { kept[m.ref] = ++rev to m }
        fun finish(ref: String, state: State, answer: String? = null, reason: String? = null) {
            put(kept.getValue(ref).second.copy(state = state, reason = reason))
            answer?.let { put(AgentMessage("$ref-a", false, Kind.TEXT, it, clock)) }
        }
        /** What the user does while a page of news is on its way. */
        var during: () -> Unit = {}
        override fun feed(since: Long): AgentFeed {
            reach()
            during()
            return AgentFeed(kept.values.filter { it.first > since }.map { it.second }, rev, false, jobs)
        }
        override fun say(message: AgentMessage): AgentMessage {
            reach()
            val old = kept[message.ref]?.second
            if (old == null || (message.retry && old.state == State.FAILED)) {
                asked += message.text
                put(message.copy(state = State.WORKING, retry = false))
            }
            return kept.getValue(message.ref).second
        }
        override fun answer(ref: String, yes: Boolean): AgentMessage {
            reach()
            put(kept.getValue(ref).second.copy(state = State.DONE, text = if (yes) "شد" else "نشد"))
            return kept.getValue(ref).second
        }
        override fun file(ref: String, to: File) { reach(); downloads++; to.writeText("PDF") }
    }

    @get:Rule val folder = TemporaryFolder()
    private var clock = 1_000_000_000L
    private lateinit var account: Account
    private lateinit var chat: AgentChat
    private fun reopen() = AgentChat(File(folder.root, "chat.json"), account) { clock }

    @Before fun start() { account = Account(); chat = reopen() }

    private fun texts() = chat.messages.map { it.text }

    @Test fun `an answer that came while the app was closed is there when it opens again`() {
        chat.ask("خلاصه بساز")
        chat.sync()
        assertEquals(State.WORKING, chat.messages.single().state)
        chat = reopen() // closed in the middle
        assertTrue(chat.working)
        account.finish(chat.messages.single().ref, State.DONE, "ساختم")
        account.put(AgentMessage("f1", false, Kind.FILE, "خلاصه", clock + 5, title = "خلاصه.pdf", fileKind = "document", fileBytes = 4_000))
        clock += 9_000
        val events = chat.sync()
        assertEquals(listOf("خلاصه بساز", "ساختم", "خلاصه"), texts())
        assertFalse(chat.working)
        val answered = events.first { it.first == "agent_answered" }.second
        assertEquals(true, answered["ok"])
        assertEquals(9_000L, answered["ms"])
        assertEquals("file", events.first { it.first == "agent_got" }.second["kind"])
    }

    @Test fun `without internet the question waits, and is asked once`() {
        account.online = false
        chat.ask("سلام")
        chat.sync()
        assertTrue(chat.offline)
        assertEquals(State.LOCAL, chat.messages.single().state)
        chat = reopen()
        account.online = true
        chat.sync(); chat.sync()
        assertEquals(listOf("سلام"), account.asked)
        assertFalse(chat.offline)
    }

    @Test fun `a failed question says why and is asked again only by the user`() {
        chat.ask("ترجمه کن"); chat.sync()
        val ref = chat.messages.single().ref
        account.finish(ref, State.FAILED, reason = "no_credit")
        chat.sync(); chat.sync()
        assertEquals("no_credit", chat.messages.single().reason)
        assertEquals(1, account.asked.size)
        assertEquals("agent_retry", chat.retry(ref).single().first)
        chat.sync()
        assertEquals(2, account.asked.size)
        assertTrue(chat.retry(ref).isEmpty()) // it is being answered
    }

    @Test fun `a question the account refuses does not block the ones after it`() {
        chat.ask("بد"); account.refuse = 422; chat.sync()
        // The feed was refused too: the server is not "gone", only waiting.
        assertEquals("refused_422", chat.messages.single().reason)
        account.refuse = null
        chat.ask("خوب"); chat.sync()
        assertEquals(listOf("خوب"), account.asked)
    }

    @Test fun `an account without an agent gets the old page for a day, and nothing waits to be sent`() {
        account.refuse = 404
        chat.ask("سلام"); chat.sync()
        assertFalse(chat.offered)
        assertTrue(chat.messages.isEmpty())
        chat = reopen()
        assertFalse(chat.offered)
        clock += AgentChat.DAY_MS + 1
        assertTrue(chat.offered)
    }

    @Test fun `only a question that was not taken is left for the old page`() {
        chat.ask("گرفته شد"); chat.sync()
        account.refuse = 404; chat.sync()
        assertEquals("", chat.untaken) // it was taken and paid here: never asked a second time
        clock += AgentChat.DAY_MS + 1
        chat.ask("نگرفت"); chat.sync()
        assertEquals("نگرفت", chat.untaken)
    }

    @Test fun `a server that is restarting costs nothing, and is not called no internet`() {
        chat.ask("یک"); chat.sync()
        account.refuse = 503
        chat.ask("دو"); chat.sync()
        assertTrue(chat.offered); assertTrue(chat.down); assertFalse(chat.offline)
        assertEquals(listOf("یک", "دو"), texts())
        account.refuse = null; chat.sync()
        assertFalse(chat.down)
        assertEquals(listOf("یک", "دو"), account.asked)
    }

    @Test fun `send again tapped while news is on its way is not lost`() {
        chat.ask("ترجمه کن"); chat.sync()
        val ref = chat.messages.single().ref
        account.finish(ref, State.FAILED, reason = "timeout"); chat.sync()
        account.put(account.kept.getValue(ref).second) // read again, as the overlap does
        account.during = { chat.retry(ref) }
        chat.sync()
        assertEquals(State.LOCAL, chat.messages.single().state)
        account.during = {}
        chat.sync()
        assertEquals(2, account.asked.size)
    }

    @Test fun `a yes that did not arrive leaves the question open`() {
        account.put(AgentMessage("c1", false, Kind.CONFIRM, "پاک شود؟", clock, State.OPEN)); chat.sync()
        account.online = false
        assertFalse(chat.answer("c1", true))
        assertEquals(State.OPEN, chat.messages.single().state)
        account.online = true
        assertTrue(chat.answer("c1", true))
        assertEquals("شد", chat.messages.single().text)
    }

    @Test fun `a file is brought once, under its own safe name, and never half`() {
        val m = AgentMessage("f1", false, Kind.FILE, "", clock, title = "../جلسه: یک.pdf")
        account.online = false
        assertTrue(runCatching { chat.open(m, folder.root) }.exceptionOrNull() is IOException)
        assertEquals(0, File(folder.root, "f1").listFiles().orEmpty().size)
        account.online = true
        val file = chat.open(m, folder.root)
        assertEquals("f1", file.parentFile?.name)
        assertEquals("pdf", file.extension)
        chat.open(m, folder.root)
        assertEquals(1, account.downloads)
    }

    @Test fun `the same words again soon after are a sign the answer was not good`() {
        assertEquals(false, chat.ask("چه شد؟").single().second["again"])
        clock += 60_000
        assertEquals(true, chat.ask("چه شد؟ ").single().second["again"])
        assertFalse(chat.ask("راز").toString().contains("راز")) // no words of the user in statistics
    }

    @Test fun `another account sees nothing of this one`() {
        chat.ask("خصوصی"); chat.sync(); chat.forget()
        assertTrue(reopen().messages.isEmpty())
    }

    @Test fun `what the server sends is read`() {
        val feed = AgentJson.feed("""{"items":[
            {"ref":"app1","role":"user","kind":"text","title":null,"state":"answering","reason":null,"rev":5,"text":"س","at":7,"file":null},
            {"ref":"app2","role":"assistant","kind":"file","title":"الف.pdf","state":"done","rev":6,"text":"","at":8,"file":{"kind":"document","bytes":12}},
            {"ref":"app3","role":"assistant","kind":"confirm","state":"open","rev":7,"text":"؟","at":9}],
            "cursor":7,"more":false,"jobs":[{"id":"o1","label":"پی‌دی‌اف","title":"جلسه"}]}""")
        assertEquals(listOf(State.WORKING, State.DONE, State.OPEN), feed.items.map { it.state })
        assertEquals(12L, feed.items[1].fileBytes)
        assertEquals("", feed.items[0].title)
        assertEquals(AgentJob("پی‌دی‌اف", "جلسه"), feed.jobs.single())
    }

    @Test fun `links to files and moments, and the question's trace`() {
        assertEquals("a-1" to null, AgentChat.fileLink("file:a-1"))
        assertEquals("a-1" to 95_000L, AgentChat.fileLink("file:a-1@95"))
        assertNull(AgentChat.fileLink("https://x.ir"))
        assertNull(AgentChat.fileLink("file:a-1@01:24"))
        assertEquals("019b5f2c-aaaa-7bbb-8ccc-0123456789ab", AgentChat.trace("app019b5f2caaaa7bbb8ccc0123456789ab"))
    }
}

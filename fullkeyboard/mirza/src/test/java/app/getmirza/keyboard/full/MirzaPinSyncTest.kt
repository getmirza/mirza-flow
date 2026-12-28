package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.ApiException
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.IOException
import java.util.concurrent.Future
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Pins kept on the account (owner, 16 Dec 2026): the merge rules, and what is (not) sent. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
class MirzaPinSyncTest {
    private fun base(vararg texts: String) = texts.map(MirzaPinMerge::hash).toSet()

    // The merge

    @Test fun `a new phone gets the union, its own pins first`() {
        assertEquals(listOf("a", "b", "c"), MirzaPinMerge.mergeClip(listOf("a", "b"), listOf("b", "c"), emptySet()))
    }

    @Test fun `a pin deleted here since the last sync stays deleted`() {
        assertEquals(listOf("b"), MirzaPinMerge.mergeClip(listOf("b"), listOf("a", "b"), base("a", "b")))
    }

    @Test fun `a pin deleted on another phone goes here too`() {
        assertEquals(listOf("b"), MirzaPinMerge.mergeClip(listOf("a", "b"), listOf("b"), base("a", "b")))
    }

    @Test fun `a new pin on either side is kept even with a base`() {
        assertEquals(listOf("a", "new here", "new there"), MirzaPinMerge.mergeClip(listOf("a", "new here"), listOf("a", "new there"), base("a")))
    }

    @Test fun `order is this phone's, then the account's others in its order, and spaces around do not make a new pin`() {
        val merged = MirzaPinMerge.mergeClip(listOf("کد ملی", "شبا"), listOf("z", " کد ملی ", "y"), emptySet())
        assertEquals(listOf("کد ملی", "شبا", "z", "y"), merged)
    }

    @Test fun `caps apply only to what is sent - count, too long, bytes, blanks`() {
        val many = (1..40).map { "pin $it" }
        assertEquals("the merge itself never drops a pin here", 40, MirzaPinMerge.mergeClip(many, null, emptySet()).size)
        assertEquals(MirzaPinMerge.MAX_CLIP, MirzaPinMerge.sendClip(many).size)
        val long = "x".repeat(MirzaPinMerge.MAX_CLIP_CHARS + 1)
        assertEquals(listOf("ok"), MirzaPinMerge.mergeClip(listOf(" ", "ok"), listOf("", long), emptySet()))
        // Persian is two bytes a letter: 5 × 5,000 letters is 50,000 bytes, over the 48 KB budget.
        val big = (1..5).map { "ب".repeat(4_999) + it }
        val kept = MirzaPinMerge.sendClip(big)
        assertEquals(big.take(4), kept)
        assertTrue(kept.sumOf { it.toByteArray().size } <= MirzaPinMerge.MAX_CLIP_BYTES)
    }

    @Test fun `emoji - at most 24, none with a space`() {
        val many = (0 until 30).map { "e$it" }
        assertEquals(MirzaEmoji.MAX_PINNED, MirzaPinMerge.sendEmoji(MirzaPinMerge.mergeEmoji(many, null, emptySet())).size)
        assertEquals(listOf("😀", "❤️"), MirzaPinMerge.mergeEmoji(listOf("😀"), listOf("a b", "❤️"), emptySet()))
    }

    @Test fun `corrupt account data is ignored`() {
        assertNull(MirzaPinMerge.parse("not json"))
        assertNull(MirzaPinMerge.parse("[1,2]"))
        val odd = MirzaPinMerge.parse("""{"clip_pins":"oops","emoji_pins":[1,"😀",null,{}],"version":-3}""")!!
        assertNull("a list of the wrong kind is unknown, not empty", odd.clip)
        assertEquals(listOf("😀"), odd.emoji)
        assertEquals(0, odd.version)
        // Unknown is not «deleted there»: the synced pin stays.
        assertEquals(listOf("a"), MirzaPinMerge.mergeClip(listOf("a"), odd.clip, base("a")))
    }

    @Test fun `the clipboard takes the merged pins in their order and unpins the rest`() {
        val items = listOf(
            ClipItem(1, "copy", ClipKind.TEXT, 100),
            ClipItem(2, "old pin", ClipKind.TEXT, 100, pinned = true),
            ClipItem(3, "b", ClipKind.TEXT, 100, pinned = true),
            ClipItem(4, "a", ClipKind.TEXT, 100),
            ClipItem(5, "pic", ClipKind.IMAGE, 100, pinned = true, uri = "content://x"),
        )
        val out = MirzaClipHistory.syncPins(items, listOf("a", "b", "new"), now = 900)
        assertEquals(listOf("a", "b", "new"), MirzaClipHistory.pinnedTexts(out))
        val old = out.first { it.text == "old pin" }
        assertFalse(old.pinned)
        assertEquals(900, old.copiedAt)
        assertTrue("pictures stay pinned", out.first { it.uri != null }.pinned)
        assertEquals("unpinned copies keep their place", "copy", out[0].text)
    }

    // The sync

    private class FakeServer(var answer: String = """{"clip_pins":[],"emoji_pins":[],"version":0}""") : MirzaPinSync.Server {
        val gets = mutableListOf<Unit>()
        val puts = mutableListOf<String>()
        var getError: IOException? = null
        val putErrors = ArrayDeque<IOException>()
        override fun get(): String {
            gets += Unit
            getError?.let { throw it }
            return answer
        }
        var deletes = 0
        override fun put(body: String): String {
            puts += body
            putErrors.removeFirstOrNull()?.let { throw it }
            return "{}"
        }
        override fun delete() { deletes++ }
    }

    private class FakeLocal(var clip: List<String>? = emptyList(), var emoji: List<String>? = emptyList()) : MirzaPinSync.Local {
        override fun clipPins() = clip
        override fun emojiPins() = emoji
        override fun setClipPins(texts: List<String>) { clip = texts }
        override fun setEmojiPins(emoji: List<String>) { this.emoji = emoji }
    }

    private lateinit var context: Context
    private val scheduled = mutableListOf<Runnable>()
    private var signedIn = true
    private var who = "user-1"
    private var now = 1_000_000L
    private val state get() = context.getSharedPreferences(MirzaPinSync.STATE, Context.MODE_PRIVATE)

    @Before fun clean() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(MirzaPinSync.STATE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun sync(server: FakeServer, local: FakeLocal) = MirzaPinSync(
        state = context.getSharedPreferences(MirzaPinSync.STATE, Context.MODE_PRIVATE),
        run = { it.run() },
        later = { _, task -> scheduled += task; null as Future<*>? },
        signedIn = { signedIn },
        account = { who },
        server = server,
        local = local,
        clock = { now },
    )

    private fun runScheduled() = scheduled.toList().also { scheduled.clear() }.forEach { it.run() }

    @Test fun `signed out, nothing is read or sent`() {
        signedIn = false
        val server = FakeServer()
        val s = sync(server, FakeLocal(listOf("secret"), listOf("😀")))
        s.maybeSync()
        s.syncNow()
        s.changed()
        runScheduled()
        assertTrue(server.gets.isEmpty())
        assertTrue(server.puts.isEmpty())
    }

    @Test fun `both switches off, nothing is read or sent`() {
        state.edit().putBoolean(MirzaPinSync.CLIP_ON, false).putBoolean(MirzaPinSync.EMOJI_ON, false).commit()
        val server = FakeServer()
        val s = sync(server, FakeLocal(listOf("secret")))
        s.syncNow()
        s.changed()
        runScheduled()
        assertTrue(server.gets.isEmpty() && server.puts.isEmpty())
    }

    @Test fun `a new phone gets the account's pins and sends the union with the version it read, never a voice print`() {
        val server = FakeServer("""{"clip_pins":["کد ملی"],"emoji_pins":["😀"],"voice_print":"AAAA","version":7}""")
        val local = FakeLocal(listOf("شبا"), listOf("❤️"))
        sync(server, local).maybeSync()
        assertEquals(listOf("شبا", "کد ملی"), local.clip)
        assertEquals(listOf("❤️", "😀"), local.emoji)
        val sent = JSONObject(server.puts.single())
        assertEquals(7, sent.getInt("base_version"))
        assertEquals("شبا", sent.getJSONArray("clip_pins").getString(0))
        assertFalse(sent.has("voice_print") || sent.has("voice_model"))
    }

    @Test fun `nothing changed, nothing is written, and the next start within the hours waits`() {
        val server = FakeServer("""{"clip_pins":["a"],"emoji_pins":[],"version":2}""")
        val s = sync(server, FakeLocal(listOf("a")))
        s.maybeSync()
        assertTrue(server.puts.isEmpty())
        now += 60_000
        s.maybeSync()
        assertEquals(1, server.gets.size)
        now += MirzaPinSync.EVERY_MS
        s.maybeSync()
        assertEquals(2, server.gets.size)
    }

    @Test fun `corrupt account data - nothing is sent and nothing here changes`() {
        val server = FakeServer("<html>proxy error</html>")
        val local = FakeLocal(listOf("a"), listOf("😀"))
        sync(server, local).maybeSync()
        assertTrue(server.puts.isEmpty())
        assertEquals(listOf("a"), local.clip)
        assertEquals(listOf("😀"), local.emoji)
    }

    @Test fun `offline - the change waits and is sent on a later try`() {
        val server = FakeServer().apply { getError = IOException("offline") }
        val local = FakeLocal(listOf("a"))
        val s = sync(server, local)
        s.changed()
        runScheduled() // the debounced write: offline
        assertTrue(server.puts.isEmpty())
        assertEquals("a retry is waiting", 1, scheduled.size)
        server.getError = null
        runScheduled()
        assertEquals(listOf("a"), JSONObject(server.puts.single()).getJSONArray("clip_pins").let { a -> List(a.length()) { a.getString(it) } })
        // And a waiting change survives a restart: a new sync object (same disk state) sends it at its first start.
        val again = FakeServer("""{"clip_pins":["a"],"emoji_pins":[],"version":1}""").apply { getError = IOException("offline") }
        local.clip = listOf("a", "b")
        sync(again, local).changed()
        runScheduled()
        again.getError = null
        sync(again, local).maybeSync()
        assertEquals(1, again.puts.size)
    }

    @Test fun `a write refused because the account moved on reads and merges once more`() {
        val server = FakeServer("""{"clip_pins":[],"emoji_pins":[],"version":1}""").apply { putErrors += ApiException(409, "moved") }
        sync(server, FakeLocal(listOf("a"))).syncNow()
        assertEquals(2, server.gets.size)
        assertEquals(2, server.puts.size)
    }

    @Test fun `with the clipboard history off the clipboard pins are left out`() {
        val server = FakeServer("""{"clip_pins":["kept there"],"emoji_pins":[],"version":3}""")
        sync(server, FakeLocal(clip = null, emoji = listOf("😀"))).syncNow()
        val sent = JSONObject(server.puts.single())
        assertFalse(sent.has("clip_pins"))
        assertTrue(sent.has("emoji_pins"))
    }

    // Review fixes, 16 Dec 2026

    @Test fun `clipboard and emoji pins are both synced by default`() {
        assertTrue(MirzaPinSync.isClipOn(context))
        assertTrue(MirzaPinSync.isEmojiOn(context))
    }

    @Test fun `the cap never unpins a pin here, and only what was sent counts as synced`() {
        val many = (1..40).map { "pin $it" }
        val server = FakeServer("""{"clip_pins":[],"emoji_pins":[],"version":0}""")
        val local = FakeLocal(many)
        sync(server, local).syncNow()
        assertEquals(many, local.clip)
        val sent = JSONObject(server.puts.single()).getJSONArray("clip_pins")
        assertEquals(MirzaPinMerge.MAX_CLIP, sent.length())
        // The account now holds the first 30: the next sync keeps all 40 here and has nothing new to send.
        server.answer = JSONObject().put("clip_pins", sent).put("emoji_pins", org.json.JSONArray()).put("version", 1).toString()
        sync(server, local).syncNow()
        assertEquals(many, local.clip)
        assertEquals(1, server.puts.size)
    }

    @Test fun `a wiped account copy (lower version) is filled again, not taken as deletions`() {
        val server = FakeServer("""{"clip_pins":["a"],"emoji_pins":["😀"],"version":5}""")
        val local = FakeLocal(listOf("a"), listOf("😀"))
        sync(server, local).syncNow()
        assertTrue(server.puts.isEmpty())
        server.answer = """{"clip_pins":[],"emoji_pins":[],"version":0}"""
        sync(server, local).syncNow()
        assertEquals(listOf("a"), local.clip)
        assertEquals(listOf("😀"), local.emoji)
        val sent = JSONObject(server.puts.single())
        assertEquals("a", sent.getJSONArray("clip_pins").getString(0))
        assertEquals("😀", sent.getJSONArray("emoji_pins").getString(0))
    }

    @Test fun `another account turns the clipboard switch off and forgets what was synced`() {
        val server = FakeServer("""{"clip_pins":["a"],"emoji_pins":[],"version":1}""")
        state.edit().putBoolean(MirzaPinSync.CLIP_ON, true).commit()
        sync(server, FakeLocal(listOf("a"))).syncNow()
        assertTrue("the first sign-in keeps the choice", MirzaPinSync.isClipOn(context))
        who = "user-2"
        // user-1's pin «a» is not on user-2's account: with the old base it would be taken as deleted there.
        server.answer = """{"clip_pins":[],"emoji_pins":[],"version":1}"""
        val local = FakeLocal(listOf("a"))
        sync(server, local).syncNow()
        assertFalse(MirzaPinSync.isClipOn(context))
        assertEquals(listOf("a"), local.clip)
    }

    @Test fun `no account id, nothing is read or sent`() {
        who = " "
        val server = FakeServer()
        sync(server, FakeLocal(listOf("a"))).syncNow()
        assertTrue(server.gets.isEmpty() && server.puts.isEmpty())
    }

    @Test fun `remove from account - deletes there, turns both switches off, then sends nothing`() {
        state.edit().putBoolean(MirzaPinSync.CLIP_ON, true).commit()
        val server = FakeServer()
        val s = sync(server, FakeLocal(listOf("a"), listOf("😀")))
        var result: Boolean? = null
        s.forgetAccount { result = it }
        assertEquals(true, result)
        assertEquals(1, server.deletes)
        assertFalse(MirzaPinSync.isClipOn(context))
        assertFalse(MirzaPinSync.isEmojiOn(context))
        s.syncNow()
        s.changed()
        runScheduled()
        assertTrue(server.gets.isEmpty() && server.puts.isEmpty())
    }

    @Test fun `an unreadable clipboard file forgets the synced clipboard pins`() {
        val dir = java.nio.file.Files.createTempDirectory("clipbad").toFile()
        val file = java.io.File(dir, "history.txt")
        var unreadable = 0
        fun open() = MirzaClipStore(file, { it.run() }, { it.run() }, onUnreadable = { unreadable++ })
        open().add("یک متن", System.currentTimeMillis(), false)
        open()
        assertEquals("a good file is not unreadable", 0, unreadable)
        file.appendText("\nbroken line")
        open()
        assertEquals(1, unreadable)
    }
}

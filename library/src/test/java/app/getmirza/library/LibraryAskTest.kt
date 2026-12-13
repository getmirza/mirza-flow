package app.getmirza.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * Asking a file or the library (owner, 2026-11-16: «چت با فایل و چت با کتابخانه را فعال کن»). What goes to the server,
 * how its answer is read, and that the conversation survives leaving the page.
 */
class LibraryAskTest {
    private val sentences = listOf(TextSegment(0, null, "سلام"), TextSegment(59_000, null, "تصمیم گرفتیم بیست درصد کم کنیم."))

    @Test fun aFileOnThePhoneSendsTheTextTheUserSees() {
        val body = AskJson.request(AskScope.OneFile("media:7", "جلسه", serverId = "s1", sentences = sentences), "چه تصمیمی شد؟", emptyList())
        assertEquals("جلسه", body.getString("title"))
        assertEquals(59_000L, body.getJSONArray("sentences").getJSONObject(1).getLong("start_ms"))
        assertFalse("the phone's text wins over the account copy", body.has("source_id"))
    }

    @Test fun aVeryLongUnbrokenTextGoesInPiecesTheAccountTakes() {
        val long = "کلمه ".repeat(5_000) // 25,000 characters, one segment (the account takes 8,000 per sentence)
        val body = AskJson.request(AskScope.OneFile("media:7", "جلسه", serverId = null, sentences = listOf(TextSegment(5_000, null, long))), "؟", emptyList())
        val arr = body.getJSONArray("sentences")
        assertTrue(arr.length() >= 5)
        for (i in 0 until arr.length()) assertTrue(arr.getJSONObject(i).getString("text").length <= 6_000)
        assertEquals(long, (0 until arr.length()).joinToString("") { arr.getJSONObject(it).getString("text") })
        assertEquals(5_000L, arr.getJSONObject(0).getLong("start_ms"))
        assertFalse(arr.getJSONObject(1).has("start_ms"))
    }

    @Test fun aFileOnlyInTheAccountSendsItsId() {
        val body = AskJson.request(AskScope.OneFile("remote:u1", "جلسه", serverId = "s1", sentences = null), "چه شد؟", emptyList())
        assertEquals("s1", body.getString("source_id"))
        assertFalse(body.has("sentences"))
    }

    @Test fun aFileWithNoTextCannotBeAsked() {
        assertFalse(AskScope.OneFile("media:7", "x", null, emptyList()).askable)
        assertTrue(AskScope.OneFile("media:7", "x", "s1", null).askable)
    }

    @Test fun theLibraryAndTheLastTurnsGoAlong() {
        val history = (1..10).flatMap { i -> listOf(AskMessage(true, "پرسش $i"), AskMessage(false, "پاسخ $i")) } +
            AskMessage(false, "اینترنت نبود", failed = true)
        val body = AskJson.request(AskScope.Library("lib1"), "و بعد؟", history)
        assertEquals("lib1", body.getString("library_id"))
        val turns = body.getJSONArray("history")
        assertEquals(AskJson.HISTORY_TURNS, turns.length())
        assertEquals("پاسخ 10", turns.getJSONObject(turns.length() - 1).getString("text"))
    }

    @Test fun theServersAnswerIsReadWithItsCitations() {
        val raw = """{"answer":"بیست درصد [1].","found":true,"files_used":1,"skipped_count":3,
            "skipped":[{"source_id":"x","title":"جلسهٔ نیمه‌کاره","reason":"pending"}],
            "citations":[{"n":1,"source_id":"s1","title":"جلسه","start_ms":59000,"quote":"تصمیم…"},
                         {"n":2,"source_id":null,"title":"سفر","start_ms":null,"quote":"هتل"}]}"""
        val m = AskJson.answer(raw)
        assertTrue(m.found)
        assertEquals(59_000L, m.citations[0].startMs)
        assertNull(m.citations[1].sourceId)
        assertNull(m.citations[1].startMs)
        assertEquals(3, m.skippedCount)
        assertEquals("pending", m.skipped[0].reason)
    }

    @Test fun theConversationIsKeptAndCanBeCleared() {
        val dir = Files.createTempDirectory("ask").toFile()
        val store = AskHistory(dir)
        val scope = AskScope.OneFile("media:1000000063", "جلسه", null, sentences)
        val talk = listOf(
            AskMessage(true, "چه تصمیمی شد؟"),
            AskMessage(false, "بیست درصد [1].", citations = listOf(AskCitation(1, null, "جلسه", 59_000, "تصمیم"))),
        )
        store.save(scope, talk)
        assertEquals(talk, AskHistory(dir).load(scope))
        assertEquals(emptyList<AskMessage>(), store.load(AskScope.Library()))
        store.clear(scope)
        assertEquals(emptyList<AskMessage>(), store.load(scope))
    }
}

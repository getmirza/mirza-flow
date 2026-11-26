package app.getmirza.qalam

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun tone(ms: Int, amp: Int = 8000): ByteArray = pcm(ms) { (amp * sin(2 * PI * 220 * it / 16000.0)).toInt() }
private fun silence(ms: Int): ByteArray = pcm(ms) { 0 }
private fun pcm(ms: Int, sample: (Int) -> Int): ByteArray {
    val n = 16 * ms
    val out = ByteArray(n * 2)
    for (i in 0 until n) {
        val v = sample(i)
        out[2 * i] = (v and 0xFF).toByte()
        out[2 * i + 1] = (v shr 8).toByte()
    }
    return out
}

class SegmentCutterTest {
    private fun feedAll(c: SegmentCutter, vararg chunks: ByteArray) = chunks.flatMap { c.feed(it, it.size) }

    @Test fun `silence alone produces nothing`() {
        val c = SegmentCutter()
        assertTrue(feedAll(c, silence(3000)).isEmpty())
        assertNull(c.flush())
    }

    @Test fun `a phrase ends after a pause and keeps only a short tail of it`() {
        val segments = feedAll(SegmentCutter(), silence(500), tone(1000), silence(1000))
        assertEquals(1, segments.size)
        val ms = segments[0].size / 16
        assertTrue("segment was $ms ms", ms in 1000..1500)
    }

    @Test fun `two phrases separated by a pause are two segments`() {
        assertEquals(2, feedAll(SegmentCutter(), tone(800), silence(900), tone(800), silence(900)).size)
    }

    @Test fun `a short gap inside a phrase does not split it`() {
        assertEquals(1, feedAll(SegmentCutter(), tone(800), silence(300), tone(800), silence(900)).size)
    }

    @Test fun `non-stop speech is cut at the maximum length`() {
        val segments = feedAll(SegmentCutter(), tone(40_000))
        assertTrue(segments.size >= 2)
        assertTrue(segments.all { it.size / 16 <= 15_100 })
    }

    @Test fun `flush returns speech still open when the user stops`() {
        val c = SegmentCutter()
        assertTrue(feedAll(c, tone(1200)).isEmpty())
        assertTrue(c.currentMs() > 1000)
        assertNotNull(c.flush())
        assertNull(c.flush())
    }

    @Test fun `a click is not speech`() {
        assertNull(SegmentCutter().also { feedAll(it, tone(40)) }.flush())
    }
}

class PersianItnTest {
    @Test fun `runs of number words become digits`() {
        assertEquals("۱۲۳", PersianItn.convert("صد و بیست و سه"))
        assertEquals("قیمت ۲۵۰۰ تومان", PersianItn.convert("قیمت دو هزار و پانصد تومان"))
        assertEquals("۳۰۰۰۰۰۰", PersianItn.convert("سه میلیون"))
        assertEquals("۱۰۰۰ تومان", PersianItn.convert("هزار تومان"))
        assertEquals("۲۰ نفر", PersianItn.convert("بیست نفر"))
    }

    @Test fun `a lone small number stays a word`() {
        assertEquals("من سه کتاب دارم", PersianItn.convert("من سه کتاب دارم"))
    }

    @Test fun `and between ordinary words is untouched`() {
        assertEquals("علی و رضا", PersianItn.convert("علی و رضا"))
        assertEquals("", PersianItn.convert(""))
    }
}

class EngineChoiceTest {
    @Test fun `offline when chosen and ready`() =
        assertEquals(Engine.OFFLINE, chooseEngine(preferOffline = true, modelReady = true, signedIn = true, online = true))

    @Test fun `online by default`() =
        assertEquals(Engine.ONLINE, chooseEngine(false, true, true, true))

    @Test fun `online preferred but no network falls back to the model`() =
        assertEquals(Engine.OFFLINE, chooseEngine(false, true, true, false))

    @Test fun `online preferred but signed out falls back to the model`() =
        assertEquals(Engine.OFFLINE, chooseEngine(false, true, false, true))

    @Test fun `offline chosen but no model uses online`() =
        assertEquals(Engine.ONLINE, chooseEngine(true, false, true, true))

    @Test fun `nothing available keeps the online error path`() =
        assertEquals(Engine.ONLINE, chooseEngine(true, false, false, false))
}

class OfflineSessionTest {
    private class Recorder : RealtimeListener {
        val messages = LinkedBlockingQueue<Any>()
        override fun onOpen() { messages.add("open") }
        override fun onMessage(message: ServerMessage) { messages.add(message) }
        override fun onFailure(error: Throwable) { messages.add(error) }
        fun next(): Any = messages.poll(5, TimeUnit.SECONDS) ?: error("no message in time")
    }

    private class FakeDecoder(var text: (Int) -> String = { "سلام" }, var failPrepare: Boolean = false) : OfflineDecoder {
        var decodes = 0
        override fun prepare() { if (failPrepare) throw IllegalStateException("no model") }
        override fun decode(samples: FloatArray): String { decodes++; return text(samples.size) }
    }

    @Test fun `opens once the model is ready, types each phrase, then finishes`() {
        val rec = Recorder()
        val session = OfflineSession(FakeDecoder(), rec)
        assertEquals("open", rec.next())
        val audio = tone(800) + silence(900)
        session.sendAudio(audio, audio.size)
        assertEquals(ServerMessage.Final("سلام "), rec.next())
        session.end()
        assertEquals(ServerMessage.Finished(null), rec.next())
    }

    @Test fun `audio sent before the model is ready is not lost`() {
        val rec = Recorder()
        val gate = java.util.concurrent.CountDownLatch(1)
        val decoder = object : OfflineDecoder {
            override fun prepare() { gate.await() }
            override fun decode(samples: FloatArray) = "پیش از آماده شدن"
        }
        val session = OfflineSession(decoder, rec)
        val audio = tone(800) + silence(900)
        session.sendAudio(audio, audio.size)
        gate.countDown()
        assertEquals("open", rec.next())
        assertEquals(ServerMessage.Final("پیش از آماده شدن "), rec.next())
        session.end()
    }

    /**
     * A controlled engine for the reload race (review 2 A4-3): like the real one it has a "current" model that
     * anything may switch at any time, and it answers each decode with the model that ran it.
     */
    private class ReloadingDecoder(vararg models: OfflineModelInfo) : OfflineDecoder {
        private val runs = models.toList()
        private var n = 0
        /** What the engine has loaded when nobody is decoding: the model the session started on. */
        @Volatile var current: OfflineModelInfo = runs.first()
        var afterDecode: () -> Unit = {}
        override fun prepare() {}
        override fun decode(samples: FloatArray) = decodeTagged(samples).text
        override fun decodeTagged(samples: FloatArray): Decoded {
            val ran = runs[minOf(n++, runs.lastIndex)]
            current = ran // reloaded for this decode
            return Decoded(if (ran.language == "en") "Ref AB١٢, علي?" else "سلام علي", ran).also { afterDecode() }
        }
    }

    private val fa = OfflineModelInfo("fa-small", "fa")
    private val en = OfflineModelInfo("en-small", "en")

    private fun phrase(session: OfflineSession) = (tone(800) + silence(900)).let { session.sendAudio(it, it.size) }

    @Test fun `review 2 A4-3 - a decode on a reloaded model is tagged with the model that ran it, not the one loaded before or after`() {
        // The session starts on the Persian model; its one decode runs on the English model; right after the decode
        // the Persian model is loaded again. The engine's state says "fa" before and after; the decode says "en".
        val rec = Recorder()
        val decoder = ReloadingDecoder(en)
        decoder.current = fa
        decoder.afterDecode = { decoder.current = fa }
        val session = OfflineSession(decoder, rec)
        assertEquals("open", rec.next())
        assertEquals(null, session.model)
        phrase(session)
        assertEquals(ServerMessage.Final("Ref AB١٢, علي? "), rec.next())
        assertEquals(fa, decoder.current)
        assertEquals(en, session.model)
        session.end()
    }

    @Test fun `review 2 A4-3 - decodes on two models leave the session with no model, for good`() {
        val rec = Recorder()
        val session = OfflineSession(ReloadingDecoder(fa, en, fa, fa), rec)
        assertEquals("open", rec.next())
        phrase(session)
        assertEquals(ServerMessage.Final("سلام علي "), rec.next())
        assertEquals(fa, session.model)
        phrase(session)
        assertEquals(ServerMessage.Final("Ref AB١٢, علي? "), rec.next())
        assertEquals(null, session.model)
        phrase(session)
        phrase(session)
        assertEquals(ServerMessage.Final("سلام علي "), rec.next())
        assertEquals(ServerMessage.Final("سلام علي "), rec.next())
        assertEquals(null, session.model)
        session.end()
    }

    @Test fun `a decoder that cannot name its model gives a session with no model`() {
        val rec = Recorder()
        val session = OfflineSession(FakeDecoder(), rec)
        assertEquals("open", rec.next())
        phrase(session)
        assertEquals(ServerMessage.Final("سلام "), rec.next())
        assertEquals(null, session.model)
        session.end()
    }

    @Test fun `numbers in the output become digits`() {
        val rec = Recorder()
        val session = OfflineSession(FakeDecoder(text = { "صد و بیست" }), rec)
        rec.next()
        val audio = tone(800) + silence(900)
        session.sendAudio(audio, audio.size)
        assertEquals(ServerMessage.Final("۱۲۰ "), rec.next())
        session.end()
    }

    @Test fun `the last phrase is decoded when the user stops mid-sentence`() {
        val rec = Recorder()
        val session = OfflineSession(FakeDecoder(text = { "آخر" }), rec)
        rec.next()
        val audio = tone(1200)
        session.sendAudio(audio, audio.size)
        session.end()
        val got = ArrayList<Any>()
        while (true) {
            val m = rec.next()
            got.add(m)
            if (m == ServerMessage.Finished(null)) break
        }
        assertTrue(got.contains(ServerMessage.Final("آخر ")))
        assertEquals(ServerMessage.Finished(null), got.last())
    }

    @Test fun `a model that cannot load reports failure instead of opening`() {
        val rec = Recorder()
        OfflineSession(FakeDecoder(failPrepare = true), rec)
        assertTrue(rec.next() is IllegalStateException)
    }

    @Test fun `a cancelled session stays silent`() {
        val rec = Recorder()
        val session = OfflineSession(FakeDecoder(), rec)
        rec.next()
        session.cancel()
        val audio = tone(800) + silence(900)
        session.sendAudio(audio, audio.size)
        session.end()
        assertNull(rec.messages.poll(300, TimeUnit.MILLISECONDS))
    }
}

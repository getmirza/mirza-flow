package app.getmirza.qalam

import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketLinkTest {
    /** The gateway: puts packets in order, says one word per packet, ends after the last. */
    private open class Gateway : PacketWire {
        val got = java.util.TreeMap<Int, ByteArray>()
        val said = mutableListOf<String>()
        var last = -1
        @Volatile var closes = 0
        var maxAtOnce = 0
        private var now = 0

        override fun send(seq: Int, body: ByteArray, end: Boolean, ack: Int): PacketAnswer {
            synchronized(this) { now++; maxAtOnce = maxOf(maxAtOnce, now) }
            Thread.sleep((seq * 7 % 5) * 10L) // out of order
            synchronized(this) {
                now--
                if (got.put(seq, body) == null && seq > 0) said += """{"type":"final","text":"${said.size} "}"""
                if (end) last = seq
                return answer(ack)
            }
        }
        override fun poll(ack: Int) = synchronized(this) { answer(ack) }
        override fun close() { closes++ }
        private fun answer(ack: Int): PacketAnswer {
            val whole = last >= 0 && got.size == last + 1
            if (whole && said.last() != FINISHED) said += FINISHED
            return PacketAnswer(ack, said.drop(ack), if (whole) 1000 else null)
        }
    }

    private class Heard : RealtimeListener {
        val text = StringBuffer()
        val errors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
        @Volatile var opens = 0
        @Volatile var finished = 0
        val over = CountDownLatch(1)
        override fun onOpen() { opens++ }
        override fun onMessage(message: ServerMessage) {
            if (message is ServerMessage.Final) text.append(message.text)
            if (message is ServerMessage.Finished) finished++
        }
        override fun onFailure(error: Throwable) { errors += error; over.countDown() }
        override fun onClosed() = over.countDown()
    }

    private val sound = ByteArray(500_000) { (it % 251).toByte() }

    @Test
    fun `all the sound arrives in small packets, a few at once, and every word is heard once in order`() {
        val gateway = Gateway(); val heard = Heard()
        val link = PacketLink(heard, { "{}" }, gateway).start()
        for (at in sound.indices step 3_200) sound.copyOfRange(at, minOf(at + 3_200, sound.size)).let { link.sendAudio(it, it.size) }
        link.end()
        assertTrue(heard.over.await(10, TimeUnit.SECONDS))
        assertEquals("{}", String(gateway.got.getValue(0)))
        assertArrayEquals(sound, gateway.got.tailMap(1).values.fold(ByteArray(0)) { a, b -> a + b })
        assertTrue(gateway.got.values.all { it.size <= PacketLink.PACKET_BYTES })
        assertTrue(gateway.maxAtOnce in 2..PacketLink.AT_ONCE)
        assertEquals((0 until gateway.last).joinToString("") { "$it " }, heard.text.toString())
        assertEquals(listOf(1, 1), listOf(heard.opens, heard.finished))
        assertEquals(emptyList<Throwable>(), heard.errors)
        assertEquals(0L, link.queuedBytes())
    }

    @Test
    fun `a lost packet goes again`() {
        val lost = Collections.synchronizedSet(mutableSetOf<Int>())
        val gateway = object : Gateway() {
            override fun send(seq: Int, body: ByteArray, end: Boolean, ack: Int): PacketAnswer {
                val answer = super.send(seq, body, end, ack)
                if (lost.add(seq)) throw IOException("the answer was lost") // it did arrive: sent twice
                return answer
            }
        }
        val heard = Heard()
        PacketLink(heard, { "{}" }, gateway, pauseMs = 5).start().apply { sendAudio(sound, sound.size); end() }
        assertTrue(heard.over.await(10, TimeUnit.SECONDS))
        assertEquals(emptyList<Throwable>(), heard.errors)
        assertArrayEquals(sound, gateway.got.tailMap(1).values.fold(ByteArray(0)) { a, b -> a + b })
        assertEquals((0 until gateway.last).joinToString("") { "$it " }, heard.text.toString())
    }

    @Test
    fun `a way that takes nothing is told once, and a link the app left is silent and freed`() {
        val dead = object : Gateway() {
            override fun send(seq: Int, body: ByteArray, end: Boolean, ack: Int): PacketAnswer = throw IOException("down")
        }
        val heard = Heard()
        PacketLink(heard, { "{}" }, dead, pauseMs = 5).start().sendAudio(sound, sound.size)
        assertTrue(heard.over.await(5, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertEquals(1, heard.errors.size)

        val gateway = Gateway(); val left = Heard()
        PacketLink(left, { "{}" }, gateway).start().apply { sendAudio(sound, sound.size); cancel(); end() }
        Thread.sleep(300)
        assertEquals(emptyList<Throwable>(), left.errors)
        assertEquals(0, left.finished)
        assertEquals(1, gateway.closes)
    }

    @Test
    fun `a refused sign-in is a sign-in failure`() {
        val refusing = object : Gateway() {
            override fun send(seq: Int, body: ByteArray, end: Boolean, ack: Int) = PacketAnswer(ack, emptyList(), 4401)
        }
        val heard = Heard()
        PacketLink(heard, { "{}" }, refusing).start()
        assertTrue(heard.over.await(5, TimeUnit.SECONDS))
        assertEquals(401, (heard.errors.single() as ApiException).code)
    }

    private companion object { const val FINISHED = """{"type":"finished"}""" }
}

package app.getmirza.qalam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OggOpusTest {
    private class Page(val flags: Int, val granule: Long, val seq: Int, val lacing: List<Int>, val body: ByteArray, val crcOk: Boolean)

    private fun head(preSkip: Int = 312) = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("OpusHead".toByteArray()); put(1); put(1); putShort(preSkip.toShort())
        putInt(16000); putShort(0); put(0)
    }.array()

    /** 20 ms CELT packet (config 31, one frame) of the given size. */
    private fun packet(size: Int, fill: Int = 1) = ByteArray(size) { fill.toByte() }.also { it[0] = 0xF8.toByte() }

    private fun parse(bytes: ByteArray): List<Page> {
        val pages = ArrayList<Page>()
        var pos = 0
        while (pos < bytes.size) {
            assertEquals("OggS", String(bytes, pos, 4))
            val b = ByteBuffer.wrap(bytes, pos, bytes.size - pos).order(ByteOrder.LITTLE_ENDIAN)
            val flags = bytes[pos + 5].toInt()
            val granule = b.getLong(pos + 6)
            val seq = b.getInt(pos + 18)
            val n = bytes[pos + 26].toInt() and 0xFF
            val lacing = (0 until n).map { bytes[pos + 27 + it].toInt() and 0xFF }
            val bodyStart = pos + 27 + n
            val end = bodyStart + lacing.sum()
            val copy = bytes.copyOfRange(pos, end)
            val stored = ByteBuffer.wrap(copy, 22, 4).order(ByteOrder.LITTLE_ENDIAN).int
            ByteBuffer.wrap(copy, 22, 4).putInt(0)
            pages.add(Page(flags, granule, seq, lacing, bytes.copyOfRange(bodyStart, end), OggOpusWriter.oggCrc(copy) == stored))
            pos = end
        }
        return pages
    }

    private fun write(count: Int, size: Int = 60): ByteArray {
        val out = ByteArrayOutputStream()
        val w = OggOpusWriter(out, serial = 7)
        w.writeHeaders(head())
        repeat(count) { w.addPacket(packet(size), 960) }
        w.finish()
        return out.toByteArray()
    }

    @Test fun headersComeFirstAndEveryCrcIsValid() {
        val pages = parse(write(60))
        assertEquals(0x02, pages[0].flags)
        assertEquals("OpusHead", String(pages[0].body, 0, 8))
        assertEquals("OpusTags", String(pages[1].body, 0, 8))
        assertTrue(pages.all { it.crcOk })
        assertEquals(pages.indices.toList(), pages.map { it.seq })
    }

    @Test fun granuleCountsSamplesIncludingPreSkip() {
        val pages = parse(write(60))
        assertEquals(312L + 60 * 960, pages.last().granule)
        // 60 packets at 25 per page: pages of 25, 25 and 10; the last one carries the end-of-stream flag.
        assertEquals(listOf(25, 25, 10), pages.drop(2).map { it.lacing.size })
        assertEquals(0x04, pages.last().flags)
    }

    @Test fun packetsSurviveALargerThan255Lacing() {
        val out = ByteArrayOutputStream()
        val w = OggOpusWriter(out, serial = 1)
        w.writeHeaders(head())
        val big = packet(600, 5)
        w.addPacket(big, 960)
        w.finish()
        val page = parse(out.toByteArray())[2]
        assertEquals(listOf(255, 255, 90), page.lacing)
        assertArrayEquals(big, page.body)
    }

    @Test fun aTruncatedFileKeepsEveryFinishedPage() {
        val bytes = write(60)
        val pages = parse(bytes)
        val cut = pages.take(3).sumOf { 27 + it.lacing.size + it.body.size }
        val kept = parse(bytes.copyOf(cut))
        assertEquals(3, kept.size)
        assertTrue(kept.all { it.crcOk })
    }

    @Test fun packetDurationFollowsTheTocByte() {
        assertEquals(960, opusPacketSamples(byteArrayOf(0xF8.toByte(), 1))) // CELT 20 ms, 1 frame
        assertEquals(1920, opusPacketSamples(byteArrayOf(0xF9.toByte(), 1))) // CELT 20 ms, 2 frames
        assertEquals(480, opusPacketSamples(byteArrayOf(0xF0.toByte(), 1))) // CELT 10 ms
        assertEquals(960, opusPacketSamples(byteArrayOf(0x08, 1))) // SILK 20 ms
        assertEquals(2880, opusPacketSamples(byteArrayOf(0x18, 1))) // SILK 60 ms
        assertEquals(0, opusPacketSamples(byteArrayOf()))
    }
}

class OpusSpliceTest {
    /** 20 ms packets whose second byte tells them apart. */
    private fun stream(vararg ids: Int): OpusStream {
        val head = java.nio.ByteBuffer.allocate(19).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray()); put(1); put(1); putShort(312); putInt(16000); putShort(0); put(0)
        }.array()
        return OpusStream(head, ids.map { byteArrayOf(0xF8.toByte(), it.toByte(), 9, 9) })
    }

    private fun ids(p: List<ByteArray>) = p.map { it[1].toInt() }

    @Test fun roundTripThroughTheFileFormat() {
        val s = stream(1, 2, 3, 4, 5, 6, 7)
        val back = OggOpusReader.parse(OggOpusReader.serialize(s))!!
        assertEquals(ids(s.packets), ids(back.packets))
        assertEquals(s.samples48k, back.samples48k)
    }

    @Test fun aCutOffFileIsReadUpToItsLastGoodPage() {
        val many = stream(*IntArray(80) { it + 1 })
        val bytes = OggOpusReader.serialize(many)
        val back = OggOpusReader.parse(bytes.copyOf(bytes.size - 30))!!
        assertTrue(back.packets.size in 50..79)
    }

    @Test fun insertKeepsEverythingAndAddsTheClipAtThePoint() {
        // 100 ms = 5 packets of 20 ms: the clip goes after packet 5.
        val out = OpusSplicer.splice(stream(1, 2, 3, 4, 5, 6, 7, 8), stream(90, 91), 100, overwrite = false)
        assertEquals(listOf(1, 2, 3, 4, 5, 90, 91, 6, 7, 8), ids(out))
    }

    @Test fun overwriteReplacesAsMuchAudioAsTheClipLasts() {
        val out = OpusSplicer.splice(stream(1, 2, 3, 4, 5, 6, 7, 8), stream(90, 91), 100, overwrite = true)
        assertEquals(listOf(1, 2, 3, 4, 5, 90, 91, 8), ids(out))
    }

    @Test fun overwritingPastTheEndExtendsTheRecording() {
        val out = OpusSplicer.splice(stream(1, 2, 3), stream(90, 91, 92, 93), 40, overwrite = true)
        assertEquals(listOf(1, 2, 90, 91, 92, 93), ids(out))
    }

    @Test fun aPointAtOrBeyondTheEndAppends() {
        assertEquals(listOf(1, 2, 90), ids(OpusSplicer.splice(stream(1, 2), stream(90), 10_000, overwrite = false)))
        assertEquals(listOf(90, 1, 2), ids(OpusSplicer.splice(stream(1, 2), stream(90), 0, overwrite = false)))
    }
}

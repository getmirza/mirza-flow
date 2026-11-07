package app.getmirza.qalam

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes an Ogg Opus stream (RFC 7845) page by page. Ogg is a streaming container: every finished
 * page is a valid file prefix, so a crash or a kill mid-recording leaves a playable file that loses
 * at most the packets of the page being built (see [PACKETS_PER_PAGE]). The final page is flagged
 * end-of-stream by [finish]; players cope with its absence.
 *
 * Pure Kotlin (no Android classes), so it is unit-tested on the JVM.
 */
class OggOpusWriter(
    private val out: OutputStream,
    private val serial: Int = java.util.Random().nextInt(),
    private val vendor: String = "Mirza Qalam",
) {
    private var sequence = 0
    private var granule = 0L
    private var preSkip = 0
    private val pending = ArrayList<ByteArray>()
    private var pendingSegments = 0
    private var pendingGranule = 0L

    /** [opusHead] is the 19-byte identification header; its pre-skip decides the first granule. */
    fun writeHeaders(opusHead: ByteArray) {
        require(isOpusHead(opusHead)) { "not an OpusHead header" }
        preSkip = ByteBuffer.wrap(opusHead, 10, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
        granule = preSkip.toLong()
        writePage(listOf(opusHead.copyOf(HEAD_SIZE)), 0L, BOS)
        val vendorBytes = vendor.toByteArray()
        val tags = ByteBuffer.allocate(8 + 4 + vendorBytes.size + 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusTags".toByteArray()); putInt(vendorBytes.size); put(vendorBytes); putInt(0)
        }.array()
        writePage(listOf(tags), 0L, 0)
        out.flush()
    }

    /** [samples48k] is the packet duration in 48 kHz samples ([opusPacketSamples]). */
    fun addPacket(packet: ByteArray, samples48k: Int) {
        if (packet.isEmpty()) return
        val segments = packet.size / 255 + 1
        if (pending.isNotEmpty() && pendingSegments + segments > MAX_SEGMENTS) flush(0)
        pending.add(packet)
        pendingSegments += segments
        granule += samples48k
        pendingGranule = granule
        if (pending.size >= PACKETS_PER_PAGE) flush(0)
    }

    /** Ends the stream; safe to call once. */
    fun finish() {
        // An empty EOS page is legal and keeps the end marker even when no packet is left over.
        flush(EOS)
        out.flush()
    }

    private fun flush(flags: Int) {
        if (pending.isEmpty() && flags == 0) return
        writePage(pending.toList(), if (pending.isEmpty()) granule else pendingGranule, flags)
        pending.clear()
        pendingSegments = 0
        out.flush()
    }

    private fun writePage(packets: List<ByteArray>, granulePos: Long, flags: Int) {
        val lacing = ArrayList<Int>()
        for (p in packets) {
            var left = p.size
            while (left >= 255) { lacing.add(255); left -= 255 }
            lacing.add(left)
        }
        val body = packets.sumOf { it.size }
        val page = ByteBuffer.allocate(27 + lacing.size + body).order(ByteOrder.LITTLE_ENDIAN)
        page.put("OggS".toByteArray()).put(0).put(flags.toByte())
        page.putLong(granulePos).putInt(serial).putInt(sequence++).putInt(0).put(lacing.size.toByte())
        lacing.forEach { page.put(it.toByte()) }
        packets.forEach { page.put(it) }
        val bytes = page.array()
        ByteBuffer.wrap(bytes, 22, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(oggCrc(bytes))
        out.write(bytes)
    }

    companion object {
        const val HEAD_SIZE = 19
        const val PACKETS_PER_PAGE = 25 // 0.5 s of 20 ms packets
        private const val MAX_SEGMENTS = 255
        private const val BOS = 0x02
        private const val EOS = 0x04

        fun isOpusHead(b: ByteArray) =
            b.size >= HEAD_SIZE && String(b, 0, 8, Charsets.ISO_8859_1) == "OpusHead"

        private val crcTable = IntArray(256) { n ->
            var c = n shl 24
            repeat(8) { c = if (c < 0) (c shl 1) xor 0x04C11DB7 else c shl 1 }
            c
        }

        /** Ogg CRC-32: polynomial 0x04C11DB7, no reflection, zero start and end values. */
        fun oggCrc(data: ByteArray): Int {
            var crc = 0
            for (b in data) crc = (crc shl 8) xor crcTable[((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF]
            return crc
        }
    }
}

/** Duration of one Opus packet in 48 kHz samples, from its TOC byte (RFC 6716 §3.1). */
fun opusPacketSamples(packet: ByteArray): Int {
    if (packet.isEmpty()) return 0
    val toc = packet[0].toInt() and 0xFF
    val config = toc shr 3
    // Frame length in units of 0.5 ms: SILK 10/20/40/60 ms, hybrid 10/20 ms, CELT 2.5/5/10/20 ms.
    val halfMs = when {
        config < 12 -> intArrayOf(20, 40, 80, 120)[config % 4]
        config < 16 -> intArrayOf(20, 40)[config % 2]
        else -> intArrayOf(5, 10, 20, 40)[config % 4]
    }
    val frames = when (toc and 3) {
        0 -> 1
        1, 2 -> 2
        else -> if (packet.size > 1) packet[1].toInt() and 0x3F else 1
    }
    return frames * halfMs * 24 // 0.5 ms = 24 samples at 48 kHz
}

/** A parsed Ogg Opus file: the 19-byte identification header and every audio packet in order. */
class OpusStream(val head: ByteArray, val packets: List<ByteArray>) {
    val samples48k: Long get() = packets.sumOf { opusPacketSamples(it).toLong() }
}

/**
 * Reads what [OggOpusWriter] (or any Ogg Opus muxer) wrote. A file cut off by a crash is read up to
 * its last intact page, so a partial recording still opens.
 */
object OggOpusReader {
    fun parse(bytes: ByteArray): OpusStream? {
        val packets = ArrayList<ByteArray>()
        var partial = java.io.ByteArrayOutputStream()
        var pos = 0
        while (pos + 27 <= bytes.size) {
            if (String(bytes, pos, 4, Charsets.ISO_8859_1) != "OggS") break
            val segments = bytes[pos + 26].toInt() and 0xFF
            if (pos + 27 + segments > bytes.size) break
            val bodyLen = (0 until segments).sumOf { bytes[pos + 27 + it].toInt() and 0xFF }
            val end = pos + 27 + segments + bodyLen
            if (end > bytes.size) break
            val page = bytes.copyOfRange(pos, end)
            val stored = ByteBuffer.wrap(page, 22, 4).order(ByteOrder.LITTLE_ENDIAN).int
            ByteBuffer.wrap(page, 22, 4).putInt(0)
            if (OggOpusWriter.oggCrc(page) != stored) break
            var at = 27 + segments
            for (i in 0 until segments) {
                val len = page[27 + i].toInt() and 0xFF
                partial.write(page, at, len)
                at += len
                if (len < 255) { packets.add(partial.toByteArray()); partial = java.io.ByteArrayOutputStream() }
            }
            pos = end
        }
        if (packets.size < 2 || !OggOpusWriter.isOpusHead(packets[0])) return null
        return OpusStream(packets[0].copyOf(OggOpusWriter.HEAD_SIZE), packets.drop(2))
    }

    fun serialize(stream: OpusStream, packets: List<ByteArray> = stream.packets): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val w = OggOpusWriter(out)
        w.writeHeaders(stream.head)
        packets.forEach { w.addPacket(it, opusPacketSamples(it)) }
        w.finish()
        return out.toByteArray()
    }
}

/**
 * Insert or overwrite at a point, on Opus packets: the rest of the recording is not decoded or
 * re-encoded, so it loses no quality however often it is edited. Cuts fall on 20 ms packet
 * boundaries; the decoder settles within a few milliseconds after the join.
 */
object OpusSplicer {
    fun splice(original: OpusStream, clip: OpusStream, atMs: Long, overwrite: Boolean): List<ByteArray> {
        val target = (atMs.coerceAtLeast(0) * 48).toLong()
        var cut = 0
        var elapsed = 0L
        while (cut < original.packets.size && elapsed + opusPacketSamples(original.packets[cut]) / 2 <= target) {
            elapsed += opusPacketSamples(original.packets[cut]); cut++
        }
        var resume = cut
        if (overwrite) {
            var covered = 0L
            val need = clip.samples48k
            while (resume < original.packets.size && covered < need) {
                covered += opusPacketSamples(original.packets[resume]); resume++
            }
        }
        return original.packets.subList(0, cut) + clip.packets + original.packets.subList(resume, original.packets.size)
    }
}

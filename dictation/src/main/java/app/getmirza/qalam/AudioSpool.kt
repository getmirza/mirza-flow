package app.getmirza.qalam

import java.io.File
import java.io.FileOutputStream

/** Local copy of recorded PCM; the source of truth when the socket is gone. */
interface AudioSpool {
    val size: Long
    fun append(bytes: ByteArray, len: Int)
    fun replay(sink: (ByteArray, Int) -> Unit)
    /** Flushes and closes; the recorded audio stays on disk. */
    fun close()
    fun clear()
}

/** Append-only file on disk, so a long meeting never has to fit in memory. */
class FileSpool(val file: File) : AudioSpool {
    private var out: FileOutputStream? = null

    override val size: Long get() = file.length()

    @Synchronized
    override fun append(bytes: ByteArray, len: Int) {
        val stream = out ?: FileOutputStream(file, true).also { out = it }
        stream.write(bytes, 0, len)
    }

    @Synchronized
    override fun replay(sink: (ByteArray, Int) -> Unit) {
        if (!file.exists()) return
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                sink(buf, n)
            }
        }
    }

    @Synchronized
    override fun close() {
        out?.run { flush(); fd.sync(); close() }
        out = null
    }

    @Synchronized
    override fun clear() {
        out?.close()
        out = null
        file.delete()
    }
}


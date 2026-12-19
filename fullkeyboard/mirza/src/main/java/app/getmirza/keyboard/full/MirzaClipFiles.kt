package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Copied pictures and files in the clipboard history (owner, 19 Dec 2026: a picture copied in Chrome, Telegram or the
 * gallery never reached the page; then: files too). Another app's copied picture or file can be read only while its
 * clip is the system clip, so its bytes are copied at once into the app's private folder: pictures under
 * files/clipimages (at most [MAX_IMAGE_BYTES] each), other files under files/clipfiles (at most [MAX_FILE_BYTES]). A
 * larger one, or one that cannot be read, is not kept. The history item's address is [IMAGE] or [FILE] and the copy's
 * name, which is a hash of its bytes: the same picture or file copied twice is one copy. No other app can read these
 * folders, nothing in them is sent anywhere, and [MirzaClipStore] deletes a copy when its item leaves the history.
 */
object MirzaClipFiles {
    const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
    const val MAX_FILE_BYTES = 25L * 1024 * 1024
    const val IMAGE = "mirza-clip-image:"
    const val FILE = "mirza-clip-file:"
    private val NAME = Regex("[0-9a-f]{32}")

    /** The two private folders. */
    class Dirs(val images: File, val files: File)

    fun dirs(context: Context) = Dirs(File(context.filesDir, "clipimages"), File(context.filesDir, "clipfiles"))

    /** [uri] is a copied picture's address. */
    fun isImage(uri: String?): Boolean = uri?.startsWith(IMAGE) == true

    /** [uri] is a copied picture's or file's address. */
    fun isOwn(uri: String?): Boolean = isImage(uri) || uri?.startsWith(FILE) == true

    /** The copy behind [uri]; null for any other address (a screenshot's), and for a name this code did not make. */
    fun fileOf(dirs: Dirs, uri: String?): File? {
        if (!isOwn(uri)) return null
        val image = isImage(uri)
        val name = uri!!.removePrefix(if (image) IMAGE else FILE)
        return if (NAME.matches(name)) File(if (image) dirs.images else dirs.files, name) else null
    }

    /**
     * Off the main thread: copies [input] into its folder and gives the copy's address, or null when it is empty, over
     * the cap, or ([image]) not a picture Android can decode. The same bytes again give the same address.
     */
    fun save(dirs: Dirs, input: InputStream, image: Boolean, maxBytes: Long = if (image) MAX_IMAGE_BYTES else MAX_FILE_BYTES): String? {
        val dir = (if (image) dirs.images else dirs.files).apply { mkdirs() }
        val tmp = File.createTempFile("copy", ".tmp", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            tmp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) return null
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
            if (total == 0L) return null
            if (image) {
                // Only the picture's size is read here; nothing is decoded into memory.
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(tmp.path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            }
            val name = digest.digest().joinToString("") { "%02x".format(it) }.take(32)
            val file = File(dir, name)
            if (!file.exists() && !tmp.renameTo(file)) return null
            return (if (image) IMAGE else FILE) + name
        } finally {
            tmp.delete()
        }
    }

    /** Deletes every copy that no address in [keep] names (also a half-written one left by a process that ended). */
    fun sweep(dirs: Dirs, keep: Collection<String?>) {
        val kept = keep.mapNotNull { fileOf(dirs, it) }.toSet()
        for (dir in listOf(dirs.images, dirs.files)) dir.listFiles()?.forEach { if (it !in kept) it.delete() }
    }

    /** A name another app gave, made safe as a file name of this app: no folders, no control characters, not too long. */
    fun safeName(name: String?): String {
        val clean = name.orEmpty().substringAfterLast('/').substringAfterLast('\\').filter { it >= ' ' && it != '\u007f' }.trim().trimStart('.')
        return clean.takeLast(MAX_NAME).ifEmpty { "file" }
    }

    private const val MAX_NAME = 120
}

/** The copied pictures as a [ShotSource], so the page's picture tile, the crop page and sending read them as they read a screenshot. */
class ClipImageSource(private val dirs: MirzaClipFiles.Dirs) : ShotSource {
    override fun newest(): Shot? = null
    override fun open(shot: Shot): InputStream? = MirzaClipFiles.fileOf(dirs, shot.uri)?.takeIf { it.isFile }?.inputStream()

    /** A small picture, turned as its EXIF orientation says (the crop box is drawn on what is seen). */
    override fun thumbnail(shot: Shot, px: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(shot)?.use { BitmapFactory.decodeStream(it, null, bounds) } // fills [bounds] only
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= px) sample *= 2
        val small = open(shot)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val degrees = open(shot)?.use { MirzaCrop.rotation(it) } ?: 0
        if (degrees == 0) return small
        return Bitmap.createBitmap(small, 0, 0, small.width, small.height, Matrix().apply { postRotate(degrees.toFloat()) }, true).also { if (it !== small) small.recycle() }
    }

    override fun watch(onChange: () -> Unit): () -> Unit = {}
}

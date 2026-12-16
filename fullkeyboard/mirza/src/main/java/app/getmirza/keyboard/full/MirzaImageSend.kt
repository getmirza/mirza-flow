package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import app.getmirza.qalam.tr

/**
 * Sending a picture (spec ک۶): straight into the field where the app says its field takes images (Android's image
 * commit, the field's content MIME types); otherwise, or when the app refuses it, Android's share sheet. What each
 * messenger declares: keyboard/IMAGE_SEND_MATRIX.md.
 */
object MirzaImageSend {
    enum class Result { COMMITTED, SHARED, FAILED }
    private const val TAG = "MirzaImageSend"

    /** The field takes [mime] by image commit. */
    fun accepts(info: EditorInfo?, mime: String = MirzaCrop.MIME): Boolean {
        if (info == null) return false
        return EditorInfoCompat.getContentMimeTypes(info).any { ClipDescription.compareMimeTypes(mime, it) }
    }

    /** Sends [uri]; [share] starts the share sheet (the keyboard's context starts it in a new task). */
    fun send(
        context: Context,
        info: EditorInfo?,
        ic: InputConnection?,
        uri: Uri,
        mime: String = MirzaCrop.MIME,
        label: String = tr("عکس صفحه", "Screenshot"),
        title: String = tr("فرستادن عکس صفحه", "Send screenshot"),
        share: (Intent) -> Boolean = { intent ->
            runCatching { context.startActivity(intent) }.onFailure { android.util.Log.w(TAG, "share sheet: ${it.javaClass.simpleName}") }.isSuccess
        },
    ): Result {
        if (info != null && ic != null && accepts(info, mime)) {
            val content = InputContentInfoCompat(uri, ClipDescription(label, arrayOf(mime)), null)
            // The read grant goes with the commit and ends with it (Android 7.1+; the keyboard needs 8): no lasting grant.
            val done = runCatching {
                InputConnectionCompat.commitContent(ic, info, content, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
            }.getOrDefault(false)
            if (done) return Result.COMMITTED
        }
        if (share(shareIntent(uri, mime, title))) return Result.SHARED
        android.util.Log.w(TAG, "share sheet did not open")
        return Result.FAILED
    }

    fun shareIntent(uri: Uri, mime: String = MirzaCrop.MIME, title: String = tr("فرستادن عکس صفحه", "Send screenshot")): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, title).apply {
            clipData = send.clipData
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

package app.getmirza.keyboard.full

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import app.getmirza.qalam.MicRecorder
import java.io.File

/**
 * Debug builds only (src/debugMic; the release APK is checked to lack it: checkReleaseNoDebugMic). The emulator has no
 * microphone (qalam-emu starts it with -no-audio), so a recorded file stands in for it: 16 kHz mono 16-bit PCM pushed
 * to [FILE] in the app's files folder (`adb push x.pcm /data/local/tmp/` then `adb shell run-as app.getmirza.keyboard
 * cp /data/local/tmp/x.pcm files/mic_test.pcm`). Without the file, the real microphone is used. A provider so it is
 * set when the process starts, before any dictation.
 */
class MirzaDebugMicInput : ContentProvider() {
    override fun onCreate(): Boolean {
        val context = context ?: return true
        MicRecorder.testInput = File(context.filesDir, FILE)
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val FILE = "mic_test.pcm"
    }
}

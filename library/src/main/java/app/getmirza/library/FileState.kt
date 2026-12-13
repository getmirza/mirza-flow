package app.getmirza.library

import app.getmirza.qalam.Tone
import app.getmirza.qalam.tr

/**
 * Where a file stands, in the one plain word the user reads next to it (library definition §2). Every app that shows
 * the library uses these words, so they never drift apart. An app maps its own bookkeeping to one of these.
 */
enum class FileState(private val fa: String, private val en: String, val tone: Tone) {
    /** Only on this phone, sync is off or not yet started. */
    ONLY_PHONE("فقط روی گوشی", "Only on phone", Tone.MUTED),
    /** Waiting for the connection or its turn to be sent. */
    WAITING("منتظر ارسال", "Waiting to send", Tone.MUTED),
    SENDING("در حال ارسال", "Sending", Tone.ACTIVE),
    EXTRACTING("در حال استخراج", "Extracting text", Tone.ACTIVE),
    READY("متن آماده", "Text ready", Tone.OK),
    /** In the account and on the phone, no text asked for yet. */
    SYNCED("همگام‌شده", "Synced", Tone.MUTED),
    FAILED("ناموفق", "Failed", Tone.ERROR),
    /** In the account only: not on this phone. */
    ONLY_SERVER("فقط روی سرور", "Only on server", Tone.MUTED),
    /** Was only in the account; its text and title were downloaded to this phone. */
    ON_PHONE("روی گوشی", "On phone", Tone.OK);

    /** The word in the app's language. */
    val word: String get() = tr(fa, en)
}

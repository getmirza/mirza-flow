package app.getmirza.keyboard.full

import androidx.core.content.FileProvider

/**
 * Shares the diagnostic log («فرستادن فایل گزارش») under "<app id>.logs". A FileProvider subclass of its own, so the
 * engine's media FileProvider can keep the app id as its authority (LocalProxy, image insert); one manifest entry
 * cannot hold both, because both would be named androidx.core.content.FileProvider and merge into one (F1).
 */
class MirzaLogsFileProvider : FileProvider()

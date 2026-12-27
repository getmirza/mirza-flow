package app.getmirza.qalam

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File

/**
 * The file as it was recorded, scanned or brought in, reachable from the top of its page in one tap (owner, 9 Azar
 * 1405: the raw file was there but hard to find). The row says what the file is and in which phone folder it lives,
 * so it can also be found from the phone's own file manager. Its sheet opens or shares the file.
 */
object OriginalFile {
    /** One line under the title: «فایل اصلی: …». Hidden until [bind] gives it something. */
    fun row(activity: Activity): TextView = TextView(activity).apply {
        with(UiStyle) { applyType(MirzaTokens.Type.caption) }
        setTextColor(MirzaTokens.Accent.primary)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        setPadding(0, activity.dp(2), 0, activity.dp(6))
        visibility = View.GONE
    }

    fun bind(row: TextView, label: String?, onClick: () -> Unit) {
        row.visibility = if (label == null) View.GONE else View.VISIBLE
        row.text = label?.let { tr("فایل اصلی: $it", "Original file: $it") }
        row.contentDescription = row.text
        row.setOnClickListener { onClick() }
    }

    // ---- A recording ----

    fun recordingLabel(item: LibraryItem) = tr("صدای ضبط‌شده · ${place(item.folder)}", "the recorded audio · ${place(item.folder)}")

    /**
     * «پوشهٔ «میرزا قلم» در Recordings» for `Recordings/میرزا قلم/`: a path with a slash reads backwards in a
     * right-to-left line, so the folder and its parent are named in words.
     */
    fun place(folder: String): String {
        val parts = folder.trim('/').split('/').filter { it.isNotBlank() }
        val name = parts.lastOrNull() ?: return ""
        val parent = parts.dropLast(1).joinToString("/")
        return if (parent.isEmpty()) tr("پوشه‌ی «$name»", "folder “$name”") else tr("پوشه‌ی «$name» در $parent", "folder “$name” in $parent")
    }

    fun recordingItems(activity: Activity, item: LibraryItem, share: () -> Unit) = listOf(
        SheetItem(Icon.AUDIO_FILE, tr("اشتراک فایل صوتی اصلی", "Share the original audio"), place(item.folder)) { event("audio", "share"); share() },
        SheetItem(Icon.PLAY, tr("باز کردن با برنامه‌ی دیگر", "Open in another app")) { event("audio", "open"); open(activity, item.uri, item.mime) },
    )

    // ---- A scan or a document the user brought in ----

    private val scanPlace get() = place("Documents/" + RecordingLibrary.APP_FOLDER)

    fun sourceLabel(item: SourceItem): String? = when {
        item.pdfUri != null -> tr("PDF و ${Dates.persianDigits(item.pageUris.size.toString())} عکس صفحه · $scanPlace", "PDF and ${item.pageUris.size} page photos · $scanPlace")
        item.file != null && File(item.file).exists() -> item.fileName ?: tr("سند", "document")
        else -> null
    }

    fun sourceItems(activity: Activity, item: SourceItem): List<SheetItem> {
        val items = ArrayList<SheetItem>()
        item.pdfUri?.let { pdf ->
            val uri = Uri.parse(pdf)
            items += SheetItem(Icon.TEXT, tr("باز کردن PDF اسکن", "Open the scan's PDF")) { event("scan_pdf", "open"); open(activity, uri, "application/pdf") }
            items += SheetItem(Icon.SHARE, tr("اشتراک PDF اسکن", "Share the scan's PDF")) { event("scan_pdf", "share"); share(activity, listOf(uri), "application/pdf", item.title) }
        }
        if (item.pageUris.isNotEmpty()) {
            val n = item.pageUris.size
            items += SheetItem(Icon.GALLERY, tr("اشتراک عکس صفحه‌ها", "Share the page photos"), tr("${Dates.persianDigits(n.toString())} عکس، رنگی و بدون فیلتر", "$n photos, in colour, unfiltered")) {
                event("scan_photos", "share"); share(activity, item.pageUris.map(Uri::parse), "image/jpeg", item.title)
            }
        }
        if (item.pdfUri == null) item.file?.let { File(it) }?.takeIf { it.exists() }?.let { f ->
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.recordings", f)
            val mime = item.mime ?: "application/octet-stream"
            items += SheetItem(Icon.TEXT, tr("باز کردن فایل اصلی", "Open the original file")) { event("document", "open"); open(activity, uri, mime) }
            items += SheetItem(Icon.SHARE, tr("اشتراک فایل اصلی", "Share the original file")) { event("document", "share"); share(activity, listOf(uri), mime, item.title) }
        }
        return items
    }

    // ---- Opening and sharing ----

    fun open(activity: Activity, uri: Uri, mime: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { Snack.show(activity, tr("برنامه‌ای برای باز کردن این فایل پیدا نشد", "No app found to open this file")) }
    }

    fun share(activity: Activity, uris: List<Uri>, mime: String, title: String) {
        if (uris.isEmpty()) return
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        send.type = mime
        send.putExtra(Intent.EXTRA_SUBJECT, title)
        // The receiving app shows this name instead of the file's number.
        send.putExtra(Intent.EXTRA_TITLE, title)
        send.clipData = ClipData(title, arrayOf(mime), ClipData.Item(uris[0])).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, tr("اشتراک", "Share")))
    }

    private fun event(kind: String, action: String) = Monitoring.event("original_file", mapOf("kind" to kind, "action" to action))
}

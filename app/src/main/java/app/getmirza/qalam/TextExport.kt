package app.getmirza.qalam

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.content.FileProvider
import io.noties.markwon.core.spans.HeadingSpan
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hands a text (a file's text, a summary, minutes…) out of the app in the form the user picks: plain text, a PDF, page
 * pictures, or an audio file of it read aloud. One sheet for every page that shows a text, so the choice looks the same
 * everywhere. [extra] rows (the original file, the scan's page photos) sit at the end of the same sheet.
 *
 * PDF and pictures are drawn on the phone (right to left, with the app's Persian font) and cost nothing. Reading aloud
 * uses Mirza's speech service and the user's credit, so it asks first.
 */
class TextExport(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())
    private val io get() = worker

    fun sheet(title: String, markdown: String, extra: List<SheetItem> = emptyList(), withAudio: Boolean = true) {
        // The raw file first: it is ready the moment it is recorded or scanned.
        val items = ArrayList<SheetItem>(extra)
        if (markdown.isNotBlank()) {
            items += SheetItem(Icon.TEXT, tr("متن", "Text")) { shareText(title, markdown) }
            items += SheetItem(Icon.DOWNLOAD, tr("فایل PDF", "PDF file")) { make("pdf", title, pdf(title, markdown)) }
            items += SheetItem(Icon.GALLERY, tr("عکس", "Picture"), tr("هر صفحه یک عکس", "One picture per page")) { make("image", title, images(title, markdown)) }
            if (withAudio) items += SheetItem(Icon.AUDIO_FILE, tr("فایل صوتی", "Audio file"), tr("متن خوانده می‌شود؛ از اعتبارتان کم می‌شود", "The text is read aloud; it uses your credit")) { askAudio(title, markdown) }
        }
        if (items.isEmpty()) return
        MirzaSheet.show(activity, tr("اشتراک", "Share"), items)
    }

    fun shareText(title: String, markdown: String) {
        Monitoring.event("export", mapOf("format" to "text", "ok" to true, "chars" to markdown.length))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, ReadableCopy.of(markdown))
            .putExtra(Intent.EXTRA_SUBJECT, title)
        activity.startActivity(Intent.createChooser(send, tr("اشتراک متن", "Share text")))
    }

    // ---- Making a file off the main thread, with a small waiting card -------------------------------------------

    private fun make(format: String, title: String, build: (AtomicBoolean, (String) -> Unit) -> List<File>) {
        val cancelled = AtomicBoolean(false)
        // Each export gets its own folder: a second export of the same title never rewrites a file another app may
        // still be reading.
        folder = File(dir(), System.currentTimeMillis().toString()).apply { mkdirs() }
        val wait = waitCard(cancelled)
        io.execute {
            val result = runCatching {
                cleanOld()
                build(cancelled) { step -> main.post { wait.second.text = step } }
            }
            main.post {
                runCatching { wait.first.dismiss() }
                if (activity.isDestroyed || cancelled.get()) return@post
                result.onSuccess { files ->
                    Monitoring.event("export", mapOf("format" to format, "ok" to true, "files" to files.size))
                    share(files, mimeOf(format), title)
                }.onFailure { e ->
                    val code = (e as? ApiException)?.code
                    Monitoring.event("export", mapOf("format" to format, "ok" to false, "error_code" to (code?.toString() ?: e::class.java.simpleName)))
                    if (code == null || code >= 500) Report.problem("export_failed", "$format: ${e.message}", e, mapOf("format" to format))
                    Snack.show(activity, failure(code), long = true)
                }
            }
        }
    }

    private fun waitCard(cancelled: AtomicBoolean): Pair<Dialog, android.widget.TextView> {
        val step = android.widget.TextView(activity).apply {
            text = tr("در حال ساخت…", "Making it…")
            with(UiStyle) { applyType(MirzaTokens.Type.body2) }
            setTextColor(MirzaTokens.textSecondary)
        }
        val dialog = MirzaDialog.show(activity, null, null, listOf(DialogButton(tr("لغو", "Cancel")) { cancelled.set(true) }), content = step, cancelable = false)
        return dialog to step
    }

    private fun failure(code: Int?): String = when (code) {
        401 -> tr("برای خواندن متن، اول وارد حساب شوید.", "Sign in first to have the text read aloud.")
        402 -> tr("اعتبارتان برای خواندن این متن کافی نیست.", "You don't have enough credit to have this text read.")
        null -> tr("ساخته نشد؛ دوباره امتحان کنید.", "Not made; try again.")
        else -> tr("سرویس گفتار جواب نداد؛ کمی بعد دوباره امتحان کنید.", "The speech service did not answer; try again a little later.")
    }

    private fun share(files: List<File>, mime: String, title: String) {
        val authority = "${activity.packageName}.recordings"
        OriginalFile.share(activity, files.map { FileProvider.getUriForFile(activity, authority, it) }, mime, title)
    }

    private fun dir() = File(activity.filesDir, "exports").apply { mkdirs() }

    /** Files made for sharing are kept a day (the receiving app may read them late), then removed. */
    private fun cleanOld() {
        val dayAgo = System.currentTimeMillis() - 24 * 3600_000L
        dir().listFiles()?.filter { it != folder && it.lastModified() < dayAgo }?.forEach { it.deleteRecursively() }
    }

    private var folder: File? = null

    private fun fileName(title: String, ext: String) = File(folder ?: dir(), "${baseName(title)}.$ext")

    /** The title as a file name: without a known extension it already has («qtest.txt» → «qtest»), and short. */
    private fun baseName(title: String): String {
        val safe = TranscriptDoc.safeName(title)
        val ext = safe.substringAfterLast('.', "").lowercase()
        val bare = if (ext in KNOWN_EXTENSIONS) safe.substringBeforeLast('.') else safe
        // A file name may be at most 255 bytes; a Persian letter takes two.
        return bare.take(MAX_NAME_CHARS).trim().ifBlank { "Mirza" }
    }

    // ---- PDF and pictures: the same right-to-left layout on pages ------------------------------------------------

    private fun pdf(title: String, markdown: String): (AtomicBoolean, (String) -> Unit) -> List<File> = { cancelled, _ ->
        val page = PageSpec(width = 595, height = 842, margin = 48, textPx = 11f, titlePx = 16f)
        val layout = layoutOf(activity, title, markdown, page)
        val breaks = slices(layout, page.height - 2 * page.margin)
        val doc = PdfDocument()
        try {
            breaks.forEachIndexed { i, range ->
                if (cancelled.get()) return@forEachIndexed
                val p = doc.startPage(PdfDocument.PageInfo.Builder(page.width, page.height, i + 1).create())
                draw(p.canvas, layout, range, page, i, breaks.size, ReadingMarkdown.isRtl(markdown))
                doc.finishPage(p)
            }
            val out = fileName(title, "pdf")
            out.outputStream().use { doc.writeTo(it) }
            listOf(out)
        } finally {
            doc.close()
        }
    }

    private fun images(title: String, markdown: String): (AtomicBoolean, (String) -> Unit) -> List<File> = { cancelled, step ->
        val page = PageSpec(width = 1080, height = 1528, margin = 80, textPx = 30f, titlePx = 44f)
        val layout = layoutOf(activity, title, markdown, page)
        val all = slices(layout, page.height - 2 * page.margin)
        if (all.size > MAX_PICTURES) main.post {
            Snack.show(activity, tr("فقط ${Dates.persianDigits(MAX_PICTURES.toString())} صفحه‌ی اول عکس شد؛ برای همه‌ی متن «فایل PDF» را بزنید.", "Only the first $MAX_PICTURES pages became pictures; use “PDF file” for the whole text."), long = true)
        }
        val breaks = all.take(MAX_PICTURES)
        val base = baseName(title)
        breaks.mapIndexedNotNull { i, range ->
            if (cancelled.get()) return@mapIndexedNotNull null
            if (breaks.size > 1) step(tr("صفحه‌ی ${i + 1} از ${breaks.size}", "Page ${i + 1} of ${breaks.size}"))
            val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
            try {
                draw(Canvas(bitmap), layout, range, page, i, breaks.size, ReadingMarkdown.isRtl(markdown))
                val name = if (breaks.size == 1) "$base.png" else "$base - ${i + 1}.png"
                File(folder ?: dir(), name).also { f -> f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            } finally {
                bitmap.recycle()
            }
        }
    }

    internal class PageSpec(val width: Int, val height: Int, val margin: Int, val textPx: Float, val titlePx: Float)

    // ---- Reading aloud ------------------------------------------------------------------------------------------

    private fun askAudio(title: String, markdown: String) {
        val spoken = ReadableCopy.of(markdown).trim()
        if (spoken.length > MAX_SPOKEN_CHARS) {
            Snack.show(activity, tr("این متن برای خواندن خیلی بلند است؛ یک خلاصه یا بخش کوتاه‌تر را بخوانید.", "This text is too long to read aloud; read a summary or a shorter part."), long = true)
            return
        }
        if (!MirzaApi(Prefs(activity)).auth.isSignedIn) {
            Snack.show(activity, failure(401), long = true)
            return
        }
        MirzaDialog.show(
            activity, tr("فایل صوتی بسازم؟", "Make an audio file?"),
            tr("متن با صدای میرزا خوانده می‌شود و هزینه‌اش از اعتبارتان کم می‌شود. هرچه متن بلندتر، هزینه بیشتر.", "Mirza reads the text aloud and the cost comes out of your credit. The longer the text, the more it costs."),
            listOf(
                DialogButton(tr("لغو", "Cancel")),
                DialogButton(tr("بساز", "Make it"), DialogButton.Style.PRIMARY) { make("audio", title) { c, s -> listOf(audio(title, spoken, c, s)) } },
            ),
        )
    }

    private fun audio(title: String, spoken: String, cancelled: AtomicBoolean, step: (String) -> Unit): File {
        val api = MirzaApi(Prefs(activity))
        val parts = SpeechParts.split(spoken, PART_CHARS)
        val out = fileName(title, "mp3")
        out.outputStream().use { file ->
            parts.forEachIndexed { i, part ->
                // Leaving the page stops the reading: no more parts are charged for.
                if (cancelled.get() || activity.isFinishing || activity.isDestroyed) { cancelled.set(true); return out }
                step(if (parts.size > 1) tr("در حال خواندن بخش ${i + 1} از ${parts.size}…", "Reading part ${i + 1} of ${parts.size}…") else tr("در حال خواندن متن…", "Reading the text…"))
                // MP3 is a run of frames: parts written one after another play as one file. Only the first keeps its
                // ID3 tag; a tag in the middle is noise some players stop at.
                val bytes = api.speech(part)
                file.write(if (i == 0) bytes else SpeechParts.withoutId3(bytes))
            }
        }
        return out
    }

    private fun mimeOf(format: String) = when (format) {
        "pdf" -> "application/pdf"
        "image" -> "image/png"
        "audio" -> "audio/mpeg"
        else -> "text/plain"
    }

    companion object {
        /** More pages than this go better as a PDF; the pictures stop here. */
        const val MAX_PICTURES = 20
        /** About a 30-minute listen; a whole long meeting's text is better summarised first. */
        const val MAX_SPOKEN_CHARS = 30_000
        const val PART_CHARS = 1_500
        const val MAX_NAME_CHARS = 60
        private val KNOWN_EXTENSIONS = setOf("txt", "md", "pdf", "png", "jpg", "jpeg", "mp3", "m4a", "ogg", "wav", "docx", "pptx")

        /** The title in bold, then the text with its headings, bold words and lists, laid out right to left. */
        internal fun layoutOf(context: Context, title: String, markdown: String, page: PageSpec): StaticLayout {
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0x1F, 0x1F, 0x1F)
                textSize = page.textPx
                typeface = UiStyle.typeface(400)
            }
            val body = ReadingMarkdown.create(context, page.textPx).toMarkdown(withoutTitle(title, markdown))
            val all = SpannableStringBuilder()
            all.append(title, android.text.style.AbsoluteSizeSpan(page.titlePx.toInt()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            all.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, all.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            all.append("\n\n").append(body)
            val width = page.width - 2 * page.margin
            ReadingTables.fit(all, width, (page.textPx * 0.45f).toInt())
            return StaticLayout.Builder.obtain(all, 0, all.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(if (ReadingMarkdown.isRtl(markdown)) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setLineSpacing(page.textPx * 0.45f, 1f)
                .setIncludePad(true)
                .build()
        }

        /** The text without a first heading that only says the title again («صورت جلسه» under «صورت‌جلسه»). */
        internal fun withoutTitle(title: String, markdown: String): String {
            fun plain(s: String) = s.filter { it.isLetterOrDigit() }
            val text = markdown.trimStart()
            val first = text.lineSequence().first()
            return if (first.startsWith("#") && plain(first) == plain(title)) text.removePrefix(first) else markdown
        }

        /** What goes on one page: the layout from [top] to [bottom], under a table's [header] when the page starts inside it. */
        internal class Slice(val top: Int, val bottom: Int, val header: ReadingTables.RowSpan?)

        /**
         * Cuts the layout into pages of [room]. A heading never ends a page, a table that goes on starts the new page
         * with its header, and a row taller than a page is cut between two lines of its text.
         */
        internal fun slices(layout: Layout, room: Int): List<Slice> {
            val text = layout.text as Spanned
            fun <T> at(line: Int, type: Class<T>) = text.getSpans(layout.getLineStart(line), layout.getLineStart(line) + 1, type).firstOrNull()
            fun row(line: Int) = at(line, ReadingTables.RowSpan::class.java)
            fun blank(line: Int) = row(line) == null && text.substring(layout.getLineStart(line), layout.getLineEnd(line)).isBlank()
            fun leads(line: Int) = blank(line) || row(line)?.isHeader == true || at(line, HeadingSpan::class.java) != null
            val pages = ArrayList<Slice>()
            var line = 0
            var from = 0 // how much of this line, a tall row, is already on the pages before
            while (line < layout.lineCount) {
                if (from == 0 && pages.isNotEmpty() && blank(line)) { line++; continue }
                // A header that would take the page from its own rows is said once.
                val header = row(line)?.header?.takeIf { it.heightAsHeader() <= room / 3 }
                val free = maxOf(1, room - (header?.heightAsHeader() ?: 0))
                val top = layout.getLineTop(line) + from
                var next = line
                while (next < layout.lineCount && layout.getLineBottom(next) - top <= free) next++
                if (next == layout.lineCount) { pages += Slice(top, layout.getLineBottom(next - 1), header); break }
                val start = if (next == line) from else 0
                val tall = row(next)?.takeIf { it.height() - start > room / 3 }
                val cut = tall?.cut(start, free - (layout.getLineTop(next) + start - top))
                if (cut != null) {
                    pages += Slice(top, minOf(top + free, layout.getLineTop(next) + cut), header)
                    val done = cut >= tall.height()
                    line = if (done) next + 1 else next
                    from = if (done) 0 else cut
                    continue
                }
                var last = maxOf(line, next - 1)
                while (last > line && leads(last)) last--
                if (leads(last)) last = maxOf(line, next - 1)
                pages += Slice(top, minOf(top + free, layout.getLineBottom(last)), header)
                line = last + 1
                from = 0
            }
            return pages.ifEmpty { listOf(Slice(0, layout.height, null)) }
        }

        internal fun draw(canvas: Canvas, layout: StaticLayout, part: Slice, page: PageSpec, index: Int, count: Int, rtl: Boolean) {
            canvas.drawColor(Color.WHITE)
            val headed = part.header?.heightAsHeader() ?: 0
            part.header?.drawAt(canvas, page.margin.toFloat(), page.margin.toFloat(), layout.paint.color)
            canvas.save()
            canvas.translate(page.margin.toFloat(), (page.margin + headed - part.top).toFloat())
            canvas.clipRect(0, part.top, layout.width, part.bottom)
            layout.draw(canvas)
            canvas.restore()
            if (count > 1) {
                val foot = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                    color = Color.GRAY; textSize = page.textPx * 0.8f; typeface = UiStyle.typeface(400); textAlign = android.graphics.Paint.Align.CENTER
                }
                val plain = "${index + 1} ${ReadingMarkdown.inTextLanguage(rtl, "از", "of")} $count"
                val number = if (rtl) "\u200F" + Dates.persianDigits(plain) else plain
                canvas.drawText(number, page.width / 2f, page.height - page.margin / 2f, foot)
            }
        }

        /** One worker for every export: exports are rare and run one at a time. */
        private val worker = Executors.newSingleThreadExecutor()
    }
}

/** Cuts a text into parts of at most [max] characters for reading aloud, at paragraph, then sentence, then word ends. */
object SpeechParts {
    /** [mp3] without its ID3v2 tag at the start (10-byte header, then a size in four 7-bit bytes), or as it is. */
    fun withoutId3(mp3: ByteArray): ByteArray {
        if (mp3.size < 10 || mp3[0] != 'I'.code.toByte() || mp3[1] != 'D'.code.toByte() || mp3[2] != '3'.code.toByte()) return mp3
        val size = (6..9).fold(0) { acc, i -> (acc shl 7) or (mp3[i].toInt() and 0x7F) }
        val footer = if (mp3[5].toInt() and 0x10 != 0) 10 else 0
        val end = 10 + size + footer
        return if (end in 10..mp3.size) mp3.copyOfRange(end, mp3.size) else mp3
    }

    fun split(text: String, max: Int): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        fun flush() { current.toString().trim().takeIf { it.isNotEmpty() }?.let { parts += it }; current.clear() }
        for (piece in pieces(text, max)) {
            if (current.isNotEmpty() && current.length + piece.length + 1 > max) flush()
            if (current.isNotEmpty()) current.append(' ')
            current.append(piece)
        }
        flush()
        return parts
    }

    /** Paragraphs and sentences no longer than [max]; a longer sentence is cut between words. */
    private fun pieces(text: String, max: Int): List<String> =
        text.split(Regex("\\n\\s*\\n|(?<=[.!?؟。])\\s+|\\n")).map { it.trim() }.filter { it.isNotEmpty() }.flatMap { s ->
            if (s.length <= max) listOf(s) else {
                val words = ArrayList<String>(); val b = StringBuilder()
                for (w in s.split(' ')) {
                    if (b.isNotEmpty() && b.length + w.length + 1 > max) { words += b.toString(); b.clear() }
                    if (b.isNotEmpty()) b.append(' ')
                    b.append(w.take(max))
                }
                if (b.isNotEmpty()) words += b.toString()
                words
            }
        }
}

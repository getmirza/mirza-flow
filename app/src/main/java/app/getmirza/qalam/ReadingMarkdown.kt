package app.getmirza.qalam

import android.content.Context
import android.widget.TextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tables.TableTheme

/** How a file's text is drawn wherever it is read: headings, lists and tables, right-to-left tables mirrored. */
object ReadingMarkdown {
    fun create(context: Context, table: TableTheme? = null): Markwon = Markwon.builder(context)
        .usePlugin(table?.let { TablePlugin.create(it) } ?: TablePlugin.create(context))
        .usePlugin(object : AbstractMarkwonPlugin() {
            override fun processMarkdown(markdown: String) = PersianNumbering.breakLines(markdown)
        })
        .usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureTheme(builder: MarkwonTheme.Builder) {
                builder.headingBreakHeight(0).headingTextSizeMultipliers(floatArrayOf(1.3f, 1.18f, 1.08f, 1f, 1f, 1f))
            }
        }).build()

    fun show(view: TextView, markdown: String) = create(view.context).setMarkdown(view, RtlTables.mirror(markdown))
}

/**
 * Markdown knows only Latin digits as list numbers, so lines starting «۱.», «۲.»… run together into one paragraph.
 * A hard line break before each keeps them on their own lines, with the Persian digits as written.
 */
object PersianNumbering {
    private val numbered = Regex("""\s*[\u06F0-\u06F9\u0660-\u0669]+[.)-]\s.*""")

    fun breakLines(markdown: String): String {
        val lines = markdown.lines()
        return lines.mapIndexed { i, line ->
            val next = lines.getOrNull(i + 1)
            if (line.isNotBlank() && next != null && numbered.matches(next)) line.trimEnd() + "  " else line
        }.joinToString("\n")
    }
}

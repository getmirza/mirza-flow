package app.getmirza.qalam

import android.content.Context
import android.text.style.RelativeSizeSpan
import android.widget.TextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonSpansFactory
import io.noties.markwon.MarkwonVisitor
import io.noties.markwon.SoftBreakAddsNewLinePlugin
import io.noties.markwon.core.CoreProps
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.core.spans.BulletListItemSpan
import io.noties.markwon.core.spans.OrderedListItemSpan
import org.commonmark.node.Heading
import org.commonmark.node.HtmlInline
import org.commonmark.node.ListItem
import org.commonmark.node.Node

/** How a text is drawn wherever it is read: on the pages of the app, in the PDF and in the pictures. */
object ReadingMarkdown {
    /** [textPx]: the text size on a PDF or picture page. Sizes then follow it, not the density of the phone's screen. */
    fun create(context: Context, textPx: Float? = null): Markwon {
        val page = PagePlugin(textPx)
        return Markwon.builder(context)
            .usePlugin(SoftBreakAddsNewLinePlugin.create())
            .usePlugin(page)
            .usePlugin(ReadingTables { page.rtl })
            .build()
    }

    fun show(view: TextView, markdown: String) = create(view.context).setMarkdown(view, markdown)

    /** Whether a text is mostly right-to-left. */
    fun isRtl(text: String): Boolean {
        val sample = text.take(3000)
        return sample.count { it in '\u0600'..'\u06FF' } > sample.count { it in 'a'..'z' || it in 'A'..'Z' }
    }

    /** A word the page itself adds follows the language of the text, not the language of the app. */
    fun inTextLanguage(rtl: Boolean, fa: String, en: String) = if (rtl) fa else en

    private class PagePlugin(private val textPx: Float?) : AbstractMarkwonPlugin() {
        var rtl = false
            private set

        override fun processMarkdown(markdown: String): String {
            rtl = isRtl(markdown)
            return NumberedLines.asLists(markdown)
        }

        override fun configureTheme(builder: MarkwonTheme.Builder) {
            builder.headingBreakHeight(0).headingTextSizeMultipliers(floatArrayOf(1.35f, 1.22f, 1.1f, 1f, 1f, 1f))
            if (textPx != null) {
                builder.blockMargin((textPx * 1.7f).toInt()).blockQuoteWidth((textPx * 0.25f).toInt())
                    .bulletWidth((textPx * 0.4f).toInt()).thematicBreakHeight(maxOf(1, (textPx / 12f).toInt()))
            }
        }

        override fun configureSpansFactory(builder: MarkwonSpansFactory.Builder) {
            builder.setFactory(ListItem::class.java) { configuration, props ->
                if (CoreProps.LIST_ITEM_TYPE.require(props) == CoreProps.ListItemType.BULLET) {
                    BulletListItemSpan(configuration.theme(), CoreProps.BULLET_LIST_ITEM_LEVEL.require(props))
                } else {
                    val number = CoreProps.ORDERED_LIST_ITEM_NUMBER.require(props).toString()
                    // The mark at the start puts the dot on the left of the number, as in the text around it.
                    OrderedListItemSpan(configuration.theme(), if (rtl) "\u200F${Dates.persianDigits(number)}.\u00A0" else "$number.\u00A0")
                }
            }
        }

        override fun configureVisitor(builder: MarkwonVisitor.Builder) {
            // A heading sits close to its own text; other blocks are half a line apart, and a new section a little more.
            builder.blockHandler(object : MarkwonVisitor.BlockHandler {
                override fun blockStart(visitor: MarkwonVisitor, node: Node) = visitor.ensureNewLine()

                override fun blockEnd(visitor: MarkwonVisitor, node: Node) {
                    if (!visitor.hasNext(node)) return
                    visitor.ensureNewLine()
                    if (node is Heading) return
                    val at = visitor.length()
                    visitor.forceNewLine()
                    visitor.setSpans(at, RelativeSizeSpan(if (node.next is Heading) 0.8f else 0.4f))
                }
            })
            // The only tag models write, mostly inside table cells. Other tags stay out of the text, as before.
            builder.on(HtmlInline::class.java) { visitor, tag ->
                if (BREAK.matches(tag.literal)) visitor.forceNewLine()
            }
        }
    }

    private val BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
}

/**
 * Markdown knows only «1.» and «1)» as list numbers. Lines that start with «۱.», «۲-»… become real list items, so each
 * has its own line and its second line starts under its text; the numbers are drawn in Persian again.
 */
object NumberedLines {
    private val item = Regex("""^(\s*)([0-9\u06F0-\u06F9\u0660-\u0669]{1,3})(?:[.)][ \t]+(?=\S)|-[ \t]+(?=[^\s0-9\u06F0-\u06F9\u0660-\u0669]))""")
    private val fence = Regex("""^\s*(```|~~~)""")

    fun asLists(markdown: String): String {
        val out = ArrayList<String>()
        var code = false
        var inList = false
        var mark = '.'
        val last = HashMap<Int, Int>() // by how far the item is indented
        val onlyOnes = HashSet<Int>()
        for (line in markdown.lines()) {
            if (fence.containsMatchIn(line)) code = !code
            val found = if (code) null else item.find(line)
            if (found == null) {
                // A list goes on over blank and indented lines, and over a line right under an item.
                if (line.isNotBlank() && !line[0].isWhitespace() && out.lastOrNull().isNullOrBlank() || line.startsWith("#")) inList = false
                out += line
                continue
            }
            val number = found.groupValues[2].map { it.digitToInt() }.joinToString("").toInt()
            val indent = found.groupValues[1].length
            if (!inList) last.clear() else last.keys.removeAll { it > indent }
            onlyOnes.retainAll(last.keys)
            // Markdown counts on from the first number of a list. A number out of turn starts a new list (another mark
            // does that), so it is drawn as written. «1. 1. 1.» is one list, as everywhere.
            val before = last[indent]
            val countsOn = number == 1 && indent in onlyOnes
            val jumps = before != null && !countsOn && number != before + 1
            if (number != 1) onlyOnes -= indent else onlyOnes += indent
            if (jumps) mark = if (mark == '.') ')' else '.'
            // Only «1.» may start a list right under a line of text.
            if ((before == null || jumps) && number != 1 && !out.lastOrNull().isNullOrBlank()) out += ""
            out += "${found.groupValues[1]}$number$mark ${line.substring(found.range.last + 1)}"
            last[indent] = if (countsOn && before != null) before + 1 else number
            inList = true
        }
        return out.joinToString("\n")
    }
}

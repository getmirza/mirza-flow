package app.getmirza.qalam

import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.widget.TextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.MarkwonVisitor
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.parser.Parser
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.ceil

/**
 * Tables for reading: a column is as wide as what is in it, a Persian table starts at the right, and a table with more
 * columns than the page can hold becomes one block per row («عنوان: مقدار» lines). Every row is one line of the text.
 */
class ReadingTables(private val rtl: () -> Boolean) : AbstractMarkwonPlugin() {
    override fun configureParser(builder: Parser.Builder) {
        builder.extensions(setOf(TablesExtension.create()))
    }

    override fun configureVisitor(builder: MarkwonVisitor.Builder) {
        builder.on(TableBlock::class.java) { visitor, block ->
            visitor.blockStart(block)
            val rows = rowsOf(block).map { row ->
                (row.parent is TableHead) to children(row).filterIsInstance<TableCell>().map { cell ->
                    val from = visitor.length()
                    visitor.visitChildren(cell)
                    Cell(visitor.builder().removeFromEnd(from), cell.alignment)
                }
            }
            val table = Table(rows.map { it.second }, rows.firstOrNull()?.first == true, rtl(), depth(block) * visitor.configuration().theme().blockMargin)
            table.lines.forEachIndexed { i, line ->
                if (i > 0) visitor.ensureNewLine()
                val at = visitor.length()
                visitor.builder().append('\u00A0')
                visitor.setSpans(at, line)
            }
            visitor.blockEnd(block)
        }
    }

    override fun beforeSetText(textView: TextView, markdown: Spanned) {
        val known = room(textView)
        fit(markdown, if (known > 0) known else textView.resources.displayMetrics.widthPixels * 9 / 10, textView.lineSpacingExtra.toInt())
    }

    override fun afterSetText(textView: TextView) {
        if (!watched.add(textView)) return
        textView.addOnLayoutChangeListener { v, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) v.post {
                val view = v as TextView
                val text = view.text
                if (text is Spanned && room(view) > 0 && fit(text, room(view), view.lineSpacingExtra.toInt())) view.text = text
            }
        }
    }

    class Cell(val text: CharSequence, val align: TableCell.Alignment?)

    /** One row, drawn over one character. */
    class RowSpan internal constructor(internal val table: Table, internal val index: Int) : ReplacementSpan() {
        val isHeader get() = table.hasHeader && index == 0
        /** The row to draw again on top of the next page. */
        val header get() = if (table.hasHeader && index > 0) table.lines[0] else null

        fun height(): Int = table.height(index)

        /** What this row takes when it is drawn again as the header of a page. */
        fun heightAsHeader(): Int = height().let { if (it == 0) 0 else it + table.gap }

        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            table.layOut(paint)
            fm?.apply { ascent = -height(); top = ascent; descent = 0; bottom = 0; leading = 0 }
            return table.room
        }

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            table.layOut(paint)
            drawAt(canvas, x, (y - height()).toFloat(), paint.color)
        }

        fun drawAt(canvas: Canvas, x: Float, top: Float, color: Int) = table.draw(index, canvas, x, top, color)

        /** Where to cut a row to fill [room]: under the last whole line of text that fits after [from]; null when none does. */
        fun cut(from: Int, room: Int): Int? = table.cut(index, from, room)
    }

    class Table internal constructor(private val rows: List<List<Cell>>, val hasHeader: Boolean, private val rtl: Boolean, private val indent: Int) {
        internal val lines = rows.indices.map { i ->
            RowSpan(this, i).also { if (Build.VERSION.SDK_INT >= 30) it.contentDescription = rows[i].joinToString(ReadingMarkdown.inTextLanguage(rtl, "، ", ", ")) { c -> c.text } }
        }
        private val columns = rows.maxOf { it.size }
        internal var width = 0
        /** The space the text around puts under every line, so also between two rows. */
        internal var gap = 0
        internal val room get() = maxOf(1, width - indent)

        private class Placed(val layout: StaticLayout, val x: Int, val y: Int)
        private var placed: List<List<Placed>> = emptyList()
        private var laidWidth = -1
        private var laidSize = 0f
        private var laidGap = 0
        private var padX = 0
        private var padTop = 0
        private var padBottom = 0

        internal fun layOut(from: Paint) {
            if (laidWidth == room && laidSize == from.textSize && laidGap == gap) return
            laidWidth = room
            laidSize = from.textSize
            laidGap = gap
            val size = from.textSize
            padX = (size * 0.5f).toInt(); padBottom = (size * 0.5f).toInt()
            // The gap above a row is part of its upper padding; nothing is above the header's fill.
            padTop = maxOf(0, padBottom - gap)
            val plain = TextPaint(from)
            val bold = TextPaint(from).apply { typeface = UiStyle.typeface(700) }
            fun paintOf(row: Int) = if (hasHeader && row == 0) bold else plain
            val natural = IntArray(columns); val least = IntArray(columns)
            rows.forEachIndexed { r, cells ->
                cells.forEachIndexed { c, cell ->
                    val full = ceil(Layout.getDesiredWidth(cell.text, paintOf(r))).toInt() + 2 * padX + 1
                    natural[c] = maxOf(natural[c], full)
                    val word = longestWord(cell.text, paintOf(r)).coerceIn(size * 4f, size * 10f)
                    least[c] = maxOf(least[c], minOf(full, ceil(word).toInt() + 2 * padX + 1))
                }
            }
            val widths = share(natural, room)
            placed = if (columns > 1 && rows.size > (if (hasHeader) 1 else 0) && widths.indices.any { widths[it] < least[it] }) stacked(plain) else {
                rows.mapIndexed { r, cells ->
                    var edge = if (rtl) room else 0
                    cells.mapIndexed { c, cell ->
                        if (rtl) edge -= widths[c]
                        val x = edge
                        if (!rtl) edge += widths[c]
                        Placed(layoutOf(cell.text, paintOf(r), widths[c] - 2 * padX, cell.align), x + padX, if (hasHeader && r == 0) padBottom else padTop)
                    }
                }
            }
        }

        /** Every row as lines of «header: value»; the header row itself is not drawn. */
        private fun stacked(paint: TextPaint): List<List<Placed>> = rows.mapIndexed { r, cells ->
            if (hasHeader && r == 0) return@mapIndexed emptyList()
            var y = padTop
            cells.mapIndexedNotNull { c, cell ->
                if (cell.text.isBlank()) return@mapIndexedNotNull null
                val line = SpannableStringBuilder()
                val label = if (hasHeader) rows[0].getOrNull(c)?.text else null
                if (!label.isNullOrBlank()) {
                    line.append(label).append(": ")
                    line.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val layout = layoutOf(line.append(cell.text), paint, room - 2 * padX, null)
                Placed(layout, padX, y).also { y += layout.height + padBottom / 3 }
            }
        }

        private fun layoutOf(text: CharSequence, paint: TextPaint, width: Int, align: TableCell.Alignment?): StaticLayout {
            fun build(a: Layout.Alignment) = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(1, width))
                .setAlignment(a).setIncludePad(false).setLineSpacing(paint.textSize * 0.15f, 1f)
                .setTextDirection(if (rtl) TextDirectionHeuristics.FIRSTSTRONG_RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR).build()
            if (align == TableCell.Alignment.CENTER) return build(Layout.Alignment.ALIGN_CENTER)
            // «Left», the usual mark, means the start of the table's own direction. An English cell of a Persian table
            // still starts at the right.
            val atStart = align != TableCell.Alignment.RIGHT || rtl
            val normal = build(Layout.Alignment.ALIGN_NORMAL)
            val sameWay = (normal.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT) == rtl
            return if (atStart == sameWay) normal else build(Layout.Alignment.ALIGN_OPPOSITE)
        }

        internal fun height(row: Int): Int = placed[row].maxOfOrNull { it.y + it.layout.height }?.let { it + padBottom } ?: 0

        internal fun draw(row: Int, canvas: Canvas, x: Float, top: Float, color: Int) {
            val height = height(row)
            if (height == 0) return
            val head = hasHeader && row == 0
            val fill = Paint()
            if (head) canvas.drawRect(x, top, x + room, top + height, fill.apply { this.color = MirzaTokens.alpha(color, 0.07f) })
            val line = maxOf(1f, laidSize / 16f)
            canvas.drawRect(x, top + height - line, x + room, top + height, fill.apply { this.color = MirzaTokens.alpha(color, if (head) 0.4f else 0.18f) })
            for (cell in placed[row]) {
                canvas.save()
                canvas.translate(x + cell.x, top + cell.y)
                cell.layout.paint.color = color
                cell.layout.draw(canvas)
                canvas.restore()
            }
        }

        internal fun cut(row: Int, from: Int, room: Int): Int? {
            val height = height(row)
            // The empty strip and the line under the last text do not go to a page of their own.
            if (height - padBottom - from <= room) return height
            val tallest = placed[row].flatMap { p -> (0 until p.layout.lineCount).map { p.y + p.layout.getLineBottom(it) } }
            return tallest.filter { it > from && it - from <= room }.maxOrNull()
        }

        private fun longestWord(text: CharSequence, paint: TextPaint): Float {
            var longest = 0f
            var from = 0
            for (i in 0..text.length) if (i == text.length || text[i].isWhitespace()) {
                if (i > from) longest = maxOf(longest, Layout.getDesiredWidth(text, from, i, paint))
                from = i + 1
            }
            return longest
        }
    }

    companion object {
        private val watched: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())

        private fun room(view: TextView) = view.width - view.totalPaddingLeft - view.totalPaddingRight

        /** Gives every table of [text] its width and the space between lines; true when one changed. */
        fun fit(text: Spanned, width: Int, gap: Int): Boolean {
            val tables = text.getSpans(0, text.length, RowSpan::class.java).map { it.table }.distinct().filter { it.width != width || it.gap != gap }
            tables.forEach { it.width = width; it.gap = gap }
            return tables.isNotEmpty()
        }

        /** Narrow columns keep the width they want; the wide ones share the rest. Room left over goes to all, in proportion. */
        internal fun share(natural: IntArray, room: Int): IntArray {
            val widths = IntArray(natural.size)
            var left = room
            natural.indices.sortedBy { natural[it] }.forEachIndexed { done, c ->
                widths[c] = minOf(natural[c], left / (natural.size - done))
                left -= widths[c]
            }
            val sum = widths.sum()
            if (left > 0 && sum > 0) widths.indices.forEach { widths[it] += (left.toLong() * widths[it] / sum).toInt() }
            return widths
        }

        private fun children(node: Node): List<Node> = generateSequence(node.firstChild) { it.next }.toList()

        private fun rowsOf(node: Node): List<Node> = children(node).flatMap { if (it is TableRow) listOf(it) else rowsOf(it) }

        private fun depth(node: Node): Int = generateSequence(node.parent) { it.parent }.count { it is ListItem || it is BlockQuote }
    }
}

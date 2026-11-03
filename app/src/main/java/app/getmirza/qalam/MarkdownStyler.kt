package app.getmirza.qalam

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Spannable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.widget.EditText

/**
 * Draws the editor's Markdown as it will read (plan §5.7): a heading big and bold, a list item with a dot, a
 * checklist item with a box (ticked ones struck through), bold words bold — and the `##`, `- `, `- [ ] `, `**` marks
 * themselves take no room on screen. The text in the field, and in the file, stays plain Markdown ([MarkdownEdit]).
 */
class MarkdownStyler(private val field: EditText) : TextWatcher {
    /** Every span this class sets, so a restyle removes only its own (not the cursor, not the selection). */
    private interface Ours

    private class Hidden : ReplacementSpan(), Ours {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?) = 0
        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
    }

    /** The mark of a list or checklist item, drawn as a dot or a box with a little room after it. */
    private class Mark(private val glyph: String, private val color: Int) : ReplacementSpan(), Ours {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            (paint.measureText(glyph) + paint.textSize * 0.5f).toInt()

        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            val old = paint.color
            paint.color = color
            canvas.drawText(glyph, x + paint.textSize * 0.25f, y.toFloat(), paint)
            paint.color = old
        }
    }

    private class Bold : StyleSpan(Typeface.BOLD), Ours
    private class Big : RelativeSizeSpan(1.3f), Ours
    private class Struck : StrikethroughSpan(), Ours
    private class Muted(color: Int) : ForegroundColorSpan(color), Ours

    init {
        field.addTextChangedListener(this)
        restyle(field.text)
    }

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
    override fun afterTextChanged(s: Editable) = restyle(s)

    private fun restyle(text: Editable) = style(text)

    companion object {
        /** Styles [text] as it reads; also used for the reading view of a file, which is not an editor. */
        fun style(text: Spannable) {
            text.getSpans(0, text.length, Ours::class.java).forEach { text.removeSpan(it) }
            val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            for (style in MarkdownEdit.styles(text.toString())) {
                when (style.kind) {
                    MarkdownEdit.Kind.HEADING -> {
                        text.setSpan(Hidden(), style.markStart, style.markEnd, flags)
                        if (style.end > style.markEnd) {
                            text.setSpan(Bold(), style.markEnd, style.end, flags)
                            text.setSpan(Big(), style.markEnd, style.end, flags)
                        }
                    }
                    MarkdownEdit.Kind.BULLET -> text.setSpan(Mark("•", MirzaTokens.textPrimary), style.markStart, style.markEnd, flags)
                    MarkdownEdit.Kind.CHECK -> text.setSpan(Mark("☐", MirzaTokens.Accent.primary), style.markStart, style.markEnd, flags)
                    MarkdownEdit.Kind.CHECKED -> {
                        text.setSpan(Mark("☑", MirzaTokens.Accent.primary), style.markStart, style.markEnd, flags)
                        if (style.end > style.markEnd) {
                            text.setSpan(Struck(), style.markEnd, style.end, flags)
                            text.setSpan(Muted(MirzaTokens.textSecondary), style.markEnd, style.end, flags)
                        }
                    }
                    MarkdownEdit.Kind.BOLD -> {
                        text.setSpan(Hidden(), style.start, style.start + 2, flags)
                        text.setSpan(Bold(), style.start + 2, style.end - 2, flags)
                        text.setSpan(Hidden(), style.end - 2, style.end, flags)
                    }
                }
            }
        }
    }
}

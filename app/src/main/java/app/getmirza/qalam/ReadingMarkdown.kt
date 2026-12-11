package app.getmirza.qalam

import android.content.Context
import android.widget.TextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.tables.TablePlugin

/** How a file's text is drawn wherever it is read: headings, lists and tables, right-to-left tables mirrored. */
object ReadingMarkdown {
    fun create(context: Context): Markwon = Markwon.builder(context)
        .usePlugin(TablePlugin.create(context))
        .usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureTheme(builder: MarkwonTheme.Builder) {
                builder.headingBreakHeight(0).headingTextSizeMultipliers(floatArrayOf(1.3f, 1.18f, 1.08f, 1f, 1f, 1f))
            }
        }).build()

    fun show(view: TextView, markdown: String) = create(view.context).setMarkdown(view, RtlTables.mirror(markdown))
}

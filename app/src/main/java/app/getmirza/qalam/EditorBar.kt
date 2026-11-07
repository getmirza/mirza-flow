package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * The bar above the keyboard while editing (plan §5.7): «تیتر»، «پررنگ»، «فهرست»، «چک‌لیست» and the microphone.
 * Each button marks or unmarks only the line or the words it is on ([MarkdownEdit]); the microphone writes at the
 * cursor ([FieldDictation], hold to talk). The page shows the bar while the editor is open.
 */
class EditorBar(
    private val activity: Activity,
    private val field: EditText,
    prefs: Prefs,
    api: MirzaApi,
    from: String,
    askMicrophone: () -> Unit,
) {
    private val mic = FrameLayout(activity)
    private val dictation = FieldDictation(activity, prefs, api, field, from, askMicrophone, onState = ::render)
    private val status = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { visibility = View.GONE }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(MirzaTokens.paper)
        addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(activity.dp(12), activity.dp(6), activity.dp(12), 0) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(6))
            addView(button(tr("تیتر", "Heading")) { line(MarkdownEdit.Line.HEADING) }, LinearLayout.LayoutParams(0, activity.dp(40), 1f))
            addView(button(tr("پررنگ", "Bold")) { bold() }, LinearLayout.LayoutParams(0, activity.dp(40), 1f))
            addView(button(tr("فهرست", "List")) { line(MarkdownEdit.Line.BULLET) }, LinearLayout.LayoutParams(0, activity.dp(40), 1f))
            addView(button(tr("چک‌لیست", "Checklist")) { line(MarkdownEdit.Line.CHECK) }, LinearLayout.LayoutParams(0, activity.dp(40), 1f))
            mic.apply {
                background = UiStyle.oval(MirzaTokens.record)
                contentDescription = tr("دیکته در جای مکان‌نما؛ نگه دارید و حرف بزنید", "Dictate at the cursor; hold and speak")
                isClickable = true
                addView(IconView(activity, Icon.MIC, MirzaTokens.white).apply { isClickable = false }, FrameLayout.LayoutParams(activity.dp(20), activity.dp(20), Gravity.CENTER))
                setOnTouchListener(dictation.holdToTalk())
            }
            addView(mic, LinearLayout.LayoutParams(activity.dp(40), activity.dp(40)).apply { marginStart = activity.dp(8) })
        })
    }

    fun cancel() = dictation.cancel()

    fun destroy() = dictation.destroy()

    private fun button(label: String, onClick: () -> Unit): TextView = TextView(activity).apply {
        text = label
        applyType(MirzaTokens.Type.button)
        setTextColor(MirzaTokens.textPrimary)
        gravity = Gravity.CENTER
        background = pressable(activity)
        isClickable = true
        setOnClickListener {
            onClick()
            Monitoring.event("editor_button", mapOf("button" to label))
        }
    }

    private fun line(kind: MarkdownEdit.Line) = apply(MarkdownEdit.toggleLine(current(), kind))

    private fun bold() = apply(MarkdownEdit.toggleBold(current()))

    private fun current() = MarkdownEdit.Edit(field.text.toString(), field.selectionStart.coerceAtLeast(0), field.selectionEnd.coerceAtLeast(0))

    private fun apply(edit: MarkdownEdit.Edit) {
        field.setText(edit.text)
        field.setSelection(edit.start.coerceIn(0, edit.text.length), edit.end.coerceIn(0, edit.text.length))
    }

    private fun render(state: DictationState) {
        val s = studioStatus(state)
        status.text = s.label
        status.visibility = if (state == DictationState.Idle) View.GONE else View.VISIBLE
        status.setTextColor(if (s.tone == Tone.ERROR) MirzaTokens.Accent.error else MirzaTokens.textSecondary)
        mic.background = UiStyle.oval(if (s.recording) MirzaTokens.error.dark else MirzaTokens.record)
    }
}

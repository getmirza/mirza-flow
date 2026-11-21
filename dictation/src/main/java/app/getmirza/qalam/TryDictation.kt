package app.getmirza.qalam

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.getmirza.qalam.UiStyle.styleOutlined

/**
 * A field with the red microphone: hold, speak, let go, and the text (cleaned, when cleanup is on) is written into
 * the field. The keyboard page uses it, and so does the first run (the «امتحان کنید» step), so a new user sees
 * dictation working before turning anything on. The dictation itself is [FieldDictation].
 *
 * [from] names the place in the events. [onCommitted] hears every text that was written in.
 */
class TryDictation(
    activity: Activity,
    prefs: Prefs,
    api: MirzaApi,
    from: String,
    askMicrophone: () -> Unit,
    private val hint: String = tr("میکروفون قرمز را نگه دارید و حرف بزنید…", "Hold the red microphone and speak…"),
    /** The first run: one big microphone under the field (the thing to press), instead of a small one inside it. */
    private val bigMic: Boolean = false,
    onCommitted: (String) -> Unit = {},
) {
    val field = EditText(activity)
    private val status = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val micButton = FrameLayout(activity)
    private val dictation = FieldDictation(activity, prefs, api, field, from, askMicrophone, onState = ::render, onCommitted = onCommitted)

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        field.apply {
            styleOutlined()
            this.hint = this@TryDictation.hint
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            // Room at the end of the field for the small microphone.
            if (!bigMic) setPaddingRelative(paddingStart, paddingTop, activity.dp(56), paddingBottom)
        }
        val iconDp = if (bigMic) 36 else 22
        micButton.apply {
            background = UiStyle.oval(MirzaTokens.record)
            contentDescription = tr("نگه دارید و حرف بزنید", "Hold and speak")
            isClickable = true
            addView(IconView(activity, Icon.MIC, MirzaTokens.white).apply { isClickable = false }, FrameLayout.LayoutParams(activity.dp(iconDp), activity.dp(iconDp), Gravity.CENTER))
            setOnTouchListener(dictation.holdToTalk())
        }
        if (bigMic) {
            addView(field, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(status.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
            addView(micButton, LinearLayout.LayoutParams(activity.dp(BIG_MIC_DP), activity.dp(BIG_MIC_DP)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = activity.dp(16) })
            addView(activity.text(tr("نگه دارید و حرف بزنید", "Hold and speak"), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        } else {
            addView(FrameLayout(activity).apply {
                addView(field, FrameLayout.LayoutParams(MATCH, WRAP))
                // Margin on the END side (owner, 21 Nov): a right/left margin put the gap on the wrong side in Persian, and the
                // microphone sat on the field's border.
                addView(micButton, FrameLayout.LayoutParams(activity.dp(40), activity.dp(40), Gravity.END or Gravity.BOTTOM).apply {
                    marginEnd = activity.dp(8)
                    bottomMargin = activity.dp(8)
                })
            })
            addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }
    }

    init {
        render(DictationState.Idle)
    }

    fun cancel() = dictation.cancel()

    fun destroy() = dictation.destroy()

    private fun render(state: DictationState) {
        val s = studioStatus(state)
        status.text = if (state == DictationState.Idle) "" else s.label
        status.setTextColor(if (s.tone == Tone.ERROR) MirzaTokens.Accent.error else MirzaTokens.textSecondary)
        micButton.background = UiStyle.oval(if (s.recording) MirzaTokens.error.dark else MirzaTokens.record)
    }

    companion object {
        private const val BIG_MIC_DP = 80
    }
}

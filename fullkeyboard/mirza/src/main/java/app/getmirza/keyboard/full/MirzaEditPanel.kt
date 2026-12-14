package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/** What a button of the edit page does (spec پ۱۵). */
enum class EditAction { SELECT_ALL, SELECT_WORD, COPY, CUT, PASTE, UNDO, REDO, LINE_START, LINE_END, LEFT, RIGHT, UP, DOWN }

/**
 * The edit page (spec پ۱۵, keyboard/CODE_AND_MATH.md): select, copy, cut, paste, undo, redo and the cursor keys, in
 * the keys' own frame below the top bar, so the keyboard keeps its height. Opened by «انتخاب» in «بیشتر». The service
 * does the work ([onAction]); this class is only the buttons, each with a name for the screen reader.
 */
class MirzaEditPanel(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onAction: (EditAction) -> Unit,
    private val onKeys: () -> Unit,
) {
    private val buttons = HashMap<EditAction, View>()

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        // Left to right, so the left arrow is on the left in every language.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(row(EditAction.SELECT_ALL, EditAction.SELECT_WORD, EditAction.COPY, EditAction.CUT, EditAction.PASTE), rowParams())
        addView(row(EditAction.UNDO, EditAction.REDO, EditAction.LINE_START, EditAction.UP, EditAction.LINE_END), rowParams())
        addView(row(null, null, EditAction.LEFT, EditAction.DOWN, EditAction.RIGHT), rowParams())
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    /** [sensitive]: a password or another sensitive field; copy and cut are not offered there, their places stay empty. */
    fun show(height: Int, bottomInset: Int, sensitive: Boolean) {
        for (action in SENSITIVE_HIDDEN) buttons[action]?.visibility = if (sensitive) View.INVISIBLE else View.VISIBLE
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(context.dp(4), context.dp(4), context.dp(4), bottomInset + context.dp(4))
        view.visibility = View.VISIBLE
    }

    fun hide() {
        view.visibility = View.GONE
    }

    private fun rowParams() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)

    /** Five places; the first of the last row is the keyboard icon (back to the keys, [MirzaKeysButton]), a null place stays empty. */
    private fun row(vararg actions: EditAction?) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        actions.forEachIndexed { i, action ->
            val button = when {
                action != null -> button(label(action), name(action)) { onAction(action) }.also { buttons[action] = it }
                i == 0 -> MirzaKeysButton.make(context, palette, KEYS) { onKeys() }.apply {
                    background = GradientDrawable().apply { cornerRadius = context.dp(8).toFloat(); setColor(palette.pill) }
                }
                else -> View(context)
            }
            addView(button, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(context.dp(3), context.dp(3), context.dp(3), context.dp(3)) })
        }
    }

    private fun button(label: String, name: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        contentDescription = name
        // An arrow is one sign: large and bold, so it reads at a glance.
        textSize = if (label.length == 1) 30f else 13f
        if (label.length == 1) setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 2
        gravity = Gravity.CENTER
        setTextColor(palette.icon)
        background = GradientDrawable().apply { cornerRadius = context.dp(8).toFloat(); setColor(palette.pill) }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
    }

    companion object {
        /** What could put a password on the clipboard. */
        val SENSITIVE_HIDDEN = setOf(EditAction.COPY, EditAction.CUT)

        val KEYS: String get() = MirzaKeysButton.NAME

        /** What the button shows: a word, or an arrow for the cursor keys. */
        fun label(action: EditAction): String = when (action) {
            EditAction.LEFT -> "←"
            EditAction.RIGHT -> "→"
            EditAction.UP -> "↑"
            EditAction.DOWN -> "↓"
            EditAction.LINE_START -> "⇤"
            EditAction.LINE_END -> "⇥"
            else -> name(action)
        }

        /** The button's name for the screen reader, in the app's language. */
        fun name(action: EditAction): String = when (action) {
            EditAction.SELECT_ALL -> tr("انتخاب همه", "Select all")
            EditAction.SELECT_WORD -> tr("انتخاب واژه", "Select word")
            EditAction.COPY -> tr("کپی", "Copy")
            EditAction.CUT -> tr("برش", "Cut")
            EditAction.PASTE -> tr("چسباندن", "Paste")
            EditAction.UNDO -> tr("برگرد", "Undo")
            EditAction.REDO -> tr("دوباره", "Redo")
            EditAction.LINE_START -> tr("اول خط", "Start of line")
            EditAction.LINE_END -> tr("آخر خط", "End of line")
            EditAction.LEFT -> tr("چپ", "Left")
            EditAction.RIGHT -> tr("راست", "Right")
            EditAction.UP -> tr("بالا", "Up")
            EditAction.DOWN -> tr("پایین", "Down")
        }
    }
}

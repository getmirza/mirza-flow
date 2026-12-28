package app.getmirza.qalam

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.UiStyle.styleOutlined

/*
 * The app's own menus, dialogs, messages and switches. Android's default ones (grey menus, square
 * dialogs, toasts, Material switches) do not match the design, so every screen uses these instead.
 * Colours, corners and type all come from MirzaTokens; icons come from the one Solar set (Icon).
 * dp(), MATCH and WRAP are the shared ones in Kit.kt.
 */

/** One line of a menu sheet. A [hint] makes it a two-line row; [danger] paints it red (delete). */
class SheetItem(
    val icon: Icon,
    val title: String,
    val hint: String? = null,
    val danger: Boolean = false,
    val action: () -> Unit,
)

/** The menu that slides up from the bottom: a handle, an optional title, then one row per item. */
object MirzaSheet {
    /** [prepare] runs on the window just before it shows (the keyboard ties it to its own window there). */
    fun show(context: Context, title: String?, items: List<SheetItem>, subtitle: String? = null, prepare: (Dialog) -> Unit = {}): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            background = GradientDrawable().apply {
                setColor(MirzaTokens.paper)
                val r = context.dp(MirzaTokens.Radius.CARD).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(16))
            addView(View(context).apply {
                background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.grey500, 0.48f), context.dp(2))
            }, LinearLayout.LayoutParams(context.dp(40), context.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = context.dp(8) })
            if (title != null) addView(TextView(context).apply {
                text = title
                applyType(MirzaTokens.Type.h6)
                setTextColor(MirzaTokens.textPrimary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(context.dp(4), context.dp(8), context.dp(4), if (subtitle == null) context.dp(8) else 0)
            })
            if (subtitle != null) addView(TextView(context).apply {
                text = subtitle
                applyType(MirzaTokens.Type.caption)
                setTextColor(MirzaTokens.textSecondary)
                setPadding(context.dp(4), 0, context.dp(4), context.dp(8))
            })
            items.forEach { item ->
                addView(row(context, item) { dialog.dismiss(); item.action() })
            }
        }
        // A long list (months, libraries) scrolls instead of running off the screen.
        dialog.setContentView(MaxHeightScroll(context, context.resources.displayMetrics.heightPixels * 85 / 100).apply { addView(sheet) })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(MATCH, WRAP)
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.5f)
        }
        prepare(dialog)
        dialog.show()
        return dialog
    }

    private fun row(context: Context, item: SheetItem, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(if (item.hint == null) 52 else 64)
        setPadding(context.dp(4), 0, context.dp(4), 0)
        background = pressable(context)
        isClickable = true
        contentDescription = item.title
        setOnClickListener { onClick() }
        val color = if (item.danger) MirzaTokens.Accent.error else MirzaTokens.textPrimary
        if (item.hint == null) {
            addView(IconView(context, item.icon, if (item.danger) color else MirzaTokens.textSecondary).apply { isClickable = false },
                LinearLayout.LayoutParams(context.dp(22), context.dp(22)).apply { marginEnd = context.dp(16) })
        } else {
            // Two-line rows carry their icon on a small tile, like the record-type sheet in the design.
            addView(FrameLayout(context).apply {
                background = UiStyle.rect(MirzaTokens.neutral, context.dp(MirzaTokens.Radius.SHAPE))
                addView(IconView(context, item.icon, if (item.danger) color else MirzaTokens.Accent.primary).apply { isClickable = false },
                    FrameLayout.LayoutParams(context.dp(22), context.dp(22), Gravity.CENTER))
            }, LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply { marginEnd = context.dp(16) })
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = item.title
                applyType(if (item.hint == null) MirzaTokens.Type.body1 else MirzaTokens.Type.subtitle2)
                setTextColor(color)
                // A Latin title («English») lines up with the others at the row's start, not at the far side (5 Dec).
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            })
            if (item.hint != null) addView(TextView(context).apply {
                text = item.hint
                applyType(MirzaTokens.Type.caption)
                setTextColor(MirzaTokens.textSecondary)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }
}

/** A button of [MirzaDialog]. PRIMARY is the main answer; DANGER is a main answer that destroys something. */
class DialogButton(val text: String, val style: Style = Style.PLAIN, val action: (() -> Unit)? = null) {
    enum class Style { PRIMARY, DANGER, PLAIN }
}

/** A centred card: title, message, optional content (a text field), and up to three buttons. */
object MirzaDialog {
    fun show(
        context: Context,
        title: String?,
        message: CharSequence?,
        buttons: List<DialogButton>,
        content: View? = null,
        cancelable: Boolean = true,
    ): Dialog {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(cancelable)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            background = UiStyle.rect(MirzaTokens.paper, context.dp(MirzaTokens.Radius.CARD))
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(16))
        }
        if (title != null) card.addView(TextView(context).apply {
            text = title
            applyType(MirzaTokens.Type.h6)
            setTextColor(MirzaTokens.textPrimary)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(8) })
        if (message != null) {
            val text = TextView(context).apply {
                // A web address in the message (an update's notes point to the blog post) opens when tapped.
                autoLinkMask = android.text.util.Linkify.WEB_URLS
                this.text = message
                applyType(MirzaTokens.Type.body2)
                setTextColor(MirzaTokens.textSecondary)
                textDirection = View.TEXT_DIRECTION_ANY_RTL
            }
            // A long message (an update's notes) scrolls inside the card instead of pushing the buttons away.
            card.addView(MaxHeightScroll(context, (context.resources.displayMetrics.heightPixels * 0.5f).toInt()).apply { addView(text) },
                LinearLayout.LayoutParams(MATCH, WRAP))
        }
        if (content != null) card.addView(content, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })

        // Two buttons sit side by side at the end; three are stacked full width so long labels never squeeze.
        val stacked = buttons.size > 2
        val bar = LinearLayout(context).apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (stacked) Gravity.CENTER else Gravity.END or Gravity.CENTER_VERTICAL
        }
        val ordered = if (stacked) buttons else buttons.sortedBy { if (it.style == DialogButton.Style.PLAIN) 1 else 0 }
        ordered.forEach { b ->
            val view = button(context, b) { dialog.dismiss(); b.action?.invoke() }
            bar.addView(view, if (stacked) LinearLayout.LayoutParams(MATCH, context.dp(44)).apply { topMargin = context.dp(8) }
            else LinearLayout.LayoutParams(WRAP, context.dp(40)).apply { marginEnd = context.dp(8) })
        }
        card.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(16) })

        dialog.setContentView(card)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val width = minOf(context.resources.displayMetrics.widthPixels - context.dp(48), context.dp(420))
            setLayout(width, WRAP)
            setDimAmount(0.5f)
        }
        dialog.show()
        return dialog
    }

    /** One text field and a confirm button; [onDone] gets the trimmed text. */
    fun askText(
        context: Context,
        title: String,
        initial: String,
        positive: String,
        message: String? = null,
        leftToRight: Boolean = false,
        onDone: (String) -> Unit,
    ): Dialog {
        val input = EditText(context).apply {
            styleOutlined()
            setText(initial)
            setSelection(text.length)
            if (leftToRight) layoutDirection = View.LAYOUT_DIRECTION_LTR else textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        val dialog = show(
            context, title, message,
            listOf(DialogButton(tr("لغو", "Cancel")), DialogButton(positive, DialogButton.Style.PRIMARY) { onDone(input.text.toString().trim()) }),
            content = input,
        )
        input.requestFocus()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        return dialog
    }

    private fun button(context: Context, b: DialogButton, onClick: () -> Unit) = TextView(context).apply {
        text = b.text
        applyType(MirzaTokens.Type.button)
        gravity = Gravity.CENTER
        setPadding(context.dp(16), 0, context.dp(16), 0)
        isClickable = true
        setOnClickListener { onClick() }
        when (b.style) {
            DialogButton.Style.PRIMARY -> { setTextColor(MirzaTokens.onInk); background = UiStyle.filledBg(context) }
            DialogButton.Style.DANGER -> { setTextColor(Color.WHITE); background = UiStyle.filledBg(context, MirzaTokens.error.main, MirzaTokens.error.dark) }
            DialogButton.Style.PLAIN -> { setTextColor(MirzaTokens.textPrimary); background = pressable(context) }
        }
    }
}

/** A short message near the bottom of the screen, in place of Android's toast. */
object Snack {
    private const val TAG = "mirza-snack"

    fun show(context: Context, message: String, long: Boolean = false) {
        val activity = context as? Activity
        val root = activity?.window?.decorView as? ViewGroup
        if (activity == null || root == null || activity.isFinishing) {
            Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            return
        }
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
        val view = TextView(context).apply {
            tag = TAG
            text = message
            applyType(MirzaTokens.Type.body2)
            setTextColor(Color.WHITE)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            gravity = Gravity.CENTER
            background = UiStyle.rect(if (MirzaTokens.dark) MirzaTokens.grey700 else MirzaTokens.grey800, context.dp(MirzaTokens.Radius.SHAPE))
            elevation = context.dp(6).toFloat()
            setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            alpha = 0f
            setOnClickListener { root.removeView(this) }
        }
        root.addView(view, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = context.dp(104)
            leftMargin = context.dp(16)
            rightMargin = context.dp(16)
        })
        view.animate().alpha(1f).setDuration(150).start()
        view.postDelayed({
            view.animate().alpha(0f).setDuration(200).withEndAction { root.removeView(view) }.start()
        }, if (long) 4000L else 2500L)
    }
}

/** The design's switch: a rounded track and a white knob; blue with the knob at the end when on. Mirrors itself in right-to-left. */
class MirzaToggle(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var position = 0f // 0 off … 1 on, animated
    var onChange: ((Boolean) -> Unit)? = null

    var isChecked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            position = if (value) 1f else 0f
            invalidate()
        }

    init {
        isClickable = true
        setOnClickListener { toggle() }
    }

    fun toggle() {
        val target = !isChecked
        isChecked = target
        ValueAnimator.ofFloat(if (target) 0f else 1f, if (target) 1f else 0f).apply {
            duration = 150
            addUpdateListener { position = it.animatedValue as Float; invalidate() }
        }.start()
        onChange?.invoke(target)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(context.dp(44), context.dp(28))

    override fun onDraw(c: Canvas) {
        val h = context.dp(22).toFloat()
        val w = context.dp(40).toFloat()
        val left = (width - w) / 2f
        val top = (height - h) / 2f
        rect.set(left, top, left + w, top + h)
        // On: the brand blue track in light and dark (owner, 26 Nov: the dark look's pale "on" track read as off).
        paint.color = if (isEnabled) blend(MirzaTokens.alpha(MirzaTokens.grey500, 0.48f), MirzaTokens.primary.main, position)
        else MirzaTokens.alpha(MirzaTokens.grey500, 0.24f)
        c.drawRoundRect(rect, h / 2, h / 2, paint)
        // The thumb sits at the end when on (the left in right-to-left) and is smaller when off, as in Material.
        val big = context.dp(16).toFloat()
        val inset = (h - big) / 2f
        val travel = w - big - inset * 2
        val knob = big * (0.75f + 0.25f * position)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val x = (if (rtl) rect.right - inset - big - travel * position else rect.left + inset + travel * position) + (big - knob) / 2f
        val y = top + inset + (big - knob) / 2f
        paint.color = Color.WHITE
        c.drawOval(x, y, x + knob, y + knob, paint)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt() shl shift
        return ch(24) or ch(16) or ch(8) or ch(0)
    }
}

/** A settings line with a switch at its end: title, an optional caption under it, tap anywhere to flip. */
class ToggleRow(context: Context, title: String, caption: String? = null) : LinearLayout(context) {
    private val toggle = MirzaToggle(context)
    var onChange: ((Boolean) -> Unit)?
        get() = toggle.onChange
        set(value) { toggle.onChange = value }
    var isChecked: Boolean
        get() = toggle.isChecked
        set(value) { toggle.isChecked = value }

    private val captionView = TextView(context).apply { applyType(MirzaTokens.Type.caption); setTextColor(MirzaTokens.textSecondary); visibility = GONE }

    /** The line under the title; null hides it. A tap on it runs [onTap] (when given) and does not flip the switch. */
    fun setCaption(text: String?, onTap: (() -> Unit)? = null) {
        captionView.text = text
        captionView.visibility = if (text == null) GONE else VISIBLE
        captionView.isClickable = onTap != null
        captionView.setOnClickListener(onTap?.let { tap -> View.OnClickListener { tap() } })
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(56)
        setPadding(0, context.dp(8), 0, context.dp(8))
        isClickable = true
        background = pressable(context)
        contentDescription = title
        setOnClickListener { toggle.toggle() }
        setCaption(caption)
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(TextView(context).apply { text = title; applyType(MirzaTokens.Type.body1); setTextColor(MirzaTokens.textPrimary) })
            addView(captionView)
        }, LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(12) })
        addView(toggle)
    }
}

/**
 * A line with a check box at its start, a title and a longer text under it: for a choice that needs its whole text
 * read first (the detailed keyboard trace). Default unchecked; tap anywhere to flip.
 */
class ConsentCheckRow(context: Context, title: String, body: String) : LinearLayout(context) {
    private val box = android.widget.CheckBox(context).apply {
        buttonTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.Accent.primary)
        isClickable = false
        isFocusable = false
    }
    var onChange: ((Boolean) -> Unit)? = null
    var isChecked: Boolean
        get() = box.isChecked
        set(value) { box.isChecked = value }

    init {
        orientation = VERTICAL
        setPadding(0, context.dp(8), 0, context.dp(8))
        addView(TextView(context).apply { text = body; applyType(MirzaTokens.Type.caption); setTextColor(MirzaTokens.textSecondary) })
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(56)
            isClickable = true
            background = pressable(context)
            contentDescription = title
            setOnClickListener { box.toggle(); onChange?.invoke(box.isChecked) }
            addView(box)
            addView(TextView(context).apply { text = title; applyType(MirzaTokens.Type.body1); setTextColor(MirzaTokens.textPrimary) },
                LayoutParams(0, WRAP, 1f).apply { marginStart = context.dp(8) })
        })
    }
}

/** A settings line that opens something: icon, title, optional value text, and a chevron pointing onward. */
fun navRow(context: Context, icon: Icon?, title: String, value: String? = null, onClick: () -> Unit) = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = context.dp(56)
    isClickable = true
    background = pressable(context)
    contentDescription = title
    setOnClickListener { onClick() }
    if (icon != null) addView(IconView(context, icon, MirzaTokens.textSecondary).apply { isClickable = false },
        LinearLayout.LayoutParams(context.dp(22), context.dp(22)).apply { marginEnd = context.dp(16) })
    addView(TextView(context).apply { text = title; applyType(MirzaTokens.Type.body1); setTextColor(MirzaTokens.textPrimary) },
        LinearLayout.LayoutParams(0, WRAP, 1f))
    if (value != null) addView(TextView(context).apply { text = value; applyType(MirzaTokens.Type.caption); setTextColor(MirzaTokens.textSecondary) },
        LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = context.dp(8) })
    addView(IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false },
        LinearLayout.LayoutParams(context.dp(20), context.dp(20)))
}

/** The design's segmented control: options side by side in one outlined box, the chosen one filled navy. */
fun segmented(context: Context, options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = UiStyle.rect(Color.TRANSPARENT, context.dp(MirzaTokens.Radius.SHAPE), MirzaTokens.divider, context.dp(1))
        val pad = context.dp(2)
        setPadding(pad, pad, pad, pad)
    }
    fun paint(index: Int) {
        for (i in 0 until row.childCount) {
            val tv = row.getChildAt(i) as TextView
            val on = i == index
            tv.setTextColor(if (on) MirzaTokens.onInk else MirzaTokens.textSecondary)
            tv.background = UiStyle.rect(if (on) MirzaTokens.ink else Color.TRANSPARENT, context.dp(6))
        }
    }
    options.forEachIndexed { i, name ->
        row.addView(TextView(context).apply {
            text = name
            applyType(MirzaTokens.Type.label)
            gravity = Gravity.CENTER
            setPadding(context.dp(12), 0, context.dp(12), 0)
            isClickable = true
            setOnClickListener { paint(i); onPick(i) }
        }, LinearLayout.LayoutParams(WRAP, context.dp(32)))
    }
    paint(selected)
    return row
}

/** A thin line between rows inside a card. */
fun rowDivider(context: Context) = View(context).apply {
    setBackgroundColor(MirzaTokens.divider)
    layoutParams = LinearLayout.LayoutParams(MATCH, context.dp(1))
}

/** The pressed wash every tappable row uses (8 % grey). */
fun pressable(context: Context) = android.graphics.drawable.StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_pressed), UiStyle.rect(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.ACTION_HOVER), context.dp(MirzaTokens.Radius.SHAPE)))
    addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
}

/** An icon from the set as a drawable, for the start of a button's text. */
fun iconDrawable(context: Context, icon: Icon, tint: Int, sizeDp: Int = 20) =
    context.getDrawable(icon.drawableRes)!!.mutate().apply {
        setTint(tint)
        setBounds(0, 0, context.dp(sizeDp), context.dp(sizeDp))
    }

/** Puts [icon] before the text of a button or label (on the right in a right-to-left screen). */
fun TextView.startIcon(icon: Icon, tint: Int = currentTextColor, sizeDp: Int = 20) {
    setCompoundDrawablesRelative(iconDrawable(context, icon, tint, sizeDp), null, null, null)
    compoundDrawablePadding = UiStyle.px(context, 8)
}

/** Slider in the design's colours: blue line and knob on a faint grey track. */
fun android.widget.SeekBar.styleMirza() {
    progressTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.Accent.primary)
    thumbTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.Accent.primary)
    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.alpha(MirzaTokens.grey500, 0.48f))
    splitTrack = false
}

/** Progress line in the design's colours. */
fun android.widget.ProgressBar.styleMirza() {
    progressTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.primary.main)
    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.alpha(MirzaTokens.grey500, 0.32f))
    indeterminateTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.primary.main)
}

/** A scroll box that grows with its content up to [maxHeightPx], or to what its parent has room for (the keyboard is up). */
private class MaxHeightScroll(context: Context, private val maxHeightPx: Int) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maxHeightPx else minOf(maxHeightPx, MeasureSpec.getSize(heightMeasureSpec))
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST))
    }
}

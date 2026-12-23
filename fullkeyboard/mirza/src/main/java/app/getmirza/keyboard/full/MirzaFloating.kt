package app.getmirza.keyboard.full

import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.tr
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/**
 * The floating keyboard sideways (owner, 22 Dec 2026): a narrow box that the person drags, so the app stays in sight.
 * Kept on this phone only: on or off, and the box's place.
 */
internal class MirzaFloatingStore(context: Context) {
    private val prefs = DirectBootAwareSharedPreferences.create(context)

    var on: Boolean
        get() = prefs.getBoolean(ON, false)
        set(value) = prefs.edit().putBoolean(ON, value).apply()

    /** The box's left edge as a share of the free width: 0 the left edge, 1 the right one. */
    var x: Float
        get() = prefs.getFloat(X, 1f)
        set(value) = prefs.edit().putFloat(X, value).apply()

    /** The room under the box, in pixels. */
    var lift: Int
        get() = prefs.getInt(LIFT, FIRST_LIFT)
        set(value) = prefs.edit().putInt(LIFT, value).apply()

    private companion object {
        const val ON = "mirza_floating"
        const val X = "mirza_floating_x"
        const val LIFT = "mirza_floating_lift"
        /** As it first floats, clearly off the bottom edge, in pixels. */
        const val FIRST_LIFT = 48
    }
}

internal object MirzaFloating {
    fun landscape(context: Context) = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** The box's width: a bit over half the screen, never under what the rows need. */
    fun width(context: Context): Int {
        val metrics = context.resources.displayMetrics
        val dp = metrics.density
        return (metrics.widthPixels * 0.55f).toInt().coerceIn((360 * dp).toInt(), (480 * dp).toInt())
            .coerceAtMost(metrics.widthPixels)
    }
}

/** [content] in a box of [boxWidth] with a handle over it (under it, the system's own bar and gestures took the drag on the owner's phone): drag it anywhere, or dock the keyboard again. */
internal class MirzaFloatFrame(
    context: Context,
    content: View,
    private val boxWidth: Int,
    private val store: MirzaFloatingStore,
    background: Int,
    textColor: Int,
    onDock: () -> Unit,
    private val onMoved: () -> Unit,
) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val place = LayoutParams(boxWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.LEFT)

    /** The system's bar at the bottom of the window: the box stays above it. */
    val systemBar: Int
        // Some phones (the owner's) report their keyboard bar only as a tappable or gesture area.
        get() = ViewCompat.getRootWindowInsets(this)?.getInsets(
            WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.tappableElement() or
                WindowInsetsCompat.Type.mandatorySystemGestures(),
        )?.bottom ?: 0

    init {
        val handle = FrameLayout(context).apply {
            setBackgroundColor(background)
            contentDescription = tr("جابه‌جایی کیبورد", "Move the keyboard")
        }
        handle.addView(
            View(context).apply { setBackgroundColor(textColor); alpha = 0.5f },
            LayoutParams((72 * dp).toInt(), (4 * dp).toInt(), Gravity.CENTER),
        )
        handle.addView(
            TextView(context).apply {
                text = tr("حالت عادی", "Dock")
                textSize = 13f
                setTextColor(textColor)
                gravity = Gravity.CENTER
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                setOnClickListener { onDock() }
            },
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT),
        )
        drag(handle)
        box.addView(handle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * dp).toInt()))
        box.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(box, place)
    }

    /** The box in window coordinates: the only place of the window that takes touches. */
    fun boxRect(out: Rect) {
        val at = IntArray(2)
        box.getLocationInWindow(at)
        out.set(at[0], at[1], at[0] + box.width, at[1] + box.height)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val free = (MeasureSpec.getSize(widthMeasureSpec) - boxWidth).coerceAtLeast(0)
        place.leftMargin = (store.x.coerceIn(0f, 1f) * free).toInt()
        place.bottomMargin = systemBar
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // A place saved on a bigger window (split screen, another display) never puts the box off this one.
        // The room is what the window may grow to: its own height only wraps the box, so it has none.
        val room = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(heightMeasureSpec)
        val lift = store.lift.coerceIn(0, (room - box.measuredHeight - systemBar).coerceAtLeast(0))
        if (lift > 0) {
            place.bottomMargin = systemBar + lift
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    @Suppress("ClickableViewAccessibility")
    private fun drag(handle: View) {
        var downX = 0f
        var downY = 0f
        var startLeft = 0
        var startLift = 0
        var lift = 0
        var moved = false
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startLeft = place.leftMargin
                    startLift = place.bottomMargin - systemBar // where the box is shown, not the saved place
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val free = (width - boxWidth).coerceAtLeast(0)
                    if (free > 0) store.x = (startLeft + event.rawX - downX).coerceIn(0f, free.toFloat()) / free
                    val room = (resources.displayMetrics.heightPixels - box.height - systemBar - (32 * dp).toInt()).coerceAtLeast(0) // the status bar stays clear
                    lift = (startLift - (event.rawY - downY).toInt()).coerceIn(0, room)
                    store.lift = lift
                    moved = true
                    requestLayout()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (moved) {
                    onMoved()
                }
            }
            true
        }
    }
}

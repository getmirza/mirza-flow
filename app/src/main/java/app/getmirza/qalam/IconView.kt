package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View

/**
 * Every icon in the app. All of them come from one set, the Tabler outline icons the design uses
 * (files `res/drawable/ti_*.xml`), except the four player icons, which are drawn here.
 */
enum class Icon(val res: Int = 0) {
    // Drawn in [IconView.onDraw].
    PLAY, PAUSE, BACK15, FORWARD15,

    // From the Tabler set.
    FLAG(R.drawable.ti_flag), MIC(R.drawable.ti_microphone), SHARE(R.drawable.ti_share), MORE(R.drawable.ti_dots_vertical),
    ARROW_START(R.drawable.ti_arrow_right), PLUS(R.drawable.ti_plus), MINUS(R.drawable.ti_minus), CHECK(R.drawable.ti_check),
    CLOSE(R.drawable.ti_x), CHEVRON_DOWN(R.drawable.ti_chevron_down), CHEVRON_START(R.drawable.ti_chevron_left),
    HOME(R.drawable.ti_home), FOLDER(R.drawable.ti_folder), SETTINGS(R.drawable.ti_settings), USERS(R.drawable.ti_users),
    LAPTOP(R.drawable.ti_device_laptop), PHONE(R.drawable.ti_phone), PENCIL(R.drawable.ti_pencil), TRASH(R.drawable.ti_trash),
    MOVE(R.drawable.ti_folder_symlink), RENAME(R.drawable.ti_cursor_text), SECTION(R.drawable.ti_bookmark),
    TEXT(R.drawable.ti_file_text), RECORD(R.drawable.ti_player_record), PLAY_LINE(R.drawable.ti_player_play),
    SEARCH(R.drawable.ti_search), KEYBOARD(R.drawable.ti_keyboard), NOTE(R.drawable.ti_message), COPY(R.drawable.ti_copy),
    DOWNLOAD(R.drawable.ti_download), LOGOUT(R.drawable.ti_logout), COIN(R.drawable.ti_coin), INFO(R.drawable.ti_info_circle),
    MAIL(R.drawable.ti_mail), CHAT(R.drawable.ti_message_circle), SPARKLES(R.drawable.ti_sparkles), AUDIO_FILE(R.drawable.ti_file_music),
    WARNING(R.drawable.ti_alert_triangle), REFRESH(R.drawable.ti_refresh), SUN(R.drawable.ti_sun), MOON(R.drawable.ti_moon),
    DEVICE(R.drawable.ti_device_mobile), DONE(R.drawable.ti_circle_check), CLOUD_DOWNLOAD(R.drawable.ti_cloud_download),
    BUG(R.drawable.ti_bug), UNDO(R.drawable.ti_arrow_back_up), LOCK(R.drawable.ti_lock), USER(R.drawable.ti_user),
    PHONE_CALL(R.drawable.ti_phone_call), TELEGRAM(R.drawable.ti_brand_telegram), LINK_OUT(R.drawable.ti_external_link),
    WAVE(R.drawable.ti_wave_sine),
}

/** A small icon, tinted with [tint] and centred in its view (padding shrinks it). */
class IconView(context: Context, var icon: Icon, var tint: Int = MirzaTokens.textPrimary) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()
    private var drawable: Drawable? = null
    private var drawableFor: Icon? = null

    init {
        isClickable = true
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    fun set(icon: Icon, tint: Int = this.tint) { this.icon = icon; this.tint = tint; invalidate() }

    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); alpha = if (enabled) 1f else 0.4f }

    override fun onDraw(c: Canvas) {
        if (icon.res != 0) { drawResource(c); return }
        val inner = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).coerceAtLeast(1)
        val s = inner.toFloat()
        val cx = paddingLeft + (width - paddingLeft - paddingRight) / 2f
        val cy = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val u = s / 24f // the icons are drawn on a 24-unit grid
        paint.color = tint
        paint.strokeWidth = 1.75f * u
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        fun px(x: Float) = cx + (x - 12f) * u
        fun py(y: Float) = cy + (y - 12f) * u
        when (icon) {
            Icon.PLAY -> {
                paint.style = Paint.Style.FILL
                path.reset(); path.moveTo(px(8f), py(5f)); path.lineTo(px(19f), py(12f)); path.lineTo(px(8f), py(19f)); path.close()
                c.drawPath(path, paint)
            }
            Icon.PAUSE -> {
                paint.style = Paint.Style.FILL
                c.drawRoundRect(px(6.5f), py(5f), px(10.5f), py(19f), u, u, paint)
                c.drawRoundRect(px(13.5f), py(5f), px(17.5f), py(19f), u, u, paint)
            }
            Icon.BACK15, Icon.FORWARD15 -> {
                val back = icon == Icon.BACK15
                paint.style = Paint.Style.STROKE
                oval.set(px(4f), py(4.5f), px(20f), py(20.5f))
                // an open ring with its gap at the top, and an arrow head at the end of the gap
                c.drawArc(oval, if (back) -60f else -120f, if (back) -300f else 300f, false, paint)
                val tipX = if (back) 12f - 0.5f else 12f + 0.5f
                path.reset()
                if (back) { path.moveTo(px(tipX + 3.5f), py(1.8f)); path.lineTo(px(tipX), py(4.5f)); path.lineTo(px(tipX + 3.5f), py(7.2f)) }
                else { path.moveTo(px(tipX - 3.5f), py(1.8f)); path.lineTo(px(tipX), py(4.5f)); path.lineTo(px(tipX - 3.5f), py(7.2f)) }
                c.drawPath(path, paint)
                paint.style = Paint.Style.FILL
                paint.textSize = 8f * u
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = UiStyle.typeface(700)
                c.drawText("15", cx, py(15.4f), paint)
            }
            else -> Unit
        }
    }

    private fun drawResource(c: Canvas) {
        if (drawableFor != icon) {
            drawable = context.getDrawable(icon.res)?.mutate()
            drawableFor = icon
        }
        val d = drawable ?: return
        val w = width - paddingLeft - paddingRight
        val h = height - paddingTop - paddingBottom
        val side = minOf(w, h)
        val left = paddingLeft + (w - side) / 2
        val top = paddingTop + (h - side) / 2
        d.setBounds(left, top, left + side, top + side)
        d.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
        d.draw(c)
    }
}

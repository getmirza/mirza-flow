package app.getmirza.qalam

import app.getmirza.dictation.R
import android.content.Context
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import android.view.View

/**
 * Every icon in the app, all from one set: Solar, the set the Mirza panel uses (files `res/drawable/sol_*.xml`,
 * made from the Solar SVGs; CC BY 4.0, 480 Design). Menu icons and file tiles use the two-tone "bold duotone"
 * style, action icons the solid "bold" style. Brand marks (app icon, Google, Telegram) are separate files.
 */
enum class Icon(val res: Int) {
    // Menu and tiles (two-tone).
    HOME(R.drawable.sol_home), FILES(R.drawable.sol_files), KEYBOARD(R.drawable.sol_keyboard), ACCOUNT(R.drawable.sol_account),
    USERS(R.drawable.sol_users), LAPTOP(R.drawable.sol_laptop), PHONE(R.drawable.sol_phone), TEXT(R.drawable.sol_text),
    AUDIO_FILE(R.drawable.sol_audio_file), SEARCH(R.drawable.sol_search), CREDIT(R.drawable.sol_credit), SHIELD(R.drawable.sol_shield),
    BUBBLE(R.drawable.sol_bubble),

    // Actions (solid).
    MIC(R.drawable.sol_mic), MARK(R.drawable.sol_mark), SHARE(R.drawable.sol_share), MORE(R.drawable.sol_more),
    ARROW_START(R.drawable.sol_arrow_start), PLUS(R.drawable.sol_plus), MINUS(R.drawable.sol_minus), CHECK(R.drawable.sol_check),
    CLOSE(R.drawable.sol_close), CHEVRON_DOWN(R.drawable.sol_chevron_down), CHEVRON_UP(R.drawable.sol_chevron_up),
    CHEVRON_START(R.drawable.sol_chevron_start), SETTINGS(R.drawable.sol_settings), PENCIL(R.drawable.sol_pencil),
    TRASH(R.drawable.sol_trash), MOVE(R.drawable.sol_move), RENAME(R.drawable.sol_rename), SECTION(R.drawable.sol_section),
    RECORD(R.drawable.sol_record), PLAY(R.drawable.sol_play), PAUSE(R.drawable.sol_pause), STOP(R.drawable.sol_stop),
    BACK15(R.drawable.sol_back15), FORWARD15(R.drawable.sol_forward15), NOTE(R.drawable.sol_note), COPY(R.drawable.sol_copy),
    DOWNLOAD(R.drawable.sol_download), LOGOUT(R.drawable.sol_logout), INFO(R.drawable.sol_info), MAIL(R.drawable.sol_mail),
    CHAT(R.drawable.sol_chat), SPARKLES(R.drawable.sol_sparkles), WARNING(R.drawable.sol_warning), REFRESH(R.drawable.sol_refresh),
    SUN(R.drawable.sol_sun), MOON(R.drawable.sol_moon), DEVICE(R.drawable.sol_device), CLOUD_DOWNLOAD(R.drawable.sol_cloud_download),
    STAR(R.drawable.sol_star), BUG(R.drawable.sol_bug), UNDO(R.drawable.sol_undo), LOCK(R.drawable.sol_lock), USER(R.drawable.sol_user),
    LINK_OUT(R.drawable.sol_link_out), WAVE(R.drawable.sol_wave), BELL(R.drawable.sol_bell), CALENDAR(R.drawable.sol_calendar),
    GLOBE(R.drawable.sol_globe), TRANSLATE(R.drawable.sol_translate), BACKSPACE(R.drawable.sol_backspace), ENTER(R.drawable.sol_enter),
    // Document scanner.
    SCAN(R.drawable.sol_scan), GALLERY(R.drawable.sol_gallery), FLASH(R.drawable.sol_flash), FLASH_ON(R.drawable.sol_flash_on),
    CROP(R.drawable.sol_crop), ROTATE(R.drawable.sol_rotate), RETAKE(R.drawable.sol_retake), HISTORY(R.drawable.sol_history);

    /**
     * The drawing for the app's language. The two arrows were drawn for right-to-left screens (ARROW_START, back,
     * points right; CHEVRON_START, onward, points left); English screens are left to right and use mirrored copies.
     */
    val drawableRes: Int get() = if (AppLanguage.isFa) res else when (this) {
        CHEVRON_START -> R.drawable.sol_chevron_end
        ARROW_START -> R.drawable.sol_arrow_end
        else -> res
    }
}

/** One icon, tinted with [tint] and centred in its view (padding shrinks it). */
class IconView(context: Context, var icon: Icon, var tint: Int = MirzaTokens.textPrimary) : View(context) {
    private var drawable: Drawable? = null
    private var drawableFor: Icon? = null

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun set(icon: Icon, tint: Int = this.tint) { this.icon = icon; this.tint = tint; invalidate() }

    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); alpha = if (enabled) 1f else 0.4f }

    override fun onDraw(c: Canvas) {
        if (drawableFor != icon) {
            drawable = context.getDrawable(icon.drawableRes)?.mutate()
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

package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.Executors

/**
 * The keyboard page (fourth in the menu): everything about dictation in other apps.
 * - a field to try dictation right here (hold the red microphone and speak);
 * - the bubble and the Mirza keyboard, each with what is still missing to turn it on;
 * - the cleanup mode;
 * - below them, whatever the app adds ([below]): the full app puts the last dictations there.
 *
 * Shared by the full app and the keyboard app (docs/APP_SPLIT_PLAN_2026-11.md).
 */
class KeyboardScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val actions: Actions,
    /** A card the app adds right after «امتحان کنید» (recent writing), or null. */
    private val below: View? = null,
    /** A row the app adds at the end of the settings card (the keyboard app's processing mode), or null. */
    private val moreSettings: View? = null,
    /** The last thing on the page (the keyboard app's version and update check), or null. */
    private val footer: View? = null,
    /** Builds a view for the end of the header (the keyboard app's account icon); drawn again on [refresh]. */
    private val headerEnd: (() -> View)? = null,
    /** A card right under the header (the keyboard app's update card), or null. */
    private val topCard: View? = null,
    /**
     * Null: the settings card is on this page (the full app). Otherwise the settings live on their own page (the
     * keyboard app, owner 15 Nov) and this page shows one setup line while something is still off; a tap opens them.
     */
    private val openSettings: (() -> Unit)? = null,
) {
    interface Actions {
        fun askMicrophone()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-page") }

    private val headerBar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private val settingsHere get() = openSettings == null
    private val settings = KeyboardSettingsCard(activity, prefs, moreSettings)
    private val setupText = activity.text("", MirzaTokens.Type.body2).singleLine()
    private val setupRow = activity.card(padV = 4) {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(48)
        isClickable = true
        foreground = pressable(activity)
        setOnClickListener { openSettings?.invoke() }
        addView(IconView(activity, Icon.WARNING, MirzaTokens.Accent.warning).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(12) })
        addView(setupText, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
        visibility = View.GONE
    }
    /** Must exist before [view] is built, which puts it on the page. */
    private val tryOut = TryDictation(activity, prefs, api, from = "keyboard_page", askMicrophone = { actions.askMicrophone() }) { FirstDictation.count(prefs, "keyboard_page") }


    val view: View = activity.scrollPage {
        addView(context.pageHeader(tr("کیبرد", "Keyboard"), headerBar))
        topCard?.let { addView(it) }
        if (!settingsHere) addView(setupRow)
        addView(tryCard())
        below?.let { addView(it) }
        if (settingsHere) {
            addView(sectionLabel(tr("تنظیمات", "Settings")))
            addView(settings.view)
        }
        footer?.let { addView(it) }
    }

    // ---- What the Activity hands in --------------------------------------------------------------

    /** Re-reads what is turned on (the user may come back from Android's settings). */
    fun refresh() {
        settings.refresh()
        headerBar.removeAllViews()
        headerEnd?.let { headerBar.addView(it()) }
        if (!settingsHere) {
            val missing = settings.missing()
            setupRow.visibility = if (missing == null) View.GONE else View.VISIBLE
            setupText.text = missing.orEmpty()
        }
    }

    fun onLeave() {
        tryOut.cancel()
    }

    fun destroy() {
        tryOut.destroy()
        io.shutdownNow()
    }

    // ---- Try it here ---------------------------------------------------------------------------------


    private fun tryCard() = context.card {
        addView(context.cardTitle(tr("اینجا امتحان کنید", "Try it here")))
        addView(tryOut.view)
    }

    /** A small grey line over a group of cards, so the page reads in groups instead of one pile of cards. */
    private fun sectionLabel(label: String) = context.text(label, MirzaTokens.Type.subtitle2, MirzaTokens.textSecondary).apply {
        setPadding(context.dp(4), context.dp(8), context.dp(4), context.dp(8))
    }

}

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
 * - a field to try dictation right here (the full app: hold the red microphone; the keyboard app: the keyboard itself);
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
    /**
     * True: «امتحان کنید» has the app's own red microphone (the full app). False: a plain field where the Mirza keyboard
     * itself opens (the keyboard app, owner 22 Nov: the red microphone confused a new user; try the real keyboard).
     */
    private val micToTry: Boolean = true,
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
    // Up to three lines: the line says what the tap does, and cut short it said nothing (owner, 22 Nov).
    private val setupText = activity.text("", MirzaTokens.Type.body2).apply { maxLines = 3 }
    private val setupRow = activity.card(padV = 4) {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(48)
        isClickable = true
        foreground = pressable(activity)
        setOnClickListener { fixSetup() }
        addView(IconView(activity, Icon.WARNING, MirzaTokens.Accent.warning).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(12) })
        addView(setupText, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
        visibility = View.GONE
    }
    /** Must exist before [view] is built, which puts it on the page. */
    private val tryOut = if (!micToTry) null else TryDictation(activity, prefs, api, from = "keyboard_page", askMicrophone = { actions.askMicrophone() }) { FirstDictation.count(prefs, "keyboard_page") }
    /** Without [micToTry]: the field where the keyboard opens. */
    private val keyboardField = if (micToTry) null else EditText(activity).apply {
        styleOutlined()
        hint = tr("اینجا بزنید تا کیبرد میرزا باز شود", "Tap here to open the Mirza keyboard")
        gravity = Gravity.TOP or Gravity.START
        minLines = 3
        textDirection = View.TEXT_DIRECTION_ANY_RTL
    }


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

    /** Back from Android's list with the keyboard now on: the picker comes up by itself, the one step left. */
    private var pickAfterList = false

    /** The setup line's tap goes straight to the fix (Android's list or picker), not to the settings page. */
    private fun fixSetup() {
        val on = MirzaKeyboard.isOn(activity)
        val inUse = MirzaKeyboard.isInUse(activity)
        Monitoring.event("keyboard_setup_tapped", mapOf("on" to on, "in_use" to inUse))
        when {
            !on -> { pickAfterList = true; MirzaKeyboard.openList(activity) }
            !inUse -> MirzaKeyboard.openPicker(activity)
            settings.micMissing() -> actions.askMicrophone()
            else -> openSettings?.invoke()
        }
    }

    /** Re-reads what is turned on (the user may come back from Android's settings). */
    fun refresh() {
        if (pickAfterList && MirzaKeyboard.isOn(activity) && !MirzaKeyboard.isInUse(activity) && activity.hasWindowFocus()) {
            pickAfterList = false
            // Android ignores the picker until the returning window is the keyboard's client again.
            main.postDelayed({ if (activity.hasWindowFocus() && !MirzaKeyboard.isInUse(activity)) MirzaKeyboard.openPicker(activity) }, 600)
        }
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
        tryOut?.cancel()
    }

    /** Right after the first run: puts the cursor in the try field, so the Mirza keyboard opens on its own. */
    fun openKeyboardToTry() {
        val field = keyboardField ?: return
        field.requestFocus()
        // Android shows a keyboard only to a window that has focus; right after the first run it may not have it yet.
        activity.window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        field.postDelayed({
            val ime = activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ime?.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 300)
    }

    fun destroy() {
        tryOut?.destroy()
        io.shutdownNow()
    }

    // ---- Try it here ---------------------------------------------------------------------------------


    private fun tryCard() = context.card {
        addView(context.cardTitle(tr("اینجا امتحان کنید", "Try it here")))
        tryOut?.let { addView(it.view) }
        keyboardField?.let {
            val how = tr("در هر برنامه‌ای همین است: روی جای نوشتن بزنید، بعد میکروفون آبی کیبرد را بزنید و حرف بزنید. برای تمام‌کردن دوباره آن را بزنید.", "It works the same in any app: tap where you type, then tap the keyboard's blue microphone and speak. Tap it again to finish.")
            addView(context.text(how, MirzaTokens.Type.body2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(8) })
            addView(it, LinearLayout.LayoutParams(MATCH, WRAP))
        }
    }

    /** A small grey line over a group of cards, so the page reads in groups instead of one pile of cards. */
    private fun sectionLabel(label: String) = context.text(label, MirzaTokens.Type.subtitle2, MirzaTokens.textSecondary).apply {
        setPadding(context.dp(4), context.dp(8), context.dp(4), context.dp(8))
    }

}

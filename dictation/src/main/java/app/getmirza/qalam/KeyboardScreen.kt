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
    /** A card the app adds at the bottom of the page, or null. */
    private val below: View? = null,
    /** Builds a view for the end of the header (the keyboard app's account icon); drawn again on [refresh]. */
    private val headerEnd: (() -> View)? = null,
) {
    interface Actions {
        fun askMicrophone()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-page") }

    private val statusChip = LinearLayout(activity)
    private val headerBar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private val bubbleToggle = ToggleRow(activity, tr("حباب دیکته", "Dictation bubble"), tr("دکمهٔ شناور کنار هر جای نوشتن، در همهٔ برنامه‌ها", "A floating button next to every place you write, in all apps"))
    private val overlayRow = permissionRow(tr("نمایش روی برنامه‌ها", "Display over other apps"), tr("برای اینکه حباب روی برنامه‌های دیگر دیده شود", "So the bubble can show over other apps")) {
        activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
    }
    private val accessibilityRow = permissionRow(tr("دسترس‌پذیری", "Accessibility"), tr("برای اینکه میرزا بداند کجا می‌نویسید و متن را همان‌جا بگذارد", "So Mirza knows where you're writing and puts the text right there")) {
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    private val keyboardValue = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    /** Must exist before [view] is built, which puts it on the page. */
    private val tryOut = TryDictation(activity, prefs, api, from = "keyboard_page", askMicrophone = { actions.askMicrophone() }) { FirstDictation.count(prefs, "keyboard_page") }


    val view: View = activity.scrollPage {
        addView(context.pageHeader(tr("کیبرد", "Keyboard"), headerBar))
        addView(tryCard())
        addView(settingsCard())
        below?.let { addView(it) }
    }

    // ---- What the Activity hands in --------------------------------------------------------------

    /** Re-reads what is turned on (the user may come back from Android's settings). */
    fun refresh() {
        val overlayOk = Settings.canDrawOverlays(activity)
        val accessibilityOk = FlowAccessibilityService.instance != null
        val bubbleOn = prefs.bubbleEnabled && overlayOk && accessibilityOk
        bubbleToggle.isChecked = prefs.bubbleEnabled
        // The permission rows show only while the bubble is wanted and something is still missing.
        overlayRow.visibility = if (prefs.bubbleEnabled && !overlayOk) View.VISIBLE else View.GONE
        accessibilityRow.visibility = if (prefs.bubbleEnabled && !accessibilityOk) View.VISIBLE else View.GONE
        statusChip.removeAllViews()
        headerBar.removeAllViews()
        headerBar.addView(statusChip)
        headerEnd?.let { headerBar.addView(it()) }
        statusChip.addView(context.chip(if (bubbleOn) tr("حباب روشن", "Bubble on") else tr("حباب خاموش", "Bubble off"), if (bubbleOn) Tone.OK else Tone.MUTED))
        val enabled = MirzaKeyboard.isOn(activity)
        val selected = MirzaKeyboard.isInUse(activity)
        keyboardValue.text = when {
            selected -> tr("روشن و انتخاب‌شده", "On and selected")
            enabled -> tr("روشن · یک قدم مانده", "On · one step left")
            else -> tr("روشن نیست · ۲ قدم", "Off · 2 steps")
        }
        FlowBubbleService.sync(activity)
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

    // ---- Settings ------------------------------------------------------------------------------------

    private fun settingsCard() = context.card(padV = 4) {
        bubbleToggle.onChange = { on ->
            prefs.bubbleEnabled = on
            Monitoring.event("bubble_toggle", mapOf("on" to on))
            refresh()
        }
        addView(bubbleToggle)
        addView(overlayRow)
        addView(accessibilityRow)
        addView(rowDivider(context))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            isClickable = true
            background = pressable(context)
            setOnClickListener { MirzaKeyboard.setUp(activity) }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(tr("کیبرد میرزا", "Mirza keyboard"), MirzaTokens.Type.body1))
                addView(keyboardValue)
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(20), context.dp(20)))
        })
        addView(rowDivider(context))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(tr("مرتب‌سازی متن", "Text cleanup"), MirzaTokens.Type.body1))
                addView(context.text(tr("خاموش: همان که گفتید · سریع: جمله‌بندی · دقیق: نیم‌فاصله و نگارش", "Off: exactly what you said · Fast: sentences · Precise: spacing and spelling"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            val index = when { !prefs.cleanupEnabled -> 0; prefs.cleanupMode == "speed" -> 1; else -> 2 }
            addView(segmented(context, listOf(tr("خاموش", "Off"), tr("سریع", "Fast"), tr("دقیق", "Precise")), index) { i ->
                prefs.cleanupEnabled = i != 0
                if (i == 1) prefs.cleanupMode = "speed"
                if (i == 2) prefs.cleanupMode = "accuracy"
            })
        })
    }

    /** One missing permission: what it is for, and a button that opens the Android page where it is given. */
    private fun permissionRow(title: String, why: String, open: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        addView(IconView(activity, Icon.WARNING, MirzaTokens.Accent.warning).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(12) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(activity.text(title, MirzaTokens.Type.subtitle2))
            addView(activity.text(why, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
        addView(activity.textButton(tr("اجازه بده", "Allow")) { open() })
    }
}

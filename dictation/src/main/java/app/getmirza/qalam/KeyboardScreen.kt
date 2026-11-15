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
) {
    interface Actions {
        fun askMicrophone()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-page") }

    private val headerBar = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private val bubbleToggle = ToggleRow(activity, tr("حباب دیکته", "Dictation bubble"), tr("دکمهٔ شناور کنار کادر نوشتن", "A floating button next to the text box"))
    /** One line for what the bubble still needs (it used to be one warning per permission). */
    private val permissionTitle = activity.text("", MirzaTokens.Type.subtitle2)
    private val permissionWhy = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val permissionRow = permissionRow(permissionTitle, permissionWhy) {
        // The first missing permission first; the user comes back and the line shows the next one.
        if (!Settings.canDrawOverlays(activity)) activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
        else activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    private val keyboardValue = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    /** Must exist before [view] is built, which puts it on the page. */
    private val tryOut = TryDictation(activity, prefs, api, from = "keyboard_page", askMicrophone = { actions.askMicrophone() }) { FirstDictation.count(prefs, "keyboard_page") }


    val view: View = activity.scrollPage {
        addView(context.pageHeader(tr("کیبرد", "Keyboard"), headerBar))
        addView(tryCard())
        below?.let { addView(it) }
        addView(sectionLabel(tr("تنظیمات", "Settings")))
        addView(settingsCard())
        footer?.let { addView(it) }
    }

    // ---- What the Activity hands in --------------------------------------------------------------

    /** Re-reads what is turned on (the user may come back from Android's settings). */
    fun refresh() {
        val overlayOk = Settings.canDrawOverlays(activity)
        val accessibilityOk = FlowAccessibilityService.instance != null
        val bubbleOn = prefs.bubbleEnabled && overlayOk && accessibilityOk
        bubbleToggle.isChecked = prefs.bubbleEnabled
        // The permission rows show only while the bubble is wanted and something is still missing.
        val missing = listOfNotNull(
            if (!overlayOk) tr("نمایش روی برنامه‌ها", "Display over other apps") else null,
            if (!accessibilityOk) tr("دسترس‌پذیری", "Accessibility") else null,
        )
        permissionRow.visibility = if (prefs.bubbleEnabled && missing.isNotEmpty()) View.VISIBLE else View.GONE
        permissionTitle.text = tr("برای حباب ${Dates.persianDigits(missing.size.toString())} اجازه مانده", "The bubble needs ${missing.size} more permission(s)")
        permissionWhy.text = missing.joinToString(tr(" و ", " and "))
        headerBar.removeAllViews()
        headerEnd?.let { headerBar.addView(it()) }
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

    /** A small grey line over a group of cards, so the page reads in groups instead of one pile of cards. */
    private fun sectionLabel(label: String) = context.text(label, MirzaTokens.Type.subtitle2, MirzaTokens.textSecondary).apply {
        setPadding(context.dp(4), context.dp(8), context.dp(4), context.dp(8))
    }

    // ---- Settings ------------------------------------------------------------------------------------

    private fun settingsCard() = context.card(padV = 4) {
        bubbleToggle.onChange = { on ->
            prefs.bubbleEnabled = on
            Monitoring.event("bubble_toggle", mapOf("on" to on))
            refresh()
        }
        addView(bubbleToggle)
        addView(permissionRow)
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
                addView(context.text(tr("نگارش و جمله‌بندی پس از دیکته", "Spelling and sentences after dictation"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            val index = when { !prefs.cleanupEnabled -> 0; prefs.cleanupMode == "speed" -> 1; else -> 2 }
            addView(segmented(context, listOf(tr("خاموش", "Off"), tr("سریع", "Fast"), tr("دقیق", "Precise")), index) { i ->
                prefs.cleanupEnabled = i != 0
                if (i == 1) prefs.cleanupMode = "speed"
                if (i == 2) prefs.cleanupMode = "accuracy"
            })
        })
        moreSettings?.let {
            addView(rowDivider(context))
            addView(it)
        }
    }

    /** The missing-permission line: a warning icon, [title] and [why] (the views are changed in [refresh]), and a button that opens the Android page where it is given. */
    private fun permissionRow(title: TextView, why: TextView, open: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        addView(IconView(activity, Icon.WARNING, MirzaTokens.Accent.warning).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(12) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(why)
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
        addView(activity.textButton(tr("اجازه بده", "Allow")) { open() })
    }
}

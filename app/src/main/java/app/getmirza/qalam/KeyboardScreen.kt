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
import android.view.inputmethod.InputMethodManager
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
 * - the last dictations and a line of numbers about them.
 */
class KeyboardScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val actions: Actions,
) {
    interface Actions {
        fun openFile(entry: FileEntry)
        fun showAllDictations()
        fun askMicrophone()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-page") }

    private val statusChip = LinearLayout(activity)
    private val bubbleToggle = ToggleRow(activity, "حباب دیکته", "دکمهٔ شناور کنار هر جای نوشتن، در همهٔ برنامه‌ها")
    private val overlayRow = permissionRow("نمایش روی برنامه‌ها", "برای اینکه حباب روی برنامه‌های دیگر دیده شود") {
        activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
    }
    private val accessibilityRow = permissionRow("دسترس‌پذیری", "برای اینکه میرزا بداند کجا می‌نویسید و متن را همان‌جا بگذارد") {
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    private val keyboardValue = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val recentRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val statsLine = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    /** Must exist before [view] is built, which puts it on the page. */
    private val tryOut = TryDictation(activity, prefs, api, from = "keyboard_page", askMicrophone = { actions.askMicrophone() }) { FirstDictation.count(prefs, "keyboard_page") }


    val view: View = activity.scrollPage {
        addView(context.pageHeader("کیبرد", statusChip))
        addView(tryCard())
        addView(settingsCard())
        addView(context.card(padV = 8) {
            addView(context.cardTitle("دیکته‌های اخیر", "همه") { actions.showAllDictations() })
            addView(recentRows)
            addView(statsLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(8) })
        })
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
        statusChip.addView(context.chip(if (bubbleOn) "حباب روشن" else "حباب خاموش", if (bubbleOn) Tone.OK else Tone.MUTED))
        val (enabled, selected) = keyboardState()
        keyboardValue.text = when {
            selected -> "روشن و انتخاب‌شده"
            enabled -> "روشن · یک قدم مانده"
            else -> "روشن نیست · ۲ قدم"
        }
        FlowBubbleService.sync(activity)
    }

    /** The account's dictations, newest first. */
    fun showDictations(entries: List<FileEntry>, jalali: Boolean) {
        recentRows.removeAllViews()
        if (entries.isEmpty()) {
            recentRows.addView(context.text("هنوز دیکته‌ای نیست. حباب یا کیبرد را روشن کنید و در هر برنامه‌ای حرف بزنید.", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
                .apply { setPadding(0, context.dp(8), 0, context.dp(8)) })
            statsLine.visibility = View.GONE
            return
        }
        entries.take(3).forEachIndexed { i, entry ->
            if (i > 0) recentRows.addView(rowDivider(context))
            recentRows.addView(fileRow(context, entry, jalali, withTile = false) { actions.openFile(entry) })
        }
        val weekAgo = System.currentTimeMillis() / 1000 - 7 * 24 * 3600
        val words = entries.filter { it.whenSec >= weekAgo }.sumOf { dictationStats(it.text).first }
        statsLine.visibility = if (words > 0) View.VISIBLE else View.GONE
        statsLine.text = Dates.persianDigits("این هفته ${"%,d".format(java.util.Locale.US, words).replace(',', '٬')} کلمه گفتید · حدود ${Math.round(words / 40.0)} دقیقه صرفه‌جویی در تایپ")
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
        addView(context.cardTitle("اینجا امتحان کنید"))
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
            setOnClickListener { openKeyboardSetup() }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text("کیبرد میرزا", MirzaTokens.Type.body1))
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
                addView(context.text("مرتب‌سازی متن", MirzaTokens.Type.body1))
                addView(context.text("خاموش: همان که گفتید · سریع: جمله‌بندی · دقیق: نیم‌فاصله و نگارش", MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            val index = when { !prefs.cleanupEnabled -> 0; prefs.cleanupMode == "speed" -> 1; else -> 2 }
            addView(segmented(context, listOf("خاموش", "سریع", "دقیق"), index) { i ->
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
        addView(activity.textButton("اجازه بده") { open() })
    }

    private fun keyboardState(): Pair<Boolean, Boolean> {
        val imm = activity.getSystemService(InputMethodManager::class.java)
        val enabled = imm.enabledInputMethodList.any { it.packageName == activity.packageName }
        val selected = Settings.Secure.getString(activity.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("${activity.packageName}/")
        return enabled to selected
    }

    /** Step one turns the keyboard on in Android's list; step two picks it. */
    private fun openKeyboardSetup() {
        val (enabled, _) = keyboardState()
        if (!enabled) activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        else activity.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }


}

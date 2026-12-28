package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The dictation settings card: the bubble (with what it still needs), the Mirza keyboard, and the cleanup mode, plus
 * [moreSettings] at its end (the keyboard app's processing mode). The full app shows it on its keyboard page; the
 * keyboard app on its settings page (owner, 15 Nov).
 */
class KeyboardSettingsCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val moreSettings: View? = null,
) {
    private val context get() = activity

    private val bubbleToggle = ToggleRow(activity, tr("حباب دیکته", "Dictation bubble"), tr("دکمه‌ی شناور کنار کادر نوشتن", "A floating button next to the text box"))
    /** One line for what the bubble still needs (it used to be one warning per permission). */
    private val permissionTitle = activity.text("", MirzaTokens.Type.subtitle2)
    private val permissionWhy = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val permissionRow = permissionRow(permissionTitle, permissionWhy) {
        // The first missing permission first; the user comes back and the line shows the next one.
        if (!Settings.canDrawOverlays(activity)) activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
        else activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    private val keyboardValue = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)

    val view: View = context.card(padV = 4) {
        bubbleToggle.onChange = { on ->
            prefs.bubbleEnabled = on
            Monitoring.event("bubble_toggle", mapOf("on" to on))
            refresh()
        }
        // A build without the floating button shows neither its switch nor its permissions.
        if (FloatingButton.isAvailable(context)) {
            addView(bubbleToggle)
            addView(permissionRow)
            addView(rowDivider(context))
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            isClickable = true
            background = pressable(context)
            setOnClickListener { MirzaKeyboard.setUp(activity) }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(tr("کیبورد میرزا", "Mirza keyboard"), MirzaTokens.Type.body1))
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
            // On or off only: cleanup always runs in the fast mode (owner, 4 Dec).
            addView(segmented(context, listOf(tr("خاموش", "Off"), tr("روشن", "On")), if (prefs.cleanupEnabled) 1 else 0) { i ->
                prefs.cleanupEnabled = i == 1
            })
        })
        addView(rowDivider(context))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            addView(context.text(tr("ظاهر کیبورد", "Keyboard look"), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            addView(segmented(context, listOf(tr("مثل گوشی", "Like phone"), tr("روشن", "Light"), tr("تیره", "Dark")), prefs.keyboardLook.ordinal) { i ->
                prefs.keyboardLook = KeyboardLook.entries[i]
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

    /** Re-reads what is turned on (the user may come back from Android's settings). */
    fun refresh() {
        val missing = bubbleMissing()
        bubbleToggle.isChecked = prefs.bubbleEnabled
        // The permission row shows only while the bubble is wanted and something is still missing.
        permissionRow.visibility = if (prefs.bubbleEnabled && missing.isNotEmpty()) View.VISIBLE else View.GONE
        permissionTitle.text = bubbleLine(missing)
        permissionWhy.text = missing.joinToString(tr(" و ", " and "))
        val enabled = MirzaKeyboard.isOn(activity)
        val selected = MirzaKeyboard.isInUse(activity)
        keyboardValue.text = when {
            selected -> tr("روشن و انتخاب‌شده", "On and selected")
            enabled -> tr("روشن · یک قدم مانده", "On · one step left")
            else -> tr("روشن نیست · ۲ قدم", "Off · 2 steps")
        }
        FlowBubbleService.sync(activity)
    }

    /** What is still off, in one line for a page without this card, or null when all is set. */
    fun missing(): String? {
        if (!MirzaKeyboard.isInUse(activity)) {
            // Says what the tap does (owner, 22 Nov: a user who had switched keyboards did not know what to do).
            return if (MirzaKeyboard.isOn(activity)) tr("کیبورد دیگری انتخاب شده. اینجا بزنید و «${MirzaKeyboard.name()}» را انتخاب کنید.", "Another keyboard is in use. Tap here and pick «${MirzaKeyboard.name()}».")
            else tr("کیبورد میرزا خاموش است. اینجا بزنید و کلید کنار «${MirzaKeyboard.name()}» را روشن کنید.", "The Mirza keyboard is off. Tap here and switch on «${MirzaKeyboard.name()}».")
        }
        // A person who skipped the try screen, or said no once, had no way in the app to allow it (review, 1 Dec).
        if (micMissing()) return tr("کیبورد هنوز اجازه‌ی میکروفون ندارد. اینجا بزنید و اجازه بدهید.", "The keyboard can't use the microphone yet. Tap here to allow it.")
        if (bubbleNeeded()) return bubbleLine(bubbleMissing())
        // A processor the voice model cannot run on would be told to do a step it can never finish (review, 16 Dec).
        return if (OfflineSetup.isSupported()) voiceLine(OwnVoiceStore.isEnrolled(activity), OwnVoiceStore.hasPending(activity)) else null
    }

    /** «صدای من» is not recorded, or recorded and still waiting for its download (owner, 16 Dec: one action left). */
    fun voiceMissing() = OfflineSetup.isSupported() && voiceLine(OwnVoiceStore.isEnrolled(activity), OwnVoiceStore.hasPending(activity)) != null

    private var voiceRow: OwnVoiceRow? = null

    /** Opens the recording (the model downloads behind it), or finishes a recording that waits for its download. */
    fun fixVoice(redraw: () -> Unit) {
        Monitoring.event("own_voice_from_home", mapOf("pending" to OwnVoiceStore.hasPending(activity)))
        voiceRow?.detach()
        OwnVoiceRow(activity, redraw).also { voiceRow = it }.begin(redraw)
    }

    fun micMissing() = activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED

    /**
     * The tap on the [missing] line: the keyboard's setup, or Android's microphone question ([askMicrophone]; its
     * answer goes to [MicPermission.afterResult], which opens the app's page in Android's settings once it is blocked).
     */
    fun fixMissing(askMicrophone: () -> Unit, redraw: () -> Unit = {}) {
        if (!MirzaKeyboard.isInUse(activity)) MirzaKeyboard.setUp(activity)
        else if (micMissing()) askMicrophone()
        else if (voiceIsNext()) fixVoice(redraw)
    }

    /** The voice is the one step left on the [missing] line. */
    fun voiceIsNext() = MirzaKeyboard.isInUse(activity) && !micMissing() && !bubbleNeeded() && voiceMissing()

    private fun bubbleNeeded() = FloatingButton.isAvailable(activity) && prefs.bubbleEnabled && bubbleMissing().isNotEmpty()

    private fun bubbleMissing() = listOfNotNull(
        if (!Settings.canDrawOverlays(activity)) tr("نمایش روی برنامه‌ها", "Display over other apps") else null,
        if (FlowAccessibilityService.instance == null) tr("دسترس‌پذیری", "Accessibility") else null,
    )

    private fun bubbleLine(missing: List<String>) =
        tr("برای حباب ${Dates.persianDigits(missing.size.toString())} اجازه مانده", "The bubble needs ${missing.size} more permission(s)")
}

/** The home's line for «صدای من», or null once it is recorded. */
internal fun voiceLine(enrolled: Boolean, pending: Boolean): String? = when {
    enrolled -> null
    pending -> tr("صدای شما ضبط شده ولی هنوز ثبت نشده. اینجا بزنید تا ثبتش تمام شود.", "Your voice is recorded but not saved yet. Tap here to finish.")
    else -> tr("صدای خودتان را هنوز ضبط نکرده‌اید. اینجا بزنید و حدود ۱۲ ثانیه حرف بزنید تا میرزا فقط صدای شما را بنویسد.", "You haven't recorded your voice yet. Tap here and speak for about 12 seconds so Mirza writes only your voice.")
}

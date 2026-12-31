package app.getmirza.keyboard.full

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr

/**
 * «لحن‌یاد» in the keyboard's settings, a card of the «حریم خصوصی» page (K3; spec ص۹): the switch (off until the person turns it on), what is kept
 * and what is sent, then each app in plain Persian («در تلگرام: خودمانی، جمله‌های کوتاه، با شکلک») with its own
 * switch, and «پاک کردن همه». Switching off deletes.
 */
object MirzaTonePage {
    val TITLE get() = tr("لحن‌یاد", "Tone learner")
    val CLEAR get() = tr("پاک کردن همه", "Delete all")
    val NOT_ENOUGH get() = tr("هنوز نوشته‌ی کافی نیست", "Not enough typing yet")
    val OFF_HERE get() = tr("خاموش", "Off")
    val EMPTY get() = tr("هنوز چیزی یاد گرفته نشده است.", "Nothing learnt yet.")

    /** «در تلگرام: خودمانی، جمله‌های کوتاه، با شکلک». */
    fun line(activity: Activity, app: MirzaToneStore.App): String {
        val said = when {
            !app.on -> OFF_HERE
            else -> app.summary ?: NOT_ENOUGH
        }
        return tr("در ${appName(activity, app.packageName)}: $said", "In ${appName(activity, app.packageName)}: $said")
    }

    /** The app's own name when the phone tells it, else a known messenger's name, else the package name. */
    fun appName(activity: Activity, packageName: String): String =
        runCatching { activity.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() } }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: KNOWN[packageName]?.let { (fa, en) -> tr(fa, en) } ?: packageName

    private val KNOWN = mapOf(
        "org.telegram.messenger" to ("تلگرام" to "Telegram"),
        "com.whatsapp" to ("واتس‌اپ" to "WhatsApp"),
        "com.instagram.android" to ("اینستاگرام" to "Instagram"),
        "ir.nasim" to ("بله" to "Bale"),
        "ir.eitaa.messenger" to ("ایتا" to "Eitaa"),
        "ir.resaneh1.iptv" to ("روبیکا" to "Rubika"),
        "mobi.mmdt.ottplus" to ("سروش پلاس" to "Soroush Plus"),
        "com.google.android.gm" to ("جیمیل" to "Gmail"),
        "com.google.android.apps.messaging" to ("پیام‌ها" to "Messages"),
    )

    /** The card under «حریم خصوصی» ([MirzaPrivacyPage.section]). */
    fun card(activity: Activity): View = activity.card {
        addView(activity.text(TITLE, MirzaTokens.Type.subtitle2))
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun render() {
            list.removeAllViews()
            if (!MirzaToneStore.on) return
            val apps = MirzaToneStore.apps()
            if (apps.isEmpty()) list.addView(activity.text(EMPTY, MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            for (app in apps) {
                list.addView(ToggleRow(activity, line(activity, app)).apply {
                    isChecked = app.on
                    onChange = { on ->
                        MirzaToneStore.setAppOn(activity, app.packageName, on)
                        render()
                    }
                })
            }
            if (apps.isNotEmpty()) { // a switched-off app's name is deleted by it too
                list.addView(activity.textButton(CLEAR) {
                    MirzaToneStore.clear(activity)
                    render()
                }.apply { contentDescription = CLEAR })
            }
        }
        addView(ToggleRow(activity, TITLE, tr("میرزا لحن شما را از نوشته‌های خودتان یاد می‌گیرد؛ داخل گوشی، برای هر برنامه جدا", "Mirza learns your tone from your own typing; on the phone, per app")).apply {
            isChecked = MirzaToneStore.on
            onChange = { on ->
                MirzaToneStore.setOn(activity, on)
                render()
            }
        })
        for (note in listOf(MirzaTone.STORED_NOTE, MirzaTone.SENT_NOTE, MirzaTone.CONTROL_NOTE)) {
            addView(activity.text(note, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { setPadding(0, activity.dp(4), 0, activity.dp(4)) })
        }
        addView(list)
        render()
    }
}

package app.getmirza.keyboard.full

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.dp
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR

/** Keyboard languages the person can switch on and off in Mirza's settings (owner, 24 Nov). */
object MirzaLanguages {
    data class Language(val id: String, val name: String)

    val ALL = listOf(
        Language(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "فارسی"),
        Language(MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, "انگلیسی"),
        Language(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID, "عربی"),
    )

    /** The last language that is on cannot be switched off: the keys would have nothing to show. */
    fun canTurnOff(id: String, enabled: Collection<String>) = id !in enabled || ALL.count { it.id in enabled } > 1
}

/** The keys rows at the end of Mirza's keyboard settings card: languages and the key preview above a pressed key. */
object MirzaKeysSettings {
    fun view(activity: Activity): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val factory = AnyApplication.getKeyboardFactory(activity)
        factory.allAddOns // load the add-on list before reading which ones are on

        addView(activity.text(tr("زبان‌های کیبرد", "Keyboard languages"), MirzaTokens.Type.subtitle2).apply {
            setPadding(0, activity.dp(12), 0, activity.dp(4))
        })
        for (language in MirzaLanguages.ALL) {
            val row = ToggleRow(activity, language.name)
            row.isChecked = factory.isAddOnEnabled(language.id)
            row.onChange = { on ->
                if (!on && !MirzaLanguages.canTurnOff(language.id, factory.enabledIds)) {
                    row.post { row.performClick() } // flip back with the switch's own animation
                    Toast.makeText(activity, tr("دست‌کم یک زبان باید روشن بماند.", "Keep at least one language on."), Toast.LENGTH_SHORT).show()
                } else {
                    factory.setAddOnEnabled(language.id, on)
                }
            }
            addView(row)
        }

        addView(rowDivider(activity))
        val preview = AnyApplication.prefs(activity).getBoolean(
            AskR.string.settings_key_key_press_shows_preview_popup,
            AskR.bool.settings_default_key_press_shows_preview_popup,
        )
        addView(ToggleRow(activity, tr("نمایش حرف بالای کلید", "Show letter above key"), tr("هنگام زدن هر کلید، حرفش بزرگ بالای آن دیده می‌شود", "A pressed key shows its letter above it")).apply {
            isChecked = preview.get()
            onChange = { on -> preview.set(on) }
        })
    }
}

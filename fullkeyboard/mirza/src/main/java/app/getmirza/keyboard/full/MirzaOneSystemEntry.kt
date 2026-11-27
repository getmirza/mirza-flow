package app.getmirza.keyboard.full

import android.content.ComponentName
import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import com.anysoftkeyboard.ime.AnySoftKeyboardKeyboardSwitchedListener

/**
 * Owner, 27 Nov: the phone lists one Mirza keyboard, not one per language. Earlier versions added an entry per language;
 * they are cleared when the app starts, before the keyboard is ever opened (the owner's Samsung setup list still showed
 * «انگلیسی» right after the update, because the keyboard had not run yet).
 */
object MirzaOneSystemEntry {
    /** Removes the entries the keyboard added to the phone's list (tests replace it). */
    var clear: (Context, String) -> Unit = { context, imeId ->
        context.getSystemService(InputMethodManager::class.java)?.setAdditionalInputMethodSubtypes(imeId, emptyArray<InputMethodSubtype>())
    }

    fun imeId(context: Context): String =
        ComponentName(context.packageName, app.getmirza.qalam.FlowKeyboardService::class.java.name).flattenToShortString()

    fun start(context: Context) {
        AnySoftKeyboardKeyboardSwitchedListener.sMirzaOneSystemEntry = true
        runCatching { clear(context, imeId(context)) }
    }
}

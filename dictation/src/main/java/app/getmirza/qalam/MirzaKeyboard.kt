package app.getmirza.qalam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager

/**
 * Where the Mirza keyboard stands in Android, in the two steps the user takes: turn it on in Android's list of
 * keyboards ([isOn]), then pick it as the keyboard in use ([isInUse]). The keyboard page and the first run use it.
 */
object MirzaKeyboard {
    fun isOn(context: Context): Boolean =
        context.getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == context.packageName }

    fun isInUse(context: Context): Boolean =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
            .startsWith("${context.packageName}/")

    /** Opens Android's list of keyboards, where Mirza is switched on. */
    fun openList(activity: Activity) {
        runCatching { activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
    }

    /** Shows Android's «choose keyboard» window. It needs this screen to be in front. */
    fun openPicker(activity: Activity) {
        activity.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }

    /** The keyboard's name as Android lists it. */
    fun name(): String = AppIdentity.displayName.let { tr(it.fa, it.en) }

    /** The next thing to do: turn it on, then pick it. */
    fun setUp(activity: Activity) {
        if (!isOn(activity)) openList(activity) else openPicker(activity)
    }
}

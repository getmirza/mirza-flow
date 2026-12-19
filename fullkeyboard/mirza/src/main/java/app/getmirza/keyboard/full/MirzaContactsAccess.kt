package app.getmirza.keyboard.full

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import app.getmirza.keyboard.BuildConfig
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/**
 * Contact names as suggestions (owner, 19 Dec 2026). The engine's contacts word list already exists and stays empty
 * without READ_CONTACTS. Google Play Protect refused a side-loaded keyboard that can read contacts (24 Nov), so the
 * permission is declared only in the Bazaar and Myket builds (src/selfUpdate removes it); the site build never has it.
 * The person turns it on here, then Android asks. Names stay on the phone.
 */
object MirzaContactsAccess {
    private const val KEY = "settings_key_use_contacts_dictionary" // the engine's own switch

    /** Only a store build declares the permission. */
    val available get() = BuildConfig.STORE.isNotEmpty()

    fun isGranted(context: Context) =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** On = the permission is held and the engine's switch is on (its default is on). */
    fun isOn(context: Context) = available && isGranted(context) && prefs(context).getBoolean(KEY, true)

    fun setOn(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY, on).apply()

    private fun prefs(context: Context) = DirectBootAwareSharedPreferences.create(context.applicationContext)
}

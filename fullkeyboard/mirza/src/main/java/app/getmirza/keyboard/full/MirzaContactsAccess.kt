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
    private const val USER_OFF = "mirza_contacts_user_off"
    private const val OFFERED = "mirza_contacts_offered"

    /** Only a store build declares the permission. */
    val available get() = BuildConfig.STORE.isNotEmpty()

    fun isGranted(context: Context) =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** On = the permission is held and the engine's switch is on (its default is on). */
    fun isOn(context: Context): Boolean {
        val on = compute(context)
        android.util.Log.w("MirzaContacts", "isOn granted=${isGranted(context)} key=${prefs(context).getBoolean(KEY, true)} userOff=${prefs(context).getBoolean(USER_OFF, false)} available=$available -> $on")
        // A count of states only (no names): which of the three decides what the switch shows.
        app.getmirza.qalam.Monitoring.event("keyboard_contacts_state", mapOf("granted" to isGranted(context), "key" to prefs(context).getBoolean(KEY, true), "user_off" to prefs(context).getBoolean(USER_OFF, false), "shown_on" to on))
        return on
    }

    private fun compute(context: Context): Boolean {
        if (!available || !isGranted(context)) return false
        // The switch follows the permission: a stored «off» counts only if the person turned it off here (owner, 19 Dec 2026).
        if (!prefs(context).getBoolean(USER_OFF, false) && !prefs(context).getBoolean(KEY, true)) setOn(context, true)
        return prefs(context).getBoolean(KEY, true)
    }

    /**
     * Asked once, the first time the home page shows after this version is installed (and so after a new install's first
     * run): the explanation, then Android's question. A «no» is not asked again; the switch in «حریم خصوصی» stays
     * (owner, 19 Dec 2026: the person should not have to find it).
     */
    fun offerOnce(activity: android.app.Activity) {
        if (!available || isGranted(activity) || prefs(activity).getBoolean(OFFERED, false)) return
        prefs(activity).edit().putBoolean(OFFERED, true).apply()
        activity.startActivity(MirzaContactsAccessActivity.intent(activity))
    }

    fun setOn(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY, on).putBoolean(USER_OFF, !on).apply()

    private fun prefs(context: Context) = DirectBootAwareSharedPreferences.create(context.applicationContext)
}

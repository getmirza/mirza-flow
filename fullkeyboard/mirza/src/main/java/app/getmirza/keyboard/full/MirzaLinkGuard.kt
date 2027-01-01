package app.getmirza.keyboard.full

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import app.getmirza.qalam.tr
import java.net.URI

/**
 * The optional link opener (owner, 1 Jan 2027): when the person makes Mirza the default browser, a tapped link comes
 * here first, is looked at on the phone, and goes on to the browser they had. Only a suspicious address stops at a
 * warning. No address is kept or sent.
 */
object MirzaLinkGuard {
    enum class Reason { FAKE_NAME, APP_FILE, HIDDEN_ADDRESS }

    /** Names the text-message frauds copy, and the only places they truly live. */
    private val COPIED = listOf("shaparak", "shapark", "shapparak", "adliran", "adliiran", "eblagh", "sahamedalat")
    private val TRUE_HOMES = listOf("shaparak.ir", "adliran.ir", "sahamedalat.ir", "gov.ir")
    private const val OWN_HOME = "getmirza.ir"

    private val PRIVATE = Regex("^(10|127|192\\.168|172\\.(1[6-9]|2\\d|3[01]))\\.")

    private fun under(host: String, home: String) = host == home || host.endsWith(".$home")

    /** Why [url] is worth a warning, or null. */
    fun reason(url: String): Reason? {
        // Uri, not URI, for the host: URI gives none for names with an underscore or Persian letters.
        val uri = Uri.parse(url.trim())
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (under(host, OWN_HOME) || TRUE_HOMES.any { under(host, it) }) return null
        // «https://shaparak.ir@other.site»: what stands before @ is not the place.
        if (uri.encodedUserInfo != null || runCatching { URI(url.trim()).rawUserInfo }.getOrNull() != null) return Reason.HIDDEN_ADDRESS
        val plain = host.replace("-", "").replace(".", "")
        if (COPIED.any { it in plain }) return Reason.FAKE_NAME
        // A modem or a device at home is not a public address.
        if (host.all { it.isDigit() || it == '.' } && !PRIVATE.containsMatchIn(host)) return Reason.HIDDEN_ADDRESS
        if (uri.path?.lowercase()?.endsWith(".apk") == true) return Reason.APP_FILE
        return null
    }

    fun message(reason: Reason): String = when (reason) {
        Reason.FAKE_NAME -> tr("این نشانی خودش را جای یک سایت رسمی گذاشته است.", "This address poses as an official site.")
        Reason.APP_FILE -> tr("این لینک یک برنامه نصب می‌کند. اگر از پیامک آمده، باز نکنید.", "This link installs an app. If it came by text message, don't open it.")
        Reason.HIDDEN_ADDRESS -> tr("نشانی واقعی این لینک پنهان است.", "This link hides its real address.")
    }

    private const val PREFS = "mirza_link_guard"
    private const val KEY_BROWSER = "browser"
    private fun opener(context: Context) = ComponentName(context, MirzaLinkActivity::class.java)
    private val probe get() = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)

    /** Switched on and really the default browser: Android's question may have been refused. */
    fun isOn(context: Context): Boolean {
        if (!isEnabled(context)) return false
        if (android.os.Build.VERSION.SDK_INT < 29) return true
        val roles = context.getSystemService(android.app.role.RoleManager::class.java) ?: return true
        return roles.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
    }

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(opener(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** Switching on first notes the browser in use, so links go on to it. */
    fun setOn(context: Context, on: Boolean) {
        if (on) {
            val current = context.packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            if (current != null && current != context.packageName && current != "android") {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_BROWSER, current).apply()
            }
        }
        context.packageManager.setComponentEnabledSetting(
            opener(context),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** The browser a link goes on to: the one noted, else any other on the phone; never this app. */
    fun browser(context: Context): String? {
        val all = context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.filter { it != context.packageName }
        val noted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BROWSER, null)
        return noted?.takeIf { it in all } ?: all.firstOrNull { MirzaCardGuard.isBrowser(it) } ?: all.firstOrNull()
    }
}

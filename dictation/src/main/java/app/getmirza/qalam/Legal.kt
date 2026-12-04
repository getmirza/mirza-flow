package app.getmirza.qalam

import android.content.Context

/** The legal pages the apps link to (owner, 4 Dec: the sign-in names what it accepts). */
object Legal {
    const val TERMS_URL = "https://getmirza.ir/terms"
    const val PRIVACY_URL = "https://getmirza.ir/privacy"
    /** The keyboard apps' own privacy page. */
    const val KEYBOARD_PRIVACY_URL = "https://getmirza.ir/privacy/keyboard"

    /** The privacy page for this app: the keyboard apps have their own. */
    fun privacyUrl(context: Context): String =
        if (context.packageName.startsWith("app.getmirza.keyboard")) KEYBOARD_PRIVACY_URL else PRIVACY_URL
}

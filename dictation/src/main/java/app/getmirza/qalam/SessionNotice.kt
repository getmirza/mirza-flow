package app.getmirza.qalam

import android.app.Activity
import android.app.Dialog

/**
 * Says why the user is signed out when the sign-in server ended the session, once, with a «ورود» button.
 * Without it the app just shows «ورود» again and the user cannot tell whether an update did it.
 */
object SessionNotice {
    private var shown: Dialog? = null

    fun showIfNeeded(activity: Activity, prefs: Prefs, api: MirzaApi, onSignedIn: () -> Unit) {
        if (!prefs.sessionEndedNotice || api.auth.isSignedIn || shown?.isShowing == true) return
        prefs.sessionEndedNotice = false
        Monitoring.event("session_notice_shown")
        shown = MirzaDialog.show(
            activity, tr("نشست شما بسته شده بود", "Your session had ended"),
            tr("حساب شما در جای دیگری (برنامه‌ی دیگر میرزا یا گوشی دیگر) وارد شد و ورود این برنامه بسته شد. فایل‌ها و متن‌هایتان سر جایشان است؛ دوباره وارد شوید.", "Your account was signed in somewhere else (another Mirza app or phone), which closed the sign-in here. Your files and texts are untouched; sign in again."),
            listOf(DialogButton(tr("بعداً", "Later")), DialogButton(tr("ورود", "Sign in"), DialogButton.Style.PRIMARY) { SignIn.start(activity, api, onSignedIn = onSignedIn) }),
        )
    }
}

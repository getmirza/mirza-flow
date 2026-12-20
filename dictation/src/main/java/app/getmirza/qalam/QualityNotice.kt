package app.getmirza.qalam

import android.app.Activity

/**
 * The one-time notice for a person who installed before the first-run card existed (owner, 19 Dec 2026): the typing
 * quality stats and the detailed trace are on, here is what they are, and one tap turns both off. Shown once, after
 * the first run is done; a person who saw the first-run card never gets it.
 */
object QualityNotice {
    /** True when the notice was shown ([onClose] runs after it is dismissed); false when there is nothing to show. */
    fun showOnce(activity: Activity, onClose: () -> Unit): Boolean {
        val prefs = Prefs(activity.applicationContext)
        if (QualityHub.telemetry == null || prefs.qualityNoticeShown || !prefs.onboardingCompleted) return false
        val dialog = MirzaDialog.show(
            activity,
            tr("موافقت شما", "Your agreement"),
            tr(
                "آیا موافقت می‌کنید برای افزایش دقت و کیفیت کیبورد میرزا، داده‌های استفاده و خطاهای میرزا به‌صورت ناشناس به سرور ارسال شود؟",
                "Do you agree that, to improve the accuracy and quality of the Mirza keyboard, Mirza's usage data and errors are sent anonymously to the server?",
            ),
            listOf(
                DialogButton(tr("نه", "No")) {
                    QualityHub.setConsent(activity, false)
                    QualityHub.setDetailConsent(activity, false)
                    prefs.qualityNoticeShown = true
                },
                DialogButton(tr("بله، موافقم", "Yes, I agree"), DialogButton.Style.PRIMARY) {
                    QualityHub.setConsent(activity, true)
                    QualityHub.setDetailConsent(activity, true) // also marks the question as answered
                },
            ),
            cancelable = false, // back or a tap outside is not an answer (review of 1.2.6)
        )
        dialog.setOnDismissListener { activity.window.decorView.post { onClose() } }
        return true
    }
}

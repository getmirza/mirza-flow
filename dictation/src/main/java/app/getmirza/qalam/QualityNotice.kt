package app.getmirza.qalam

import android.app.Activity

/** Existing installations get a fresh choice. Legacy detail consent does not grant aggregate v3 consent. */
object QualityNotice {
    /** True when the notice was shown ([onClose] runs after it is dismissed); false when there is nothing to show. */
    fun showOnce(activity: Activity, onClose: () -> Unit): Boolean {
        val prefs = Prefs(activity.applicationContext)
        if (QualityHub.telemetry == null || prefs.qualityNoticeShown || !prefs.onboardingCompleted) return false
        val dialog = MirzaDialog.show(
            activity,
            tr("موافقت شما", "Your agreement"),
            tr(TraceConsentText.BODY_FA, TraceConsentText.BODY_EN),
            listOf(
                DialogButton(tr("نه", "No")) {
                    QualityHub.setConsent(activity, false)
                    prefs.qualityNoticeShown = true
                },
                DialogButton(tr("بله، موافقم", "Yes, I agree"), DialogButton.Style.PRIMARY) {
                    QualityHub.setConsent(activity, true)
                    prefs.qualityNoticeShown = true
                },
            ),
            cancelable = false, // back or a tap outside is not an answer (review of 1.2.6)
        )
        dialog.setOnDismissListener { activity.window.decorView.post { onClose() } }
        return true
    }
}

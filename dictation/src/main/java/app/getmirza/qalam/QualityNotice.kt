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
        prefs.qualityNoticeShown = true
        val dialog = MirzaDialog.show(
            activity,
            tr("برای بهتر شدن کیبورد", "To make the keyboard better"),
            tr(
                "دو مورد روشن است: «آمار کیفیت تایپ» (شمار و زمان تایپ، نه حرف‌ها) و «ردیابی دقیق تایپ» (محل لمس کلیدها و عبارت‌های کوتاهی که اصلاح می‌کنید، بی‌نام). هرگز در کادر رمز، ایمیل و شماره ثبت نمی‌شود. هر وقت خواستید از «حریم خصوصی» خاموش می‌شود.",
                "Two things are on: «Typing quality stats» (counts and times, not your letters) and «Detailed typing trace» (where keys are touched and the short phrases you correct, anonymously). Never recorded in password, email or phone fields. You can turn them off any time under Privacy.",
            ),
            listOf(
                DialogButton(tr("خاموش کن", "Turn off")) {
                    QualityHub.setConsent(activity, false)
                    QualityHub.setDetailConsent(activity, false)
                },
                DialogButton(tr("باشه", "OK"), DialogButton.Style.PRIMARY) {},
            ),
        )
        dialog.setOnDismissListener { activity.window.decorView.post { onClose() } }
        return true
    }
}

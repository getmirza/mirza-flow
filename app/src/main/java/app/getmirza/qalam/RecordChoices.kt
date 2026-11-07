package app.getmirza.qalam

import android.content.Context

/**
 * tr("چه چیزی ضبط شود؟", "What to record?"): the sheet that opens when the record button is held.
 * Three kinds of recording; the caller says what each one starts.
 */
object RecordChoices {
    fun show(context: Context, onInPerson: () -> Unit, onOnline: () -> Unit, onCall: () -> Unit) {
        MirzaSheet.show(
            context,
            tr("چه چیزی ضبط شود؟", "What to record?"),
            listOf(
                SheetItem(Icon.USERS, tr("جلسهٔ حضوری", "In-person meeting"), tr("میکروفون گوشی", "The phone's microphone"), action = onInPerson),
                SheetItem(Icon.LAPTOP, tr("صدای ویدیو", "Video audio"), tr("یوتیوب، وبینار یا هر برنامه‌ای که صدا پخش می‌کند، همراه میکروفون", "YouTube, a webinar or any app that plays sound, with the microphone"), action = onOnline),
                // Internet and phone calls: Android never gives an app the other side (owner dropped it, 5 Nov;
                // docs/MEETING_RECORDING_FINDINGS_2026-11.md), so this is said before it is chosen.
                SheetItem(Icon.PHONE, tr("تماس یا جلسهٔ آنلاین", "Call or online meeting"), tr("فقط صدای خود شما؛ اندروید صدای طرف مقابل را به برنامه‌ها نمی‌دهد", "Only your own voice; Android doesn't give apps the other side's voice"), action = onCall),
            ),
        )
    }
}

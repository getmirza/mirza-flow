package app.getmirza.qalam

import android.content.Context

/**
 * tr("چه چیزی ضبط شود؟", "What to record?"): the sheet that opens when the record button is held.
 * Two kinds of recording; the caller says what each one starts.
 */
object RecordChoices {
    fun show(context: Context, onInPerson: () -> Unit, onOnline: () -> Unit) {
        MirzaSheet.show(
            context,
            tr("چه چیزی ضبط شود؟", "What to record?"),
            listOf(
                SheetItem(Icon.USERS, tr("جلسه‌ی حضوری", "In-person meeting"), tr("میکروفون گوشی", "The phone's microphone"), action = onInPerson),
                SheetItem(Icon.LAPTOP, tr("صدای ویدیو", "Video audio"), tr("یوتیوب، وبینار یا هر برنامه‌ای که صدا پخش می‌کند، همراه میکروفون", "YouTube, a webinar or any app that plays sound, with the microphone"), action = onOnline),
                // No «تماس یا جلسهٔ آنلاین»: Android never gives an app the other side of a call, so it cannot be
                // recorded (owner, 18 Nov: take it out of the menu; docs/MEETING_RECORDING_FINDINGS_2026-11.md).
            ),
        )
    }
}

package app.getmirza.qalam

import android.content.Context

/**
 * "چه چیزی ضبط شود؟": the sheet that opens when the record button is held.
 * Three kinds of recording; the caller says what each one starts.
 */
object RecordChoices {
    fun show(context: Context, onInPerson: () -> Unit, onOnline: () -> Unit, onCall: () -> Unit) {
        MirzaSheet.show(
            context,
            "چه چیزی ضبط شود؟",
            listOf(
                SheetItem(Icon.USERS, "جلسهٔ حضوری", "میکروفون گوشی", action = onInPerson),
                SheetItem(Icon.LAPTOP, "صدای ویدیو", "یوتیوب، وبینار یا هر برنامه‌ای که صدا پخش می‌کند، همراه میکروفون", action = onOnline),
                // Internet and phone calls: Android never gives an app the other side (owner dropped it, 5 Nov;
                // docs/MEETING_RECORDING_FINDINGS_2026-11.md), so this is said before it is chosen.
                SheetItem(Icon.PHONE, "تماس یا جلسهٔ آنلاین", "فقط صدای خود شما؛ اندروید صدای طرف مقابل را به برنامه‌ها نمی‌دهد", action = onCall),
            ),
        )
    }
}

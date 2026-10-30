package app.getmirza.qalam

import android.content.Context

/**
 * "چه چیزی ضبط شود؟": the sheet that opens on a long press of the red button.
 * Three kinds of recording; the Activity says what each one starts.
 */
object RecordChoices {
    fun show(context: Context, onInPerson: () -> Unit, onOnline: () -> Unit, onCall: () -> Unit) {
        MirzaSheet.show(
            context,
            "چه چیزی ضبط شود؟",
            listOf(
                SheetItem(Icon.USERS, "جلسهٔ حضوری", "میکروفون گوشی", action = onInPerson),
                SheetItem(Icon.LAPTOP, "جلسهٔ آنلاین", "میت، بله، اسکای‌روم · صدای گوشی و میکروفون", action = onOnline),
                SheetItem(Icon.PHONE, "تماس تلفنی", "صدای تماس و میکروفون", action = onCall),
            ),
        )
    }
}

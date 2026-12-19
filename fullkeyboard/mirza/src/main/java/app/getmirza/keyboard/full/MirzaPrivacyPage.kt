package app.getmirza.keyboard.full

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import app.getmirza.qalam.ConsentCheckRow
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.QualityHub
import app.getmirza.qalam.SettingsSection
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.TraceConsentText
import app.getmirza.qalam.card
import app.getmirza.qalam.cardParams
import app.getmirza.qalam.dp
import app.getmirza.qalam.pressable
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr

/**
 * «حریم خصوصی» in the keyboard's settings (spec ا۱, ا۲, ا۳, ا۶; WP C2, C2b): what private mode does, «چه چیزی کجا
 * می‌رود» with an «داخل گوشی» / «با سرور» mark on each line (ب۷), the usage-report switch, and, in a build that shows
 * word reports, their switch and «درخواست پاک شدن داده‌هایم».
 */
object MirzaPrivacyPage {
    val TITLE get() = tr("حریم خصوصی", "Privacy")
    val USAGE get() = tr("گزارش استفاده", "Usage reports")
    val CONTACTS get() = tr("نام مخاطبین در پیشنهادها", "Contact names in suggestions")
    val QUALITY get() = tr("آمار کیفیت تایپ و دیکته", "Typing and dictation quality counts")
    val WORDS get() = tr("فرستادن واژه‌ها برای بهتر شدن کیبورد", "Send words to improve the keyboard")
    val DELETE get() = tr("درخواست پاک شدن داده‌هایم", "Ask to delete my data")
    val POLICY get() = tr("متن کامل سیاست حریم خصوصی", "Full privacy policy")

    /** The page, and under it «لحن‌یاد» (K3, spec ص۹): what the keyboard learns of the person's tone is a trust setting. */
    fun section(activity: Activity) = SettingsSection(
        TITLE, tr("حالت خصوصی، آنچه از گوشی بیرون می‌رود و یادگیری لحن شما", "Private mode, what leaves the phone, learning your tone"),
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(page(activity), activity.cardParams())
            addView(MirzaTonePage.card(activity))
        },
        icon = app.getmirza.qalam.Icon.SHIELD,
        group = SettingsSection.Group.HELP,
    )

    private fun page(activity: Activity): View = activity.card {
        addView(header(activity, tr("حالت خصوصی", "Private mode")))
        addView(activity.text(MirzaPrivacy.PRIVATE_NOTE, MirzaTokens.Type.body2, MirzaTokens.textSecondary))

        addView(header(activity, tr("چه چیزی کجا می‌رود", "What goes where")))
        for (line in MirzaPrivacy.lines(MirzaWordReports.shown)) addView(line(activity, line))

        addView(header(activity, tr("انتخاب شما", "Your choices")))
        addView(ToggleRow(activity, USAGE, tr("فقط شمار و زمان، هرگز متن شما", "Counts and timings only, never your text")).apply {
            isChecked = MirzaPrivacy.usageOn
            onChange = { MirzaPrivacy.setUsage(activity, it) }
        })
        // Contact names as suggestions: opt-in, store builds only (the site build never declares the permission; owner, 19 Dec 2026).
        if (MirzaContactsAccess.available) {
            addView(ToggleRow(activity, CONTACTS, tr("نام‌های مخاطبین در پیشنهادها و سوایپ می‌آیند؛ فقط روی گوشی خوانده می‌شوند و جایی فرستاده نمی‌شوند.", "Names from your contacts appear in suggestions and swipe; read on the phone only, never sent anywhere.")).apply {
                isChecked = MirzaContactsAccess.isOn(activity)
                onChange = { on ->
                    // On without the permission opens the explanation; its answer sets the switch (shown again on return).
                    if (on && !MirzaContactsAccess.isGranted(activity)) {
                        isChecked = false
                        activity.startActivity(MirzaContactsAccessActivity.intent(activity))
                    } else MirzaContactsAccess.setOn(activity, on)
                }
                viewTreeObserver.addOnWindowFocusChangeListener { focused -> if (focused) isChecked = MirzaContactsAccess.isOn(activity) }
                // The page is built once and stays alive while the person answers Android's question or its settings page, and window focus is not reliably reported back (owner, 19 Dec 2026: the switch stayed off until he left the app and came back). So the switch is re-read on every frame drawn; a no-op when it already matches.
                viewTreeObserver.addOnPreDrawListener { isChecked = MirzaContactsAccess.isOn(activity); true }
            })
        }
        // Keyboard quality counts (keyboard/QUALITY_TELEMETRY.md): shown only in a build with the flag on, on by default (owner, 19 Dec 2026).
        if (app.getmirza.keyboard.BuildConfig.QUALITY_TELEMETRY) {
            addView(ToggleRow(activity, QUALITY, tr("شمار و زمان تایپ و دیکته، و ترتیب کلی کارها (نوشتن، فاصله، پاک کردن، دیکته) با فاصله‌ی زمانی تقریبی؛ هرگز حرف‌ها و متن شما؛ هرگز در کادر رمز. خاموش کنید تا داده‌ی فرستاده‌نشده پاک شود.", "Counts and times of typing and dictation, and the rough order of actions (typing, space, delete, dictation) with approximate gaps; never your letters or text; never in password fields. Turning it off deletes unsent data.")).apply {
                isChecked = QualityHub.consentOn(activity)
                onChange = { QualityHub.setConsent(activity, it) }
            })
            // The detailed trace (docs/KEYBOARD_TRACE_V2_2026-12.md): its own box, default off, with the whole text above it.
            addView(header(activity, tr(TraceConsentText.TITLE_FA, TraceConsentText.TITLE_EN)))
            addView(ConsentCheckRow(activity, tr(TraceConsentText.CHECK_FA, TraceConsentText.CHECK_EN), tr(TraceConsentText.BODY_FA, TraceConsentText.BODY_EN)).apply {
                isChecked = QualityHub.detailConsentOn(activity)
                onChange = { QualityHub.setDetailConsent(activity, it) }
            })
        }
        if (MirzaWordReports.shown) {
            addView(ToggleRow(activity, WORDS, tr("واژه‌ی تایپ‌شده، پیشنهاد کیبورد و انتخاب شما؛ نه متن کامل", "Typed word, suggestion and your choice; never full text")).apply {
                isChecked = MirzaWordReports.isOn(activity)
                // On opens the disclosure; only its «موافقم» turns reports on (C2 review 1, finding 5).
                onChange = { on ->
                    if (on) isChecked = false
                    MirzaWordReports.switchTapped(activity, on)
                }
                // Back from the disclosure: the switch shows the answer given there.
                viewTreeObserver.addOnWindowFocusChangeListener { focused -> if (focused) isChecked = MirzaWordReports.isOn(activity) }
            })
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = activity.dp(56)
                isClickable = true
                background = pressable(activity)
                contentDescription = DELETE
                setOnClickListener {
                    MirzaWordReports.requestDeletion(activity)
                    (parent as? LinearLayout)?.let { list ->
                        (0 until list.childCount).map(list::getChildAt).filterIsInstance<ToggleRow>().firstOrNull { it.contentDescription == WORDS }?.isChecked = false
                    }
                    Toast.makeText(activity, tr("درخواست ثبت شد؛ فرستادن واژه‌ها خاموش شد.", "Request recorded; word sending is off."), Toast.LENGTH_LONG).show()
                }
                addView(activity.text(DELETE, MirzaTokens.Type.body1))
                addView(activity.text(tr("واژه‌هایی که از این گوشی رفته پاک می‌شود", "Words sent from this phone are deleted"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            })
        }
        // The policy's full text (the stores ask for it to be easy to reach); Settings' footer no longer repeats
        // «حریم خصوصی» under this row (owner, 3 Dec).
        addView(activity.textButton(POLICY) {
            runCatching { activity.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(app.getmirza.keyboard.AccountActivity.PRIVACY_URL))) }
        }.apply { setTextColor(MirzaTokens.Accent.primary); gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(8) })
    }

    private fun line(activity: Activity, line: MirzaPrivacy.Line) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        contentDescription = "${line.what}: ${line.where.label}"
        setPadding(0, activity.dp(6), 0, activity.dp(6))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(activity.text(line.what, MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(activity.text(line.where.label, MirzaTokens.Type.caption, if (line.where == MirzaPrivacy.Where.SERVER) MirzaTokens.Accent.primary else MirzaTokens.textSecondary))
        })
        addView(activity.text(line.note, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
    }

    private fun header(activity: Activity, title: String) = activity.text(title, MirzaTokens.Type.subtitle2).apply {
        setPadding(0, activity.dp(12), 0, activity.dp(4))
    }
}

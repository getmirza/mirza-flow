package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import android.content.Context
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/**
 * Trust (spec ا۱–ا۳, ب۷; WP C2): the rules of private mode, the usage-report switch and the "on the phone" / "with the
 * server" mark, in one place. The page that shows them is [MirzaPrivacyPage].
 */
object MirzaPrivacy {
    /**
     * Fields that turn private mode on whatever the person's switch says (spec ا۱; X3): a password and a one-time code.
     * The engine adds its own two (a password input type and IME_FLAG_NO_PERSONALIZED_LEARNING, which incognito tabs set).
     */
    fun fieldAsksPrivate(kind: FieldKind) = kind == FieldKind.PASSWORD || kind == FieldKind.ONE_TIME_CODE

    /** Usage events (counts and timings, spec ا۳) go only with the person's switch on and never in private mode. */
    fun usageAllowed(switchOn: Boolean, privateMode: Boolean) = switchOn && !privateMode

    /** Where a piece of work runs (spec ب۷). */
    enum class Where(private val fa: String, private val en: String) {
        PHONE("داخل گوشی", "On the phone"), SERVER("با سرور", "With the server");

        val label get() = tr(fa, en)
    }

    /** «مرتب کن» while it runs: the row says the server does it (ب۷). */
    val TIDY_RUNNING get() = tr("در حال مرتب کردن ${Where.SERVER.label}…", "Tidying up ${Where.SERVER.label}…")

    /** One line of «چه چیزی کجا می‌رود» (spec ا۲): what, where, and a short plain note. */
    class Line(what: String, whatEn: String, val where: Where, note: String, noteEn: String = note) {
        val what = tr(what, whatEn)
        val note = tr(note, noteEn)
    }

    /**
     * The lines of the page, in plain Persian; [wordReports]: the word-report line is shown (a build with a server);
     * [misses]: the line of the misses too (a test build, [MirzaWordReports.missesShown]).
     */
    fun lines(wordReports: Boolean, misses: Boolean = false): List<Line> = listOfNotNull(
        Line("تایپ، پیشنهاد واژه و اصلاح خودکار", "Typing, word suggestions and auto-correction", Where.PHONE, "واژه‌هایی که کیبورد یاد می‌گیرد فقط روی همین گوشی می‌ماند.", "Words the keyboard learns stay on this phone only."),
        Line("کلیپ‌بورد", "Clipboard", Where.PHONE, "سابقه فقط روی همین گوشی می‌ماند؛ متن سنجاق‌شده، اگر وارد حساب باشید، به حساب شما می‌رود مگر همگام‌سازی سنجاق‌ها را خاموش کنید. چیزی که در کادر رمز، کد، شماره کارت و شبا، تلفن یا ایمیل، یا در حالت خصوصی کپی شود نگه داشته نمی‌شود.", "The history stays on this phone only; pinned text, if you are signed in, goes to your account unless you turn pin sync off. Anything copied in a password, code, card and IBAN, phone or email field, or in private mode, is not kept."),
        Line("رمز و مشخصاتی که خودتان می‌خواهید نگه داریم", "Passwords and details you ask us to keep", Where.PHONE, "رمزشده روی همین گوشی می‌ماند. اگر وارد حساب باشید، نسخه‌ای که با عبارت بازیابی شما قفل شده و سرور نمی‌تواند بازش کند خودش به حسابتان می‌رود؛ از «رمزها و پشتیبان» خاموشش کنید.", "Kept encrypted on this phone. If you are signed in, a copy locked with your recovery phrase, which the server cannot open, goes to your account by itself; turn it off under \"Passwords and backup\"."),
        // Owner, 22 Dec 2026: the keyboard's settings live on the account ([MirzaSettingsSnapshot] lists what does not).
        Line("تنظیمات کیبورد (وقتی وارد حساب شده‌اید)", "Keyboard settings (when you are signed in)", Where.SERVER, SETTINGS_NOTE),
        Line("گفتن با میکروفون بدون اینترنت", "Speaking with the microphone, offline", Where.PHONE, "صدا از گوشی بیرون نمی‌رود.", "The audio does not leave the phone."),
        Line("گفتن با میکروفون با اینترنت", "Speaking with the microphone, online", Where.SERVER, "صدا برای نوشتن به سرور میرزا می‌رود؛ فقط وقتی خودتان میکروفون را بزنید.", "The audio goes to Mirza's server to be written down; only when you tap the microphone yourself."),
        Line("«مرتب کن»", "\"Tidy\"", Where.SERVER, "متن همین کادر برای مرتب شدن به سرور میرزا می‌رود؛ فقط وقتی خودتان بزنید.", "The text of this field goes to Mirza's server to be tidied; only when you tap it yourself."),
        // V4 review 1: the same words as keyboard/PRIVACY_WORDS_DRAFT.md.
        Line(
            "مرتب کن، لحن، ترجمه، ویراستاری", "Tidy, tone, translate, proofread", Where.SERVER,
            "فقط وقتی خودتان دکمه را بزنید، متن انتخاب‌شده (یا اگر چیزی انتخاب نشده، کل متن کادر) برای بازنویسی به سرور میرزا می‌رود. " +
                "در حالت «فارسی بگو، انگلیسی بنویس» هم متنِ گفته‌شده برای ترجمه به سرور می‌رود. " +
                "نتیجه تا خودتان «بگذار» را نزنید در کادر نوشته نمی‌شود. " +
                "در حالت خصوصی و در کادرهای حساس هیچ‌کدام از این‌ها انجام نمی‌شود.", "Only when you tap the button yourself, the selected text (or, if nothing is selected, the whole field) goes to Mirza's server to be rewritten. In \"Speak Persian, write English\" the spoken text also goes to the server to be translated. The result is not written into the field until you tap \"Insert\". None of this happens in private mode or in sensitive fields."),
        // K3 (spec ص۹): the same words as the «لحن‌یاد» page and keyboard/PRIVACY_WORDS_DRAFT.md.
        Line("شیوه‌ی نوشتن شما در هر برنامه (اگر روشنش کنید)", "Your writing style in each app (if you turn it on)", Where.PHONE, MirzaTone.STORED_NOTE),
        Line("«مثل خودم»", "\"Like me\"", Where.SERVER, MirzaTone.SENT_NOTE),
        Line("گزارش استفاده", "Usage report", Where.SERVER, "فقط شمار و زمان، مثل «چند بار مرتب کن زده شد»؛ هرگز متن شما. می‌توانید خاموشش کنید.", "Only counts and times, such as how often \"Tidy\" was tapped; never your text. You can turn it off."),
        Line("گزارش خطا", "Error report", Where.SERVER, "وقتی برنامه از کار بیفتد، بدون متن شما؛ ایمیل و شماره در آن پوشانده می‌شود.", "When the app crashes, without your text; email addresses and numbers are masked in it."),
        if (wordReports) Line("واژه‌ها برای بهتر شدن کیبورد", "Words to improve the keyboard", Where.SERVER, "واژه‌ی تایپ‌شده، پیشنهاد کیبورد و انتخاب شما؛ نه متن کامل. روشن است و همین‌جا خاموش می‌شود.", "The typed word, the keyboard's suggestion and your choice; not the full text. It is on, and you can turn it off right here.") else null,
        // Owner, 1 Jan 2027: the same items as the misses notice ([MirzaWordReports.MISS_BODY]).
        if (misses) Line("جاهایی که کیبورد کمک نکرد", "Where the keyboard did not help", Where.SERVER, "فقط اگر خودتان موافقت کرده باشید: واژه‌ای که پیشنهاد نشد یا دیر پیشنهاد شد، واژه‌ای که با کشیدن انگشت اشتباه نوشته شد همراه مسیر انگشت، و تکه‌ای از متن دیکته که با کلیدها عوضش کردید (می‌تواند چند جمله باشد). همراه آن واژه‌های نوار پیشنهاد، و اگر دیکته چیزی ننوشت، آنچه خودتان به جایش نوشتید (تا ۲۰۰ حرف). بدون نام و شماره، به سرور میرزا، حداکثر ۹۰ روز. همین‌جا خاموش می‌شود.", "Only if you agreed: a word that was not offered or was offered late, a word a swipe wrote wrong with the finger's path, and a stretch of dictated text you changed with the keys (it can be several sentences). With them go the suggestion bar's words and, if dictation wrote nothing, what you typed in its place (up to 200 characters). Without name or number, to Mirza's server, for at most 90 days. You can turn it off right here.") else null,
    )

    /** The same words as keyboard/PRIVACY_WORDS_DRAFT.md. */
    val SETTINGS_NOTE get() = tr("چیدمان، اندازه‌ها، کلیدهای روشن و خاموش و زبان‌های کیبورد روی حساب شما نگه داشته می‌شود تا روی گوشی تازه هم همان باشد. " +
        "متن شما، واژه‌هایی که کیبورد یاد گرفته و کلیپ‌بورد در آن نیست.", "Layout, sizes, on and off keys and keyboard languages are kept on your account so a new phone is the same. Your text, the words the keyboard has learned and the clipboard are not in it.")

    /** What private mode does, for the page. */
    val PRIVATE_NOTE get() = tr("در حالت خصوصی کیبورد چیزی یاد نمی‌گیرد، کلیپ‌بورد چیزی نگه نمی‌دارد و چیزی به سرور نمی‌رود، " +
        "مگر خودتان میکروفون با اینترنت را بزنید. در کادر رمز و کد یک‌بارمصرف و در زبانه‌های ناشناس مرورگر، حالت خصوصی خودش روشن است.", "In private mode the keyboard learns nothing, the clipboard keeps nothing and nothing goes to the server, unless you tap the online microphone yourself. In password and one-time code fields and in the browser's incognito tabs, private mode turns on by itself.")

    // ---- The usage-report switch (spec ا۳) ----

    private const val PREF_USAGE = "mirza_usage_reports"

    /**
     * Read once at start and on change: the usage gate runs often and must not touch disk. Off until it is read: before
     * the first unlock after a restart the setting cannot be read, and nothing is sent on a guess (C2 review 2, finding 7).
     */
    @Volatile var usageOn = false
        private set

    /** Reads the switch now, or right after the first unlock when the phone is still locked after a restart. */
    fun loadUsage(context: Context) {
        val appContext = context.applicationContext
        DirectBoot.whenUnlocked(appContext) { usageOn = DirectBootAwareSharedPreferences.create(appContext).getBoolean(PREF_USAGE, true) }
    }

    fun setUsage(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF_USAGE, on).apply()
        usageOn = on
    }

    /** Puts the gate in front of every usage event of this app (the shared [Monitoring] asks it before each send). */
    fun installUsageGate() {
        Monitoring.usageAllowed = { usageAllowed(usageOn, MirzaUpdates.keyboardPrivate) }
    }
}

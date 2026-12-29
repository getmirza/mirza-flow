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
    enum class Where(private val fa: String) {
        PHONE("داخل گوشی"), SERVER("با سرور");

        val label get() = tr(fa)
    }

    /** «مرتب کن» while it runs: the row says the server does it (ب۷). */
    val TIDY_RUNNING get() = tr("در حال مرتب کردن ${Where.SERVER.label}…")

    /** One line of «چه چیزی کجا می‌رود» (spec ا۲): what, where, and a short plain note. */
    class Line(what: String, val where: Where, note: String) {
        val what = tr(what)
        val note = tr(note)
    }

    /** The lines of the page, in plain Persian; [wordReports]: the word-report line is shown (a build with a server). */
    fun lines(wordReports: Boolean): List<Line> = listOfNotNull(
        Line("تایپ، پیشنهاد واژه و اصلاح خودکار", Where.PHONE, "واژه‌هایی که کیبورد یاد می‌گیرد فقط روی همین گوشی می‌ماند."),
        Line("کلیپ‌بورد", Where.PHONE, "سابقه فقط روی همین گوشی می‌ماند؛ متن سنجاق‌شده، اگر وارد حساب باشید، به حساب شما می‌رود مگر همگام‌سازی سنجاق‌ها را خاموش کنید. چیزی که در کادر رمز، کد، شماره کارت و شبا، تلفن یا ایمیل، یا در حالت خصوصی کپی شود نگه داشته نمی‌شود."),
        Line("رمز و مشخصاتی که خودتان می‌خواهید نگه داریم", Where.PHONE, "رمزشده روی همین گوشی می‌ماند. اگر وارد حساب باشید، نسخه‌ای که با عبارت بازیابی شما قفل شده و سرور نمی‌تواند بازش کند خودش به حسابتان می‌رود؛ از «رمزها و پشتیبان» خاموشش کنید."),
        // Owner, 22 Dec 2026: the keyboard's settings live on the account ([MirzaSettingsSnapshot] lists what does not).
        Line("تنظیمات کیبورد (وقتی وارد حساب شده‌اید)", Where.SERVER, SETTINGS_NOTE),
        Line("گفتن با میکروفون بدون اینترنت", Where.PHONE, "صدا از گوشی بیرون نمی‌رود."),
        Line("گفتن با میکروفون با اینترنت", Where.SERVER, "صدا برای نوشتن به سرور میرزا می‌رود؛ فقط وقتی خودتان میکروفون را بزنید."),
        Line("«مرتب کن»", Where.SERVER, "متن همین کادر برای مرتب شدن به سرور میرزا می‌رود؛ فقط وقتی خودتان بزنید."),
        // V4 review 1: the same words as keyboard/PRIVACY_WORDS_DRAFT.md.
        Line(
            "مرتب کن، لحن، ترجمه، ویراستاری", Where.SERVER,
            "فقط وقتی خودتان دکمه را بزنید، متن انتخاب‌شده (یا اگر چیزی انتخاب نشده، کل متن کادر) برای بازنویسی به سرور میرزا می‌رود. " +
                "در حالت «فارسی بگو، انگلیسی بنویس» هم متنِ گفته‌شده برای ترجمه به سرور می‌رود. " +
                "نتیجه تا خودتان «بگذار» را نزنید در کادر نوشته نمی‌شود. " +
                "در حالت خصوصی و در کادرهای حساس هیچ‌کدام از این‌ها انجام نمی‌شود.",
        ),
        // K3 (spec ص۹): the same words as the «لحن‌یاد» page and keyboard/PRIVACY_WORDS_DRAFT.md.
        Line("شیوه‌ی نوشتن شما در هر برنامه (اگر روشنش کنید)", Where.PHONE, MirzaTone.STORED_NOTE),
        Line("«مثل خودم»", Where.SERVER, MirzaTone.SENT_NOTE),
        Line("گزارش استفاده", Where.SERVER, "فقط شمار و زمان، مثل «چند بار مرتب کن زده شد»؛ هرگز متن شما. می‌توانید خاموشش کنید."),
        Line("گزارش خطا", Where.SERVER, "وقتی برنامه از کار بیفتد، بدون متن شما؛ ایمیل و شماره در آن پوشانده می‌شود."),
        if (wordReports) Line("واژه‌ها برای بهتر شدن کیبورد", Where.SERVER, "واژه‌ی تایپ‌شده، پیشنهاد کیبورد و انتخاب شما؛ نه متن کامل. روشن است و همین‌جا خاموش می‌شود.") else null,
    )

    /** The same words as keyboard/PRIVACY_WORDS_DRAFT.md. */
    val SETTINGS_NOTE get() = tr("چیدمان، اندازه‌ها، کلیدهای روشن و خاموش و زبان‌های کیبورد روی حساب شما نگه داشته می‌شود تا روی گوشی تازه هم همان باشد. " +
        "متن شما، واژه‌هایی که کیبورد یاد گرفته و کلیپ‌بورد در آن نیست.")

    /** What private mode does, for the page. */
    val PRIVATE_NOTE get() = tr("در حالت خصوصی کیبورد چیزی یاد نمی‌گیرد، کلیپ‌بورد چیزی نگه نمی‌دارد و چیزی به سرور نمی‌رود، " +
        "مگر خودتان میکروفون با اینترنت را بزنید. در کادر رمز و کد یک‌بارمصرف و در زبانه‌های ناشناس مرورگر، حالت خصوصی خودش روشن است.")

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

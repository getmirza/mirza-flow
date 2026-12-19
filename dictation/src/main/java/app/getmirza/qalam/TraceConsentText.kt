package app.getmirza.qalam

/**
 * The words of the detailed-trace box in the keyboard's privacy text (docs/KEYBOARD_TRACE_V2_2026-12.md). The box is
 * default off; the text says what is collected, what is not, and that it is optional. Kept apart from the view so a
 * test can read it. Persian uses «ه‌ی» (half-space), never the hamza form.
 */
object TraceConsentText {
    const val TITLE_FA = "ردیابی دقیق تایپ (اختیاری)"
    const val TITLE_EN = "Detailed typing trace (optional)"

    const val CHECK_FA = "موافقم، ردیابی دقیق تایپ من بی‌نام فرستاده شود"
    const val CHECK_EN = "I agree: send my detailed typing trace, anonymously"

    const val BODY_FA =
        "این کار اختیاری است و از اول روشن است؛ علامتش را بردارید تا چیزی ثبت یا فرستاده نشود. تا وقتی علامت دارد، کیبورد این‌ها را بی‌نام می‌فرستد " +
            "تا بفهمیم کجا کار با کیبورد به شما سخت می‌گذرد. " +
            "۱) تایپ: هر کلیدی که زده‌اید و انگشت‌تان چند درصد از وسط آن دور بوده، کجا مجبور شده‌اید چند بار کلید بزنید، " +
            "و عبارت‌های کوتاهی که اشتباه نوشته‌اید، پاک کرده‌اید و دوباره نوشته‌اید، همراه با متن همان عبارت. " +
            "رقم‌ها با علامت # عوض می‌شوند و نشانی ایمیل، پیوند، شماره‌ی تلفن و هر چیز شبیه رمز یا شماره‌ی حساب هرگز فرستاده نمی‌شود. " +
            "۲) گوشی: سازنده و مدل، نسخه‌ی اندروید، اندازه‌ی صفحه، زبان گوشی و نسخه‌ی این کیبورد. " +
            "۳) تنظیم‌های همین کیبورد: چیدمان، پوسته، شکل رقم‌ها، اندازه‌ی کلیدها، لرزش و صدا، روشن بودن مدل آفلاین و زبان‌های فعال. " +
            "۴) کیبوردهای دیگری که روی گوشی‌تان فعال است (فقط نام بسته‌ی برنامه‌شان). " +
            "۵) برنامه‌ای که در آن می‌نویسید: برای برنامه‌های شناخته‌شده (مثل تلگرام، بله، ایتا، واتساپ، پیامک، مرورگر، یادداشت) " +
            "نوع و نام بسته‌ی برنامه، و برای هر برنامه‌ی دیگر فقط «دیگر» بدون نام. " +
            "۶) کارهایی که روی صفحه‌های خود کیبورد می‌کنید (اموجی، تغییر زبان، کلیپ‌بورد، دیکته، تنظیمات، بستن کیبورد) فقط به‌صورت " +
            "نام کار و ثانیه، مثل «اموجی باز شد»، بدون هیچ محتوا، تا بفهمیم کجا گیر می‌کنید. " +
            "فهرست ترتیب‌دار همه‌ی کلیدهایی که زده‌اید و بقیه‌ی متن شما فرستاده نمی‌شود. شناسه‌ی گوشی و شناسه‌ی تبلیغاتی " +
            "هرگز فرستاده نمی‌شود. برای فرستادن، کیبورد با حساب شما وارد می‌شود تا سرور فقط درخواست‌های معتبر را بپذیرد؛ " +
            "حساب و نشانی اینترنتی شما در داده‌ی ثبت‌شده نمی‌ماند. " +
            "در کادر رمز، ایمیل، نشانی اینترنتی، عدد، جست‌وجو، کادرهای حساس و حالت خصوصی هیچ چیز ثبت نمی‌شود. " +
            "داده با یک شناسه‌ی تصادفی می‌رود که به حساب یا گوشی شما وصل نیست و هر ۳۰ روز عوض می‌شود. با برداشتن علامت، " +
            "داده‌ی فرستاده‌نشده و آن شناسه پاک می‌شود."

    const val BODY_EN =
        "This is optional and is on from the start; untick the box and nothing is recorded or sent. While it is ticked, the keyboard sends the " +
            "following anonymously so we can see where the keyboard is hard to use for you. " +
            "1) Typing: each key you pressed and how far from its centre your finger landed, where you had to press extra " +
            "keys, and short phrases you typed wrongly, deleted and typed again, with the text of that phrase. Digits are " +
            "replaced by #, and e-mail addresses, links, phone numbers and anything that looks like a password or account " +
            "number are never sent. " +
            "2) Your phone: maker and model, Android version, screen size, phone language and this keyboard's version. " +
            "3) This keyboard's settings: layout, theme, digit shape, key sizes, vibration and sound, whether the offline " +
            "model is on, and the languages that are on. " +
            "4) Other keyboards enabled on your phone (only their app package names). " +
            "5) The app you type in: for well-known apps (such as Telegram, Bale, Eitaa, WhatsApp, messages, browsers, notes) " +
            "the kind and package name, and for any other app only \"other\", with no name. " +
            "6) What you do on the keyboard's own screens (emoji, language switch, clipboard, dictation, settings, closing " +
            "the keyboard) as the name of the action and the second it happened, such as \"emoji opened\", with no content, " +
            "so we can see where you get stuck. " +
            "An ordered list of all the keys you pressed, and the rest of your text, is not sent. Your phone id and advertising " +
            "id are never sent. To send, the keyboard signs in with your account so the server accepts only valid requests; " +
            "your account and IP address are not kept in the recorded data. Nothing is recorded in password, e-mail, web address, number or " +
            "search fields, in sensitive fields, or in private mode. The data goes with a random id that is not tied to your " +
            "account or phone and changes every 30 days. Unticking the box deletes unsent data and that id."
}

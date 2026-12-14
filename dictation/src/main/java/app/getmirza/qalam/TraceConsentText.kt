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
        "این کار اختیاری است و تا علامت نزنید چیزی ثبت یا فرستاده نمی‌شود. با علامت زدن، کیبرد این‌ها را بی‌نام می‌فرستد " +
            "تا بفهمیم تایپ کجا به شما سخت می‌گذرد: هر کلیدی که زده‌اید و انگشت‌تان چند درصد از وسط آن دور بوده، " +
            "کجا مجبور شده‌اید چند بار کلید بزنید، و عبارت‌های کوتاهی که اشتباه نوشته‌اید، پاک کرده‌اید و دوباره نوشته‌اید، " +
            "همراه با متن همان عبارت. رقم‌ها با علامت # عوض می‌شوند و نشانی ایمیل، پیوند، شماره‌ی تلفن و هر چیز شبیه رمز یا " +
            "شماره‌ی حساب هرگز فرستاده نمی‌شود. فهرست ترتیب‌دار همه‌ی کلیدهایی که زده‌اید و بقیه‌ی متن شما فرستاده نمی‌شود. " +
            "در کادر رمز، ایمیل، نشانی اینترنتی، عدد، جست‌وجو، کادرهای حساس و حالت خصوصی هیچ چیز ثبت نمی‌شود. " +
            "داده با یک شناسه‌ی تصادفی می‌رود که به حساب یا گوشی شما وصل نیست. با برداشتن علامت، داده‌ی فرستاده‌نشده " +
            "و آن شناسه پاک می‌شود."

    const val BODY_EN =
        "This is optional, and nothing is recorded or sent until you tick the box. When ticked, the keyboard sends the " +
            "following anonymously so we can see where typing is hard for you: each key you pressed and how far from its " +
            "centre your finger landed, where you had to press extra keys, and short phrases you typed wrongly, deleted and " +
            "typed again, with the text of that phrase. Digits are replaced by #, and e-mail addresses, links, phone numbers " +
            "and anything that looks like a password or account number are never sent. An ordered list of all the keys you " +
            "pressed, and the rest of your text, is not sent. Nothing is recorded in password, e-mail, web address, number or " +
            "search fields, in sensitive fields, or in private mode. The data goes with a random id that is not tied to your " +
            "account or phone. Unticking the box deletes unsent data and that id."
}

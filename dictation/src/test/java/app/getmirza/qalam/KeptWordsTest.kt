package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 review 1, finding 1: an answer cut by the server's token limit loses the end, and a share of the words alone lets
 * a cut at 61% or more through. The end of the text and every fifth of it must still be in the answer.
 */
class KeptWordsTest {
    /** Five spoken paragraphs, 114 words, with fillers and no punctuation, as the recogniser gives them. */
    private val said = listOf(
        "خب سلام مهندس وقت بخیر یعنی می خواستم دربارهٔ جلسهٔ دیروز با تیم فروش یک گزارش کوتاه بدم که شما هم در جریان باشید",
        "اِ اول اینکه مشتری اصفهانی قرارداد سالانه رو امضا کرد و چیز پیش پرداخت رو هم همین هفته به حساب شرکت واریز می کنه",
        "خب دوم اینکه انبار تبریز هنوز بارنامه های ماه قبل رو نفرستاده و یعنی حسابداری نمی تونه صورت وضعیت پاییز رو ببنده",
        "سوم اینکه برای نمایشگاه بهمن غرفهٔ بزرگتر گرفتیم اِ ولی هزینهٔ طراحی و چاپ بروشور هنوز از مدیر مالی تایید نگرفته",
        "خب در آخر هم چیز لطفا تا پنجشنبه نظرتون رو دربارهٔ استخدام دو کارشناس پشتیبانی جدید برای شیفت شب بهم خبر بدید ممنون",
    )

    /** The same after a normal cleanup: fillers gone, half-spaces joined, punctuation and spelling fixed. */
    private val tidy = listOf(
        "سلام مهندس، وقت بخیر. می‌خواستم دربارهٔ جلسهٔ دیروز با تیم فروش یک گزارش کوتاه بدم که شما هم در جریان باشید.",
        "اول اینکه مشتری اصفهانی قرارداد سالانه رو امضا کرد و پیش‌پرداخت رو هم همین هفته به حساب شرکت واریز می‌کنه.",
        "دوم اینکه انبار تبریز هنوز بارنامه‌های ماه قبل رو نفرستاده و حسابداری نمی‌تونه صورت‌وضعیت پاییز رو ببنده.",
        "سوم اینکه برای نمایشگاه بهمن غرفهٔ بزرگ‌تر گرفتیم، ولی هزینهٔ طراحی و چاپ بروشور هنوز از مدیر مالی تأیید نگرفته.",
        "در آخر هم لطفاً تا پنجشنبه نظرتون رو دربارهٔ استخدام دو کارشناس پشتیبانی جدید برای شیفت شب بهم خبر بدید. ممنون.",
    )
    private val raw = said.joinToString(" ")
    private val cleaned = tidy.joinToString(" ")

    private fun firstShare(share: Double): String = cleaned.split(" ").let { it.take((it.size * share).toInt()).joinToString(" ") }

    @Test
    fun `a normal cleanup that removes fillers and fixes punctuation is kept`() {
        assertTrue(KeptWords.enough(raw, cleaned))
    }

    @Test
    fun `an answer cut at 65 percent is not enough`() {
        assertFalse(KeptWords.enough(raw, firstShare(0.65)))
    }

    @Test
    fun `an answer cut at 90 percent is not enough`() {
        assertFalse(KeptWords.enough(raw, firstShare(0.90)))
    }

    @Test
    fun `an answer without a middle paragraph is not enough`() {
        assertFalse(KeptWords.enough(raw, (tidy.take(2) + tidy.drop(3)).joinToString(" ")))
    }

    @Test
    fun `an answer without the middle quarter of the words is not enough`() {
        val words = cleaned.split(" ")
        val gone = words.size * 3 / 8 until words.size * 5 / 8
        assertFalse(KeptWords.enough(raw, words.filterIndexed { i, _ -> i !in gone }.joinToString(" ")))
    }

    @Test
    fun `an answer that ends with other words than the person's is not enough`() {
        val other = "و در ادامه نیز موارد دیگری مطرح شد که بعداً به آن‌ها پرداخته خواهد شد و نتیجه اعلام می‌شود."
        assertFalse(KeptWords.enough(raw, (tidy.take(4) + other).joinToString(" ")))
    }

    @Test
    fun `the raw text itself, and digits or letters written the other way, are kept`() {
        assertTrue(KeptWords.enough(raw, raw))
        val spoken = (1..30).joinToString(" ") { "علي شماره $it را گرفت" }
        val written = (1..30).joinToString(" ") { "علی شماره " + it.toString().map { d -> '۰' + (d - '0') }.joinToString("") + " را گرفت." }
        assertTrue(KeptWords.enough(spoken, written))
    }

    @Test
    fun `a text that ends on one word said many times is kept, and its cut is not`() {
        val end = " سلام".repeat(700)
        assertTrue(KeptWords.enough("علي می خوام فردا بیام$end", "علی می‌خوام فردا بیام.$end"))
        assertFalse(KeptWords.enough("علي می خوام فردا بیام$end پایان حرف من همین بود", "علی می‌خوام فردا بیام.$end"))
    }

    @Test
    fun `under twenty words - an answer with under half of the words is not enough`() {
        val short = "فردا ساعت ده صبح جلسه داریم لطفا همه سر وقت بیایید و گزارش هفتگی را هم بیاورید"
        assertTrue(KeptWords.count(short) in 8 until KeptWords.MIN_WORDS)
        assertFalse(KeptWords.enough(short, "فردا ساعت ده"))
        assertTrue(KeptWords.enough(short, "فردا ساعت ده صبح جلسه داریم؛ لطفاً همه سر وقت بیایید و گزارش هفتگی را بیاورید."))
    }

    // Owner, 6 Dec 2026: spoken structure commands are turned into line breaks and lists by the cleanup, so they are
    // not lost words when they stand in the raw text.
    private val ownerRaw = "سلام برای این مطلب دو تا موضوع داره یکی اینکه ببینیم چراییش رو چه شکلی می‌خوایم مطرح بکنیم و تو چراییش بیایم دو هم تو پاراگراف دوم بنویس که چیستی موضوع رو هم باید باز کنیم به نظرم یک پاراگراف سوم هم بذار سه چگونگیش رو هم بحث کنیم"
    private val ownerCleaned = "سلام، برای این مطلب دو تا موضوع داره.\n۱. اینکه ببینیم چراییش رو چه شکلی می‌خوایم مطرح بکنیم و تو چراییش بیایم.\n۲. «چیستی» موضوع رو هم باید باز کنیم.\n۳. «چگونگیش» رو هم بحث کنیم."

    /** Ten sentences of plain talk, then the same spoken commands (the guard's shares are counted on the whole). */
    private val commandRaw = "اینتر خط بعدی پاراگراف بعدی برو پاراگراف بعدی پاراگراف جدید برو خط بعدی این پاراگراف بعدیه " +
        "تاپیک اول بنویس که فهرست موضوع دوم هم یک پاراگراف سوم بنویس که دوباره می‌گم نه صبر کن ببخشید منظورم از اول اینو دوباره"
    private val plain = "امروز صبح رفتم اداره و گزارش فروش ماه گذشته را به مدیر دادم و او گفت که باید هفته آینده جلسه بگذاریم"

    @Test
    fun `the owner's dictation full of structure commands is kept`() {
        assertTrue(KeptWords.enough(ownerRaw, ownerCleaned))
    }

    @Test
    fun `many command words in the raw text are not lost words`() {
        assertTrue(KeptWords.enough("$plain $commandRaw $plain", "$plain.\n$plain."))
        assertTrue(KeptWords.enough("$commandRaw $plain $commandRaw", "$plain."))
    }

    @Test
    fun `an answer that lost real content with the same commands is not enough`() {
        assertFalse(KeptWords.enough("$plain $commandRaw $plain", "امروز صبح رفتم."))
        assertFalse(KeptWords.enough(ownerRaw, "سلام، برای این مطلب دو تا موضوع داره.\n۱. اینکه ببینیم."))
        assertFalse(KeptWords.enough("$commandRaw $plain $plain", "$plain."))
    }

    @Test
    fun `an answer cut at the end with the same commands is not enough`() {
        val words = ownerCleaned.split(" ")
        assertFalse(KeptWords.enough(ownerRaw, words.take(words.size * 2 / 3).joinToString(" ")))
        assertFalse(KeptWords.enough(ownerRaw, words.take(words.size * 3 / 4).joinToString(" ")))
    }

    @Test
    fun `a raw text of only commands is not met by an apology or any other text`() {
        val only = "خط بعدی ".repeat(10)
        val apology = "متاسفانه نمی توانم این درخواست را انجام دهم"
        assertFalse(KeptWords.enough(only, apology))
        assertFalse(KeptWords.enough("خط بعدی ".repeat(5), apology)) // 10 words: the short path
        assertTrue(KeptWords.enough("", ""))
    }

    @Test
    fun `from 8 to 19 words the commands are not counted among the words to keep`() {
        val raw = "اینتر فردا ساعت ده خط بعدی جلسه داریم پاراگراف بعدی لطفا برو خط بعدی"
        assertEquals(14, KeptWords.count(raw))
        assertTrue(KeptWords.enough(raw, "فردا ساعت ده جلسه داریم لطفا"))
        assertFalse(KeptWords.enough(raw, "فردا ساعت"))
    }

    @Test
    fun `ordinary uses of the command words still count, and a lost fifth is refused`() {
        val sentences = (1..5).map { "موضوع اول از اول هفته فهرست خرید ببخشید قیمت خانه شماره $it را بررسی کردیم و بعد نتیجه را نوشتیم" }
        assertTrue(KeptWords.enough(sentences.joinToString(" "), sentences.joinToString(" ")))
        assertFalse(KeptWords.enough(sentences.joinToString(" "), (sentences.take(2) + sentences.drop(3)).joinToString(" ")))
    }

    // Owner, 7 Dec 2026: «وقتی کاربر گفته حذف کن، باید حذف کنیم» - spoken delete commands and independent review fixes.

    private val deleted = "این پاراگراف رو پاک کن"
    private fun without(index: Int) = tidy.filterIndexed { i, _ -> i != index }.joinToString(" ")

    @Test
    fun `a paragraph the person asked to delete is gone and the answer is still enough`() {
        val spoken = (said.take(3) + deleted + said.drop(3)).joinToString(" ")
        assertTrue(KeptWords.enough(spoken, without(2)))

        // Including a delete command at the very end of the dictation (shifts tail check to previous paragraph).
        val atEnd = (said + "این جمله آخر رو حذفش کن").joinToString(" ")
        assertTrue(KeptWords.enough(atEnd, tidy.joinToString(" ")))
    }

    @Test
    fun `the same paragraph gone without any command is still not enough`() {
        assertFalse(KeptWords.enough(raw, without(2)))
    }

    @Test
    fun `a delete command kept in the answer does not mask a later dropped paragraph (F6)`() {
        val spoken = listOf(
            "من امروز یه پاک کن آبی از لوازم‌التحریر سر کوچه برای مدرسه برادرم خریدم و آمدم خانه",
            said[0],
            "این جمله دوم اضافه بود لطفا پاک کن",
            said[1],
        ).joinToString(" ")
        assertTrue(
            KeptWords.enough(
                spoken,
                "من امروز یه پاک کن آبی از لوازم‌التحریر سر کوچه برای مدرسه برادرم خریدم و آمدم خانه. ${tidy[0]} ${tidy[1]}",
            ),
        )
        // Keeping "یه پاک کن" while silently dropping said[1] must be rejected even with "پاک کن" at start.
        assertFalse(
            KeptWords.enough(
                "یه پاک کن از مغازه خریدم " + said.take(3).joinToString(" "),
                "یه پاک کن از مغازه خریدم " + tidy.take(2).joinToString(" "),
            ),
        )
    }

    @Test
    fun `eraser words and ZWNJ pak-kon at end of dropped paragraph are not delete commands (F7)`() {
        for (phrase in listOf("یه پاک کن", "پاک‌کن", "تخته پاک کن", "شیشه پاک کن", "دو تا پاک کن")) {
            val badPara = "دیروز برای مدرسه لوازم جدید خریدیم و همه دفترها را مرتب گذاشتیم کنار $phrase"
            val spoken = (said.take(2) + badPara + said.drop(3)).joinToString(" ")
            assertFalse("expected rejection for $phrase", KeptWords.enough(spoken, without(2)))
        }
    }

    @Test
    fun `ZWNJ bi-khiyal counts as delete command (F7)`() {
        val spoken = "جلسه ساعت پنج است بی‌خیال ساعت شش است همین امروز هماهنگ کنید"
        assertTrue(KeptWords.enough(spoken, "ساعت شش است همین امروز هماهنگ کنید."))
    }

    @Test
    fun `short leftover after deleting most of a long input rejects hallucinated words (F1)`() {
        val longTail = (1..125).joinToString(" ") { "کلمه$it" } + " پاک کن"
        assertFalse(KeptWords.enough(longTail, "اوکی"))

        val medium = (1..25).joinToString(" ") { "واژه$it" } + " همه رو حذف کن"
        assertFalse(KeptWords.enough(medium, "اوکی"))
        assertFalse(KeptWords.enough("امروز سلام گفتم " + (1..22).joinToString(" ") { "اضافه$it" } + " پاک کن", "گفتم"))
    }

    @Test
    fun `delete reach cannot cross a kept paragraph to mask an earlier silent drop (F4)`() {
        val droppedEarly = "یک گزارش بسیار مهم مالی که نباید حذف شود ابدا"
        val keptMiddle = "سلام مهندس فردا ساعت نه جلسه داریم لطفا حتما به موقع تشریف بیاورید و مدارک کامل را هم همراه داشته باشید"
        val deletedEnd = "این آخرین جمله رو اشتباه گفتم پاک کن"
        val spoken = "$droppedEarly $keptMiddle $deletedEnd"
        assertFalse(KeptWords.enough(spoken, keptMiddle))
    }

    @Test
    fun `worst case 1500 words with repeated delete commands runs in single pass (F3)`() {
        val block = "یک جمله معمولی که در متن هست پاک کن جمله دیگر که هست"
        val spoken1500 = (1..125).joinToString(" ") { "$block $it" }
        val kept = (1..125).joinToString(" ") { "یک جمله معمولی که در متن هست جمله دیگر که هست $it" }
        val startNs = System.nanoTime()
        assertTrue(KeptWords.enough(spoken1500, kept))
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        assertTrue("expected single-pass LCS under 1500 ms, took ${elapsedMs}ms", elapsedMs < 1500)
    }

    @Test
    fun `under twenty words - a deleted clause with its command is enough and silent drop is not`() {
        val spoken = "امروز رفتم بازار و کلی خرید کردم این رو پاک کن بعد رفتم خونه"
        assertTrue(KeptWords.count(spoken) in 8 until KeptWords.MIN_WORDS)
        assertTrue(KeptWords.enough(spoken, "امروز رفتم بازار. بعد رفتم خونه."))
        assertFalse(KeptWords.enough("امروز رفتم بازار و کلی خرید کردم بعد رفتم خونه و استراحت کردم", "امروز رفتم."))
    }

    @Test
    fun `a second delete command separated by kept bridge never clobbers the first deletion`() {
        val spoken = listOf(
            "اول اینکه قرارداد آماده است و بررسی شد.",
            "ببخشید جمله اشتباه اول را پاک کن",
            "دوم",
            "سوم این بخش دوم را هم کامل حذف کن",
            "چهارم اینکه همه مدارک تایید نهایی شدند و ارسال گردیدند.",
        ).joinToString(" ")
        assertTrue(
            KeptWords.enough(
                spoken,
                "اول اینکه قرارداد آماده است و بررسی شد. دوم چهارم اینکه همه مدارک تایید نهایی شدند و ارسال گردیدند.",
            ),
        )
    }

    @Test
    fun `kept cluster after silent drop cannot let delete reach leap backward across single kept word (R1)`() {
        val dropped = (1..30).joinToString(" ") { "مهم$it" }
        val spoken = "بخش اول محفوظ است $dropped پل اضافه1 اضافه2 اضافه3 اضافه4 اضافه5 پاک کن"
        assertFalse(KeptWords.enough(spoken, "بخش اول محفوظ است پل"))
    }

    // Owner, 17 Dec 2026 (1.2.2-alpha5): «substantial semantic and structural rewrites are possible». The server judges
    // its own answer now; the keyboard's dictation only refuses an answer that is clearly broken ([KeptWords.sane]).

    /** The owner's five examples: what was said, and the server's answer that must be written. */
    private val examples = listOf(
        "سلام، اممم، می‌خواستم بگم، می‌خواستم بگم فردا جلسه داریم." to "سلام، می‌خواستم بگم فردا جلسه داریم.",
        "جلسه فردا ساعت سه، نه ببخشید ساعت چهار برگزار می‌شه." to "جلسه فردا ساعت چهار برگزار می‌شه.",
        "به علی بگو بیاد، نه اصلاً علی رو ول کن، به محمد بگو بیاد." to "به محمد بگو بیاد.",
        "سه تا کار داریم. یک بررسی لاگ‌ها، دو اصلاح باگ‌ها، سه انتشار نسخه جدید." to "سه تا کار داریم:\n\n۱. بررسی لاگ‌ها\n۲. اصلاح باگ‌ها\n۳. انتشار نسخه جدید",
        "خیلی ممنونم ازت، اموجی قلب." to "خیلی ممنونم ازت ❤️",
    )

    @Test
    fun `the owner's five rewrites are sane, also the one the strict rule refused`() {
        for ((spoken, answer) in examples) assertTrue("«$answer»", KeptWords.sane(spoken, answer))
        assertFalse("the strict rule refused the change of mind", KeptWords.enough(examples[2].first, examples[2].second))
    }

    @Test
    fun `a normal cleanup, a dropped middle part and the raw text itself are sane`() {
        assertTrue(KeptWords.sane(raw, tidy.joinToString("\n")))
        assertTrue(KeptWords.sane(raw, raw))
        assertTrue("the server may drop what the person took back", KeptWords.sane(raw, (tidy.take(2) + tidy.drop(3)).joinToString("\n")))
    }

    @Test
    fun `an empty answer, an answer in other words, a summary and a cut answer are not sane`() {
        assertFalse(KeptWords.sane(raw, " "))
        assertFalse("another language", KeptWords.sane(raw, "Hello engineer, I wanted to give a short report about yesterday's meeting with the sales team."))
        assertFalse("a summary", KeptWords.sane(raw, "گزارش جلسهٔ فروش داده شد."))
        assertFalse("under 15 percent of the words", KeptWords.sane(raw, "سلام مهندس وقت بخیر ممنون."))
        val whole = tidy.joinToString(" ").split(" ")
        for (share in listOf(30, 65, 90)) assertFalse("cut at $share percent: the end is missing", KeptWords.sane(raw, whole.take(whole.size * share / 100).joinToString(" ")))
        val market = "امروز صبح زود رفتم بازار و کمی میوه و نان تازه خریدم برای خانه"
        assertFalse("a short text cut before its end", KeptWords.sane(market, "رفتم بازار."))
        // Review of alpha5: words that are not in a short answer counted as being at its end.
        assertFalse("three words from its start", KeptWords.sane(market, "زود رفتم بازار"))
        assertFalse("its first three words", KeptWords.sane(market, "امروز صبح زود"))
        assertTrue("its end is there", KeptWords.sane(market, "نان تازه خریدم برای خانه"))
        assertFalse("a short text answered with other words", KeptWords.sane(examples[2].first, "باشه، حتماً این کار رو انجام می‌دم."))
    }

    @Test
    fun `a paragraph the person asked to delete at the end is gone and the answer is sane`() {
        assertTrue(KeptWords.sane("$raw این آخری رو پاک کن", tidy.dropLast(1).joinToString("\n")))
    }
}

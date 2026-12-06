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
}

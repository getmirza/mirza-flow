package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Spec ک۲: postal addresses get their own kind, Persian and English, and ordinary sentences stay text. */
class MirzaClipAddressTest {
    @Before
    fun noField() {
        MirzaClipVariants.digitHook = null
    }

    @Test
    fun `ک۲ postal addresses in persian and english are an address`() {
        for (text in listOf(
            "تهران، خیابان آزادی، کوچه پنجم، پلاک ۱۲، واحد ۳",
            "اصفهان، خ. چهارباغ عباسی، کوچه ۲۴، پلاک 7",
            "مشهد، بلوار سجاد، نبش سجاد ۱۲، ساختمان نگین، طبقه ۴",
            "کد پستی: ۱۴۳۴۸۷۶۵۴۳ - تهران، میدان ونک",
            "شیراز\nبلوار زند، کوچه ۱۴\nپلاک ۸",
            "221B Baker Street, London NW1 6XE",
            "1600 Amphitheatre Parkway\nMountain View, CA 94043",
            "350 Fifth Avenue, New York, NY 10118",
            "221B Baker Street",
            "خیابان آزادی پلاک ۱۲",
        )) assertEquals(text, ClipKind.ADDRESS, MirzaClipClassifier.classify(text))
    }

    @Test
    fun `ک۲ ordinary sentences that name a street or a plate are not an address`() {
        for (text in listOf(
            "فردا میرم خیابان انقلاب کتاب بخرم",
            "پلاک ماشینم ۱۲ ایران ۳۴۵ هست",
            "تو خیابان دیدمش، ساعت ۵ جلوی میدان بودیم",
            "کوچه‌مون امروز خیلی شلوغ بود، ۳ تا ماشین پارک بود",
            "ساعت ۵ کوچه پشتی منتظرم",
            "فردا میرم خیابان آزادی پلاک ۱۲ تا بسته رو بگیرم",
            "در خیابان آزادی، پلاک ۱۲ را دیدم.",
            "خیابان آزادی، پلاک ۱۲، دیروز آنجا بودم",
            "3 Main Street shops were closed today",
            "5 Oxford Street, then we walked home",
            "5 Oxford Street, Then we walked home",
            "5 Oxford Street has a shop with 12345 books",
            "Meet me at 10 Downing Street",
            "I walked 3 blocks down the street",
            "خیابان آزادی، کوچه پنجم، پلاک ۱۲. " + "این متن بلند است و نشانی نیست. ".repeat(12),
        )) assertEquals(text, ClipKind.TEXT, MirzaClipClassifier.classify(text))
    }

    @Test
    fun `ک۲ the other kinds are not taken for an address`() {
        assertEquals(ClipKind.CODE, MirzaClipClassifier.classify("کد تأیید شما: ۵۸۲۹۱۳\nبانک ملت"))
        assertEquals(ClipKind.PHONE, MirzaClipClassifier.classify("09121234567"))
        assertEquals(ClipKind.URL, MirzaClipClassifier.classify("www.example.com"))
        assertEquals(ClipKind.EMAIL, MirzaClipClassifier.classify("ali.rezaei@example.ir"))
    }

    /** Review of #97: the code chip, the one-time-code offer and «فقط کد» need the code kind. */
    @Test
    fun `ک۲ a message with a code and an address stays a code`() {
        val text = "کد تحویل: ۴۸۲۱۵۳\nتهران، خیابان آزادی، کوچه ۵، پلاک ۱۲"
        assertEquals(ClipKind.CODE, MirzaClipClassifier.classify(text))
        assertEquals("482153", MirzaClipClassifier.codeIn(text))
    }

    @Test
    fun `ک۱ search gives at most fifty results`() {
        val items = (1L..80L).map { ClipItem(it, "یادداشت $it", ClipKind.TEXT, 0) }
        val found = MirzaClipSearch.filter(MirzaClipSearch.index(items), "یادداشت")
        assertEquals(MirzaClipSearch.MAX_RESULTS, found.size)
        assertEquals(50, MirzaClipSearch.MAX_RESULTS)
        assertEquals("the first ones, in the page's order", (1L..50L).toList(), found.map { it.id })
    }

    @Test
    fun `ک۱ search matches text items in one plain form and never an image`() {
        val items = listOf(
            ClipItem(1, "سلام علی، فردا میام", ClipKind.TEXT, 0),
            ClipItem(2, "Meeting at 5 with Sara", ClipKind.TEXT, 0),
            ClipItem(3, "شماره من ۰۹۱۲۱۲۳۴۵۶۷", ClipKind.TEXT, 0),
            ClipItem(4, "می‌خواهم بروم", ClipKind.TEXT, 0),
            ClipItem(5, "sara.png", ClipKind.IMAGE, 0, uri = "content://shots/1"),
        )
        fun ids(q: String) = MirzaClipSearch.filter(MirzaClipSearch.index(items), q).map { it.id }
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(""))
        assertEquals("case does not matter; the image is not searched", listOf(2L), ids("SARA"))
        assertEquals("arabic yeh finds persian yeh", listOf(1L), ids("علي"))
        assertEquals("latin digits find persian digits", listOf(3L), ids("0912"))
        assertEquals("a half-space does not matter", listOf(4L), ids("میخواهم"))
        assertEquals(emptyList<Long>(), ids("هیچ"))
    }
}

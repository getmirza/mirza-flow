package app.getmirza.keyboard.full

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner feedback, 4 Dec 2026: the Persian keyboard's look (Samsung as the model). Reads the layout XML: number and bottom
 * rows shorter, comma before the language key, diacritics on «.».
 */
class MirzaPersianLookTest {
    private val layout = File("../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml").readText()
    private val heights = File("../api/src/main/res/values/key_heights.xml").readText()
    private val support = File("../ime/app/src/main/java/com/anysoftkeyboard/keyboards/KeyboardSupport.java").readText()

    /** The keys of one row, as their attribute text, in order. */
    private fun rows(): List<String> = Regex("<Row[^>]*>([\\s\\S]*?)</Row>").findAll(layout).map { it.value }.toList()

    @Test
    fun theNumberRowAndTheBottomRowAreSharesOfTheLetterHeight() {
        val number = rows().first()
        val bottom = rows().last()
        assertTrue(number.contains("android:keyHeight=\"@integer/mirza_number_row_height\""))
        assertTrue(bottom.contains("android:keyHeight=\"@integer/mirza_bottom_row_height\""))
        // Height codes, not sizes in dp: a fixed size made these rows taller than the letters in landscape, where a letter
        // key is 35dp (review, 4 Dec). MirzaKeyLayoutTest measures the rows in portrait and in landscape.
        assertTrue(heights.contains("<integer name=\"mirza_number_row_height\">-4</integer>"))
        assertTrue(heights.contains("<integer name=\"mirza_bottom_row_height\">-5</integer>"))
        assertTrue("no fixed row height in dp", !Regex("<dimen name=\"mirza_[a-z_]*row_height\"").containsMatchIn(heights))
        // Samsung (the owner's photo): number row about 0.8 of a letter key, space row a bit under a letter key.
        assertTrue(support.contains("MIRZA_NUMBER_ROW_SHARE = 38f / 48f"))
        assertTrue(support.contains("MIRZA_BOTTOM_ROW_SHARE = 44f / 48f"))
    }

    @Test
    fun theFullLayoutsThirdRowHasZeBesideReAndZheBesideTa() {
        // Owner, 21 Dec 2026: the Google-style layout reads, right to left, چ و پ د ذ ر ز ژ ط ظ («چ» came down from row 1,
        // as on Gboard). The XML lists left to right.
        val full = File("src/main/res/xml/persian_qwerty_full.xml").readText()
        val third = Regex("<Row[^>]*>([\\s\\S]*?)</Row>").findAll(full).map { it.value }.toList()[3]
        val letters = Regex("keyLabel=\"([^\"]+)\"").findAll(third).map { it.groupValues[1] }.toList()
        assertEquals(listOf("ظ", "ط", "ژ", "ز", "ر", "ذ", "د", "پ", "و", "چ"), letters)
    }

    @Test
    fun theCommaComesBeforeTheLanguageKey() {
        val bottom = rows().last()
        val comma = bottom.indexOf("android:codes=\"1548\"")
        val language = bottom.indexOf("android:codes=\"@integer/key_code_mode_alphabet\"")
        assertTrue(comma >= 0 && language >= 0)
        assertTrue("comma before the language key (owner, 4 Dec)", comma < language)
        assertTrue("the space bar follows the language key", bottom.indexOf("@integer/key_code_space", language) > language)
    }

    @Test
    fun thePeriodLongPressStartsWithThePunctuationThenTheDiacritics() {
        // fatha, damma, kasra, shadda, fathatan, dammatan, kasratan, sukun (owner, 4 Dec)
        val diacritics = "&#1614;&#1615;&#1616;&#1617;&#1611;&#1612;&#1613;&#1618;"
        val period = Regex("<Key [^>]*android:codes=\"46\"[^>]*popupCharacters=\"([^\"]*)\"").find(layout)!!.groupValues[1]
        // Punctuation fills the cells nearest the finger («؟» first, Ali, 7 Dec); the diacritics are further up.
        assertTrue(period, period.startsWith("&#1567;!:-&#8230;&#171;&#187;" + diacritics))
        // The popup holds 15 characters (3 rows of 5, its most). «-» stays (the lead's decision, 4 Dec); «—», «_» and «·» made room for the diacritics.
        assertTrue("«-» stays on the period: $period", period.contains("-"))
        for (dropped in listOf("&#8212;", "_", "&#183;")) assertTrue("$dropped left the period: $period", !period.contains(dropped))
        assertEquals("15 characters: $period", 15, Regex("&#\\d+;|.").findAll(period).count())
        // Owner, 14 Dec 2026 (Mr. Zare's feedback, «اعراب تکراری زیر گ و نقطه»): the marks live only under «.»; «ک» keeps
        // only «ء», «گ» has no popup, and the small alef «ٰ», which was only on «گ» and does not fit under «.», is on «ا».
        val alef = Regex("<Key android:codes=\"1575\"[^>]*>").find(layout)!!.value
        assertTrue("«ٰ» is on «ا»: $alef", alef.contains("&#1648;"))
        val kaf = Regex("<Key android:codes=\"1705\"[^>]*>").find(layout)!!.value
        val gaf = Regex("<Key android:codes=\"1711\"[^>]*>").find(layout)!!.value
        assertTrue("ک keeps only ء: $kaf", kaf.contains("android:popupCharacters=\"&#1569;\""))
        assertFalse("گ has no popup: $gaf", gaf.contains("popupCharacters"))
    }

    /**
     * Card 112 (feedback, 23 Azar 1405: «اعراب‌ها کجا هستن؟»): the diacritics wait under «.», and nothing on the key said
     * so. The key shows a fatha on a short line in its corner, like the other keys' second letter, in both layouts.
     */
    @Test
    fun thePeriodKeyShowsThatTheDiacriticsAreUnderIt() {
        val full = File("src/main/res/xml/persian_qwerty_full.xml").readText()
        for ((name, xml) in listOf("persian_qwerty" to layout, "persian_qwerty_full" to full)) {
            val period = Regex("<Key [^>]*android:codes=\"46\"[^>]*>").find(xml)!!.value
            assertTrue("$name: «.» shows «ـَ» on its corner: $period", period.contains("ask:hintLabel=\"&#1600;&#1614;\""))
            assertTrue("$name: the fatha is under «.»", period.contains("&#1614;"))
        }
    }
}

package app.getmirza.keyboard.full

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner feedback, 4 Dec 2026: the Persian keyboard's look (Samsung as the model). Reads the layout XML: number and bottom
 * rows shorter, comma before the language key, diacritics on «.».
 */
class MirzaPersianLookTest {
    private val layout = File("../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml").readText()
    private val dimens = File("../api/src/main/res/values/key_heights.xml").readText()

    /** The keys of one row, as their attribute text, in order. */
    private fun rows(): List<String> = Regex("<Row[^>]*>([\\s\\S]*?)</Row>").findAll(layout).map { it.value }.toList()

    private fun dimenDp(name: String): Double =
        Regex("<dimen name=\"$name\">([0-9.]+)dp</dimen>").find(dimens)!!.groupValues[1].toDouble()

    @Test
    fun theNumberRowAndTheBottomRowAreShorterThanTheLetters() {
        val number = rows().first()
        val bottom = rows().last()
        assertTrue(number.contains("android:keyHeight=\"@dimen/mirza_number_row_height\""))
        assertTrue(bottom.contains("android:keyHeight=\"@dimen/mirza_bottom_row_height\""))
        // Samsung (the owner's photo): number row clearly shorter than the letters (about 0.8), space row about the letters' height or a bit less.
        val letters = 48.0 // the theme's normal key height (default_key_height)
        assertTrue(dimenDp("mirza_number_row_height") in 34.0..40.0)
        assertTrue(dimenDp("mirza_bottom_row_height") in 40.0..letters)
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
    fun thePeriodLongPressStartsWithTheDiacritics() {
        // fatha, damma, kasra, shadda, fathatan, dammatan, kasratan, sukun (owner, 4 Dec)
        val diacritics = "&#1614;&#1615;&#1616;&#1617;&#1611;&#1612;&#1613;&#1618;"
        val period = Regex("<Key [^>]*android:codes=\"46\"[^>]*popupCharacters=\"([^\"]*)\"").find(layout)!!.groupValues[1]
        assertTrue(period, period.startsWith(diacritics))
        // The popup holds 15 characters. «-» stays (the lead's decision, 4 Dec); «—», «_» and «·» made room for the diacritics.
        assertTrue("«-» stays on the period: $period", period.contains("-"))
        for (dropped in listOf("&#8212;", "_", "&#183;")) assertTrue("$dropped left the period: $period", !period.contains(dropped))
        assertEquals("15 characters: $period", 15, Regex("&#\\d+;|.").findAll(period).count())
        // Kept on ک and گ too: ک already had fatha, damma, kasra, shadda and sukun; گ has all eight.
        val kaf = Regex("<Key android:codes=\"1705\"[^>]*>").find(layout)!!.value
        val gaf = Regex("<Key android:codes=\"1711\"[^>]*>").find(layout)!!.value
        for (d in listOf("1614", "1615", "1616", "1617", "1618")) assertTrue("$d on ک", kaf.contains("&#$d;"))
        for (d in listOf("1614", "1615", "1616", "1617", "1611", "1612", "1613", "1618")) assertTrue("$d on گ", gaf.contains("&#$d;"))
    }
}

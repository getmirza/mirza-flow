package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.io.File
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 21 Dec 2026 (his screenshots of the keyboards on his phone): each layout template shows the Persian letters
 * of the keyboard it is named after, key for key. The rows are read from the keys the keyboard loads after the
 * template is picked, left to right on the screen (Persian reads them right to left).
 *
 * - Google: Gboard's Persian keys. 11 letters, 11 letters, 10 letters and the backspace, on one grid of 11 columns.
 * - Samsung: Samsung Keyboard's Persian keys. 10 letters, 10 letters, Shift, 7 letters and the backspace.
 * - Apple: the iPhone's Persian keys, in its own layout file. The same grid as Google; «چ» ends row 1 and «ث» ends
 *   row 3. Its number row and bottom row are the Google file's.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTemplateRowsTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val gboardRows = listOf("ضصثقفغعهخحج", "شسیبلاتنمکگ", "ظطژزرذدپوچ")
    private val appleRows = listOf("ضصقفغعهخحجچ", "شسیبلاتنمکگ", "ظطژزرذدپوث")
    private val samsungRows = listOf("صثقفعهخحجچ", "شسیبلاتنمپ", "طزردوکگ")

    @After
    fun tearDown() {
        runCatching { kb.stop() }
        DirectBootAwareSharedPreferences.create(context).edit()
            .remove("mirza_space_language")
            .remove("mirza_persian_full_layout")
            .remove("mirza_key_borders")
            .apply()
        // As MirzaKeyboardProfileTest leaves it: the Shift layout for the test classes that run after this one.
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        Keyboard.sMirzaNumberRowShown = true
    }

    /** The loaded keys by row, top to bottom, each row left to right: number row, three letter rows, bottom row. */
    private fun rowsOf(template: MirzaKeyboardProfile.Template): List<List<Keyboard.Key>> {
        Keyboard.sMirzaNumberRowShown = true
        MirzaKeyboardProfile.applyTemplate(context, template)
        assertEquals(template, MirzaKeyboardProfile.currentTemplate(context))
        kb.start()
        val rows = kb.service.keys().keys.groupBy { it.y }.toSortedMap().values.map { row -> row.sortedBy { it.x } }
        assertEquals("$template: number row, three letter rows, bottom row", 5, rows.size)
        return rows
    }

    private fun isLetter(key: Keyboard.Key) = key.primaryCode > 0 && Character.isLetter(key.primaryCode)

    private fun letters(row: List<Keyboard.Key>) = row.filter(::isLetter).joinToString("") { String(Character.toChars(it.primaryCode)) }

    /** Every letter key shows the letter it types, and the three rows are [expected]. */
    private fun assertLetterRows(template: MirzaKeyboardProfile.Template, rows: List<List<Keyboard.Key>>, expected: List<String>) {
        assertEquals("$template letter rows", expected, rows.subList(1, 4).map(::letters))
        for (row in rows.subList(1, 4)) for (key in row.filter(::isLetter)) {
            assertEquals("$template: the key's label is its letter", String(Character.toChars(key.primaryCode)), key.label?.toString())
        }
        // The 32 Persian letters are each on a key or under a long press.
        val reachable = rows.flatten().flatMap { key ->
            listOf(key.primaryCode) + key.popupCharacters?.toString().orEmpty().codePoints().toArray().toList()
        }.toSet()
        assertEquals("$template: letters with no key and no long press", "", "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی".filter { it.code !in reachable })
    }

    /** No Shift; each letter row is only letters, and the third ends with the backspace. */
    private fun assertFullRowShape(template: MirzaKeyboardProfile.Template, rows: List<List<Keyboard.Key>>) {
        val codes = rows.flatten().map { it.primaryCode }
        assertTrue("$template: no Shift key", KeyCodes.SHIFT !in codes)
        assertTrue("$template: rows 1 and 2 hold only letters", (rows[1] + rows[2]).all(::isLetter))
        assertEquals("$template: row 3 is 10 letters then the backspace", KeyCodes.DELETE, rows[3].last().primaryCode)
        assertEquals("$template: row 3 key count", 11, rows[3].size)
    }

    @Test
    fun `google template shows gboard's persian letter rows`() {
        val rows = rowsOf(MirzaKeyboardProfile.Template.GOOGLE)
        assertLetterRows(MirzaKeyboardProfile.Template.GOOGLE, rows, gboardRows)
        assertFullRowShape(MirzaKeyboardProfile.Template.GOOGLE, rows)
        // Gboard's grid: 11 columns on every letter row, so a key stands under the key of the row above, and the
        // backspace is the 11th column of row 3. The rows fill the width.
        val width = kb.service.keys().minWidth
        for (column in 0 until 11) {
            val xs = rows.subList(1, 4).map { it[column].x }
            assertTrue("column $column starts at one x on the three rows: $xs", xs.max() - xs.min() <= 1)
            val widths = rows.subList(1, 4).map { it[column].width }
            assertTrue("column $column has one width on the three rows: $widths", widths.max() - widths.min() <= 1)
        }
        for (row in rows.subList(1, 4)) {
            val last = row.last()
            assertTrue("the row ends at the right edge: ${last.x + last.width} of $width", abs(width - (last.x + last.width)) <= last.width / 4)
        }
        // «چ» is on row 3 beside the backspace, «ز» is beside «ر» and «ژ» beside «ط» (the owner's ز/ژ report).
        val third = rows[3].map { it.primaryCode }
        assertEquals('چ'.code, third[third.size - 2])
        assertEquals(listOf('ط'.code, 'ژ'.code, 'ز'.code, 'ر'.code), third.subList(1, 5))
    }

    @Test
    fun `samsung template shows samsung's persian letter rows with shift`() {
        val rows = rowsOf(MirzaKeyboardProfile.Template.SAMSUNG)
        assertLetterRows(MirzaKeyboardProfile.Template.SAMSUNG, rows, samsungRows)
        assertEquals(listOf(KeyCodes.SHIFT) + samsungRows[2].map { it.code } + KeyCodes.DELETE, rows[3].map { it.primaryCode })
        assertEquals("10 keys on row 1", 10, rows[1].size)
        assertEquals("10 keys on row 2", 10, rows[2].size)
        // Samsung's long-press letters: the rarer letter is under the letter Samsung shows it on.
        val keys = rows.flatten()
        for ((letter, rare) in listOf('ص' to 'ض', 'ع' to 'غ', 'ی' to 'ئ', 'ا' to 'آ', 'ط' to 'ظ', 'ز' to 'ژ', 'د' to 'ذ')) {
            val key = keys.first { it.primaryCode == letter.code }
            assertTrue("$letter holds $rare", key.popupCharacters?.toString().orEmpty().contains(rare))
        }
    }

    @Test
    fun `apple template shows the iphone's persian letter rows`() {
        val rows = rowsOf(MirzaKeyboardProfile.Template.APPLE)
        assertLetterRows(MirzaKeyboardProfile.Template.APPLE, rows, appleRows)
        assertFullRowShape(MirzaKeyboardProfile.Template.APPLE, rows)
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_apple, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        // The iPhone's grid is 11 columns too: the backspace is under «گ» and «چ».
        for (column in 0 until 11) {
            val xs = rows.subList(1, 4).map { it[column].x }
            assertTrue("column $column starts at one x on the three rows: $xs", xs.max() - xs.min() <= 1)
        }
        // The other rows are the Google layout's: digits with their long presses, and symbols, comma, language key,
        // space, half-space, period, enter.
        assertEquals("۱۲۳۴۵۶۷۸۹۰".map { it.code }, rows[0].map { it.primaryCode })
        assertEquals(listOf(KeyCodes.MODE_SYMBOLS, '،'.code, KeyCodes.MODE_ALPHABET, KeyCodes.SPACE, 0x200C, '.'.code, KeyCodes.ENTER), rows[4].map { it.primaryCode })
    }

    /** The Apple file differs from the Google file in the letter rows only: same number row, same bottom row. */
    @Test
    fun `the apple layout file has the google file's number row and bottom row`() {
        fun rowsOfFile(name: String) = Regex("<Row[^>]*>[\\s\\S]*?</Row>").findAll(File("src/main/res/xml/$name.xml").readText()).map { it.value }.toList()
        val google = rowsOfFile("persian_qwerty_full")
        val apple = rowsOfFile("persian_qwerty_apple")
        assertEquals(5, google.size)
        assertEquals(5, apple.size)
        assertEquals("number row", google.first(), apple.first())
        assertEquals("bottom row", google.last(), apple.last())
    }

    /**
     * The picker names a choice by the three settings, so the letters follow them: Google's rows with boxed keys read
     * «اپل» in the picker and show the iPhone's rows; taking the boxes off again brings Gboard's rows back; the space
     * bar switching language (no template) keeps Gboard's rows.
     */
    @Test
    fun `the letters follow the template the three settings make`() {
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.GOOGLE)
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_full, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        MirzaKeyBorders.set(context, true)
        assertEquals(MirzaKeyboardProfile.Template.APPLE, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_apple, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        MirzaSpaceLanguage.set(context, true)
        assertEquals(null, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_full, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        MirzaSpaceLanguage.set(context, false)
        MirzaKeyBorders.set(context, false)
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_full, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        assertEquals(0, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        // A start of the app reads the same file from the saved settings.
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.APPLE)
        KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = 0
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_apple, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
    }
}

package app.getmirza.keyboard.full

import app.getmirza.qalam.VoicePanel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Look audit C1 (spec section ظ, keyboard/LOOK_AUDIT.md): one test per ظ row that a unit test can guard.
 * Rows ظ۱ (side by side with Gboard and Samsung), ظ۱۱ (Google sign-in) and the final look need the owner's phone.
 */
class MirzaLookAuditTest {
    private val theme = "../ime/addons/keyboard_themes/src/main/res/drawable"

    private fun fill(file: String) = Regex("<solid android:color=\"(#[0-9A-Fa-f]+)\"").find(File("$theme/$file").readText())!!.groupValues[1]

    /** ظ۳: the voice screen fills the keys' fixed frame with the microphone centred, as on the voice keyboard. */
    @Test
    fun `voice screen fills the keys frame and the voice keyboard keeps its own height`() {
        assertEquals("full keyboard: the frame's height", 600, VoicePanel.stageHeight(exact = true, offered = 600, content = 300))
        assertEquals("voice keyboard: its content's height", 300, VoicePanel.stageHeight(exact = false, offered = 900, content = 300))
        assertEquals("never smaller than its content", 300, VoicePanel.stageHeight(exact = true, offered = 200, content = 300))
    }

    /** ظ۴: only the microphone is coloured; enter and the other side keys have the letter keys' grey, light and dark. */
    @Test
    fun `only the microphone is coloured`() {
        val bar = File("src/main/java/app/getmirza/keyboard/full/MirzaTopBar.kt").readText()
        assertEquals("one coloured button in the bar", 1, Regex("tint = palette\\.accent").findAll(bar).count())
        assertTrue(Regex("micButton = makeIconButton\\([^\\n]*tint = palette\\.accent").containsMatchIn(bar))
        for (look in listOf("light", "dark")) {
            assertEquals("$look: side keys like letter keys", fill("mirza_${look}_key_normal.xml"), fill("mirza_${look}_key_function.xml"))
            assertFalse("$look: no blue enter key", File("$theme/mirza_${look}_btn_key.xml").readText().contains("mirza_key_action"))
        }
    }

    /** ظ۵: bar and key icons come from Mirza's design system (Solar, as in the voice screen); the microphone is the thin one. */
    @Test
    fun `bar and key icons come from mirza's design system`() {
        val bar = File("src/main/java/app/getmirza/keyboard/full/MirzaTopBar.kt").readText()
        val iconFor = Regex("private fun iconFor.*?\\n    }", RegexOption.DOT_MATCHES_ALL).find(bar)!!.value
        val names = Regex("drawable\\.(\\w+)").findAll(iconFor).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("sol_emoji", "sol_copy", "sol_sparkles", "sol_more", "mirza_mic_line"), names)
        val dirs = listOf("src/main/res/drawable", "../../dictation/src/main/res/drawable")
        for (name in names - "mirza_mic_line") {
            val file = dirs.map { File("$it/$name.xml") }.first { it.isFile }
            assertTrue("$name is a Solar icon", file.readText().contains("Solar icon set"))
        }
        val mic = File("src/main/res/drawable/mirza_mic_line.xml").readText()
        assertFalse("the bar's microphone is an outline, not filled (not 'fat')", mic.contains("android:fillColor=\"#FF000000\""))
        for (look in listOf("light", "dark")) for (icon in listOf("backspace", "globe", "shift")) {
            assertTrue("$look $icon", File("$theme/mirza_${look}_ic_$icon.xml").readText().contains("Solar icon set"))
        }
    }

    /**
     * Owner, 26 Nov («دیگه ایکون اینتر رو دوست ندارم. چرا این ایکون؟ مگه ما آیکون‌پک نداریم؟»): the enter key shows the
     * standard return arrow (Material Symbols keyboard_return, Apache 2.0), in the colours and size the Solar glyph had.
     */
    @Test
    fun `the enter key shows the standard return arrow in both looks`() {
        val arrow = "M19 7v4H5.83l3.58-3.59L8 6l-6 6 6 6 1.41-1.41L5.83 13H21V7z"
        for (look in listOf("light", "dark")) {
            val xml = File("$theme/mirza_${look}_ic_return.xml").readText()
            assertTrue("$look: return arrow path", xml.contains("android:pathData=\"$arrow\""))
            assertFalse("$look: not the Solar glyph", xml.contains("Solar icon set"))
            assertTrue("$look: licence noted", xml.contains("Apache License 2.0") && xml.contains("Material Symbols"))
            assertTrue("$look: 24dp box as before", xml.contains("android:width=\"24dp\"") && xml.contains("android:viewportWidth=\"24\""))
        }
        assertTrue("light keeps the colour of the old glyph", File("$theme/mirza_light_ic_return.xml").readText().contains("android:tint=\"#FF202124\""))
    }

    /**
     * Owner, 26 Nov («ایموجی یک چشم داره»): the emoji face has two eyes. Both eyes are holes in the face, so the
     * path must fill by even-odd; with the default non-zero rule one eye is filled.
     */
    @Test
    fun `the emoji icon has two eyes`() {
        val xml = File("src/main/res/drawable/sol_emoji.xml").readText()
        assertTrue("even-odd fill: ${xml.takeLast(200)}", Regex("<path[^>]*android:fillType=\"evenOdd\"").containsMatchIn(xml))
        assertEquals("one path: the face with its two eyes and smile", 1, Regex("<path ").findAll(xml).count())
    }

    /** ظ۶: every row of Mirza's Persian, Arabic and symbol layouts has the same height (no short or fixed rows). */
    @Test
    fun `every row of the mirza layouts has the same height`() {
        val layouts = listOf(
            "../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml",
            "../addons/languages/arabic/pack/src/main/res/xml/arabic_qwerty.xml",
            "../ime/app/src/main/res/xml/mirza_symbols_fa.xml",
            "../ime/app/src/main/res/xml/mirza_symbols_fa_alt.xml",
        )
        for (path in layouts) {
            val xml = File(path).readText()
            assertFalse("$path: short row", xml.contains("key_short_height"))
            assertFalse("$path: fixed key height", Regex("keyHeight=\"[0-9]").containsMatchIn(xml))
        }
    }

    /** ظ۶ / م۱: the rial key's label fits its key (the ﷼ glyph is as wide as the key in Mirza's font). */
    @Test
    fun `rial key label fits its key`() {
        val xml = File("../ime/app/src/main/res/xml/mirza_symbols_fa.xml").readText()
        val key = Regex("<Key android:codes=\"65020\"[^>]*>").find(xml)!!.value
        assertTrue("label drawn at the smaller label size: $key", key.contains("android:keyLabel=\"ریال\""))
    }

    /** ظ۷: the bar's buttons sit in the middle of a 46dp bar, away from its top edge. */
    @Test
    fun `top bar buttons are centred away from the top edge`() {
        val bar = File("src/main/java/app/getmirza/keyboard/full/MirzaTopBar.kt").readText()
        assertTrue(bar.contains("scaleType = ImageView.ScaleType.CENTER"))
        val dimens = File("../ime/app/src/main/res/values/dimens.xml").readText()
        val height = Regex("name=\"candidate_strip_height\">(\\d+)dp").find(dimens)!!.groupValues[1].toInt()
        assertTrue("room above a 24dp icon: $height", height - 24 >= 2 * 8)
        assertEquals(5, MirzaToolbarSpec.DEFAULT_ACTIONS.size)
    }

    /** ظ۹: Arabic is named «العربية» and drawn in its own Arabic typeface, not the Persian one. */
    @Test
    fun `arabic is named in arabic and has its own font`() {
        val strings = File("../addons/languages/arabic/pack/src/main/res/values/arabic_pack_strings_dont_translate.xml").readText()
        assertTrue(strings.contains("<string name=\"arabic_keyboard\">العربية</string>"))
        val service = File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardService.kt").readText()
        assertTrue(service.contains("if (arabic) R.font.noto_sans_arabic_medium else R.font.vazirmatn_regular"))
        assertTrue(File("src/main/res/font/vazirmatn_regular.ttf").isFile)
        assertTrue(File("licenses/Vazirmatn-OFL.txt").isFile)
        assertTrue(File("src/main/res/font/noto_sans_arabic_medium.ttf").isFile)
    }

    /**
     * ظ۱۰: «Mirza Persian Voice Keyboard» on the voice keyboard's id (owner, 28 Nov: one product; 1 Dec: named
     * «کیبرد صوتی فارسی میرزا»). The home-screen icon keeps the short «کیبرد صوتی میرزا», which a launcher does not cut.
     */
    @Test
    fun `the app is named mirza persian voice keyboard and takes the voice keyboard's id`() {
        // Owner, 27 Nov: "we do not want two keyboard apps any more"; it installs over the voice keyboard.
        assertTrue(File("build.gradle").readText().contains("applicationId 'app.getmirza.keyboard'\n"))
        val en = File("src/full/res/values-en/strings.xml").readText()
        val fa = File("src/full/res/values/strings.xml").readText()
        for (name in listOf("keyboard_app_name", "ime_name", "keyboard_display_name")) {
            assertTrue(name, en.contains("<string name=\"$name\">Mirza Persian Voice Keyboard</string>"))
            assertTrue(name, fa.contains("<string name=\"$name\">کیبرد صوتی فارسی میرزا</string>"))
        }
        assertTrue(en.contains("<string name=\"keyboard_launcher_name\">Mirza Voice Keyboard</string>"))
        assertTrue(fa.contains("<string name=\"keyboard_launcher_name\">کیبرد صوتی میرزا</string>"))
        val app = File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardApp.kt").readText()
        assertTrue(app.contains("AppName(\"کیبرد صوتی فارسی میرزا\", \"Mirza Persian Voice Keyboard\")"))
        assertTrue(File("../../keyboard/build.gradle.kts").readText().contains("applicationId = \"app.getmirza.keyboard\""))
        assertTrue(File("../../keyboard/src/main/res/values-en/strings.xml").readText().contains("Mirza Persian Voice Keyboard"))
    }
}

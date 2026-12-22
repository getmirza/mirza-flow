package app.getmirza.keyboard.full

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Regression tests for the owner's fixed requirements on Mirza Full Keyboard 1.0 (2026-11-22):
 * 1. The first open is voice; after that the keyboard reopens in the last mode left (owner, 24 Nov).
 * 2. Top bar shows at most 3 suggestions while typing.
 * 3. Top toolbar has strictly 5 default buttons (Emoji, Clipboard, Settings, More, Mic).
 * 4. Persian layout follows the Samsung-like 10-key layout with Persian digits and all 32 Persian letters.
 */
class MirzaFullKeyboardRegressionTest {

    /**
     * Owner, 24 Nov (replaces 22 Nov "every field opens in voice"): the keyboard opens in the mode it was last left in.
     * The first open ever is voice; after switching to keys, the next field and the next open stay in keys, also after
     * the keyboard process restarts (the mode is saved).
     */
    @Test
    fun `keyboard reopens in the last mode the person left it in`() {
        val store = object : KeyboardModeController.Store {
            var saved: KeyboardMode? = null
            override fun load() = saved
            override fun save(mode: KeyboardMode) { saved = mode }
        }
        val controller = KeyboardModeController(store)
        assertEquals("first open is voice", KeyboardMode.VOICE, controller.onStartInputView(restarting = false))

        assertEquals(KeyboardMode.KEYS, controller.showKeys())
        assertEquals("same field restart keeps keys", KeyboardMode.KEYS, controller.onStartInputView(restarting = true))
        assertEquals("another field keeps keys", KeyboardMode.KEYS, controller.onStartInputView(restarting = false))
        controller.onFinishInputView()
        assertEquals("reopening keeps keys", KeyboardMode.KEYS, controller.onStartInputView(restarting = false))

        // A new keyboard process reads the saved mode.
        assertEquals(KeyboardMode.KEYS, KeyboardModeController(store).onStartInputView(restarting = false))

        // The mic returns to voice, and voice is then remembered the same way.
        assertEquals(KeyboardMode.VOICE, controller.showVoice())
        controller.onFinishInputView()
        assertEquals(KeyboardMode.VOICE, controller.onStartInputView(restarting = false))
        assertEquals(KeyboardMode.VOICE, KeyboardModeController(store).onStartInputView(restarting = false))
    }

    @Test
    fun `suggestions strip is strictly capped at 3 items`() {
        val many = listOf("سلام", "سلامت", "سلامتی", "سلاح", "سلاخی", "سال")
        val trimmed = MirzaSuggestionsPolicy.trim(many, highlightedIndex = 1)
        assertEquals(3, trimmed.suggestions.size)
        assertEquals(listOf("سلام", "سلامت", "سلامتی"), trimmed.suggestions)
        assertEquals(1, trimmed.highlightedIndex)

        // Highlight past index 2 is safely cleared instead of going out of bounds.
        val clamped = MirzaSuggestionsPolicy.trim(many, highlightedIndex = 4)
        assertEquals(3, clamped.suggestions.size)
        assertEquals(-1, clamped.highlightedIndex)

        // Fewer than 3 suggestions are kept intact.
        val two = MirzaSuggestionsPolicy.trim(listOf("کتاب", "کتاب‌ها"), highlightedIndex = 0)
        assertEquals(2, two.suggestions.size)
        assertEquals(0, two.highlightedIndex)

        // Empty list stays empty.
        val empty = MirzaSuggestionsPolicy.trim(emptyList(), highlightedIndex = 0)
        assertTrue(empty.suggestions.isEmpty())
        assertEquals(-1, empty.highlightedIndex)
    }

    @Test
    fun `default top toolbar has strictly 5 buttons with mic pinned`() {
        assertEquals(5, MirzaToolbarSpec.DEFAULT_ACTIONS.size)
        assertEquals(
            // Owner, 28 Nov: «⋯» moved to the left edge, as on the voice screen.
            listOf(
                ToolbarAction.MORE,
                ToolbarAction.EMOJI,
                ToolbarAction.CLIPBOARD,
                ToolbarAction.AI,
                ToolbarAction.MIC,
            ),
            MirzaToolbarSpec.DEFAULT_ACTIONS,
        )
        assertTrue(MirzaToolbarSpec.OVERFLOW_ACTIONS.contains(OverflowAction.ONE_HANDED))
        assertTrue(MirzaToolbarSpec.OVERFLOW_ACTIONS.contains(OverflowAction.UNDO))
        assertTrue(MirzaToolbarSpec.OVERFLOW_ACTIONS.contains(OverflowAction.REDO))
        assertTrue(MirzaToolbarSpec.OVERFLOW_ACTIONS.contains(OverflowAction.INCOGNITO))
        assertTrue(MirzaToolbarSpec.OVERFLOW_ACTIONS.contains(OverflowAction.TEXT_SELECT))
        // Owner, 24 Nov: the AI button took the settings button's place; settings lives in «بیشتر».
        assertTrue(MirzaToolbarSpec.OVERFLOW_ACTIONS.contains(OverflowAction.SETTINGS))
    }

    /** Owner, 24 Nov: with no suggestions the bar shows its buttons; an emptied field never keeps old suggestions. */
    @Test
    fun `top bar shows its buttons in an empty field`() {
        assertTrue(MirzaTopBarPolicy.showSuggestions(3, cursorAtStart = false))
        assertFalse(MirzaTopBarPolicy.showSuggestions(0, cursorAtStart = false))
        assertFalse(MirzaTopBarPolicy.showSuggestions(3, cursorAtStart = true))
    }

    /**
     * Owner, 24 Nov: "the keyboard's own inner menus must go; I reached them from the emoji settings". The emoji page
     * is Mirza's own (no settings button), and every way into the engine's settings screen opens Mirza's settings.
     */
    @Test
    fun `engine settings are never shown`() {
        val main = File("../ime/app/src/main/java/com/anysoftkeyboard/ui/settings/MainSettingsActivity.java").readText()
        assertTrue(main.contains("sMirzaSettings"))
        assertTrue(File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardApp.kt").readText().contains("MainSettingsActivity.sMirzaSettings ="))
        val service = File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardService.kt").readText()
        assertFalse(service.contains("MainSettingsActivity"))
        assertFalse("emoji opens Mirza's page", service.contains("QUICK_TEXT_POPUP"))
        assertTrue(File("../ime/app/src/main/res/layout/quick_text_general_actions.xml").readText()
            .contains("quick_keys_popup_quick_keys_settings\"\n        android:visibility=\"gone\""))
    }

    /** Owner, 24 Nov: "the emoji need work". Recent emoji first and capped; the shipped list has every group, no skin tones. */
    @Test
    fun `emoji page lists groups and remembers recent ones`() {
        assertEquals(listOf("😀", "👍"), MirzaEmoji.remember(listOf("👍", "😀"), "😀"))
        assertEquals(MirzaEmoji.MAX_RECENT, (1..60).fold(emptyList<String>()) { r, i -> MirzaEmoji.remember(r, "e$i") }.size)
        val groups = MirzaEmoji.parse(File("src/main/assets/emoji.tsv").readText())
        for ((key, _, _) in MirzaEmoji.TABS.drop(1)) assertTrue(key, groups[key].orEmpty().size > 50)
        assertEquals(listOf("😀", "👍"), MirzaEmoji.togglePin(listOf("😀"), "👍"))
        assertEquals(listOf("👍"), MirzaEmoji.togglePin(listOf("😀", "👍"), "😀"))
        val full = (1..MirzaEmoji.MAX_PINNED).map { "e$it" }
        assertEquals(full, MirzaEmoji.togglePin(full, "new"))
        assertEquals("😀", groups["smileys"]!!.first())
        val tones = (0x1F3FB..0x1F3FF).map { String(Character.toChars(it)) }
        assertTrue(groups.values.flatten().none { e -> tones.any { e.contains(it) } })
    }

    @Test
    fun `persian layout matches samsung 10-key specification and covers all 32 persian letters`() {
        val candidates = listOf(
            File("../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
            File("addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
            File("fullkeyboard/addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
        )
        val xmlFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate persian_qwerty.xml from ${File(".").absolutePath}")

        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(xmlFile)
        // Persian has no uppercase; auto-cap must stay off so the keyboard never opens shifted.
        val autoCap = doc.documentElement.getAttributeNS("http://schemas.android.com/apk/res-auto", "autoCap")
        assertEquals("Persian layout must disable autoCap", "false", autoCap)
        val rows = doc.getElementsByTagName("Row")
        assertEquals("Expected 5 rows (numbers + 3 letter rows + bottom row)", 5, rows.length)

        fun rowLabels(rowIdx: Int): List<String> {
            val row = rows.item(rowIdx) as org.w3c.dom.Element
            val keys = row.getElementsByTagName("Key")
            return (0 until keys.length).map { i ->
                val el = keys.item(i) as org.w3c.dom.Element
                el.getAttributeNS("http://schemas.android.com/apk/res/android", "keyLabel")
                    .ifEmpty { el.getAttributeNS("http://schemas.android.com/apk/res/android", "codes") }
            }
        }

        // Row 0: Persian digits ۱..۰
        assertEquals(listOf("۱", "۲", "۳", "۴", "۵", "۶", "۷", "۸", "۹", "۰"), rowLabels(0))
        // Row 1 (LTR in XML = RTL چ ج ح خ ه ع ف ق ث ص)
        assertEquals(listOf("ص", "ث", "ق", "ف", "ع", "ه", "خ", "ح", "ج", "چ"), rowLabels(1))
        // Row 2 (LTR in XML = RTL پ م ن ت ا ل ب ی س ش)
        assertEquals(listOf("ش", "س", "ی", "ب", "ل", "ا", "ت", "ن", "م", "پ"), rowLabels(2))
        // Row 3 (LTR in XML = Shift, ط ز ر د و ک گ, Backspace)
        assertEquals(listOf("-1", "ط", "ز", "ر", "د", "و", "ک", "گ", "-5"), rowLabels(3))

        // Every row's key widths sum cleanly to 100%p (row 3: 15%p shift, 7 x 10%p letters, 15%p backspace).
        for (r in 0 until rows.length) {
            val row = rows.item(r) as org.w3c.dom.Element
            val defaultWidth = row.getAttributeNS("http://schemas.android.com/apk/res/android", "keyWidth")
                .removeSuffix("%p").toDoubleOrNull() ?: 10.0
            val keys = row.getElementsByTagName("Key")
            var total = 0.0
            for (i in 0 until keys.length) {
                val el = keys.item(i) as org.w3c.dom.Element
                val w = el.getAttributeNS("http://schemas.android.com/apk/res/android", "keyWidth")
                    .removeSuffix("%p").toDoubleOrNull() ?: defaultWidth
                total += w + (el.getAttributeNS("http://schemas.android.com/apk/res/android", "horizontalGap")
                    .removeSuffix("%p").toDoubleOrNull() ?: 0.0)
            }
            assertEquals("Row $r widths should sum to 100%p", 100.0, total, 0.01)
        }

        // All 32 Persian letters must be reachable via keyLabel or popupCharacters.
        val allReachable = StringBuilder()
        val allKeys = doc.getElementsByTagName("Key")
        val codes = mutableListOf<String>()
        val labels = mutableListOf<String>()
        val icons = mutableListOf<String>()
        for (i in 0 until allKeys.length) {
            val el = allKeys.item(i) as org.w3c.dom.Element
            allReachable.append(el.getAttributeNS("http://schemas.android.com/apk/res/android", "keyLabel"))
            allReachable.append(el.getAttributeNS("http://schemas.android.com/apk/res/android", "popupCharacters"))
            codes += el.getAttributeNS("http://schemas.android.com/apk/res/android", "codes")
            labels += el.getAttributeNS("http://schemas.android.com/apk/res/android", "keyLabel")
            icons += el.getAttributeNS("http://schemas.android.com/apk/res/android", "keyIcon")
        }
        val persianAlphabet = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"
        for (ch in persianAlphabet) {
            assertTrue("Missing Persian letter '$ch' from layout", allReachable.contains(ch))
        }
        // Owner, 24 Nov (Samsung's keyboard as the model; replaces 22 Nov "no separate key"): the half-space key sits
        // right of the space bar with Samsung's mark «◂|▸», never the «›‹» label the owner read as a wrong key.
        // Owner, 27 Nov: the text «◂|▸» looked "messy and ugly" (three fonts), so the same mark is one drawn icon.
        val zwnj = codes.indexOf("8204")
        assertTrue("half-space key on the layout", zwnj > 0)
        assertEquals("right after the space bar", "@integer/key_code_space", codes[zwnj - 1])
        assertEquals("no text label", "", labels[zwnj])
        assertEquals("@drawable/mirza_key_half_space", icons[zwnj])
        val mark = File(xmlFile.parentFile.parentFile, "drawable/mirza_key_half_space.xml").readText()
        assertTrue("the mark: a middle bar", mark.contains("M11,5.5h2v13h-2z"))
        assertTrue("the mark: ◂ left of the bar", mark.contains("M8.5,8.5v7L4,12z"))
        assertTrue("the mark: ▸ right of the bar", mark.contains("M15.5,8.5v7L20,12z"))
        val spacePopup = File(xmlFile.parentFile, "popup_qwerty_space.xml").readText()
        assertTrue("half-space (8204) on the space bar's long press", spacePopup.contains("android:codes=\"8204\""))
    }

    @Test
    fun `persian dictionary has real frequency rankings for common persian words`() {
        val candidates = listOf(
            File("../addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml"),
            File("addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml"),
            File("fullkeyboard/addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml"),
        )
        val xmlFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate PersianPrebuild.xml")

        val text = xmlFile.readText()
        fun freqOf(word: String): Int {
            val match = Regex("""<w f="(\d+)">${Regex.escape(word)}</w>""").find(text)
            return match?.groupValues?.get(1)?.toInt() ?: 0
        }
        assertTrue("«سلام» must have high frequency (>200), got ${freqOf("سلام")}", freqOf("سلام") > 200)
        assertTrue("«سلامت» must have high frequency (>180), got ${freqOf("سلامت")}", freqOf("سلامت") > 180)
        assertTrue("«خوبی» must have high frequency (>180), got ${freqOf("خوبی")}", freqOf("خوبی") > 180)
        assertTrue("«کتاب» must have high frequency (>180), got ${freqOf("کتاب")}", freqOf("کتاب") > 180)
        assertTrue("«می‌خواهم» must have high frequency (>180), got ${freqOf("می‌خواهم")}", freqOf("می‌خواهم") > 180)
        assertTrue("«سلام» must outrank obscure «سلخ»", freqOf("سلام") > freqOf("سلخ") + 100)
        // Swipe «آذر» (ا-د-ر) found «اذر» (a misspelling, freq 33) and nothing for «آذر»: the misspelling is not a word.
        assertEquals("misspelling «اذر» must not be in the word list", 0, freqOf("اذر"))
        assertTrue("«آذر» must stay in the word list", freqOf("آذر") > 0)
    }

    @Test
    fun `mirza modern light and dark themes are registered`() {
        val candidates = listOf(
            File("../ime/addons/keyboard_themes/src/main/res/xml/keyboard_themes.xml"),
            File("ime/addons/keyboard_themes/src/main/res/xml/keyboard_themes.xml"),
            File("fullkeyboard/ime/addons/keyboard_themes/src/main/res/xml/keyboard_themes.xml"),
        )
        val xmlFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate keyboard_themes.xml")
        val content = xmlFile.readText()
        assertTrue(content.contains(MirzaFullKeyboardApp.THEME_MIRZA_DARK))
        assertTrue(content.contains(MirzaFullKeyboardApp.THEME_MIRZA_LIGHT))
    }

    /** Owner, 22 Nov: "why are the numbers shorter?" The number row is as tall as the letter rows, as on Samsung's. */
    @Test
    fun `persian number row is as tall as the letter rows`() {
        val xml = listOf(
            File("../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
            File("addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
            File("fullkeyboard/addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
        ).firstOrNull { it.isFile }?.readText() ?: error("persian_qwerty.xml not found")
        val firstRow = Regex("<Row[^>]*>").find(xml)!!.value
        assertFalse("number row must not be short: $firstRow", firstRow.contains("key_short_height"))
    }

    /** Owner, 22 Nov: the Arabic keys touched each other. A layout must not fix its own key size or zero gaps. */
    @Test
    fun `arabic layout keeps the theme's key size and gaps`() {
        val xml = listOf(
            File("../addons/languages/arabic/pack/src/main/res/xml/arabic_qwerty.xml"),
            File("addons/languages/arabic/pack/src/main/res/xml/arabic_qwerty.xml"),
            File("fullkeyboard/addons/languages/arabic/pack/src/main/res/xml/arabic_qwerty.xml"),
        ).firstOrNull { it.isFile }?.readText() ?: error("arabic_qwerty.xml not found")
        assertFalse("no zero gaps", Regex("Gap=\"0").containsMatchIn(xml))
        assertFalse("no fixed key height", Regex("keyHeight=\"[0-9]").containsMatchIn(xml))
    }

    /**
     * Owner, 22 Nov: "why are the key heights unequal again?" The number row added above Arabic and English is not the
     * engine's half-height row. Owner, 4 Dec: it has the Persian number row's height (mirza_number_row_height), shorter
     * than the letters on purpose and the same in every language (MirzaKeyLayoutTest holds the rows equal across languages).
     */
    @Test
    fun `number row added above arabic and english keys is full height`() {
        for (name in listOf("ext_kbd_top_row_numbers.xml", "ext_kbd_top_row_numbers_simple.xml", "ext_kbd_top_row_numbers_alt.xml")) {
            val xml = listOf(File("../ime/app/src/main/res/xml/$name"), File("ime/app/src/main/res/xml/$name"))
                .firstOrNull { it.isFile }?.readText() ?: error("$name not found")
            assertFalse("$name must not be short", xml.contains("key_short_height"))
        }
    }

    /** Owner, 24 Nov: Google Play Protect refused to install the test build. The floating button stays in the code but
     *  is switched off by default (its accessibility service and overlay permission leave the release), and the
     *  keyboard does not ask for contacts. */
    @Test
    fun `release switches the floating button off by default and drops contacts`() {
        val gradle = File("build.gradle").readText()
        assertTrue("floatingButton flag defaults to off",
            gradle.contains("gradleProperty('floatingButton').getOrElse('false')"))
        assertTrue("release adds the voice keyboard's noFloating manifest",
            gradle.contains("addStaticManifestFile(\"\${kb}/src/noFloating/AndroidManifest.xml\")"))
        val noFloating = File("../../keyboard/src/noFloating/AndroidManifest.xml").readText()
        for (name in listOf("SYSTEM_ALERT_WINDOW", "FlowAccessibilityService", "FlowBubbleService")) {
            assertTrue("noFloating removes $name", Regex(Regex.escape(name) + "\"\\s+tools:node=\"remove\"").containsMatchIn(noFloating))
        }
        // Owner, 20 Dec: store builds offer contact names (opt-in); the site build still drops the permission.
        assertTrue("contacts permission removed from the site build",
            File("src/selfUpdate/AndroidManifest.xml").readText().contains("READ_CONTACTS\" tools:node=\"remove\""))
    }

    /** Owner, 24 Nov: the keyboard's own settings choose which languages are on. The last one cannot be switched off. */
    @Test
    fun `keyboard languages are persian english arabic and the last one stays on`() {
        assertEquals(listOf("فارسی", "انگلیسی", "عربی", "آلمانی", "اردو", "اسپانیایی", "اندونزیایی", "اوکراینی", "ایتالیایی", "پرتغالی", "پشتو", "ترکی آذربایجانی", "ترکی استانبولی", "چکی", "روسی", "رومانیایی", "سوئدی", "عبری", "فرانسوی", "کردی سورانی", "لهستانی", "هلندی", "هندی", "یونانی"), MirzaLanguages.ALL.map { it.name })
        val fa = MirzaLanguages.ALL[0].id
        val en = MirzaLanguages.ALL[1].id
        assertTrue(MirzaLanguages.canTurnOff(fa, listOf(fa, en)))
        assertFalse(MirzaLanguages.canTurnOff(fa, listOf(fa)))
        assertFalse("other add-ons do not count as a language", MirzaLanguages.canTurnOff(fa, listOf(fa, "some-other-addon")))
        assertTrue("a language that is off can always be changed", MirzaLanguages.canTurnOff(en, listOf(fa)))
    }

    /** Owner, 24 Nov: the keys settings. Auto-correct maps to the engine's values; the number row's two top rows. */
    @Test
    fun `keys settings map to the keyboard engine's values`() {
        assertEquals("none", MirzaAutoCorrect.valueFor(false))
        assertTrue(MirzaAutoCorrect.isOn(MirzaAutoCorrect.valueFor(true)))
        assertFalse(MirzaAutoCorrect.isOn("none"))
        assertEquals(MirzaNumberRow.TOP_ROW_NUMBERS, MirzaNumberRow.topRowFor(true))
        assertEquals(MirzaNumberRow.TOP_ROW_NONE, MirzaNumberRow.topRowFor(false))
        assertEquals(listOf(85, 100, 115), MirzaKeyboardHeight.PERCENTS)
        assertEquals(1, MirzaKeyboardHeight.indexOf(100))
        assertEquals(2, MirzaKeyboardHeight.indexOf(130))
        assertEquals(0, MirzaKeyboardHeight.indexOf(40))
    }

    /** Owner, 24 Nov: the Persian number row follows «ردیف عدد»; it is marked for the engine, which hides it when off. */
    @Test
    fun `persian number row is marked so the setting can hide it`() {
        val xml = listOf(
            File("../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
            File("addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml"),
        ).firstOrNull { it.isFile }?.readText() ?: error("persian_qwerty.xml not found")
        val firstRow = Regex("<Row[^>]*>").find(xml)!!.value
        assertTrue(firstRow, firstRow.contains("@integer/mirza_row_mode_number_row"))
        val engine = File("../ime/app/src/main/java/com/anysoftkeyboard/keyboards/Keyboard.java").readText()
        assertTrue(engine.contains("if (mode == MIRZA_ROW_MODE_NUMBER_ROW) return sMirzaNumberRowShown;"))
        val value = File("../addons/languages/persian/pack/src/main/res/values/mirza_rows.xml").readText()
        assertTrue(value.contains(">101<"))
    }

    /** Owner, 24 Nov: personal words are single words. */
    @Test
    fun `personal dictionary accepts single words only`() {
        assertTrue(UserWords.isValid("میرزا"))
        assertFalse(UserWords.isValid(""))
        assertFalse(UserWords.isValid("دو کلمه"))
        assertFalse(UserWords.isValid("x".repeat(49)))
        assertEquals(listOf("a", "b"), UserWords.sorted(listOf("b", "a", "b")))
    }

    /** Owner, 24 Nov: other languages are shown as «به‌زودی» and each tap is counted; the event carries only the code. */
    @Test
    fun `coming soon languages send only the language code`() {
        val codes = MirzaRequestedLanguages.ALL.map { it.first }
        assertEquals(codes.distinct(), codes)
        assertFalse("Persian, English, Arabic, Turkish and the added packs are real, not coming soon", codes.any { it in listOf("fa", "en", "ar", "tr", "de", "fr", "ru", "az", "ur", "ps", "ckb") })
        assertEquals("keyboard_language_request", MirzaRequestedLanguages.EVENT)
        assertEquals(mapOf("language" to "xx"), MirzaRequestedLanguages.props("xx"))
        assertTrue("no language is coming soon any more: the settings section stays hidden", codes.isEmpty())
    }

    /** Persian weaknesses (24 Nov): «میروم» offers «می‌روم» next to the typed word, and space writes it. */
    @Test
    fun `half-space spelling is offered and picked on space`() {
        val list = mutableListOf<CharSequence>("میروم", "میروند", "مقاوم")
        val pick = MirzaHalfSpace.rewrite("می\u200cروم", "میروم", list, highlighted = -1, autoCorrect = true)
        assertEquals(listOf("میروم", "می\u200cروم", "میروند", "مقاوم"), list.map { it.toString() })
        assertEquals(1, pick)
        val off = mutableListOf<CharSequence>("میروم", "می\u200cروم")
        assertEquals("auto-correct off: offered, not picked", -1, MirzaHalfSpace.rewrite("می\u200cروم", "میروم", off, 0, autoCorrect = false))
        assertEquals("no duplicate", listOf("میروم", "می\u200cروم"), off.map { it.toString() })
        val other = mutableListOf<CharSequence>("سلام")
        assertEquals(0, MirzaHalfSpace.rewrite(null, "سلام", other, 0, autoCorrect = true))
        assertEquals(listOf("سلام"), other.map { it.toString() })
    }

    /** The shipped pairs and word list: every half-space follows a joining letter; no junk like «د‌ر» is left. */
    @Test
    fun `persian word list and half-space pairs are clean`() {
        val zwnj = '\u200c'
        val nonJoining = "اآأإدذرزژوؤةءۀ"
        fun valid(w: String) = w.indices.filter { w[it] == zwnj }.all { it > 0 && it < w.length - 1 && w[it - 1] !in nonJoining }
        val pairs = MirzaHalfSpace.parse(File("src/main/assets/persian_halfspace.tsv").readText())
        assertTrue(pairs.size > 1000)
        for ((joined, target) in pairs) {
            assertEquals(joined, target.replace(zwnj.toString(), ""))
            assertTrue(target, valid(target))
        }
        assertEquals("می\u200cخوام", pairs["میخوام"])
        assertEquals("کتاب\u200cها", pairs["کتابها"])
        for (notVerb in listOf("میز", "میان", "میلیون", "میرزا", "تنها", "کشورها")) assertFalse(notVerb, notVerb in pairs)
        val words = Regex("<w f=\"\\d+\">([^<]+)</w>").findAll(
            File("../addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml").readText(),
        ).map { it.groupValues[1] }.toList()
        assertTrue(words.none { it.contains(zwnj) && !valid(it) })
        assertFalse("joined verb removed", "میروم" in words)
        assertTrue("در" in words && "می\u200cروم" in words)
    }

    /** Persian weaknesses (24 Nov): Arabic «ي ى ك» look like Persian «ی ک» but break search; the Persian keys never type them. */
    @Test
    fun `persian layout never types arabic yeh or kaf`() {
        val xml = File("../addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml").readText()
        for (code in listOf(1610, 1609, 1603)) {
            assertFalse("code $code", Regex("&#$code;|\"$code\"|${code.toChar()}").containsMatchIn(xml))
        }
    }

    /** Persian weaknesses (24 Nov, owner: start next-word suggestions): after a word the strip offers what usually follows. */
    @Test
    fun `next words come from the table, at most what the strip asks for`() {
        val table = MirzaNextWords.Table(MirzaNextWords.parse("سلام\tخوبی علیکم دوست\nمی\u200cروم\tخانه\n"))
        assertEquals(listOf("خوبی", "علیکم"), table.getNextWords("سلام", 2, 0).toList())
        assertEquals(listOf("خانه"), table.getNextWords("می\u200cروم", 5, 0).toList())
        assertTrue(table.getNextWords("ناشناخته", 5, 0).none())
    }

    /** The shipped table: common Persian words have next words; every word is a clean list word, never a joined spelling. */
    @Test
    fun `persian next-word table is clean`() {
        val table = MirzaNextWords.parse(File("src/main/assets/persian_nextwords.tsv").readText())
        val words = Regex("<w f=\"\\d+\">([^<]+)</w>").findAll(
            File("../addons/languages/persian/pack/dictionary/prebuilt/PersianPrebuild.xml").readText(),
        ).map { it.groupValues[1] }.toSet()
        val joined = MirzaHalfSpace.parse(File("src/main/assets/persian_halfspace.tsv").readText()).keys
        assertTrue(table.size > 5000)
        for (common in listOf("سلام", "به", "از", "می\u200cخواهم", "خیلی")) assertTrue(common, table[common].orEmpty().isNotEmpty())
        for ((word, next) in table) {
            assertTrue(word, word in words)
            assertTrue(word, next.size in 1..5)
            for (n in next) {
                assertTrue("$word -> $n", n in words && n.length >= 2 && n !in joined)
            }
        }
    }

    /** Spec س (owner, 24 Nov: "a bit slow"): the speed meter's median and worst 5%, and the usage event it sends. */
    @Test
    fun `speed meter reports median and worst five percent`() {
        val values = LongArray(100) { (it + 1).toLong() } // 1..100 ms
        val s = com.anysoftkeyboard.mirza.MirzaSpeed.stats(values, 100)
        assertEquals(listOf(100L, 50L, 95L), s.toList())
        assertEquals(listOf(0L, 0L, 0L), com.anysoftkeyboard.mirza.MirzaSpeed.stats(LongArray(4), 0).toList())
        // Only the last 256 kept: a count past the buffer still reads the buffer.
        assertEquals(300L, com.anysoftkeyboard.mirza.MirzaSpeed.stats(LongArray(256) { 7 }, 300)[0])
        val stats = Array(5) { longArrayOf(0, 0, 0) }
        stats[1] = longArrayOf(200, 21, 48)
        val props = MirzaSpeedReport.props(stats, longArrayOf(1000, 12))
        assertEquals(mapOf("char_written_p50" to 21L, "char_written_p95" to 48L, "slow_frames_pct" to 1.2), props)
    }

    /**
     * Spec س (24 Nov trace): ASK opened or moved a window for every key preview, the biggest cost of a key press.
     * The letter above a key is drawn in one overlay window that stays open.
     */
    @Test
    fun `key preview uses the one-window overlay`() {
        val effects = File("../ime/app/src/main/java/com/anysoftkeyboard/ime/AnySoftKeyboardPressEffects.java").readText()
        assertTrue(effects.contains("new com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay(this)"))
        val overlay = File("../ime/app/src/main/java/com/anysoftkeyboard/keyboards/views/preview/MirzaKeyPreviewOverlay.java").readText()
        assertFalse("no window move per press", Regex("void show\\(.*?\\n  }", RegexOption.DOT_MATCHES_ALL).find(overlay)!!.value.contains("update("))
    }
}

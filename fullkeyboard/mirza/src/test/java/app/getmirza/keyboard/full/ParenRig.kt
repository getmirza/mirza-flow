package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.AnyPopupKeyboard
import com.anysoftkeyboard.keyboards.GenericKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * Shared machinery of the parentheses matrix (MirzaParenthesesMatrixTest, MirzaParenthesesTouchTest): the
 * configurations of the keyboard (profile, the three layout settings, the bottom row), the pages, and the list of
 * every key and popup that types a parenthesis, built from the keyboards themselves and not by hand.
 */
class ParenRig(val kb: KeyboardHarness, val context: Context) {

    /** One state of the keyboard's settings. [explicit] null: the profile's own defaults (what a first install gets). */
    data class Cfg(val name: String, val preset: MirzaKeyboardProfile.Preset, val explicit: Triple<Boolean, Boolean, Boolean>?, val bottomRow: String? = null) {
        val spaceSlide get() = explicit?.first ?: (preset == MirzaKeyboardProfile.Preset.SAMSUNG)
        val fullPersian get() = explicit?.second ?: (preset == MirzaKeyboardProfile.Preset.GOOGLE)
        val borders get() = explicit?.third ?: (preset == MirzaKeyboardProfile.Preset.SAMSUNG)
    }

    /** The key of a road is not on the page shown (the page changed since the road was listed). */
    class RoadGone(message: String) : RuntimeException(message)

    enum class Page { LETTERS, SYMBOLS_1, SYMBOLS_2, CODE }

    /** How a key or popup types a bracket. */
    enum class How { CODE, SHIFTED, POPUP_CHAR, POPUP_XML, TEXT }

    /** One way to type a bracket on one page. [type] performs it (the page is shown first by the caller). */
    data class Road(
        val lang: String, val page: Page, val pageId: String, val keyLabel: String, val keyCode: Int, val how: How, val ch: Char,
        val type: () -> Unit,
    ) {
        val name get() = "$lang/$page[$pageId] key «$keyLabel»($keyCode) $how «$ch»"
    }

    // ---- configurations -------------------------------------------------------------------------------------------

    private val prefKeys = listOf("mirza_detected_preset", "mirza_space_language", "mirza_persian_full_layout", "mirza_key_borders")

    fun clearProfilePrefs() {
        val ed = DirectBootAwareSharedPreferences.create(context).edit()
        ed.remove("mirza_paren_by_key_shape_2")
        prefKeys.forEach { ed.remove(it) }
        ed.apply()
    }

    /**
     * Puts the settings in the state of [cfg], and rebuilds the keyboard. [fresh]: as after the keyboard's process
     * starts (a new service), which is what a first install or a restart sees; a setting changed under a running
     * service keeps the swipe decoders of the old layout.
     */
    private var started = false

    /** The «پرانتز مطابق شکل کلید» setting for the next [apply] (on here: the matrix checks the rule of case 14; the app's default is off since 10 Dec, case 15). */
    var parenByKey = true

    fun apply(cfg: Cfg, fresh: Boolean = false) {
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, cfg.preset)
        if (cfg.explicit == null) {
            MirzaSpaceLanguage.load(context); MirzaPersianLayout.load(context); MirzaKeyBorders.load(context)
        } else {
            MirzaSpaceLanguage.set(context, cfg.explicit.first)
            MirzaPersianLayout.set(context, cfg.explicit.second)
            MirzaKeyBorders.set(context, cfg.explicit.third)
        }
        MirzaParenByKey.set(context, parenByKey)
        val factory = AnyApplication.getBottomRowFactory(context)
        if (cfg.bottomRow != null) factory.setAddOnEnabled(cfg.bottomRow, true)
        if (!started) { started = true; kb.start(); primeSwipe() } else kb.closeAndOpen()
        // The settings really took effect: a test of a layout that is not shown tests nothing.
        letters("fa")
        val codes = kb.service.keys().keys.map { it.primaryCode }.toSet()
        assertEquals("${cfg.name}: Persian layout is full (no Shift) = ${cfg.fullPersian}", cfg.fullPersian, KeyCodes.SHIFT !in codes)
        assertEquals("${cfg.name}: space slide hides the language key = ${cfg.spaceSlide}", cfg.spaceSlide, KeyCodes.MODE_ALPHABET !in codes)
        assertEquals("${cfg.name}: key borders", cfg.borders, AnyKeyboardViewBase.sMirzaShowKeyBorders)
    }

    /** Back to what every other test expects. */
    fun restore() {
        parenByKey = true
        MirzaParenByKey.set(context, true)
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.load(context); MirzaPersianLayout.load(context); MirzaKeyBorders.load(context)
        MirzaTouchAreas.sDriftX = 0; MirzaTouchAreas.sDriftY = 0
        KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = if (MirzaPersianLayout.full) app.getmirza.keyboard.R.xml.persian_qwerty_full else 0
    }

    companion object {
        /** The two profiles' own defaults and the eight explicit states of the three settings, in each profile. */
        fun settingsConfigs(): List<Cfg> {
            val out = ArrayList<Cfg>()
            for (p in MirzaKeyboardProfile.Preset.entries) {
                out += Cfg("${p.name.lowercase()}-default", p, null)
                for (space in listOf(true, false)) for (full in listOf(false, true)) for (borders in listOf(true, false)) {
                    out += Cfg("${p.name.lowercase()}-space${if (space) "Slide" else "Globe"}-${if (full) "full32" else "shift"}-${if (borders) "frame" else "bare"}", p, Triple(space, full, borders))
                }
            }
            return out
        }
    }

    // ---- pages ----------------------------------------------------------------------------------------------------

    fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    fun isSymbols() = kb.service.keys() is GenericKeyboard
    fun keys(): List<Keyboard.Key> = kb.service.keys().keys

    /** The letters of [lang] ("fa", "en", "ar") are shown. */
    fun letters(lang: String) {
        if (isSymbols() && kb.service.keys().keyboardId != PHONE_ID) kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        repeat(4) { if (isSymbols() || language() != lang) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("letters of $lang shown: ${language()} ${kb.service.keys().keyboardId}", !isSymbols() && language() == lang)
    }

    private val PHONE_ID = "phone_symbols_keyboard"

    /** Shows [page] of [lang]. Returns the id of the keyboard now shown. */
    fun show(lang: String, page: Page): String {
        letters(lang)
        when (page) {
            Page.LETTERS -> {}
            Page.SYMBOLS_1 -> kb.press(KeyCodes.MODE_SYMBOLS)
            Page.SYMBOLS_2 -> { kb.press(KeyCodes.MODE_SYMBOLS); kb.press(KeyCodes.MODE_SYMBOLS) }
            Page.CODE -> { kb.service.onKey(MirzaCodeKeys.CODE_PAGE, null, 0, intArrayOf(MirzaCodeKeys.CODE_PAGE), true); kb.idle() }
        }
        if (page != Page.LETTERS) assertTrue("$lang $page is a symbols-type page", isSymbols())
        if (page == Page.CODE) assertEquals(com.anysoftkeyboard.keyboards.KeyboardSwitcher.MIRZA_CODE_PAGE_ID, kb.service.keys().keyboardId)
        return kb.service.keys().keyboardId
    }

    /** The English letters are shown and the swipe decoder holds the test word list, so a swipe gives a word. */
    /** The first load of the swipe decoder is slow; do it once, here, so no test case waits for it. */
    private fun primeSwipe() {
        kb.open(Field.TEXT.info())
        for (i in 0 until 3) if (swipeEnglish("they")) break
        kb.field.appReplace(""); kb.idle()
    }

    fun swipeEnglish(word: String): Boolean {
        letters("en")
        kb.settle()
        val cls = com.anysoftkeyboard.ime.AnySoftKeyboardWithGestureTyping::class.java
        val ready = cls.getDeclaredField("mDetectorReady").apply { isAccessible = true }
        val detector = cls.getDeclaredField("mCurrentGestureDetector").apply { isAccessible = true }.get(kb.service) ?: return false
        val subject = detector.javaClass.getDeclaredField("mGenerateStateSubject").apply { isAccessible = true }.get(detector) as io.reactivex.subjects.ReplaySubject<*>
        // Give the decoder its words only while it holds none: loading them again while it loads, or after, leaves it «loading».
        if (subject.value == null || subject.value.toString() == "NOT_LOADED") kb.swipeReady()
        // The words load on the engine's worker thread; the harness' own wait (real time) until it says «loaded».
        if (subject.value.toString() == "LOADING") {
            try { kb.waitFor("the swipe decoder holds the test words") { ready.getBoolean(kb.service) } } catch (e: AssertionError) { println("DBG never ready state=${subject.value}"); return false }
        }
        // The first swipe of an input session may only say «swipe is not available yet» (the notice); try again.
        repeat(2) { if (kb.swipe(word, mustWrite = false)) return true }
        return false
    }

    // ---- inventory ------------------------------------------------------------------------------------------------

    fun isBracket(c: Int) = c == '('.code || c == ')'.code
    fun brackets(s: CharSequence?): String = s?.toString().orEmpty().filter { it == '(' || it == ')' }

    private object PopupDimens : com.anysoftkeyboard.keyboards.KeyboardDimens {
        override fun getKeyboardMaxWidth() = 1080
        override fun getKeyHorizontalGap() = 0f
        override fun getRowVerticalGap() = 0f
        override fun getNormalKeyHeight() = 100
        override fun getSmallKeyHeight() = 80
        override fun getLargeKeyHeight() = 120
        override fun getPaddingBottom() = 0f
    }

    /** What a key shows or types that mentions a bracket without typing one (a label like «- . () ,;» on a page key). */
    data class Mention(val page: String, val label: String, val code: Int)

    /**
     * Every way the page shown now types a bracket: the key's code, its shifted code, the characters of its popup,
     * the keys of an XML popup layout, and its text.
     */
    fun roads(lang: String, page: Page, mentions: MutableList<Mention>? = null, only: Set<How>? = null): List<Road> {
        val out = ArrayList<Road>()
        val keyboard = kb.service.keys()
        val pageId = keyboard.keyboardId
        for (key in keyboard.keys) {
            val label = key.label?.toString().orEmpty()
            val code = key.primaryCode
            val any = key as? AnyKeyboard.AnyKey
            fun onPage() { if (kb.service.keys().keys.none { it.primaryCode == code && it.label?.toString().orEmpty() == label }) throw RoadGone("$lang/$page: key «$label»($code) is not on the page now: ${kb.service.keys().keyboardId}") }
            val codes = (0 until key.getCodesCount()).map { key.getCodeAtIndex(it, false) }
            for (c in codes) if (isBracket(c)) out += Road(lang, page, pageId, label, code, How.CODE, c.toChar()) { onPage(); kb.press(c) }
            val shifted = if (key.getCodesCount() > 0) key.getCodeAtIndex(0, true) else 0
            if (isBracket(shifted) && shifted !in codes) out += Road(lang, page, pageId, label, code, How.SHIFTED, shifted.toChar()) { onPage(); kb.press(shifted) }
            for (c in brackets(key.popupCharacters)) out += Road(lang, page, pageId, label, code, How.POPUP_CHAR, c) { onPage(); kb.longPress(code, c) }
            if ((only == null || How.POPUP_XML in only) && key.popupCharacters.isNullOrEmpty() && key.popupResId != 0 && code != KeyCodes.MODE_SYMBOLS) {
                for (popupKey in popupXmlKeys(key)) for (i in 0 until popupKey.getCodesCount()) {
                    val c = popupKey.getCodeAtIndex(i, false)
                    if (isBracket(c)) out += Road(lang, page, pageId, label, code, How.POPUP_XML, c.toChar()) {
                        onPage()
                        kb.service.onPress(c)
                        kb.service.onKey(c, popupKey, 0, intArrayOf(c), true)
                        kb.service.onRelease(c)
                        kb.idle()
                    }
                }
            }
            for (t in listOfNotNull(any?.text, any?.typedText)) if (brackets(t).isNotEmpty()) {
                out += Road(lang, page, pageId, label, code, How.TEXT, brackets(t)[0]) { onPage(); kb.service.onText(key, t); kb.idle() }
            }
            // A key whose label names a bracket but types something else is only recorded.
            if (mentions != null && brackets(label).isNotEmpty() && codes.none { isBracket(it) }) mentions += Mention("$lang/$page[$pageId]", label, code)
        }
        return out
    }

    /**
     * The road of this kind that types [ch], the [ordinal]th of them on the page shown now (its keys can change with
     * the text: after a Latin digit the Persian number row shows Latin digits).
     */
    fun findRoad(lang: String, page: Page, how: How, ch: Char, ordinal: Int): Road =
        roads(lang, page, null, setOf(how)).filter { it.how == how && it.ch == ch }.getOrNull(ordinal)
            ?: throw RoadGone("$lang/$page: no $how road for «$ch» (#$ordinal) on ${kb.service.keys().keyboardId}")

    /** The keys of the XML popup layout a key opens (its `popupResId`), built as the view builds them. */
    fun popupXmlKeys(key: Keyboard.Key): List<Keyboard.Key> = runCatching {
        val addOn = com.anysoftkeyboard.addons.DefaultAddOn(context, context)
        AnyPopupKeyboard(addOn, context, key.popupResId, PopupDimens, "", null, null).keys
    }.getOrDefault(emptyList())

    /** The key labelled with [ch] that types [ch]. */
    fun keyLabelled(ch: Char): Keyboard.Key? = keys().firstOrNull { it.label?.toString() == ch.toString() && it.primaryCode == ch.code }

    // ---- fields ---------------------------------------------------------------------------------------------------

    enum class Field(val info: () -> EditorInfo, val ordinaryText: Boolean) {
        TEXT({ ed(EditorInfo.TYPE_CLASS_TEXT) }, true),
        MULTILINE({ ed(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES) }, true),
        URI({ ed(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI) }, false),
        EMAIL({ ed(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS) }, false),
        PASSWORD({ ed(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD) }, false),
        /** The app set the no-suggestions flag on a plain text field (a web editor). */
        NO_SUGGESTIONS({ ed(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS) }, false),
        PHONE({ ed(EditorInfo.TYPE_CLASS_PHONE) }, false),
        NUMBER({ ed(EditorInfo.TYPE_CLASS_NUMBER) }, false),
        ;

        /** The field has the letters (the others show a pad). */
        val hasLetters get() = this != PHONE && this != NUMBER

        /** Case 14: an ordinary text field (the keys follow the shape on right-to-left letters), not a password, address, e-mail, phone or number field. */
        val textKind get() = this == TEXT || this == MULTILINE || this == NO_SUGGESTIONS

        /** An address or e-mail field: the keys follow the shape only once the line is right to left (case 11). */
        val address get() = this == URI || this == EMAIL
    }
}

private fun ed(type: Int) = EditorInfo().apply { packageName = "org.telegram.messenger"; inputType = type; hintText = "پیام" }

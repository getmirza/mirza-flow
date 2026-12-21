package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Owner, 6 Dec 2026: Samsung-vs-Google smart first-install defaults and the 3 layout settings on «چیدمان و کلیدها»:
 * 1. Language switching: space-bar slide (Samsung, hides globe key) vs globe key (Google).
 * 2. Persian letters: Shift for 5 rare letters (Samsung) vs all 32 letters with no Shift (Google).
 * 3. Key borders: shown (Samsung) vs hidden (Google).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaKeyboardProfileTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        clearProfilePrefs()
    }

    @After
    fun tearDown() {
        runCatching { kb.stop() }
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        MirzaPreviewShape.load(context)
    }

    private fun clearProfilePrefs() {
        DirectBootAwareSharedPreferences.create(context).edit()
            .remove("mirza_detected_preset")
            .remove("mirza_space_language")
            .remove("mirza_persian_full_layout")
            .remove("mirza_key_borders")
            .remove("mirza_preview_shape")
            .apply()
    }

    @Test
    fun `detects Samsung vs Google preset including Gboard override on Samsung phones`() {
        assertEquals(
            MirzaKeyboardProfile.Preset.SAMSUNG,
            MirzaKeyboardProfile.detect("com.samsung.android.honeyboard/.service.HoneyBoardService", "samsung", "samsung"),
        )
        assertEquals(
            MirzaKeyboardProfile.Preset.GOOGLE,
            MirzaKeyboardProfile.detect("com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME", "samsung", "samsung"),
        )
        assertEquals(
            MirzaKeyboardProfile.Preset.GOOGLE,
            MirzaKeyboardProfile.detect("com.miui.inputmethod/.InputMethod", "Xiaomi", "Redmi"),
        )
        assertEquals(
            MirzaKeyboardProfile.Preset.GOOGLE,
            MirzaKeyboardProfile.detect(null, "Google", "google"),
        )
        assertEquals(
            MirzaKeyboardProfile.Preset.SAMSUNG,
            MirzaKeyboardProfile.detect("app.getmirza.keyboard/.MirzaService", "Xiaomi", "Redmi", ownPackage = "app.getmirza.keyboard"),
        )
    }

    @Test
    fun `Samsung and Google presets set all three defaults cleanly`() {
        // Samsung preset defaults
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        assertTrue("Samsung: space slide switches language", MirzaSpaceLanguage.isOn(context))
        assertFalse("Samsung: Shift + 5 rare letters", MirzaPersianLayout.isFull(context))
        assertTrue("Samsung: key borders ON", MirzaKeyBorders.isOn(context))
        assertEquals(0, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        assertTrue(AnyKeyboardViewBase.sMirzaShowKeyBorders)
        assertTrue(AnyKeyboardViewBase.sMirzaShowSpaceLanguageArrows)

        // Google preset defaults
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.GOOGLE)
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        assertFalse("Google: language globe key shown", MirzaSpaceLanguage.isOn(context))
        assertTrue("Google: all 32 Persian letters, no Shift", MirzaPersianLayout.isFull(context))
        assertFalse("Google: key borders OFF", MirzaKeyBorders.isOn(context))
        assertEquals(app.getmirza.keyboard.R.xml.persian_qwerty_full, KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId)
        assertFalse(AnyKeyboardViewBase.sMirzaShowKeyBorders)
        assertFalse(AnyKeyboardViewBase.sMirzaShowSpaceLanguageArrows)
    }

    @Test
    fun `full Persian layout exposes all 32 letters with no Shift key and language key follows space-language setting`() {
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.GOOGLE)
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        kb.start()
        kb.reopen()

        val fullKeys = kb.service.keys().keys
        val codes = fullKeys.map { it.primaryCode }.toSet()
        assertFalse("Google full Persian layout has no Shift key", KeyCodes.SHIFT in codes)
        assertTrue("Google preset shows language globe key", KeyCodes.MODE_ALPHABET in codes)
        val all32 = "ابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"
        for (ch in all32) {
            assertTrue("missing Persian letter '$ch' on full layout", ch.code in codes)
        }

        // Standalone toggle of Persian layout (true -> false -> true) updates the keyboard without touching any other pref.
        MirzaPersianLayout.set(context, false)
        kb.closeAndOpen()
        assertTrue("standalone toggle off restores Shift key", KeyCodes.SHIFT in kb.service.keys().keys.map { it.primaryCode })
        MirzaPersianLayout.set(context, true)
        kb.closeAndOpen()
        assertFalse("standalone toggle back on removes Shift key", KeyCodes.SHIFT in kb.service.keys().keys.map { it.primaryCode })

        // Switch to Samsung settings: Shift returns, globe key hides on Persian AND English, space arrows turn ON.
        MirzaPersianLayout.set(context, false)
        MirzaSpaceLanguage.set(context, true)
        kb.closeAndOpen()
        val samsungCodes = kb.service.keys().keys.map { it.primaryCode }.toSet()
        assertTrue("Samsung layout has Shift key", KeyCodes.SHIFT in samsungCodes)
        assertFalse("Samsung space-slide hides globe key on Persian", KeyCodes.MODE_ALPHABET in samsungCodes)
        assertTrue("Samsung space-slide shows space arrows", AnyKeyboardViewBase.sMirzaShowSpaceLanguageArrows)

        // Switch to English in Samsung mode: globe key must ALSO be hidden on English (ext_kbd_bottom_row_aosp).
        repeat(4) {
            if (!kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en")) {
                kb.press(KeyCodes.MODE_ALPHABET)
            }
        }
        assertTrue("switched to English", kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en"))
        val englishSamsungCodes = kb.service.keys().keys.map { it.primaryCode }.toSet()
        assertFalse("Samsung space-slide hides globe key on English too", KeyCodes.MODE_ALPHABET in englishSamsungCodes)

        // Switch back to Google mode on English: globe key returns, space arrows turn OFF.
        MirzaSpaceLanguage.set(context, false)
        kb.closeAndOpen()
        val englishGoogleCodes = kb.service.keys().keys.map { it.primaryCode }.toSet()
        assertTrue("Google mode shows globe key on English", KeyCodes.MODE_ALPHABET in englishGoogleCodes)
        assertFalse("Google mode hides space arrows", AnyKeyboardViewBase.sMirzaShowSpaceLanguageArrows)
    }

    @Test
    fun `all three settings appear on the Layout and Keys settings page`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val layoutPage = MirzaKeysSettings.sections(activity)[2].view!!
        val texts = kb.views(layoutPage).mapNotNull { (it as? TextView)?.text?.toString() }
        assertTrue("language switch setting: $texts", tr("روش تغییر زبان", "Language switching") in texts)
        assertTrue("Persian layout setting: $texts", tr("چیدمان حروف فارسی", "Persian letter layout") in texts)
        assertTrue("key borders setting: $texts", tr("کادر دور حروف", "Key borders") in texts)
    }

    /**
     * Owner, 13 Dec 2026 (card «چیدمان از روی کیبورد قبلی»): the settings show the templates Samsung, Google, Apple and
     * Custom. Picking one sets the three layout settings; changing one setting after that shows «سفارشی», and the change
     * stays after the keyboard is closed and opened again.
     */
    @Test
    fun `layout template picker sets the three settings and a later change shows custom and is kept`() {
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val page = MirzaKeysSettings.sections(activity)[2].view!!
        fun tap(label: String) {
            val view = kb.views(page).first { (it as? TextView)?.text?.toString() == label }
            view.performClick()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        val texts = kb.views(page).mapNotNull { (it as? TextView)?.text?.toString() }
        assertTrue("template picker on the page: $texts", tr("قالب چیدمان", "Layout template") in texts)
        for (name in listOf(tr("سامسونگ", "Samsung"), tr("گوگل", "Google"), tr("اپل", "Apple"), tr("سفارشی", "Custom"))) {
            assertTrue("template «$name» listed: $texts", name in texts)
        }
        assertEquals(MirzaKeyboardProfile.Template.SAMSUNG, MirzaKeyboardProfile.currentTemplate(context))

        tap(tr("اپل", "Apple"))
        assertEquals(MirzaKeyboardProfile.Template.APPLE, MirzaKeyboardProfile.currentTemplate(context))
        assertFalse("Apple: language key", MirzaSpaceLanguage.isOn(context))
        assertTrue("Apple: all letters", MirzaPersianLayout.isFull(context))
        assertTrue("Apple: boxed keys", MirzaKeyBorders.isOn(context))

        tap(tr("گوگل", "Google"))
        assertEquals(MirzaKeyboardProfile.Template.GOOGLE, MirzaKeyboardProfile.currentTemplate(context))
        assertFalse("Google: no key borders", MirzaKeyBorders.isOn(context))

        // One change after the template: the picker reads «سفارشی».
        tap(tr("با شیفت", "With Shift"))
        assertEquals(null, MirzaKeyboardProfile.currentTemplate(context))
        assertFalse(MirzaPersianLayout.isFull(context))

        // Close and open the keyboard: the change is kept (Shift is back, the language key stays from Google).
        MirzaPersianLayout.load(context)
        MirzaSpaceLanguage.load(context)
        MirzaKeyBorders.load(context)
        kb.start()
        kb.closeAndOpen()
        val codes = kb.service.keys().keys.map { it.primaryCode }.toSet()
        assertTrue("custom: Shift kept after reopening", KeyCodes.SHIFT in codes)
        assertTrue("custom: language key kept after reopening", KeyCodes.MODE_ALPHABET in codes)
        assertEquals(null, MirzaKeyboardProfile.currentTemplate(context))
    }

    @Test
    fun `each template sets its own key press preview shape`() {
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        assertEquals("Samsung: a square above the key", MirzaPreviewShape.Shape.SQUARE, MirzaPreviewShape.get(context))
        assertEquals(MirzaKeyPreviewOverlay.SHAPE_SQUARE, MirzaKeyPreviewOverlay.sMirzaShape)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.GOOGLE)
        assertEquals("Google: a round bubble above the key", MirzaPreviewShape.Shape.ROUND, MirzaPreviewShape.get(context))
        assertEquals(MirzaKeyPreviewOverlay.SHAPE_ROUND, MirzaKeyPreviewOverlay.sMirzaShape)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.APPLE)
        assertEquals("Apple: stretched over the key", MirzaPreviewShape.Shape.EXTEND, MirzaPreviewShape.get(context))
        assertEquals(MirzaKeyboardProfile.Template.APPLE, MirzaKeyboardProfile.currentTemplate(context))
    }

    @Test
    fun `changing only the preview shape makes the template custom and keeps the soft icons`() {
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        MirzaPreviewShape.set(context, MirzaPreviewShape.Shape.ROUND)
        assertEquals("«سفارشی»", null, MirzaKeyboardProfile.currentTemplate(context))
        MirzaKeyboardProfile.refreshSoftIcons(context)
        assertTrue("the Samsung icons follow the three layout settings only", AnyKeyboardViewBase.sMirzaSoftIcons)
        MirzaPreviewShape.set(context, MirzaPreviewShape.Shape.SQUARE)
        assertEquals(MirzaKeyboardProfile.Template.SAMSUNG, MirzaKeyboardProfile.currentTemplate(context))
    }

    @Test
    fun `with no saved shape the template picker stays as before the update`() {
        // Someone who picked Apple before this setting existed: three settings saved, no shape.
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.set(context, false)
        MirzaPersianLayout.set(context, true)
        MirzaKeyBorders.set(context, true)
        assertEquals(MirzaKeyboardProfile.Template.APPLE, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(MirzaPreviewShape.Shape.EXTEND, MirzaPreviewShape.get(context))

        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.GOOGLE)
        assertEquals("first install, Google phone", MirzaPreviewShape.Shape.ROUND, MirzaPreviewShape.get(context))
        assertEquals(MirzaKeyboardProfile.Template.GOOGLE, MirzaKeyboardProfile.currentTemplate(context))

        // Saved at start-up: changing another setting later does not move the bubble.
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.set(context, false)
        MirzaPersianLayout.set(context, true)
        MirzaKeyBorders.set(context, true)
        MirzaPreviewShape.load(context)
        MirzaKeyBorders.set(context, false) // the three now match Google
        assertEquals(MirzaPreviewShape.Shape.EXTEND, MirzaPreviewShape.get(context))
        assertEquals(MirzaKeyPreviewOverlay.SHAPE_EXTEND, MirzaKeyPreviewOverlay.sMirzaShape)
        assertEquals("«سفارشی»", null, MirzaKeyboardProfile.currentTemplate(context))

        // A custom layout with no saved shape keeps the old look.
        clearProfilePrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaPersianLayout.set(context, true) // Samsung's other two with all letters: no template
        assertEquals(null, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(MirzaPreviewShape.Shape.EXTEND, MirzaPreviewShape.get(context))
    }
}

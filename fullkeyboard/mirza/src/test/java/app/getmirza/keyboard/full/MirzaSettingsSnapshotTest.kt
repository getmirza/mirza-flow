package app.getmirza.keyboard.full

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaSettingsSnapshot as S
import app.getmirza.qalam.KeyboardLook
import app.getmirza.qalam.Prefs
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which keyboard settings live on the account (owner, 22 Dec 2026), and that another phone's copy sets them here. */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaSettingsSnapshotTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Before fun start() {
        MirzaPreviousKeyboard.resetForTests(context)
        MirzaLetterDigits.set(context, MirzaLetterDigits.Choice.PERSIAN)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        MirzaSymbolsLayout.set(context, MirzaSymbolsLayout.Choice.MIRZA)
        MirzaDeleteSpeed.set(context, MirzaDeleteSpeed.MIDDLE)
        MirzaNumberPage.set(context, false)
    }

    @Test fun `only settings are kept - layout, sizes, look, switches, languages`() {
        assertEquals(
            setOf(
                "space_slide", "persian_full", "key_borders", "symbols_layout", "symbols_custom", "digits", "number_page", "delete_speed", "preview_hold", "key_preview", "height",
                "key_font", "high_contrast", "look", "vibration", "sound", "swipe", "suggestions", "auto_correct", "occasions",
                "dictation_tidy", "languages", "from_keyboard",
            ),
            S.read(context).keys,
        )
    }

    @Test fun `every value is a switch, a number, a short name or a list of short names`() {
        for ((key, value) in S.read(context)) {
            val ok = value is Boolean || value is Int || (value is String && value.length <= MirzaAccountSettings.MAX_TEXT) ||
                (value is List<*> && value.all { it is String && it.length <= MirzaAccountSettings.MAX_TEXT })
            assertTrue(key, ok)
        }
        // What is read goes to the account and comes back the same.
        val read = S.read(context)
        assertEquals(read, MirzaAccountSettings.parse(MirzaAccountSettings.body(read))!!.settings)
    }

    @Test fun `another phone's settings are set here`() {
        val account = mapOf<String, Any>(
            S.SPACE_SLIDE to false, S.PERSIAN_FULL to true, S.KEY_BORDERS to false,
            S.SYMBOLS_LAYOUT to "google", S.DIGITS to "both_latin", S.NUMBER_PAGE to true, S.DELETE_SPEED to 7, S.HEIGHT to 115, S.KEY_FONT to 115,
            S.HIGH_CONTRAST to true, S.LOOK to "dark", S.OCCASIONS to false, S.DICTATION_TIDY to false,
            S.LANGUAGES to listOf(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID),
            S.FROM_KEYBOARD to "gboard",
        )
        val before = S.read(context)
        val changed = S.apply(context, account)
        assertEquals(account.count { (k, v) -> before[k] != v }, changed)
        assertTrue(changed >= 10)
        assertEquals(MirzaKeyboardProfile.Template.GOOGLE, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(MirzaSymbolsLayout.Choice.GOOGLE, MirzaSymbolsLayout.get(context))
        assertEquals(MirzaLetterDigits.Choice.BOTH_LATIN, MirzaLetterDigits.choice)
        assertEquals(7, MirzaDeleteSpeed.stop)
        assertEquals(115, MirzaKeyFont.percent(context))
        assertTrue(MirzaHighContrast.isOn(context))
        assertEquals(KeyboardLook.DARK, Prefs(context).keyboardLook)
        assertFalse(MirzaOccasions.isOn(context))
        assertFalse(Prefs(context).cleanupEnabled)
        val factory = AnyApplication.getKeyboardFactory(context)
        assertTrue(factory.isAddOnEnabled(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID))
        assertFalse(factory.isAddOnEnabled(MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID))
        assertEquals("the first run's layout question is answered", MirzaPreviousKeyboard.Origin.GBOARD, MirzaPreviousKeyboard.choice(context))
        val after = S.read(context)
        account.forEach { (k, v) -> assertEquals(k, v, after[k]) }
        assertEquals("the same settings again change nothing", 0, S.apply(context, account))
    }

    @Test fun `values this version does not know are passed over`() {
        val before = S.read(context)
        val odd = mapOf<String, Any>(
            S.SPACE_SLIDE to "yes", S.SYMBOLS_LAYOUT to "dvorak", S.DIGITS to 3, S.DELETE_SPEED to 99, S.HEIGHT to 300, S.KEY_FONT to 1,
            S.LOOK to "pink", S.LANGUAGES to listOf("no-such-language"), S.FROM_KEYBOARD to "none", "from_a_newer_app" to true,
        )
        assertEquals(0, S.apply(context, odd))
        assertEquals(0, S.apply(context, mapOf(S.LANGUAGES to emptyList<String>())))
        assertEquals(before, S.read(context))
        assertNull(MirzaPreviousKeyboard.choice(context))
    }

    @Test fun `the privacy page and the draft policy say that settings go to the account, and what does not`() {
        val line = MirzaPrivacy.lines(false).single { "تنظیمات کیبورد" in it.what }
        assertEquals(MirzaPrivacy.Where.SERVER, line.where)
        for (said in listOf("روی حساب شما", "متن شما", "واژه‌هایی که کیبورد یاد گرفته", "کلیپ‌بورد")) assertTrue(said, said in line.note)
        assertTrue(MirzaPrivacy.SETTINGS_NOTE in java.io.File("../../keyboard/PRIVACY_WORDS_DRAFT.md").readText())
    }

    @Test fun `private switches and consents on this phone are never set from the account`() {
        MirzaPinSync.setClipOn(context, false)
        MirzaClipStore.setHistoryOn(context, false)
        val before = context.getSharedPreferences("mirza_flow", 0).all.toMap()
        val asked = mapOf<String, Any>(
            "clip_on" to true, "clip_history" to true, "clipboard_history" to true, "usage" to true, "quality_stats" to true,
            "word_reports" to true, "contacts" to true, "use_offline_model" to true, "access_token" to "x", "api_base" to "https://evil.example",
        )
        assertEquals(0, S.apply(context, asked))
        assertFalse(MirzaPinSync.isClipOn(context))
        assertFalse(MirzaClipStore.isHistoryOn(context))
        assertEquals(before, context.getSharedPreferences("mirza_flow", 0).all.toMap())
    }
}

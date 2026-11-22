package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The Persian keyboard turns English off (owner, 22 Nov): the app speaks Persian and dictates Persian only. */
class PersianOnlyTest {
    @After fun reset() { AppLanguage.englishEnabled = true }

    @Test fun `with English off the app is Persian whatever the phone or the old choice says`() {
        AppLanguage.englishEnabled = false
        assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.ENGLISH))
        assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.EN, Locale.ENGLISH))
    }

    @Test fun `with English off only Persian is offered for offline dictation`() {
        AppLanguage.englishEnabled = false
        assertEquals(listOf("fa"), OfflineModels.languages)
        assertEquals("fa", OfflineModels.pickLanguage(saved = "en", deviceLanguages = listOf("en"), legacyFaReady = false))
    }

    @Test fun `with English on nothing changes`() {
        assertEquals(Lang.EN, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.ENGLISH))
        assertEquals("en", OfflineModels.pickLanguage(saved = null, deviceLanguages = listOf("en"), legacyFaReady = false))
    }
}

package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The Persian keyboard turns English screens off (owner, 22 Nov); English offline dictation models stay. */
class PersianOnlyTest {
    @After fun reset() { AppLanguage.englishEnabled = true }

    @Test fun `with English off the app is Persian whatever the phone or the old choice says`() {
        AppLanguage.englishEnabled = false
        assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.ENGLISH))
        assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.EN, Locale.ENGLISH))
    }

    @Test fun `with English screens off, English offline models are still offered (owner, 22 Nov)`() {
        AppLanguage.englishEnabled = false
        assertEquals(listOf("fa", "en"), OfflineModels.languages.take(2))
    }

    @Test fun `with English on nothing changes`() {
        assertEquals(Lang.EN, AppLanguage.resolve(LanguageMode.SYSTEM, Locale.ENGLISH))
        assertEquals("en", OfflineModels.pickLanguage(saved = null, deviceLanguages = listOf("en"), legacyFaReady = false))
    }

    @Test fun `the keyboard stays Persian on an English phone until English is picked`() {
        AppLanguage.followsPhone = false
        try {
            assertEquals(Lang.FA, AppLanguage.resolve(LanguageMode.SYSTEM, java.util.Locale.US))
            assertEquals(Lang.EN, AppLanguage.resolve(LanguageMode.EN, java.util.Locale.US))
        } finally {
            AppLanguage.followsPhone = true
        }
    }
}

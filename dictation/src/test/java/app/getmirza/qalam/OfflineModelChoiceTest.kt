package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineModelChoiceTest {
    @Test fun `each language has its own models, light to accurate`() {
        assertEquals(listOf("fa", "en"), OfflineModels.languages)
        assertEquals(listOf("rizeh-pizeh", "rizeh", "koochik"), OfflineModels.forLanguage("fa").map { it.id })
        assertEquals(listOf("parakeet-110m-en"), OfflineModels.forLanguage("en").map { it.id })
        OfflineModels.languages.forEach { lang ->
            val sizes = OfflineModels.forLanguage(lang).map { it.downloadBytes }
            assertEquals(sizes.sorted(), sizes)
        }
    }

    @Test fun `every file is pinned to a hash and served from our own address first`() {
        OfflineModels.all.forEach { m ->
            assertTrue(m.id, m.files.isNotEmpty())
            m.files.forEach { f ->
                assertEquals(m.id, 64, f.sha256.length)
                assertTrue(m.id, f.urls.first().startsWith(EnginePack.BASE_URL))
            }
            assertTrue(m.id, m.files.any { it.name == OfflineModel.TOKENS_TXT })
            assertTrue(m.id, m.files.map { it.name }.containsAll(m.runtime.requiredFiles))
        }
        assertEquals(OfflineModels.all.size, OfflineModels.all.map { it.dir }.toSet().size)
        assertEquals(OfflineModels.all.size, OfflineModels.all.map { it.id }.toSet().size)
    }

    @Test fun `a user who already has the light Persian model keeps it - no new download`() {
        assertEquals("rizeh-pizeh", OfflineModels.resolve("fa", saved = null, legacyReady = true).id)
    }

    @Test fun `a new user gets each language's default`() {
        assertEquals("rizeh", OfflineModels.resolve("fa", saved = null, legacyReady = false).id)
        assertEquals("parakeet-110m-en", OfflineModels.resolve("en", saved = null, legacyReady = false).id)
    }

    @Test fun `the saved choice wins only for its own language, and an unknown id falls back safely`() {
        assertEquals("koochik", OfflineModels.resolve("fa", saved = "koochik", legacyReady = true).id)
        assertEquals("parakeet-110m-en", OfflineModels.resolve("en", saved = "koochik", legacyReady = false).id)
        assertEquals("rizeh-pizeh", OfflineModels.resolve("fa", saved = "gone-model", legacyReady = true).id)
    }

    @Test fun `offline language - saved, else Persian when its old model is on the phone, else the phone's first supported language`() {
        assertEquals("en", OfflineModels.pickLanguage(saved = "en", deviceLanguages = listOf("fa"), legacyFaReady = true))
        assertEquals("fa", OfflineModels.pickLanguage(saved = null, deviceLanguages = listOf("en"), legacyFaReady = true))
        assertEquals("en", OfflineModels.pickLanguage(saved = null, deviceLanguages = listOf("de", "en", "fa"), legacyFaReady = false))
        assertEquals("fa", OfflineModels.pickLanguage(saved = null, deviceLanguages = listOf("fa", "en"), legacyFaReady = false))
        assertEquals("en", OfflineModels.pickLanguage(saved = null, deviceLanguages = listOf("de"), legacyFaReady = false))
        assertEquals("fa", OfflineModels.pickLanguage(saved = "xx", deviceLanguages = listOf("fa"), legacyFaReady = false))
    }

    @Test fun `the old model folder is kept so existing downloads are found`() {
        assertEquals("models/shenava-rizeh-pizeh", OfflineModels.byId("rizeh-pizeh")!!.dir)
    }

    @Test fun `download size shown to the user counts the engine pack once`() {
        val koochik = OfflineModels.byId("koochik")!!
        assertEquals(141, OfflineModels.downloadMb(koochik, packInstalled = false))
        assertEquals(132, OfflineModels.downloadMb(koochik, packInstalled = true))
    }

    @Test fun `a model already on the phone is not counted again - only the missing engine`() {
        val light = OfflineModels.byId("rizeh-pizeh")!!
        assertEquals(9, OfflineModels.downloadMb(light, packInstalled = false, modelReady = true))
        assertEquals(0, OfflineModels.downloadMb(light, packInstalled = true, modelReady = true))
    }
}

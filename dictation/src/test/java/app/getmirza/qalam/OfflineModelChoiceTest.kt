package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineModelChoiceTest {
    // Owner, 16 Nov: Persian and English, three models each to download, one in use per language.
    // Owner, 3 Dec: Shenava Rizeh v1.5 replaces the three Persian models (more accurate than all of them, and small).
    // Owner, 31 Dec: Telegram's TinyASR replaces the three English ones.
    @Test fun `each language offers its tinyasr model alone`() {
        assertEquals(listOf("fa", "en"), OfflineModels.languages)
        assertEquals(listOf("rizeh-v15"), OfflineModels.forLanguage("fa").map { it.id })
        assertEquals(listOf("tiny-en"), OfflineModels.forLanguage("en").map { it.id })
        val english = OfflineModels.byId("tiny-en")!!
        assertEquals("en", english.language)
        assertTrue(english.recommended)
        assertTrue(english.runtime.isLive)
        assertEquals("no engine pack", 37, OfflineModels.downloadMb(english, packInstalled = false))
    }

    @Test fun `a phone without tinyasr keeps the three earlier English models, light to accurate`() {
        for (abi in listOf("armeabi-v7a", "x86_64")) {
            val english = OfflineModels.forLanguage("en", listOf(abi))
            assertEquals(listOf("en-conformer-small", "en-conformer-medium", "en-fastconformer-large"), english.map { it.id })
            assertEquals(listOf("سبک", "متعادل", "دقیق"), english.map { it.label() })
            assertEquals(english.map { it.downloadBytes }.sorted(), english.map { it.downloadBytes })
            assertEquals("en-conformer-small", OfflineModels.resolve("en", saved = null, legacyReady = false, abis = listOf(abi)).id)
            assertEquals("en-conformer-small", OfflineModels.resolve("en", saved = "tiny-en", legacyReady = false, abis = listOf(abi)).id)
        }
    }

    @Test fun `a phone that kept an earlier English model keeps using it, beside the new one`() {
        val arm64 = listOf("arm64-v8a")
        val kept = OfflineModels.resolve("en", saved = "en-conformer-medium", legacyReady = false, abis = arm64)
        assertEquals("en-conformer-medium", kept.id)
        assertEquals(listOf("tiny-en", "en-conformer-medium"), OfflineModels.listed("en", kept, arm64).map { it.id })
        assertFalse("the note is about this language's model", OfflineCard.recommendedNotice("en", 37).contains("شنوا"))
    }

    @Test fun `a tinyasr model is not shared as a file - the pack carries the other engine`() {
        assertFalse(OfflinePackShare.shareable("tiny-en"))
        assertTrue(OfflinePackShare.shareable("en-conformer-small"))
    }

    @Test fun `a 32-bit phone cannot run Rizeh and gets the two earlier Persian models`() {
        val arm32 = listOf("armeabi-v7a")
        assertEquals(listOf("shenava-stream-32m", "koochik"), OfflineModels.forLanguage("fa", arm32).map { it.id })
        assertEquals("shenava-stream-32m", OfflineModels.resolve("fa", saved = null, legacyReady = false, abis = arm32).id)
        // A saved Rizeh (a restore onto another phone) falls back instead of failing to load.
        assertEquals("shenava-stream-32m", OfflineModels.resolve("fa", saved = "rizeh-v15", legacyReady = false, abis = arm32).id)
        assertEquals(listOf("rizeh-v15"), OfflineModels.forLanguage("fa", listOf("arm64-v8a")).map { it.id })
    }

    // Store release gate (owner, 9 Dec): every release offers Rizeh 1.5 to Persian speakers on a 64-bit ARM phone, as
    // the default and the first choice. scripts/verify-store-apk.sh checks the same id and label in the finished APK.
    @Test fun `release gate - Rizeh 1_5 is the Persian default and first choice on arm64`() {
        val arm64 = listOf("arm64-v8a")
        assertEquals("rizeh-v15", OfflineModels.resolve("fa", saved = null, legacyReady = false, abis = arm64).id)
        assertEquals("rizeh-v15", OfflineModels.forLanguage("fa", arm64).first().id)
        assertEquals("rizeh-v15", OfflineModels.listed("fa", OfflineModels.resolve("fa", null, false, arm64), arm64).first().id)
        val rizeh = OfflineModels.byId("rizeh-v15")!!
        assertTrue(rizeh.offered)
        assertFalse(rizeh.fallbackOnly)
        assertTrue(rizeh.runsOn(arm64))
        assertEquals(ModelRuntime.TINYASR, rizeh.runtime)
        assertEquals("models/shenava-rizeh-v15", rizeh.dir)
        assertEquals("پیشنهادی", rizeh.label())
    }

    @Test fun `a 64-bit phone that kept an earlier model keeps using it`() {
        assertEquals("koochik", OfflineModels.resolve("fa", saved = "koochik", legacyReady = false, abis = listOf("arm64-v8a")).id)
    }

    // The Rizeh engine is built for arm64 only: an x86_64 device (the emulator, a Chromebook) keeps the earlier models.
    @Test fun `an x86_64 device cannot run Rizeh and gets the two earlier Persian models`() {
        val x86 = listOf("x86_64")
        assertEquals(listOf("shenava-stream-32m", "koochik"), OfflineModels.forLanguage("fa", x86).map { it.id })
        assertEquals("shenava-stream-32m", OfflineModels.resolve("fa", saved = null, legacyReady = false, abis = x86).id)
        assertEquals("shenava-stream-32m", OfflineModels.resolve("fa", saved = "rizeh-v15", legacyReady = false, abis = x86).id)
    }

    // Owner, 3 Dec («which of سبک/متعادل/دقیق is the new one?»): the new model is clearly the recommended one, and a
    // phone that kept an earlier model still sees it (to delete it) beside «پیشنهادی».
    @Test fun `the list shows «پیشنهادی» first and the earlier model in use beside it`() {
        val arm64 = listOf("arm64-v8a")
        val kept = OfflineModels.byId("shenava-stream-32m")!!
        assertEquals(listOf("rizeh-v15", "shenava-stream-32m"), OfflineModels.listed("fa", kept, arm64).map { it.id })
        assertEquals(listOf("rizeh-v15"), OfflineModels.listed("fa", OfflineModels.byId("rizeh-v15")!!, arm64).map { it.id })
        assertEquals("پیشنهادی", OfflineModels.byId("rizeh-v15")!!.label())
        assertTrue(OfflineModels.byId("rizeh-v15")!!.recommended)
        assertFalse(kept.recommended)
    }

    @Test fun `Rizeh runs in the app itself - no engine pack, live text`() {
        val rizeh = OfflineModels.byId("rizeh-v15")!!
        assertEquals(ModelRuntime.TINYASR, rizeh.runtime)
        assertFalse(rizeh.runtime.needsPack)
        assertTrue(rizeh.runtime.isLive)
        assertEquals(37, OfflineModels.downloadMb(rizeh, packInstalled = false))
    }

    @Test fun `a model too heavy for the phone's memory is not offered on it`() {
        val heavy = OfflineModels.byId("koochik")!!
        val light = OfflineModels.byId("rizeh-v15")!!
        assertTrue(OfflineModels.all.all { OfflineModels.fits(it, 2_800) }) // a 3 GB phone takes every model
        assertFalse(OfflineModels.fits(heavy, totalRamMb = 1_800)) // 2 GB
        assertTrue(OfflineModels.fits(light, totalRamMb = 1_800)) // 2 GB: the light ones still run
        assertTrue(OfflineModels.fits(OfflineModels.byId("en-conformer-small")!!, totalRamMb = 1_800))
        assertTrue(OfflineModels.fits(heavy, totalRamMb = 0)) // unknown: offer it
    }

    @Test fun `the old light model is kept for its users but not offered`() {
        val legacy = OfflineModels.byId(OfflineModels.LEGACY_ID)!!
        assertFalse(legacy.offered)
        assertFalse(legacy in OfflineModels.forLanguage("fa"))
    }

    @Test fun `every file is pinned to a hash and served from our own address first`() {
        OfflineModels.all.forEach { m ->
            assertTrue(m.id, m.files.isNotEmpty())
            m.files.forEach { f ->
                assertEquals(m.id, 64, f.sha256.length)
                assertTrue(m.id, f.urls.first().startsWith(EnginePack.BASE_URL))
            }
            if (m.runtime != ModelRuntime.TINYASR) assertTrue(m.id, m.files.any { it.name == OfflineModel.TOKENS_TXT })
            assertTrue(m.id, m.files.map { it.name }.containsAll(m.runtime.requiredFiles))
        }
        assertEquals(OfflineModels.all.size, OfflineModels.all.map { it.dir }.toSet().size)
        assertEquals(OfflineModels.all.size, OfflineModels.all.map { it.id }.toSet().size)
    }

    @Test fun `a user who already has the light Persian model keeps it - no new download`() {
        assertEquals("rizeh-pizeh", OfflineModels.resolve("fa", saved = null, legacyReady = true).id)
    }

    @Test fun `a new user gets each language's default`() {
        assertEquals("rizeh-v15", OfflineModels.resolve("fa", saved = null, legacyReady = false).id)
        assertEquals("tiny-en", OfflineModels.resolve("en", saved = null, legacyReady = false).id)
    }

    @Test fun `the saved choice wins only for its own language, and an unknown id falls back safely`() {
        assertEquals("koochik", OfflineModels.resolve("fa", saved = "koochik", legacyReady = true).id)
        assertEquals("tiny-en", OfflineModels.resolve("en", saved = "koochik", legacyReady = false).id)
        assertEquals("rizeh-pizeh", OfflineModels.resolve("fa", saved = "gone-model", legacyReady = true).id)
        // A model of an earlier test build that is no longer in the catalog falls back to the default.
        assertEquals("tiny-en", OfflineModels.resolve("en", saved = "parakeet-110m-en", legacyReady = false).id)
    }

    // Review, 31 Dec: deleting an old English model must not bring the old one back with the next download.
    @Test fun `a replaced model is used while it is on the phone, and not downloaded again once deleted`() {
        val arm64 = listOf("arm64-v8a")
        assertEquals("en-conformer-medium", OfflineModels.resolve("en", "en-conformer-medium", legacyReady = false, savedReady = true, abis = arm64).id)
        assertEquals("tiny-en", OfflineModels.resolve("en", "en-conformer-medium", legacyReady = false, savedReady = false, abis = arm64).id)
        // On a phone where it is still offered, the choice stays (its download may be under way).
        assertEquals("en-conformer-medium", OfflineModels.resolve("en", "en-conformer-medium", legacyReady = false, savedReady = false, abis = listOf("armeabi-v7a")).id)
    }

    // Owner, 31 Dec: koochik-plus is removed entirely; a phone that used it goes to its language's default.
    @Test fun `koochik-plus is gone and its users fall back`() {
        assertEquals(null, OfflineModels.byId("koochik-plus"))
        assertEquals("rizeh-v15", OfflineModels.resolve("fa", saved = "koochik-plus", legacyReady = false, abis = listOf("arm64-v8a")).id)
        assertEquals("shenava-stream-32m", OfflineModels.resolve("fa", saved = "koochik-plus", legacyReady = false, abis = listOf("armeabi-v7a")).id)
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

    // Review of alpha73: the note names the new model, not only «پیشنهادی».
    @Test fun `the switch note names the recommended model`() {
        assertEquals("مدل پیشنهادی (شنوا ریزه ۱٫۵) تازه است: دقیق‌تر و کم‌حجم‌تر، با متن همان لحظه. یک بار حدود ۳۷ مگابایت دانلود می‌شود و جای مدل فعلی را می‌گیرد.",
            OfflineCard.recommendedNotice("fa", 37))
    }
}

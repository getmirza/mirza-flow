package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OfflineFallbackTest {
    private var previousLang = Lang.FA

    @Before
    fun setUp() {
        previousLang = AppLanguage.current
        AppLanguage.current = Lang.FA
    }

    @After
    fun tearDown() {
        AppLanguage.current = previousLang
    }

    private fun baseInput(
        supported: Boolean = true,
        fits: Boolean = true,
        signedIn: Boolean = true,
        preferOffline: Boolean = false,
        modelReady: Boolean = false,
        hadFirstDictation: Boolean = true,
        onboardingCompleted: Boolean = false,
        dismissed: Boolean = false,
        queued: Boolean = false,
        wifiOnly: Boolean = true,
        downloading: Boolean = false,
        fraction: Float? = null,
        error: String? = null,
        online: Boolean = true,
        metered: Boolean = false,
        keptMb: Int = 0,
        totalMb: Int = 37,
    ) = OfflineFallback.Input(
        supported = supported,
        fits = fits,
        signedIn = signedIn,
        preferOffline = preferOffline,
        modelReady = modelReady,
        hadFirstDictation = hadFirstDictation,
        onboardingCompleted = onboardingCompleted,
        dismissed = dismissed,
        queued = queued,
        wifiOnly = wifiOnly,
        downloading = downloading,
        fraction = fraction,
        error = error,
        online = online,
        metered = metered,
        keptMb = keptMb,
        totalMb = totalMb,
    )

    @Test
    fun `decide respects applicability gates before everything else`() {
        assertEquals(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.decide(baseInput(supported = false, downloading = true)).phase)
        assertEquals(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.decide(baseInput(fits = false, queued = true)).phase)
        assertEquals(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.decide(baseInput(signedIn = false, error = "fail")).phase)
        assertEquals(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.decide(baseInput(preferOffline = true, modelReady = false)).phase)
    }

    @Test
    fun `decide gives precedence in strict order across all phases`() {
        // modelReady beats downloading, queued, error
        assertEquals(
            OfflineFallback.Phase.READY,
            OfflineFallback.decide(baseInput(modelReady = true, downloading = true, queued = true, error = "boom")).phase,
        )
        // downloading beats queued, error, dismissed, !hadFirstDictation
        val downloading = OfflineFallback.decide(
            baseInput(downloading = true, fraction = 0.5f, queued = true, error = "boom", dismissed = true, hadFirstDictation = false),
        )
        assertEquals(OfflineFallback.Phase.DOWNLOADING, downloading.phase)
        assertEquals(0.5f, downloading.fraction ?: -1f, 0.001f)

        // queued beats error, dismissed, !hadFirstDictation
        assertEquals(
            OfflineFallback.Phase.QUEUED_WIFI,
            OfflineFallback.decide(baseInput(queued = true, wifiOnly = true, error = "boom", dismissed = true, hadFirstDictation = false)).phase,
        )
        assertEquals(
            OfflineFallback.Phase.QUEUED_ANY,
            OfflineFallback.decide(baseInput(queued = true, wifiOnly = false, error = "boom")).phase,
        )

        // error beats !hadFirstDictation and dismissed
        val failed = OfflineFallback.decide(baseInput(error = "network timeout", dismissed = true, hadFirstDictation = false))
        assertEquals(OfflineFallback.Phase.FAILED, failed.phase)
        assertEquals("network timeout", failed.error)

        // !hadFirstDictation && !onboardingCompleted hides offer even when not dismissed
        assertEquals(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.decide(baseInput(hadFirstDictation = false, onboardingCompleted = false)).phase)

        // existing users who already completed onboarding see offer without firstDictationCounted, still respecting dismissed/ready/preferOffline
        assertEquals(OfflineFallback.Phase.OFFER, OfflineFallback.decide(baseInput(hadFirstDictation = false, onboardingCompleted = true)).phase)
        assertEquals(OfflineFallback.Phase.DISMISSED, OfflineFallback.decide(baseInput(hadFirstDictation = false, onboardingCompleted = true, dismissed = true)).phase)
        assertEquals(OfflineFallback.Phase.READY, OfflineFallback.decide(baseInput(hadFirstDictation = false, onboardingCompleted = true, modelReady = true)).phase)
        assertEquals(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.decide(baseInput(hadFirstDictation = false, onboardingCompleted = true, preferOffline = true)).phase)

        // dismissed hides offer
        assertEquals(OfflineFallback.Phase.DISMISSED, OfflineFallback.decide(baseInput(dismissed = true)).phase)

        // otherwise offer
        assertEquals(OfflineFallback.Phase.OFFER, OfflineFallback.decide(baseInput()).phase)
    }

    @Test
    fun `cardLook returns null for hidden phases and tailored CTA for each visible phase`() {
        for (phase in listOf(OfflineFallback.Phase.NOT_APPLICABLE, OfflineFallback.Phase.READY, OfflineFallback.Phase.DISMISSED)) {
            assertNull(OfflineFallback.cardLook(OfflineFallback.State(phase, totalMb = 37)))
        }

        // Wi-Fi fresh offer
        val wifiOffer = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.OFFER, totalMb = 37, online = true, metered = false))!!
        assertEquals(OfflineFallback.CardAction.DOWNLOAD_NOW, wifiOffer.primaryAction)
        assertTrue(wifiOffer.primaryLabel!!.contains("۳۷ مگابایت"))
        assertEquals(OfflineFallback.CardAction.DISMISS, wifiOffer.secondaryAction)
        assertNull(wifiOffer.linkAction)

        // Wi-Fi partial resume
        val wifiResume = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.OFFER, totalMb = 37, keptMb = 14, online = true, metered = false))!!
        assertEquals(OfflineFallback.CardAction.DOWNLOAD_NOW, wifiResume.primaryAction)
        assertTrue(wifiResume.primaryLabel!!.contains("۱۴ از ۳۷ مگابایت"))

        // Metered mobile offer
        val meteredOffer = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.OFFER, totalMb = 37, keptMb = 10, online = true, metered = true))!!
        assertEquals(OfflineFallback.CardAction.QUEUE_WIFI, meteredOffer.primaryAction)
        assertEquals(OfflineFallback.CardAction.DOWNLOAD_NOW, meteredOffer.linkAction)
        assertTrue(meteredOffer.linkLabel!!.contains("۱۰ از ۳۷ مگابایت"))
        assertEquals(OfflineFallback.CardAction.DISMISS, meteredOffer.secondaryAction)

        // Offline offer
        val offlineOffer = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.OFFER, totalMb = 37, online = false, metered = false))!!
        assertEquals(OfflineFallback.CardAction.QUEUE_WIFI, offlineOffer.primaryAction)
        assertNull(offlineOffer.linkAction)

        // Downloading: known fraction & unknown fraction
        val dlKnown = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.DOWNLOADING, totalMb = 37, fraction = 0.62f))!!
        assertEquals(62, dlKnown.progressPercent)
        assertTrue(dlKnown.progressText!!.contains("۲۳ از ۳۷ مگابایت"))
        assertEquals(OfflineFallback.CardAction.STOP, dlKnown.secondaryAction)

        val dlUnknown = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.DOWNLOADING, totalMb = 37, fraction = null))!!
        assertEquals(-1, dlUnknown.progressPercent)
        assertEquals("در حال آماده‌سازی…", dlUnknown.progressText)

        // Queued Wi-Fi on metered allows override; Queued Any has no override link
        val queuedWifiMetered = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.QUEUED_WIFI, totalMb = 37, online = true, metered = true))!!
        assertEquals(OfflineFallback.CardAction.CANCEL_QUEUE, queuedWifiMetered.secondaryAction)
        assertEquals(OfflineFallback.CardAction.DOWNLOAD_NOW, queuedWifiMetered.linkAction)

        val queuedAnyMetered = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.QUEUED_ANY, totalMb = 37, online = true, metered = true))!!
        assertEquals(OfflineFallback.CardAction.CANCEL_QUEUE, queuedAnyMetered.secondaryAction)
        assertNull(queuedAnyMetered.linkAction)
        assertTrue(queuedAnyMetered.body.contains("ادامه پیدا می‌کند"))
        assertEquals(-1, queuedAnyMetered.progressPercent)
        assertEquals("در حال شروع دانلود…", queuedAnyMetered.progressText)

        val queuedAnyOffline = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.QUEUED_ANY, totalMb = 37, online = false, metered = false))!!
        assertTrue(queuedAnyOffline.body.contains("به‌محض وصل شدن اینترنت"))
        assertNull(queuedAnyOffline.progressPercent)
        assertNull(queuedAnyOffline.progressText)

        // Failed on Wi-Fi retries directly; failed on metered/offline queues Wi-Fi
        val failedWifi = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.FAILED, totalMb = 37, error = "خطا", online = true, metered = false))!!
        assertTrue(failedWifi.errorTone)
        assertEquals(OfflineFallback.CardAction.DOWNLOAD_NOW, failedWifi.primaryAction)
        assertEquals("تلاش دوباره", failedWifi.primaryLabel)

        val failedMetered = OfflineFallback.cardLook(OfflineFallback.State(OfflineFallback.Phase.FAILED, totalMb = 37, error = "خطا", online = true, metered = true))!!
        assertTrue(failedMetered.errorTone)
        assertEquals(OfflineFallback.CardAction.QUEUE_WIFI, failedMetered.primaryAction)
    }

    @Test
    fun `keyboardNoInternet handles not-queued, queued, downloading, audioKept, and ineligible states`() {
        assertNull(OfflineFallback.keyboardNoInternet(supported = false, fits = true, modelReady = false, queued = false, wifiOnly = true, downloading = false, totalMb = 37, canImport = true, audioKept = false))
        assertNull(OfflineFallback.keyboardNoInternet(supported = true, fits = false, modelReady = false, queued = false, wifiOnly = true, downloading = false, totalMb = 37, canImport = true, audioKept = false))
        assertNull(OfflineFallback.keyboardNoInternet(supported = true, fits = true, modelReady = true, queued = false, wifiOnly = true, downloading = false, totalMb = 37, canImport = true, audioKept = false))

        val fresh = OfflineFallback.keyboardNoInternet(supported = true, fits = true, modelReady = false, queued = false, wifiOnly = true, downloading = false, totalMb = 37, canImport = true, audioKept = false)!!
        assertEquals(NoInternet.needsModel(), fresh.message)
        assertEquals("دانلود با وای‌فای (۳۷ مگابایت)", fresh.queueLabel)
        assertTrue(fresh.canImport)

        val kept = OfflineFallback.keyboardNoInternet(supported = true, fits = true, modelReady = false, queued = false, wifiOnly = true, downloading = false, totalMb = 37, canImport = false, audioKept = true)!!
        assertEquals(DictationController.AUDIO_KEPT_TEXT, kept.message)
        assertNotNull(kept.queueLabel)
        assertFalse(kept.canImport)

        val queuedWifi = OfflineFallback.keyboardNoInternet(supported = true, fits = true, modelReady = false, queued = true, wifiOnly = true, downloading = false, totalMb = 37, canImport = true, audioKept = false)!!
        assertNull(queuedWifi.queueLabel)
        assertTrue(queuedWifi.message.contains("وای‌فای"))
        assertTrue(queuedWifi.canImport)

        val queuedAny = OfflineFallback.keyboardNoInternet(supported = true, fits = true, modelReady = false, queued = true, wifiOnly = false, downloading = false, totalMb = 37, canImport = false, audioKept = false)!!
        assertNull(queuedAny.queueLabel)
        assertFalse(queuedAny.message.contains("وای‌فای"))

        val dl = OfflineFallback.keyboardNoInternet(supported = true, fits = true, modelReady = false, queued = true, wifiOnly = true, downloading = true, totalMb = 37, canImport = true, audioKept = false)!!
        assertNull(dl.queueLabel)
        assertFalse(dl.canImport)
    }

    @Test
    fun `generated Persian strings follow orthography rule and never send user to Settings`() {
        val samples = buildList {
            add(NoInternet.needsModel())
            add(NoInternet.offlineWritten())
            for (phase in OfflineFallback.Phase.entries) {
                for (online in listOf(true, false)) {
                    for (metered in listOf(true, false)) {
                        for (kept in listOf(0, 12)) {
                            val look = OfflineFallback.cardLook(
                                OfflineFallback.State(phase, totalMb = 37, keptMb = kept, fraction = 0.4f, error = "خطا", online = online, metered = metered),
                            ) ?: continue
                            add(look.title)
                            add(look.body)
                            look.primaryLabel?.let(::add)
                            look.secondaryLabel?.let(::add)
                            look.linkLabel?.let(::add)
                            look.progressText?.let(::add)
                        }
                    }
                }
            }
            for (queued in listOf(true, false)) {
                for (wifiOnly in listOf(true, false)) {
                    for (downloading in listOf(true, false)) {
                        for (audioKept in listOf(true, false)) {
                            OfflineFallback.keyboardNoInternet(true, true, false, queued, wifiOnly, downloading, 37, true, audioKept)?.let {
                                add(it.message)
                                it.queueLabel?.let(::add)
                            }
                        }
                    }
                }
            }
        }
        val badHamza = Regex("[\u0647\u06d5]\u0654|\u06c0")
        for (text in samples) {
            assertFalse("forbidden hamza on heh in: $text", badHamza.containsMatchIn(text))
            assertFalse("must not send user to Settings in: $text", text.contains("تنظیمات"))
        }
    }
}

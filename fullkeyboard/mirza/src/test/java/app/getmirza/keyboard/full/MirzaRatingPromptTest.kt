package app.getmirza.keyboard.full

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Pure JVM tests for [MirzaRatingPolicy]: eligibility, cooldowns, store targets and honest copy. */
class MirzaRatingPolicyTest {
    private val day = MirzaRatingPolicy.DAY_MS
    private val install = 1_800_000_000_000L
    private val eligibleNow = install + 6 * day

    private fun base(
        store: String = "bazaar",
        nowMs: Long = eligibleNow,
        firstOpenAtMs: Long = install,
        activeDays: Int = 3,
        cleanDictations: Int = 5,
        acceptedRewrites: Int = 0,
        savedKeys: Long = 0,
        lastCleanWinAtMs: Long = eligibleNow - 60_000L,
        lastFrictionAtMs: Long = 0L,
        rated: Boolean = false,
        laterCount: Int = 0,
        lastLaterAtMs: Long = 0L,
        shownDays: Int = 0,
        lastShownAtMs: Long = 0L,
        blocked: Boolean = false,
        fieldEmpty: Boolean = true,
    ) = MirzaRatingPolicy.Input(
        store, nowMs, firstOpenAtMs, activeDays, cleanDictations, acceptedRewrites,
        savedKeys, lastCleanWinAtMs, lastFrictionAtMs, rated, laterCount, lastLaterAtMs,
        shownDays, lastShownAtMs, blocked, fieldEmpty,
    )

    @Test fun `shows only for bazaar and myket, never for site builds`() {
        assertTrue(MirzaRatingPolicy.shouldShow(base(store = "bazaar")))
        assertTrue(MirzaRatingPolicy.shouldShow(base(store = "myket")))
        assertFalse(MirzaRatingPolicy.shouldShow(base(store = "")))
        assertFalse(MirzaRatingPolicy.shouldShow(base(store = "other")))
    }

    @Test fun `requires at least five days since install and three active days`() {
        assertFalse(MirzaRatingPolicy.shouldShow(base(nowMs = install + 4 * day, lastCleanWinAtMs = install + 4 * day)))
        assertFalse(MirzaRatingPolicy.shouldShow(base(activeDays = 2)))
        assertTrue(MirzaRatingPolicy.shouldShow(base(nowMs = install + 5 * day, lastCleanWinAtMs = install + 5 * day, activeDays = 3)))
    }

    @Test fun `accepts dictation, rewrite, or saved-keys value milestone with a fresh clean win`() {
        assertFalse(MirzaRatingPolicy.shouldShow(base(cleanDictations = 4, acceptedRewrites = 1, savedKeys = 199)))
        assertTrue(MirzaRatingPolicy.shouldShow(base(cleanDictations = 0, acceptedRewrites = 2, savedKeys = 0)))
        assertTrue(MirzaRatingPolicy.shouldShow(base(cleanDictations = 0, acceptedRewrites = 0, savedKeys = 200)))
        // Win older than 24h does not qualify.
        assertFalse(MirzaRatingPolicy.shouldShow(base(lastCleanWinAtMs = eligibleNow - day - 1)))
    }

    @Test fun `suppresses during friction cooldown, private fields, or non-empty drafts`() {
        assertFalse(MirzaRatingPolicy.shouldShow(base(lastFrictionAtMs = eligibleNow - 60_000L)))
        assertTrue(MirzaRatingPolicy.shouldShow(base(lastFrictionAtMs = eligibleNow - day)))
        assertFalse(MirzaRatingPolicy.shouldShow(base(blocked = true)))
        assertFalse(MirzaRatingPolicy.shouldShow(base(fieldEmpty = false)))
    }

    @Test fun `respects rated flag, 14-day cooldown on first later, and permanent silence on second later`() {
        assertFalse(MirzaRatingPolicy.shouldShow(base(rated = true)))
        val laterAt = eligibleNow - 13 * day
        assertFalse(MirzaRatingPolicy.shouldShow(base(laterCount = 1, lastLaterAtMs = laterAt)))
        val afterCooldown = laterAt + 14 * day
        assertTrue(MirzaRatingPolicy.shouldShow(base(nowMs = afterCooldown, lastCleanWinAtMs = afterCooldown - 1000, laterCount = 1, lastLaterAtMs = laterAt)))
        assertFalse(MirzaRatingPolicy.shouldShow(base(nowMs = afterCooldown, lastCleanWinAtMs = afterCooldown - 1000, laterCount = 2, lastLaterAtMs = laterAt)))
    }

    @Test fun `store targets match Cafe Bazaar and Myket comment intents with web fallbacks`() {
        val pkg = "app.getmirza.keyboard"
        val bazaar = MirzaRatingPolicy.storeTargets("bazaar", pkg)
        assertEquals(2, bazaar.size)
        assertEquals(Intent.ACTION_EDIT, bazaar[0].action)
        assertEquals("bazaar://details?id=$pkg", bazaar[0].uri)
        assertEquals("com.farsitel.bazaar", bazaar[0].storePackage)
        assertEquals("https://cafebazaar.ir/app/$pkg", bazaar[1].uri)

        val myket = MirzaRatingPolicy.storeTargets("myket", pkg)
        assertEquals(2, myket.size)
        assertEquals(Intent.ACTION_VIEW, myket[0].action)
        assertEquals("myket://comment?id=$pkg", myket[0].uri)
        assertEquals("ir.mservices.market", myket[0].storePackage)
        assertEquals("https://myket.ir/app/$pkg", myket[1].uri)

        assertTrue(MirzaRatingPolicy.storeTargets("", pkg).isEmpty())
    }

    @Test fun `asks once a day and goes quiet after five unanswered days`() {
        val now = eligibleNow
        assertTrue("the ask on the screen stays", MirzaRatingPolicy.shouldShow(base(shownDays = 5, lastShownAtMs = now - 60_000L)))
        assertFalse("not again the same day", MirzaRatingPolicy.shouldShow(base(shownDays = 1, lastShownAtMs = now - 3_600_000L)))
        assertTrue("the next day", MirzaRatingPolicy.shouldShow(base(shownDays = 4, lastShownAtMs = now - day)))
        assertFalse("five unanswered days", MirzaRatingPolicy.shouldShow(base(shownDays = 5, lastShownAtMs = now - 3 * day)))
    }

    @Test fun `the settings row opens the build's store, and either store app before a web page on a site build`() {
        val pkg = "app.getmirza.keyboard"
        assertEquals(MirzaRatingPolicy.storeTargets("myket", pkg), MirzaRatingPolicy.rowTargets("myket", pkg))
        assertEquals(
            listOf("com.farsitel.bazaar", "ir.mservices.market", null, null),
            MirzaRatingPolicy.rowTargets("", pkg).map { it.storePackage },
        )
    }

    // Owner, 29 Dec 2026: only the settings' row, which a person opens by themselves, names the five stars.
    @Test fun `the strip above the keys never solicits five stars`() {
        val all = listOf(
            MirzaRatingPolicy.voicePromptText("bazaar"),
            MirzaRatingPolicy.voicePromptText("myket"),
            MirzaRatingPolicy.topBarText(),
            MirzaRatingPolicy.topBarRateButton("bazaar"),
            MirzaRatingPolicy.topBarRateButton("myket"),
        ).joinToString(" ")
        assertFalse(all.contains("۵ ستاره"))
        assertFalse(all.contains("5 star", ignoreCase = true))
        assertTrue(MirzaRatingPolicy.voicePromptText("bazaar").contains("بازار"))
        assertTrue(MirzaRatingPolicy.voicePromptText("myket").contains("مایکت"))
    }
}

/** Real-keyboard tests for the rating strip in KEYS mode and in [VoicePanel] VOICE mode. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaRatingPromptIntegrationTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val day = MirzaRatingPolicy.DAY_MS
    private var now = 1_800_000_000_000L
    private val events = mutableListOf<String>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        events.clear()
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) {
                if (category == "action") events += message
            }
        }
        MirzaRatingStore.clearForTests(context)
        MirzaRatingStore.clock = { now }
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaRatingStore.clearForTests(context)
        Monitoring.errors = null
    }

    private fun seedEligible(store: String?) {
        MirzaRatingStore.storeOverride = store
        Prefs(context).firstOpenAtMs = now - 6 * day
        for (d in 3 downTo 1) {
            MirzaRatingStore.recordActiveDay(context, now - d * day)
        }
        repeat(5) {
            MirzaRatingStore.recordDictationWritten(context, 10, now - 60_000L)
        }
    }

    @Test
    fun `bazaar store build shows rating prompt in voice mode once and opens Bazaar edit intent`() {
        seedEligible("bazaar")
        kb.start()
        val rateBtn = kb.buttons(kb.voiceView).firstOrNull { kb.name(it) == MirzaRatingPolicy.voiceRateButton() }
        assertNotNull("Expected rate button on VoicePanel when eligible", rateBtn)
        assertEquals("rating_prompt_shown logged once on first voice open", 1, events.count { it.startsWith("rating_prompt_shown") })

        rateBtn!!.performClick()
        kb.idle()
        val launched = shadowOf(context.applicationContext as Application).nextStartedActivity
        assertNotNull("Expected Bazaar intent to launch", launched)
        assertEquals(Intent.ACTION_EDIT, launched.action)
        assertEquals(Uri.parse("bazaar://details?id=${context.packageName}"), launched.data)
        assertEquals("com.farsitel.bazaar", launched.`package`)

        // Status line above mic is restored visible after dismissing prompt.
        val visibleTexts = kb.views(kb.voiceView).filterIsInstance<android.widget.TextView>().filter { it.visibility == android.view.View.VISIBLE }.map { it.text.toString() }
        assertTrue("Expected idle status text visible after prompt dismiss: $visibleTexts", visibleTexts.any { it.isNotBlank() })

        // Never shows again after tapping Rate.
        kb.closeAndOpen()
        assertFalse(kb.buttons(kb.voiceView).any { kb.name(it) == MirzaRatingPolicy.voiceRateButton() })
    }

    @Test
    fun `myket store build shows rating strip in keys mode, hides on typing, and opens Myket comment intent`() {
        seedEligible("myket")
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        val cta = MirzaRatingPolicy.topBarRateButton("myket")
        assertTrue(kb.buttons(kb.topBar.view).any { kb.name(it) == cta })

        // First keystroke hides the strip without blocking typing.
        kb.type("س")
        assertFalse(kb.buttons(kb.topBar.view).any { kb.name(it) == cta })

        // Clear field and reopen -> strip comes back; tapping it opens Myket comment intent.
        kb.backspace()
        kb.closeAndOpen()
        val pill = kb.buttons(kb.topBar.view).firstOrNull { kb.name(it) == cta }
        assertNotNull("Expected Myket rate pill in MirzaTopBar on empty field", pill)
        pill!!.performClick()
        kb.idle()

        val launched = shadowOf(context.applicationContext as Application).nextStartedActivity
        assertNotNull("Expected Myket intent to launch", launched)
        assertEquals(Intent.ACTION_VIEW, launched.action)
        assertEquals(Uri.parse("myket://comment?id=${context.packageName}"), launched.data)
        assertEquals("ir.mservices.market", launched.`package`)
    }

    @Test
    fun `the strip that was left unanswered does not come back the same day`() {
        seedEligible("myket")
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        val cta = MirzaRatingPolicy.topBarRateButton("myket")
        assertTrue(kb.buttons(kb.topBar.view).any { kb.name(it) == cta })
        now += 3_600_000L
        kb.closeAndOpen()
        assertFalse(kb.buttons(kb.topBar.view).any { kb.name(it) == cta })
    }

    @Test
    fun `the settings row opens a store on a site build and quiets the strip`() {
        MirzaRatingStore.storeOverride = ""
        MirzaRatingStore.rateFromSettings(context)
        val launched = shadowOf(context.applicationContext as Application).nextStartedActivity
        assertEquals("com.farsitel.bazaar", launched.`package`)
        assertTrue(events.any { it.startsWith("rating_prompt_tapped") && it.contains("store=site") && it.contains("surface=settings") })
        seedEligible("bazaar")
        assertFalse(MirzaRatingStore.shouldShow(context, blocked = false, fieldEmpty = true, nowMs = now))
    }

    /** Owner, 30 Dec 2026: the site's build asks too, for the store that is on the phone. */
    @Test
    fun `a site build asks for the store on the phone and stays quiet without one`() {
        MirzaRatingStore.storeOverride = null
        assertEquals("", MirzaRatingStore.activeStore(context))
        MirzaRatingStore.clearForTests(context)
        shadowOf(context.packageManager).installPackage(
            android.content.pm.PackageInfo().apply {
                packageName = "ir.mservices.market"
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "ir.mservices.market"; enabled = true }
            },
        )
        MirzaRatingStore.clock = { now }
        assertEquals("myket", MirzaRatingStore.activeStore(context))
        seedEligible(null)
        assertTrue(MirzaRatingStore.shouldShow(context, blocked = false, fieldEmpty = true, nowMs = now))
        MirzaRatingStore.openStore(context)
        assertEquals("ir.mservices.market", shadowOf(context.applicationContext as Application).nextStartedActivity.`package`)
    }

    @Test
    fun `immediate delete after dictation triggers friction cooldown and hides prompt`() {
        seedEligible("bazaar")
        MirzaRatingStore.recordDictationWritten(context, 12, now - 2_000L)
        MirzaRatingStore.recordDeleted(context, now)
        assertFalse(MirzaRatingStore.shouldShow(context, blocked = false, fieldEmpty = true, nowMs = now))
    }
}

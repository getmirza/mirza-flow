package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaUpdatePolicy.Answer
import app.getmirza.keyboard.full.MirzaUpdatePolicy.ChipInput
import app.getmirza.keyboard.full.MirzaUpdatePolicy.ChipKind
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Device
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Phase
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The full keyboard's update decisions (spec ر۳–ر۷, work package U1), in plain Kotlin: which version wins, which
 * address is trusted, when to look, when the top bar's chip shows, and when Android may install without a tap.
 */
class MirzaUpdatePolicyTest {
    private val sha = "a".repeat(64)
    private fun feed(code: Int, channel: String = MirzaUpdateFeed.STABLE, url: String = "https://getmirza.ir/app/keyboard-full/k-$code.apk", minSdk: Int = 26, forced: Boolean = false) =
        MirzaUpdateFeed("1.0.$code-alpha$code", code, url, 1_000, sha, minSdk, forced, "• تازه", channel)

    private val hour = 60 * 60 * 1000L

    @Test
    fun `the full keyboard reads only its own lists, never the voice keyboard's or qalam's`() {
        val stable = MirzaUpdateConfig.build(debug = false, channel = "stable", store = "", inAppUpdate = true, testUrl = null)
        val beta = MirzaUpdateConfig.build(debug = false, channel = "beta", store = "", inAppUpdate = true, testUrl = null)
        assertEquals(listOf("https://getmirza.ir/app/keyboard-full/latest.json"), stable.lists.map { it.first })
        assertEquals(
            listOf("https://getmirza.ir/app/keyboard-full/latest.json", "https://getmirza.ir/app/beta/keyboard-full/latest.json"),
            beta.lists.map { it.first },
        )
        val others = listOf("https://getmirza.ir/app/beta/keyboard/latest.json", "https://getmirza.ir/app/beta/latest.json", "https://getmirza.ir/app/latest.json")
        for (url in (stable.lists + beta.lists).map { it.first }) assertFalse(url, url in others)
        assertTrue(stable.selfUpdate)
        assertNull(stable.debugOrigin)
    }

    @Test
    fun `only an account the server names reads the alpha list, and never in a store build`() {
        val site = MirzaUpdateConfig.build(debug = false, channel = "stable", store = "", inAppUpdate = true, testUrl = null)
        val alpha = "https://getmirza.ir/app/beta/keyboard-full/alpha.json"
        assertEquals(site.lists, site.listsFor(alphaUser = false))
        assertEquals(site.lists.map { it.first } + alpha, site.listsFor(alphaUser = true).map { it.first })
        val store = MirzaUpdateConfig.build(debug = false, channel = "stable", store = "bazaar", inAppUpdate = false, testUrl = null)
        assertEquals(store.lists, store.listsFor(alphaUser = true))
        // The alpha's file is trusted; the public version published after it wins with its higher code.
        val file = "https://getmirza.ir/app/beta/keyboard-full/mirza-keyboard-1.2.12-alpha7.apk"
        val found = feed(272, MirzaUpdateFeed.ALPHA, file)
        assertEquals(found, MirzaUpdatePolicy.pick(listOf(feed(270), found), running = 271, sdk = 35, debugOrigin = null))
        assertEquals(280, MirzaUpdatePolicy.pick(listOf(feed(280), found), running = 272, sdk = 35, debugOrigin = null)?.versionCode)
    }

    @Test
    fun `the newest version code wins, the public list on a tie, and a version for a newer android is skipped`() {
        val pick = { feeds: List<MirzaUpdateFeed?>, sdk: Int -> MirzaUpdatePolicy.pick(feeds, running = 17, sdk = sdk, debugOrigin = null) }
        assertEquals(19, pick(listOf(feed(18), feed(19, MirzaUpdateFeed.BETA)), 35)?.versionCode)
        assertEquals(MirzaUpdateFeed.STABLE, pick(listOf(feed(19, MirzaUpdateFeed.BETA), feed(19)), 35)?.channel)
        assertNull("the running version is not news", pick(listOf(feed(17), null), 35))
        assertEquals(18, pick(listOf(feed(18), feed(20, minSdk = 36)), 35)?.versionCode)
        // Names are not compared: «1.0.16-alpha17» and «1.0.17-alpha18» read the same as dotted numbers.
        assertEquals(18, pick(listOf(MirzaUpdateFeed("1.0.16-alpha17", 18, feed(18).url, 1_000, sha)), 35)?.versionCode)
    }

    @Test
    fun `only getmirza ir apk addresses are trusted, a test address only in a debug build`() {
        assertTrue(MirzaUpdatePolicy.trusted("https://getmirza.ir/app/keyboard-full/mirza-keyboard-full-1.0.18.apk", null))
        assertFalse(MirzaUpdatePolicy.trusted("http://getmirza.ir/app/keyboard-full/k.apk", null))
        assertFalse(MirzaUpdatePolicy.trusted("https://getmirza.ir.evil.example/k.apk", null))
        assertFalse(MirzaUpdatePolicy.trusted("https://getmirza.ir/app/keyboard-full/k.apk?x=.apk", null))
        assertFalse(MirzaUpdatePolicy.trusted("https://getmirza.ir/app/page", null))
        assertFalse(MirzaUpdatePolicy.trusted("http://10.0.2.2:8765/k.apk", null))

        val release = MirzaUpdateConfig.build(debug = false, channel = "stable", store = "", inAppUpdate = true, testUrl = "http://10.0.2.2:8765/latest.json")
        assertNull("a release build ignores the test address", release.debugOrigin)
        assertEquals(listOf("https://getmirza.ir/app/keyboard-full/latest.json"), release.lists.map { it.first })
        assertNull(MirzaUpdatePolicy.pick(listOf(feed(18, url = "http://10.0.2.2:8765/k.apk")), 17, 35, release.debugOrigin))

        val debug = MirzaUpdateConfig.build(debug = true, channel = "stable", store = "", inAppUpdate = true, testUrl = "http://10.0.2.2:8765/latest.json")
        assertEquals(listOf("http://10.0.2.2:8765/latest.json"), debug.lists.map { it.first })
        assertEquals("http://10.0.2.2:8765", debug.debugOrigin)
        assertEquals(18, MirzaUpdatePolicy.pick(listOf(feed(18, url = "http://10.0.2.2:8765/k.apk")), 17, 35, debug.debugOrigin)?.versionCode)
        assertNull("only the test address's own origin", MirzaUpdatePolicy.pick(listOf(feed(18, url = "http://10.0.2.3:8765/k.apk")), 17, 35, debug.debugOrigin))
    }

    @Test
    fun `a version without its size and fingerprint is never offered`() {
        assertNull(MirzaUpdatePolicy.pick(listOf(feed(18).copy(sha256 = "")), 17, 35, null))
        assertNull(MirzaUpdatePolicy.pick(listOf(feed(18).copy(sha256 = "xyz")), 17, 35, null))
        assertNull(MirzaUpdatePolicy.pick(listOf(feed(18).copy(sizeBytes = 0)), 17, 35, null))
    }

    @Test
    fun `a check runs at most every four hours and never before the first unlock`() {
        val now = 100 * hour
        assertTrue(MirzaUpdatePolicy.checkDue(now, lastTry = 0, unlocked = true))
        assertFalse(MirzaUpdatePolicy.checkDue(now, lastTry = 0, unlocked = false))
        assertFalse(MirzaUpdatePolicy.checkDue(now, lastTry = now - 3 * hour, unlocked = true))
        assertTrue(MirzaUpdatePolicy.checkDue(now, lastTry = now - 4 * hour, unlocked = true))
        assertTrue("a clock set back does not stop checks for days", MirzaUpdatePolicy.checkDue(now, lastTry = now + 48 * hour, unlocked = true))
    }

    @Test
    fun `a background download waits for wi-fi unless the person asked or the update is forced`() {
        assertFalse(MirzaUpdatePolicy.anyNetwork(userAsked = false, forced = false))
        assertTrue(MirzaUpdatePolicy.anyNetwork(userAsked = true, forced = false))
        assertTrue(MirzaUpdatePolicy.anyNetwork(userAsked = false, forced = true))
    }

    private fun input(
        offer: Int? = 18, forced: Boolean = false, phase: Phase = Phase.READY, notice: Int? = null,
        dismissedCode: Int = 0, dismissedUntil: Long = 0, now: Long = 10 * hour, typing: Boolean = false,
    ) = ChipInput(offer, forced, phase, null, notice, dismissedCode, dismissedUntil, now, typing)

    @Test
    fun `the chip shows at open, goes when typing starts, and a dismissed version stays away until the next version`() {
        assertEquals(ChipKind.UPDATE, MirzaUpdatePolicy.chip(input())?.kind)
        assertEquals(ChipKind.UPDATE, MirzaUpdatePolicy.chip(input(phase = Phase.IDLE))?.kind)
        assertEquals(ChipKind.UPDATE, MirzaUpdatePolicy.chip(input(phase = Phase.FAILED))?.kind)
        assertEquals(ChipKind.DOWNLOADING, MirzaUpdatePolicy.chip(input(phase = Phase.DOWNLOADING))?.kind)
        assertTrue(MirzaUpdatePolicy.chip(input())!!.dismissible)
        assertNull("typing comes first", MirzaUpdatePolicy.chip(input(typing = true)))
        assertNull(MirzaUpdatePolicy.chip(input(offer = null)))

        val now = 10 * hour
        val until = MirzaUpdatePolicy.dismissedUntil(now)
        assertNull(MirzaUpdatePolicy.chip(input(dismissedCode = 18, dismissedUntil = until, now = now + 23 * hour)))
        // Spec ر۷ (owner, 3 Azar 1405): «کاربر بتواند ببندد و تا نسخهٔ بعد دوباره نیاید».
        assertNull("still away after a day", MirzaUpdatePolicy.chip(input(dismissedCode = 18, dismissedUntil = until, now = now + 24 * hour)))
        assertNull("still away a month later", MirzaUpdatePolicy.chip(input(dismissedCode = 18, dismissedUntil = until, now = now + 720 * hour)))
        assertNotNull("a newer version is news again", MirzaUpdatePolicy.chip(input(offer = 19, dismissedCode = 18, dismissedUntil = until, now = now + hour)))
    }

    @Test
    fun `a forced update cannot be dismissed and still never takes the place of typing`() {
        val chip = MirzaUpdatePolicy.chip(input(forced = true, dismissedCode = 18, dismissedUntil = 100 * hour))
        assertEquals(ChipKind.UPDATE, chip?.kind)
        assertFalse(chip!!.dismissible)
        assertNull(MirzaUpdatePolicy.chip(input(forced = true, typing = true)))
    }

    @Test
    fun `after a silent install the notice shows once`() {
        val chip = MirzaUpdatePolicy.chip(input(offer = null, notice = 18))
        assertEquals(ChipKind.UPDATED, chip?.kind)
        assertTrue(chip!!.dismissible)
        assertNull(MirzaUpdatePolicy.chip(input(offer = null, notice = 18, typing = true)))
        assertNull(MirzaUpdatePolicy.chip(input(offer = null, notice = null)))
    }

    private fun device(
        sdk: Int = 35, target: Int = 36, can: Boolean = true, declares: Boolean = true, owner: String? = null, refused: Boolean = false,
    ) = Device(sdk, target, can, declares, owner, "app.getmirza.keyboard.full", refused)

    @Test
    fun `silent install needs android 12, the install permission, a recent target and no other update owner`() {
        assertTrue(MirzaUpdatePolicy.silentPossible(device()))
        assertFalse("Android 11", MirzaUpdatePolicy.silentPossible(device(sdk = 30)))
        assertTrue(MirzaUpdatePolicy.silentPossible(device(sdk = 31, target = 29)))
        assertFalse(MirzaUpdatePolicy.silentPossible(device(sdk = 34, target = 30)))
        assertFalse(MirzaUpdatePolicy.silentPossible(device(sdk = 35, target = 32)))
        assertFalse(MirzaUpdatePolicy.silentPossible(device(sdk = 36, target = 33)))
        assertFalse("no «install from this app»", MirzaUpdatePolicy.silentPossible(device(can = false)))
        assertFalse("permission not declared", MirzaUpdatePolicy.silentPossible(device(declares = false)))
        assertFalse("a store owns the updates", MirzaUpdatePolicy.silentPossible(device(owner = "com.android.vending")))
        assertTrue(MirzaUpdatePolicy.silentPossible(device(owner = "app.getmirza.keyboard.full")))
        assertFalse("Android asked once anyway: from then on a tap", MirzaUpdatePolicy.silentPossible(device(refused = true)))

        assertEquals(Route.SILENT, MirzaUpdatePolicy.route("", true, device()))
        assertEquals(Route.PROMPT, MirzaUpdatePolicy.route("", true, device(sdk = 30)))
        assertEquals(Route.ASK_PERMISSION, MirzaUpdatePolicy.route("", true, device(can = false)))
    }

    @Test
    fun `without a tap only a silent install is committed, and only while the keyboard is hidden`() {
        assertTrue(MirzaUpdatePolicy.commitNow(Route.SILENT, keyboardShowing = false, userTapped = false))
        assertFalse(MirzaUpdatePolicy.commitNow(Route.SILENT, keyboardShowing = true, userTapped = false))
        // Spec ر۳: a silent install happens «وقتی کیبورد روی صفحه نیست»; the person's tap is no exception (review R5).
        assertFalse(MirzaUpdatePolicy.commitNow(Route.SILENT, keyboardShowing = true, userTapped = true))
        assertFalse(MirzaUpdatePolicy.commitNow(Route.PROMPT, keyboardShowing = false, userTapped = false))
        assertTrue(MirzaUpdatePolicy.commitNow(Route.PROMPT, keyboardShowing = false, userTapped = true))
        for (r in listOf(Route.ASK_PERMISSION, Route.STORE_PAGE, Route.NONE)) assertFalse(MirzaUpdatePolicy.commitNow(r, false, true))
    }

    @Test
    fun `a store build opens its store page and never installs`() {
        val bazaar = MirzaUpdateConfig.build(debug = false, channel = "stable", store = "bazaar", inAppUpdate = false, testUrl = null)
        assertFalse(bazaar.selfUpdate)
        assertEquals(Route.STORE_PAGE, MirzaUpdatePolicy.route("bazaar", bazaar.selfUpdate, device()))
        assertEquals(Route.STORE_PAGE, MirzaUpdatePolicy.route("myket", false, device()))
        assertEquals(Route.NONE, MirzaUpdatePolicy.route("", false, device()))
        assertEquals("bazaar://details?id=app.getmirza.keyboard.full", MirzaUpdatePolicy.storePage("bazaar", "app.getmirza.keyboard.full"))
        assertEquals("myket://details?id=app.getmirza.keyboard.full", MirzaUpdatePolicy.storePage("myket", "app.getmirza.keyboard.full"))
        assertEquals("https://cafebazaar.ir/app/app.getmirza.keyboard.full", MirzaUpdatePolicy.storeWeb("bazaar", "app.getmirza.keyboard.full"))
        assertNull(MirzaUpdatePolicy.storePage("", "app.getmirza.keyboard.full"))
        // Even with the flag alone (IN_APP_UPDATE on by mistake), a store name turns self-install off.
        assertFalse(MirzaUpdateConfig.build(debug = false, channel = "stable", store = "myket", inAppUpdate = true, testUrl = null).selfUpdate)
    }

    @Test
    fun `a manual check that reached no server never says you have the latest`() {
        assertEquals(Answer.NOT_REACHED, MirzaUpdatePolicy.answer(reached = false, offer = null))
        assertEquals(Answer.LATEST, MirzaUpdatePolicy.answer(reached = true, offer = null))
        assertEquals(Answer.FOUND, MirzaUpdatePolicy.answer(reached = false, offer = feed(18)))
        assertEquals("the site answered, but with no usable list", Answer.NOT_FOUND, MirzaUpdatePolicy.answer(reached = false, offer = null, siteAnswered = true))
        // Review of alpha53 (1 Dec), finding 6: one list read and another one not (an error, or no answer) is not "the latest".
        assertEquals(Answer.NOT_FOUND, MirzaUpdatePolicy.answer(reached = true, offer = null, siteAnswered = true, all = false))
        assertEquals(Answer.NOT_FOUND, MirzaUpdatePolicy.answer(reached = true, offer = null, siteAnswered = false, all = false))
        assertEquals(Answer.LATEST, MirzaUpdatePolicy.answer(reached = true, offer = null, siteAnswered = false, all = true))
        assertEquals(Answer.FOUND, MirzaUpdatePolicy.answer(reached = true, offer = feed(18), siteAnswered = true, all = false))
        val notReached = MirzaUpdateText.answer(Answer.NOT_REACHED, "1.0.17-alpha18")
        assertFalse(notReached, notReached.contains("تازه‌ترین"))
        assertTrue(notReached, notReached.contains("اینترنت"))
        assertTrue(MirzaUpdateText.answer(Answer.LATEST, "1.0.17-alpha18").contains("تازه‌ترین"))
    }

    /** Emulator, 25 Nov: «۱.۰.۱۹-alpha۲۰» showed as «alpha۲۰-۱.۰.۱۹» inside the Persian sentence. */
    @Test
    fun `version names keep their order inside persian text`() {
        val latest = MirzaUpdateText.answer(Answer.LATEST, "1.0.19-alpha20")
        assertTrue(latest, latest.contains("\u2066۱.۰.۱۹-alpha۲۰\u2069"))
        assertEquals("\u2066۱.۰.۱۹-alpha۲۰\u2069", MirzaUpdateText.version("1.0.19-alpha20"))
    }

    /**
     * Emulator, 25 Nov: WorkManager switches its own receiver on and off around the update download; the engine took
     * that change of this app for a new add-on and hid the keys while the person typed.
     */
    @Test
    fun `a component switched inside this app is not an add-on change, the whole app is`() {
        val own = "app.getmirza.keyboard.full"
        val changed = "android.intent.action.PACKAGE_CHANGED"
        assertTrue(MirzaOwnPackageChange.componentsOnly(changed, own, own, arrayOf("androidx.work.impl.background.systemalarm.RescheduleReceiver")))
        assertFalse(MirzaOwnPackageChange.componentsOnly(changed, own, own, arrayOf(own)))
        assertFalse(MirzaOwnPackageChange.componentsOnly(changed, own, own, null))
        assertFalse(MirzaOwnPackageChange.componentsOnly(changed, "com.other.addon", own, arrayOf("com.other.addon.Keyboard")))
        assertFalse(MirzaOwnPackageChange.componentsOnly("android.intent.action.PACKAGE_REPLACED", own, own, arrayOf("x")))
    }

    @Test
    fun `update events carry codes and counts, never the notes`() {
        val f = feed(18).copy(notes = "• متن یادداشت نسخه")
        val events = listOf(
            MirzaUpdatePolicy.event(MirzaUpdatePolicy.FOUND, f),
            MirzaUpdatePolicy.event(MirzaUpdatePolicy.DOWNLOADED, f, mapOf("ms" to 1200L, "resumed" to true)),
            MirzaUpdatePolicy.event(MirzaUpdatePolicy.INSTALL_STARTED, f, mapOf("route" to "silent")),
            MirzaUpdatePolicy.event(MirzaUpdatePolicy.INSTALLED, null, mapOf("from" to 17, "to" to 18, "route" to "silent")),
            MirzaUpdatePolicy.failed(f, "download", "SHA-256 mismatch: got 1234 for «متن»"),
        )
        assertEquals(listOf("full_update_found", "full_update_downloaded", "full_update_install_started", "full_update_installed", "full_update_failed"), events.map { it.first })
        assertEquals(18, events[0].second["version_code"])
        for ((name, props) in events) for (v in props.values) assertFalse("$name: $v", v.toString().contains("یادداشت") || v.toString().contains("متن"))
        val reason = events[4].second["reason"] as String
        assertTrue(reason, Regex("^[a-z0-9_]{1,32}$").matches(reason))
        assertEquals("download", events[4].second["stage"])
    }
}

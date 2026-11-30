package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Answer
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Phase
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Route
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import java.util.concurrent.Executor
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Wave 2b review of the full keyboard's updater (U-1 … U-6): only the exact, checked bytes of the offer the keyboard
 * holds now, of this app and of a newer version, ever reach Android's installer; no redirect, no unbounded download,
 * no stale offer; a silent install only while the keyboard is away; callbacks of an old session change nothing.
 * The real updater against a local copy of the site (UpdateTestServer); Android's installer is Robolectric's.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaUpdateSafetyTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: UpdateTestServer
    private val events = mutableListOf<String>()
    private val commits = mutableListOf<Int>()
    private var now = 1_800_000_000_000L
    private val own get() = context.packageName

    /** Stands in for Android's installer: records the version it was asked to install. */
    private val scheduled = mutableListOf<Pair<Boolean, Boolean>>()
    private val fakeInstaller = MirzaUpdater.Installer { _, expected, stillWanted, register ->
        if (stillWanted()) { commits += expected.versionCode; register(commits.size); commits.size } else null
    }

    @Before
    fun setUp() {
        server = UpdateTestServer()
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
        MirzaUpdater.clearForTests(context)
    }

    @After
    fun tearDown() {
        server.close()
        Monitoring.errors = null
        MirzaUpdates.instance = null
    }

    private fun config(testUrl: String? = server.listUrl, debug: Boolean = true) =
        MirzaUpdateConfig.build(debug = debug, channel = "stable", store = "", inAppUpdate = true, testUrl = testUrl)

    private fun device(sdk: Int = 36, can: Boolean = true) = MirzaUpdatePolicy.Device(sdk, 36, can, true, null, own, false)

    private fun updater(
        config: MirzaUpdateConfig = config(),
        running: Int = 17,
        installer: MirzaUpdater.Installer = fakeInstaller,
        io: Executor = Executor { it.run() },
        main: (Long, () -> Unit) -> Unit = { _, block -> block() },
        feedTimeoutMs: Long = 30_000,
        private: () -> Boolean = { false },
        archiveOk: (File, MirzaUpdateInstaller.Expected) -> Boolean = { _, _ -> true },
        device: MirzaUpdatePolicy.Device = device(),
    ) = MirzaUpdater(
        context = context,
        config = config,
        running = running,
        runningName = "1.0.$running-alpha$running",
        http = OkHttpClient(),
        io = io,
        main = main,
        scheduleDownload = { any, replace -> scheduled += any to replace },
        device = { device },
        installer = installer,
        clock = { now },
        feedTimeoutMs = feedTimeoutMs,
        isPrivate = private,
        archiveOk = archiveOk,
    ).also { it.onStart() }

    private fun check(u: MirzaUpdater): Answer? {
        var answer: Answer? = null
        u.check(manual = false) { a, _ -> answer = a }
        return answer
    }

    // ---- U-1: readiness belongs to one offer; the installer checks what it copies ---------------------------------

    @Test
    fun `U-1 a list refresh during the download never makes the new offer ready with the old bytes`() {
        server.publish(18)
        val u = updater()
        check(u)
        val other = ByteArray(200_000) { (it * 7 % 253).toByte() }
        // While the APK is on its way, the site replaces version 18 by another build of 18 (another digest).
        server.onApkRequest = {
            server.publish(18, sha256 = server.sha256(other), size = other.size.toLong())
            check(u)
        }
        u.downloadNow()
        assertEquals("the new offer holds", server.sha256(other), u.offer?.sha256)
        assertNull("bytes checked against the old digest are not the new offer's file", u.readyFile())
        assertNotEquals(Phase.READY, u.phase)
        u.onKeyboardShown(false)
        assertTrue("nothing installed", commits.isEmpty())
    }

    @Test
    fun `U-1 the same version with another digest gets its own file`() {
        server.publish(18)
        val u = updater()
        check(u)
        u.downloadNow()
        val first = u.readyFile()!!
        server.apk = ByteArray(200_000) { (it * 7 % 253).toByte() }
        server.publish(18)
        check(u)
        assertNull("the first build's file is not the second build's", u.readyFile())
        assertEquals(MirzaUpdater.Download.DONE, u.downloadNow())
        assertNotEquals(first.name, u.readyFile()!!.name)
        assertArrayEquals(server.apk, u.readyFile()!!.readBytes())
    }

    @Test
    fun `U-1 the session gets exactly the checked bytes of this app's newer version, or it is abandoned`() {
        val apk = server.apk
        val sha = server.sha
        val file = File(context.cacheDir, "u1-test.apk").apply { writeBytes(apk) }
        val pi = context.packageManager.packageInstaller
        fun expected(code: Int = 18, size: Long = apk.size.toLong(), digest: String = sha) =
            MirzaUpdateInstaller.Expected(own, code, running = 17, sha256 = digest, size = size)
        fun archive(pkg: String = own, code: Long = 18) = { _: File -> MirzaUpdateInstaller.Archive(pkg, code) }
        fun commit(e: MirzaUpdateInstaller.Expected, a: (File) -> MirzaUpdateInstaller.Archive?, wanted: () -> Boolean = { true }) =
            MirzaUpdateInstaller.commit(context, file, e, wanted, {}, a)

        assertNull("another app's package", commit(expected(), archive(pkg = "com.example.other")))
        assertNull("the APK says another version than the list", commit(expected(), archive(code = 19)))
        assertNull("the same version as the one running", commit(expected(code = 17), archive(code = 17)))
        assertNull("not an APK Android can read", commit(expected(), { null }))
        assertNull("a size that is not the list's", commit(expected(size = apk.size + 1L), archive()))
        assertNull("bytes that are not the list's digest", commit(expected(digest = "a".repeat(64)), archive()))
        assertNull("the keyboard came back meanwhile", commit(expected(), archive(), wanted = { false }))
        assertTrue("every refused try leaves no session behind", pi.mySessions.isEmpty())

        val id = commit(expected(), archive())
        assertTrue(id != null)
        assertEquals(listOf(id), pi.mySessions.map { it.sessionId })
    }

    @Test
    fun `U-1 an APK that is not this app's newer version is refused at download and never offered again`() {
        server.publish(18)
        var reads = 0
        val u = updater(archiveOk = { _, e -> reads++; e.versionCode == 99 })
        check(u)
        assertEquals(MirzaUpdater.Download.BAD, u.downloadNow())
        assertEquals(1, reads)
        assertNull("the chip does not offer it", u.chip(typing = false))
        assertNull(u.offer)
        check(u)
        assertNull("not taken in again from the same list", u.offer)
        assertEquals(MirzaUpdater.Download.NOTHING, u.downloadNow())
        u.onKeyboardShown(false)
        assertTrue(commits.isEmpty())
        assertTrue(events.toString(), events.any { it.startsWith("full_update_failed") && "reason=archive" in it })
        server.apk = ByteArray(200_000) { (it * 7 % 253).toByte() }
        server.publish(18)
        check(u)
        assertEquals("another build of the version is news again", 18, u.offer?.versionCode)
    }

    @Test
    fun `U-1 U-2 a wrong digest or a redirect is not offered again either`() {
        server.publish(18, sha256 = "c".repeat(64))
        val u = updater()
        check(u)
        assertEquals(MirzaUpdater.Download.BAD, u.downloadNow())
        assertNull(u.chip(typing = false))
        check(u)
        assertNull(u.offer)
        server.publish(19, url = "${server.origin}/r.apk")
        check(u)
        assertEquals(MirzaUpdater.Download.BAD, u.downloadNow())
        assertNull(u.chip(typing = false))
        u.onKeyboardShown(false)
        assertTrue(commits.isEmpty())
    }

    // ---- U-2: no redirect, bounded sizes and time, a stored offer checked again ----------------------------------

    @Test
    fun `U-2 an APK address that redirects is refused and never installed`() {
        UpdateTestServer().use { elsewhere ->
            elsewhere.apk = server.apk
            server.redirectTo = elsewhere.apkUrl
            server.publish(18, url = "${server.origin}/r.apk")
            val u = updater()
            check(u)
            assertEquals(MirzaUpdater.Download.BAD, u.downloadNow())
            assertNull(u.readyFile())
            assertTrue("the other host was never asked", elsewhere.ranges.isEmpty())
            assertTrue(events.toString(), events.any { it.startsWith("full_update_failed") && "reason=redirect" in it })
            u.onKeyboardShown(false)
            assertTrue(commits.isEmpty())
        }
    }

    @Test
    fun `U-2 a list address that redirects is not read`() {
        UpdateTestServer().use { elsewhere ->
            elsewhere.publish(18, url = "${server.origin}/k.apk")
            server.redirectTo = elsewhere.listUrl
            val u = updater(config = config(testUrl = "${server.origin}/r.json"))
            // The site answered: not a connection problem (owner, 1 Dec).
            assertEquals(Answer.NOT_FOUND, check(u))
            assertNull(u.offer)
            assertEquals(0, elsewhere.listRequests)
        }
    }

    @Test
    fun `U-2 a list bigger than a list can be, or an APK above the cap, is not offered`() {
        server.feed = """{"latest_version":"1.0.18","version_code":18,"update_url":"${server.apkUrl}","size_bytes":${server.apk.size},""" +
            """"sha256":"${server.sha}","changelog":"${"x".repeat(MirzaUpdatePolicy.MAX_FEED_BYTES)}"}"""
        val u = updater()
        assertEquals(Answer.NOT_FOUND, check(u))
        assertNull(u.offer)
        server.publish(18, size = MirzaUpdatePolicy.MAX_APK_BYTES + 1)
        assertEquals(Answer.LATEST, check(u))
        assertNull(u.offer)
    }

    @Test
    fun `U-2 a download longer than the declared size stops and is refused`() {
        server.publish(18, size = 1_000)
        val u = updater()
        check(u)
        assertEquals(MirzaUpdater.Download.BAD, u.downloadNow())
        assertNull(u.readyFile())
        assertTrue(events.toString(), events.any { it.startsWith("full_update_failed") && "reason=size_mismatch" in it })
    }

    // Owner, 1 Dec: «بررسی به‌روزرسانی» said to check the internet while both lists answered 404. A list the site
    // answers with an error, or a list that cannot be read, is "nothing found now", reported as an event; only no
    // answer at all (no route, a timeout, a name that does not resolve) is about the connection.
    @Test
    fun `a list the site answers with 404 is nothing found now, not the connection, and is reported`() {
        server.listStatus = 404
        val u = updater()
        assertEquals(Answer.NOT_FOUND, check(u))
        assertTrue(events.toString(), events.any { it.startsWith("full_update_list_error") && "status=404" in it })
        val text = MirzaUpdateText.answer(Answer.NOT_FOUND, "1.0.36-alpha53")
        assertEquals("الان نسخه‌ی تازه‌ای پیدا نشد؛ بعداً دوباره بررسی کنید.", text)
    }

    @Test
    fun `a list that is not json is nothing found now`() {
        server.feed = "<html>not a list</html>"
        assertEquals(Answer.NOT_FOUND, check(updater()))
        assertTrue(events.toString(), events.any { it.startsWith("full_update_list_error") && "reason=bad_list" in it })
    }

    // Review of alpha53 (1 Dec), finding 6: a list the site answers with no version in it is not "you have the latest".
    @Test
    fun `a list with no version code is nothing found now, and is reported`() {
        server.feed = """{"latest_version":"1.0.18","update_url":"${server.apkUrl}"}"""
        assertEquals(Answer.NOT_FOUND, check(updater()))
        assertTrue(events.toString(), events.any { it.startsWith("full_update_list_error") && "reason=no_version" in it })
    }

    @Test
    fun `a list error is reported at most once a day from the background, every time from the button`() {
        server.listStatus = 404
        val u = updater()
        check(u)
        check(u)
        assertEquals("background: once", 1, events.count { it.startsWith("full_update_list_error") })
        var answer: Answer? = null
        u.check(manual = true) { a, _ -> answer = a }
        assertEquals(Answer.NOT_FOUND, answer)
        assertEquals("the button: reported", 2, events.count { it.startsWith("full_update_list_error") })
        now += 25 * 60 * 60 * 1000L
        check(u)
        assertEquals("a day later: once more", 3, events.count { it.startsWith("full_update_list_error") })
    }

    @Test
    fun `no server at the address is the connection`() {
        val closed = server.origin
        server.close()
        val u = updater(config = config(testUrl = "$closed/keyboard-full/latest.json"))
        assertEquals(Answer.NOT_REACHED, check(u))
        server = UpdateTestServer()
    }

    @Test
    fun `U-2 a list that does not answer in time counts as not reached`() {
        server.publish(18)
        server.listDelayMs = 3_000
        val u = updater(feedTimeoutMs = 500)
        val started = System.currentTimeMillis()
        assertEquals(Answer.NOT_REACHED, check(u))
        assertTrue("bounded", System.currentTimeMillis() - started < 2_500)
    }

    @Test
    fun `U-2 an offer kept from a test build is not used by a build without the test address`() {
        server.publish(18)
        val debug = updater()
        check(debug)
        debug.downloadNow()
        val release = updater(config = config(testUrl = null, debug = false))
        assertNull("http://127.0.0.1 is not getmirza.ir", release.offer)
        assertNull(release.readyFile())
        release.onKeyboardShown(false)
        assertTrue(commits.isEmpty())
        assertTrue("only getmirza.ir release folders", MirzaUpdatePolicy.trusted("https://getmirza.ir/app/beta/keyboard-full/k.apk", null))
        for (bad in listOf(
            "https://getmirza.ir/app/keyboard-full/../../other/k.apk",
            "https://getmirza.ir/app/keyboard-full/%2e%2e/k.apk",
            "https://getmirza.ir/other/k.apk",
            "https://getmirza.ir/app/k.apk",
            "https://getmirza.ir:8443/app/keyboard-full/k.apk",
            "https://user@getmirza.ir/app/keyboard-full/k.apk",
            "https://getmirza.ir/app/keyboard-full/k.apk#x",
            "https://getmirza.ir/app/keyboard-full//k.apk",
            "https://GETMIRZA.IR/app/keyboard-full/k.apk.exe",
        )) assertFalse(bad, MirzaUpdatePolicy.trusted(bad, null))
    }

    // ---- U-3: when a silent install may run, and whose callback counts -------------------------------------------

    @Test
    fun `U-3 a download that becomes ready while the keyboard is away installs without another open and close`() {
        server.publish(18)
        val u = updater()
        check(u)
        u.onKeyboardShown(false)
        u.downloadNow()
        assertEquals(listOf(18), commits)
    }

    @Test
    fun `U-3 the keyboard coming back while the APK is copied stops the commit`() {
        server.publish(18)
        lateinit var u: MirzaUpdater
        var committed = false
        u = updater(installer = MirzaUpdater.Installer { _, _, stillWanted, _ ->
            u.onKeyboardShown(true) // the person opens the keyboard while the copy runs
            if (stillWanted()) { committed = true; 1 } else null
        })
        check(u)
        u.downloadNow()
        u.onKeyboardShown(false)
        assertFalse(committed)
    }

    @Test
    fun `U-3 an old session's answer changes nothing for the new one`() {
        server.publish(18)
        var nextId = 41
        val u = updater(installer = MirzaUpdater.Installer { _, e, wanted, register -> if (wanted()) { commits += e.versionCode; register(++nextId); nextId } else null })
        check(u)
        u.downloadNow()
        u.onKeyboardShown(false) // silent try: session 42
        assertTrue(u.installNow(userTapped = true)) // the person's tap: session 43
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        // The first, untapped session asks for the person: no screen pops up, also after the tap on another session.
        u.onInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("android.content.pm.action.CONFIRM_INSTALL"), sessionId = 42)
        assertNull(shadowOf(app).nextStartedActivity)
        // Its abandonment does not end the tapped session's install.
        u.onInstallResult(PackageInstaller.STATUS_FAILURE_ABORTED, null, null, sessionId = 42)
        assertFalse(events.toString(), events.any { "reason=cancelled" in it })
        u.onInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("android.content.pm.action.CONFIRM_INSTALL"), sessionId = 43)
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity?.action)
    }

    // ---- U-4: only WorkManager's own components are no add-on change ---------------------------------------------

    @Test
    fun `U-4 a component of mirza's own package other than workmanager's still reloads the add-ons`() {
        val changed = "android.intent.action.PACKAGE_CHANGED"
        assertTrue(MirzaOwnPackageChange.componentsOnly(changed, own, own, arrayOf("androidx.work.impl.background.systemjob.SystemJobService")))
        assertFalse(MirzaOwnPackageChange.componentsOnly(changed, own, own, arrayOf("$own.SomeLanguagePack")))
        assertFalse(MirzaOwnPackageChange.componentsOnly(changed, own, own, arrayOf("androidx.work.impl.background.systemalarm.RescheduleReceiver", "$own.Theme")))
        assertFalse(MirzaOwnPackageChange.componentsOnly(changed, own, own, arrayOf("androidx.workx.Fake")))
    }

    // ---- U-5: server strings, dismissal by version, private mode ---------------------------------------------------

    @Test
    fun `U-5 notes and version names from the server are capped and carry no control characters`() {
        val notes = "\u202Eخط اول\u0000\u001b[31m\n" + "ب".repeat(10_000)
        server.publish(18, notes = notes.replace("\n", "\\n").replace("\u0000", "\\u0000").replace("\u001b", "\\u001b"), name = "1.0.18\u202E\\u0007" + "9".repeat(200))
        val u = updater()
        check(u)
        val offer = u.offer!!
        assertTrue(offer.notes.length <= MirzaUpdatePolicy.NOTES_MAX)
        assertTrue(offer.versionName.length <= MirzaUpdatePolicy.NAME_MAX)
        for (s in listOf(offer.notes, offer.versionName)) {
            assertFalse(s, s.any { it != '\n' && (Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() && it != '\u200C') })
        }
        assertTrue(offer.notes.startsWith("خط اول"))
    }

    @Test
    fun `U-5 a closed update stays away until the next version, a forced one cannot be closed`() {
        server.publish(18)
        val u = updater()
        check(u)
        u.dismiss()
        assertNull(u.chip(typing = false))
        now += 30L * 24 * 60 * 60 * 1000
        assertNull("still away a month later", u.chip(typing = false))
        server.publish(19)
        check(u)
        assertEquals(MirzaUpdatePolicy.ChipKind.UPDATE, u.chip(typing = false)?.kind)
        server.publish(20, forced = true)
        check(u)
        u.dismiss()
        assertEquals(MirzaUpdatePolicy.ChipKind.UPDATE, u.chip(typing = false)?.kind)
    }

    @Test
    fun `U-5 no update usage event while private mode is on`() {
        server.publish(18)
        var private = true
        val u = updater(private = { private })
        check(u)
        u.downloadNow()
        assertTrue(events.toString(), events.none { it.startsWith("full_update_") })
        private = false
        server.publish(19)
        check(u)
        assertTrue(events.toString(), events.any { it.startsWith("full_update_found") })
    }

    // ---- U-6: no file or synchronous preference work on the main thread -------------------------------------------

    @Test
    fun `U-6 R11 a found version is taken in on the update thread, not on the main thread`() {
        server.publish(18)
        val ioQueue = ArrayDeque<Runnable>()
        val mainQueue = mutableListOf<() -> Unit>()
        val u = updater(io = Executor { ioQueue += it }, main = { _, block -> mainQueue += block })
        u.check(manual = false)
        assertNull("nothing is taken in on the calling thread", u.offer)
        while (ioQueue.isNotEmpty()) ioQueue.removeFirst().run()
        assertEquals("kept by the update thread before the main thread ran anything", 18, u.offer?.versionCode)
        mainQueue.toList().forEach { it() }
    }

    // ---- R5: a tap is no exception to «while the keyboard is not on screen» -------------------------------------

    @Test
    fun `R5 a tap on the silent route waits while the keyboard is on screen and installs at the next close`() {
        server.publish(18)
        val u = updater()
        check(u)
        u.downloadNow()
        u.onKeyboardShown(true)
        assertFalse(u.installNow(userTapped = true))
        assertTrue(commits.isEmpty())
        u.onKeyboardShown(false)
        assertEquals(listOf(18), commits)
    }

    @Test
    fun `R5 reopening the keyboard while the tapped copy runs stops the commit, the next close installs`() {
        server.publish(18)
        lateinit var u: MirzaUpdater
        var calls = 0
        u = updater(installer = MirzaUpdater.Installer { _, e, stillWanted, register ->
            if (++calls == 1) u.onKeyboardShown(true) // the person presses Back and the keyboard comes back meanwhile
            if (stillWanted()) { commits += e.versionCode; register(calls); calls } else null
        })
        check(u)
        u.downloadNow()
        assertFalse("the tap's copy found the keyboard back", u.installNow(userTapped = true))
        assertTrue(commits.isEmpty())
        u.onKeyboardShown(false)
        assertEquals("the tap is kept for the next close", listOf(18), commits)
    }

    @Test
    fun `R5 on the prompt route a tap goes ahead, Android shows its own screen`() {
        server.publish(18)
        val u = updater(device = device(sdk = 30))
        check(u)
        u.downloadNow()
        u.onKeyboardShown(true)
        assertEquals(Route.PROMPT, u.route())
        assertTrue(u.installNow(userTapped = true))
        assertEquals(listOf(18), commits)
    }

    // ---- R6: a stale download never touches the current offer ---------------------------------------------------

    @Test
    fun `R6 a refresh during the download replaces the queued work and the old build's refusal leaves the new one alone`() {
        server.publish(18)
        val a = server.sha
        val bBytes = ByteArray(200_000) { (it * 7 % 253).toByte() }
        val b = server.sha256(bBytes)
        val u = updater(archiveOk = { _, e -> e.sha256 != a }) // build A is not this app's newer version
        check(u)
        assertEquals("a new offer replaces what was queued", true, scheduled.last().second)
        val bPart = File(context.cacheDir, "full-update/qalam-18-$b.apk.part")
        server.onApkRequest = {
            server.apk = bBytes
            server.publish(18, sha256 = b, size = bBytes.size.toLong())
            check(u)
            bPart.parentFile!!.mkdirs(); bPart.writeBytes(ByteArray(10)) // B's own download has begun
        }
        scheduled.clear()
        assertEquals(MirzaUpdater.Download.NOTHING, u.downloadNow())
        assertEquals("B was queued, replacing A's work", listOf(false to true), scheduled)
        assertEquals(b, u.offer?.sha256)
        assertTrue("A's refusal kept B's files", bPart.isFile)
        assertNotEquals(Phase.FAILED, u.phase)
        // A comes back in a later list: still refused, also after B is refused too.
        server.apk = ByteArray(200_000) { (it * 31 % 251).toByte() }
        server.publish(18, sha256 = "d".repeat(64))
        check(u)
        u.downloadNow() // wrong digest: this build is refused as well
        server.publish(18, sha256 = a)
        check(u)
        assertNull("A stays refused", u.offer)
    }

    @Test
    fun `R6 the progress and the give-up of a stale download do not touch the current offer`() {
        server.publish(18)
        val bBytes = ByteArray(200_000) { (it * 7 % 253).toByte() }
        val u = updater()
        check(u)
        server.onApkRequest = {
            server.apk = bBytes
            server.publish(18, sha256 = server.sha256(bBytes))
            check(u)
        }
        assertEquals(MirzaUpdater.Download.NOTHING, u.downloadNow())
        assertEquals("B's state is its own", Phase.IDLE, u.phase)
        assertNull(u.percent)
        u.downloadGaveUp() // A's worker gives up later
        assertEquals(Phase.IDLE, u.phase)
        assertTrue(events.toString(), events.none { "reason=network" in it })
    }

    // ---- R7: installer answers, early ones too -------------------------------------------------------------------

    @Test
    fun `R7 an installer answer that comes before the commit returns is not lost`() {
        server.publish(18)
        lateinit var u: MirzaUpdater
        u = updater(installer = MirzaUpdater.Installer { _, e, wanted, register ->
            if (!wanted()) return@Installer null
            register(7)
            u.onInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("android.content.pm.action.CONFIRM_INSTALL"), sessionId = 7)
            commits += e.versionCode
            7
        })
        check(u)
        u.downloadNow()
        u.onKeyboardShown(false)
        assertEquals(listOf(18), commits)
        assertEquals("the phone asked for a tap: from now on the prompt route", Route.PROMPT, u.route())
    }

    @Test
    fun `R7 a final answer ends the session, a later answer of it changes nothing`() {
        server.publish(18)
        val u = updater()
        check(u)
        u.downloadNow()
        u.onKeyboardShown(false)
        assertEquals(listOf(18), commits)
        u.onInstallResult(PackageInstaller.STATUS_FAILURE, null, null, sessionId = 1)
        u.onInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("android.content.pm.action.CONFIRM_INSTALL"), sessionId = 1)
        assertNull(shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity)
        assertEquals(Route.SILENT, u.route())
    }

    // ---- R9: private mode for the settings check and the permission page ------------------------------------------

    @Test
    fun `R9 the manual check and the permission page send no usage event in private mode`() {
        server.publish(18)
        MirzaUpdates.instance = updater(device = device(can = false), private = { MirzaUpdates.keyboardPrivate })
        MirzaUpdates.keyboardPrivate = true
        try {
            val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
            MirzaUpdates.manualCheck(activity) {}
            shadowOf(android.os.Looper.getMainLooper()).idle()
            org.robolectric.Robolectric.buildActivity(MirzaUpdateActivity::class.java, MirzaUpdateActivity.intent(context, MirzaUpdateActivity.MODE_INSTALL)).setup()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(events.toString(), events.none { it.startsWith("full_update_") })
        } finally {
            MirzaUpdates.keyboardPrivate = false
        }
    }

    // ---- KS-10: a tapped install is guarded like an automatic one ------------------------------------------------

    @Test
    fun `KS-10 a second tap while the first install is in flight opens no second session`() {
        server.publish(18)
        var nextId = 41
        val u = updater(installer = MirzaUpdater.Installer { _, e, wanted, register -> if (wanted()) { commits += e.versionCode; register(++nextId); nextId } else null })
        check(u)
        u.downloadNow()
        assertTrue(u.installNow(userTapped = true))
        assertFalse("the first session is still in flight", u.installNow(userTapped = true))
        assertEquals("one session only", listOf(18), commits)
    }
}

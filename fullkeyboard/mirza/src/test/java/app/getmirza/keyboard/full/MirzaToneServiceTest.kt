package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * K3 «لحن‌یاد» (spec ص۹; principle 2: the tone belongs to the person; principle 3: everything restorable) on the
 * real keyboard: the real service on a fake field, the real store on disk, the real settings page, and a local
 * stand-in server. Off until the person turns it on; only what the keys typed is counted, per app, never in private
 * mode or a sensitive field; counts only; «مثل خودم» sends a description made of fixed words; switching off deletes.
 * The counting rules themselves are in MirzaToneTest. No real person's text: the sentences are written for the test.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaToneServiceTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var server: HttpServer
    @Volatile private var answer = ""
    /** What the stand-in server answers with; other than 200, the body is an error and no text. */
    @Volatile private var status = 200
    private val sent = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()

    private val notes = "com.example.notes" // the harness's field
    private val office = "org.example.office"
    private val spoken = "میخوام برم خونه"
    private val written = "میخواهم به خانه بروم"

    @Before
    fun setUp() {
        MirzaToneStore.resetForTests()
        context.getSharedPreferences("mirza_tone", Context.MODE_PRIVATE).edit().clear().commit()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dictation/cleanup") { ex ->
            val got = JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            sent += got
            val body = (if (status != 200) JSONObject().put("detail", "refused") else
                JSONObject().put("text", answer).put("uid", "t1").put("raw_text", got.getString("text")).put("style", got.opt("style")))
                .toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        kb.start()
        kb.attachWindow()
        val prefs = app.getmirza.qalam.Prefs(context)
        prefs.apiBase = "http://127.0.0.1:${server.address.port}"
        fun b64(s: String) = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())
        prefs.accessToken = b64("""{"alg":"none"}""") + "." + b64("""{"sub":"u","exp":${System.currentTimeMillis() / 1000 + 3600}}""") + ".sig"
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
        kb.idle(500)
    }

    @After
    fun tearDown() {
        kb.stop()
        server.stop(0)
        MirzaToneStore.resetForTests()
        context.getSharedPreferences("mirza_tone", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private val bar get() = kb.topBar.view
    private val names get() = kb.buttons(bar).map(kb::name)
    private val own = MirzaRewrite.OWN.label
    private val tone = tr("لحن", "Tone")
    private val ai = tr("هوش مصنوعی میرزا", "Mirza AI")

    /** The person types [sentence] and a new line with the keys, [times] times. */
    private fun typeLines(sentence: String, times: Int = MirzaTone.MIN_SENTENCES) = repeat(times) {
        kb.type(sentence)
        kb.press('\n'.code)
    }

    /** The keyboard closes and opens again: what was typed becomes counts. */
    private fun close() = kb.closeAndOpen()

    private fun summaryOf(app: String): String? = MirzaToneStore.apps().firstOrNull { it.packageName == app }?.summary

    private fun inApp(app: String, more: EditorInfo.() -> Unit = {}) = kb.open(kb.textField().apply { packageName = app; more() })

    /** Everything «لحن‌یاد» has on disk, as text. */
    private fun onDisk(): String = context.getSharedPreferences("mirza_tone", Context.MODE_PRIVATE).all.entries.joinToString(" ") { "${it.key}=${it.value}" }

    private fun openTones() {
        kb.tap(bar, ai)
        kb.tap(bar, tone)
    }

    @Test
    fun `K3-20 off until the person turns it on - typing teaches nothing and «مثل خودم» is not offered`() {
        assertFalse(MirzaToneStore.on)
        typeLines(spoken)
        close()
        assertEquals(emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
        assertFalse("nothing on disk: ${onDisk()}", "app:" in onDisk())
        openTones()
        for (t in MirzaRewrite.TONES) assertTrue("«${t.label}» in $names", t.label in names)
        assertFalse("«$own» in $names", own in names)
    }

    @Test
    fun `K3-21 on - what the keys typed becomes counts for that app, and none of the text is saved`() {
        MirzaToneStore.setOn(context, true)
        typeLines(spoken)
        assertEquals("nothing is counted while the person types", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
        close()
        val summary = summaryOf(notes)
        assertTrue("the notes app reads: $summary", summary != null && summary.startsWith("خودمانی، جمله‌های کوتاه"))
        val disk = onDisk()
        assertTrue("saved for the app: $disk", "app:$notes=" in disk)
        assertTrue("numbers only: $disk", Regex("on=true app:$notes=[0-9]+;[0-9,]+|app:$notes=[0-9]+;[0-9,]+ on=true").matches(disk))
        for (word in spoken.split(" ")) assertFalse("«$word» is not saved", word in disk)
        // A new start of the app reads the same counts back.
        MirzaToneStore.resetForTests()
        MirzaToneStore.load(context)
        assertTrue(MirzaToneStore.on)
        assertEquals(summary, summaryOf(notes))
    }

    @Test
    fun `K3-22 private mode and password, e-mail and no-learning fields teach nothing, and private mode drops what was typed before it`() {
        MirzaToneStore.setOn(context, true)
        kb.service.privateMode(true)
        typeLines(spoken)
        kb.service.privateMode(false)
        close()
        assertEquals("private mode", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())

        inApp(notes) { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD }
        typeLines(spoken)
        close()
        assertEquals("a password field", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())

        inApp(notes) { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        typeLines(spoken)
        close()
        assertEquals("an e-mail field", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())

        inApp(notes) { imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        typeLines(spoken)
        close()
        assertEquals("a no-learning field (an incognito tab)", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())

        inApp(notes)
        typeLines(spoken)
        kb.service.privateMode(true)
        kb.service.privateMode(false)
        close()
        assertEquals("typed before private mode", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
    }

    @Test
    fun `K3-23 text the keys did not type is not counted - written by the app, dictated or pasted`() {
        MirzaToneStore.setOn(context, true)
        val long = List(MirzaTone.MIN_SENTENCES) { spoken }.joinToString("\n")
        field.appReplace(long)
        kb.idle()
        kb.service.ownEdit("\n$long\n") // how a dictation or a server rewrite is written: straight into the field
        kb.idle()
        context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", long))
        kb.service.appPaste()
        kb.idle()
        close()
        assertEquals(emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
    }

    @Test
    fun `K3-24 each app has its own tone`() {
        MirzaToneStore.setOn(context, true)
        typeLines(spoken)
        inApp(office)
        repeat(MirzaTone.MIN_SENTENCES) {
            kb.type(written)
            kb.press('.'.code)
            kb.press('\n'.code)
        }
        close()
        val chat = summaryOf(notes)!!
        val work = summaryOf(office)!!
        assertTrue("notes: $chat", MirzaTone.Descriptor.COLLOQUIAL.label in chat && MirzaTone.Descriptor.FORMAL.label !in chat)
        assertTrue("office: $work", work.startsWith(MirzaTone.Descriptor.FORMAL.label) && MirzaTone.Descriptor.COLLOQUIAL.label !in work)
        assertTrue("office ends sentences with a full stop: $work", MirzaTone.Descriptor.END_MARK.label in work)
        assertTrue(MirzaToneStore.profile(notes) != MirzaToneStore.profile(office))
    }

    @Test
    fun `K3-25 «مثل خودم» sends style own, the fixed-word profile of this app and only the selection, and the answer is a proposal with «برگردان»`() {
        MirzaToneStore.setOn(context, true)
        typeLines(spoken)
        close()
        val text = "سلام. می‌خواهم فردا بیایم"
        field.appReplace(text, cursor = 0)
        kb.idle()
        field.setSelection(6, text.length)
        kb.idle(500)
        openTones()
        assertTrue("«$own» after the four tones: $names", own in names)
        answer = "می‌خوام فردا بیام"
        kb.tap(bar, own)
        val use = tr("بگذار", "Use it")
        kb.waitFor("the proposal") { shadowOf(android.os.Looper.getMainLooper()).idle(); use in names }
        val body = sent.single()
        assertEquals("own", body.getString("style"))
        assertEquals("only the selection goes", "می‌خواهم فردا بیایم", body.getString("text"))
        val profile = body.getString("tone_profile")
        assertEquals(MirzaToneStore.profile(notes), profile)
        assertTrue("fixed words only: $profile", Regex("[a-z_]+(,[a-z_]+)*").matches(profile))
        assertTrue(profile.length <= MirzaTone.MAX_PROFILE_CHARS)
        assertTrue("it says how the person writes here: $profile", profile.startsWith("colloquial,short_sentences"))
        assertEquals("nothing else is sent", setOf("text", "mode", "style", "tone_profile"), body.keys().asSequence().toSet())
        for (word in spoken.split(" ")) assertFalse("«$word» typed earlier is not sent", word in body.toString())
        // The same review as every rewrite (ص۵): beside the original, the person chooses, and «برگردان».
        assertEquals("nothing replaced without a tap", text, field.value)
        val page = kb.rewritePanel
        val shown = kb.views(page.view).filter { kb.shown(it, page.view) }.mapNotNull { (it as? TextView)?.text?.toString() }
        assertTrue("the proposal and the person's text: $shown", answer in shown && "می‌خواهم فردا بیایم" in shown)
        assertTrue("named «$own»: $shown", shown.any { own in it })
        kb.tap(bar, use)
        kb.idle(500)
        assertEquals("سلام. می‌خوام فردا بیام", field.value)
        kb.tap(bar, tr("برگردان", "Undo"))
        kb.idle(500)
        assertEquals(text, field.value)
    }

    @Test
    fun `K3-26 «مثل خودم» is offered only where there is enough of the person's typing, and never in private mode`() {
        MirzaToneStore.setOn(context, true)
        typeLines(spoken, MirzaTone.MIN_SENTENCES - 1)
        close()
        openTones()
        assertFalse("one sentence short: $names", own in names)
        kb.tap(bar, tr("بستن", "Close"))
        kb.tap(bar, tr("بستن", "Close"))
        typeLines(spoken, 1)
        close()
        openTones()
        assertTrue("enough now: $names", own in names)
        kb.tap(bar, tr("بستن", "Close"))
        kb.tap(bar, tr("بستن", "Close"))
        // Another app has its own count: nothing yet.
        inApp(office)
        openTones()
        assertFalse("another app: $names", own in names)
        kb.tap(bar, tr("بستن", "Close"))
        kb.tap(bar, tr("بستن", "Close"))
        // Switched off for this app in settings: not offered, and nothing is sent.
        inApp(notes)
        MirzaToneStore.setAppOn(context, notes, false)
        openTones()
        assertFalse("switched off here: $names", own in names)
        assertTrue("nothing was sent", sent.isEmpty())
    }

    @Test
    fun `K3-27 a picked word counts as typed, and a word taken back with backspace does not`() {
        MirzaToneStore.setOn(context, true)
        repeat(MirzaTone.MIN_SENTENCES) {
            kb.type("میخ")
            kb.pick("میخوام") // the bar's word in place of the letters typed
            kb.press('\n'.code)
        }
        inApp(office)
        kb.swipeReady(listOf("میخوام"))
        repeat(MirzaTone.MIN_SENTENCES) {
            kb.service.clearSwipeRejected() // the same word is swiped each round; a deleted swipe is otherwise not offered again
            kb.swipe("میخوام")
            kb.backspace() // a swiped word goes in one backspace (picked words go char by char)
            kb.type("میخ")
            kb.pick("میخوام")
            repeat("میخوام ".length) { kb.backspace() }
        }
        close()
        val picked = summaryOf(notes)
        assertTrue("picked words are the person's: $picked", picked != null && picked.startsWith(MirzaTone.Descriptor.COLLOQUIAL.label))
        assertNull("taken back: ${MirzaToneStore.apps()}", MirzaToneStore.apps().firstOrNull { it.packageName == office })
    }

    /** Every text the «میرزا» row shows now. */
    private fun rowTexts() = kb.views(bar).filter { kb.shown(it, bar) }.mapNotNull { (it as? TextView)?.text?.toString() }

    /** «مثل خودم» is tapped on [text] and the server answers [code]: what the row says. Nothing in the field may change. */
    private fun ownRefused(code: Int, text: String): List<String> {
        field.appReplace(text, cursor = 0)
        kb.idle(500)
        openTones()
        status = code
        answer = "می‌خوام فردا بیام"
        val before = sent.size
        kb.tap(bar, own)
        kb.waitFor("the server's $code") {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            sent.size > before && rowTexts().none { "در حال" in it }
        }
        kb.idle(500)
        assertEquals("$code: the field is as the person wrote it", text, field.value)
        assertFalse("$code: no proposal to put: $names", tr("بگذار", "Use it") in names)
        val page = kb.rewritePanel
        assertFalse("$code: no proposal page", kb.views(page.view).any { kb.shown(it, page.view) && (it as? TextView)?.text?.toString() == answer })
        return rowTexts()
    }

    @Test
    fun `K3-33 «مثل خودم» refused by the server changes nothing in the field, shows no proposal and says why - 422 not active yet, 502 try later`() {
        MirzaToneStore.setOn(context, true)
        typeLines(spoken)
        close()
        val text = "می‌خواهم فردا بیایم"
        // A server from before «مثل خودم» answers 422: trying again later would never work, so the row does not say so.
        val notYet = ownRefused(422, text)
        assertTrue("422: $notYet", "این گزینه هنوز روی سرور فعال نیست" in notYet)
        assertFalse("422 is not «try later»: $notYet", notYet.any { "دوباره بزنید" in it })
        kb.tap(bar, tr("بستن", "Close"))
        // A failed answer (502) may work a little later.
        val later = ownRefused(502, text)
        assertTrue("502: $later", ServerActionState.SERVER_ERROR_FA in later)
        assertEquals("each tap was one request of style own", listOf("own", "own"), sent.map { it.getString("style") })
    }

    @Test
    fun `K3-34 the row's refusal messages have English versions`() {
        val was = app.getmirza.qalam.AppLanguage.current
        try {
            app.getmirza.qalam.AppLanguage.current = app.getmirza.qalam.Lang.EN
            assertEquals("This choice is not active on the server yet", ServerActionState.NOT_ON_SERVER)
            assertEquals("The rewrite did not work; your text is unchanged", ServerActionState.messageOf(ServerActionState.Outcome.SERVER_ERROR))
        } finally {
            app.getmirza.qalam.AppLanguage.current = was
        }
        assertEquals("این گزینه هنوز روی سرور فعال نیست", ServerActionState.NOT_ON_SERVER)
        assertEquals(ServerActionState.SERVER_ERROR_FA, ServerActionState.messageOf(ServerActionState.Outcome.SERVER_ERROR))
    }

    @Test
    fun `K3-35 «پاک کردن همه» and switching «لحن‌یاد» off also forget which apps the person switched off`() {
        MirzaToneStore.setOn(context, true)
        learnt(office)
        MirzaToneStore.setAppOn(context, notes, false)
        assertTrue("the switched-off app is remembered until then: ${onDisk()}", "off:$notes" in onDisk())
        MirzaToneStore.clear(context)
        assertEquals("«پاک کردن همه»", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
        assertEquals("only the switch is left on disk", "on=true", onDisk())

        learnt(office)
        MirzaToneStore.setAppOn(context, notes, false)
        MirzaToneStore.setOn(context, false)
        assertEquals("switching off leaves only the switch on disk", "on=false", onDisk())
        MirzaToneStore.setOn(context, true)
        assertEquals("on again starts from nothing", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
        // And after a new start of the app, nothing comes back.
        MirzaToneStore.resetForTests()
        MirzaToneStore.load(context)
        assertEquals(emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
        // The app the person had switched off counts again, as any app does after a fresh start.
        learnt(notes)
        assertTrue(MirzaToneStore.profile(notes) != null)
    }

    /** What a person does on the keys: letters, a backspace after a picked word, a picked word kept, a new line. */
    private fun typeEveryWay() {
        typeLines(spoken)
        kb.pick("میخوام")
        kb.backspace()
        kb.type("میخ")
        kb.pick("میخوام")
        kb.press('\n'.code)
    }

    @Test
    fun `K3-36 while «لحن‌یاد» is off the keys do no work for it at all`() {
        assertFalse(MirzaToneStore.on)
        typeEveryWay()
        assertFalse("no buffer was ever made", kb.service.toneBufferMade)
        // Switched on afterwards: what was typed before is not there to count.
        MirzaToneStore.setOn(context, true)
        close()
        assertEquals(emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
    }

    @Test
    fun `K3-37 in an app the person switched off no key is held, so switching it on again counts nothing typed before`() {
        MirzaToneStore.setOn(context, true)
        MirzaToneStore.setAppOn(context, notes, false)
        typeEveryWay()
        assertFalse("no key was held", kb.service.toneBufferMade)
        MirzaToneStore.setAppOn(context, notes, true)
        close()
        assertNull("typed while the app was off: ${MirzaToneStore.apps()}", summaryOf(notes))
        // From here on the app counts as usual.
        typeLines(spoken)
        close()
        assertTrue(summaryOf(notes) != null)
    }

    // ---- The settings page ----

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    /** The «حریم خصوصی» page of the keyboard's settings, which holds the «لحن‌یاد» card. */
    private fun page(activity: Activity): View = MirzaKeysSettings.sections(activity).single { it.title == MirzaPrivacyPage.TITLE }.view!!
    private fun rows(page: View) = kb.views(page).filterIsInstance<ToggleRow>().filter { it.contentDescription == MirzaTonePage.TITLE || it.contentDescription.toString().startsWith("در ") }
    private fun texts(page: View) = kb.views(page).mapNotNull { (it as? TextView)?.text?.toString() }
    private fun learnt(app: String, sentence: String = "$spoken 😀") =
        MirzaToneStore.learn(context, app, List(MirzaTone.MIN_SENTENCES) { sentence }.joinToString("\n"))

    @Test
    fun `K3-28 the page is off at first, says what is kept and sent, and shows each app in plain Persian`() {
        val a = activity()
        var p = page(a)
        val master = rows(p).single()
        assertEquals(MirzaTonePage.TITLE, master.contentDescription)
        assertFalse("off until the person turns it on", master.isChecked)
        for (note in listOf(MirzaTone.STORED_NOTE, MirzaTone.SENT_NOTE, MirzaTone.CONTROL_NOTE)) assertTrue(note in texts(p))
        master.performClick()
        assertTrue(MirzaToneStore.on)
        assertTrue("nothing learnt yet: ${texts(p)}", MirzaTonePage.EMPTY in texts(p))

        // The phone knows one app by name; another is a known messenger; the third is only a package name.
        shadowOf(a.packageManager).installPackage(PackageInfo().apply {
            packageName = notes
            applicationInfo = ApplicationInfo().apply { packageName = notes; nonLocalizedLabel = "یادداشت" }
        })
        learnt(notes)
        learnt("org.telegram.messenger", written)
        MirzaToneStore.learn(context, "org.example.new", spoken)
        p = page(a)
        val lines = rows(p).map { it.contentDescription.toString() }
        assertTrue("$lines", "در یادداشت: خودمانی، جمله‌های کوتاه، با شکلک، بدون نقطه در پایان" in lines)
        assertTrue("$lines", lines.any { it.startsWith("در تلگرام: رسمی") })
        assertTrue("$lines", "در org.example.new: ${MirzaTonePage.NOT_ENOUGH}" in lines)
        assertTrue("«پاک کردن همه» is there", kb.views(p).any { it.contentDescription == MirzaTonePage.CLEAR && it.isClickable })
        assertTrue("the card has its title", MirzaTonePage.TITLE in texts(p))
    }

    @Test
    fun `K3-29 an app's switch deletes that app's counts and stops counting there, «پاک کردن همه» deletes every count, and off deletes all`() {
        MirzaToneStore.setOn(context, true)
        learnt(notes)
        learnt(office)
        val a = activity()
        val p = page(a)
        fun row(app: String) = rows(p).first { it.contentDescription.toString().startsWith("در $app:") }
        row(notes).performClick()
        assertNull(MirzaToneStore.profile(notes))
        assertFalse("deleted on disk: ${onDisk()}", "app:$notes" in onDisk())
        assertEquals("در $notes: ${MirzaTonePage.OFF_HERE}", row(notes).contentDescription)
        learnt(notes)
        assertNull("nothing is counted in an app that is switched off", summaryOf(notes))
        assertTrue("the other app is untouched", MirzaToneStore.profile(office) != null)
        // Typing in the switched-off app, through the real keyboard: still nothing.
        typeLines(spoken)
        close()
        assertNull(summaryOf(notes))
        row(notes).performClick()
        learnt(notes)
        assertTrue("on again: it counts again", MirzaToneStore.profile(notes) != null)

        kb.views(p).first { it.contentDescription == MirzaTonePage.CLEAR }.performClick()
        assertEquals(emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
        assertFalse("nothing on disk: ${onDisk()}", "app:" in onDisk())
        assertTrue("«پاک کردن همه» leaves it on", MirzaToneStore.on)

        learnt(notes)
        rows(p).first { it.contentDescription == MirzaTonePage.TITLE }.performClick()
        assertFalse(MirzaToneStore.on)
        assertFalse("switching off deletes: ${onDisk()}", "app:" in onDisk())
        assertNull(MirzaToneStore.profile(notes))
        assertEquals("the page shows no app while it is off", 1, rows(p).size)
        MirzaToneStore.setOn(context, true)
        assertEquals("on again starts from nothing", emptyList<MirzaToneStore.App>(), MirzaToneStore.apps())
    }

    @Test
    fun `K3-30 at most thirty apps are kept, and the one not typed in for the longest goes first`() {
        MirzaToneStore.setOn(context, true)
        var day = 1000
        MirzaToneStore.today = { day }
        for (i in 1..MirzaToneStore.MAX_APPS) {
            day++
            learnt("org.example.app$i")
        }
        day++
        learnt("org.example.app1") // typed in again: no longer the oldest
        day++
        learnt("org.example.newest")
        val kept = MirzaToneStore.apps().map { it.packageName }
        assertEquals(MirzaToneStore.MAX_APPS, kept.size)
        assertTrue("org.example.app1" in kept && "org.example.newest" in kept)
        assertFalse("the oldest went", "org.example.app2" in kept)
        assertFalse("and from the disk", "app:org.example.app2=" in onDisk())
        // Months without typing in an app: its counts fade until there is nothing to say.
        day += MirzaTone.HALF_LIFE_DAYS * 6
        assertNull(MirzaToneStore.profile("org.example.newest"))
    }

    @Test
    fun `K3-31 the privacy page and the draft policy say what is kept on the phone and what goes to the server`() {
        val lines = MirzaPrivacy.lines(false)
        val kept = lines.single { it.note == MirzaTone.STORED_NOTE }
        assertEquals(MirzaPrivacy.Where.PHONE, kept.where)
        val goes = lines.single { it.note == MirzaTone.SENT_NOTE }
        assertEquals(MirzaPrivacy.Where.SERVER, goes.where)
        assertTrue(own in goes.what)
        for (said in listOf("خودِ متن نگه داشته نمی‌شود", "فقط روی همین گوشی", "در حالت خصوصی", "با صدا گفته‌اید", "چسبانده‌اید")) {
            assertTrue("«$said»", said in MirzaTone.STORED_NOTE)
        }
        for (said in listOf("فقط وقتی خودتان «مثل خودم» را بزنید", "واژه‌ی ثابت", "هیچ متنی از نوشته‌های قبلی شما در آن نیست", "روشن کردن لحن‌یاد یعنی")) {
            assertTrue("«$said»", said in MirzaTone.SENT_NOTE)
        }
        assertTrue("off by default is said", "تا خودتان روشنش نکنید خاموش است" in MirzaTone.CONTROL_NOTE)
        val draft = java.io.File("../../keyboard/PRIVACY_WORDS_DRAFT.md").readText()
        for (note in listOf(MirzaTone.STORED_NOTE, MirzaTone.SENT_NOTE, MirzaTone.CONTROL_NOTE)) assertTrue("the draft policy has the same words", note in draft)
        // The contract with the server names every word a profile may hold.
        val contract = java.io.File("../../keyboard/VOICE_PANEL.md").readText()
        assertTrue("tone_profile" in contract)
        for (d in MirzaTone.Descriptor.entries) assertTrue("`${d.wire}` in VOICE_PANEL.md", "`${d.wire}`" in contract)
    }
}

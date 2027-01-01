package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * C2 review 2, findings 2 and 7 (spec ک۸, ا۱, ک۳) on the real [MirzaClipboard] and a real store file: Android tells the
 * keyboard about a copy some time after it was made, so the copy's own time decides, not the state when the keyboard
 * hears of it. Each copy here carries a copy time, as on a phone, and the test's clock moves between the steps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaClipboardTimingTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private var privateMode = false
    private var personPrivate = false
    /** Starts a minute ago, so no copy in a test is in the future of the real clock (the chip checks its age). */
    private var clock = System.currentTimeMillis() - 60_000
    private val events = mutableListOf<String>()
    private val started = mutableListOf<MirzaClipboard>()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("clip").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        system.clearPrimaryClip()
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
    }

    @After
    fun tearDown() {
        started.forEach { it.stop() }
        Monitoring.errors = null
    }

    private val file get() = File(dir, "history.txt")
    private val store by lazy { MirzaClipStore(file, { it.run() }, { it.run() }, { clock }, historyOn = { true }, onError = {}) }

    /** A clipboard that hears of a copy only when the test says so ([MirzaClipboard.systemClipChanged]). */
    private fun clipboard() = MirzaClipboard(context, isPrivate = { privateMode }, store = store, personPrivate = { personPrivate }, now = { clock })

    /**
     * A copy made at [at] on the test's clock, with that copy time on it, as Android does. The clipboards of these tests
     * hear of it only when the test says so. (The test system stamps a clip with the real time; it is set after.)
     */
    private fun copy(text: String, at: Long = clock) {
        system.setPrimaryClip(ClipData.newPlainText("", text))
        ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(system.primaryClip!!.description, at)
        assertEquals(at, system.primaryClip!!.description.timestamp)
    }

    /** A copy the started clipboard hears at once, stamped by the system with the real time. */
    private fun copyHeard(text: String) = system.setPrimaryClip(ClipData.newPlainText("", text))

    private fun saved() = store.items.map { it.text }

    private val textField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
    private val passwordField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
    private fun labelled(hint: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditorInfo().apply { inputType = type; hintText = hint }

    @Test
    fun `Enter brings the typed-over chip back, a used one stays away`() {
        copy("the address")
        val clipboard = clipboard().also { started += it }
        clipboard.onStartInput(EditorInfo())
        clipboard.onTyping()
        assertNull(clipboard.chip.shown)
        clipboard.onEnter()
        assertNotNull(clipboard.chip.shown)
        clipboard.takeChip()
        clipboard.onEnter()
        assertNull(clipboard.chip.shown)
    }

    @Test
    fun `C2c-2 a copy made in private mode is not saved when the keyboard hears of it after private mode ended`() {
        val clipboard = clipboard()
        clipboard.onInputSession(textField)
        clock += 5_000
        privateMode = true
        clipboard.onPrivateMode(true)
        clock += 5_000
        copy("کپی خصوصی")
        clock += 40
        privateMode = false
        clipboard.onPrivateMode(false)
        clock += 30
        clipboard.systemClipChanged()
        assertEquals(emptyList<String>(), saved())
        assertNull("not shown on the page either", clipboard.shownSystemClip())
        assertFalse(clipboard.pinSystemClip())
        assertFalse(file.exists())
        // The same steps without private mode: the copy is saved, so the check above is not empty.
        clock += 5_000
        copy("کپی عادی")
        clock += 70
        clipboard.systemClipChanged()
        assertEquals(listOf("کپی عادی"), saved())
    }

    @Test
    fun `C2c-2 a copy made in a password or code field is not saved when the keyboard hears of it in the next field`() {
        for (secret in listOf(passwordField, labelled("Password"), labelled("کد تأیید"), labelled("Email address"), labelled("شماره شبا"))) {
            val clipboard = clipboard()
            clipboard.onInputSession(secret)
            clock += 5_000
            copy("راز ${secret.hintText}")
            clock += 40
            clipboard.onInputSession(textField)
            clock += 30
            clipboard.systemClipChanged()
            assertEquals("${secret.hintText}", emptyList<String>(), saved())
            assertNull("${secret.hintText}", clipboard.shownSystemClip())
            clock += 5_000
        }
    }

    @Test
    fun `C2c-2 a copy made in an ordinary field is saved although the keyboard hears of it in a private one`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        clock += 5_000
        copy("یادداشت عادی")
        clock += 2_000 // more than the slack: the next field came well after the copy
        clipboard.onInputSession(passwordField)
        clipboard.systemClipChanged()
        clipboard.onInputSession(textField)
        clipboard.onStartInput(textField)
        assertEquals(listOf("یادداشت عادی"), saved())
    }

    @Test
    fun `C2c-2 a copy made just before the keyboard learns of a password field is not saved`() {
        val clipboard = clipboard()
        clipboard.onInputSession(textField)
        clock += 5_000
        copy("تازه در کادر رمز")
        clock += 300 // Android tells the keyboard about the new field a moment after the app shows it
        clipboard.onInputSession(passwordField)
        clock += 20
        clipboard.systemClipChanged()
        clipboard.onInputSession(textField)
        assertEquals(emptyList<String>(), saved())
        assertNull(clipboard.shownSystemClip())
    }

    @Test
    fun `C2c-2 a copy from before anything the keyboard knows is shown as the current clip and not saved by itself`() {
        val clipboard = clipboard()
        clipboard.onInputSession(textField)
        copy("از پیش از شروع", at = clock - 60_000)
        clock += 100
        clipboard.systemClipChanged()
        assertEquals(emptyList<String>(), saved())
        assertNotNull("the person can still paste it and pin it by hand", clipboard.shownSystemClip())
        assertTrue(clipboard.pinSystemClip())
    }

    // A copy heard while the history was off, from before anything the keyboard knew (not saved then), is not taken in
    // when the keyboard opens again with the history on.
    @Test
    fun `ک۱ a copy of unknown time heard while the history was off is not taken in later`() {
        MirzaClipStore.setHistoryOn(context, false)
        val before = clipboard()
        before.onInputSession(textField)
        copy("پیش از همه، در خاموشی", at = clock - 60_000)
        clock += 100
        before.systemClipChanged()
        before.stop()
        MirzaClipStore.setHistoryOn(context, true)
        clock += 1_000
        clipboard().onStartInput(textField)
        assertEquals(emptyList<String>(), saved())
    }

    /** A record made just after the copy does not make the copy's own moment known. */
    @Test
    fun `C2c-2 a copy from just before the first thing the keyboard knows is not saved by itself`() {
        val clipboard = clipboard()
        copy("کمی پیش از شروع", at = clock - 500)
        clipboard.onInputSession(textField) // the first record, half a second after the copy
        clock += 100
        clipboard.systemClipChanged()
        assertEquals(emptyList<String>(), saved())
        assertNotNull(clipboard.shownSystemClip())
    }

    @Test
    fun `C2c-7 no clipboard usage event in a card, IBAN, phone, e-mail or code field`() {
        val clipboard = clipboard()
        val fields = listOf(labelled("شماره کارت"), labelled("شماره شبا"), labelled("شماره موبایل"), labelled("Email address"), labelled("ایمیل"),
            labelled("کد تأیید"), labelled("Password"), EditorInfo().apply { inputType = InputType.TYPE_CLASS_PHONE },
            EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS })
        for (field in fields) {
            clipboard.onStartInput(field)
            clipboard.report("open")
            clipboard.report("paste", "page")
            assertEquals("${field.hintText} ${field.inputType}", emptyList<String>(), events)
        }
        clipboard.onStartInput(textField)
        clipboard.report("open")
        assertEquals(1, events.size)
    }

    // ---- spec ک۳: a fresh copied code is offered with one tap, also in a one-time-code field (private by the field) ----

    private fun heard() = clipboard().also { it.start(); started += it }

    @Test
    fun `C2c a code copied from a message is offered with one tap in a one-time-code field`() {
        val clipboard = heard()
        clipboard.onStartInput(textField)
        copyHeard("کد تأیید شما: 482917\nبانک نمونه") // copied in the messages app
        clipboard.onFinishInput()
        privateMode = true // the code field asks for private mode
        clipboard.onPrivateMode(true)
        clipboard.onStartInput(labelled("کد تأیید", InputType.TYPE_CLASS_NUMBER))
        assertEquals("482917", clipboard.chip.shown?.label)
        assertEquals("482917", clipboard.takeChip())
        assertEquals("pasting it sends no usage event", emptyList<String>(), events)
    }

    @Test
    fun `C2c a code copied while the one-time-code field is open is offered with one tap and never kept`() {
        val clipboard = heard()
        privateMode = true
        clipboard.onPrivateMode(true)
        clipboard.onStartInput(labelled("Verification code"))
        copyHeard("Your code is 135790") // from the notification's copy button
        assertEquals("135790", clipboard.chip.shown?.label)
        assertEquals("135790", clipboard.takeChip())
        assertEquals(emptyList<String>(), saved())
        assertFalse(file.exists())
        privateMode = false
        clipboard.onPrivateMode(false)
        clipboard.onFinishInput()
        clipboard.onStartInput(textField)
        assertNull("and it is not listed after the code field", clipboard.shownSystemClip())
        assertEquals(emptyList<String>(), saved())
    }

    @Test
    fun `C2c the person's own private switch, a password field and a text that is no code show no chip`() {
        val clipboard = heard()
        privateMode = true
        clipboard.onPrivateMode(true)
        clipboard.onStartInput(labelled("کد تأیید"))
        copyHeard("یک جملهٔ معمولی بدون کد")
        assertNull("not a code", clipboard.chip.shown)
        personPrivate = true
        copyHeard("Your code is 246810")
        assertNull("the person's own private mode", clipboard.chip.shown)
        personPrivate = false
        clipboard.onFinishInput()
        clipboard.onStartInput(passwordField)
        copyHeard("Your code is 975310")
        assertNull("a password field", clipboard.chip.shown)
    }
}

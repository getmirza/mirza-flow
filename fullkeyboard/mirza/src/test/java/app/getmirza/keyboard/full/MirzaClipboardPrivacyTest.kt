package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.ViewGroup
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
 * Wave 2a review of Mirza's clipboard (spec ک۸, ا۱): an excluded clip is never shown, pinned or saved; no usage
 * event in private mode; no stale chip; caps, expiry and «off» hold on disk; paste writes the text unchanged.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaClipboardPrivacyTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private var privateMode = false
    private val pasted = mutableListOf<String>()
    private val events = mutableListOf<String>()
    private val errors = mutableListOf<String>()
    private val clipboards = mutableListOf<MirzaClipboard>()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("clip").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).edit().clear().commit()
        system.clearPrimaryClip()
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
    }

    @After
    fun tearDown() {
        clipboards.forEach { it.stop() }
        Monitoring.errors = null
    }

    private var personPrivate = false
    private val file get() = File(dir, "history.txt")
    private fun store(clock: () -> Long = System::currentTimeMillis) =
        MirzaClipStore(file, { it.run() }, { it.run() }, clock, historyOn = { MirzaClipStore.isHistoryOn(context) }, onError = { errors += it })

    private fun clipboard(store: MirzaClipStore = store()) =
        MirzaClipboard(context, isPrivate = { privateMode }, store = store, personPrivate = { personPrivate }).also { it.start(); clipboards += it }

    private fun page(clipboard: MirzaClipboard) =
        MirzaClipboardPanel(context, TopBarPalette.LIGHT, clipboard, onPaste = { pasted += it }, onKeys = {}).apply {
            view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }

    private fun copy(text: String) = system.setPrimaryClip(ClipData.newPlainText("", text))

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun tagged(v: View, tag: Any) = views(v).filter { it.tag == tag }

    private val textField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
    private val passwordField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }

    // ---- C1: an excluded clip is never shown in plain text, pinned or saved ----

    @Test
    fun `C1 a clip copied while a password field is open is not shown or pinnable in a normal field`() {
        val clipboard = clipboard()
        clipboard.onStartInput(passwordField)
        copy("secret-xyz")
        clipboard.onFinishInput()
        clipboard.onStartInput(textField)
        assertNull(clipboard.shownSystemClip())
        assertTrue(clipboard.chip.shown?.masked != false)
        val page = page(clipboard)
        page.show(800, 0)
        assertTrue(page.shownItems.isEmpty())
        assertFalse(clipboard.pinSystemClip())
        assertTrue(clipboard.store.items.isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun `C1 a clip copied in private mode is not shown or saved after private mode ends`() {
        privateMode = true
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy("در حالت خصوصی")
        privateMode = false
        clipboard.onFinishInput()
        clipboard.onStartInput(textField)
        val page = page(clipboard)
        page.show(800, 0)
        assertTrue(page.shownItems.isEmpty())
        assertTrue(tagged(page.view, "pin").isEmpty())
        assertFalse(clipboard.pinSystemClip())
        assertTrue(clipboard.store.items.isEmpty())
    }

    // ---- A code or a secret just copied: to paste once from the page, never shown or saved (owner, 30 Dec 2026) ----

    private fun copySensitive(text: String, at: Long = System.currentTimeMillis()) {
        val clip = ClipData.newPlainText("", text)
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean(MirzaClipboard.EXTRA_IS_SENSITIVE, true) }
        android.content.ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(clip.description, at)
        system.setPrimaryClip(clip)
    }

    private fun held(page: MirzaClipboardPanel) = tagged(page.view, MirzaClipboardPanel.HELD_TAG).singleOrNull()
    private fun texts(v: View) = views(v).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
    private fun pasteHeld(page: MirzaClipboardPanel) =
        views(held(page)!!).filterIsInstance<android.widget.TextView>().single { it.isClickable }.performClick()

    @Test
    fun `a code an authenticator marked sensitive is on the page without its digits, pastes once and is not saved`() {
        val clipboard = clipboard()
        copySensitive("482913")
        clipboard.onStartInput(textField)
        clipboard.onTyping() // the bar's dots are gone with the first key; the page still has it
        val page = page(clipboard)
        page.show(800, 0)
        assertTrue(texts(held(page)!!).contains(MirzaClipboardPanel.HELD_CODE))
        assertTrue(texts(page.view).none { "482913" in it })
        assertTrue(page.shownItems.isEmpty())
        pasteHeld(page)
        assertEquals(listOf("482913"), pasted)
        assertNull(held(page))
        assertTrue(clipboard.store.items.isEmpty())
        assertFalse(file.exists() && file.readText().isNotEmpty())
        val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all.values.joinToString(" ")
        assertFalse(saved, "482913" in saved || "482913".hashCode().toString() in saved)
    }

    @Test
    fun `a held copy leaves two minutes after it was made`() {
        val clipboard = clipboard()
        copySensitive("482913")
        clipboard.onStartInput(textField)
        val page = page(clipboard)
        org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(page.view) // a delayed task runs only in a window
        page.show(800, 0)
        assertNotNull(held(page))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(MirzaClipChip.FRESH_MS + 1))
        assertNull("gone by itself, the page still open", held(page))
        assertNull(clipboard.takeHeld())
    }

    @Test
    fun `the circle on the held card empties with the time left`() {
        val clipboard = clipboard()
        copySensitive("482913")
        clipboard.onStartInput(textField)
        val page = page(clipboard)
        org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(page.view)
        page.show(800, 0)
        fun left() = views(held(page)!!).filterIsInstance<app.getmirza.qalam.ProgressRing>().single().percent!!
        val first = left()
        assertTrue("full at the copy: $first", first > 90)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(MirzaClipChip.FRESH_MS / 2))
        assertTrue("half gone: ${left()} of $first", left() in (first - 52)..(first - 48))
    }

    @Test
    fun `a held copy is not offered in private mode, nor a secret in a password field`() {
        val clipboard = clipboard()
        copySensitive("Xk7pQ2vL")
        clipboard.onStartInput(textField)
        val page = page(clipboard)
        page.show(800, 0)
        assertTrue(texts(held(page)!!).contains(MirzaClipboardPanel.HELD_SECRET))
        personPrivate = true; privateMode = true
        page.onPrivateMode()
        assertNull(held(page))
        assertNull(clipboard.takeHeld())
        personPrivate = false
        clipboard.onStartInput(passwordField)
        assertNull(clipboard.heldClip())
        privateMode = false
        clipboard.onStartInput(textField)
        assertNotNull(clipboard.heldClip())
    }

    @Test
    fun `a held password with a year in it is pasted whole, not as a code`() {
        val clipboard = clipboard()
        copySensitive("MyPassword1987")
        clipboard.onStartInput(textField)
        assertEquals(false, clipboard.heldClip()?.code)
        assertEquals("MyPassword1987", clipboard.takeHeld())
    }

    @Test
    fun `a code is offered in a private password field, where a login asks for it`() {
        val clipboard = clipboard()
        copySensitive("482 913")
        privateMode = true // the field's own
        clipboard.onStartInput(passwordField)
        assertEquals("482913", clipboard.takeHeld())
    }

    @Test
    fun `what was copied in the person's private mode is not offered after it ends, nor after a restart`() {
        personPrivate = true; privateMode = true
        val before = clipboard()
        before.onStartInput(textField)
        copySensitive("482913")
        personPrivate = false; privateMode = false
        before.onStartInput(textField)
        assertNull(before.heldClip())
        before.stop()
        val after = clipboard()
        after.onStartInput(textField)
        assertNull(after.heldClip())
    }

    @Test
    fun `an ordinary copy is an item of the page as before, not a held one`() {
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        copy("یک متن معمولی")
        val page = page(clipboard)
        page.show(800, 0)
        assertNull(held(page))
        assertEquals(1, page.shownItems.size)
    }

    /** A copy with Android's copy time on it, as a real phone gives (Robolectric leaves it 0). */
    private fun copyAt(text: String, stamp: Long) {
        val clip = ClipData.newPlainText("", text)
        android.content.ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(clip.description, stamp)
        system.setPrimaryClip(clip)
    }

    @Test
    fun `C1 a clip copied in a password field stays excluded after the keyboard's process restarts`() {
        val before = clipboard()
        before.onStartInput(passwordField)
        copyAt("secret-xyz", 1_800_000_000_123L)
        assertTrue("the copy has a time", system.primaryClipDescription!!.timestamp > 0)
        before.onFinishInput()
        before.stop()
        // Android ended the process: a new clipboard object knows nothing in memory.
        val after = clipboard()
        after.onStartInput(textField)
        assertNull(after.shownSystemClip())
        assertTrue(after.chip.shown?.masked != false)
        assertFalse(after.pinSystemClip())
        assertTrue(after.store.items.isEmpty())
        // Only the copy time is on disk, nothing from the text.
        val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all.values.joinToString(" ")
        assertTrue(saved, saved.contains(system.primaryClipDescription!!.timestamp.toString()))
        assertFalse(saved.contains("secret-xyz".hashCode().toString()))
        assertFalse(saved.contains("secret"))
    }

    // Owner's phone, 1 Dec: the history stayed empty, because Android ends the keyboard's process often. Review of
    // alpha57, rule A: a copy made while the keyboard was closed has no known source, so it is shown (on the page and
    // as the chip) but never written to the phone by itself; a pin keeps it.
    @Test
    fun `ک۱ a copy made while the keyboard was closed is shown, and not on disk until it is pinned`() {
        copyAt("فردا ساعت ۵ جلسه داریم", System.currentTimeMillis())
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        assertNotNull(clipboard.chip.shown)
        assertEquals("فردا ساعت ۵ جلسه داریم", clipboard.shownSystemClip()?.text)
        assertTrue(clipboard.store.items.isEmpty())
        assertFalse("nothing on disk", file.exists() && file.readText().isNotEmpty())
        clipboard.onFinishInput()
        clipboard.onStartInput(textField)
        assertTrue(clipboard.store.items.isEmpty())
        assertTrue(clipboard.pinSystemClip())
        assertEquals(listOf("فردا ساعت ۵ جلسه داریم"), clipboard.store.items.map { it.text })
        assertTrue(file.exists() && file.readText().isNotEmpty())
    }

    // Rule A: a link or an e-mail address that looks like a secret is no exception; it is not written, and a pin is
    // refused.
    @Test
    fun `ک۱ a secret-looking e-mail or link copied while closed is not on disk and cannot be pinned`() {
        fun tick() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        for (t in listOf("Xk7pQ2vL@ab.cd", "https://ab.cd/Xk7pQ2vL9")) {
            tick()
            copyAt(t, System.currentTimeMillis())
            val c = clipboard()
            c.onStartInput(textField)
            assertTrue(t, MirzaClipboard.looksSecret(t))
            assertFalse(t, c.canPinSystemClip())
            assertFalse(t, c.pinSystemClip())
            assertTrue(t, c.store.items.isEmpty())
            c.stop()
        }
        val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all.values.joinToString(" ")
        for (t in listOf("Xk7pQ2vL@ab.cd", "https://ab.cd/Xk7pQ2vL9")) assertFalse(saved, saved.contains(t.hashCode().toString()))
        assertFalse(file.exists() && file.readText().isNotEmpty())
    }

    // Final review of alpha58, finding 3: a copy heard while the history was off is not written later in the same
    // process, when the history is turned on and the keyboard opens again.
    @Test
    fun `ک۱ a copy heard while the history was off is not written when the history is turned on in the same process`() {
        MirzaClipStore.setHistoryOn(context, false)
        val c = clipboard()
        c.onStartInput(textField)
        copy("شنیده در خاموشی، همان پردازش")
        c.onFinishInput()
        MirzaClipStore.setHistoryOn(context, true)
        c.onStartInput(textField)
        assertTrue(c.store.items.toString(), c.store.items.isEmpty())
        assertEquals("still shown", "شنیده در خاموشی، همان پردازش", c.shownSystemClip()?.text)
    }

    // Rule A, 4: with the history off nothing made from a copy's text reaches the phone, also when its chip is used.
    @Test
    fun `ک۱ with the history off a used chip writes nothing from the text`() {
        MirzaClipStore.setHistoryOn(context, false)
        val c = clipboard()
        c.onStartInput(textField)
        copy("یک متن تازه")
        assertNotNull(c.chip.shown)
        c.dismissChip()
        val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all
        assertFalse(saved.toString(), saved["chip_done"]?.toString()?.isNotEmpty() == true)
    }

    // Flaky unit tests, 3 Dec: «off» was written later, on the store's worker thread, so a copy made just after the
    // switch was still judged with the history on (its chip, its key, the item). A busy worker (a slow phone, a long
    // file write) shows it every time.
    @Test
    fun `ک۸ turning the history off holds at once, also while the store's worker is busy`() {
        val busy = java.util.concurrent.CountDownLatch(1)
        MirzaClipStore.get(context).clearAll { busy.await() }
        try {
            MirzaClipStore.setHistoryOn(context, false)
            assertFalse("off at once", MirzaClipStore.isHistoryOn(context))
            val c = clipboard()
            c.onStartInput(textField)
            copy("درست پس از خاموش کردن")
            assertNotNull(c.chip.shown)
            c.dismissChip()
            assertTrue(c.store.items.toString(), c.store.items.isEmpty())
            val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all
            assertFalse(saved.toString(), saved.containsKey("seen") || saved.containsKey("chip_done"))
        } finally {
            busy.countDown()
        }
    }

    @Test
    fun `ک۱ a copy made while the keyboard was not running is not kept in private mode, in a password field, or with the history off`() {
        copyAt("در حالت خصوصی", System.currentTimeMillis())
        privateMode = true
        clipboard().onStartInput(textField)
        privateMode = false
        fun tick() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        tick()
        copyAt("در کادر رمز", System.currentTimeMillis() + 1)
        clipboard().onStartInput(passwordField)
        MirzaClipStore.setHistoryOn(context, false)
        tick()
        copyAt("بی سابقه", System.currentTimeMillis() + 2)
        val off = clipboard()
        off.onStartInput(textField)
        assertTrue(off.store.items.isEmpty())
        MirzaClipStore.setHistoryOn(context, true)
        val after = clipboard()
        after.onStartInput(textField)
        assertFalse(after.store.items.any { it.text == "در حالت خصوصی" || it.text == "در کادر رمز" })
    }

    // Review of alpha54, finding 2: a copy the keyboard saw while the history was off is not taken in when the history
    // is turned on later, whether the keyboard heard the copy or met it when it opened. Only its copy time is kept.
    @Test
    fun `ک۱ a copy seen while the history was off is not taken in when the history is turned on`() {
        MirzaClipStore.setHistoryOn(context, false)
        copyAt("دیده در خاموشی", System.currentTimeMillis())
        clipboard().apply { onStartInput(textField); assertTrue(store.items.isEmpty()); stop() }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val open = clipboard().apply { onStartInput(textField) }
        copyAt("شنیده در خاموشی", System.currentTimeMillis()) // heard while the keyboard is open
        assertTrue(open.store.items.isEmpty())
        open.stop()
        MirzaClipStore.setHistoryOn(context, true)
        val after = clipboard()
        after.onStartInput(textField)
        assertFalse(after.store.items.toString(), after.store.items.any { it.text == "شنیده در خاموشی" })
        val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all.values.joinToString(" ")
        for (t in listOf("دیده در خاموشی", "شنیده در خاموشی")) assertFalse(saved, saved.contains(t.hashCode().toString()) || saved.contains(t))
    }

    // Review of alpha54, finding 1: a copy made while the keyboard was closed has no known source. A secret is never
    // kept by itself: Android's sensitive mark, a password-like token, or a short all-digit code.
    @Test
    fun `ک۱ a password-like, code-like or marked copy made while the keyboard was closed is not kept, a sentence is shown`() {
        val t = System.currentTimeMillis() - 60_000
        // Android stamps each copy with its own time (the test's clipboard uses its clock): a second passes between copies.
        fun tick() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val secrets = listOf("Xk7#pQ2v", "hunter2Secret!", "a1b2c3D4", "839201", "4821")
        for ((i, s) in secrets.withIndex()) {
            tick()
            copyAt(s, t + i * 1_000L)
            val c = clipboard()
            c.onStartInput(textField)
            assertFalse(s, c.store.items.any { it.text == s })
            c.stop() // the keyboard's process ends: the next copy is made while it is closed
        }
        tick()
        val marked = ClipData.newPlainText("", "یک متن معمولی علامت‌خورده")
        marked.description.extras = android.os.PersistableBundle().apply { putBoolean(MirzaClipboard.EXTRA_IS_SENSITIVE, true) }
        android.content.ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(marked.description, t + 10_000L)
        system.setPrimaryClip(marked)
        clipboard().apply { onStartInput(textField); stop() }
        val sentence = "فردا ساعت ۵ جلسه داریم"
        tick()
        copyAt(sentence, t + 20_000L)
        val c = clipboard()
        c.onStartInput(textField)
        assertTrue("shown, not written by itself (rule A)", c.store.items.isEmpty())
        assertEquals(sentence, c.shownSystemClip()?.text)
        // Ordinary single words and links are not secrets.
        for (w in listOf("سلام", "https://getmirza.ir/app", "hello")) assertFalse(w, MirzaClipboard.looksSecret(w))
    }

    // Review of alpha55, finding 4: a secret-looking or marked copy is not kept by a tap on its pin either; an
    // ordinary copy of unknown source still is.
    @Test
    fun `ک۱ a secret-looking or marked copy cannot be pinned, an ordinary one can`() {
        fun tick() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        copyAt("Xk7#pQ2v", System.currentTimeMillis())
        val a = clipboard().apply { onStartInput(textField) }
        assertFalse(a.canPinSystemClip())
        assertFalse(a.pinSystemClip())
        a.stop()
        tick()
        val marked = ClipData.newPlainText("", "یک متن علامت‌خورده")
        marked.description.extras = android.os.PersistableBundle().apply { putBoolean(MirzaClipboard.EXTRA_IS_SENSITIVE, true) }
        system.setPrimaryClip(marked)
        val b = clipboard().apply { onStartInput(textField) }
        assertFalse(b.pinSystemClip())
        b.stop()
        tick()
        copyAt("یک یادداشت عادی", System.currentTimeMillis())
        MirzaClipStore.setHistoryOn(context, false)
        val c = clipboard().apply { onStartInput(textField) } // history off: not kept by itself
        MirzaClipStore.setHistoryOn(context, true)
        assertTrue(c.pinSystemClip())
        assertEquals(listOf("یک یادداشت عادی"), c.store.items.map { it.text })
        assertFalse(c.store.items.any { it.text == "Xk7#pQ2v" || it.text == "یک متن علامت‌خورده" })
    }

    // Review of alpha55, finding 5: a copy without Android's copy time cannot be known again later, so one first met
    // at a keyboard open is never kept by itself (it would come back in after the history is turned on).
    @Test
    fun `ک۱ a copy with no copy time met at a keyboard open is not saved automatically`() {
        system.setPrimaryClip(ClipData.newPlainText("", "بی‌زمان"))
        android.content.ClipDescription::class.java.getMethod("setTimestamp", Long::class.javaPrimitiveType).invoke(system.primaryClip!!.description, 0L)
        assertEquals(0L, system.primaryClipDescription!!.timestamp)
        MirzaClipStore.setHistoryOn(context, false)
        clipboard().apply { onStartInput(textField); stop() }
        MirzaClipStore.setHistoryOn(context, true)
        val after = clipboard().apply { onStartInput(textField) }
        assertFalse(after.store.items.toString(), after.store.items.any { it.text == "بی‌زمان" })
        // Review of alpha56, finding 5: a pin keeps it, and writes no key made from its text.
        assertTrue(after.pinSystemClip())
        val saved = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).all.values.joinToString(" ")
        assertFalse(saved, saved.contains("بی‌زمان".hashCode().toString()))
    }

    @Test
    fun `ک۱ a copy made while the keyboard was closed is not kept while the person's private switch is on`() {
        personPrivate = true
        copyAt("متن عادی", System.currentTimeMillis())
        val c = clipboard()
        c.onStartInput(textField)
        assertTrue(c.store.items.isEmpty())
    }

    // Alpha62: the empty page with the history off said "off in settings"; now one tap here turns it on.
    @Test
    fun `ک۸ with the history off the empty page turns it on with one tap`() {
        MirzaClipStore.setHistoryOn(context, false)
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        val page = page(clipboard)
        page.show(800, 0)
        val empty = views(page.view).filterIsInstance<android.widget.TextView>().single { it.text == MirzaClipboardPanel.HISTORY_OFF_TAP }
        assertFalse(empty.text.contains("تنظیمات"))
        empty.performClick()
        assertTrue(MirzaClipStore.isHistoryOn(context))
    }

    // Review of alpha62, finding 6: in private mode (or a private field) the page does not offer to turn the history on.
    @Test
    fun `ک۸ in private mode the empty page does not offer to turn the history on`() {
        MirzaClipStore.setHistoryOn(context, false)
        privateMode = true
        val clipboard = clipboard()
        clipboard.onStartInput(textField)
        val page = page(clipboard)
        page.show(800, 0)
        val texts = views(page.view).filterIsInstance<android.widget.TextView>()
        assertTrue(texts.none { it.text == MirzaClipboardPanel.HISTORY_OFF_TAP })
        texts.filter { it.isClickable && it.text.contains("سابقه") }.forEach { it.performClick() }
        assertFalse(MirzaClipStore.isHistoryOn(context))
    }

    // ---- C2: nothing about the clipboard leaves the phone or stays on disk in private mode ----

    @Test
    fun `C2 no clipboard usage event in private mode or in a password field`() {
        val clipboard = clipboard()
        copy("یک متن")
        clipboard.onStartInput(textField)
        privateMode = true
        val page = page(clipboard)
        page.show(800, 0)
        clipboard.report("paste", "page")
        privateMode = false
        clipboard.onStartInput(passwordField)
        clipboard.report("paste", "chip")
        assertTrue(events.none { it.startsWith(MirzaClipboard.EVENT) })
        clipboard.onStartInput(textField)
        clipboard.report("open")
        assertEquals(1, events.count { it.startsWith(MirzaClipboard.EVENT) })
    }

    @Test
    fun `C2 an excluded clip leaves nothing on disk`() {
        privateMode = true
        val clipboard = clipboard()
        copy("خصوصی")
        clipboard.onStartInput(textField)
        privateMode = false
        clipboard.onStartInput(passwordField)
        copy("رمز")
        val prefs = context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE)
        assertFalse(prefs.contains("seen"))
        assertFalse(prefs.contains("chip_done"))
        assertFalse(file.exists())
    }

    // ---- C3: the chip never pastes a stale clip ----

    @Test
    fun `C3 a cleared clipboard removes the chip and its paste`() {
        val clipboard = clipboard()
        copy("الان")
        clipboard.onStartInput(textField)
        assertNotNull(clipboard.chip.shown)
        system.clearPrimaryClip()
        assertNull(clipboard.chip.shown)
        assertNull(clipboard.takeChip())
    }

    @Test
    fun `C3 a clip of a file only removes the chip`() {
        val clipboard = clipboard()
        copy("متن")
        clipboard.onStartInput(textField)
        system.setPrimaryClip(ClipData.newRawUri("", Uri.parse("content://example/1")))
        assertNull(clipboard.chip.shown)
        assertNull(clipboard.takeChip())
    }

    @Test
    fun `C3 a chip tapped after the clip changed unseen pastes nothing`() {
        val clipboard = clipboard()
        copy("قبلی")
        clipboard.onStartInput(textField)
        clipboard.stop() // the change below is not heard
        copy("بعدی")
        assertNull(clipboard.takeChip())
    }

    @Test
    fun `C3 a dismissed chip stays dismissed after the keyboard restarts`() {
        val store = store()
        val first = clipboard(store)
        copy("بستمش")
        first.onStartInput(textField)
        assertNotNull(first.chip.shown)
        first.dismissChip()
        first.stop()
        val second = clipboard(store)
        second.onStartInput(textField)
        assertNull(second.chip.shown)
    }

    // ---- C4: caps, expiry and «off» on disk ----

    @Test
    fun `C4 pins count first in the size cap and a pin past it is refused`() {
        var items = emptyList<ClipItem>()
        val big = "x".repeat(MirzaClipHistory.MAX_ITEM_CHARS)
        repeat(13) { i ->
            items = MirzaClipHistory.add(items, "$i$big".take(MirzaClipHistory.MAX_ITEM_CHARS), now = 1_000L + i)
            items = MirzaClipHistory.pin(items, items.first().id, true)
        }
        assertEquals(12, items.count { it.pinned })
        items = MirzaClipHistory.add(items, "تازه", now = 2_000)
        assertTrue(items.sumOf { it.text.length } <= MirzaClipHistory.MAX_TOTAL_CHARS)
    }

    @Test
    fun `C4 an item that expires leaves the disk without another copy`() {
        var now = 1_000L
        val store = store { now }
        store.add("کوتاه‌عمر", now, false)
        assertTrue(file.readText().isNotEmpty())
        now += MirzaClipHistory.EXPIRY_MS + 1
        store.pruneNow()
        assertFalse(file.exists())
    }

    @Test
    fun `C4 history off is enforced when the keyboard starts`() {
        store().add("مانده", System.currentTimeMillis(), false)
        assertTrue(file.exists())
        context.getSharedPreferences("mirza_clipboard", Context.MODE_PRIVATE).edit().putBoolean("history_on", false).commit()
        val again = store()
        assertTrue(again.items.isEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun `C4 a save that fails keeps the good file and reports no content`() {
        val store = store()
        store.add("خوب", System.currentTimeMillis(), false)
        val good = file.readText()
        File(dir, "history.txt.tmp").mkdirs() // the new file cannot be written
        store.add("بد", System.currentTimeMillis(), false)
        assertEquals(good, file.readText())
        assertEquals(1, errors.size)
        assertFalse(errors.single().contains("بد"))
    }

    // ---- C5: paste writes the copied text unchanged; the page does not leak ----

    @Test
    fun `C5 an ordinary paste keeps spaces and line breaks`() {
        val clipboard = clipboard()
        val code = "  def f():\n      return 1\n"
        copy(code)
        clipboard.onStartInput(textField)
        assertEquals(code, clipboard.takeChip())
        val page = page(clipboard)
        page.show(800, 0)
        tagged(page.view, page.shownItems.single().id).single().performClick()
        assertEquals(listOf(code), pasted)
    }

    @Test
    fun `C5 a clip with several text items pastes them all`() {
        val clipboard = clipboard()
        val clip = ClipData(ClipDescription("", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)), ClipData.Item("اول"))
        clip.addItem(ClipData.Item("دوم"))
        system.setPrimaryClip(clip)
        clipboard.onStartInput(textField)
        assertEquals("اول\nدوم", clipboard.takeChip())
    }

    @Test
    fun `C5 a page that is rebuilt leaves the store`() {
        val clipboard = clipboard()
        val before = clipboard.store.listenerCount
        val page = page(clipboard)
        page.show(800, 0)
        assertEquals(before + 1, clipboard.store.listenerCount)
        page.detach()
        assertEquals(before, clipboard.store.listenerCount)
    }

    // alpha74 (owner, 4 Dec): a link with a scheme is not a secret by its look, unless its query carries a token, key,
    // password, secret or code, or a part of its path is password-like (mixed case and digits; Rule A above stays).
    @Test
    fun `a link is a secret only by a token in its query or a password-like part`() {
        for (t in listOf("![pasted-image.jpeg](t3-context://v1/image/3f2a9c1e-77b0-4d2e-9a51-0c6e8b2d4f10)",
            "https://getmirza.ir/app/beta/keyboard-full/mirza-keyboard-1.0.36-alpha73.apk", "https://example.com/a?page=2&lang=fa"))
            assertFalse(t, MirzaClipboard.looksSecret(t))
        for (t in listOf("https://ab.cd/Xk7pQ2vL9", "https://api.example.com/v1?token=abc123", "https://x.io/cb?code=9f8e7d", "https://x.io/?api_key=zz",
            "https://x.io/reset?password=hunter2", "https://x.io/s?secret=1"))
            assertTrue(t, MirzaClipboard.looksSecret(t))
    }
}

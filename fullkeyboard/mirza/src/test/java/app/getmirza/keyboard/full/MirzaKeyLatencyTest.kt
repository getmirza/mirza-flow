package app.getmirza.keyboard.full

import android.graphics.drawable.Drawable
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputConnection
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.preview.KeyPreviewsController
import com.anysoftkeyboard.keyboards.views.preview.PreviewPopupTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec 2026: «a very small lag you cannot measure, but in use you feel the keyboard is slow». Real touches on
 * the real key view; per keystroke it prints what happens on the main thread between the finger and (a) the key drawn
 * pressed with its bubble, (b) the letter handed to the app: the time of each step from the touch, every call to the
 * app's field (read or write, and which code made it), and every message left waiting on the main thread.
 *
 * Robolectric runs on a desktop JVM: the times are not a phone's, only their order and relative size; the counts of
 * calls to the app are exact (each read is a round trip to the app's main thread on a phone).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaKeyLatencyTest {
    private val kb = KeyboardHarness()

    @After
    fun tearDown() {
        kb.service.probe = null
        KeyboardHarness.beforeWordReader = null
        kb.stop()
    }

    private class Event(val atUs: Long, val what: String, val main: Boolean)

    private val events = ArrayList<Event>()
    private var phaseStart = 0L
    private fun mark(what: String) {
        events += Event((System.nanoTime() - phaseStart) / 1000, what, Looper.myLooper() == Looper.getMainLooper())
    }

    private val READS = setOf("getTextBeforeCursor", "getTextAfterCursor", "getSelectedText", "getSurroundingText", "getExtractedText", "getCursorCapsMode")

    /** The first frame of keyboard or Mirza code that called the field (skips the wrappers on the way). */
    private fun origin(): String = Throwable().stackTrace.firstOrNull { f ->
        (f.className.startsWith("com.anysoftkeyboard") || f.className.startsWith("app.getmirza")) &&
            !f.className.contains("OwnEditConnection") && !f.className.contains("MirzaKeyLatencyTest") &&
            !f.className.contains("FakeField") && !f.className.contains("InputConnectionWrapper")
    }?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" } ?: "?"

    private fun recordingField(): InputConnection =
        java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(InputConnection::class.java)) { _, m, args ->
            val kind = if (m.name in READS) "READ" else "WRITE"
            if (m.name != "requestCursorUpdates") mark("$kind ${m.name} <- ${origin()}")
            m.invoke(kb.field, *(args ?: emptyArray()))
        } as InputConnection

    /** The bubble shown over a key: the moment the key is drawn pressed (the same call marks the key pressed first). */
    private inner class RecordingPreviews(private val real: KeyPreviewsController) : KeyPreviewsController by real {
        override fun showPreviewForKey(key: Keyboard.Key, icon: Drawable, parentView: View, theme: PreviewPopupTheme) {
            mark("PREVIEW pressed=${key.pressed}"); real.showPreviewForKey(key, icon, parentView, theme)
        }
        override fun showPreviewForKey(key: Keyboard.Key, label: CharSequence, parentView: View, theme: PreviewPopupTheme) {
            mark("PREVIEW pressed=${key.pressed}"); real.showPreviewForKey(key, label, parentView, theme)
        }
    }

    private fun view() = kb.service.inputView as AnyKeyboardViewBase

    /** Samples the main thread's stack while a touch is handled: where its time goes, by keyboard frame. */
    private val samples = HashMap<String, Int>()
    @Volatile private var sampling = false
    private fun <T> sampled(block: () -> T): T {
        val main = Thread.currentThread()
        sampling = true
        val sampler = Thread {
            while (sampling) {
                val frames = main.stackTrace.filter { (it.className.startsWith("com.anysoftkeyboard") || it.className.startsWith("app.getmirza")) && !it.className.contains("MirzaKeyLatencyTest") && !it.className.contains("KeyboardHarness") }
                // The innermost three keyboard frames: what runs, and who asked.
                if (frames.isNotEmpty()) {
                    val k = frames.take(4).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                    synchronized(samples) { samples[k] = (samples[k] ?: 0) + 1 }
                }
                Thread.sleep(0, 100_000)
            }
        }.apply { isDaemon = true; start() }
        try { return block() } finally { sampling = false; sampler.join() }
    }

    /** Messages waiting on the main thread (Handler messages; Rx timers in tests are kept elsewhere). */
    private fun waiting(): List<String> {
        val queue = Looper.getMainLooper().queue
        val now = SystemClock.uptimeMillis()
        return runCatching {
            val f = android.os.MessageQueue::class.java.getDeclaredField("mMessages").apply { isAccessible = true }
            val next = android.os.Message::class.java.getDeclaredField("next").apply { isAccessible = true }
            val out = ArrayList<String>()
            var m = f.get(queue) as android.os.Message?
            while (m != null) {
                val what = m.callback?.javaClass?.name?.substringAfterLast('.') ?: "what=${m.what}"
                out += "${m.target?.javaClass?.name?.substringAfterLast('.')}/$what +${m.`when` - now}ms"
                m = next.get(m) as android.os.Message?
            }
            out
        }.getOrElse { listOf("(queue not readable: ${it.javaClass.simpleName})") }
    }

    private class Stroke(val label: String, val downUs: Long, val upUs: Long, val heldUs: Long, val afterUs: Long, val down: List<Event>, val up: List<Event>, val held: List<Event>, val after: List<Event>, val waitingAfterDown: List<String>, val waitingAfterUp: List<String>)

    /** One tap at the centre of [code]'s key: down, [holdMs] held, up, then [gapMs] until the next tap. */
    private var profile = false
    private var profileDown = true
    private var profileIdle = true
    private var profileSpaceUpOnly = false

    private fun tap(code: Int, holdMs: Long = 60, gapMs: Long = 100): Stroke {
        val key = kb.service.keys().keys.first { it.primaryCode == code }
        val x = Keyboard.Key.getCenterX(key).toFloat()
        val y = Keyboard.Key.getCenterY(key).toFloat()
        val downAt = SystemClock.uptimeMillis()
        fun phase(block: () -> Unit): Pair<Long, List<Event>> {
            events.clear()
            phaseStart = System.nanoTime()
            block()
            val t = System.nanoTime()
            requesters().takeIf { it.isNotEmpty() }?.let { mark("REQUEST-LAYOUT at end $it") }
            phaseStart += System.nanoTime() - t
            return (System.nanoTime() - phaseStart) / 1000 to events.toList()
        }
        val (downUs, down) = phase { if (profile && profileDown) sampled { view().dispatchTouchEvent(MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, x, y, 0)) } else view().dispatchTouchEvent(MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, x, y, 0)) }
        val waitingAfterDown = waiting()
        val (heldUs, held) = phase { if (profile && profileIdle) sampled { kb.idle(holdMs) } else idleWatching(holdMs) }
        val upEvent = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
        val (upUs, up) = phase { if (profile && (code == KeyCodes.SPACE || !profileSpaceUpOnly)) sampled { view().dispatchTouchEvent(upEvent) } else view().dispatchTouchEvent(upEvent) }
        val waitingAfterUp = waiting()
        val (afterUs, after) = phase { if (profile && profileIdle) sampled { kb.idle(gapMs) } else idleWatching(gapMs) }
        val label = when (code) { KeyCodes.SPACE -> "space"; KeyCodes.DELETE -> "delete"; else -> code.toChar().toString() }
        return Stroke(label, downUs, upUs, heldUs, afterUs, down, up, held, after, waitingAfterDown, waitingAfterUp)
    }

    private fun ms(us: Long) = String.format(java.util.Locale.ROOT, "%.2f", us / 1000.0)

    private fun report(s: Stroke): String = buildString {
        fun first(list: List<Event>, p: (String) -> Boolean) = list.firstOrNull { p(it.what) }?.let { ms(it.atUs) } ?: "-"
        fun io(list: List<Event>) = "reads=${list.count { it.what.startsWith("READ") && it.main }} writes=${list.count { it.what.startsWith("WRITE") && it.main }} offMainReads=${list.count { it.what.startsWith("READ") && !it.main }} layouts=${list.count { it.what == "LAYOUT" }}"
        append("KEY-LATENCY «${s.label}» DOWN ${ms(s.downUs)} ms: onPress@${first(s.down) { it == "onPress" }} preview@${first(s.down) { it.startsWith("PREVIEW") }} (${s.down.firstOrNull { it.what.startsWith("PREVIEW") }?.what ?: "no preview"}) ${io(s.down)}\n")
        append("KEY-LATENCY «${s.label}» UP   ${ms(s.upUs)} ms: onKey@${first(s.up) { it == "onKey" }} firstWrite@${first(s.up) { it.startsWith("WRITE commitText") || it.startsWith("WRITE setComposingText") }} ${io(s.up)}\n")
        append("KEY-LATENCY «${s.label}» held ${ms(s.heldUs)} ms ${io(s.held)}; after ${ms(s.afterUs)} ms ${io(s.after)}\n")
        for ((name, list) in listOf("down" to s.down, "held" to s.held, "up" to s.up, "after" to s.after)) {
            list.filter { it.what.startsWith("READ") || it.what.startsWith("WRITE") }.forEach {
                append("KEY-LATENCY   $name @${ms(it.atUs)} ${if (it.main) "main" else "worker"} ${it.what}\n")
            }
        }
        (s.down + s.held + s.up + s.after).filter { it.what.startsWith("REQUEST-LAYOUT") }.forEach { append("KEY-LATENCY   ${it.what}\n") }
        append("KEY-LATENCY   waiting after down: ${s.waitingAfterDown}\n")
        append("KEY-LATENCY   waiting after up:   ${s.waitingAfterUp}")
    }

    private fun start() {
        // The keyboard's reads of the field run on another thread, as on a phone, but at once (the test stays in order).
        KeyboardHarness.beforeWordReader = java.util.concurrent.Executor { r -> Thread(r, "reader").apply { start(); join() } }
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.attachWindow()
        kb.im.restartInput(recordingField(), kb.textField())
        kb.settle()
        val v = view()
        val real = AnyKeyboardViewBase::class.java.getDeclaredField("mKeyPreviewsManager").apply { isAccessible = true }.get(v) as KeyPreviewsController
        v.setKeyPreviewController(RecordingPreviews(real))
        kb.service.probe = { mark(it) }
        kb.service.window.window!!.decorView.viewTreeObserver.addOnGlobalLayoutListener { mark("LAYOUT") }
    }

    /** Every check is made after all is printed, so a failing run still reports its numbers. */
    private val failed = ArrayList<String>()
    private fun <T> check(what: String, expected: T, actual: T) { if (expected != actual) failed += "$what: expected $expected, was $actual" }

    private fun mainReads(s: Stroke) = (s.down + s.held + s.up + s.after).filter { it.main && it.what.startsWith("READ") }.map { it.what }
    /** The views that asked for a layout (the deepest ones flagged: a request marks every parent too). */
    private fun requesters(): List<String> {
        val decor = kb.service.window.window!!.decorView
        fun walk(v: View): List<View> {
            if (!v.isLayoutRequested || v.visibility == View.GONE) return emptyList()
            val kids = if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { walk(v.getChildAt(it)) } else emptyList()
            return kids.ifEmpty { listOf(v) }
        }
        val known = java.util.IdentityHashMap<Any, String>()
        for (owner in listOfNotNull<Any>(kb.service, runCatching { kb.topBar }.getOrNull())) {
            var c: Class<*>? = owner.javaClass
            while (c != null && c != Any::class.java) {
                for (f in c.declaredFields) runCatching { f.isAccessible = true; f.get(owner)?.let { if (it is View) known[it] = "${owner.javaClass.simpleName}.${f.name}" } }
                c = c.superclass
            }
        }
        fun name(v: View) = (known[v]?.let { "[$it]" } ?: "") + v.javaClass.name.substringAfterLast('.') + (v.contentDescription?.let { "($it)" } ?: "") +
            (if (v.id != View.NO_ID) runCatching { "#" + v.resources.getResourceEntryName(v.id) }.getOrDefault("") else "")
        return walk(decor).map { v ->
            val kids = (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).joinToString(",") { name(g.getChildAt(it)) } }
            var path = name(v); var p = v.parent as? View
            repeat(4) { if (p != null) { path += " < " + name(p!!); p = p!!.parent as? View } }
            "$path {$kids}"
        }
    }

    private var watchLayouts = true

    private fun idleWatching(ms: Long) {
        if (!watchLayouts) return kb.idle(ms)
        var seen: List<String> = emptyList()
        repeat(ms.toInt()) {
            kb.idle(1)
            val now = requesters()
            if (now.isNotEmpty() && now != seen) mark("REQUEST-LAYOUT $now")
            seen = now
        }
    }

    private fun layouts(s: Stroke) = (s.down + s.held + s.up + s.after).count { it.what == "LAYOUT" }

    @Test
    fun `report per keystroke what runs between the touch and the key drawn and the letter written`() {
        start()
        // Warm-up: the first word loads the word lists and the first suggestion update.
        "سال".forEach { tap(it.code) }
        tap(KeyCodes.SPACE)
        val strokes = "سلام".map { tap(it.code) } + tap(KeyCodes.SPACE) + "من".map { tap(it.code) } + tap(KeyCodes.DELETE) + tap(KeyCodes.SPACE)
        println(strokes.joinToString("\n") { report(it) })
        println("KEY-LATENCY field: «${kb.field.value}»")
        check("text", "سال سلام م ", kb.field.value)
        val letters = strokes.filter { it.label.length == 1 }
        // A letter never waits for the app on the main thread: no read, from the touch until the next touch.
        check("main-thread reads of the field around a letter", emptyList<String>(), letters.flatMap(::mainReads))
        // A letter inside a word asks for no layout of the keyboard window (a word's first letter and the space swap the
        // tools row and the suggestions: one layout each).
        val inWord = strokes.zipWithNext().filter { (a, b) -> a.label.length == 1 && b.label.length == 1 }.map { it.second }
        check("layout passes around letters inside a word: ${inWord.map(::layouts)}", 0, inWord.sumOf(::layouts))
        // English: the engine works out the shift for each cursor report (capitals).
        repeat(4) { if (kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en")) return@repeat; kb.press(KeyCodes.MODE_ALPHABET) }
        println("KEY-LATENCY english keys: ${kb.service.keys().defaultDictionaryLocale}")
        "the".forEach { tap(it.code) }
        tap(KeyCodes.SPACE)
        val english = "hello".map { tap(it.code) } + tap(KeyCodes.SPACE)
        println(english.joinToString("\n") { report(it) })
        println("KEY-LATENCY field: «${kb.field.value}»")
        check("text", "سال سلام م the hello ", kb.field.value)
        // After the first letter of a word the capitals mode is known without asking the app.
        check("main-thread reads around the letters after a word's first", emptyList<String>(), english.drop(1).filter { it.label.length == 1 }.flatMap(::mainReads))
        // Averages over many Persian words: per letter and per space, main-thread time and calls to the app.
        repeat(4) { if (kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa")) return@repeat; kb.press(KeyCodes.MODE_ALPHABET) }
        watchLayouts = false
        val many = (1..40).flatMap { "سلام".map { c -> tap(c.code) } + tap(KeyCodes.SPACE) }
        for ((name, group) in many.groupBy { if (it.label == "space") "space" else "letter" }) {
            fun avg(f: (Stroke) -> Number) = String.format(java.util.Locale.ROOT, "%.2f", group.map { f(it).toDouble() }.average())
            fun count(prefix: String, main: Boolean) = { s: Stroke -> (s.down + s.held + s.up + s.after).count { it.what.startsWith(prefix) && it.main == main } }
            val upToBatchEnd = { s: Stroke -> (s.up.lastOrNull { it.what.startsWith("WRITE endBatchEdit") }?.atUs ?: 0L) / 1000.0 }
            println("KEY-LATENCY-SUMMARY $name n=${group.size} down_ms=${avg { it.downUs / 1000.0 }} up_ms=${avg { it.upUs / 1000.0 }} up_to_last_endBatchEdit_ms=${avg(upToBatchEnd)} " +
                "posted_work_ms=${avg { (it.heldUs + it.afterUs) / 1000.0 }} main_reads=${avg(count("READ", true))} worker_reads=${avg(count("READ", false))} writes=${avg(count("WRITE", true))} layouts=${avg { layouts(it) }}")
        }
        // Where the main thread's time goes over many touches (a sampling profile).
        profile = true
        repeat(15) { "سلام".forEach { c -> tap(c.code) }; tap(KeyCodes.SPACE) }
        println(samples.entries.sortedByDescending { it.value }.take(40).joinToString("\n") { "KEY-LATENCY-PROFILE ${it.value} ${it.key}" })
        // The space's own handling (its UP), alone.
        samples.clear(); profileDown = false; profileIdle = false; profileSpaceUpOnly = true
        repeat(30) { "سلام".forEach { c -> tap(c.code) }; tap(KeyCodes.SPACE) }
        println(samples.entries.sortedByDescending { it.value }.take(40).joinToString("\n") { "KEY-LATENCY-SPACE-PROFILE ${it.value} ${it.key}" })
        assertEquals("checks", emptyList<String>(), failed)
    }

    /**
     * The key's click (system vibration, the default from Android 10) goes through the key view on Android 14 and later:
     * the system takes it without the keyboard waiting for an answer, as Vibrator.vibrate made it wait before the key
     * was drawn pressed.
     */
    @Test
    fun `a key's system click goes through the view, not a vibrate call that waits`() {
        start()
        tap('س'.code)
        assertEquals(android.view.HapticFeedbackConstants.KEYBOARD_TAP, org.robolectric.Shadows.shadowOf(view()).lastHapticFeedbackPerformed())
    }
}

package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * A recording's text written on the phone when the server cannot be asked: when it happens, how a long recording is
 * cut, and that a stopped run goes on from its last finished piece without writing any piece twice.
 */
class PhoneTextTest {
    @get:Rule val tmp = TemporaryFolder()
    private var previousLang = Lang.FA

    @Before fun setUp() { previousLang = AppLanguage.current; AppLanguage.current = Lang.FA }
    @After fun tearDown() { AppLanguage.current = previousLang }

    // ---- When the phone writes ---------------------------------------------------------------------------

    @Test
    fun `online and signed in, the server writes even when the model is on the phone`() {
        assertFalse(PhoneText.usesPhone(TextJob(), modelReady = true, signedIn = true, online = true))
    }

    @Test
    fun `without internet or without an account the phone writes, but only with its model`() {
        assertTrue(PhoneText.usesPhone(TextJob(), modelReady = true, signedIn = true, online = false))
        assertTrue(PhoneText.usesPhone(TextJob(), modelReady = true, signedIn = false, online = true))
        assertFalse(PhoneText.usesPhone(TextJob(), modelReady = false, signedIn = true, online = false))
        assertFalse(PhoneText.usesPhone(TextJob(), modelReady = false, signedIn = false, online = false))
    }

    @Test
    fun `an uploaded recording with no server text yet may still be written on the phone, a text the server is making is waited for`() {
        assertTrue(PhoneText.usesPhone(TextJob(mediaUrl = "https://x/a.ogg"), modelReady = true, signedIn = true, online = false))
        assertFalse(PhoneText.usesPhone(TextJob(mediaUrl = "https://x/a.ogg", taskUid = "t1"), modelReady = true, signedIn = true, online = false))
    }

    @Test
    fun `a text that is there is never written again on the phone, not even while the online one is asked for`() {
        val made = TextJob(mdUri = "content://x", onPhone = true)
        assertFalse(PhoneText.usesPhone(made, modelReady = true, signedIn = false, online = false))
        assertFalse(PhoneText.usesPhone(made.copy(redo = true, queued = true), modelReady = true, signedIn = true, online = false))
    }

    // ---- The row on the recording's page -----------------------------------------------------------------

    @Test
    fun `only a text the phone wrote has the row`() {
        assertNull(PhoneText.row(TextJob(), signedIn = true, online = true))
        assertNull(PhoneText.row(TextJob(mdUri = "content://x"), signedIn = true, online = true))
        assertNull(PhoneText.row(TextJob(onPhone = true), signedIn = true, online = true))
    }

    @Test
    fun `the online text is offered only when the server can be asked`() {
        val job = TextJob(mdUri = "content://x", onPhone = true)
        assertEquals("دوباره با مدل آنلاین", PhoneText.row(job, signedIn = true, online = true)!!.action)
        assertEquals("روی گوشی نوشته شد", PhoneText.row(job, signedIn = true, online = true)!!.label)
        assertNull(PhoneText.row(job, signedIn = true, online = false)!!.action)
        assertNull(PhoneText.row(job, signedIn = false, online = true)!!.action)
    }

    @Test
    fun `while the server writes it again there is no second button, and a failed try says why and can be tried again`() {
        val job = TextJob(mdUri = "content://x", onPhone = true)
        assertNull(PhoneText.row(job.copy(redo = true, queued = true), signedIn = true, online = true)!!.action)
        val failed = PhoneText.row(job.copy(error = "اعتبار کافی نیست."), signedIn = true, online = true)!!
        assertEquals("اعتبار کافی نیست.", failed.label)
        assertTrue(failed.failed)
        assertEquals("دوباره با مدل آنلاین", failed.action)
    }

    @Test
    fun `the marks survive saving the job`() {
        val job = TextJob(mdUri = "content://x", onPhone = true, redo = true, phoneGaveUp = true, forPhone = true)
        assertEquals(job, TextJob.fromJson(job.toJson()))
        assertEquals(TextJob(), TextJob.fromJson(TextJob().toJson()))
    }

    // ---- When the phone cannot, and which job waits -------------------------------------------------------

    @Test
    fun `signed in, a text the phone could not write waits for the server and is not given to the phone again`() {
        val gaveUp = TextJob(queued = true, phoneGaveUp = true)
        assertFalse(PhoneText.usesPhone(gaveUp, modelReady = true, signedIn = true, online = false))
        assertFalse(PhoneText.usesPhone(gaveUp, modelReady = true, signedIn = true, online = true))
        // Without an account the phone is the only way, so it may be asked again.
        assertTrue(PhoneText.usesPhone(gaveUp, modelReady = true, signedIn = false, online = false))
    }

    @Test
    fun `a new text is queued for whoever writes it, and the phone waits out a short loss of internet`() {
        assertEquals(PhoneText.Queue(forPhone = false, replace = true, delaySec = 0), PhoneText.queue(TextJob(), usesPhone = false, running = false, signedIn = true))
        assertEquals(PhoneText.Queue(forPhone = true, replace = true, delaySec = PhoneText.BLIP_DELAY_SEC), PhoneText.queue(TextJob(), usesPhone = true, running = false, signedIn = true))
        assertTrue(PhoneText.BLIP_DELAY_SEC in 30..60)
        // Without an account no internet is coming to wait for.
        assertEquals(PhoneText.Queue(forPhone = true, replace = true, delaySec = 0), PhoneText.queue(TextJob(), usesPhone = true, running = false, signedIn = false))
    }

    @Test
    fun `a waiting job changes kind when the internet comes or goes, and is left alone otherwise`() {
        val forPhone = TextJob(queued = true, forPhone = true)
        val forServer = TextJob(queued = true)
        // Internet is back while the phone's job waits (for the battery, for its turn): the server's job takes its place.
        assertEquals(PhoneText.Queue(forPhone = false, replace = true, delaySec = 0), PhoneText.queue(forPhone, usesPhone = false, running = false, signedIn = true))
        assertEquals(PhoneText.Queue(forPhone = true, replace = true, delaySec = PhoneText.BLIP_DELAY_SEC), PhoneText.queue(forServer, usesPhone = true, running = false, signedIn = true))
        assertEquals(PhoneText.Queue(forPhone = true, replace = false, delaySec = 0), PhoneText.queue(forPhone, usesPhone = true, running = false, signedIn = true))
        assertEquals(PhoneText.Queue(forPhone = false, replace = false, delaySec = 0), PhoneText.queue(forServer, usesPhone = false, running = false, signedIn = true))
    }

    @Test
    fun `a job that is running is never replaced`() {
        assertEquals(PhoneText.Queue(forPhone = true, replace = false, delaySec = 0), PhoneText.queue(TextJob(queued = true, forPhone = true), usesPhone = false, running = true, signedIn = true))
        assertEquals(PhoneText.Queue(forPhone = false, replace = false, delaySec = 0), PhoneText.queue(TextJob(queued = true), usesPhone = true, running = true, signedIn = true))
    }

    // ---- Cutting -------------------------------------------------------------------------------------------

    /** Loud everywhere but for [quietAt] (sample ranges), like speech with pauses. */
    private fun speech(samples: Int, vararg quietAt: IntRange) = ShortArray(samples) { i ->
        if (quietAt.any { i in it }) 0 else (8000 * sin(2 * PI * 220 * i / 16_000)).toInt().toShort().let { if (it.toInt() == 0) 1 else it }
    }

    private fun cut(audio: ShortArray, cutter: PieceCutter, block: Int = 4096): List<ShortArray> {
        val pieces = ArrayList<ShortArray>()
        var at = 0
        while (at < audio.size) {
            val n = minOf(block, audio.size - at)
            cutter.feed(audio.copyOfRange(at, at + n), n) { pieces += it }
            at += n
        }
        cutter.flush()?.let { pieces += it }
        return pieces
    }

    @Test
    fun `no piece is longer than the limit and the pieces end to end are the audio`() {
        val audio = speech(16_000 * 7 + 1234)
        val pieces = cut(audio, PieceCutter(maxMs = 1000, searchMs = 200))
        assertTrue(pieces.size >= 7)
        assertTrue(pieces.all { it.size <= 16_000 })
        assertArrayEquals(audio, pieces.flatMap { it.asIterable() }.toShortArray())
    }

    @Test
    fun `a piece is cut in the pause near its end, not through a word`() {
        // A pause from 0.85 s to 0.95 s, inside the last 0.2 s where the cut is looked for.
        val pause = 13_600 until 15_200
        val pieces = cut(speech(16_000 * 2, pause), PieceCutter(maxMs = 1000, searchMs = 200))
        assertTrue("cut at ${pieces[0].size}", pieces[0].size in pause)
    }

    @Test
    fun `a recording shorter than one piece is one piece, and an empty one is none`() {
        assertEquals(listOf(5000), cut(speech(5000), PieceCutter(maxMs = 1000, searchMs = 200)).map { it.size })
        assertTrue(cut(ShortArray(0), PieceCutter(maxMs = 1000, searchMs = 200)).isEmpty())
    }

    // ---- Writing, stopping and going on ------------------------------------------------------------------

    private class Audio(val samples: ShortArray) : PhoneText.Pcm {
        val asked = ArrayList<Long>()
        override fun read(fromMs: Long, onSamples: (ShortArray, Int) -> Boolean) {
            asked += fromMs
            var at = (fromMs * 16).toInt()
            while (at < samples.size) {
                val n = minOf(3000, samples.size - at)
                if (!onSamples(samples.copyOfRange(at, at + n), n)) return
                at += n
            }
        }
    }

    /** A stand-in for the model: the "text" of a piece says how long it was and what was in it. */
    private class Model {
        val heard = ArrayList<Int>()
        fun decode(piece: FloatArray): String {
            heard += piece.size
            return "${piece.size}:${piece.sumOf { (it * 32768).toInt() }}"
        }
    }

    private fun small() = PieceCutter(maxMs = 1000, searchMs = 200)
    private fun progress(file: File, bytes: Long = 99) = PhoneText.Progress(file, bytes)

    @Test
    fun `a stopped run goes on from its last piece and the text is the same as in one go`() {
        val audio = speech(16_000 * 6 + 4000, 15_000 until 15_500, 46_000 until 46_600)
        val whole = Model()
        val oneGo = PhoneText.write(Audio(audio), progress(tmp.newFile("a")), whole::decode, { false }, small()) as PhoneText.Result.Done

        val file = tmp.newFile("b")
        val model = Model()
        val first = Audio(audio)
        // The run's time is over after three pieces.
        assertEquals(PhoneText.Result.Paused, PhoneText.write(first, progress(file), model::decode, { model.heard.size >= 3 }, small()))
        assertEquals(3, model.heard.size)
        val second = Audio(audio)
        val done = PhoneText.write(second, progress(file), model::decode, { false }, small()) as PhoneText.Result.Done

        assertEquals(oneGo.text, done.text)
        // Every piece was written once: nothing again after the stop, nothing skipped.
        assertEquals(whole.heard, model.heard)
        assertEquals(audio.size, model.heard.sum())
        // The second run did not read the audio from the beginning.
        assertEquals(listOf(0L), first.asked)
        assertEquals(model.heard.take(3).sum() / 16L, second.asked.single())
    }

    @Test
    fun `a text whose file could not be saved is given again from the kept pieces, without the model`() {
        val audio = speech(16_000 * 3 + 4000, 15_000 until 15_500)
        val file = tmp.newFile("kept")
        val model = Model()
        val first = PhoneText.write(Audio(audio), progress(file), model::decode, { false }, small()) as PhoneText.Result.Done
        val heard = model.heard.size
        // The pieces were not cleared (saving the text file failed): the next try has the whole text at once.
        val again = PhoneText.write(Audio(audio), progress(file), model::decode, { false }, small()) as PhoneText.Result.Done
        assertEquals(first.text, again.text)
        assertEquals(heard, model.heard.size)
    }

    @Test
    fun `stopped before the first piece, nothing is lost and nothing is written`() {
        val file = tmp.newFile("c")
        val model = Model()
        assertEquals(PhoneText.Result.Paused, PhoneText.write(Audio(speech(40_000)), progress(file), model::decode, { true }, small()))
        assertTrue(model.heard.isEmpty())
        assertEquals(PhoneText.Progress.State(0, emptyList()), progress(file).load())
    }

    @Test
    fun `how far the text has come is told after every piece`() {
        val marks = ArrayList<Long>()
        PhoneText.write(Audio(speech(16_000 * 3)), progress(tmp.newFile("d")), Model()::decode, { false }, small()) { marks += it }
        assertEquals(3000L, marks.last())
        assertEquals(marks.sorted(), marks)
        assertTrue(marks.size >= 3)
    }

    @Test
    fun `pieces with no words leave no empty lines, and a sliver of audio is not given to the model`() {
        val model = Model()
        val texts = listOf("سلام", "", "  ", "خداحافظ").iterator()
        // Three whole pieces and a tail of 0.1 s.
        val audio = speech(16_000 * 3 + 1600)
        val done = PhoneText.write(Audio(audio), progress(tmp.newFile("e")), { model.decode(it); texts.next() }, { false }, small()) as PhoneText.Result.Done
        assertFalse(done.text.contains("\n\n\n"))
        assertTrue(done.text.startsWith("سلام"))
        assertTrue(model.heard.none { it < PhoneText.MIN_PIECE_SAMPLES })
    }

    @Test
    fun `a line cut short by a killed app is dropped and the next piece is added cleanly`() {
        val file = tmp.newFile("f")
        val p = progress(file)
        p.load()
        p.add(1000, "یک")
        p.add(2000, "دو\nسطر دوم")
        file.appendText("""{"end_ms":3000,"te""")
        assertEquals(PhoneText.Progress.State(2000, listOf("یک", "دو\nسطر دوم")), progress(file).load())
        progress(file).add(3000, "سه")
        assertEquals(PhoneText.Progress.State(3000, listOf("یک", "دو\nسطر دوم", "سه")), progress(file).load())
    }

    @Test
    fun `a last line without its line end is written again, so the next one never runs into it`() {
        val file = tmp.newFile("g")
        val p = progress(file)
        p.load()
        p.add(1000, "یک")
        file.writeText(file.readText().trimEnd('\n'))
        // Without its line end the piece is not trusted: it is written again rather than joined to the next.
        assertEquals(PhoneText.Progress.State(0, emptyList()), progress(file).load())
        progress(file).add(1000, "یک")
        progress(file).add(2000, "دو")
        assertEquals(listOf("یک", "دو"), progress(file).load().texts)
    }

    @Test
    fun `an edited recording starts again`() {
        val file = tmp.newFile("h")
        progress(file, bytes = 10).apply { load(); add(1000, "قدیمی") }
        assertEquals(PhoneText.Progress.State(0, emptyList()), progress(file, bytes = 11).load())
        assertEquals(PhoneText.Progress.State(0, emptyList()), progress(file, bytes = 11).load())
    }

    // ---- 16 kHz mono --------------------------------------------------------------------------------------

    private fun crossings(samples: ShortArray) = (1 until samples.size).count { samples[it - 1] < 0 && samples[it] >= 0 }

    @Test
    fun `stereo 48 kHz becomes mono 16 kHz with the same sound, in blocks of any size`() {
        val seconds = 2
        val input = ShortArray(48_000 * seconds * 2) { i -> (10_000 * sin(2 * PI * 300 * (i / 2) / 48_000)).toInt().toShort() }
        val mono = Mono16k(48_000, 2)
        val out = ArrayList<Short>()
        var at = 0
        var block = 1000
        while (at < input.size) {
            val n = minOf(block, input.size - at)
            out += mono.convert(input.copyOfRange(at, at + n), n).asIterable()
            at += n
            block = block * 7 % 5000 + 1 // odd sizes: blocks do not end on a frame
        }
        assertTrue("${out.size}", out.size in 16_000 * seconds - 4..16_000 * seconds)
        // 300 Hz for two seconds is 600 waves, whatever the rate.
        assertTrue(crossings(out.toShortArray()) in 598..601)
        assertTrue(out.maxOf { it.toInt() } in 9_000..10_000)
    }

    @Test
    fun `44100 Hz and 8 kHz come out at 16 kHz too, and 16 kHz mono is left as it is`() {
        fun tone(rate: Int) = ShortArray(rate) { (10_000 * sin(2 * PI * 200 * it / rate)).toInt().toShort() }
        for (rate in listOf(44_100, 8_000, 22_050)) {
            val out = Mono16k(rate, 1).convert(tone(rate), rate)
            assertTrue("$rate -> ${out.size}", out.size in 15_990..16_000)
            assertTrue("$rate", crossings(out) in 199..201)
        }
        val same = tone(16_000)
        assertArrayEquals(same.copyOf(15_999), Mono16k(16_000, 1).convert(same, same.size))
    }
}

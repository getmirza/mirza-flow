package app.getmirza.qalam

import org.junit.Assert.*
import org.junit.Test

class TextAsksTest {
    private fun of(now: TextAsks.Now) = TextAsks.of(now)

    /** The dead end the owner met: a page without a text either has a button or says the text is coming. */
    @Test
    fun `a recording without a text never leaves the page without a next step`() {
        val jobs = listOf(TextJob(), TextJob(queued = true), TextJob(error = "خطا"), TextJob(error = FileStates.SIGN_IN_TEXTS[0]))
        val flags = listOf(true, false)
        for (job in jobs) for (running in flags) for (signedIn in flags) for (phone in flags) for (lost in flags) for (downloading in flags) for (mb in listOf(null, 37)) {
            val plan = of(TextAsks.Now(job, running = running, signedIn = signedIn, phoneReady = phone, lost = lost, downloading = downloading, modelMb = mb))
            assertNotNull(plan); plan!!
            assertTrue(plan.ask.words.isNotBlank())
            assertTrue("$job $plan", plan.ask.progress || plan.ask.action != null)
            assertEquals("a button does something", plan.ask.action != null, plan.primary != null)
            assertEquals(plan.ask.second != null, plan.secondary != null)
        }
    }

    @Test
    fun `a new user is asked to sign in, or to take the free model with its size`() {
        val plan = of(TextAsks.Now(TextJob(), modelMb = 37))!!
        assertEquals(TextAsks.Do.SIGN_IN, plan.primary)
        assertTrue(plan.ask.second!!.contains("۳۷"))
    }

    @Test
    fun `a phone that cannot run the model is not offered it`() = assertNull(of(TextAsks.Now(TextJob()))!!.ask.second)

    @Test
    fun `with the model on the phone no account is asked for, also after a sign-in error`() {
        val plan = of(TextAsks.Now(TextJob(error = FileStates.SIGN_IN_TEXTS[0]), phoneReady = true))!!
        assertEquals(TextAsks.Do.START, plan.primary)
        assertFalse(plan.ask.error)
    }

    @Test
    fun `while the model comes the page says so, with how far it is`() {
        val plan = of(TextAsks.Now(TextJob(error = FileStates.SIGN_IN_TEXTS[0]), downloading = true, downloadPercent = 40))!!
        assertTrue(plan.ask.progress)
        assertTrue(plan.ask.words.contains("۴۰٪"))
    }

    @Test
    fun `another download does not hide a signed-in user's button`() =
        assertEquals(TextAsks.Do.START, of(TextAsks.Now(TextJob(), signedIn = true, downloading = true))!!.primary)

    @Test
    fun `a failed text says why and can be tried again`() {
        val plan = of(TextAsks.Now(TextJob(error = "اعتبار تمام شد"), signedIn = true))!!
        assertTrue(plan.ask.error)
        assertEquals("اعتبار تمام شد", plan.ask.words)
        assertEquals(TextAsks.Do.START, plan.primary)
    }

    @Test
    fun `when the phone could not write it, the account is offered too`() =
        assertEquals(TextAsks.Do.SIGN_IN, of(TextAsks.Now(TextJob(error = "روی گوشی نوشته نشد"), phoneReady = true))!!.secondary)

    @Test
    fun `a lost text is brought back, never made again`() {
        assertEquals(TextAsks.Do.RESTORE, of(TextAsks.Now(TextJob(mdUri = "content://x", mdName = "x.md"), lost = true, signedIn = true))!!.primary)
        assertEquals(TextAsks.Do.SIGN_IN, of(TextAsks.Now(TextJob(mdUri = "content://x", mdName = "x.md"), lost = true))!!.primary)
    }

    /** Nobody pays twice: while the account is looked through, and after it could not be reached, no button makes a new text. */
    @Test
    fun `a text that may be in the account is not made again`() {
        for (lost in listOf(true, false)) of(TextAsks.Now(TextJob(), lookedFor = true, lost = lost, signedIn = true))!!.let {
            assertTrue(it.ask.progress); assertNull(it.primary); assertNull(it.secondary)
        }
        assertEquals(TextAsks.Do.RESTORE, of(TextAsks.Now(TextJob(), lookFailed = true, signedIn = true))!!.primary)
        assertEquals(TextAsks.Do.START, of(TextAsks.Now(TextJob(), signedIn = true))!!.primary)
    }

    @Test
    fun `a made text needs nothing`() = assertNull(of(TextAsks.Now(TextJob(mdUri = "content://x", mdName = "x.md"), signedIn = true)))

    @Test
    fun `a recording that did not ask is not promised a text by another one's download`() {
        val plan = of(TextAsks.Now(TextJob(), downloading = true, modelMb = 37))!!
        assertFalse(plan.ask.progress)
        assertEquals(TextAsks.Do.PHONE_MODEL, plan.secondary)
    }

    @Test
    fun `a failed model download says why and keeps both ways`() {
        val plan = of(TextAsks.Now(TextJob(error = FileStates.SIGN_IN_TEXTS[0]), modelMb = 37, downloadError = "اینترنت قطع شد"))!!
        assertEquals("اینترنت قطع شد", plan.ask.words)
        assertEquals(TextAsks.Do.PHONE_MODEL, plan.secondary)
    }

    @Test
    fun `a link or document without a text has a next step too`() {
        val signIn = FileStates.SIGN_IN_TEXTS[0]
        fun plan(error: String?, signedIn: Boolean = false, reads: Boolean = false, can: Boolean = false) = TextAsks.ofSource(false, error, signedIn, reads, can)!!
        assertEquals(TextAsks.Do.SIGN_IN, plan(signIn).primary)
        assertNull(plan(signIn).secondary)
        assertEquals(TextAsks.Do.PHONE_MODEL, plan(signIn, can = true).secondary)
        assertEquals(TextAsks.Do.START, plan(signIn, signedIn = true).primary)
        assertEquals(TextAsks.Do.START, plan(signIn, reads = true, can = true).primary)
        assertEquals(TextAsks.Do.START, plan("باز نشد").primary)
        assertTrue(plan(null).ask.progress)
        assertNull(TextAsks.ofSource(true, null, false, false, false))
    }

    @Test
    fun `reading a document on the phone says how far it is`() {
        val signIn = FileStates.SIGN_IN_TEXTS[0]
        fun plan(page: Pair<Int, Int>? = null, percent: Int? = null, failed: String? = null) =
            TextAsks.ofSource(false, signIn, signedIn = false, phoneReads = false, phoneCanRead = true, page = page, modelMb = 21, downloadPercent = percent, downloadError = failed)!!
        assertTrue(plan(page = 2 to 9).ask.words.contains("صفحه‌ی ۲ از ۹"))
        assertTrue(plan(percent = 40).ask.let { it.progress && it.words.contains("۴۰٪") })
        assertTrue(plan().ask.second!!.contains("۲۱ مگابایت"))
        assertEquals("اینترنت قطع شد", plan(failed = "اینترنت قطع شد").ask.words)
        assertEquals(TextAsks.Do.PHONE_MODEL, plan(failed = "اینترنت قطع شد").secondary)
    }
}

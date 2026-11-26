package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec ا۶ (owner, 3 Azar; decision 14): [WordReporter] is the only code that may send words. It sends correction
 * events only (typed word, the keyboard's suggestion, the person's choice), and refuses password, one-time-code, card
 * and IBAN fields, private mode and clipboard content. Each exclusion has its own test; every test also checks that
 * the same report is sent once the excluded thing is gone, so a reporter that never sends cannot pass.
 */
class WordReporterTest {
    /** What reached the network: (address, body). */
    private val sent = mutableListOf<Pair<String, String>>()

    /** Background work the reporter asked for; it runs only when the test says so (never on the typing thread). */
    private val tasks = ArrayDeque<Runnable>()
    private var online = true

    private fun reporter(endpoint: String = ENDPOINT, batch: Int = 1, cap: Int = WordReporter.CAP) =
        WordReporter(endpoint, { tasks.addLast(it) }, { url, body -> if (online) { sent += url to body; true } else false }, batch, cap).apply {
            consented = true
            reportId = "r-1"
            wordFromKeys()
        }

    private fun runBackground() { while (tasks.isNotEmpty()) tasks.removeFirst().run() }

    private fun WordReporter.correction(field: FieldKind = FieldKind.TEXT, private: Boolean = false, typed: String = "سلم", chosen: String = "سلام") =
        report(WordReporter.Kind.AUTO_CORRECT, typed, chosen, chosen, field, private)

    private fun events() = sent.filter { it.first == "$ENDPOINT/events" }

    @Test
    fun `a correction in a text field after «موافقم» is sent in the background, as the three words only`() {
        val r = reporter()
        assertTrue(r.correction())
        assertTrue("nothing goes out on the typing thread", sent.isEmpty())
        runBackground()
        assertEquals(1, events().size)
        val body = events()[0].second
        assertEquals(
            """{"report_id":"r-1","events":[{"kind":"auto_correct","typed":"سلم","suggested":"سلام","chosen":"سلام","at":${body.substringAfter("\"at\":").substringBefore("}")}}]}""",
            body,
        )
    }

    @Test
    fun `a password field sends nothing`() = refusedIn(FieldKind.PASSWORD)

    @Test
    fun `a one-time-code field sends nothing`() = refusedIn(FieldKind.ONE_TIME_CODE)

    @Test
    fun `a card field sends nothing`() = refusedIn(FieldKind.CARD)

    /** IBAN («شبا») fields are card fields for the keyboard (FieldContext reads the hint). */
    @Test
    fun `an iban field sends nothing`() {
        val field = FieldContext.of(FieldContext.TYPE_CLASS_TEXT, hint = "شماره شبا").kind
        assertEquals(FieldKind.CARD, field)
        refusedIn(field)
        assertEquals(FieldKind.CARD, FieldContext.of(FieldContext.TYPE_CLASS_TEXT, hint = "IBAN").kind)
    }

    @Test
    fun `phone, number, address and e-mail fields send nothing`() {
        for (kind in listOf(FieldKind.PHONE, FieldKind.NUMBER, FieldKind.URL, FieldKind.EMAIL)) refusedIn(kind)
    }

    private fun refusedIn(kind: FieldKind) {
        sent.clear()
        val r = reporter()
        assertFalse("$kind", r.correction(field = kind))
        runBackground()
        assertTrue("$kind sent $sent", sent.isEmpty())
        assertEquals(0, r.pending)
        assertTrue("the same report in a text field is sent", r.correction())
        runBackground()
        assertEquals(1, events().size)
    }

    @Test
    fun `private mode sends nothing`() {
        val r = reporter()
        assertFalse(r.correction(private = true))
        runBackground()
        assertTrue(sent.isEmpty())
        assertTrue(r.correction(private = false))
    }

    @Test
    fun `clipboard content sends nothing until a word is typed from the keys again`() {
        val r = reporter()
        r.notFromKeys() // a paste, or the cursor put on a word the keyboard did not type
        assertFalse("a pick on a pasted word", r.report(WordReporter.Kind.PICK, "پیست", "پیست", "پیست", FieldKind.TEXT, false))
        assertFalse(r.correction())
        runBackground()
        assertTrue(sent.isEmpty())
        r.wordFromKeys()
        assertTrue(r.correction())
    }

    /** A restore of the keyboard's own recorded correction is from the keys; every other exclusion still holds. */
    @Test
    fun `a restore of the keyboard's own correction keeps every exclusion but the cursor's`() {
        val r = reporter()
        r.notFromKeys()
        assertFalse(r.reportRestore("تهارن", "تهران", FieldKind.PASSWORD, false))
        assertFalse(r.reportRestore("تهارن", "تهران", FieldKind.ONE_TIME_CODE, false))
        assertFalse(r.reportRestore("تهارن", "تهران", FieldKind.TEXT, true))
        assertFalse(r.reportRestore("6037", "تهران", FieldKind.TEXT, false))
        r.consented = false
        assertFalse(r.reportRestore("تهارن", "تهران", FieldKind.TEXT, false))
        r.consented = true
        assertTrue(r.reportRestore("تهارن", "تهران", FieldKind.TEXT, false))
        runBackground()
        assertTrue(events().single().second.contains("\"kind\":\"restore\",\"typed\":\"تهارن\",\"suggested\":\"تهران\",\"chosen\":\"تهارن\""))
    }

    @Test
    fun `numbers, card numbers and iban typed in a text field send nothing`() {
        val r = reporter()
        for (word in listOf("6037991234567890", "IR120170000000123456789012", "۶۰۳۷", "abc1", "a@b.com", "x".repeat(WordReporter.MAX_WORD + 1), "", "دو کلمه")) {
            assertFalse(word, r.report(WordReporter.Kind.PICK, word, word, word, FieldKind.TEXT, false))
            assertFalse(word, r.report(WordReporter.Kind.AUTO_CORRECT, "سلم", word, word, FieldKind.TEXT, false))
        }
        runBackground()
        assertTrue(sent.isEmpty())
        assertTrue("half-space words are words", r.report(WordReporter.Kind.PICK, "میخوام", "می‌خوام", "می‌خوام", FieldKind.TEXT, false))
    }

    @Test
    fun `without «موافقم» or with the switch off nothing is sent or kept`() {
        val r = reporter()
        r.consented = false
        assertFalse(r.correction())
        assertEquals(0, r.pending)
        runBackground()
        assertTrue(sent.isEmpty())
        r.consented = true
        assertTrue(r.correction())
        runBackground()
        assertEquals(1, events().size)
    }

    @Test
    fun `switching off drops what waits to be sent`() {
        val r = reporter(batch = 5)
        r.correction()
        r.correction()
        assertEquals(2, r.pending)
        r.consented = false
        r.flush()
        runBackground()
        assertTrue(sent.isEmpty())
        assertEquals(0, r.pending)
    }

    /** This build has no server address (the server does not exist yet): nothing is kept and nothing goes out. */
    @Test
    fun `with no server address nothing is kept or sent`() {
        val r = reporter(endpoint = "")
        assertFalse(r.correction())
        r.flush()
        r.requestDeletion("r-1")
        runBackground()
        assertTrue(sent.isEmpty())
        assertEquals(0, r.pending)
        assertEquals("the build's own address is unset", "", app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL)
    }

    @Test
    fun `reports go in batches and the field closing sends the rest`() {
        val r = reporter(batch = 3)
        r.correction(); r.correction()
        runBackground()
        assertTrue("two of three: they wait", sent.isEmpty())
        r.correction()
        runBackground()
        assertEquals(1, events().size)
        assertEquals(3, events()[0].second.split("\"kind\"").size - 1)
        r.correction()
        r.flush()
        runBackground()
        assertEquals(2, events().size)
        assertEquals(0, r.pending)
    }

    @Test
    fun `offline the queue keeps only the newest reports up to its cap and sends them when back online`() {
        online = false
        val r = reporter(batch = 2, cap = 5)
        for (i in 1..12) {
            r.report(WordReporter.Kind.PICK, "واژه", "واژه", "واژه" + "ب".repeat(i), FieldKind.TEXT, false)
            runBackground()
        }
        assertEquals(5, r.pending)
        online = true
        r.flush()
        runBackground()
        assertEquals(0, r.pending)
        val chosen = events().flatMap { Regex("\"chosen\":\"([^\"]+)\"").findAll(it.second).map { m -> m.groupValues[1].length - 4 }.toList() }
        assertEquals("the newest five, oldest first", (8..12).toList(), chosen)
    }

    /** The typing thread only appends to memory; a slow or hung upload never holds it. */
    @Test
    fun `a report returns at once while an upload hangs`() {
        val gate = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val r = WordReporter(ENDPOINT, pool, { _, _ -> gate.await(); true }, 1).apply { consented = true; reportId = "r"; wordFromKeys() }
            r.correction() // the upload starts and hangs
            val start = System.nanoTime()
            repeat(50) { r.correction() }
            val ms = (System.nanoTime() - start) / 1_000_000
            assertTrue("50 reports took $ms ms", ms < 50)
        } finally {
            gate.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `the delete request names the report id, drops what waits and goes before new reports`() {
        online = false
        val r = reporter(batch = 1)
        r.correction()
        runBackground()
        assertEquals(1, r.pending)
        r.requestDeletion("r-1")
        assertEquals(0, r.pending)
        r.reportId = "r-2"
        online = true
        r.correction()
        runBackground()
        assertEquals(listOf("$ENDPOINT/delete", "$ENDPOINT/events"), sent.map { it.first })
        assertEquals("""{"report_id":"r-1"}""", sent[0].second)
        assertTrue(sent[1].second.startsWith("""{"report_id":"r-2","""))
        assertTrue(r.deletionSent)
    }

    @Test
    fun `quotes and backslashes cannot break the body`() {
        assertEquals("""a\"b\\c\u000a""", WordReporter.json("a\"b\\c\n"))
    }

    private companion object { const val ENDPOINT = "https://words.example.test/v1" }
}

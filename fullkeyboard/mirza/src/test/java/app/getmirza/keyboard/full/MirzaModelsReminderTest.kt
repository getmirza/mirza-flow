package app.getmirza.keyboard.full

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The skipped model's reminder (owner, 15 Dec 2026: «هر از چندی بهش یادآوری کنیم»). */
class MirzaModelsReminderTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 1_000L * day

    @Test fun `without the model the first keyboard open reminds, then not again for three days`() {
        assertTrue(MirzaModelsReminder.due(now, modelReady = false, downloading = false, blocked = false, lastShown = 0))
        assertFalse(MirzaModelsReminder.due(now + 2 * day, modelReady = false, downloading = false, blocked = false, lastShown = now))
        assertTrue(MirzaModelsReminder.due(now + 3 * day, modelReady = false, downloading = false, blocked = false, lastShown = now))
    }

    @Test fun `never with the model on the phone, while it downloads, or in a sensitive field`() {
        assertFalse(MirzaModelsReminder.due(now, modelReady = true, downloading = false, blocked = false, lastShown = 0))
        assertFalse(MirzaModelsReminder.due(now, modelReady = false, downloading = true, blocked = false, lastShown = 0))
        assertFalse(MirzaModelsReminder.due(now, modelReady = false, downloading = false, blocked = true, lastShown = 0))
    }
}

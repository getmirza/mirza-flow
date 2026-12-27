package app.getmirza.qalam

import android.net.Uri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** While the account is looked through for a recording's text, no tap and no background step may pay for a new one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TextLookTest {
    @Test fun `a recording that is looked for is not queued for a paid text`() {
        val texts = LibraryTranscriber.get(RuntimeEnvironment.getApplication())
        val item = LibraryItem(7, Uri.parse("content://media/7"), "a.ogg", "Recordings/", 1_000, 1)
        texts.lookBegins(7)
        texts.start(item)
        assertFalse(texts.job(item).queued)
        texts.lookEnds(7, reached = false)
        assertTrue(texts.lookFailed(7) && !texts.isLookedFor(7))
        // Free again: the same call now does queue it (its scheduler is not there in a test).
        runCatching { texts.start(item) }
        assertTrue(texts.job(item).queued)
    }
}

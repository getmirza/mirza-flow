package app.getmirza.keyboard.full

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaPreviousKeyboard.Origin
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Owner, 20 Dec 2026: the iPhone's and SwiftKey's letter keys have no number row; the other choices keep theirs. */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaPreviousKeyboardRowTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `iPhone and SwiftKey drop the number row and the next choice puts it back`() {
        MirzaLetterDigits.set(context, MirzaLetterDigits.Choice.PERSIAN)
        MirzaPreviousKeyboard.pick(context, Origin.IPHONE)
        assertEquals(MirzaLetterDigits.Choice.NO_ROW, MirzaLetterDigits.choice)
        MirzaPreviousKeyboard.pick(context, Origin.SWIFTKEY)
        assertEquals(MirzaLetterDigits.Choice.NO_ROW, MirzaLetterDigits.choice)
        MirzaPreviousKeyboard.pick(context, Origin.SAMSUNG)
        assertEquals(MirzaLetterDigits.Choice.PERSIAN, MirzaLetterDigits.choice)
        MirzaPreviousKeyboard.pick(context, Origin.GBOARD)
        assertEquals(MirzaLetterDigits.Choice.PERSIAN, MirzaLetterDigits.choice)
    }

    @Test
    fun `a person's own digits choice is restored, not reset to the default`() {
        MirzaLetterDigits.set(context, MirzaLetterDigits.Choice.BOTH_LATIN)
        MirzaPreviousKeyboard.pick(context, Origin.IPHONE)
        MirzaPreviousKeyboard.pick(context, Origin.OTHER)
        assertEquals(MirzaLetterDigits.Choice.BOTH_LATIN, MirzaLetterDigits.choice)
    }
}

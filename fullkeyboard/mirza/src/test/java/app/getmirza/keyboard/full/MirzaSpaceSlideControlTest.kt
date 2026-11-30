package app.getmirza.keyboard.full

import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KS-7: a space-bar cursor slide whose last place the app never reports must not hold back the field reads of later
 * selection reports. Plain JVM: the input connection is a proxy over one text and cursor.
 */
class MirzaSpaceSlideControlTest {
    private class Field(var text: String, var cursor: Int) {
        val moves = mutableListOf<Int>()
        /** False: the app never reports a selection change, as on an app that ignores the move. */
        val connection: InputConnection = java.lang.reflect.Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getTextBeforeCursor" -> text.substring(0, cursor).takeLast(args[0] as Int)
                "getTextAfterCursor" -> text.substring(cursor).take(args[0] as Int)
                "getSelectedText" -> ""
                "setSelection" -> { cursor = args[0] as Int; moves += cursor; true }
                "getExtractedText" -> null
                "sendKeyEvent" -> true
                else -> null
            }
        } as InputConnection
    }

    @Test
    fun `KS-7 a slide whose last place is never reported does not defer the reads after it`() {
        val field = Field("abcdefghijklmnop", 8)
        var catchUps = 0
        val control = MirzaSpaceSlideControl(
            connection = { field.connection },
            selection = { field.cursor to field.cursor },
            catchUp = { catchUps++ },
        )
        control.onSpaceSlideStart(held = true)
        control.onSpaceSlideStep(left = true)
        assertTrue("the slide moved the cursor", field.moves.isNotEmpty())
        control.onSpaceSlideEnd()
        assertEquals("the reads put off during the slide are done once", 1, catchUps)
        assertFalse("a report after the slide is read as usual, not deferred", control.deferReads(15))
        assertFalse("and so is the next one", control.deferReads(2))
    }
}

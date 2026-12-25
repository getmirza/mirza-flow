package app.getmirza.keyboard.full

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlineContentView
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import app.getmirza.keyboard.R
import app.getmirza.qalam.UiTaxonomy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.function.Consumer

/** The password manager's suggestions (inline autofill, owner 25 Dec 2026). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class MirzaAutofillRowTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    @Test
    fun `the keyboard tells the system it shows inline suggestions`() {
        val xml = context.resources.getXml(R.xml.mirza_full_method)
        while (xml.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) xml.next()
        assertTrue(xml.getAttributeBooleanValue("http://schemas.android.com/apk/res/android", "supportsInlineSuggestions", false))
    }

    @Test
    fun `the chips keep their order and a tap on one or on close empties the row`() {
        var picks = 0
        var closes = 0
        val row = MirzaAutofillRow(context, TopBarPalette.LIGHT, onPick = { picks++ }, onClose = { closes++ })
        assertEquals(View.GONE, row.view.visibility)
        val second = View(context)
        val first = View(context)
        row.add(second, 1)
        row.add(first, 0)
        assertEquals(View.VISIBLE, row.view.visibility)
        assertEquals(listOf(first, second), views(row.view).filter { it === first || it === second })
        first.performClick()
        assertEquals(View.GONE, row.view.visibility)
        assertEquals(1, picks)
        row.add(View(context), 0)
        views(row.view).single { it.tag == MirzaAutofillRow.CLOSE_TAG }.performClick()
        assertEquals(View.GONE, row.view.visibility)
        assertEquals(1, closes)
    }

    @Test
    fun `the events are ones the app sends`() {
        for (name in listOf("autofill_shown", "autofill_pick", "autofill_close")) assertTrue(name, name in UiTaxonomy.ACTIONS)
    }
}

/** The whole path on the real service: the system's answer shows on the keyboard, and an empty one takes it away. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class], sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
class MirzaAutofillServiceTest {
    private val harness = KeyboardHarness()

    @org.junit.After
    fun stop() = harness.stop()

    private fun response(vararg chips: InlineContentView): InlineSuggestionsResponse {
        val suggestions = chips.map { chip ->
            val info = Mockito.mock(InlineSuggestionInfo::class.java)
            val suggestion = Mockito.mock(InlineSuggestion::class.java)
            Mockito.doReturn(info).`when`(suggestion).info
            Mockito.doAnswer { call -> call.getArgument<Consumer<InlineContentView>>(3).accept(chip); null }
                .`when`(suggestion).inflate(any(), any(), any(), any())
            suggestion
        }
        return Mockito.mock(InlineSuggestionsResponse::class.java).also { Mockito.doReturn(suggestions).`when`(it).inlineSuggestions }
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    @Test
    fun `the answer of the password manager shows and goes`() {
        // The system asks at the first focus, before the keyboard has a view: it must still get a request.
        val early = org.robolectric.Robolectric.buildService(KeyboardHarness.Service::class.java).create().get()
        assertEquals(1, early.onCreateInlineSuggestionsRequest(android.os.Bundle()).inlinePresentationSpecs.size)
        harness.start()
        val service = harness.service
        val request = service.onCreateInlineSuggestionsRequest(android.os.Bundle())
        val spec = request.inlinePresentationSpecs.single()
        assertTrue(spec.minSize.height <= spec.maxSize.height)
        val chip = Mockito.mock(InlineContentView::class.java)
        val root = service.window.window!!.decorView
        assertTrue(service.onInlineSuggestionsResponse(response(chip)))
        val close = views(root).single { it.tag == MirzaAutofillRow.CLOSE_TAG }
        val row = close.parent as View
        assertEquals(View.VISIBLE, row.visibility)
        service.onInlineSuggestionsResponse(response())
        assertEquals(View.GONE, row.visibility)
    }
}

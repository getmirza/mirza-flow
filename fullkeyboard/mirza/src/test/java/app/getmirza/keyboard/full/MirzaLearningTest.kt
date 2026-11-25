package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.Suggest
import com.anysoftkeyboard.dictionaries.sqlite.AutoDictionary
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Wave 2a review, D2: typing alone teaches a new word only after four typings as it is (the engine piece; the service
 * tests in MirzaBackspaceTest `D2 ...` drive the real keyboard, also the positive signs that learn at once).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaLearningTest {
    @Test
    fun aNewWordTypedFourTimesJoinsThePersonalDictionary() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("8", context.getString(com.menny.android.anysoftkeyboard.R.string.settings_default_auto_dictionary_add_threshold))
        context.deleteDatabase("auto_dict_2.db")
        val auto = AutoDictionary(context, "fa")
        auto.loadDictionary()
        TestRxSchedulers.drainAllTasks()
        val typed = Suggest.AdditionType.Typed.frequencyDelta
        repeat(3) { assertFalse("learned after ${it + 1} typings", auto.addWord("میرزاگرام", typed)) }
        assertTrue("not learned after four typings", auto.addWord("میرزاگرام", typed))
        auto.close()
    }
}

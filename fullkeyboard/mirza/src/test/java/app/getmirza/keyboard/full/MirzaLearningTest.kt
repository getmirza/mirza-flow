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

/** Work package D1: a new word typed twice is learned (the engine's default needed five typings). */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaLearningTest {
    @Test
    fun aNewWordTypedTwiceJoinsThePersonalDictionary() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("4", context.getString(com.menny.android.anysoftkeyboard.R.string.settings_default_auto_dictionary_add_threshold))
        context.deleteDatabase("auto_dict_2.db")
        val auto = AutoDictionary(context, "fa")
        auto.loadDictionary()
        TestRxSchedulers.drainAllTasks()
        val typed = Suggest.AdditionType.Typed.frequencyDelta
        assertFalse("learned after one typing", auto.addWord("میرزاگرام", typed))
        assertTrue("not learned after two typings", auto.addWord("میرزاگرام", typed))
        auto.close()
    }
}

package app.getmirza.keyboard.full

import androidx.core.util.Pair
import com.anysoftkeyboard.dictionaries.Dictionary
import com.anysoftkeyboard.dictionaries.DictionaryAddOnAndBuilder
import com.anysoftkeyboard.dictionaries.InMemoryDictionary
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject

/**
 * Keyboard tests: every dictionary add-on gives a small word list in memory instead of the native dictionary,
 * which does not run on the build machine (as the engine's own ShadowDictionaryAddOnAndBuilder). The swipe decoder
 * and the suggestions read these words.
 */
@Implements(value = DictionaryAddOnAndBuilder::class, isInAndroidSdk = false, callThroughByDefault = true)
class ShadowTestWordList {
    @RealObject private lateinit var real: DictionaryAddOnAndBuilder

    @Implementation
    fun createDictionary(): Dictionary {
        val words = override
        val dict = InMemoryDictionary(real.name, RuntimeEnvironment.getApplication(), words ?: WORDS.map { Pair.create(it, 150) }, true)
        // A real list is read whole, as the phone's dictionary is (the in-memory one stops at 5000 words).
        if (words != null) {
            com.anysoftkeyboard.dictionaries.BTreeDictionary::class.java.getDeclaredField("mMaxWordsToRead")
                .apply { isAccessible = true }.setInt(dict, Int.MAX_VALUE)
        }
        return dict
    }

    companion object {
        /** A test that needs a real word list (frequencies included) sets it before the keyboard starts, and clears it. */
        @JvmStatic var override: List<Pair<String, Int>>? = null

        val WORDS = listOf("سلام", "سال", "سیم", "مسلم", "من", "خوبی", "the", "they", "hello", "في", "مرحبا", "السلام")
    }
}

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
    fun createDictionary(): Dictionary =
        InMemoryDictionary(real.name, RuntimeEnvironment.getApplication(), WORDS.map { Pair.create(it, 150) }, true)

    companion object {
        val WORDS = listOf("سلام", "سال", "سیم", "مسلم", "من", "خوبی", "the", "they", "hello", "في", "مرحبا", "السلام")
    }
}

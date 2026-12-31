package app.getmirza.keyboard.full

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Icon
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.iconButton
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.segmented
import app.getmirza.qalam.UiStyle.styleOutlined
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import android.content.Context
import com.anysoftkeyboard.dictionaries.BTreeDictionary
import com.anysoftkeyboard.dictionaries.UserDictionary
import com.anysoftkeyboard.dictionaries.content.AndroidUserDictionary
import com.anysoftkeyboard.dictionaries.sqlite.FallbackUserDictionary
import java.util.concurrent.Executors

/**
 * «فرهنگ واژه‌ی شخصی» (owner, 24 Nov): the words the keyboard learns or the person adds, per language, in Mirza's look.
 * Reads and writes the keyboard engine's own personal dictionary, so suggestions and swipe typing use the words.
 */
class MirzaUserWordsActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-user-words") }
    private val list by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private var dictionary: ListingUserDictionary? = null
    private var locale = LOCALES[0]

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background

        val input = EditText(this).apply {
            styleOutlined()
            hint = tr("واژه‌ی تازه", "New word")
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(48))
        }
        val page = scrollPage {
            addView(pageHeader(tr("فرهنگ واژه‌ی شخصی", "Personal dictionary"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card {
                addView(segmented(this@MirzaUserWordsActivity, LANGUAGE_NAMES, 0) { i -> open(LOCALES[i]) })
                addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
                addView(primaryButton(tr("افزودن", "Add")) {
                    val word = input.text.toString().trim()
                    if (UserWords.isValid(word)) {
                        input.setText("")
                        change { it.addWord(word, UserWords.FREQUENCY) }
                    }
                }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
            addView(card { addView(list) })
        }
        val root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        open(locale)
    }

    /** Opens the personal dictionary of [newLocale] and shows its words. */
    private fun open(newLocale: String) {
        locale = newLocale
        io.execute { reload() }
        refresh()
    }

    /** Runs [edit] on the open dictionary off the main thread, reads the storage again, then shows the words. */
    private fun change(edit: (ListingUserDictionary) -> Unit) {
        io.execute {
            dictionary?.let(edit)
            UserWords.version.incrementAndGet() // the voice panel reads the words again (spec ص۸)
            reload()
        }
        refresh()
    }

    /** On the worker thread: closes the open dictionary and reads [locale]'s words from storage. */
    private fun reload() {
        dictionary?.close()
        dictionary = ListingUserDictionary(applicationContext, locale).also { it.loadDictionary() }
    }

    private fun refresh() {
        io.execute {
            val words = dictionary?.words().orEmpty()
            runOnUiThread { draw(UserWords.sorted(words)) }
        }
    }

    private fun draw(words: List<String>) {
        if (isFinishing) return
        list.removeAllViews()
        if (words.isEmpty()) {
            list.addView(text(tr("هنوز واژه‌ای نیست.", "No words yet."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            return
        }
        words.forEachIndexed { i, word ->
            if (i > 0) list.addView(rowDivider(this))
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                addView(text(word, MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(iconButton(Icon.TRASH, tr("حذف $word", "Delete $word"), MirzaTokens.textSecondary) {
                    change { it.deleteWord(word); MirzaForget.forgetFromSettings(applicationContext, locale, word) }
                })
            })
        }
    }

    override fun onDestroy() {
        io.execute { dictionary?.close() }
        io.shutdown()
        super.onDestroy()
    }

    companion object {
        val LOCALES = listOf("fa", "en", "ar")
        val LANGUAGE_NAMES get() = listOf(tr("فارسی", "Persian"), tr("انگلیسی", "English"), tr("عربی", "Arabic"))
    }
}

/**
 * The engine's personal dictionary, also keeping the list of its words (the engine's own word list cannot be read
 * back). Same approach as the engine's own editor: whichever storage it picks records each word it reads.
 */
class ListingUserDictionary(context: Context, locale: String) : UserDictionary(context, locale) {
    private val loaded = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val frequencies = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** The words read from storage when the dictionary was loaded. */
    fun words(): List<String> = synchronized(loaded) { loaded.toList() }

    /** [words], the most used first (spec ص۸: the hints sent to speech recognition). */
    fun wordsByUse(): List<String> = words().distinct().sortedByDescending { frequencies[it] ?: 0 }

    private fun recording(listener: BTreeDictionary.WordReadListener) = BTreeDictionary.WordReadListener { word, frequency ->
        loaded += word
        frequencies[word] = frequency
        listener.onWordRead(word, frequency)
    }

    override fun createAndroidUserDictionary(context: Context, locale: String) = object : AndroidUserDictionary(context, locale) {
        override fun readWordsFromActualStorage(listener: BTreeDictionary.WordReadListener) {
            loaded.clear()
            frequencies.clear()
            super.readWordsFromActualStorage(recording(listener))
        }
    }

    override fun createFallbackUserDictionary(context: Context, locale: String) = object : FallbackUserDictionary(context, locale) {
        override fun readWordsFromActualStorage(listener: BTreeDictionary.WordReadListener) {
            loaded.clear()
            frequencies.clear()
            super.readWordsFromActualStorage(recording(listener))
        }
    }
}

/** Rules for a personal word (kept apart from the screen so tests check them). */
object UserWords {
    /** The engine's frequency for words the person adds by hand (its own editor uses the same middle value). */
    const val FREQUENCY = 128

    /** One word: not empty, no spaces, at most 48 characters. */
    fun isValid(word: String) = word.isNotBlank() && word.none { it.isWhitespace() } && word.length <= 48

    fun sorted(words: List<String>) = words.distinct().sorted()

    /** Goes up each time the words page changes the dictionary: the voice hints read the words again (spec ص۸). */
    val version = java.util.concurrent.atomic.AtomicInteger()
}

/**
 * The personal dictionary's Persian, then English words, the most used first (spec ص۸). The engine learns a typed word
 * only outside private mode and no-learning fields (MirzaBackspaceTest D2, X3). Reads storage: call off the main thread.
 */
fun typedWords(context: Context): List<String> = listOf("fa", "en").flatMap { locale ->
    val dictionary = ListingUserDictionary(context, locale)
    try {
        dictionary.loadDictionary()
        dictionary.wordsByUse()
    } finally {
        dictionary.close()
    }
}

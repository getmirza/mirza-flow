package app.getmirza.keyboard.full

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.getmirza.keyboard.BuildConfig
import com.anysoftkeyboard.dictionaries.DictionaryAddOnAndBuilder
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

/**
 * Word lists of the added languages (Turkish, German, French, Russian, Azerbaijani) are not in the APK (owner, 13 Dec
 * 2026): the layout is, the dictionary is downloaded when the language is switched on in settings. Until it arrives
 * the person types with the layout alone; suggestions start when the file is there and its SHA-256 matched.
 *
 * Same building blocks as the content packs ([MirzaPackSync]): getmirza.ir's `packs/` folder and its address rules
 * ([MirzaPackPolicy.trusted]), no redirect, a hard size cap, SHA-256, WorkManager with back-off. What differs: the
 * download starts on a tap (any network, the files are about 1 MB), and the file is used as soon as it is checked,
 * because the engine reloads its dictionaries then (nothing is read before the keyboard asks for it).
 *
 * The table below is the keyboard's own copy of `addons/languages/dist/manifest.json` (`MirzaLanguageDictsTest`
 * keeps the two equal and the files in `dist/files` equal to both). To publish: `addons/languages/DEPLOYING_LANGUAGE_DICTS.md`.
 */
object MirzaLanguageDicts {
    /** One downloadable word list: the language's locale (what the engine asks for), its keyboard, and the file. */
    data class Entry(val locale: String, val keyboardId: String, val version: Int, val sizeBytes: Long, val sha256: String) {
        val fileName get() = "dict-$locale-$version.dict"
        val url get() = BASE + fileName
    }

    const val BASE = "https://getmirza.ir/app/keyboard-full/packs/"

    val ALL = listOf(
        Entry("tr", MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID, 1, 620083, "62f82dce899721549274d206614f91c48decea3c04131bd59a45e945c72745ba"),
        Entry("de", MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID, 1, 946941, "facd46d26b00c683ca6c9938fde36e54f4f57e59cb6508bea510412260689b53"),
        Entry("fr", MirzaFullKeyboardApp.FRENCH_KEYBOARD_ID, 1, 613193, "3d8556ba310e0f1222e18a7d901a7b5682924eae2d1d132184e96b75161dda69"),
        Entry("ru", MirzaFullKeyboardApp.RUSSIAN_KEYBOARD_ID, 1, 823842, "d098009059a5129a630f2cc3d1ad4130957d70bec9b71419ab75a0b6e40c5384"),
        Entry("az", MirzaFullKeyboardApp.AZERBAIJANI_KEYBOARD_ID, 1, 660099, "4a1fcaec5cbd89db1aa2a695fb9e8817d10e1fa1d873cce92829790c46d55d69"),
        Entry("ur", MirzaFullKeyboardApp.URDU_KEYBOARD_ID, 1, 476029, "4fd51c23957e5d0df1670bee6fb4767cc346fef792b69e6cfa0a94e99b1e6988"),
        Entry("ps", MirzaFullKeyboardApp.PASHTO_KEYBOARD_ID, 1, 409709, "54523846e955c3ba5fa08bb5a45728b698dbd1c9c2a9de85d6c62b65285083a5"),
        Entry("ckb", MirzaFullKeyboardApp.SORANI_KEYBOARD_ID, 1, 830524, "9cfa4a592b13e9f9dde6227a14d960f046ca6ea6ac7deba65c6ea318aee2b377"),
        Entry("es", MirzaFullKeyboardApp.SPANISH_KEYBOARD_ID, 1, 662376, "1dffb3ee99f7aef20a6e5762e804251211843645462bd03331c316065e6199a6"),
        Entry("it", MirzaFullKeyboardApp.ITALIAN_KEYBOARD_ID, 1, 646003, "cb89339803a5dfbe1f29f6ec41168a39967c44627dc378f5b8867c3f1026656f"),
        Entry("pt", MirzaFullKeyboardApp.PORTUGUESE_KEYBOARD_ID, 1, 667283, "49f9a5a36e2fdfc64664b9b2d3782059e7d57c5913b91d9368a100af5feebb12"),
        Entry("nl", MirzaFullKeyboardApp.DUTCH_KEYBOARD_ID, 1, 909390, "2c2b5dd5b63e1707625f1580454d9700719f4813adbe9f959f4b3b6625718725"),
        Entry("pl", MirzaFullKeyboardApp.POLISH_KEYBOARD_ID, 1, 597705, "a775a14a953ab36611c77e486efed330b32653863861e32823657ae00b76144a"),
        Entry("uk", MirzaFullKeyboardApp.UKRAINIAN_KEYBOARD_ID, 1, 864088, "f73131e4edb993b35a529563bf7ffe71a6f41803860802d85ab7a60da0c2f72f"),
        Entry("hi", MirzaFullKeyboardApp.HINDI_KEYBOARD_ID, 1, 758593, "49f44364f5ff51f55ba0315dc48eb8b5f3725fb26834c09713bd0cad56e945d5"),
        Entry("id", MirzaFullKeyboardApp.INDONESIAN_KEYBOARD_ID, 1, 680618, "a22c8e1551f5c6efbe47473571403e18b9e42d71610104b866f6f9f5b72b068c"),
        Entry("sv", MirzaFullKeyboardApp.SWEDISH_KEYBOARD_ID, 1, 821502, "40beb36a8c25834f11c8fcc227c3b7397d3dd919d9210e63bb67a5750136535f"),
        Entry("ro", MirzaFullKeyboardApp.ROMANIAN_KEYBOARD_ID, 1, 618862, "96590cb8b3c60c18056ad1835fa53f780c9da53f795cdd4c5b02ab175d6201be"),
        Entry("cs", MirzaFullKeyboardApp.CZECH_KEYBOARD_ID, 1, 559365, "2ae3e5328cd2e7ae6e1ac08d9d148702add3ef8439ef1442eeaf98df06af408e"),
        Entry("el", MirzaFullKeyboardApp.GREEK_KEYBOARD_ID, 1, 1100425, "f21925423602663ead3f7b658c057a1479da6c407f9a319c84b6b831622921f1"),
        Entry("he", MirzaFullKeyboardApp.HEBREW_KEYBOARD_ID, 1, 683374, "f61d8cda8fa57d4bfb9f7340d51ed5204d0337e2e3872802da57ea9d6a0d07ce"),
    )

    fun forKeyboard(keyboardId: String) = ALL.firstOrNull { it.keyboardId == keyboardId }
    fun forLocale(locale: String) = ALL.firstOrNull { it.locale == locale }

    enum class State { NONE, DOWNLOADING, READY, FAILED }

    /** How a download ended. [REJECTED]: the bytes arrived but are not the listed file (size or SHA-256). */
    enum class Outcome { OK, NETWORK, REJECTED }

    private const val PREFS = "mirza_language_dicts"
    private const val WORK = "language_dict_"
    private const val CODE = "locale"
    private const val MAX_ATTEMPTS = 4
    private const val FOLDER = "language-dicts"

    @Volatile private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).callTimeout(3, TimeUnit.MINUTES).build() }

    /** Replaced in tests so no WorkManager runs. */
    @androidx.annotation.VisibleForTesting @Volatile var scheduleWork: (Context, Entry) -> Unit = ::enqueue
    @androidx.annotation.VisibleForTesting @Volatile var cancelWork: (Context, Entry) -> Unit = { c, e -> WorkManager.getInstance(c).cancelUniqueWork(WORK + e.locale) }
    /** Debug builds and tests only: another address base (a test server) the download may use. */
    @androidx.annotation.VisibleForTesting @Volatile var testBase: String? = null
    @androidx.annotation.VisibleForTesting @Volatile var report: (Pair<String, Map<String, Any?>>) -> Unit = MirzaPacks::report

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun root(c: Context) = File(c.applicationContext.filesDir, FOLDER)
    private fun file(c: Context, e: Entry) = File(root(c), e.fileName)

    fun listen(l: () -> Unit) = listeners.add(l)
    fun unlisten(l: () -> Unit) = listeners.remove(l)
    private fun changed() = main.post { listeners.forEach { it() } }

    /** Hands the engine the checked files; called once from the application. */
    fun install(context: Context) {
        app = context.applicationContext
        DictionaryAddOnAndBuilder.sMirzaDownloadedFiles = DictionaryAddOnAndBuilder.DownloadedFiles { locale ->
            val c = app
            val e = forLocale(locale)
            if (c == null || e == null) null else readyFile(c, e)
        }
    }

    /** The file when it is there in the listed size (it was checked when it was written); else null. Never throws. */
    fun readyFile(context: Context, e: Entry): File? =
        runCatching { file(context, e).takeIf { it.isFile && it.length() == e.sizeBytes } }.getOrNull()

    fun state(context: Context, e: Entry): State = when {
        readyFile(context, e) != null -> State.READY
        prefs(context).getBoolean("queued.${e.locale}", false) -> State.DOWNLOADING
        prefs(context).getBoolean("failed.${e.locale}", false) -> State.FAILED
        else -> State.NONE
    }

    /** The language was switched on: ask for its word list. Typing never waits for it. */
    @Synchronized
    fun request(context: Context, e: Entry) {
        val c = context.applicationContext
        if (readyFile(c, e) != null) return
        prefs(c).edit().putBoolean("queued.${e.locale}", true).remove("failed.${e.locale}").commit()
        report("full_langdict_requested" to mapOf("language" to e.locale))
        scheduleWork(c, e)
        changed()
    }

    /** Switched off: the word list is dropped (the layout stays in the app). */
    @Synchronized
    fun release(context: Context, e: Entry) {
        val c = context.applicationContext
        cancelWork(c, e)
        prefs(c).edit().remove("queued.${e.locale}").remove("failed.${e.locale}").commit()
        runCatching { root(c).listFiles { f -> f.name.startsWith("dict-${e.locale}-") }?.forEach { it.delete() } }
        changed()
    }

    /** Languages that are on but have no word list yet and no request: asked again (an update, or a restart mid-way). */
    fun ensure(context: Context, enabledKeyboardIds: Collection<String>) {
        for (e in ALL) if (e.keyboardId in enabledKeyboardIds && state(context, e) == State.NONE) request(context, e)
    }

    /**
     * Fetches the entry's file into the app's files: at most listed-size + 1 bytes, no redirect, then size and
     * SHA-256 against the table; only a file that matches is moved into place (an older version's file goes). Never
     * throws; a file that does not match is deleted and never used.
     */
    fun download(context: Context, e: Entry, client: OkHttpClient = http): Outcome {
        val c = context.applicationContext
        val test = if (BuildConfig.DEBUG) testBase else null
        val url = test?.let { it + e.fileName } ?: e.url
        if (!MirzaPackPolicy.trusted(url, test?.trimEnd('/'))) return Outcome.REJECTED
        val dir = root(c)
        val tmp = File(dir, e.fileName + ".part")
        return try {
            dir.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                val body = res.body
                if (res.code != 200 || body == null) return Outcome.NETWORK
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(16 * 1024)
                    val input = body.byteStream()
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                        if (size > e.sizeBytes) break // longer than listed: refused below, the rest is never read
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                    out.fd.sync()
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            when {
                size < e.sizeBytes -> Outcome.NETWORK.also { tmp.delete() } // cut short: try again
                size > e.sizeBytes || sha != e.sha256 -> Outcome.REJECTED.also { tmp.delete() }
                !tmp.renameTo(file(c, e)) -> Outcome.NETWORK.also { tmp.delete() }
                else -> {
                    dir.listFiles { f -> f.name.startsWith("dict-${e.locale}-") && f.name != e.fileName }?.forEach { it.delete() }
                    Outcome.OK
                }
            }
        } catch (_: Exception) {
            runCatching { tmp.delete() }
            Outcome.NETWORK
        }
    }

    /** From the worker: the end of one try. True when the work is over (done, or given up). */
    internal fun finished(context: Context, e: Entry, outcome: Outcome, attempt: Int): Boolean {
        val c = context.applicationContext
        val over = outcome != Outcome.NETWORK || attempt + 1 >= MAX_ATTEMPTS
        if (outcome == Outcome.OK) {
            prefs(c).edit().remove("queued.${e.locale}").remove("failed.${e.locale}").commit()
            report("full_langdict_ready" to mapOf("language" to e.locale))
        } else if (over) {
            prefs(c).edit().remove("queued.${e.locale}").putBoolean("failed.${e.locale}", true).commit()
            report("full_langdict_failed" to mapOf("language" to e.locale, "reason" to if (outcome == Outcome.REJECTED) "rejected" else "network"))
        }
        if (over) changed()
        return over
    }

    private fun enqueue(context: Context, e: Entry) {
        val request = OneTimeWorkRequestBuilder<MirzaLanguageDictWorker>()
            .setInputData(workDataOf(CODE to e.locale))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK + e.locale, ExistingWorkPolicy.KEEP, request)
    }

    internal fun codeOf(w: Worker) = w.inputData.getString(CODE)
}

/** Downloads one language's word list in the background; survives leaving the screen and a restart of the app. */
class MirzaLanguageDictWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val e = MirzaLanguageDicts.codeOf(this)?.let(MirzaLanguageDicts::forLocale) ?: return Result.failure()
        val outcome = runCatching { MirzaLanguageDicts.download(applicationContext, e) }.getOrDefault(MirzaLanguageDicts.Outcome.NETWORK)
        return if (MirzaLanguageDicts.finished(applicationContext, e, outcome, runAttemptCount)) {
            if (outcome == MirzaLanguageDicts.Outcome.OK) Result.success() else Result.failure()
        } else Result.retry()
    }
}

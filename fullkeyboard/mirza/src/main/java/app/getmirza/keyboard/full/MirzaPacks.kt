package app.getmirza.keyboard.full

import android.app.Application
import android.content.Context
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
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.Monitoring
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The content packs on the phone (spec ر۱, keyboard/UPDATES.md section 7). Files: `<root>/<kind>/<version>-<sha>.pack`;
 * state: `<root>/state.properties`, written whole to a temporary file and renamed. Per kind: `active` (in use),
 * `previous` (the one before, kept for a rollback), `pending` (checked, used from the next keyboard open), `trial`
 * (the crash marker: switched to, not yet seen working), `refused` (never downloaded again).
 * A new process that finds a `trial` rolls that kind back ([startUp]). Plain files only: JVM tests drive it on disk.
 */
class MirzaPackStore(
    private val root: File,
    /** The pack's content can be read by its table's own reader (a wrong file with the right digest is refused). */
    private val validate: (MirzaPackKind, ByteArray) -> Boolean,
    private val report: (Pair<String, Map<String, Any?>>) -> Unit = {},
) {
    enum class Accept { OK, SIZE, SHA, CORRUPT }

    private val stateFile = File(root, "state.properties")
    private var state: Properties? = null
    private var started = false

    private fun st(): Properties = state ?: Properties().also { p ->
        runCatching { if (stateFile.isFile) stateFile.inputStream().use { p.load(it) } }
        state = p
    }

    private fun save() {
        root.mkdirs()
        val tmp = File(root, "state.tmp")
        FileOutputStream(tmp).use { st().store(it, null); it.fd.sync() }
        if (!tmp.renameTo(stateFile)) throw IOException("state rename")
    }

    private fun get(k: MirzaPackKind, what: String): String? = st().getProperty("${k.id}.$what")?.takeIf { it.isNotEmpty() }
    private fun set(k: MirzaPackKind, what: String, v: String?) {
        if (v == null) st().remove("${k.id}.$what") else st().setProperty("${k.id}.$what", v)
    }

    private fun version(ref: String?) = ref?.substringBefore(':')?.toIntOrNull() ?: 0
    private fun file(k: MirzaPackKind, ref: String) = File(File(root, k.id), "${ref.replace(':', '-')}.pack")

    /** Once per process, before any pack is read: a kind switched to and never seen working goes back. */
    @Synchronized
    fun startUp() {
        if (started) return
        started = true
        val trials = MirzaPackKind.entries.filter { get(it, TRIAL) != null }
        for (k in trials) rollBack(k, "crash")
    }

    /** Back to the previous pack (or the built-in copy); the tried one is refused for good. */
    private fun rollBack(k: MirzaPackKind, reason: String) {
        val bad = get(k, TRIAL) ?: get(k, ACTIVE) ?: return
        val previous = get(k, PREVIOUS)?.takeIf { it != bad }
        if (get(k, ACTIVE) == bad) set(k, ACTIVE, previous)
        set(k, PREVIOUS, null)
        set(k, TRIAL, null)
        refuse(k, bad)
        file(k, bad).delete()
        runCatching { save() }
        report(MirzaPackPolicy.event(MirzaPackPolicy.ROLLED_BACK, k, version(bad), reason))
    }

    private fun refuse(k: MirzaPackKind, ref: String) {
        val list = (refused(k) - ref + ref).takeLast(MirzaPackPolicy.REFUSED_KEEP)
        set(k, REFUSED, list.joinToString(","))
    }

    @Synchronized fun refused(k: MirzaPackKind): List<String> = get(k, REFUSED)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()

    /** The newest version of [k] on the phone: the built-in copy, the one in use, or the one waiting. */
    @Synchronized
    fun have(k: MirzaPackKind): Int = maxOf(k.builtin, version(get(k, ACTIVE)), version(get(k, PENDING)))

    /**
     * A downloaded pack, checked against its manifest entry and its reader, then kept for the next open. A pack with
     * the wrong size, digest or content is refused for good (a new version is news again).
     */
    @Synchronized
    fun accept(e: MirzaPackEntry, bytes: ByteArray): Accept {
        val verdict = when {
            bytes.size.toLong() != e.sizeBytes -> Accept.SIZE
            sha256(bytes) != e.sha256 -> Accept.SHA
            !runCatching { validate(e.kind, bytes) }.getOrDefault(false) -> Accept.CORRUPT
            else -> Accept.OK
        }
        if (verdict != Accept.OK) {
            refuse(e.kind, e.key)
            runCatching { save() }
            val reason = when (verdict) { Accept.SIZE -> "size_mismatch"; Accept.SHA -> "sha_mismatch"; else -> "corrupt" }
            report(MirzaPackPolicy.event(MirzaPackPolicy.FAILED, e.kind, e.version, reason))
            return verdict
        }
        val target = file(e.kind, e.key)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
        if (!tmp.renameTo(target)) throw IOException("pack rename")
        val old = get(e.kind, PENDING)
        set(e.kind, PENDING, e.key)
        save()
        if (old != null && old != e.key) file(e.kind, old).delete()
        report(MirzaPackPolicy.event(MirzaPackPolicy.READY, e.kind, e.version))
        return Accept.OK
    }

    /**
     * At keyboard open: every waiting pack becomes the one in use, the one before is kept, and the crash marker is set
     * (written before the tables are read). The kinds switched, whose tables are read again.
     */
    @Synchronized
    fun switchPending(): List<MirzaPackKind> {
        startUp()
        val switched = MirzaPackKind.entries.filter { get(it, PENDING) != null }
        if (switched.isEmpty()) return switched
        for (k in switched) {
            val next = get(k, PENDING)!!
            val active = get(k, ACTIVE)
            get(k, PREVIOUS)?.takeIf { it != active && it != next }?.let { file(k, it).delete() }
            set(k, PREVIOUS, active)
            set(k, ACTIVE, next)
            set(k, TRIAL, next)
            set(k, PENDING, null)
        }
        save()
        for (k in switched) report(MirzaPackPolicy.event(MirzaPackPolicy.SWITCHED, k, version(get(k, ACTIVE))))
        return switched
    }

    /** The keyboard came up and closed normally with the switched packs: they are the good ones now. */
    @Synchronized
    fun confirm() {
        val trials = MirzaPackKind.entries.filter { get(it, TRIAL) != null }
        if (trials.isEmpty()) return
        trials.forEach { set(it, TRIAL, null) }
        runCatching { save() }
    }

    @Synchronized fun hasTrial(): Boolean = MirzaPackKind.entries.any { get(it, TRIAL) != null }

    /** The pack in use for [k], checked against its digest, or null for the built-in copy. */
    @Synchronized
    fun read(k: MirzaPackKind): ByteArray? {
        startUp()
        repeat(2) {
            val ref = get(k, ACTIVE) ?: return null
            // An app update that ships a newer built-in copy wins over an older pack.
            if (version(ref) <= k.builtin) return null
            val bytes = runCatching { file(k, ref).readBytes() }.getOrNull()
            if (bytes != null && sha256(bytes) == ref.substringAfter(':')) return bytes
            set(k, TRIAL, ref)
            rollBack(k, "damaged")
        }
        return null
    }

    @get:Synchronized @set:Synchronized
    var lastTry: Long
        get() = st().getProperty(LAST_TRY)?.toLongOrNull() ?: 0
        set(v) { st().setProperty(LAST_TRY, v.toString()); runCatching { save() } }

    /** A pack that needs a newer app is reported once per build of it. */
    @Synchronized
    fun firstNeedsApp(e: MirzaPackEntry): Boolean {
        if (get(e.kind, NEEDS_APP) == e.key) return false
        set(e.kind, NEEDS_APP, e.key)
        runCatching { save() }
        return true
    }

    companion object {
        private const val ACTIVE = "active"
        private const val PREVIOUS = "previous"
        private const val PENDING = "pending"
        private const val TRIAL = "trial"
        private const val REFUSED = "refused"
        private const val NEEDS_APP = "needs_app"
        private const val LAST_TRY = "last_try"

        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}

/** The remote settings (spec ر۲): the last good document is kept on the phone; before any, the safe defaults. */
class MirzaRemoteSettings(private val file: File, private val report: (Pair<String, Map<String, Any?>>) -> Unit = {}) {
    @Volatile var current: MirzaPackPolicy.Settings = MirzaPackPolicy.Settings.DEFAULTS
        private set

    fun load() {
        current = runCatching { parse(file.readText()) }.getOrNull() ?: MirzaPackPolicy.Settings.DEFAULTS
    }

    /** A document from the site ([text] null: no answer). A good one is used and kept; a bad one changes nothing. */
    @Synchronized
    fun accept(text: String?): Boolean {
        val parsed = text?.let { runCatching { parse(it) }.getOrNull() }
        if (parsed == null) {
            if (text != null) report(MirzaPackPolicy.event(MirzaPackPolicy.SETTINGS_REJECTED, null, null))
            return false
        }
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(file)) throw IOException("settings rename")
        }
        current = parsed
        return true
    }

    private fun parse(text: String): MirzaPackPolicy.Settings? {
        val json = JSONObject(text)
        fun map(name: String): Map<String, Any?> = json.optJSONObject(name)?.let { o -> o.keys().asSequence().associateWith { o.get(it) } }.orEmpty()
        return MirzaPackPolicy.settings(json.optInt("format", 0), map("switches"), map("numbers"))
    }
}

/** Reads the manifest and settings from the site and downloads packs ([MirzaPackWorker], never on the key path). */
class MirzaPackSync(
    private val config: MirzaPackConfig,
    private val store: MirzaPackStore,
    http: OkHttpClient,
    private val running: Int,
    private val report: (Pair<String, Map<String, Any?>>) -> Unit,
    /** A pack needs a newer app: the app's own update look (U1; a store build's chip opens the store page). */
    private val onNeedsApp: () -> Unit,
) {
    /** No redirect is followed (as for the APK, U-2): the site serves its files itself. */
    private val docHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
    private val packHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(5, TimeUnit.MINUTES).build()

    /** The newest packs made ready for the next open; -1 when no manifest answered (offline: the phone keeps what it has). */
    fun syncPacks(): Int {
        var answered = false
        val entries = config.manifests.flatMap { (url, channel) ->
            val doc = fetch(docHttp, url, MirzaPackPolicy.MAX_DOC_BYTES.toLong(), longIsNull = true) ?: return@flatMap emptyList()
            answered = true
            runCatching { parse(String(doc, Charsets.UTF_8), channel) }.getOrDefault(emptyList())
        }
        if (!answered) return -1
        var ready = 0
        for (e in MirzaPackPolicy.newest(entries).values) {
            when (MirzaPackPolicy.decide(e, running, store.have(e.kind), store.refused(e.kind), config.debugOrigin)) {
                MirzaPackPolicy.Decision.DOWNLOAD -> {
                    // One byte more than listed: a longer answer is refused, a shorter one is tried again later.
                    val bytes = fetch(packHttp, e.url, e.sizeBytes, longIsNull = false) ?: continue
                    if (bytes.size < e.sizeBytes) continue
                    if (store.accept(e, bytes) == MirzaPackStore.Accept.OK) ready++
                }
                MirzaPackPolicy.Decision.NEEDS_APP -> if (store.firstNeedsApp(e)) {
                    report(MirzaPackPolicy.event(MirzaPackPolicy.SKIPPED, e.kind, e.version, "needs_app"))
                    onNeedsApp()
                }
                else -> Unit
            }
        }
        return ready
    }

    /** The first settings document that answers, as text, or null. */
    fun fetchSettings(): String? = config.settings.firstNotNullOfOrNull { url ->
        fetch(docHttp, url, MirzaPackPolicy.MAX_DOC_BYTES.toLong(), longIsNull = true)?.let { String(it, Charsets.UTF_8) }
    }

    private fun parse(text: String, channel: String): List<MirzaPackEntry> {
        val json = JSONObject(text)
        if (json.optInt("format", 0) != MirzaPackPolicy.FORMAT) return emptyList()
        val packs = json.optJSONArray("packs") ?: JSONArray()
        return (0 until packs.length()).mapNotNull { i ->
            val p = packs.optJSONObject(i) ?: return@mapNotNull null
            val kind = MirzaPackKind.of(p.optString("name")) ?: return@mapNotNull null
            MirzaPackEntry(
                kind, p.optInt("version", 0), p.optString("url"), p.optLong("size_bytes", 0),
                p.optString("sha256").trim().lowercase(), p.optInt("min_version_code", 0), channel,
            )
        }
    }

    /**
     * At most [max] bytes; an answer that is not 200 (a redirect too) is null. A longer one is null when [longIsNull],
     * else its first [max] + 1 bytes, so the size check refuses it.
     */
    private fun fetch(client: OkHttpClient, url: String, max: Long, longIsNull: Boolean): ByteArray? = runCatching {
        val sep = if ('?' in url) '&' else '?'
        // The minute in the address keeps a cache from handing back an old document.
        val target = if (url.endsWith(".json")) "$url${sep}t=${System.currentTimeMillis() / 60_000}" else url
        client.newCall(Request.Builder().url(target).build()).execute().use { res ->
            val body = res.body
            if (res.code != 200 || body == null) return@runCatching null
            if (longIsNull && body.contentLength() > max) return@runCatching null
            val source = body.source()
            val long = source.request(max + 1)
            when {
                long && longIsNull -> null
                long -> source.buffer.readByteArray(max + 1)
                else -> source.buffer.readByteArray()
            }
        }
    }.getOrNull()
}

/** The app's packs and remote settings: the readers' one way to their files, and the hooks of the keyboard. */
object MirzaPacks {
    @Volatile private var store: MirzaPackStore? = null
    @Volatile private var sync: MirzaPackSync? = null
    @Volatile var remote: MirzaRemoteSettings = MirzaRemoteSettings(File("/nonexistent/mirza-settings.json"))
        private set
    private var app: Context? = null
    private val io: Executor = Executors.newSingleThreadExecutor { Thread(it, "mirza-packs").apply { priority = Thread.MIN_PRIORITY } }

    private const val SETTINGS_WORK = "full_remote_settings"
    private const val PACKS_WORK = "full_packs"
    /** Debug builds only: a file holding a test folder's address (packs/manifest.json and settings.json under it). */
    const val TEST_URL_FILE = "packs_test_url"

    /** The tables this app reads again after a switch; the other kinds have no reader yet. */
    private val reload: Map<MirzaPackKind, (Context) -> Unit> = mapOf(
        MirzaPackKind.DICTIONARY to MirzaTypoFix::install,
        MirzaPackKind.HALF_SPACE to MirzaHalfSpace::install,
        MirzaPackKind.NEXT_WORDS to MirzaNextWords::install,
    )

    /**
     * The file a table reader opens: the pack in use when there is one and packs are on, else the app's built-in copy.
     * Before the first unlock the app's storage is closed, so the built-in copy ([start] reads the packs again).
     */
    fun open(context: Context, kind: MirzaPackKind): InputStream {
        val bytes = if (remote.current.switch("packs")) store?.let { s -> runCatching { s.read(kind) }.getOrNull() } else null
        return bytes?.let(::ByteArrayInputStream) ?: context.assets.open(kind.asset)
    }

    /** In the app's onCreate, before the tables are read; the packs only when the phone is unlocked. */
    fun init(application: Application) {
        app = application
        if (!DirectBoot.locked(application)) attach(application)
    }

    /** After the first unlock ([MirzaFullKeyboardApp]): the network side; tables read while locked are read again. */
    fun start(application: Application) {
        val attachedNow = store == null
        attach(application)
        val testUrl = if (BuildConfig.DEBUG) runCatching { File(application.filesDir, TEST_URL_FILE).takeIf { it.isFile }?.readText() }.getOrNull() else null
        val config = MirzaPackConfig.build(BuildConfig.DEBUG, BuildConfig.UPDATE_CHANNEL, testUrl)
        val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        sync = MirzaPackSync(config, store!!, http, BuildConfig.VERSION_CODE, ::report) { MirzaUpdates.instance?.maybeCheck() }
        // Read while the phone was locked: the built-in copies. Now the packs in use, if any.
        if (attachedNow) io.execute { reload.filterKeys { k -> runCatching { store?.read(k) != null }.getOrDefault(false) }.values.forEach { it(application) } }
    }

    private fun attach(context: Context) {
        if (store != null) return
        val root = File(context.filesDir, "packs")
        remote = MirzaRemoteSettings(File(root, "settings.json"), ::report).also { it.load() }
        store = MirzaPackStore(root, ::valid, ::report)
    }

    /** Keyboard open (not the key path: the work is on the packs thread). Waiting packs switch now; a look when due. */
    fun onKeyboardOpen() {
        val context = app ?: return
        val s = store ?: return
        io.execute {
            if (remote.current.switch("packs")) runCatching { s.switchPending() }.getOrNull()?.forEach { reload[it]?.invoke(context) }
            if (sync != null && MirzaPackPolicy.checkDue(System.currentTimeMillis(), s.lastTry, remote.current.number("check_hours"))) {
                s.lastTry = System.currentTimeMillis()
                enqueue(context)
            }
        }
    }

    /** Keyboard close: it came up with the switched packs, so they stay ([MirzaPackStore.confirm]). */
    fun onKeyboardClose() {
        val s = store ?: return
        io.execute { runCatching { s.confirm() } }
    }

    /** Packs only while the server's switch allows them. */
    fun syncPacks(sync: MirzaPackSync): Int = if (remote.current.switch("packs")) sync.syncPacks() else 0

    /** From [MirzaPackWorker]. */
    internal fun work(context: Context, packs: Boolean): Boolean {
        val s = sync ?: return true
        if (packs) return syncPacks(s) >= 0
        val before = remote.current.switch("packs")
        val text = s.fetchSettings() ?: return false
        if (remote.accept(text) && before != remote.current.switch("packs")) reloadAll(context)
        return true
    }

    private fun reloadAll(context: Context) = reload.forEach { (_, r) -> r(context) }

    private fun enqueue(context: Context) {
        val wm = WorkManager.getInstance(context)
        fun request(packs: Boolean, network: NetworkType) = OneTimeWorkRequestBuilder<MirzaPackWorker>()
            .setInputData(workDataOf(MirzaPackWorker.PACKS to packs))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        // Settings are a few hundred bytes: any network. Packs only on Wi-Fi (an unmetered network), spec ر۱.
        wm.enqueueUniqueWork(SETTINGS_WORK, ExistingWorkPolicy.KEEP, request(false, NetworkType.CONNECTED))
        if (remote.current.switch("packs")) wm.enqueueUniqueWork(PACKS_WORK, ExistingWorkPolicy.KEEP, request(true, NetworkType.UNMETERED))
    }

    /** The table's own reader accepts it: strict UTF-8, and for the wired tables at least one entry. */
    fun valid(kind: MirzaPackKind, bytes: ByteArray): Boolean {
        val text = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return false
        if (text.isBlank()) return false
        return when (kind) {
            MirzaPackKind.DICTIONARY -> PersianLexicon.parse(text).size > 0
            MirzaPackKind.HALF_SPACE -> MirzaHalfSpace.parse(text).isNotEmpty()
            MirzaPackKind.NEXT_WORDS -> MirzaNextWords.parse(text).isNotEmpty()
            MirzaPackKind.EMOJI -> MirzaEmoji.parse(text).isNotEmpty()
            else -> true
        }
    }

    /** A usage event: no event in private mode (spec ا۱), never the pack's content. */
    fun report(event: Pair<String, Map<String, Any?>>) {
        if (!MirzaUpdates.keyboardPrivate) Monitoring.event(event.first, event.second)
    }

    internal fun useForTests(context: Context, s: MirzaPackStore) {
        app = context
        store = s
        remote = MirzaRemoteSettings(File(context.filesDir, "packs-test/settings.json"), ::report)
    }

    internal fun resetForTests() {
        store = null
        sync = null
        app = null
        remote = MirzaRemoteSettings(File("/nonexistent/mirza-settings.json"))
    }
}

/** Downloads the settings (any network) or the packs (Wi-Fi only) in the background; goes on after the keyboard closes. */
class MirzaPackWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val ok = runCatching { MirzaPacks.work(applicationContext, inputData.getBoolean(PACKS, false)) }.getOrDefault(false)
        return when {
            ok -> Result.success()
            runAttemptCount < 3 -> Result.retry()
            else -> Result.success()
        }
    }

    companion object { const val PACKS = "packs" }
}

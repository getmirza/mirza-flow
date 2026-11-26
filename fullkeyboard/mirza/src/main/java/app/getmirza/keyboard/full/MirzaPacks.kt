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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The content packs on the phone (spec ر۱, keyboard/UPDATES.md section 7). Files: `<root>/<kind>/<version>-<sha>.pack`;
 * state: `<root>/state.properties`, written whole to a temporary file and renamed, always before a file is deleted.
 * Per kind: `active` (in use), `previous` (the last confirmed one, kept for a rollback), `pending` (checked, used from
 * the next keyboard open), `trial` (the crash marker: switched to, not yet confirmed), `tries` (starts with the trial
 * and no healthy session), `refused` (never downloaded again). `gen` counts the switches: only the generation that
 * was switched to can be confirmed ([confirm]). A new process that finds a `trial` asks [exitSince] how the last one
 * ended ([startUp]). Plain files only: JVM tests drive it on disk.
 */
class MirzaPackStore(
    private val root: File,
    /** The pack's content can be read by its table's own reader (a wrong file with the right digest is refused). */
    private val validate: (MirzaPackKind, ByteArray) -> Boolean,
    private val report: (Pair<String, Map<String, Any?>>) -> Unit = {},
    /** How the app's process ended since the given time: Android 11+ knows a crash (ApplicationExitInfo). */
    private val exitSince: (Long) -> Exit = { Exit.UNKNOWN },
) {
    enum class Accept { OK, SIZE, SHA, CORRUPT }

    /** [CRASH]: a crash or a freeze; [OTHER]: ended otherwise (force stop, low memory); [UNKNOWN]: Android does not say. */
    enum class Exit { CRASH, OTHER, UNKNOWN }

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

    /** Saves the state, then deletes [files] (a process killed in between leaves only an unreferenced file: [sweep]). */
    private fun commit(files: List<File> = emptyList()) {
        save()
        files.forEach { it.delete() }
    }

    private fun get(k: MirzaPackKind, what: String): String? = st().getProperty("${k.id}.$what")?.takeIf { it.isNotEmpty() }
    private fun set(k: MirzaPackKind, what: String, v: String?) {
        if (v == null) st().remove("${k.id}.$what") else st().setProperty("${k.id}.$what", v)
    }

    private fun version(ref: String?) = ref?.substringBefore(':')?.toIntOrNull() ?: 0
    private fun file(k: MirzaPackKind, ref: String) = File(File(root, k.id), "${ref.replace(':', '-')}.pack")

    /** The switch generation in use; [confirm] takes it back. */
    @get:Synchronized
    val generation: Long get() = st().getProperty(GEN)?.toLongOrNull() ?: 0

    /**
     * Once per process, before any pack is read. A kind switched to and never confirmed: a crash rolls it back; any
     * other end is tried again, at most [MirzaPackPolicy.MAX_TRIAL_STARTS] starts. Files no state names are deleted.
     */
    @Synchronized
    fun startUp() {
        if (started) return
        started = true
        val trials = MirzaPackKind.entries.filter { get(it, TRIAL) != null }
        if (trials.isNotEmpty()) {
            val exit = runCatching { exitSince(st().getProperty(TRIAL_AT)?.toLongOrNull() ?: 0) }.getOrDefault(Exit.UNKNOWN)
            for (k in trials) {
                val tries = (get(k, TRIES)?.toIntOrNull() ?: 0) + 1
                when {
                    exit == Exit.CRASH -> rollBack(k, "crash")
                    tries >= MirzaPackPolicy.MAX_TRIAL_STARTS -> rollBack(k, "unconfirmed")
                    else -> set(k, TRIES, tries.toString())
                }
            }
            runCatching { save() }
        }
        sweep()
    }

    /** Pack files and temporary files no state names (a process killed between a write and its state). */
    private fun sweep() {
        for (k in MirzaPackKind.entries) {
            val keep = listOf(ACTIVE, PREVIOUS, PENDING, TRIAL).mapNotNull { get(k, it) }.map { file(k, it).name }.toSet()
            File(root, k.id).listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
        }
        File(root, "state.tmp").delete()
    }

    /** Back to the previous (confirmed) pack, or the built-in copy; the bad one is refused for good. */
    private fun rollBack(k: MirzaPackKind, reason: String) {
        val bad = get(k, TRIAL) ?: get(k, ACTIVE) ?: return
        drop(k, bad)
        runCatching { commit(listOf(file(k, bad))) }
        report(MirzaPackPolicy.event(MirzaPackPolicy.ROLLED_BACK, k, version(bad), reason))
    }

    private fun drop(k: MirzaPackKind, bad: String) {
        val previous = get(k, PREVIOUS)?.takeIf { it != bad }
        if (get(k, ACTIVE) == bad) set(k, ACTIVE, previous)
        if (get(k, ACTIVE) == previous) set(k, PREVIOUS, null)
        if (get(k, PENDING) == bad) set(k, PENDING, null)
        set(k, TRIAL, null)
        set(k, TRIES, null)
        refuse(k, bad)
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
     * The site took packs back (review 1, finding 4): every pack of [k] newer than [listed] (the newest version the
     * manifest names, 0 for none) is refused and dropped, and the confirmed one before it, or the built-in copy, comes
     * back. True when the pack in use changed (its table is read again).
     */
    @Synchronized
    fun revokeAbove(k: MirzaPackKind, listed: Int): Boolean {
        startUp()
        val active = get(k, ACTIVE)
        val gone = listOfNotNull(get(k, PENDING), get(k, ACTIVE), get(k, PREVIOUS)).distinct().filter { version(it) > listed }
        if (gone.isEmpty()) return false
        for (ref in gone) {
            if (get(k, PREVIOUS) == ref) set(k, PREVIOUS, null)
            if (get(k, ACTIVE) == ref) { set(k, TRIAL, ref); drop(k, ref) } else if (get(k, PENDING) == ref) { set(k, PENDING, null); refuse(k, ref) }
        }
        runCatching { commit(gone.map { file(k, it) }) }
        for (ref in gone) report(MirzaPackPolicy.event(MirzaPackPolicy.ROLLED_BACK, k, version(ref), "revoked"))
        return get(k, ACTIVE) != active
    }

    /**
     * A downloaded pack, checked against its manifest entry and its reader, then kept for the next open. A pack with
     * the wrong size, digest or content is refused for good (a new version is news again).
     */
    @Synchronized
    fun accept(e: MirzaPackEntry, bytes: ByteArray): Accept {
        startUp()
        val verdict = when {
            !e.kind.readable || bytes.size.toLong() != e.sizeBytes -> Accept.SIZE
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
        commit(listOfNotNull(old?.takeIf { it != e.key }?.let { file(e.kind, it) }))
        report(MirzaPackPolicy.event(MirzaPackPolicy.READY, e.kind, e.version))
        return Accept.OK
    }

    /**
     * At keyboard open: every waiting pack becomes the one in use and the crash marker is set (written before the
     * tables are read). The rollback target stays the last confirmed pack: a pack switched to and not yet confirmed is
     * replaced, never kept as the one to go back to. The kinds switched, whose tables are read again.
     */
    @Synchronized
    fun switchPending(): List<MirzaPackKind> {
        startUp()
        val switched = MirzaPackKind.entries.filter { get(it, PENDING) != null }
        if (switched.isEmpty()) return switched
        val delete = ArrayList<File>()
        for (k in switched) {
            val next = get(k, PENDING)!!
            val active = get(k, ACTIVE)
            val confirmed = if (get(k, TRIAL) == null) active else get(k, PREVIOUS)
            listOfNotNull(get(k, PREVIOUS), active).distinct().filter { it != confirmed && it != next }.forEach { delete += file(k, it) }
            set(k, PREVIOUS, confirmed)
            set(k, ACTIVE, next)
            set(k, TRIAL, next)
            set(k, TRIES, null)
            set(k, PENDING, null)
        }
        st().setProperty(GEN, (generation + 1).toString())
        st().setProperty(TRIAL_AT, System.currentTimeMillis().toString())
        commit(delete)
        for (k in switched) report(MirzaPackPolicy.event(MirzaPackPolicy.SWITCHED, k, version(get(k, ACTIVE))))
        return switched
    }

    /**
     * The switch [gen] loaded its tables and a keyboard session closed normally after that: its packs are the good ones
     * now. A later switch's generation is not confirmed by an earlier one's session.
     */
    @Synchronized
    fun confirm(gen: Long = generation) {
        if (gen != generation) return
        val trials = MirzaPackKind.entries.filter { get(it, TRIAL) != null }
        if (trials.isEmpty()) return
        trials.forEach { set(it, TRIAL, null); set(it, TRIES, null) }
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
        private const val TRIES = "tries"
        private const val REFUSED = "refused"
        private const val NEEDS_APP = "needs_app"
        private const val LAST_TRY = "last_try"
        private const val GEN = "gen"
        private const val TRIAL_AT = "trial_at"

        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}

/** The remote settings (spec ر۲): the last good document is kept on the phone; before any, the safe defaults. */
class MirzaRemoteSettings(private val file: File, private val report: (Pair<String, Map<String, Any?>>) -> Unit = {}) {
    @Volatile var current: MirzaPackPolicy.Settings = MirzaPackPolicy.Settings.DEFAULTS
        private set
    /** When [current] came from the site (0: never); a pause it holds ends by itself ([MirzaPackPolicy.updateLookPaused]). */
    @Volatile var receivedAt: Long = 0
        private set

    /** At app start: a file of at most [MirzaPackPolicy.MAX_DOC_BYTES] (only accepted documents are written). */
    fun load() {
        val good = runCatching { file.takeIf { it.length() in 1..MirzaPackPolicy.MAX_DOC_BYTES.toLong() }?.let { parse(it.readText()) } }.getOrNull()
        current = good ?: MirzaPackPolicy.Settings.DEFAULTS
        receivedAt = if (good != null) file.lastModified() else 0
    }

    /** The server's pause of the background update look holds now. */
    fun updateLookPaused(now: Long = System.currentTimeMillis()): Boolean =
        MirzaPackPolicy.updateLookPaused(current.switch("update_check"), receivedAt, now)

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
        receivedAt = System.currentTimeMillis()
        return true
    }

    /** A present "switches" or "numbers" that is not an object refuses the document (review 1, finding 6). */
    private fun parse(text: String): MirzaPackPolicy.Settings? {
        val json = JSONObject(text)
        fun map(name: String): Map<String, Any?>? {
            if (!json.has(name)) return emptyMap()
            val o = json.opt(name) as? JSONObject ?: return null
            return o.keys().asSequence().associateWith { o.get(it) }
        }
        return MirzaPackPolicy.settings(json.optInt("format", 0), map("switches") ?: return null, map("numbers") ?: return null)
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
    /** The site took back the pack in use of these kinds ([MirzaPackStore.revokeAbove]): their tables are read again. */
    private val onRevoked: (List<MirzaPackKind>) -> Unit = {},
) {
    /** No redirect is followed (as for the APK, U-2): the site serves its files itself. */
    private val docHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
    private val packHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(5, TimeUnit.MINUTES).build()

    /** The newest packs made ready for the next open; -1 when no manifest answered (offline: the phone keeps what it has). */
    fun syncPacks(): Int {
        var answered = 0
        val entries = config.manifests.flatMap { (url, channel) ->
            val doc = fetch(docHttp, url, MirzaPackPolicy.MAX_DOC_BYTES.toLong(), longIsNull = true) ?: return@flatMap emptyList()
            runCatching { parse(String(doc, Charsets.UTF_8), channel) }.getOrNull()?.also { answered++ }.orEmpty()
        }
        if (answered == 0) return -1
        // Every manifest answered with a good document: a pack it no longer lists (or lists lower) is taken back.
        if (answered == config.manifests.size) {
            val newest = MirzaPackPolicy.newest(entries)
            val revoked = MirzaPackKind.entries.filter { it.readable && store.revokeAbove(it, newest[it]?.version ?: 0) }
            if (revoked.isNotEmpty()) onRevoked(revoked)
        }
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

    /**
     * The settings documents in order until [accept] takes one (review 1, finding 6: a bad beta document does not hide
     * a good public one). Null when none answered, false when all that answered were refused.
     */
    fun fetchSettings(accept: (String) -> Boolean): Boolean? {
        var answered = false
        for (url in config.settings) {
            val text = fetch(docHttp, url, MirzaPackPolicy.MAX_DOC_BYTES.toLong(), longIsNull = true)?.let { String(it, Charsets.UTF_8) } ?: continue
            answered = true
            if (accept(text)) return true
        }
        return if (answered) false else null
    }

    /** One manifest's entries, or null when it is not a good document (then nothing is taken back). */
    private fun parse(text: String, channel: String): List<MirzaPackEntry>? {
        val json = JSONObject(text)
        if (json.optInt("format", 0) != MirzaPackPolicy.FORMAT) return null
        val packs = json.opt("packs") as? JSONArray ?: return null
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

/**
 * The app's packs and remote settings: the readers' one way to their files, and the hooks of the keyboard.
 * Switches, settings changes, revokes and the reloads they cause run one at a time on the packs thread ([io], review 1,
 * finding 4). A table loader takes a load number first ([beginLoad]) and publishes its table only while that number
 * is still the newest for its kind ([publish]): a slow load of a pack switched off never lands after the built-in one.
 */
object MirzaPacks {
    @Volatile private var store: MirzaPackStore? = null
    @Volatile private var sync: MirzaPackSync? = null
    @Volatile var remote: MirzaRemoteSettings = MirzaRemoteSettings(File("/nonexistent/mirza-settings.json"))
        private set
    private var app: Context? = null
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-packs").apply { priority = Thread.MIN_PRIORITY } }

    private val lock = Any()
    /** Per kind, the newest load number handed out. */
    private val loads = HashMap<MirzaPackKind, Int>()
    /** The switch generation waiting for its tables, and the kinds of it still loading (packs thread only). */
    private var trialGen = -1L
    private val trialLoading = HashSet<MirzaPackKind>()

    private const val SETTINGS_WORK = "full_remote_settings"
    private const val PACKS_WORK = "full_packs"
    /** Debug builds only: a file holding a test folder's address (packs/manifest.json and settings.json under it). */
    const val TEST_URL_FILE = "packs_test_url"

    /** The tables this app reads again after a switch; the other kinds have no reader yet. */
    private val builtinReload: Map<MirzaPackKind, (Context) -> Unit> = mapOf(
        MirzaPackKind.DICTIONARY to MirzaTypoFix::install,
        MirzaPackKind.HALF_SPACE to MirzaHalfSpace::install,
        MirzaPackKind.NEXT_WORDS to MirzaNextWords::install,
    )
    private var reload: Map<MirzaPackKind, (Context) -> Unit> = builtinReload

    /**
     * The file a table reader opens: the pack in use when there is one and packs are on, else the app's built-in copy.
     * Before the first unlock the app's storage is closed, so the built-in copy ([start] reads the packs again).
     */
    fun open(context: Context, kind: MirzaPackKind): InputStream {
        val bytes = if (remote.current.switch("packs")) store?.let { s -> runCatching { s.read(kind) }.getOrNull() } else null
        return bytes?.let(::ByteArrayInputStream) ?: context.assets.open(kind.asset)
    }

    /** A table loader starts: its number for [publish]. Called before the load reads its file. */
    fun beginLoad(kind: MirzaPackKind): Int = synchronized(lock) { (loads.getOrElse(kind) { 0 } + 1).also { loads[kind] = it } }

    /**
     * A table loader is done: [put] runs (and true is returned) only when no newer load of [kind] began since [load].
     * [ok] false: the table could not be read, so the switch that asked for it is not confirmed.
     */
    fun publish(kind: MirzaPackKind, load: Int, ok: Boolean = true, put: () -> Unit): Boolean {
        val current = synchronized(lock) {
            if (loads.getOrElse(kind) { 0 } != load) return@synchronized false
            if (ok) put()
            true
        }
        if (current && ok) io.execute { trialLoading -= kind }
        return current && ok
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
        sync = MirzaPackSync(config, store!!, http, BuildConfig.VERSION_CODE, ::report, { MirzaUpdates.instance?.maybeCheck() }) { kinds ->
            io.execute { kinds.forEach { reload[it]?.invoke(application) } }
        }
        // Read while the phone was locked: the built-in copies. Now the packs in use, if any.
        if (attachedNow) io.execute { reload.filterKeys { k -> runCatching { store?.read(k) != null }.getOrDefault(false) }.values.forEach { it(application) } }
    }

    private fun attach(context: Context) {
        if (store != null) return
        val root = File(context.filesDir, "packs")
        // At most 64 KB (MirzaRemoteSettings.load); the tables are read after it on their own threads.
        remote = MirzaRemoteSettings(File(root, "settings.json"), ::report).also { it.load() }
        store = MirzaPackStore(root, ::valid, ::report) { since -> exitSince(context, since) }
    }

    /** Android 11+: did the app's process crash or freeze since [since]? Older Android does not say. */
    private fun exitSince(context: Context, since: Long): MirzaPackStore.Exit {
        if (android.os.Build.VERSION.SDK_INT < 30) return MirzaPackStore.Exit.UNKNOWN
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return MirzaPackStore.Exit.UNKNOWN
        val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 8).filter { it.timestamp >= since }
        if (exits.isEmpty()) return MirzaPackStore.Exit.UNKNOWN
        val crash = setOf(
            android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
            android.app.ApplicationExitInfo.REASON_ANR, android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        )
        return if (exits.any { it.reason in crash }) MirzaPackStore.Exit.CRASH else MirzaPackStore.Exit.OTHER
    }

    /** Keyboard open (not the key path: the work is on the packs thread). Waiting packs switch now; a look when due. */
    fun onKeyboardOpen() {
        val context = app ?: return
        val s = store ?: return
        io.execute {
            if (remote.current.switch("packs")) {
                val switched = runCatching { s.switchPending() }.getOrNull().orEmpty()
                if (switched.isNotEmpty()) {
                    trialGen = s.generation
                    trialLoading.clear()
                    switched.filter { it in reload }.forEach { trialLoading += it; reload[it]!!.invoke(context) }
                }
            }
            if (sync != null && MirzaPackPolicy.checkDue(System.currentTimeMillis(), s.lastTry, remote.current.number("check_hours"))) {
                s.lastTry = System.currentTimeMillis()
                enqueue(context)
            }
        }
    }

    /**
     * Keyboard close: a session that closes normally after the switched tables loaded confirms that switch
     * ([MirzaPackStore.confirm]); a close while they still load confirms nothing (review 1, finding 2).
     */
    fun onKeyboardClose() {
        val s = store ?: return
        io.execute { if (trialGen >= 0 && trialLoading.isEmpty()) { runCatching { s.confirm(trialGen) }; trialGen = -1 } }
    }

    /** Packs only while the server's switch allows them. */
    fun syncPacks(sync: MirzaPackSync): Int = if (remote.current.switch("packs")) sync.syncPacks() else 0

    /** From [MirzaPackWorker]: the download on the worker's thread, the settings change on the packs thread. */
    internal fun work(context: Context, packs: Boolean): Boolean {
        val s = sync ?: return true
        if (packs) return syncPacks(s) >= 0
        return s.fetchSettings { text -> io.submit<Boolean> { applySettings(context, text) }.get() } != null
    }

    /** A settings document, on the packs thread: a change of the packs switch reads every table again. */
    internal fun applySettings(context: Context, text: String): Boolean {
        val before = remote.current.switch("packs")
        val ok = remote.accept(text)
        if (ok && before != remote.current.switch("packs")) reload.values.forEach { it(context) }
        return ok
    }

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

    /**
     * The table's own reader accepts it: strict UTF-8, the kind's limits and line rules ([MirzaPackPolicy.fits]),
     * then the reader itself finds at least one entry. Only kinds with a reader today.
     */
    fun valid(kind: MirzaPackKind, bytes: ByteArray): Boolean {
        if (!kind.readable || bytes.size > kind.maxBytes) return false
        val text = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return false
        if (!MirzaPackPolicy.fits(kind, text)) return false
        return when (kind) {
            MirzaPackKind.DICTIONARY -> PersianLexicon.parse(text).size > 0
            MirzaPackKind.HALF_SPACE -> MirzaHalfSpace.parse(text).isNotEmpty()
            MirzaPackKind.NEXT_WORDS -> MirzaNextWords.parse(text).isNotEmpty()
            else -> false
        }
    }

    /** A usage event: no event in private mode (spec ا۱), never the pack's content. */
    fun report(event: Pair<String, Map<String, Any?>>) {
        if (!MirzaUpdates.keyboardPrivate) Monitoring.event(event.first, event.second)
    }

    /** Waits until the packs thread did everything queued before (tests). */
    internal fun drainForTests() = io.submit {}.get(20, TimeUnit.SECONDS)

    internal fun useForTests(context: Context, s: MirzaPackStore, tables: Map<MirzaPackKind, (Context) -> Unit>? = null) {
        app = context
        store = s
        remote = MirzaRemoteSettings(File(context.filesDir, "packs-test/settings.json"), ::report)
        if (tables != null) reload = tables
    }

    internal fun resetForTests() {
        drainForTests()
        store = null
        sync = null
        app = null
        reload = builtinReload
        trialGen = -1
        trialLoading.clear()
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

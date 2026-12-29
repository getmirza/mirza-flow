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
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.RemoteWords
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The content packs and the remote settings on the phone (spec ر۱, ر۲; keyboard/UPDATES.md sections 7 and 8).
 *
 * A pack is used only from the app's next start: the tables are read once per process, so nothing is switched while
 * the keyboard runs ([boot]). Files: `<root>/<kind>/<version>-<sha>.pack`. State: the one file
 * `<root>/state.properties`, written whole (temporary file, fsync, rename); a file is deleted only after the state
 * that no longer names it was written, and when the state cannot be read nothing is changed or deleted.
 *
 * Per kind: `pending` (checked, used from the next start), `active` (the one the next start reads), `confirmed` (the
 * last one a start came up with: the way back), `attempts` (starts with an `active` that is not `confirmed` yet),
 * `refused` (never downloaded again). Every change runs on the one packs thread. Plain files only: JVM tests drive
 * it on disk.
 *
 * Every document from the site is signed ([MirzaRemoteDoc]) and opened here, so nothing unsigned reaches the state:
 * `serial.<document>` (only a higher one is taken), `setting.<key>` and `text.<key>.fa|en` (the last good settings),
 * `variant` (the install's A/B group in them), `kill` (switches the kill list holds off), `trial` (starts with
 * settings no start confirmed yet) and `good.*` (the settings before them: the way back).
 */
class MirzaPackStore(
    private val root: File,
    /** The pack's content can be read by its table's own reader, within the kind's limits. */
    private val validate: (MirzaPackKind, ByteArray) -> Boolean,
    private val report: (Pair<String, Map<String, Any?>>) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * Kinds whose pack this process read and must stop using now (PR #79 review 3): the packs switch went off, or the
     * site took the pack back. One way: the built-in copy is read in its place until the app's next start.
     */
    private val onOff: (Set<MirzaPackKind>) -> Unit = {},
    /** The keys whose signature a document from the site must carry. */
    private val keys: List<String> = MirzaRemoteDoc.KEYS,
    /** The phone a document is opened for (its app version, language, plan and rollout share). */
    private val who: () -> MirzaRemoteDoc.Who = { MirzaRemoteDoc.Who("", 0, "fa", false) },
    /** The settings and the server's texts as they are now, at the first read of the state and after every change. */
    private val onSettings: (MirzaPackPolicy.Settings, Map<String, Pair<String, String>>, Map<String, String>) -> Unit = { _, _, _ -> },
) {
    /** [SKIPPED]: checked, but not kept (the state could not be read or written, or the pack is no longer wanted). */
    enum class Accept { OK, SIZE, SHA, CORRUPT, SKIPPED }

    /** What this process reads, fixed at its start: per kind the pack in use; [trial]: the ones not confirmed yet. */
    class Boot(val active: Map<MirzaPackKind, String>, val trial: Set<MirzaPackKind>)

    private val io = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { Thread(it, "mirza-packs").apply { isDaemon = true } }
        .apply { allowCoreThreadTimeOut(true) }
    private val onIo = ThreadLocal<Boolean>()

    /** On the packs thread, one at a time; the caller waits (never the keyboard's thread: [post]). */
    private fun <T> run(block: () -> T): T = if (onIo.get() == true) block() else io.submit(Callable { onIo.set(true); block() }).get()

    /** On the packs thread, without waiting. */
    fun post(block: () -> Unit) = io.execute { onIo.set(true); runCatching(block) }

    private val stateFile = File(root, "state.properties")
    /** The state as it is on disk; null before the first read and while it cannot be read. */
    private var state: Properties? = null
    private var boot: Boot? = null
    /** Trial packs of this process that are not confirmed yet, the ones whose table loaded, and the first input view. */
    private val unconfirmed = HashMap<MirzaPackKind, String>()
    private val loaded = HashSet<MirzaPackKind>()
    private var shown = false
    /** Kinds whose pack of this start is no longer read in this process. */
    private val off = HashSet<MirzaPackKind>()

    /** The pack this process reads for [k] now; the first call is the start ([boot]). Not on the main thread. */
    fun inUse(k: MirzaPackKind): String? = run { boot().active[k]?.takeIf { k !in off } }

    private fun switchOff(kinds: Collection<MirzaPackKind>, tell: Boolean = true) {
        val now = kinds.filter { boot?.active?.containsKey(it) == true && off.add(it) }.toSet()
        unconfirmed.keys.removeAll(now)
        if (tell && now.isNotEmpty()) onOff(now)
    }

    /** The remote settings: the last good document, or the safe defaults. */
    @Volatile var settings: MirzaPackPolicy.Settings = MirzaPackPolicy.Settings.DEFAULTS
        private set
    /** When the first document that pauses the update look came (0: no pause). */
    @Volatile private var pauseSince = 0L
    /** What the usage report says of the remote settings: their serial and A/B group, never their content. */
    @Volatile var remote: Map<String, Any?> = emptyMap()
        private set
    /** The serial of the settings this start counted as a trial ([guardSettings]); null: nothing to confirm ([settled]). */
    private var trialSerial: String? = null
    /** The state was looked at ([boot]): [settings] are what the phone has. */
    @Volatile var booted = false
        private set

    private fun state(): Properties? = state ?: runCatching {
        Properties().also { p -> if (stateFile.exists()) stateFile.reader(Charsets.UTF_8).use(p::load) }
    }.getOrNull()?.also { state = it; view(it) }

    private fun view(p: Properties) {
        val switches = HashMap<String, Any?>()
        val numbers = HashMap<String, Any?>()
        for (s in MirzaPackPolicy.SETTINGS) {
            val v = p.getProperty(SETTING + s.key) ?: continue
            if (s is MirzaPackPolicy.Setting.Switch) switches[s.key] = v.toBooleanStrictOrNull() else numbers[s.key] = v.toIntOrNull()
        }
        val read = MirzaPackPolicy.settings(MirzaPackPolicy.FORMAT, switches, numbers) ?: MirzaPackPolicy.Settings.DEFAULTS
        // The kill list stands above every settings document: a switch it names is off.
        // Every name the list has is kept; the ones this version knows are the ones that count (an app update that
        // brings a feature finds its switch already off).
        val killed = killed(p)
        settings = MirzaPackPolicy.Settings(read.values + MirzaPackPolicy.SETTINGS.filter { it is MirzaPackPolicy.Setting.Switch && it.key in killed }.associate { it.key to false })
        pauseSince = p.getProperty(PAUSE_SINCE)?.toLongOrNull() ?: 0
        val texts = MirzaPackPolicy.texts(RemoteFlags.TEXTS.associateWith { p.getProperty("$TEXT$it.fa") to p.getProperty("$TEXT$it.en") })
        remote = mapOf(
            "remote_serial" to (p.getProperty(SERIAL + MirzaRemoteDoc.SETTINGS)?.toLongOrNull() ?: 0L),
            "remote_variant" to p.getProperty(VARIANT).orEmpty(),
            "remote_reverted" to (p.getProperty(REVERTED) != null),
        )
        val words = p.getProperty(WORDS)?.let { runCatching { JSONObject(it).let { o -> RemoteWords.good(o.keys().asSequence().associateWith(o::opt)) } }.getOrNull() }.orEmpty()
        onSettings(settings, texts, words)
    }

    private fun killed(p: Properties): Set<String> = p.getProperty(KILL).orEmpty().split(',').filter { it.isNotEmpty() }.toSet()

    /** The state is read from the disk, so the settings are the phone's before the first input; no start is counted. */
    fun load() = run { state() != null }

    /**
     * One change of the state: [change] edits a copy and names the files the new state no longer needs. The copy is
     * written whole; only then is it the state and are those files deleted. False (and nothing changed) when the state
     * cannot be read or written.
     */
    private fun change(change: (Properties) -> List<File>): Boolean {
        val current = state() ?: return false
        val next = current.clone() as Properties
        val delete = change(next)
        if (next == current) return true
        val written = runCatching {
            root.mkdirs()
            val tmp = File(root, STATE_TMP)
            FileOutputStream(tmp).use { out ->
                val writer = out.writer(Charsets.UTF_8)
                next.store(writer, null)
                writer.flush()
                out.fd.sync()
            }
            if (!tmp.renameTo(stateFile)) throw IOException("state rename")
        }.isSuccess
        if (!written) return false
        state = next
        view(next)
        delete.forEach { it.delete() }
        return true
    }

    private fun Properties.ref(k: MirzaPackKind, what: String): String? = getProperty("${k.id}.$what")?.takeIf { it.isNotEmpty() }
    private fun Properties.put(k: MirzaPackKind, what: String, v: String?) {
        if (v == null) remove("${k.id}.$what") else setProperty("${k.id}.$what", v)
    }
    private fun Properties.refused(k: MirzaPackKind): List<String> = ref(k, REFUSED)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
    /** The speed gate stopped a language's model for this install: neither of its kinds is used or promoted any more. */
    private fun Properties.stopped(k: MirzaPackKind): Boolean = k.modelLanguage?.let { getProperty("${it.model.id}.$SLOW") == "1" } == true

    private fun version(ref: String?) = ref?.substringBefore(':')?.toIntOrNull() ?: 0

    /** The language model's two halves are both in use and of the same version: only such a pair is ever read. */
    private fun pairComplete(p: Properties, k: MirzaPackKind): Boolean {
        val language = k.modelLanguage ?: return true
        val other = if (k == language.model) language.pieces else language.model
        return version(p.ref(k, ACTIVE)) == version(p.ref(other, ACTIVE))
    }
    private fun file(k: MirzaPackKind, ref: String) = File(File(root, k.id), "${ref.replace(':', '-')}.pack")

    /** [ref] leaves the state of [p]: the confirmed pack, or the built-in copy, is the one to read. Its file. */
    private fun drop(p: Properties, k: MirzaPackKind, ref: String, refuse: Boolean = true): File {
        val confirmed = p.ref(k, CONFIRMED)?.takeIf { it != ref }
        p.put(k, CONFIRMED, confirmed)
        if (p.ref(k, ACTIVE) == ref) { p.put(k, ACTIVE, confirmed); p.put(k, ATTEMPTS, null) }
        if (p.ref(k, PENDING) == ref) p.put(k, PENDING, null)
        if (refuse) p.put(k, REFUSED, (p.refused(k) - ref + ref).takeLast(MirzaPackPolicy.REFUSED_KEEP).joinToString(","))
        return file(k, ref)
    }

    /**
     * Once per process, before any table is read (the readers wait for it, off the main thread). A waiting pack becomes
     * the one in use. A pack in use that no start confirmed yet: this start is counted, written down before the pack
     * is read; after [MirzaPackPolicy.MAX_ATTEMPTS] counted starts it is dropped and refused instead (a pack that
     * crashes the keyboard is read twice at most). With the packs switched off, or a state that cannot be read: the
     * built-in copies, and nothing changes. A start that cannot be written down reads only confirmed packs.
     * Only the keyboard service's tables call this ([MirzaPacks.installTables]): a start of the app for background
     * work or its settings page reads no pack and counts nothing (PR #79 review 3).
     */
    fun boot(): Boot = run {
        boot ?: runCatching { startUp() }.getOrDefault(Boot(emptyMap(), emptySet()))
            .also { boot = it; unconfirmed += it.active.filterKeys(it.trial::contains); booted = true }
    }

    private fun startUp(): Boot {
        val before = state() ?: return Boot(emptyMap(), emptySet())
        if (!settings.switch("packs")) return Boot(emptyMap(), emptySet()).also { sweep() }
        val events = ArrayList<Pair<String, Map<String, Any?>>>()
        val saved = change { p ->
            val delete = ArrayList<File>()
            for (k in MirzaPackKind.entries) {
                if (p.stopped(k)) {
                    p.ref(k, PENDING)?.let { delete += drop(p, k, it, refuse = false) }
                    continue
                }
                p.ref(k, PENDING)?.let { next ->
                    // A pack no start confirmed is replaced, never kept as the way back.
                    p.ref(k, ACTIVE)?.takeIf { it != next && it != p.ref(k, CONFIRMED) }?.let { delete += file(k, it) }
                    p.put(k, ACTIVE, next)
                    p.put(k, PENDING, null)
                    p.put(k, ATTEMPTS, null)
                    events += MirzaPackPolicy.event(MirzaPackPolicy.SWITCHED, k, version(next))
                }
                val active = p.ref(k, ACTIVE) ?: continue
                if (version(active) <= k.builtin) {
                    // An app update that ships a newer built-in copy wins over an older pack.
                    listOfNotNull(active, p.ref(k, CONFIRMED)).distinct().forEach { delete += drop(p, k, it, refuse = false) }
                } else if (k.isLanguageModel && (!pairComplete(p, k) || k.modelLanguage?.onDemand == true)) {
                    // Half of the model's pair (the other half missing, or of another version): it waits for its
                    // partner unused, so no start counts against it (it is neither rolled back nor refused). The
                    // same for a model that is read only when its keys come up (English): a start that never reads
                    // it is no failed start, and its loader counts its own starts (MirzaNextWordLm, MAX_TRIES).
                    p.put(k, ATTEMPTS, null)
                } else if (active != p.ref(k, CONFIRMED)) {
                    val attempts = p.ref(k, ATTEMPTS)?.toIntOrNull() ?: 0
                    if (attempts >= MirzaPackPolicy.MAX_ATTEMPTS) {
                        delete += drop(p, k, active)
                        events += MirzaPackPolicy.event(MirzaPackPolicy.ROLLED_BACK, k, version(active), "unconfirmed")
                    } else p.put(k, ATTEMPTS, (attempts + 1).toString())
                }
            }
            delete
        }
        sweep()
        if (!saved) return Boot(MirzaPackKind.entries.filterNot { before.stopped(it) }.mapNotNull { k -> before.ref(k, CONFIRMED)?.takeIf { version(it) > k.builtin }?.let { k to it } }.toMap(), emptySet())
        events.forEach(report)
        val now = state!!
        val active = MirzaPackKind.entries.filterNot { now.stopped(it) }.mapNotNull { k -> now.ref(k, ACTIVE)?.let { k to it } }.toMap()
        return Boot(active, active.filter { (k, ref) -> ref != now.ref(k, CONFIRMED) }.keys)
    }

    /**
     * The crash guard of the remote settings: a settings document no start confirmed yet counts a start of the
     * keyboard, at its first input view ([shown]) and nowhere else: the models page, a background worker or a service
     * that is bound without showing also read the state, and they are no failed start (review, 16 Dec 2026). The
     * start is confirmed when the keyboard is still there a moment later ([settled]). After
     * [MirzaPackPolicy.MAX_ATTEMPTS] counted starts that did not get that far, the settings before the document are
     * back (its serial stays, so it is not taken again: only a later document is news). The kill list is not held back
     * by this: it only ever switches things off.
     */
    private fun guardSettings() {
        val p = state ?: return
        val attempts = p.getProperty(TRIAL)?.toIntOrNull() ?: return
        val serial = p.getProperty(SERIAL + MirzaRemoteDoc.SETTINGS).orEmpty()
        val back = attempts >= MirzaPackPolicy.MAX_ATTEMPTS
        val saved = change { s ->
            if (back) {
                copy(s, GOOD, "")
                clear(s, GOOD)
                s.remove(TRIAL)
                s.setProperty(REVERTED, serial)
                pause(s)
            } else s.setProperty(TRIAL, (attempts + 1).toString())
            emptyList()
        }
        if (!saved) return
        if (!back) { trialSerial = serial; return }
        report(MirzaPackPolicy.event(MirzaPackPolicy.SETTINGS_ROLLED_BACK, null, null, "unconfirmed"))
        if (!settings.switch("packs")) switchOff(MirzaPackKind.entries)
    }

    /**
     * The keyboard is still there [MirzaPackPolicy.SETTLE_MS] after its first input view: the settings this start
     * counted are the good ones now.
     */
    fun settled() = run {
        val serial = trialSerial ?: return@run
        // A later document came during this start: the next start tries that one.
        if (state()?.getProperty(SERIAL + MirzaRemoteDoc.SETTINGS) != serial) { trialSerial = null; return@run }
        if (change { p -> p.remove(TRIAL); clear(p, GOOD); emptyList() }) trialSerial = null
    }

    private fun isSetting(name: String, under: String) = name.startsWith(under + SETTING) || name.startsWith(under + TEXT) || name == under + WORDS || name == under + VARIANT

    /** The settings values under [under] ("": the ones in use; [GOOD]: the way back) leave [p]. */
    private fun clear(p: Properties, under: String) = p.stringPropertyNames().filter { isSetting(it, under) }.forEach { p.remove(it) }

    /** The settings values under [from] take the place of those under [to]. */
    private fun copy(p: Properties, from: String, to: String) {
        val values = p.stringPropertyNames().filter { isSetting(it, from) }.associate { it.removePrefix(from) to p.getProperty(it) }
        clear(p, to)
        values.forEach { (name, v) -> p.setProperty(to + name, v) }
    }

    /**
     * A pause of the update look starts with the first document that asks for it and is not moved by reading the same
     * answer again ([MirzaPackPolicy.updateLookPaused]).
     */
    private fun pause(p: Properties) {
        val off = p.getProperty(SETTING + "update_check") == "false" || "update_check" in killed(p)
        if (!off) p.remove(PAUSE_SINCE) else if (p.getProperty(PAUSE_SINCE) == null) p.setProperty(PAUSE_SINCE, clock().toString())
    }

    /** Pack files and temporary files the state (as read from disk) does not name: a process killed mid-way left them. */
    private fun sweep() {
        val p = state ?: return
        for (k in MirzaPackKind.entries) {
            val keep = listOf(ACTIVE, CONFIRMED, PENDING).mapNotNull { p.ref(k, it) }.map { file(k, it).name }.toSet()
            File(root, k.id).listFiles()?.filter { it.name !in keep }?.forEach { it.delete() }
        }
        File(root, STATE_TMP).delete()
    }

    /**
     * The first model pair, downloaded while this process runs without a model: read from now on, not only at the
     * next start (owner, 15 Dec 2026: the model downloaded in the first run must work on the try screen). Only when no
     * model pack is in use, so nothing a reader holds changes. It counts as this start's first trial of the pair, as
     * [startUp] would: confirmed once the model loaded and a keyboard came up. True when [language]'s pair is in use now.
     */
    fun activateFirstModel(language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): Boolean = run {
        val b = boot()
        val kinds = listOf(language.model, language.pieces)
        if (kinds.any { it in b.active }) return@run false
        var moved = emptyMap<MirzaPackKind, String>()
        val saved = change { p ->
            val pending = kinds.associateWith { p.ref(it, PENDING) }
            val ready = kinds.none { p.stopped(it) || p.ref(it, ACTIVE) != null } && pending.values.all { it != null } &&
                pending.values.map { version(it) }.distinct().size == 1
            if (ready) {
                moved = pending.mapValues { it.value!! }
                moved.forEach { (k, ref) -> p.put(k, ACTIVE, ref); p.put(k, PENDING, null); p.put(k, ATTEMPTS, "1") }
            }
            emptyList()
        }
        if (!saved || moved.isEmpty()) return@run false
        moved.forEach { (k, ref) -> report(MirzaPackPolicy.event(MirzaPackPolicy.SWITCHED, k, version(ref))) }
        boot = Boot(b.active + moved, b.trial + moved.keys)
        unconfirmed += moved
        off.removeAll(moved.keys)
        true
    }

    /** This process finished reading [k]'s table from the pack [ref]. */
    fun loaded(k: MirzaPackKind, ref: String) = run { if (unconfirmed[k] == ref) { loaded += k; confirm() } }

    /**
     * An input view was shown. A new pack whose table loaded and whose keyboard came up is the confirmed one now. The
     * first one of a process is the start the settings' crash guard counts ([guardSettings]); true then.
     */
    fun shown(): Boolean = run {
        val first = !shown
        if (first && state() != null) guardSettings()
        shown = true
        confirm()
        first
    }

    private fun confirm() {
        val good = unconfirmed.filterKeys { shown && it in loaded }
        if (good.isEmpty()) return
        val saved = change { p ->
            val delete = ArrayList<File>()
            for ((k, ref) in good) if (p.ref(k, ACTIVE) == ref) {
                p.ref(k, CONFIRMED)?.takeIf { it != ref }?.let { delete += file(k, it) }
                p.put(k, CONFIRMED, ref)
                p.put(k, ATTEMPTS, null)
            }
            delete
        }
        // Not written: asked again at the next keyboard open.
        if (saved) good.keys.forEach(unconfirmed::remove)
    }

    /** The bytes of [ref] when they still have its digest. Any thread; the state is not touched. */
    fun read(k: MirzaPackKind, ref: String): ByteArray? =
        runCatching { file(k, ref).readBytes() }.getOrNull()?.takeIf { sha256(it) == ref.substringAfter(':') }

    /**
     * The pack [ref]'s file memory-mapped, after its SHA-256 was checked by streaming it (no heap copy of the whole
     * file: the language model is 13 MB). Null: missing or changed on the phone.
     */
    fun map(k: MirzaPackKind, ref: String): java.nio.ByteBuffer? = runCatching {
        val f = file(k, ref)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val chunk = ByteArray(64 shl 10)
            while (true) { val n = input.read(chunk); if (n < 0) break; digest.update(chunk, 0, n) }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (hex != ref.substringAfter(':')) return@runCatching null
        java.io.RandomAccessFile(f, "r").use { it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, it.length()) }
    }.getOrNull()

    /**
     * The pack in use could not be used ([reason] `damaged`: its file changed on the phone; `unreadable`: its reader
     * failed; `memory`: the phone ran out of memory building its table; `unanswered`: the model's starts ended without
     * an answer, the loader's count of them): from the next start the confirmed one before it, or the built-in copy. An
     * unreadable, slow or unanswered pack is refused; a damaged file or a phone short of memory is not the pack's
     * fault, so it may be downloaded again, except a language model that ran out of memory [MEMORY_DROPS_REFUSED] times.
     */
    fun drop(k: MirzaPackKind, ref: String, reason: String) = run {
        if (boot?.active?.get(k) == ref) switchOff(listOf(k), tell = false)
        val dropped = state()?.ref(k, ACTIVE) == ref && change { p ->
            // A model the speed gate stopped is never downloaded again on this install (its kind is marked).
            if (reason == "slow") p.setProperty("${k.id}.$SLOW", "1")
            // A model the phone ran out of memory for is downloaded again, up to MEMORY_DROPS_REFUSED times (no loop).
            val memoryDrops = if (reason == "memory" && k.isLanguageModel) (p.getProperty(memoryKey(k, ref))?.toIntOrNull() ?: 0) + 1 else 0
            if (memoryDrops > 0) p.setProperty(memoryKey(k, ref), memoryDrops.toString())
            listOf(drop(p, k, ref, refuse = reason in REFUSING_REASONS || memoryDrops >= MEMORY_DROPS_REFUSED))
        }
        if (dropped) report(MirzaPackPolicy.event(MirzaPackPolicy.ROLLED_BACK, k, version(ref), reason))
    }

    /** The state's counter of the memory drops of [ref] (the language model's kinds only). */
    private fun memoryKey(k: MirzaPackKind, ref: String) = "${k.id}.$MEMORY." + ref.replace(':', '-')

    /** The speed gate stopped this kind for this install ([drop] with reason `slow`): no download of it again. */
    fun slowStopped(k: MirzaPackKind): Boolean = run { state()?.getProperty("${k.id}.$SLOW") == "1" }

    /** The keyboard was used in [what] (a language, `persian`): the language model is only downloaded then. */
    fun markUsed(what: String) = run {
        if (state()?.getProperty(USED + what) != "1") change { it.setProperty(USED + what, "1"); emptyList() }
    }

    fun used(what: String): Boolean = run { state()?.getProperty(USED + what) == "1" }

    /**
     * The person took [language]'s model off the phone (the models page): its files and its mark leave, nothing is
     * refused, and the readers go back to what they did without it at once. Asked for again, it is downloaded and
     * read again in this same process ([activateFirstModel]).
     */
    fun removeModel(language: MirzaLmLanguage): Boolean = run {
        val kinds = listOf(language.model, language.pieces)
        val saved = change { p ->
            p.remove(USED + language.useMark)
            kinds.flatMap { k -> listOfNotNull(p.ref(k, PENDING), p.ref(k, ACTIVE), p.ref(k, CONFIRMED)).distinct().map { drop(p, k, it, refuse = false) } }
        }
        if (saved) {
            switchOff(kinds)
            boot?.let { boot = Boot(it.active - kinds.toSet(), it.trial - kinds.toSet()) }
            off.removeAll(kinds.toSet())
            unconfirmed.keys.removeAll(kinds.toSet())
            loaded.removeAll(kinds.toSet())
        }
        saved
    }

    /** The site's manifests named a pack of [k] at the last look in which all of them answered ([markListed]). */
    fun listed(k: MirzaPackKind): Boolean = run { state()?.ref(k, LISTED) == "1" }

    /** Of the next-word models' kinds, the ones the manifests name now ([listed]); the other kinds keep no such mark. */
    fun markListed(kinds: Set<MirzaPackKind>) = run {
        change { p -> MirzaPackKind.entries.filter { it.isLanguageModel }.forEach { p.put(it, LISTED, if (it in kinds) "1" else null) }; emptyList() }
    }

    /**
     * The site took packs back: every pack newer than the newest version the manifests name for its kind ([listed];
     * none: 0) leaves the state and is refused. A table this process read from such a pack is replaced by the
     * built-in copy at once ([onOff]).
     */
    fun revoke(listed: Map<MirzaPackKind, Int>) = run {
        val gone = ArrayList<Pair<MirzaPackKind, String>>()
        val saved = change { p ->
            for (k in MirzaPackKind.entries) {
                listOfNotNull(p.ref(k, PENDING), p.ref(k, ACTIVE), p.ref(k, CONFIRMED)).distinct()
                    .filter { version(it) > (listed[k] ?: 0) }.forEach { gone += k to it }
            }
            gone.map { (k, ref) -> drop(p, k, ref) }
        }
        if (saved) {
            for ((k, ref) in gone) report(MirzaPackPolicy.event(MirzaPackPolicy.ROLLED_BACK, k, version(ref), "revoked"))
            switchOff(gone.filter { (k, ref) -> boot?.active?.get(k) == ref }.map { it.first })
        }
    }

    fun refused(k: MirzaPackKind): List<String> = run { state()?.refused(k).orEmpty() }

    /** A sticker pack that is not what the manifest said, or not a good pack: never downloaded again. */
    fun refuse(e: MirzaPackEntry) = run { change { p -> drop(p, e.kind, e.key); emptyList() } }

    /** The newest version of [k] on the phone: built-in, in use or waiting. A state that cannot be read wants nothing. */
    fun have(k: MirzaPackKind): Int = run { state()?.let { have(it, k) } ?: Int.MAX_VALUE }

    private fun have(p: Properties, k: MirzaPackKind) = maxOf(k.builtin, version(p.ref(k, ACTIVE)), version(p.ref(k, PENDING)))

    /**
     * A downloaded pack: checked on the caller's thread (size, SHA-256, then its own reader under the kind's limits,
     * [validate]), then kept for the next start. A pack with the wrong size, digest or content is refused for good
     * (a new version is news again).
     */
    fun accept(e: MirzaPackEntry, bytes: ByteArray): Accept {
        val verdict = when {
            !e.kind.readable || bytes.size.toLong() != e.sizeBytes -> Accept.SIZE
            sha256(bytes) != e.sha256 -> Accept.SHA
            !runCatching { validate(e.kind, bytes) }.getOrDefault(false) -> Accept.CORRUPT
            else -> Accept.OK
        }
        return run {
            if (verdict != Accept.OK) {
                change { p -> drop(p, e.kind, e.key); emptyList() }
                val reason = when (verdict) { Accept.SIZE -> "size_mismatch"; Accept.SHA -> "sha_mismatch"; else -> "corrupt" }
                report(MirzaPackPolicy.event(MirzaPackPolicy.FAILED, e.kind, e.version, reason))
                return@run verdict
            }
            // The state may have changed while the pack was checked (taken back, or a newer one came).
            val p = state() ?: return@run Accept.SKIPPED
            if (e.version <= have(p, e.kind) || e.key in p.refused(e.kind)) return@run Accept.SKIPPED
            val target = file(e.kind, e.key)
            val written = runCatching {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, "${target.name}.tmp")
                FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
                if (!tmp.renameTo(target)) throw IOException("pack rename")
            }.isSuccess
            // A file the state does not name yet is removed by the next start's sweep.
            if (!written || !change { s ->
                    val old = s.ref(e.kind, PENDING)
                    s.put(e.kind, PENDING, e.key)
                    listOfNotNull(old?.takeIf { it != e.key }?.let { file(e.kind, it) })
                }) return@run Accept.SKIPPED
            report(MirzaPackPolicy.event(MirzaPackPolicy.READY, e.kind, e.version))
            Accept.OK
        }
    }

    /** A background look for packs and settings is due; when it is, the try is written down. */
    fun lookDue(): Boolean = due(LAST_TRY, settings.number("check_hours"))

    /** A look at the kill list is due: at a keyboard open, at most every [MirzaPackPolicy.KILL_LOOK_HOURS]. */
    fun killLookDue(): Boolean = due(LAST_KILL_TRY, MirzaPackPolicy.KILL_LOOK_HOURS)

    private fun due(key: String, hours: Int): Boolean = run {
        val p = state() ?: return@run false
        val now = clock()
        MirzaPackPolicy.checkDue(now, p.getProperty(key)?.toLongOrNull() ?: 0, hours).also { due ->
            if (due) change { it.setProperty(key, now.toString()); emptyList() }
        }
    }

    /** A pack that needs a newer app is reported once per build of it. */
    fun firstNeedsApp(e: MirzaPackEntry): Boolean = run {
        state()?.ref(e.kind, NEEDS_APP) != e.key && change { it.put(e.kind, NEEDS_APP, e.key); emptyList() }
    }

    /**
     * The signed file [text] opened as the document [name] for this phone ([MirzaRemoteDoc.open]); the serial kept
     * under [slot] is the newest one taken. A bad or old file is reported as [event].
     */
    private fun open(text: String, name: String, slot: String, event: String): MirzaRemoteDoc.Verdict {
        val have = state()?.getProperty(SERIAL + slot)?.toLongOrNull() ?: 0
        return MirzaRemoteDoc.open(text, name, keys, who(), clock(), have).also {
            if (it.refused) report(MirzaPackPolicy.event(event, null, null, it.reason))
        }
    }

    /**
     * A signed settings file from the site ([text] null: no answer). A good one with a higher serial is kept and
     * used, on trial until a start came up with it ([guardSettings]); the serial the phone has is an answer that
     * changes nothing, unless another version of the app took it (then it is read again, for the keys that are new). A file that is unsigned, badly signed, expired, older, not for this phone, of a bad shape, or
     * that cannot be written down changes nothing: the last good settings stay. A pause of the update look starts
     * with the first document that asks for it ([pause]).
     */
    fun acceptSettings(text: String?): Boolean {
        text ?: return false
        return run {
            state() ?: return@run false
            val verdict = open(text, MirzaRemoteDoc.SETTINGS, MirzaRemoteDoc.SETTINGS, MirzaPackPolicy.SETTINGS_REJECTED)
            val doc = verdict.doc ?: return@run false
            val code = who().code.toString()
            // The document the phone has: read again only by another version of the app, which may know keys the
            // version that took it did not (they were left out then). One that was taken back stays back.
            if (verdict.reason == MirzaRemoteDoc.SAME && state()?.let { it.getProperty(APPLIED_CODE) == code || it.getProperty(REVERTED) != null } != false) return@run true
            val bad = ArrayList<String>()
            val parsed = runCatching { parseSettings(doc, bad) }.getOrNull()
            if (parsed == null) {
                report(MirzaPackPolicy.event(MirzaPackPolicy.SETTINGS_REJECTED, null, null, "body"))
                return@run false
            }
            bad.forEach { report(MirzaPackPolicy.event(MirzaPackPolicy.SETTINGS_REJECTED, null, null, "key:$it")) }
            change { p ->
                // The way back: the settings before this document, kept until a start came up with the new ones.
                if (p.getProperty(TRIAL) == null) copy(p, "", GOOD)
                clear(p, "")
                parsed.first.values.forEach { (key, v) -> p.setProperty(SETTING + key, v.toString()) }
                parsed.second.forEach { (key, t) -> p.setProperty("$TEXT$key.fa", t.first); p.setProperty("$TEXT$key.en", t.second) }
                if (parsed.third.isNotEmpty()) p.setProperty(WORDS, JSONObject(parsed.third).toString())
                if (doc.variant.isNotEmpty()) p.setProperty(VARIANT, doc.variant)
                p.setProperty(SERIAL + MirzaRemoteDoc.SETTINGS, doc.serial.toString())
                p.setProperty(APPLIED_CODE, code)
                p.setProperty(TRIAL, "0")
                p.remove(REVERTED)
                pause(p)
                emptyList()
            }.also { saved -> if (saved && !settings.switch("packs")) switchOff(MirzaPackKind.entries) }
        }
    }

    /**
     * A signed kill list from the site, `{"off": [switch names]}` ([text] null: no answer): the switches it names are
     * off from now, whatever the settings say, until a later list leaves them out. A name this version does not know
     * switches nothing off, but it is kept: the version that knows it reads it at its first start. Taken at once and
     * never on trial: it only ever switches things off.
     */
    fun acceptKill(text: String?): Boolean {
        text ?: return false
        return run {
            state() ?: return@run false
            val verdict = open(text, MirzaRemoteDoc.KILL, MirzaRemoteDoc.KILL, MirzaPackPolicy.REMOTE_REJECTED)
            val doc = verdict.doc ?: return@run false
            if (verdict.reason == MirzaRemoteDoc.SAME) return@run true
            val off = doc.body.opt("off") as? JSONArray
            if (off == null) {
                report(MirzaPackPolicy.event(MirzaPackPolicy.REMOTE_REJECTED, null, null, "body"))
                return@run false
            }
            // Kept as they are, also the names this version does not know: a later version may ([view]).
            val names = (0 until off.length()).mapNotNull { off.opt(it) as? String }.filter(KILL_NAME::matches).distinct().take(MAX_KILL_NAMES)
            change { p ->
                if (names.isEmpty()) p.remove(KILL) else p.setProperty(KILL, names.joinToString(","))
                p.setProperty(SERIAL + MirzaRemoteDoc.KILL, doc.serial.toString())
                pause(p)
                emptyList()
            }.also { saved -> if (saved && !settings.switch("packs")) switchOff(MirzaPackKind.entries) }
        }
    }

    /**
     * The body of the signed pack manifest [text] of [channel], or null when the file is not good or not for this
     * phone (then it counts as no answer: nothing is downloaded or taken back on its word). The same serial is read
     * again at every look; a lower one than the phone has seen is refused. With a state that cannot be read or
     * written the serial is not kept, and no pack can be kept or taken back on the manifest's word either.
     */
    fun manifest(channel: String, text: String): JSONObject? = run {
        val slot = "${MirzaRemoteDoc.PACKS}.$channel"
        val doc = open(text, MirzaRemoteDoc.PACKS, slot, MirzaPackPolicy.REMOTE_REJECTED).doc ?: return@run null
        change { it.setProperty(SERIAL + slot, doc.serial.toString()); emptyList() }
        doc.body
    }

    /** The server's pause of the background update look holds now. */
    fun updateLookPaused(now: Long = clock()): Boolean = MirzaPackPolicy.updateLookPaused(settings.switch("update_check"), pauseSince, now)

    /**
     * The settings and the server's texts in a signed body. With an A/B group ([MirzaRemoteDoc.Opened.variant]) the
     * body's `variants.<group>` lays its own switches, numbers, texts and words over the document's. A present
     * "switches", "numbers", "texts" or "words" that is not an object refuses the body (review 1, finding 6); keys refused by themselves go
     * to [bad] ([MirzaPackPolicy.settings]).
     */
    private fun parseSettings(doc: MirzaRemoteDoc.Opened, bad: MutableList<String>): Triple<MirzaPackPolicy.Settings, Map<String, Pair<String, String>>, Map<String, String>>? {
        val json = doc.body
        val group = if (doc.variant.isEmpty()) null else (json.opt("variants") as? JSONObject)?.opt(doc.variant) as? JSONObject
        fun map(name: String): Map<String, Any?>? {
            val out = HashMap<String, Any?>()
            for (o in listOfNotNull(json, group)) {
                if (!o.has(name)) continue
                val part = o.opt(name) as? JSONObject ?: return null
                part.keys().forEach { out[it] = part.get(it) }
            }
            return out
        }
        val settings = MirzaPackPolicy.settings(json.optInt("format", 0), map("switches") ?: return null, map("numbers") ?: return null, bad) ?: return null
        val texts = (map("texts") ?: return null).mapValues { (_, v) -> (v as? JSONObject).let { it?.opt("fa") to it?.opt("en") } }
        val raw = map("words") ?: return null
        // The words themselves are never reported, only that some were left out.
        val words = RemoteWords.good(raw).also { if (it.size < raw.size) bad += "words" }
        return Triple(settings, MirzaPackPolicy.texts(texts, bad), words)
    }

    companion object {
        private const val ACTIVE = "active"
        private const val CONFIRMED = "confirmed"
        private const val PENDING = "pending"
        private const val ATTEMPTS = "attempts"
        private const val REFUSED = "refused"
        private const val NEEDS_APP = "needs_app"
        private const val LAST_TRY = "last_try"
        private const val LAST_KILL_TRY = "last_kill_try"
        private const val SERIAL = "serial."
        private const val TEXT = "text."
        /** [RemoteWords] as one JSON object. */
        private const val WORDS = "words"
        private const val VARIANT = "variant"
        private const val KILL = "kill"
        private const val TRIAL = "trial"
        private const val GOOD = "good."
        private const val REVERTED = "reverted"
        /** The app version (its code) that read the settings document the phone has. */
        private const val APPLIED_CODE = "applied_code"
        private val KILL_NAME = Regex("^[a-z0-9_]{1,40}$")
        private const val MAX_KILL_NAMES = 64
        private const val PAUSE_SINCE = "pause_since"
        private const val SETTING = "setting."
        private const val STATE_TMP = "state.tmp"
        private const val SLOW = "slow"
        private const val USED = "used."
        private const val LISTED = "listed"
        /** Drop reasons that refuse the pack for good (not downloaded again): its reader failed, the speed gate, no answers. */
        private val REFUSING_REASONS = setOf("unreadable", "slow", "unanswered")
        /** Memory drops of one language-model file that refuse it (its phone is too short for it every time). */
        private const val MEMORY_DROPS_REFUSED = 3
        private const val MEMORY = "memory"

        fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}

/** Reads the manifest and settings from the site and downloads packs ([MirzaPackWorker], never on the key path). */
class MirzaPackSync(
    private val config: MirzaPackConfig,
    private val store: MirzaPackStore,
    http: OkHttpClient,
    private val running: Int,
    private val report: (Pair<String, Map<String, Any?>>) -> Unit,
    /** Where downloaded sticker packs live ([MirzaStickerPacks.root]); null: this sync takes none. */
    private val stickerRoot: File? = null,
    /** Download progress (0..100, or null while unknown) for a pack being fetched; any thread. */
    private val onProgress: (MirzaPackKind, Int?) -> Unit = { _, _ -> },
    /** A pack needs a newer app: the app's own update look (U1; a store build's chip opens the store page). */
    private val onNeedsApp: () -> Unit,
) {
    /** No redirect is followed (as for the APK, U-2): the site serves its files itself. */
    private val docHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(30, TimeUnit.SECONDS).build()
    private val packHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).callTimeout(5, TimeUnit.MINUTES).build()

    /**
     * Reads the manifests. When every one answered with a good document, packs they no longer list are taken back,
     * also while packs are switched off ([MirzaPackStore.revoke]). With [download] and the packs switch on, the newest
     * packs are made ready for the next start. The packs made ready; -1 when no manifest answered (offline: the phone
     * keeps what it has).
     */
    fun syncPacks(download: Boolean = true): Int {
        val manifests = config.manifests.mapNotNull { (url, channel) ->
            val doc = fetch(docHttp, url, MirzaPackPolicy.MAX_DOC_BYTES.toLong(), longIsNull = true) ?: return@mapNotNull null
            val body = store.manifest(channel, String(doc, Charsets.UTF_8)) ?: return@mapNotNull null
            runCatching { parse(body, channel) }.getOrNull()
        }
        if (manifests.isEmpty()) return -1
        val (stickerEntries, tables) = manifests.flatten().partition { it.kind == MirzaPackKind.STICKERS }
        // As for the tables: with a state that cannot be read, nothing is put on the phone or taken off it.
        val stickerRoot = stickerRoot?.takeIf { store.load() }
        val newest = MirzaPackPolicy.newest(tables)
        val stickers = stickerEntries.groupBy { it.id }.mapValues { (_, list) -> list.maxBy { it.version } }
        if (manifests.size == config.manifests.size) {
            store.revoke(newest.mapValues { it.value.version })
            store.markListed(newest.keys)
            stickerRoot?.let { MirzaStickerPacks.keepOnly(it, stickers.mapValues { (_, e) -> e.version }) }
        }
        if (!download || !store.settings.switch("packs")) return 0
        var ready = 0
        if (stickerRoot != null && store.settings.switch(RemoteFlags.STICKERS.key)) for (e in stickers.values) {
            val have = MirzaStickerPacks.version(stickerRoot, e.id)
            if (MirzaPackPolicy.decide(e, running, have, store.refused(e.kind), config.debugOrigin, MirzaStickerPacks.MAX_PACK_BYTES) != MirzaPackPolicy.Decision.DOWNLOAD) continue
            val bytes = fetch(packHttp, e.url, e.sizeBytes, longIsNull = false) ?: continue
            if (bytes.size < e.sizeBytes) continue
            // The zip is the one the signed manifest names, and a good pack: else it is refused for good.
            val files = if (bytes.size.toLong() == e.sizeBytes && MirzaPackStore.sha256(bytes) == e.sha256) MirzaStickerPacks.read(bytes, e.id, e.version) else null
            if (files == null) {
                store.refuse(e)
                report(MirzaPackPolicy.event(MirzaPackPolicy.FAILED, e.kind, e.version, "corrupt"))
            } else if (MirzaStickerPacks.install(stickerRoot, e.id, files)) {
                ready++
                report(MirzaPackPolicy.event(MirzaPackPolicy.STICKERS_READY, e.kind, e.version))
            }
        }
        for (e in newest.values) {
            if (e.kind.modelLanguage?.let { !store.used(it.useMark) || store.slowStopped(it.model) } == true) continue
            when (MirzaPackPolicy.decide(e, running, store.have(e.kind), store.refused(e.kind), config.debugOrigin)) {
                MirzaPackPolicy.Decision.DOWNLOAD -> {
                    // One byte more than listed: a longer answer is refused, a shorter one is tried again later.
                    val bytes = try {
                        fetch(packHttp, e.url, e.sizeBytes, longIsNull = false, onPercent = { p -> onProgress(e.kind, p) })
                    } finally {
                        onProgress(e.kind, null)
                    } ?: continue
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
     * The settings documents in order until the store takes one (review 1, finding 6: a bad beta document does not
     * hide a good public one). Null when none answered, false when all that answered were refused.
     */
    fun fetchSettings(): Boolean? = firstGood(config.settings, store::acceptSettings)

    /** The kill lists, read as the settings are ([MirzaPackStore.acceptKill]). */
    fun fetchKill(): Boolean? = firstGood(config.kills, store::acceptKill)

    private fun firstGood(urls: List<String>, accept: (String?) -> Boolean): Boolean? {
        var answered = false
        for (url in urls) {
            val text = fetch(docHttp, url, MirzaPackPolicy.MAX_DOC_BYTES.toLong(), longIsNull = true)?.let { String(it, Charsets.UTF_8) } ?: continue
            answered = true
            if (accept(text)) return true
        }
        return if (answered) false else null
    }

    /**
     * One manifest's entries (the body of its signed file), or null when it is not a good document: another format,
     * or any entry that is not an object with a name, a version, an address, a size and a SHA-256 of the right types
     * (review 2, finding 3: one bad entry refuses the whole manifest, so nothing is taken back on its word); a
     * sticker pack also names its `id`. A kind this app does not know is left out: a newer server does not break an
     * older app.
     */
    private fun parse(json: JSONObject, channel: String): List<MirzaPackEntry>? {
        if (json.opt("format") != MirzaPackPolicy.FORMAT) return null
        val packs = json.opt("packs") as? JSONArray ?: return null
        val out = ArrayList<MirzaPackEntry>()
        for (i in 0 until packs.length()) {
            val p = packs.opt(i) as? JSONObject ?: return null
            fun whole(name: String): Long? = when (val v = p.opt(name)) { is Int -> v.toLong(); is Long -> v; else -> null }
            val name = (p.opt("name") as? String)?.takeIf { it.isNotEmpty() } ?: return null
            val version = whole("version")?.takeIf { it in 1..Int.MAX_VALUE } ?: return null
            val url = p.opt("url") as? String ?: return null
            val size = whole("size_bytes")?.takeIf { it > 0 } ?: return null
            val sha = (p.opt("sha256") as? String)?.takeIf { MirzaPackPolicy.sha.matches(it) } ?: return null
            val min = (if (p.has("min_version_code")) whole("min_version_code") else 0L)?.takeIf { it in 0..Int.MAX_VALUE } ?: return null
            val kind = MirzaPackKind.of(name) ?: continue
            val id = if (kind != MirzaPackKind.STICKERS) "" else (p.opt("id") as? String)?.takeIf(MirzaStickerPacks.id::matches) ?: return null
            out += MirzaPackEntry(kind, version.toInt(), url, size, sha, min.toInt(), channel, id)
        }
        return out
    }

    /**
     * At most [max] bytes; an answer that is not 200 (a redirect too) is null. A longer one is null when [longIsNull],
     * else its first [max] + 1 bytes, so the size check refuses it. The answer's end is never waited for.
     */
    private fun fetch(
        client: OkHttpClient,
        url: String,
        max: Long,
        longIsNull: Boolean,
        onPercent: ((Int?) -> Unit)? = null,
    ): ByteArray? = runCatching {
        val sep = if ('?' in url) '&' else '?'
        // The minute in the address keeps a cache from handing back an old document.
        val target = if (url.endsWith(".json")) "$url${sep}t=${System.currentTimeMillis() / 60_000}" else url
        client.newCall(Request.Builder().url(target).build()).execute().use { res ->
            val body = res.body
            if (res.code != 200 || body == null) return@runCatching null
            if (longIsNull && body.contentLength() > max) return@runCatching null
            if (onPercent == null) {
                val source = body.source()
                val long = source.request(max + 1)
                return@use when {
                    long && longIsNull -> null
                    long -> source.buffer.readByteArray(max + 1)
                    else -> source.buffer.readByteArray()
                }
            }
            val expected = body.contentLength().takeIf { it > 0 } ?: max.takeIf { it > 0 }
            val limit = max + 1
            val out = java.io.ByteArrayOutputStream(minOf(limit, 64 * 1024L).toInt())
            val buf = ByteArray(16 * 1024)
            var read = 0L
            var lastPercent = if (expected != null) 0 else -1
            onPercent(if (expected != null) 0 else null)
            body.byteStream().use { input ->
                while (read < limit) {
                    val want = minOf(buf.size.toLong(), limit - read).toInt()
                    val n = input.read(buf, 0, want)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    read += n
                    if (expected != null) {
                        val pct = ((read * 100L) / expected).toInt().coerceIn(0, 100)
                        if (pct != lastPercent) {
                            lastPercent = pct
                            onPercent(pct)
                        }
                    }
                }
            }
            if (read >= limit && longIsNull) null else out.toByteArray()
        }
    }.getOrNull()
}

/**
 * The app's packs and remote settings: the table readers' one way to their text ([load]) and the keyboard's hooks.
 * Nothing here runs on a key press.
 */
object MirzaPacks {
    @Volatile private var store: MirzaPackStore? = null
    @Volatile private var sync: MirzaPackSync? = null
    private var app: Context? = null
    /** The keyboard service started in this process and its tables are being read ([installTables]). */
    @Volatile private var installed = false
    /** Two reads of one table (a start before the first unlock, then [start]) never run at once. */
    private val locks = MirzaPackKind.entries.associateWith { Any() }

    private const val SETTINGS_WORK = "full_remote_settings"
    private const val PACKS_WORK = "full_packs"
    private const val KILL_WORK = "full_remote_kill"
    private val settle = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it, "mirza-settle").apply { isDaemon = true } }
    /** Debug builds only: a file holding a test folder's address (packs/manifest.json and settings.json under it). */
    const val TEST_URL_FILE = "packs_test_url"

    /** The tables that take packs; the other kinds have no reader yet. */
    private val tables: Map<MirzaPackKind, (Context) -> Unit> = mapOf(
        MirzaPackKind.DICTIONARY to MirzaTypoFix::install,
        MirzaPackKind.HALF_SPACE to MirzaHalfSpace::install,
        MirzaPackKind.NEXT_WORDS to MirzaNextWords::install,
        MirzaPackKind.IRANIAN_TEXTS to MirzaIranianTexts::install,
        MirzaPackKind.AI_ROW to MirzaAiRow::install,
    )

    val settings: MirzaPackPolicy.Settings get() = store?.settings ?: MirzaPackPolicy.Settings.DEFAULTS

    /** For a usage report: the serial of the remote settings on this phone and its A/B group; never their content. */
    val remoteReport: Map<String, Any?> get() = store?.remote.orEmpty()

    /** The server pauses the app's background update look now; null while the settings are not read yet. */
    fun updateLookPaused(now: Long): Boolean? {
        val s = store ?: return false
        return if (s.booted) s.updateLookPaused(now) else null
    }

    /**
     * A table reader's one call, on its own thread: [build] gets the text of the pack this process uses for [kind],
     * else of the app's built-in copy. A pack whose file changed on the phone, or whose [build] fails, is dropped and
     * the built-in copy is read instead. Before the first unlock the app's storage is closed: the built-in copy, and
     * [start] reads the tables again.
     */
    fun load(context: Context, kind: MirzaPackKind, build: (String) -> Unit) {
        synchronized(locks.getValue(kind)) {
            val s = store
            val ref = s?.let { runCatching { it.inUse(kind) }.getOrNull() }
            if (s != null && ref != null) {
                val bytes = s.read(kind, ref)
                val failure = if (bytes == null) null else try { build(String(bytes, Charsets.UTF_8)); null } catch (t: Throwable) { t }
                if (bytes != null && failure == null) {
                    runCatching { s.loaded(kind, ref) }
                    return
                }
                runCatching { s.drop(kind, ref, if (bytes == null) "damaged" else if (failure is OutOfMemoryError) "memory" else "unreadable") }
            }
            runCatching { build(context.assets.open(kind.asset).bufferedReader().use { it.readText() }) }
        }
    }

    /** In the app's onCreate; the packs only when the phone is unlocked. No file is read and no table is built here. */
    fun init(application: Application) {
        app = application
        if (!DirectBoot.locked(application)) attach(application)
    }

    /**
     * In the keyboard service's onCreate, once per process: the tables are read (each on its own thread), and with
     * them the packs of this start. A start of the app with no keyboard reads no pack and counts no start.
     */
    fun installTables() {
        val context = app ?: return
        if (installed) return
        installed = true
        tables.values.forEach { it(context) }
    }

    /** From the packs thread: these kinds' packs are off for this process; their built-in copies are read now. */
    internal fun switchedOff(kinds: Set<MirzaPackKind>) {
        val context = app ?: return
        kinds.forEach { tables[it]?.invoke(context) }
        kinds.mapNotNull { it.modelLanguage }.distinct().forEach { MirzaNextWordLm.of(it).unload() }
    }

    /** The language model's two files in use in this process, or null (no pack, or one of them unreadable). */
    class ModelFiles(val modelRef: String, val model: java.nio.ByteBuffer, val piecesRef: String, val pieces: String)

    /** The language model's two refs in use in this process: no file is read or hashed. Null: no model pack in use. */
    class ModelRefs(val modelRef: String, val piecesRef: String)

    fun modelInUse(language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): ModelRefs? {
        val s = store ?: return null
        val mRef = runCatching { s.inUse(language.model) }.getOrNull() ?: return null
        val pRef = runCatching { s.inUse(language.pieces) }.getOrNull() ?: return null
        // A model is read only with the pieces it was made with: halves of two versions keep the built-in pair.
        if (mRef.substringBefore(':') != pRef.substringBefore(':')) return null
        return ModelRefs(mRef, pRef)
    }

    /** The model pack [refs] read from its files. A file that changed on the phone is dropped (the next start: no model). */
    fun modelFiles(refs: ModelRefs, language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): ModelFiles? {
        val s = store ?: return null
        val model = s.map(language.model, refs.modelRef)
        val pieces = s.read(language.pieces, refs.piecesRef)
        if (model == null) runCatching { s.drop(language.model, refs.modelRef, "damaged") }
        if (pieces == null) runCatching { s.drop(language.pieces, refs.piecesRef, "damaged") }
        if (model == null || pieces == null) return null
        return ModelFiles(refs.modelRef, model, refs.piecesRef, String(pieces, Charsets.UTF_8))
    }

    /** The model's files loaded in this process (the way back is confirmed once an input view shows). */
    fun modelLoaded(ref: String, piecesRef: String, language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN) = store?.let { s ->
        runCatching { s.loaded(language.model, ref); s.loaded(language.pieces, piecesRef) }
    }

    /** The model failed in this process: [reason] `unreadable` (refused for good) or `slow` (refused for this install). */
    fun modelFailed(ref: String, reason: String, language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN) =
        store?.let { s -> runCatching { s.drop(language.model, ref, reason) } }

    /** [block] on the packs thread, never waited for; nothing when the packs are not attached yet. */
    fun post(block: () -> Unit) { store?.post(block) }

    /** The keyboard was used in [what] (the typing language); a post on the packs thread, never waited for. */
    fun noteUse(what: String) { store?.post { store?.markUsed(what) } }

    /** After the first unlock ([MirzaFullKeyboardApp]): the network side; tables read while locked are read again. */
    fun start(application: Application) {
        val attachedNow = store == null
        val s = attach(application)
        val config = MirzaPackConfig.build(BuildConfig.DEBUG, BuildConfig.UPDATE_CHANNEL, testUrl(application))
        val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        sync = MirzaPackSync(
            config, s, http, BuildConfig.VERSION_CODE, ::report, MirzaStickerPacks.root(application),
            onNeedsApp = { MirzaUpdates.instance?.maybeCheck() },
            onProgress = { kind, pct ->
                val language = kind.modelLanguage?.takeIf { kind == it.model }
                if (language != null && percents[language] != pct) {
                    if (pct == null) percents.remove(language) else percents[language] = pct
                    onModelChanged?.invoke()
                }
            },
        )
        // Read while the phone was locked: the built-in copies. Now the packs of this start, if any.
        if (attachedNow && installed) s.post { s.boot().active.keys.forEach { tables[it]?.invoke(application) } }
    }

    private fun testUrl(context: Context): String? =
        if (BuildConfig.DEBUG) runCatching { File(context.filesDir, TEST_URL_FILE).takeIf { it.isFile }?.readText() }.getOrNull() else null

    /**
     * The store, with the app's pinned keys (a debug build that reads a test address also takes the tests' key). Its
     * settings go to [RemoteFlags], where the rest of the app reads them from memory; they are read from the disk at
     * once, off this thread, so a switch the server turned off is off before the first input.
     */
    private fun attach(context: Context): MirzaPackStore = store ?: MirzaPackStore(
        File(context.filesDir, "packs"), ::valid, ::report, onOff = ::switchedOff,
        keys = MirzaRemoteDoc.KEYS + listOfNotNull(MirzaRemoteDoc.TEST_KEY.takeIf { testUrl(context) != null }),
        who = { who(context) },
        onSettings = ::settingsChanged,
    ).also { s -> store = s; s.post { s.load() } }

    /** The settings as they are now go to [RemoteFlags]; the stickers are read again when a switch changed. */
    internal fun settingsChanged(s: MirzaPackPolicy.Settings, texts: Map<String, Pair<String, String>>, words: Map<String, String> = emptyMap()) {
        val changed = RemoteFlags.values != s.values
        RemoteFlags.values = s.values
        RemoteFlags.texts = texts
        RemoteWords.words = if (RemoteFlags.on(RemoteFlags.REMOTE_WORDS)) words else emptyMap()
        if (changed) MirzaStickers.changed()
    }

    /** This phone for a signed document: the install id only picks the rollout share and is sent nowhere. */
    private fun who(context: Context): MirzaRemoteDoc.Who {
        val prefs = runCatching { Prefs(context) }.getOrNull()
        val install = runCatching { prefs!!.installId }.getOrDefault("")
        val paid = runCatching { DictationSubscription.parse(prefs!!.subscriptionCache.substringAfter('\n')).let { it.active && !it.trial } }.getOrDefault(false)
        return MirzaRemoteDoc.Who(install, BuildConfig.VERSION_CODE, if (AppLanguage.isFa) "fa" else "en", paid)
    }

    /** An input view was shown (not the key path: the work is on the packs thread). A look when one is due. */
    fun onKeyboardOpen() {
        val context = app ?: return
        val s = store ?: return
        s.post {
            // The first input view of this process: the settings' trial is confirmed if the keyboard is still there then.
            if (s.shown()) settle.schedule({ s.post { s.settled() } }, MirzaPackPolicy.SETTLE_MS, TimeUnit.MILLISECONDS)
            if (sync != null && s.killLookDue()) enqueue(context, kill = true)
            if (sync != null && s.lookDue()) enqueue(context, kill = false)
        }
    }

    /**
     * From [MirzaPackWorker], on its thread. The settings look (any network) reads the manifests first and takes back
     * what they no longer list, so a packs switch that comes back on never finds a pack the site took back.
     */
    internal fun work(packs: Boolean, kill: Boolean = false): Boolean {
        val s = sync ?: return true
        if (kill) return s.fetchKill() != null
        if (packs) {
            val ok = try { s.syncPacks() >= 0 } finally {
                asked.clear()
                percents.clear()
            }
            // A first model downloaded now is read now (the first run's models page), not at the next start.
            val context = app
            for (language in MirzaLmLanguage.entries) {
                if (context != null && store?.activateFirstModel(language) == true) {
                    MirzaNextWordLm.of(language).reload(context)
                    onModelInstalled?.invoke(language)
                }
            }
            onModelChanged?.invoke()
            return ok
        }
        s.syncPacks(download = false)
        return s.fetchSettings() != null
    }

    /** The languages whose next-word model download the person asked for runs now, and each one's percent (0..100) once known. */
    private val asked: MutableSet<MirzaLmLanguage> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val percents = java.util.concurrent.ConcurrentHashMap<MirzaLmLanguage, Int>()

    /** The next-word model download the person asked for runs now; read by the models page. */
    val modelDownloading: Boolean get() = modelDownloading(MirzaLmLanguage.PERSIAN)
    fun modelDownloading(language: MirzaLmLanguage): Boolean = language in asked

    /** Percent (0..100) of the running next-word model download, or null while unknown / not started. */
    val modelDownloadPercent: Int? get() = modelDownloadPercent(MirzaLmLanguage.PERSIAN)
    fun modelDownloadPercent(language: MirzaLmLanguage): Int? = percents[language]

    /** The models page on the screen, told when a download moves on or ends; any thread. */
    @Volatile var onModelChanged: (() -> Unit)? = null

    /** The open keyboard, told when a first model was downloaded and is read from now on; the packs worker's thread. */
    @Volatile var onModelInstalled: ((MirzaLmLanguage) -> Unit)? = null

    /** The next-word model of [language] is in use in this process. Not on the main thread. */
    fun modelReady(language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): Boolean = modelInUse(language) != null

    /**
     * A pack manifest of the site named [language]'s model at the last look (kept on the phone): only then do the
     * models page and the first run offer it, so a model the site does not have yet is never a row that cannot be
     * downloaded. Not on the main thread.
     */
    fun modelListed(language: MirzaLmLanguage): Boolean = store?.let { it.listed(language.model) && !it.slowStopped(language.model) } == true

    /** The person asked for [language]'s model ([downloadModelNow], [downloadModelOnWifi]) and did not take it off since. */
    fun modelWanted(language: MirzaLmLanguage): Boolean = store?.used(language.useMark) == true

    /** The person took [language]'s model off the phone (the models page). Not on the main thread. */
    fun removeModel(language: MirzaLmLanguage): Boolean {
        asked -= language
        percents.remove(language)
        val removed = store?.removeModel(language) == true
        onModelChanged?.invoke()
        return removed
    }

    /**
     * The person asked for [language]'s model but not over the phone's paid line: it is marked as wanted, and the
     * background look downloads it on Wi-Fi, as it does every pack file ([enqueue], spec ر۱).
     */
    fun downloadModelOnWifi(context: Context, language: MirzaLmLanguage) {
        val s = store ?: attach(context.applicationContext)
        s.post { s.markUsed(language.useMark) }
        val request = OneTimeWorkRequestBuilder<MirzaPackWorker>()
            .setInputData(workDataOf(MirzaPackWorker.PACKS to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(PACKS_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * The person asked for the next-word model (the first run's models page, or the reminder): it downloads now, on
     * any network, without waiting for Persian typing or Wi-Fi as the background look does (owner, 15 Dec 2026).
     */
    fun downloadModelNow(context: Context, language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN) {
        val s = store ?: attach(context.applicationContext)
        asked += language
        percents.remove(language)
        onModelChanged?.invoke()
        s.post { s.markUsed(language.useMark) }
        val request = OneTimeWorkRequestBuilder<MirzaPackWorker>()
            .setInputData(workDataOf(MirzaPackWorker.PACKS to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(PACKS_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    private fun enqueue(context: Context, kill: Boolean) {
        val wm = WorkManager.getInstance(context)
        fun request(packs: Boolean, network: NetworkType) = OneTimeWorkRequestBuilder<MirzaPackWorker>()
            .setInputData(workDataOf(MirzaPackWorker.PACKS to packs, MirzaPackWorker.KILL to kill))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        if (kill) {
            // The kill list is one small file: any network.
            wm.enqueueUniqueWork(KILL_WORK, ExistingWorkPolicy.KEEP, request(false, NetworkType.CONNECTED))
            return
        }
        // Settings and manifests are small: any network. Pack files only on Wi-Fi (an unmetered network), spec ر۱.
        wm.enqueueUniqueWork(SETTINGS_WORK, ExistingWorkPolicy.KEEP, request(false, NetworkType.CONNECTED))
        if (settings.switch("packs")) wm.enqueueUniqueWork(PACKS_WORK, ExistingWorkPolicy.KEEP, request(true, NetworkType.UNMETERED))
    }

    /**
     * A downloaded pack is good: strict UTF-8, the kind's limits and line rules ([MirzaPackPolicy.fits]), then the
     * table's own reader builds a table from it that is thrown away (the next-word reader stops at its own limits).
     * Only kinds with a reader today.
     */
    fun valid(kind: MirzaPackKind, bytes: ByteArray): Boolean {
        if (!kind.readable || bytes.size > kind.maxBytes) return false
        // An ONNX model is binary: its protobuf starts with ir_version (field 1). The engine checks the rest at load.
        if (kind.modelLanguage?.model == kind) return bytes.size >= 16 && bytes[0] == 0x08.toByte()
        val text = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull() ?: return false
        if (!MirzaPackPolicy.fits(kind, text)) return false
        return runCatching {
            when (kind) {
                MirzaPackKind.DICTIONARY -> PersianLexicon.parse(text).size > 0
                MirzaPackKind.HALF_SPACE -> MirzaHalfSpace.parse(text).isNotEmpty()
                MirzaPackKind.NEXT_WORDS -> MirzaNextWords.Compact.parse(text).rows > 0
                MirzaPackKind.IRANIAN_TEXTS -> MirzaIranianTexts.parse(text) != null
                MirzaPackKind.LANGUAGE_MODEL_PIECES, MirzaPackKind.LANGUAGE_MODEL_EN_PIECES -> MirzaLmPieces.parse(text).size > 0
                MirzaPackKind.AI_ROW -> MirzaAiRow.parse(text) != null
                else -> false
            }
        }.getOrDefault(false)
    }

    /** A usage event: no event in private mode (spec ا۱), never the pack's content. */
    fun report(event: Pair<String, Map<String, Any?>>) {
        if (!MirzaUpdates.keyboardPrivate) Monitoring.event(event.first, event.second)
    }

    internal fun useForTests(context: Context, s: MirzaPackStore) {
        app = context
        store = s
    }

    internal fun resetForTests() {
        store = null
        sync = null
        app = null
        installed = false
        RemoteFlags.values = emptyMap()
        RemoteFlags.texts = emptyMap()
        RemoteWords.words = emptyMap()
    }
}

/** Reads the kill list, or the settings and manifests (any network), or downloads the packs (Wi-Fi only) in the background. */
class MirzaPackWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val ok = runCatching { MirzaPacks.work(inputData.getBoolean(PACKS, false), inputData.getBoolean(KILL, false)) }.getOrDefault(false)
        return when {
            ok -> Result.success()
            runAttemptCount < 3 -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        const val PACKS = "packs"
        const val KILL = "kill"
    }
}

package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.getmirza.library.LibraryText
import app.getmirza.library.TextOutcome
import java.util.concurrent.TimeUnit

/**
 * The words of the files that are only in the account, kept in the app so the library's search finds them and a file
 * without a name shows how it begins (owner, 28 Dec: «فایل‌ها درست پیدا نمی‌شه»; the search knew only their titles,
 * and most files come from the bots). Private to the app, never sent anywhere; it goes when the account does.
 */
class TextIndex private constructor(context: Context) : SQLiteOpenHelper(context, "text_index.db", null, 1) {
    /** One kept text. [sign] says which text it was ([TextIndexRules.sign]), so a text made again is read again. */
    data class Kept(val sign: String, val opening: String)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE texts (server_id TEXT PRIMARY KEY, sign TEXT NOT NULL, opening TEXT NOT NULL, words TEXT NOT NULL, body TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** A file with no text is kept with empty words: it is not asked for again until its text changes. */
    fun put(serverId: String, sign: String, text: String) {
        writableDatabase.insertWithOnConflict("texts", null, ContentValues().apply {
            put("server_id", serverId); put("sign", sign)
            put("opening", TextIndexRules.opening(text)); put("words", FileEntries.normalize(text))
            // One row must fit Android's 2 MB window; a longer text is still found, only its far end has no line to show.
            put("body", text.take(BODY_CHARS))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun kept(): Map<String, Kept> = readableDatabase.query("texts", arrayOf("server_id", "sign", "opening"), null, null, null, null, null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), Kept(c.getString(1), c.getString(2))) }
    }

    /** For each word of a search (already [FileEntries.normalize]d): the files whose text has it. */
    fun having(words: List<String>): Map<String, Set<String>> = words.distinct().associateWith { word ->
        readableDatabase.rawQuery("SELECT server_id FROM texts WHERE instr(words, ?) > 0", arrayOf(word)).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
    }

    /** A few words around the first place [word] is in the text of [serverId]; null when it is not there. */
    fun around(serverId: String, word: String): String? =
        readableDatabase.rawQuery("SELECT body FROM texts WHERE server_id = ?", arrayOf(serverId)).use { c -> if (c.moveToFirst()) FileEntries.around(c.getString(0), word) else null }

    /** How the text of [serverId] begins; null when it is not kept (yet). */
    fun opening(serverId: String): String? =
        readableDatabase.rawQuery("SELECT opening FROM texts WHERE server_id = ?", arrayOf(serverId)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    /** Texts of files that left the account's library. */
    fun keepOnly(serverIds: Set<String>) {
        val gone = kept().keys - serverIds
        if (gone.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            gone.forEach { db.delete("texts", "server_id = ?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clear() { writableDatabase.delete("texts", null, null) }

    companion object {
        private const val BODY_CHARS = 300_000

        @Volatile private var instance: TextIndex? = null
        fun get(context: Context): TextIndex = instance ?: synchronized(this) { instance ?: TextIndex(context.applicationContext).also { instance = it } }
    }
}

/** The rules of [TextIndex] that need no phone, so the unit tests cover them. */
object TextIndexRules {
    private const val OPENING_CHARS = 200
    private const val SHORT_OPENING = 12

    /** Which text of the file this is: a text made again has another task. */
    fun sign(row: SyncRow) = row.taskRefs.joinToString(",").ifEmpty { "-" }

    /** The first line with words; a very short one («سلام») goes on with the next. */
    fun opening(text: String): String {
        val lines = text.lineSequence().map { it.trim().trimStart('#', '*', '-', '>', '•', '|', ' ').trim('*', ' ') }.filter { it.any(Char::isLetter) }
        val said = StringBuilder()
        for (line in lines) {
            if (said.isNotEmpty()) said.append(' ')
            said.append(line)
            if (said.length >= SHORT_OPENING) break
        }
        return said.toString().replace(Regex("\\s+"), " ").take(OPENING_CHARS)
    }

    /**
     * What is still to be read, newest first: files only in the account whose text is ready and not kept, or was made
     * again. The ones that could not be read last time ([failed]) come last, so they never hold up the others.
     */
    fun missing(onlyInAccount: List<SyncRow>, kept: Map<String, TextIndex.Kept>, failed: Set<String> = emptySet()): List<SyncRow> =
        onlyInAccount.filter { it.serverId != null && it.remoteState == SyncState.TEXT_READY && kept[it.serverId]?.sign != sign(it) }
            .sortedWith(compareBy<SyncRow> { it.serverId in failed }.thenByDescending { it.createdMs })

    /** The name of a file only in the account: its own when a person gave one, else how its text begins, else what the app said before. */
    fun title(row: SyncRow, opening: String?, jalali: Boolean): String {
        if (FileNames.isMeaningful(row.title)) return AppLibraryHost.remoteTitle(row, jalali)
        return opening?.takeIf { it.isNotBlank() }?.let(FileEntries::dictationTitle) ?: AppLibraryHost.remoteTitle(row, jalali)
    }
}

/**
 * Reads the texts [TextIndex] does not have yet, after a library sync: the newest first, so what the user just made is
 * found at once. They are plain text (a library of years is a few megabytes), so any connection will do. What was read
 * stays: a run that is cut goes on from there.
 */
class TextIndexWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        val prefs = Prefs(app)
        val api = MirzaApi(prefs)
        if (!api.auth.isSignedIn || !prefs.librarySync) return Result.success()
        val owner = prefs.userId
        fun sameAccount() = prefs.userId == owner && api.auth.isSignedIn
        val index = TextIndex.get(app)
        val memory = app.getSharedPreferences("text_index", Context.MODE_PRIVATE)
        val failedBefore = memory.getStringSet(FAILED, null).orEmpty().toSet()
        val failed = HashSet<String>()
        fun toRead(): List<SyncRow> {
            val mine = RemoteDownload.onlyInAccount(LibraryDb.get(app).syncRows(), FileRepository.keysHere(app))
            index.keepOnly(mine.mapNotNullTo(HashSet()) { it.serverId })
            return TextIndexRules.missing(mine, index.kept(), failedBefore).filter { it.serverId !in failed }
        }
        var missing = toRead()
        if (missing.isEmpty()) return Result.success()
        val started = System.currentTimeMillis()
        val reader = LibraryText(app, api, keep = false)
        var done = 0
        var failedInARow = 0
        // Signed out, or another account: nothing of the old one is written any more.
        fun over() = isStopped || !sameAccount() || failedInARow >= GIVE_UP
        // Read again at the end: a sync that ended meanwhile could not start a second run ([kick] keeps the first).
        while (missing.isNotEmpty() && !over()) {
            for (row in missing) {
                if (over()) break
                val id = row.serverId ?: continue
                val text = when (val outcome = reader.read(id)) {
                    is TextOutcome.Found -> outcome.text.plain
                    TextOutcome.NoText, TextOutcome.Missing, is TextOutcome.NotReady -> ""
                    TextOutcome.SignedOut, TextOutcome.Unreachable -> { failedInARow++; failed += id; continue }
                }
                failedInARow = 0
                index.put(id, TextIndexRules.sign(row), text)
                done++
                if (done == FIRST_SHOWN || done % SHOW_EVERY == 0) LibrarySyncing.changed()
            }
            if (!over()) missing = toRead()
        }
        memory.edit().putStringSet(FAILED, failed).apply()
        val left = if (sameAccount()) TextIndexRules.missing(RemoteDownload.onlyInAccount(LibraryDb.get(app).syncRows(), FileRepository.keysHere(app)), index.kept()).size else 0
        if (!sameAccount()) index.clear()
        LibrarySyncing.changed()
        val gaveUp = failedInARow >= GIVE_UP
        Monitoring.event("text_index_run", mapOf("done" to done, "left" to left, "failed" to failed.size, "gave_up" to gaveUp, "ms" to (System.currentTimeMillis() - started)))
        // The next sync starts it again when the retries are over.
        return if (gaveUp && runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
    }

    companion object {
        private const val FAILED = "failed"
        private const val GIVE_UP = 3
        private const val MAX_RETRIES = 5
        /** The list is read again after the first few texts, then rarely: each time costs a read of the whole list. */
        private const val FIRST_SHOWN = 10
        private const val SHOW_EVERY = 150

        fun kick(context: Context) {
            runCatching {
                val request = OneTimeWorkRequest.Builder(TextIndexWorker::class.java)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork("text-index", ExistingWorkPolicy.KEEP, request)
            }
        }
    }
}

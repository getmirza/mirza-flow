package app.getmirza.library

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** A library of the account («کتابخانهٔ اصلی», «جلسات کاری»…). */
data class LibraryInfo(val id: String, val name: String, val isDefault: Boolean, val archived: Boolean)

/** What a move came to. */
sealed interface MoveResult {
    object Done : MoveResult
    /** The file has no fixed id in the account (the bot's own files before piece 5), so it cannot be moved from here. */
    object NotMovable : MoveResult
    object Unreachable : MoveResult
}

/**
 * The libraries of the account: list, create, move a file between them. Blocks (network): call it off the main
 * thread. A move changes only which library lists the file; the file and its text are untouched (definition §3, 7).
 */
class LibraryApi(private val api: MirzaApi) {
    fun libraries(): List<LibraryInfo>? = try {
        parseLibraries(api.libraryCall("GET", "/libraries"))
    } catch (e: ApiException) {
        null
    } catch (e: IOException) {
        null
    }

    /** Makes a library; null when it could not be made (offline, signed out, name refused). */
    fun create(name: String): LibraryInfo? = try {
        parseLibrary(JSONObject(api.libraryCall("POST", "/libraries", JSONObject().put("name", name.trim()).toString())))
    } catch (e: ApiException) {
        null
    } catch (e: IOException) {
        null
    }

    /** Puts the file with [clientRef] into [libraryId] (an upsert by the file's fixed id: nothing else changes). */
    fun move(clientRef: String?, libraryId: String): MoveResult = change(clientRef, "library_id", libraryId)

    /** Gives the file with [clientRef] another title in the account; nothing else changes. */
    fun rename(clientRef: String?, title: String): MoveResult = change(clientRef, "title", title)

    private fun change(clientRef: String?, field: String, value: String): MoveResult {
        if (clientRef.isNullOrBlank()) return MoveResult.NotMovable
        return try {
            api.libraryCall("PUT", "/sources/by-ref/$clientRef", JSONObject().put(field, value).toString())
            MoveResult.Done
        } catch (e: ApiException) {
            MoveResult.Unreachable
        } catch (e: IOException) {
            MoveResult.Unreachable
        }
    }

    companion object {
        fun parseLibraries(raw: String): List<LibraryInfo> {
            val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::parseLibrary) }
        }

        fun parseLibrary(o: JSONObject): LibraryInfo? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            return LibraryInfo(id, o.optString("name"), o.optBoolean("is_default"), o.optBoolean("archived"))
        }
    }
}

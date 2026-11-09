package app.getmirza.library

import android.content.Context
import app.getmirza.qalam.MirzaApi
import org.json.JSONArray
import org.json.JSONObject

/**
 * The account's libraries, kept on the phone so the chips on the library page show without the internet. [refresh]
 * asks the account (blocking: call it off the main thread) and keeps the answer; [cached] never touches the network.
 */
class LibraryDirectory(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("library_directory", Context.MODE_PRIVATE)

    fun cached(): List<LibraryInfo> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching { LibraryApi.parseLibraries(raw) }.getOrDefault(emptyList()).filter { !it.archived }
    }

    /** The libraries from the account, kept for next time; the kept list when the account cannot be reached. */
    fun refresh(api: MirzaApi): List<LibraryInfo> {
        val fresh = LibraryApi(api).libraries() ?: return cached()
        remember(fresh)
        return fresh.filter { !it.archived }
    }

    /** Keeps a library just made, before the next refresh. */
    fun add(library: LibraryInfo) {
        val all = (cached() + library).distinctBy { it.id }
        remember(all)
    }

    private fun remember(all: List<LibraryInfo>) {
        val array = JSONArray()
        all.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("is_default", it.isDefault).put("archived", it.archived)) }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private companion object {
        const val KEY = "libraries"
    }
}

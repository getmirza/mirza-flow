package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** A moment the user flagged ("نکته دارم"), with an optional written note. */
data class Mark(val id: String, val atMs: Long, val note: String = "")

/** A named part of the meeting; it runs until the next section starts. */
data class Section(val id: String, val atMs: Long, val title: String)

/** A short voice note recorded while reviewing; sits on its own lane at [atMs]. */
data class VoiceNote(val id: String, val atMs: Long, val durationMs: Long, val fileName: String)

/** Everything the user adds to a recording on the review screen. */
data class Review(
    val marks: List<Mark> = emptyList(),
    val sections: List<Section> = emptyList(),
    val notes: List<VoiceNote> = emptyList(),
) {
    fun addMark(atMs: Long, note: String = "") = copy(marks = (marks + Mark(newId(), atMs, note)).sortedBy { it.atMs })
    fun editMark(id: String, note: String) = copy(marks = marks.map { if (it.id == id) it.copy(note = note) else it })
    fun removeMark(id: String) = copy(marks = marks.filterNot { it.id == id })

    fun addSection(atMs: Long, title: String) = copy(sections = (sections + Section(newId(), atMs, title)).sortedBy { it.atMs })
    fun renameSection(id: String, title: String) = copy(sections = sections.map { if (it.id == id) it.copy(title = title) else it })
    fun removeSection(id: String) = copy(sections = sections.filterNot { it.id == id })

    fun addNote(atMs: Long, durationMs: Long, fileName: String) = copy(notes = (notes + VoiceNote(newId(), atMs, durationMs, fileName)).sortedBy { it.atMs })
    fun removeNote(id: String) = copy(notes = notes.filterNot { it.id == id })

    /** The section that is running at [ms], or null before the first one. */
    fun sectionAt(ms: Long): Section? = sections.lastOrNull { it.atMs <= ms }

    fun isEmpty() = marks.isEmpty() && sections.isEmpty() && notes.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("marks", JSONArray().also { a -> marks.forEach { a.put(JSONObject().put("id", it.id).put("at", it.atMs).put("note", it.note)) } })
        put("sections", JSONArray().also { a -> sections.forEach { a.put(JSONObject().put("id", it.id).put("at", it.atMs).put("title", it.title)) } })
        put("notes", JSONArray().also { a -> notes.forEach { a.put(JSONObject().put("id", it.id).put("at", it.atMs).put("dur", it.durationMs).put("file", it.fileName)) } })
    }

    companion object {
        private fun newId() = UUID.randomUUID().toString().take(8)

        fun fromJson(o: JSONObject): Review {
            fun <T> list(name: String, make: (JSONObject) -> T): List<T> {
                val a = o.optJSONArray(name) ?: return emptyList()
                return (0 until a.length()).mapNotNull { runCatching { make(a.getJSONObject(it)) }.getOrNull() }
            }
            return Review(
                marks = list("marks") { Mark(it.getString("id"), it.getLong("at"), it.optString("note")) }.sortedBy { it.atMs },
                sections = list("sections") { Section(it.getString("id"), it.getLong("at"), it.optString("title")) }.sortedBy { it.atMs },
                notes = list("notes") { VoiceNote(it.getString("id"), it.getLong("at"), it.getLong("dur"), it.getString("file")) }.sortedBy { it.atMs },
            )
        }
    }
}

/** One small JSON file per recording (plus a folder for its voice notes), written atomically. */
class ReviewStore(private val dir: File) {
    fun load(id: Long): Review = runCatching { Review.fromJson(JSONObject(file(id).readText())) }.getOrDefault(Review())

    fun save(id: Long, review: Review) {
        dir.mkdirs()
        val tmp = File(dir, "$id.json.tmp")
        tmp.writeText(review.toJson().toString())
        if (!tmp.renameTo(file(id))) { file(id).delete(); tmp.renameTo(file(id)) }
    }

    fun noteFile(id: Long, name: String): File = File(notesDir(id), name).also { it.parentFile?.mkdirs() }

    fun forget(id: Long) {
        file(id).delete()
        notesDir(id).deleteRecursively()
    }

    private fun file(id: Long) = File(dir, "$id.json")
    private fun notesDir(id: Long) = File(dir, "notes-$id")
}

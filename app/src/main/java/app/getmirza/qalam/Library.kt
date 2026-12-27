package app.getmirza.qalam

/**
 * A library: a group of files (owner, 4 Nov). Later the user chats with the files of a library, and may have
 * several (a project, a course). For now there is one, «کتابخانهٔ اصلی», and every file is in it; a file that
 * names no library is in the main one, so nothing has to move when more libraries come.
 *
 * The active library is the one new files go into and the «کتابخانه» page shows.
 */
data class Library(val id: String, private val fa: String, private val en: String) {
    /** The name in the app's language. */
    val name: String get() = tr(fa, en)

    companion object {
        const val MAIN_ID = "main"
        val MAIN = Library(MAIN_ID, "کتابخانه‌ی اصلی", "Main library")

        /** The library in use: today always the main one. */
        fun active(prefs: Prefs): Library = if (prefs.activeLibrary == MAIN_ID) MAIN else MAIN
    }
}

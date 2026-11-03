package app.getmirza.qalam

/**
 * Links in what the user pasted or shared, and which server reader each one goes to (the same split as the bot):
 * YouTube → its subtitles (`/youtube`), an X or Instagram post → its video's speech, or the post's text when it has
 * no video (`/transcribes`), anything else → the page's text (`/webpages`). Pure, so the unit tests cover it.
 */
object SourceLinks {
    enum class Reader(val path: String) {
        YOUTUBE("/youtube"),
        SOCIAL("/transcribes"),
        PAGE("/webpages"),
    }

    private val url = Regex("""https?://[^\s<>"«»]+""", RegexOption.IGNORE_CASE)

    /** The first web address in [text] (a shared text is often "title https://…"), without trailing punctuation. */
    fun firstUrl(text: String?): String? =
        text?.let { url.find(it)?.value?.trimEnd('.', ',', '،', ')', ']', '!', '?', '؟', ';', ':', '\'') }?.takeIf { it.length > 10 }

    fun reader(link: String): Reader {
        val host = host(link)
        val path = link.substringAfter(host, "").lowercase()
        return when {
            host == "youtu.be" || host.endsWith("youtube.com") -> Reader.YOUTUBE
            (host.endsWith("x.com") || host.endsWith("twitter.com")) && "/status/" in path -> Reader.SOCIAL
            host.endsWith("instagram.com") && Regex("^/(reel|reels|p|tv|stories)/").containsMatchIn(path) -> Reader.SOCIAL
            else -> Reader.PAGE
        }
    }

    /** "www.youtube.com" → "youtube.com"; the name shown until the source has a real title. */
    fun host(link: String): String =
        link.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.").removePrefix("m.")
}

/** A source task as the server reports it, with the page's or video's own title when it has one. */
data class SourceTask(val status: TranscribeStatus, val title: String?)

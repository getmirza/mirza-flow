package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which server reader a pasted or shared link goes to, and how the link is found in shared text (step ۲ج). */
class SourceLinksTest {
    @Test
    fun `the link is found inside shared text, without trailing punctuation`() {
        assertEquals("https://youtu.be/abc123", SourceLinks.firstUrl("ببینید این را: https://youtu.be/abc123."))
        assertEquals("https://t.me/mirza/42", SourceLinks.firstUrl("Mirza post\nhttps://t.me/mirza/42"))
        assertEquals("https://example.com/a?b=1", SourceLinks.firstUrl("«https://example.com/a?b=1»"))
        assertNull(SourceLinks.firstUrl("no link here"))
        assertNull(SourceLinks.firstUrl(null))
    }

    @Test
    fun `youtube goes to subtitles`() {
        listOf(
            "https://www.youtube.com/watch?v=abc", "https://youtu.be/abc", "https://m.youtube.com/shorts/abc",
        ).forEach { assertEquals(it, SourceLinks.Reader.YOUTUBE, SourceLinks.reader(it)) }
    }

    @Test
    fun `x and instagram posts go to the video reader`() {
        listOf(
            "https://x.com/someone/status/123", "https://twitter.com/someone/status/123",
            "https://www.instagram.com/reel/abc/", "https://instagram.com/p/abc",
        ).forEach { assertEquals(it, SourceLinks.Reader.SOCIAL, SourceLinks.reader(it)) }
    }

    @Test
    fun `anything else is read as a page`() {
        listOf(
            "https://x.com/someone", "https://www.instagram.com/someone/", "https://t.me/mirza/42",
            "https://www.linkedin.com/posts/abc", "https://getmirza.ir/blog",
        ).forEach { assertEquals(it, SourceLinks.Reader.PAGE, SourceLinks.reader(it)) }
    }

    @Test
    fun `the host is the name shown until there is a title`() {
        assertEquals("youtube.com", SourceLinks.host("https://www.youtube.com/watch?v=abc"))
        assertEquals("t.me", SourceLinks.host("https://t.me/mirza/42"))
        assertEquals("example.com", SourceLinks.host("https://user@example.com:8080/x"))
    }

    @Test
    fun `a source survives being saved and read back`() {
        val item = SourceItem(
            id = 17_000_000_000_001, kind = SourceKind.DOCUMENT, title = "قرارداد", createdSec = 1_790_000_000,
            file = "/data/x.pdf", mime = "application/pdf", fileName = "x.pdf", userTitle = true,
            mediaUrl = "https://getmirza.ir/api/media/v1/f/1", taskPath = "/ocrs", taskUid = "t1", error = "خطا", queued = true,
        )
        assertEquals(item, SourceItem.fromJson(item.toJson()))
    }
}

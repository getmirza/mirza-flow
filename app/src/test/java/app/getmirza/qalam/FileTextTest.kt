package app.getmirza.qalam

import app.getmirza.qalam.FileText.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class FileTextTest {
    private val sentences = listOf("اول.", "دوم.", "سوم.")
    private val starts = longArrayOf(0, 10_000, 20_000)

    private fun kinds(review: Review) = FileText.blocks(sentences, starts, review).map { it.kind }

    @Test fun `without additions the page is just the sentences`() {
        val blocks = FileText.blocks(sentences, starts, Review())
        assertEquals(listOf("اول.", "دوم.", "سوم."), blocks.map { it.text })
        assertEquals(listOf(0, 1, 2), blocks.map { it.index })
    }

    @Test fun `a mark sits after the sentence being spoken`() {
        val review = Review().addMark(12_000, "مهم")
        assertEquals(listOf(Kind.SENTENCE, Kind.SENTENCE, Kind.MARK, Kind.SENTENCE), kinds(review))
    }

    @Test fun `a mark at the very start follows the first sentence`() {
        val blocks = FileText.blocks(sentences, starts, Review().addMark(0))
        assertEquals(listOf(Kind.SENTENCE, Kind.MARK, Kind.SENTENCE, Kind.SENTENCE), blocks.map { it.kind })
    }

    @Test fun `a section title comes before the sentence it starts`() {
        val review = Review().addSection(10_000, "بودجه")
        assertEquals(listOf(Kind.SENTENCE, Kind.SECTION, Kind.SENTENCE, Kind.SENTENCE), kinds(review))
    }

    @Test fun `things after the last sentence go at the end, in time order`() {
        val review = Review().addMark(40_000, "ب").addNote(30_000, 2_000, "n.m4a").addSection(50_000, "پایان")
        assertEquals(
            listOf(Kind.SENTENCE, Kind.SENTENCE, Kind.SENTENCE, Kind.NOTE, Kind.MARK, Kind.SECTION),
            kinds(review),
        )
    }

    @Test fun `with no text the additions are still listed`() {
        val review = Review().addMark(5_000, "x")
        assertEquals(listOf(Kind.MARK), FileText.blocks(emptyList(), LongArray(0), review).map { it.kind })
    }

    @Test fun `the id of the mark is kept so a tap can find it`() {
        val review = Review().addMark(5_000, "x")
        val block = FileText.blocks(sentences, starts, review).first { it.kind == Kind.MARK }
        assertEquals(review.marks.single().id, block.ref)
    }
}

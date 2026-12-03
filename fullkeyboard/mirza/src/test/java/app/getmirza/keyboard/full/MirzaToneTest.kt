package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaTone.Descriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * K3 «لحن‌یاد» (spec ص۹; principle 2: the tone belongs to the person): what the phone counts in the person's own
 * typing, and the short description it makes of it. Counts only, never the text; a fixed vocabulary of descriptors,
 * so nothing the person wrote can reach the server inside a profile. Plain Kotlin; the keyboard service and the
 * settings page are in MirzaToneServiceTest.
 */
class MirzaToneTest {
    private fun counts(text: String, times: Int = 1) = MirzaTone.Counts().apply { repeat(times) { add(MirzaTone.count(text)) } }

    @Test
    fun `K3-1 colloquial and formal words are told apart, with or without the half-space`() {
        val spoken = MirzaTone.count("می‌خوام برم خونه. میخوام بگم که نمیشه. اگه بشه میام.")
        assertEquals(3, spoken[MirzaTone.SENTENCES])
        assertTrue("colloquial counted: ${spoken[MirzaTone.COLLOQUIAL]}", spoken[MirzaTone.COLLOQUIAL] >= 6)
        assertEquals(0, spoken[MirzaTone.FORMAL])
        val written = MirzaTone.count("می‌خواهم به خانه بروم. این کار ممکن نیست و نمی‌شود. اگر بشود می‌آیم.")
        assertTrue("formal counted: ${written[MirzaTone.FORMAL]}", written[MirzaTone.FORMAL] >= 4)
        assertEquals(0, written[MirzaTone.COLLOQUIAL])
    }

    @Test
    fun `K3-2 sentences, words, end marks, exclamations and emoji are counted`() {
        val c = MirzaTone.count("سلام! خوبی؟ من فردا میام\nباشه 😀😀")
        assertEquals(4, c[MirzaTone.SENTENCES])
        assertEquals(6, c[MirzaTone.WORDS])
        assertEquals("«!» and «؟» end a sentence with a mark", 2, c[MirzaTone.MARKED])
        assertEquals(1, c[MirzaTone.EXCLAIMS])
        assertEquals(2, c[MirzaTone.EMOJI])
    }

    @Test
    fun `K3-3 greetings and thanks come from a fixed list, the longest match first`() {
        val c = counts("سلام علیکم. وقت بخیر. سلام خوبی. مرسی. دمت گرم. ممنونم. سپاسگزارم")
        assertEquals(1, c[MirzaTone.indexOf(Descriptor.GREET_SALAM_ALEYKOM)])
        assertEquals("«سلام علیکم» is not also «سلام»", 1, c[MirzaTone.indexOf(Descriptor.GREET_SALAM)])
        assertEquals(1, c[MirzaTone.indexOf(Descriptor.GREET_VAGHT_BEKHEYR)])
        assertEquals(1, c[MirzaTone.indexOf(Descriptor.THANKS_MERCI)])
        assertEquals(1, c[MirzaTone.indexOf(Descriptor.THANKS_DAMET_GARM)])
        assertEquals(1, c[MirzaTone.indexOf(Descriptor.THANKS_MAMNOON)])
        assertEquals(1, c[MirzaTone.indexOf(Descriptor.THANKS_SEPAS)])
        // A word that is not on the list is not kept in any form: the counts have no room for it.
        assertEquals(MirzaTone.SIZE, c.values().size)
    }

    @Test
    fun `K3-4 too little typing gives no description at all`() {
        val few = counts("می‌خوام برم خونه 😀", MirzaTone.MIN_SENTENCES - 1)
        assertFalse(few.enough)
        assertNull(few.profile())
        assertEquals(emptyList<Descriptor>(), few.descriptors())
        val enough = counts("می‌خوام برم خونه 😀", MirzaTone.MIN_SENTENCES)
        assertTrue(enough.enough)
    }

    @Test
    fun `K3-5 a friendly chat reads «خودمانی، جمله‌های کوتاه، با شکلک»`() {
        val c = counts("سلام خوبی\nمی‌خوام برم خونه 😀\nمرسی که گفتی", 10)
        val got = c.descriptors()
        assertEquals(
            listOf(Descriptor.COLLOQUIAL, Descriptor.SHORT_SENTENCES, Descriptor.EMOJI, Descriptor.NO_END_MARK, Descriptor.GREET_SALAM, Descriptor.THANKS_MERCI),
            got,
        )
        assertTrue("plain Persian: ${c.summary()}", c.summary()!!.startsWith("خودمانی، جمله‌های کوتاه، با شکلک"))
        assertEquals("colloquial,short_sentences,emoji,no_end_mark,greet_salam,thanks_merci", c.profile())
    }

    @Test
    fun `K3-6 formal office writing reads «رسمی» with long sentences, full stops and no emoji`() {
        val c = counts("با سلام و احترام، به اطلاع می‌رساند که جلسهٔ فردا ساعت ده در دفتر مرکزی برگزار می‌شود و حضور همه لازم است. اگر پرسشی هست بگویید.", 12)
        val got = c.descriptors()
        for (d in listOf(Descriptor.FORMAL, Descriptor.NO_EMOJI, Descriptor.END_MARK)) assertTrue("$d in $got", d in got)
        assertFalse(Descriptor.COLLOQUIAL in got)
        assertFalse(Descriptor.SHORT_SENTENCES in got)
    }

    @Test
    fun `K3-7 a profile is only words of the fixed vocabulary and never longer than 300 characters`() {
        val wires = Descriptor.entries.map { it.wire }.toSet()
        assertEquals("no two descriptors share a word", Descriptor.entries.size, wires.size)
        for (w in wires) assertTrue("«$w» is a plain key", Regex("[a-z_]+").matches(w))
        // The longest description there can be: one of each kind.
        val everything = MirzaTone.Counts().apply {
            repeat(11) { add(MirzaTone.count("سلام علیکم! می‌خوام بگم دمت گرم 😀!")) }
            repeat(20) { add(MirzaTone.count("میخوام!")) }
        }
        assertEquals("one of each kind: ${everything.descriptors()}", 7, everything.descriptors().size)
        val profile = everything.profile()!!
        assertTrue("$profile is ${profile.length} long", profile.length <= MirzaTone.MAX_PROFILE_CHARS)
        assertEquals(300, MirzaTone.MAX_PROFILE_CHARS)
        for (part in profile.split(",")) assertTrue("«$part» is in the vocabulary", part in wires)
        // What the person typed is in no part of it.
        for (word in listOf("میخوام", "می‌خوام", "سلام", "دمت")) assertFalse(word in profile)
    }

    @Test
    fun `K3-8 the counts stay bounded - past the cap every count halves, so old typing weighs less`() {
        val c = counts("می‌خوام برم.", MirzaTone.DECAY_AT)
        assertEquals(MirzaTone.DECAY_AT, c[MirzaTone.SENTENCES])
        c.add(MirzaTone.count("می‌خواهم بروم."))
        assertTrue("halved: ${c[MirzaTone.SENTENCES]}", c[MirzaTone.SENTENCES] <= MirzaTone.DECAY_AT / 2 + 1)
        // Enough new formal typing now outweighs the old colloquial typing.
        repeat(MirzaTone.DECAY_AT) { c.add(MirzaTone.count("می‌خواهم بروم.")) }
        assertTrue(Descriptor.FORMAL in c.descriptors())
        assertTrue("never above the cap: ${c[MirzaTone.SENTENCES]}", c[MirzaTone.SENTENCES] <= MirzaTone.DECAY_AT)
    }

    @Test
    fun `K3-9 typing left untouched for months fades`() {
        val c = counts("می‌خوام برم.", 100)
        c.age(days = MirzaTone.HALF_LIFE_DAYS - 1)
        assertEquals(100, c[MirzaTone.SENTENCES])
        c.age(days = MirzaTone.HALF_LIFE_DAYS)
        assertEquals(50, c[MirzaTone.SENTENCES])
        c.age(days = MirzaTone.HALF_LIFE_DAYS * 40)
        assertEquals(0, c[MirzaTone.SENTENCES])
        assertNull(c.profile())
    }

    @Test
    fun `K3-10 counts are saved and read back as numbers only`() {
        val c = counts("سلام! می‌خوام برم خونه 😀", 3)
        val saved = c.encode()
        assertTrue("numbers and commas only: $saved", Regex("[0-9,]+").matches(saved))
        assertEquals(c.values().toList(), MirzaTone.Counts.decode(saved)!!.values().toList())
        for (broken in listOf("", "x", "1,2", "1,-2," + "0,".repeat(MirzaTone.SIZE).trimEnd(','))) assertNull("«$broken»", MirzaTone.Counts.decode(broken))
    }

    @Test
    fun `K3-11 the typing buffer is bounded, follows backspace and gives its text once`() {
        val b = MirzaTone.Buffer()
        "سلام".forEach { b.key(it.code) }
        b.delete() // «سلا»
        b.key(0x1F600) // an emoji from a key
        b.delete() // the whole emoji goes, not half of it
        b.key(' '.code)
        b.word("خوبی", space = true) // a picked or swiped word and its automatic space
        b.deleteWord() // the first backspace after it takes the word and that space
        b.text("😀")
        assertEquals("سلا 😀", b.take())
        assertEquals("taken once", "", b.take())
        repeat(MirzaTone.MAX_BUFFER * 2) { b.key('ا'.code) }
        b.text("x".repeat(MirzaTone.MAX_BUFFER))
        assertEquals(MirzaTone.MAX_BUFFER, b.take().length)
        "راز".forEach { b.key(it.code) }
        b.clear()
        assertEquals("", b.take())
    }
}

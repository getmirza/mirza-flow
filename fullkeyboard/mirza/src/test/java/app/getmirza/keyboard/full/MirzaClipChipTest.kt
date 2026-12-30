package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ک۳ and م۵: the «ready» chip in the top bar for what was just copied. */
class MirzaClipChipTest {
    private val fresh = MirzaClipChip.FRESH_MS

    private fun clip(text: String, at: Long = 0, sensitive: Boolean = false) = MirzaClipChip.Clip(text, at, sensitive)

    @Test
    fun `a new copy shows the chip, one paste hides it`() {
        val chip = MirzaClipChip()
        val shown = chip.onCopied(clip("سلام دنیا"), now = 0, privateMode = false)
        assertNotNull(shown)
        assertEquals("سلام دنیا", chip.pasteText())
        chip.onUsed()
        assertNull(chip.shown)
        // Opening the keyboard again with the same clip does not bring it back.
        assertNull(chip.onOpen(clip("سلام دنیا"), now = 10, privateMode = false))
    }

    @Test
    fun `opening the keyboard with a fresh clip shows it, an old one does not`() {
        assertNotNull(MirzaClipChip().onOpen(clip("x", at = 1_000), now = 1_000 + fresh - 1, privateMode = false))
        assertNull(MirzaClipChip().onOpen(clip("x", at = 1_000), now = 1_000 + fresh, privateMode = false))
        assertNull(MirzaClipChip().onOpen(null, now = 0, privateMode = false))
        // A clip time in the future (another clock): treated as old, not shown forever.
        assertNull(MirzaClipChip().onOpen(clip("x", at = 5_000), now = 1_000, privateMode = false))
    }

    @Test
    fun `typing hides the chip and it stays hidden for that clip`() {
        val chip = MirzaClipChip()
        chip.onCopied(clip("x"), now = 0, privateMode = false)
        chip.onTyping()
        assertNull(chip.shown)
        assertNull(chip.onOpen(clip("x"), now = 1, privateMode = false))
        // A new copy shows again.
        assertNotNull(chip.onCopied(clip("y", at = 2), now = 2, privateMode = false))
    }

    @Test
    fun `an emptied field brings the typed-over chip back, never a used one`() {
        val chip = MirzaClipChip()
        chip.onCopied(clip("x"), now = 0, privateMode = false)
        chip.onTyping()
        assertTrue(chip.takeTypedOver())
        assertNotNull(chip.onOpen(clip("x"), now = 1, privateMode = false))
        chip.onUsed()
        assertFalse(chip.takeTypedOver())
        assertNull(chip.onOpen(clip("x"), now = 2, privateMode = false))
    }

    @Test
    fun `the chip goes away after a short time`() {
        val chip = MirzaClipChip()
        chip.onCopied(clip("x", at = 0), now = 0, privateMode = false)
        assertTrue(chip.onTick(now = fresh - 1) != null)
        assertNull(chip.onTick(now = fresh))
    }

    @Test
    fun `private mode shows no chip`() {
        assertNull(MirzaClipChip().onCopied(clip("x"), now = 0, privateMode = true))
        assertNull(MirzaClipChip().onOpen(clip("x"), now = 0, privateMode = true))
        // Private mode ends while the same clip is still fresh: no chip either.
        val chip = MirzaClipChip()
        chip.onCopied(clip("x"), now = 0, privateMode = true)
        assertNull(chip.onOpen(clip("x"), now = 1, privateMode = false))
    }

    @Test
    fun `a password clip never shows its content`() {
        val chip = MirzaClipChip()
        val shown = chip.onCopied(clip("my-secret-pass", sensitive = true), now = 0, privateMode = false)!!
        assertTrue(shown.masked)
        assertFalse(shown.label.contains("secret"))
        // It can still be pasted with one tap.
        assertEquals("my-secret-pass", chip.pasteText())
    }

    @Test
    fun `the label is one short line, and a code message shows the code`() {
        assertEquals("خط اول خط دوم", MirzaClipChip.label("خط اول\nخط دوم", ClipKind.TEXT, masked = false))
        assertEquals(MirzaClipChip.MAX_LABEL + 1, MirzaClipChip.label("ا".repeat(100), ClipKind.TEXT, masked = false).length)
        assertTrue(MirzaClipChip.label("ا".repeat(100), ClipKind.TEXT, masked = false).endsWith("…"))
        assertEquals("582913", MirzaClipChip.label("کد تأیید شما: ۵۸۲۹۱۳\nبانک ملت", ClipKind.CODE, masked = false))
        assertEquals("••••••", MirzaClipChip.label("pass", ClipKind.TEXT, masked = true))
    }
}

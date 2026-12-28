package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.Lang
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 7 Dec 2026:
 * 1. Every AI option on the keyboard's «میرزا» row shows an icon above its label (matching the «…» row) and keeps
 *    its screen-reader description across Light, Dark, High-Contrast Light, and High-Contrast Dark palettes.
 * 2. The AI translation option is labelled «ترجمه» (EN: «Translate») instead of «انگلیسی», while keeping `wire = "english"`.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaAiIconsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun all(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())

    private fun aiChips(bar: MirzaTopBar): List<TextView> =
        all(bar.view).filterIsInstance<TextView>().filter { it.tag == MirzaTopBar.AI_ENTRY_TAG }

    @Test
    fun `every AI option has a top icon, screen-reader name, and expected tint across all palettes`() {
        val palettes = listOf(
            TopBarPalette.LIGHT,
            TopBarPalette.DARK,
            TopBarPalette.HIGH_CONTRAST_LIGHT,
            TopBarPalette.HIGH_CONTRAST_DARK,
        )
        for (palette in palettes) {
            val bar = MirzaTopBar(
                context,
                palette,
                onToolbarAction = {},
                onOverflowAction = {},
                ownToneOffered = { true },
            )
            val chips = aiChips(bar)
            val byText = { label: String -> chips.single { it.text.toString() == label } }

            // None of the AI chips still carry the old «انگلیسی» label.
            assertFalse("old «انگلیسی» label removed", chips.any { it.text.toString() == "انگلیسی" })

            // Main AI row actions: مرتب کن، لحن، ترجمه، ویراستاری + برگردان
            val mainLabels = listOf(
                tr("مرتب کن", "Tidy"),
                tr("لحن", "Tone"),
                tr("ترجمه", "Translate"),
                tr("ویراستاری", "Proofread"),
                tr("برگردان", "Undo"),
            )
            for (label in mainLabels) {
                val chip = byText(label)
                val icon = chip.compoundDrawablesRelative[1]
                assertNotNull("«$label» has an icon above its label", icon)
                assertTrue("«$label» icon bounds non-empty", icon!!.bounds.width() > 0 && icon.bounds.height() > 0)
                assertEquals("«$label» tint matches palette.icon", palette.icon, chip.compoundDrawableTintList?.defaultColor)
                assertFalse("«$label» has screen-reader name", chip.contentDescription.isNullOrBlank())
            }

            // Five tone choices: رسمی، دوستانه، کوتاه‌تر، محاوره ↔ نوشتاری، مثل خودم
            for (tone in MirzaRewrite.TONES + MirzaRewrite.OWN) {
                val chip = byText(tone.label)
                val icon = chip.compoundDrawablesRelative[1]
                assertNotNull("tone «${tone.label}» has top icon", icon)
                assertTrue("tone «${tone.label}» icon bounds non-empty", icon!!.bounds.width() > 0)
                assertEquals("tone «${tone.label}» tint", palette.icon, chip.compoundDrawableTintList?.defaultColor)
                assertFalse("tone «${tone.label}» screen-reader name", chip.contentDescription.isNullOrBlank())
            }

            // Proposal actions: بگذار (accent), نه / متن فارسی (icon)
            val accept = byText(tr("بگذار", "Use it"))
            assertNotNull("accept has top icon", accept.compoundDrawablesRelative[1])
            assertEquals("accept tint uses palette.accent", palette.accent, accept.compoundDrawableTintList?.defaultColor)
            assertFalse(accept.contentDescription.isNullOrBlank())

            val reject = byText(tr("نه", "No"))
            assertNotNull("reject has top icon", reject.compoundDrawablesRelative[1])
            assertEquals("reject tint uses palette.icon", palette.icon, reject.compoundDrawableTintList?.defaultColor)
            assertFalse(reject.contentDescription.isNullOrBlank())

            bar.showProposal(hasRewrite = true, usePersian = true)
            assertEquals(tr("متن فارسی", "Use Persian"), reject.text.toString())
            assertEquals(tr("متن فارسی", "Use Persian"), reject.contentDescription.toString())
            assertNotNull("usePersian keeps close icon", reject.compoundDrawablesRelative[1])

            // Server button: SIGN_IN / CANCEL / NONE
            bar.setAiState(ServerActionState.messageOf(ServerActionState.Outcome.SIGNED_OUT), canRestore = false, button = ServerActionState.Button.SIGN_IN)
            val signInBtn = byText(ServerActionState.Button.SIGN_IN.label)
            assertNotNull("SIGN_IN has top icon", signInBtn.compoundDrawablesRelative[1])
            assertEquals("SIGN_IN tint uses palette.accent", palette.accent, signInBtn.compoundDrawableTintList?.defaultColor)
            assertEquals(ServerActionState.Button.SIGN_IN.label, signInBtn.contentDescription.toString())

            bar.setAiState(ServerActionState.messageOf(ServerActionState.Outcome.RUNNING), canRestore = false, button = ServerActionState.Button.CANCEL)
            val cancelBtn = byText(ServerActionState.Button.CANCEL.label)
            assertNotNull("CANCEL has top icon", cancelBtn.compoundDrawablesRelative[1])
            assertEquals("CANCEL tint uses palette.accent", palette.accent, cancelBtn.compoundDrawableTintList?.defaultColor)
            assertEquals(ServerActionState.Button.CANCEL.label, cancelBtn.contentDescription.toString())

            bar.setAiState(null, canRestore = false, button = ServerActionState.Button.NONE)
            // The language chips are empty until «ترجمه» opens them; the server button is the one with no icon.
            val clearedBtn = chips.single { it.text.isEmpty() && it.compoundDrawablesRelative[1] == null }
            assertNull("NONE clears server button icon", clearedBtn.compoundDrawablesRelative[1])
        }
    }

    @Test
    fun `translation rewrite keeps wire protocol english and uses localized translate label`() {
        assertEquals("english", MirzaRewrite.ENGLISH.wire)
        val prev = AppLanguage.current
        try {
            AppLanguage.current = Lang.FA
            assertEquals("ترجمه", MirzaRewrite.ENGLISH.label)
            AppLanguage.current = Lang.EN
            assertEquals("Translate", MirzaRewrite.ENGLISH.label)
        } finally {
            AppLanguage.current = prev
        }
    }
}

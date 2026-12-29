package app.getmirza.keyboard.full

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Card 114 (feedback video, 14 Azar 1405): with an empty field «مرتب کن» put «اول چیزی بنویسید» in the «میرزا» row, and the
 * line stayed (50 s in the video) and hid «لحن», «ترجمه» and «فهرست»; «مرتب کن» jumped between the two states. Now the
 * hint goes away by itself after [MirzaTopBar.AI_HINT_MS], and «مرتب کن» keeps its place.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaAiHintFadeTest {
    private val hint = "اول چیزی بنویسید"

    private fun textViews(group: ViewGroup): List<TextView> = (0 until group.childCount).flatMap {
        when (val child = group.getChildAt(it)) {
            is TextView -> listOf(child)
            is ViewGroup -> textViews(child)
            else -> emptyList()
        }
    }

    private fun shown(bar: MirzaTopBar, text: String) =
        textViews(bar.view).any { it.text.toString() == text && it.visibility == View.VISIBLE && (it.parent as View).visibility == View.VISIBLE }

    private fun laid(bar: MirzaTopBar) {
        bar.view.measure(
            View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(46, View.MeasureSpec.EXACTLY),
        )
        bar.view.layout(0, 0, 360, 46)
    }

    private fun tidyBounds(bar: MirzaTopBar): Pair<Int, Int> {
        laid(bar)
        val tidy = textViews(bar.view).single { it.text.toString() == "مرتب کن" }
        return tidy.left to tidy.right
    }

    @Test
    fun `the empty-field hint goes away by itself and the rewrites come back`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
        val before = tidyBounds(bar)
        assertTrue("the rewrites show before the tap", shown(bar, "لحن"))

        bar.setAiState(hint, canRestore = false, fadeAfterMs = MirzaTopBar.AI_HINT_MS)
        assertTrue("the hint shows", shown(bar, hint))
        assertFalse("«مرتب کن» gives way while the hint shows (owner, 20 Dec 2026)", shown(bar, "مرتب کن"))

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MirzaTopBar.AI_HINT_MS - 100))
        assertTrue("still there just before the time", shown(bar, hint))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertFalse("the hint is gone", shown(bar, hint))
        for (label in listOf("مرتب کن", "لحن", "ترجمه", "ویراستاری")) assertTrue("«$label» is back", shown(bar, label))
        val after = tidyBounds(bar)
        assertTrue("«مرتب کن» in the same place again (±1 px of weight rounding)", kotlin.math.abs(before.first - after.first) <= 1 && kotlin.math.abs(before.second - after.second) <= 1)
    }

    @Test
    fun `every hint with nothing to do goes away by itself`() {
        // Card 114 follow-up: «متن مرتب بود» and «متن عوض شد؛ دوباره بزنید» stayed like «اول چیزی بنویسید» did.
        val source = java.io.File("src/main/java/app/getmirza/keyboard/full/MirzaFullKeyboardService.kt").readText()
        for (line in listOf(hint, "متن مرتب بود", "متن عوض شد؛ دوباره بزنید")) {
            val calls = Regex("""setAiState\(tr\("${Regex.escape(line)}"[^\n]*""").findAll(source).map { it.value }.toList()
            assertTrue("«$line» is shown somewhere", calls.isNotEmpty())
            for (call in calls) assertTrue("«$line» fades: $call", "fadeAfterMs = MirzaTopBar.AI_HINT_MS" in call)
        }
    }

    @Test
    fun `a newer state is not cleared by the old hint's timer`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
        bar.setAiState(hint, canRestore = false, fadeAfterMs = MirzaTopBar.AI_HINT_MS)
        bar.setAiState(MirzaPrivacy.TIDY_RUNNING, canRestore = false, button = ServerActionState.Button.CANCEL)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MirzaTopBar.AI_HINT_MS * 2))
        laid(bar)
        assertTrue("the running line stays", shown(bar, MirzaPrivacy.TIDY_RUNNING))
    }
}

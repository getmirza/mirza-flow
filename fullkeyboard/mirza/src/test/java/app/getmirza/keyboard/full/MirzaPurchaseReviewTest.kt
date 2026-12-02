package app.getmirza.keyboard.full

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.getmirza.keyboard.KeyboardActivity
import app.getmirza.keyboard.KeyboardPlansCard
import app.getmirza.keyboard.SitePurchase
import app.getmirza.keyboard.SubscriptionPlan
import app.getmirza.keyboard.TapGate
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Prefs
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Review of alpha53 (1 Dec): «خرید» on the site build could stop working for the life of the process (finding 3),
 * a double tap could start two purchases (finding 2), and a saved finished onboarding step left an empty page over the
 * voice keyboard's home (finding 4).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaPurchaseReviewTest {
    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    /** Keeps the jobs; [drop] forgets them, as `shutdownNow()` does when the page closes. */
    private class Held : Executor {
        val jobs = ArrayList<Runnable>()
        override fun execute(command: Runnable) { jobs += command }
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun tap(root: View, label: String) = all(root).first { it is TextView && it.text.toString() == label }.performClick()

    @After fun clean() {
        val prefs = Prefs(activity())
        prefs.onboardingStep = ""
        prefs.onboardingCompleted = false
        KeyboardSettingsExtras.sections = null
    }

    @Test fun `site build - a page closed while its link was being fetched does not stop «خرید» on the next page`() {
        val first = activity()
        val api = MirzaApi(Prefs(first))
        val io = Held()
        SitePurchase.open(first, api, io, "dictation_1h_monthly")
        assertEquals(1, io.jobs.size)
        SitePurchase.open(first, api, io, "dictation_1h_monthly")
        assertEquals("the same page asks once at a time", 1, io.jobs.size)
        // The page closes; its executor drops the job (shutdownNow), so the job never runs.
        first.finish()
        val next = activity()
        val io2 = Held()
        SitePurchase.open(next, api, io2, "dictation_1h_monthly")
        assertEquals("the next page asks again", 1, io2.jobs.size)
    }

    @Test fun `site build - a job the executor refuses does not leave «خرید» stuck`() {
        val page = activity()
        val api = MirzaApi(Prefs(page))
        SitePurchase.open(page, api, Executor { throw RejectedExecutionException("closed") }, "dictation_1h_monthly")
        val io = Held()
        SitePurchase.open(page, api, io, "dictation_1h_monthly")
        assertEquals(1, io.jobs.size)
    }

    @Test fun `a double tap on «خرید» starts one purchase`() {
        var now = 50_000L
        val bought = ArrayList<SubscriptionPlan>()
        val plans = KeyboardPlansCard(activity(), store = "bazaar", gate = TapGate { now }, buy = { bought += it })
        tap(plans.view, "خرید")
        tap(plans.view, "خرید")
        assertEquals(1, bought.size)
        now += 5_000
        tap(plans.view, "خرید")
        assertEquals(2, bought.size)
    }

    @Test fun `voice keyboard - a saved finished onboarding step opens home with no empty page over it`() {
        KeyboardSettingsExtras.sections = null // the voice keyboard: home is the app's own page, not Settings
        val prefs = Prefs(activity())
        prefs.onboardingCompleted = false
        prefs.onboardingStep = "DONE"
        val page = Robolectric.buildActivity(KeyboardActivity::class.java).setup().get()
        assertTrue(prefs.onboardingCompleted)
        val field = KeyboardActivity::class.java.getDeclaredField("onboarding").apply { isAccessible = true }
        assertNull("no onboarding page is kept over home", field.get(page))
        val content = KeyboardActivity::class.java.getDeclaredField("content").apply { isAccessible = true }.get(page) as ViewGroup
        assertEquals(1, content.childCount)
        assertTrue("home has its own text", all(content.getChildAt(0)).any { it is TextView && it.text.isNotBlank() && it.visibility == View.VISIBLE })
    }
}

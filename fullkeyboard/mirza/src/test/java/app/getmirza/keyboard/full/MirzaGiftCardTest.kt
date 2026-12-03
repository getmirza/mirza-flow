package app.getmirza.keyboard.full

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.getmirza.keyboard.GiftCard
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Prefs
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.time.OffsetDateTime
import java.util.concurrent.Executors
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * The card at the top of the keyboard app's settings (owner, 1 Dec, flow screens 7 and 9): the time left and its end,
 * always the way to «اشتراک‌ها», never a purchase button; orange with a button when little is left.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaGiftCardTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val card = GiftCard(activity, Prefs(activity), MirzaApi(Prefs(activity)), Executors.newSingleThreadExecutor(), onSignIn = {})

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun gift(seconds: Long, days: Long = 6) = DictationSubscription(
        active = true, secondsLeft = seconds,
        expiresAt = OffsetDateTime.now().plusDays(days).toString(), activeSessions = 0, maxSessions = 2, trial = true,
    )

    @Test fun `plenty left shows the gift, the time left and the way to the subscriptions`() {
        card.draw(gift(3480), read = true)
        val t = texts(card.view)
        assertTrue(t.toString(), t.contains("هدیه‌ی ثبت‌نام"))
        assertTrue(t.toString(), t.contains("۵۸ دقیقه مانده"))
        assertTrue(t.toString(), t.any { it.startsWith("تا ") })
        assertTrue(t.toString(), t.contains("دیدن اشتراک‌ها"))
        assertFalse("no purchase on Settings", t.any { it.contains("خرید") })
    }

    @Test fun `little left says so and offers the subscriptions as a button`() {
        card.draw(gift(480), read = true)
        val t = texts(card.view)
        assertTrue(t.toString(), t.contains("هدیه رو به تمام شدن است"))
        assertTrue(t.toString(), t.contains("۸ دقیقه مانده"))
        assertTrue(t.toString(), t.contains("دیدن اشتراک‌ها"))
    }

    @Test fun `no subscription still shows the way to the subscriptions`() {
        card.draw(null, read = true)
        val t = texts(card.view)
        assertTrue(t.toString(), t.contains("دیدن اشتراک‌ها"))
        assertFalse(t.any { it.contains("خرید") })
    }
    // Review of the first-run branch (1 Dec, finding 2): offline chosen when the gift ran out stays on after a
    // purchase, so the paid hours go unused. The card says so and offers the way back; it never switches by itself.
    @Test fun `offline on with time left says so and one tap goes back online`() {
        val prefs = Prefs(activity)
        prefs.useOfflineModel = true
        try {
            card.draw(gift(3480), read = true)
            val t = texts(card.view)
            assertTrue(t.toString(), t.contains("دیکته‌ی آفلاین روشن است"))
            assertTrue("never switched by itself", prefs.useOfflineModel)
            fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
            all(card.view).first { it is TextView && it.text.toString() == "برگشت به آنلاین" }.performClick()
            assertFalse(prefs.useOfflineModel)
            assertFalse(texts(card.view).toString(), texts(card.view).contains("برگشت به آنلاین"))
        } finally {
            prefs.useOfflineModel = false
        }
    }

    @Test fun `offline on without time left offers no way back online`() {
        val prefs = Prefs(activity)
        prefs.useOfflineModel = true
        try {
            card.draw(null, read = true)
            assertFalse(texts(card.view).contains("برگشت به آنلاین"))
        } finally {
            prefs.useOfflineModel = false
        }
    }
}

package app.getmirza.keyboard.full

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import app.getmirza.keyboard.GiftCard
import app.getmirza.keyboard.StatusCard
import app.getmirza.keyboard.StatusKind
import app.getmirza.keyboard.KeyboardPlansCard
import app.getmirza.keyboard.SubscriptionPlan
import app.getmirza.keyboard.SubscriptionsActivity
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Prefs
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.IOException
import java.time.OffsetDateTime
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * «اشتراک‌ها» and the status card on Settings after the owner's phone test (1 Dec, alpha52): «اشتراک فعالی ندارید»
 * three times, an empty «دیکته‌ی آنلاین، ماهانه» card, the old rules and coins, and an empty card while the status loads.
 * Now: one status card (as the approved mockup), three plans and one «خرید», a loading line at once, a failure with
 * «دوباره», and the last known status shown first.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaSubscriptionsPageTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val prefs = Prefs(activity)

    /** Holds the network job until the test runs it, so the card's first look can be seen. */
    private class Held : Executor {
        val jobs = ArrayList<Runnable>()
        override fun execute(command: Runnable) { jobs += command }
        fun runAll() { val now = jobs.toList(); jobs.clear(); now.forEach { it.run() } }
    }

    @Before fun signIn() {
        prefs.accessToken = "token"
        prefs.userId = "user-1"
    }

    @After fun signOut() {
        prefs.accessToken = ""
        prefs.userId = ""
        prefs.subscriptionCache = ""
        prefs.subscriptionEnded = ""
        prefs.useOfflineModel = false
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> if (v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
        else -> emptyList()
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun tap(root: View, label: String) = all(root).first { it is TextView && it.text.toString() == label }.performClick()

    private fun gift(seconds: Long) = DictationSubscription(
        active = true, secondsLeft = seconds, expiresAt = OffsetDateTime.now().plusDays(6).toString(),
        activeSessions = 0, maxSessions = 2, trial = true,
    )

    private val none = DictationSubscription(active = false, secondsLeft = 0, expiresAt = null, activeSessions = 0, maxSessions = null)

    private fun card(io: Executor, onPage: Boolean = false, fetch: () -> DictationSubscription) =
        GiftCard(activity, prefs, MirzaApi(prefs), io, onSignIn = {}, onSubscriptionsPage = onPage, fetch = fetch)

    @Test fun `the card says it is loading at once, never empty`() {
        val io = Held()
        val c = card(io) { none }
        c.refresh()
        val t = texts(c.view)
        assertTrue(t.toString(), t.contains("در حال گرفتن وضعیت…"))
        assertTrue("a turning circle shows the wait", all(c.view).any { it is ProgressBar && it.visibility == View.VISIBLE })
        io.runAll()
        assertFalse(texts(c.view).contains("در حال گرفتن وضعیت…"))
    }

    @Test fun `a failed read says so and «دوباره» asks again`() {
        val io = Held()
        var calls = 0
        val c = card(io) { calls++; if (calls == 1) throw IOException("offline") else none }
        c.refresh(); io.runAll()
        assertTrue(texts(c.view).toString(), texts(c.view).contains("وضعیت گرفته نشد"))
        tap(c.view, "دوباره")
        assertTrue(texts(c.view).contains("در حال گرفتن وضعیت…"))
        io.runAll()
        assertEquals(2, calls)
        assertFalse(texts(c.view).contains("وضعیت گرفته نشد"))
    }

    @Test fun `the last known status shows first, marked while it is read again`() {
        Held().let { io -> card(io) { gift(3480) }.apply { refresh(); io.runAll() } }
        val io = Held()
        val c = card(io) { gift(3000) }
        c.refresh()
        val first = texts(c.view)
        assertTrue(first.toString(), first.contains("۵۸ دقیقه مانده"))
        assertTrue(first.toString(), first.contains("در حال به‌روز کردن…"))
        io.runAll()
        val now = texts(c.view)
        assertTrue(now.toString(), now.contains("۵۰ دقیقه مانده"))
        assertFalse(now.contains("در حال به‌روز کردن…"))
    }

    @Test fun `another account's last status is not shown`() {
        Held().let { io -> card(io) { gift(3480) }.apply { refresh(); io.runAll() } }
        prefs.userId = "user-2"
        val c = card(Held()) { none }
        c.refresh()
        assertFalse(texts(c.view).contains("۵۸ دقیقه مانده"))
        assertTrue(texts(c.view).contains("در حال گرفتن وضعیت…"))
    }

    // ---- The main screen (owner, 3 Dec; replaces the 1 Dec row-caption rule): one status card, always shown ----

    private fun statusCard(io: Executor, onSignedOut: () -> Unit = {}, fetch: () -> DictationSubscription) =
        StatusCard(activity, prefs, MirzaApi(prefs), io, onSignIn = {}, onSignedOut = onSignedOut, fetch = fetch)

    @Test fun `the status card always shows - loading, then the gift with its bar, end date and «جزئیات»`() {
        val io = Held()
        val c = statusCard(io) { gift(2700) }
        c.refresh()
        assertEquals(View.VISIBLE, c.view.visibility)
        assertEquals(StatusKind.LOADING, c.face!!.kind)
        assertTrue(texts(c.view).toString(), texts(c.view).contains("در حال گرفتن وضعیت…"))
        io.runAll()
        assertEquals(View.VISIBLE, c.view.visibility)
        val t = texts(c.view)
        assertTrue(t.toString(), t.contains("هدیه‌ی ثبت‌نام"))
        assertTrue(t.toString(), t.contains("۴۵ دقیقه مانده"))
        assertTrue(t.toString(), t.any { it.startsWith("تا ") })
        assertTrue(t.toString(), t.contains("جزئیات"))
        assertTrue("a bar", all(c.view).any { it is android.widget.ProgressBar && !(it as android.widget.ProgressBar).isIndeterminate })
    }

    @Test fun `while read again the last known status shows, and a failed read keeps it with a note`() {
        Held().let { io -> statusCard(io) { gift(2700) }.apply { refresh(); io.runAll() } }
        val io = Held()
        val c = statusCard(io) { throw IOException("offline") }
        c.refresh()
        assertTrue(texts(c.view).toString(), texts(c.view).contains("۴۵ دقیقه مانده"))
        assertTrue(texts(c.view).toString(), texts(c.view).contains("در حال به‌روز کردن…"))
        io.runAll()
        assertTrue(texts(c.view).toString(), texts(c.view).contains("۴۵ دقیقه مانده"))
        assertTrue(texts(c.view).toString(), texts(c.view).any { it.contains("به‌روز نشد") })
        prefs.subscriptionCache = ""
        val failed = statusCard(Executor { it.run() }) { throw IOException("offline") }.also { it.refresh() }
        assertEquals(StatusKind.FAILED, failed.face!!.kind)
        assertTrue(texts(failed.view).toString(), texts(failed.view).contains("تلاش دوباره"))
    }

    // Hamidi, 2 Dec: the session ended while the status was read (his account was merged): the sign-in, not a dead status.
    @Test fun `a session that ends while the status is read shows the sign-in, not a dead status`() {
        var redrawn = 0
        val c = statusCard(Executor { it.run() }, onSignedOut = { redrawn++ }) {
            MirzaApi(prefs).auth.signOut()
            prefs.sessionEndedNotice = true
            throw app.getmirza.qalam.ApiException(401, "Your session has expired")
        }
        c.refresh()
        assertEquals(1, redrawn)
        assertEquals(StatusKind.SESSION_ENDED, c.face!!.kind)
        assertTrue(texts(c.view).toString(), texts(c.view).contains("ورود"))
        assertFalse(texts(c.view).toString(), texts(c.view).any { it.contains("وضعیت گرفته نشد") })
        prefs.sessionEndedNotice = false
    }

    @Test fun `a low gift warns and offers «خرید», an ended gift offers «خرید», signed out offers «ورود»`() {
        val low = statusCard(Executor { it.run() }) { gift(480) }.also { it.refresh() }
        assertEquals(StatusKind.LOW, low.face!!.kind)
        assertTrue(texts(low.view).toString(), texts(low.view).contains("هدیه رو به تمام شدن است"))
        assertTrue(texts(low.view).toString(), texts(low.view).contains("خرید"))
        statusCard(Executor { it.run() }) { gift(600 + 2000) }.refresh()
        val ended = statusCard(Executor { it.run() }) { none }.also { it.refresh() }
        assertEquals(StatusKind.ENDED, ended.face!!.kind)
        assertTrue(texts(ended.view).toString(), texts(ended.view).contains("هدیه تمام شد"))
        assertTrue(texts(ended.view).toString(), texts(ended.view).contains("خرید بسته‌ی تازه"))
        prefs.accessToken = ""
        val out = statusCard(Executor { it.run() }) { none }.also { it.refresh() }
        assertEquals(View.VISIBLE, out.view.visibility)
        assertEquals(StatusKind.SIGNED_OUT, out.face!!.kind)
        assertTrue(texts(out.view).toString(), texts(out.view).contains("ورود"))
    }

    @Test fun `the whole card is one button with a screen-reader name`() {
        val c = statusCard(Executor { it.run() }) { gift(2700) }.also { it.refresh() }
        assertTrue(c.view.isClickable)
        assertTrue(c.view.contentDescription.toString(), c.view.contentDescription.toString().contains("۴۵ دقیقه مانده"))
    }

    @Test fun `on the page the status reads «الان», the name and what is left`() {
        val c = card(Executor { it.run() }, onPage = true) { gift(3480) }
        c.refresh()
        val t = texts(c.view)
        assertEquals("الان", t[0])
        assertEquals("هدیه‌ی ثبت‌نام", t[1])
        assertTrue(t.toString(), t[2].startsWith("۵۸ دقیقه مانده، تا "))
        val n = card(Executor { it.run() }, onPage = true) { none }
        n.refresh()
        assertEquals(listOf("الان", "اشتراک ندارید", "دیکته‌ی آفلاین و تایپ رایگان است."), texts(n.view))
    }

    @Test fun `the plans card buys the plan that was chosen`() {
        val bought = ArrayList<SubscriptionPlan>()
        var now = 0L
        // Taps a few seconds apart: a double tap starts one purchase (MirzaPurchaseReviewTest).
        val plans = KeyboardPlansCard(activity, store = "bazaar", gate = app.getmirza.keyboard.TapGate { now += 5_000; now }, buy = { bought += it })
        val t = texts(plans.view)
        assertTrue(t.toString(), t.contains("دیکته‌ی آنلاین، ماهانه"))
        assertTrue(t.toString(), t.contains("پرداخت با کافه‌بازار. دیکته‌ی آفلاین و تایپ همیشه رایگان است."))
        assertTrue(t.toString(), t.contains("استفاده‌ی منصفانه"))
        assertFalse(t.toString(), t.any { it.contains("ساعت") })
        tap(plans.view, "استاندارد")
        tap(plans.view, "خرید")
        assertEquals(listOf("dictation_5h_monthly"), bought.map { it.sku })
        tap(plans.view, "حرفه‌ای")
        tap(plans.view, "خرید")
        assertEquals("dictation_10h_monthly", bought.last().sku)
    }

    @Test fun `the site build names its own payment page`() {
        val plans = KeyboardPlansCard(activity, store = "", buy = {})
        assertTrue(texts(plans.view).contains("پرداخت در صفحه‌ی امن میرزا. دیکته‌ی آفلاین و تایپ همیشه رایگان است."))
    }

    @Test fun `the page says the status once, with no rules and no coins`() {
        prefs.accessToken = ""
        val page = Robolectric.buildActivity(SubscriptionsActivity::class.java).setup().get()
        val t = texts(page.window.decorView)
        assertTrue(t.toString(), t.contains("دیکته‌ی آنلاین، ماهانه"))
        // The plans and «اعتبار دلخواه» (20 Dec), one buy button each; only the latter names a price in coins.
        assertEquals(t.toString(), 2, t.count { it == "خرید" })
        assertEquals(t.toString(), 1, t.count { it.contains("سکه") })
        assertFalse(t.toString(), t.any { it.contains("اشتراک فعالی ندارید") })
        assertFalse(t.toString(), t.any { it.startsWith("•") })
        assertEquals(t.toString(), 1, t.count { it == "دیکته‌ی آنلاین، ماهانه" })
    }

    // Merge review, 3 Dec: «the gift ran out» belongs to the account it happened to, like the last known status.
    @Test fun `an ended gift is said only to the account it ended for`() {
        prefs.userId = "user-1"
        prefs.subscriptionEnded = "gift"
        assertEquals("gift", prefs.subscriptionEnded)
        prefs.userId = "user-2"
        assertEquals("", prefs.subscriptionEnded)
        prefs.userId = "user-1"
        assertEquals("gift", prefs.subscriptionEnded)
    }
}

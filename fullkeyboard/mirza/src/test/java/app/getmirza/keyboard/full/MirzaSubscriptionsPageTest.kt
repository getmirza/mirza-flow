package app.getmirza.keyboard.full

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import app.getmirza.keyboard.GiftCard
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

    // ---- Settings (owner, 1 Dec): «اشتراک‌ها» is a row with the status; a card on top only when something needs doing ----

    private fun settingsCard(io: Executor, captions: MutableList<String>, fetch: () -> DictationSubscription) =
        GiftCard(activity, prefs, MirzaApi(prefs), io, onSignIn = {}, onStatus = { captions += it }, fetch = fetch)

    @Test fun `on Settings the status is the row's caption and no card shows in the normal state`() {
        val captions = ArrayList<String>()
        val io = Held()
        val c = settingsCard(io, captions) { gift(2700) }
        c.refresh()
        assertEquals("در حال گرفتن وضعیت…", captions.last())
        assertEquals(View.GONE, c.view.visibility)
        io.runAll()
        assertEquals("هدیه‌ی ثبت‌نام: ۴۵ دقیقه مانده", captions.last())
        assertEquals(View.GONE, c.view.visibility)
        prefs.subscriptionCache = "" // never had one: no «ran out» card (that case is its own test)
        settingsCard(Executor { it.run() }, captions) { none }.also { it.refresh(); assertEquals(View.GONE, it.view.visibility) }
        assertEquals("اشتراک ندارید", captions.last())
        // Hamidi, 2 Dec: «وضعیت گرفته نشد» stood alone with nothing to do. A failure now says how to try again, and the
        // card shows its «دوباره».
        val failed = settingsCard(Executor { it.run() }, captions) { throw IOException("offline") }.also { it.refresh() }
        assertEquals("وضعیت گرفته نشد؛ برای دوباره بزنید", captions.last())
        assertTrue(failed.failed)
        assertEquals(View.VISIBLE, failed.view.visibility)
        assertTrue(texts(failed.view).toString(), texts(failed.view).contains("دوباره"))
    }

    // Review of alpha61, findings 2 and 5: a failed read with a known status says how to try again too, and a read in
    // progress is no failure (a tap on the row then starts no second read).
    @Test fun `a failed read with a known status shows the retry caption, and loading clears the failure`() {
        val captions = ArrayList<String>()
        Held().let { io -> settingsCard(io, captions) { gift(2700) }.apply { refresh(); io.runAll() } }
        val c = settingsCard(Executor { it.run() }, captions) { throw IOException("offline") }
        c.refresh()
        assertEquals("وضعیت گرفته نشد؛ برای دوباره بزنید", captions.last())
        assertTrue(c.failed)
        val held = Held()
        val again = settingsCard(held, captions) { gift(2700) }
        prefs.subscriptionCache = ""
        again.draw(null, read = false)
        assertTrue(again.failed)
        again.refresh()
        assertFalse("loading is no failure", again.failed)
    }

    // Hamidi, 2 Dec (alpha53): his account had been merged into another on 30 Nov, so the sign-in server refused the
    // saved session at the first open (signed_out, refresh_refused). Settings was already drawn signed in, and the
    // status read failed with 401: «وضعیت گرفته نشد» under a signed-in avatar. Now the card notices the sign-out:
    // it shows the sign-in, says the session ended, and tells the page to draw the account again.
    @Test fun `a session that ends while the status is read shows the sign-in, not a dead status`() {
        val captions = ArrayList<String>()
        var redrawn = 0
        val c = GiftCard(activity, prefs, MirzaApi(prefs), Executor { it.run() }, onSignIn = {}, onStatus = { captions += it },
            onSignedOut = { redrawn++ }, fetch = {
                MirzaApi(prefs).auth.signOut()
                prefs.sessionEndedNotice = true
                throw app.getmirza.qalam.ApiException(401, "Your session has expired")
            })
        c.refresh()
        assertEquals(1, redrawn)
        assertEquals("نشست شما تمام شد؛ دوباره وارد شوید", captions.last())
        assertEquals(View.VISIBLE, c.view.visibility)
        assertTrue(texts(c.view).toString(), texts(c.view).contains("ورود"))
        assertFalse(texts(c.view).toString(), texts(c.view).any { it.contains("وضعیت گرفته نشد") })
    }

    @Test fun `on Settings a low gift shows the orange card`() {
        val captions = ArrayList<String>()
        val c = settingsCard(Executor { it.run() }, captions) { gift(480) }
        c.refresh()
        assertEquals(View.VISIBLE, c.view.visibility)
        assertTrue(texts(c.view).contains("هدیه رو به تمام شدن است"))
        assertEquals("هدیه‌ی ثبت‌نام: ۸ دقیقه مانده", captions.last())
    }

    @Test fun `on Settings offline on with time left shows the card with the way back online`() {
        prefs.useOfflineModel = true
        val c = settingsCard(Executor { it.run() }, ArrayList()) { gift(2700) }
        c.refresh()
        assertEquals(View.VISIBLE, c.view.visibility)
        tap(c.view, "برگشت به آنلاین")
        assertFalse(prefs.useOfflineModel)
        assertEquals("the card goes once nothing needs doing", View.GONE, c.view.visibility)
    }

    @Test fun `on Settings a gift that ran out shows the card until the subscriptions page is opened`() {
        settingsCard(Executor { it.run() }, ArrayList()) { gift(600 + 2000) }.refresh()
        val c = settingsCard(Executor { it.run() }, ArrayList()) { none }
        c.refresh()
        assertEquals(View.VISIBLE, c.view.visibility)
        val t = texts(c.view)
        assertTrue(t.toString(), t.contains("هدیه تمام شد"))
        assertTrue(t.toString(), t.contains("دیدن اشتراک‌ها"))
        prefs.subscriptionEnded = "" // what «اشتراک‌ها» does when it opens
        c.refresh()
        assertEquals(View.GONE, c.view.visibility)
    }

    // Hamidi, 2 Dec: signed out, the next step is the sign-in, so the card with its button shows on Settings too.
    @Test fun `signed out, the row invites to sign in and the card offers it`() {
        prefs.accessToken = ""
        val captions = ArrayList<String>()
        val c = settingsCard(Executor { it.run() }, captions) { none }
        c.refresh()
        assertEquals(View.VISIBLE, c.view.visibility)
        assertTrue(texts(c.view).contains("ورود و گرفتن هدیه"))
        assertEquals("با ورود، یک هفته دیکته‌ی رایگان", captions.last())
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
        tap(plans.view, "۵ ساعت در ماه")
        tap(plans.view, "خرید")
        assertEquals(listOf("dictation_5h_monthly"), bought.map { it.sku })
        tap(plans.view, "۱۰ ساعت در ماه")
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
        assertEquals(t.toString(), 1, t.count { it == "خرید" })
        assertFalse(t.toString(), t.any { it.contains("سکه") })
        assertFalse(t.toString(), t.any { it.contains("اشتراک فعالی ندارید") })
        assertFalse(t.toString(), t.any { it.startsWith("•") })
        assertEquals(t.toString(), 1, t.count { it == "دیکته‌ی آنلاین، ماهانه" })
    }
}

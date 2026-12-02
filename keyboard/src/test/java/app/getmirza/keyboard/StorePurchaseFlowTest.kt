package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review of alpha54 (findings 6, 7, 9, 11): the Bazaar and Myket screens run their purchases through [StorePurchaseFlow];
 * here a fake store answers as the store's library would (later, once per call), so the screens' order is checked:
 * restore first, then buy; a failed restore buys nothing and says so; a second tap or a tap during the restore says
 * why nothing happens; a purchase screen that came back without an answer does not block «خرید»; a new plan sent to
 * an open screen is not dropped.
 */
class StorePurchaseFlowTest {
    private class FakeStore : StorePurchaseFlow.Billing<String> {
        val queries = ArrayList<(List<String>?) -> Unit>()
        val launches = ArrayList<Pair<String, (String?) -> Unit>>()
        val handed = ArrayList<Triple<List<String>, Boolean, Boolean>>()
        val handDone = ArrayList<() -> Unit>()
        override fun queryOwned(done: (List<String>?) -> Unit) { queries += done }
        override fun launch(sku: String, done: (String?) -> Unit) { launches += sku to done }
        override fun handOver(purchases: List<String>, silent: Boolean, earlier: Boolean, done: () -> Unit) {
            handed += Triple(purchases, silent, earlier); handDone += done
        }
    }

    private val store = FakeStore()
    private val said = ArrayList<String>()
    private var now = 1_000L
    private val texts = StorePurchaseFlow.Texts(
        notConnected = "not connected", readFailed = "read failed", nothingFound = "nothing found", notBought = "not bought",
    )
    private val flow = StorePurchaseFlow(store, texts, { said += it }, { now })

    private val plan = "dictation_5h_monthly"

    @Test fun `the chosen plan is bought only after the restore found nothing owned`() {
        flow.choose(plan)
        flow.onConnected()
        assertEquals(1, store.queries.size)
        assertTrue("no payment before the restore answered", store.launches.isEmpty())
        store.queries.single()(emptyList())
        assertEquals(listOf(plan), store.launches.map { it.first })
    }

    @Test fun `an earlier paid purchase is added and no new payment starts`() {
        flow.choose(plan)
        flow.onConnected()
        store.queries.single()(listOf("token-1"))
        assertTrue(store.launches.isEmpty())
        assertEquals(Triple(listOf("token-1"), false, true), store.handed.single())
    }

    @Test fun `a failed restore buys nothing and says why`() {
        flow.choose(plan)
        flow.onConnected()
        store.queries.single()(null)
        assertTrue(store.launches.isEmpty())
        assertEquals(listOf("not bought"), said)
    }

    @Test fun `a tap during the silent restore says to wait and starts nothing`() {
        flow.onConnected()
        flow.tap(plan)
        assertTrue(store.launches.isEmpty())
        assertEquals(listOf(StorePurchaseFlow.waitText()), said)
        store.queries.single()(emptyList())
        flow.tap(plan)
        assertEquals(1, store.launches.size)
    }

    @Test fun `a second tap while the payment screen is open says so and starts nothing`() {
        flow.onConnected()
        store.queries.single()(emptyList())
        flow.tap(plan)
        flow.tap("dictation_10h_monthly")
        assertEquals(listOf(plan), store.launches.map { it.first })
        assertEquals(listOf(StorePurchaseFlow.openText()), said)
    }

    @Test fun `the screen coming back without an answer frees «خرید»`() {
        flow.onConnected()
        store.queries.single()(emptyList())
        flow.tap(plan)
        flow.onResume()
        flow.tap(plan)
        assertEquals(2, store.launches.size)
        // The first payment's late answer does not free the second one.
        store.launches[0].second(null)
        flow.tap(plan)
        assertEquals(2, store.launches.size)
    }

    @Test fun `a payment with no answer for long frees «خرید»`() {
        flow.onConnected()
        store.queries.single()(emptyList())
        flow.tap(plan)
        now += StorePurchaseFlow.LAUNCH_TIMEOUT_MS
        flow.tap(plan)
        assertEquals(2, store.launches.size)
    }

    @Test fun `a paid purchase is handed over, and the hand-over finishing frees «خرید»`() {
        flow.onConnected()
        store.queries.single()(emptyList())
        flow.tap(plan)
        store.launches.single().second("token-2")
        assertEquals(Triple(listOf("token-2"), false, false), store.handed.single())
        flow.tap(plan)
        assertEquals(1, store.launches.size)
        store.handDone.single()()
        flow.tap(plan)
        assertEquals(2, store.launches.size)
    }

    @Test fun `a new plan sent to the open screen is restored then bought, or said to wait`() {
        flow.onConnected()
        store.queries.single()(emptyList())
        flow.newPlan(plan)
        assertEquals("a fresh restore first", 2, store.queries.size)
        store.queries[1](emptyList())
        assertEquals(listOf(plan), store.launches.map { it.first })
        // While that payment is open, another plan from «اشتراک‌ها» is not dropped silently.
        flow.newPlan("dictation_10h_monthly")
        assertEquals(listOf(StorePurchaseFlow.openText()), said)
        assertEquals(1, store.launches.size)
    }

    @Test fun `not connected - a tap says so`() {
        flow.tap(plan)
        assertEquals(listOf("not connected"), said)
        assertTrue(store.launches.isEmpty())
    }

    @Test fun `myket counts only purchases in the purchased state`() {
        assertTrue(myketOwnedNow(purchaseState = 0))
        assertTrue(!myketOwnedNow(purchaseState = 1))
        assertTrue(!myketOwnedNow(purchaseState = 2))
    }
}

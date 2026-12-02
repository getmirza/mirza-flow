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

    /** Connected, and the first silent restore answered with nothing owned. */
    private fun ready() {
        flow.onConnected()
        store.queries.last()(emptyList())
    }

    /** A tap, and the fresh restore before the payment answered with [owned]. */
    private fun tapThrough(sku: String = plan, owned: List<String> = emptyList()) {
        val before = store.queries.size
        flow.tap(sku)
        assertEquals("every payment starts with a fresh restore", before + 1, store.queries.size)
        store.queries.last()(owned)
    }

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

    // Review of alpha56, finding 1: a tap never opens the payment by itself; a fresh restore runs first.
    @Test fun `a tap restores first and buys only when nothing is owned`() {
        ready()
        flow.tap(plan)
        assertTrue(store.launches.isEmpty())
        store.queries.last()(emptyList())
        assertEquals(listOf(plan), store.launches.map { it.first })
    }

    @Test fun `a tap whose restore finds an owned purchase hands it over and opens no payment`() {
        ready()
        tapThrough(owned = listOf("token-owned"))
        assertTrue(store.launches.isEmpty())
        assertEquals(Triple(listOf("token-owned"), false, true), store.handed.single())
    }

    @Test fun `a tap during the silent restore says to wait and starts nothing`() {
        flow.onConnected()
        flow.tap(plan)
        assertTrue(store.launches.isEmpty())
        assertEquals(listOf(StorePurchaseFlow.waitText()), said)
        store.queries.single()(emptyList())
        tapThrough()
        assertEquals(1, store.launches.size)
    }

    @Test fun `a second tap while the payment screen is open says so and starts nothing`() {
        ready()
        tapThrough()
        flow.tap("dictation_10h_monthly")
        assertEquals(listOf(plan), store.launches.map { it.first })
        assertEquals(listOf(StorePurchaseFlow.openText()), said)
    }

    // Check of alpha59, item 1: coming back from the payment screen with no answer does not free «خرید»; the payment
    // stays open until its answer comes or the timeout passes, so no second payment can start beside it.
    @Test fun `after the screen came back without an answer, a tap opens no second payment, and the late answer is handed over`() {
        ready()
        tapThrough()
        // The screen is in front again with no answer from the store: nothing ends the payment.
        flow.tap(plan)
        assertEquals("no second payment", 1, store.launches.size)
        assertEquals(listOf(StorePurchaseFlow.openText()), said)
        store.launches.single().second("token-paid")
        assertEquals(Triple(listOf("token-paid"), false, false), store.handed.single())
    }

    @Test fun `a canceled payment frees «خرید» at once`() {
        ready()
        tapThrough()
        store.launches.single().second(null)
        tapThrough()
        assertEquals(2, store.launches.size)
    }

    @Test fun `after a payment with no answer for long, a tap restores first and pays nothing twice`() {
        ready()
        tapThrough()
        now += StorePurchaseFlow.LAUNCH_TIMEOUT_MS
        tapThrough(owned = listOf("token-paid"))
        assertEquals(1, store.launches.size)
        assertEquals(1, store.handed.size)
    }

    @Test fun `the first payment's late answer does not free a newer payment`() {
        ready()
        tapThrough()
        now += StorePurchaseFlow.LAUNCH_TIMEOUT_MS
        tapThrough()
        assertEquals(2, store.launches.size)
        store.launches[0].second(null)
        flow.tap(plan)
        assertEquals(listOf(StorePurchaseFlow.openText()), said)
    }

    @Test fun `a paid purchase is handed over, and the hand-over finishing frees «خرید»`() {
        ready()
        tapThrough()
        store.launches.single().second("token-2")
        assertEquals(Triple(listOf("token-2"), false, false), store.handed.single())
        flow.tap(plan)
        assertEquals(listOf(StorePurchaseFlow.waitText()), said)
        store.handDone.single()()
        tapThrough()
        assertEquals(2, store.launches.size)
    }

    @Test fun `a new plan sent to the open screen is restored then bought, or said to wait`() {
        ready()
        flow.newPlan(plan)
        assertEquals("a fresh restore first", 2, store.queries.size)
        store.queries[1](emptyList())
        assertEquals(listOf(plan), store.launches.map { it.first })
        flow.newPlan("dictation_10h_monthly")
        assertEquals(listOf(StorePurchaseFlow.planDroppedText()), said)
        assertEquals(1, store.launches.size)
    }

    @Test fun `not connected - a tap says so`() {
        flow.tap(plan)
        assertEquals(listOf("not connected"), said)
        assertTrue(store.launches.isEmpty())
    }

    // Review of alpha55, finding 1: the keyboard's background sync (MyketPurchaseSync) and the Myket screen use one
    // filter; a canceled (1) or refunded (2) purchase is never sent to the shop or consumed.
    private data class P(val sku: String, val state: Int)

    @Test fun `myket sync and screen send only paid packs of ours`() {
        val all = listOf(P("dictation_1h_monthly", 0), P("dictation_5h_monthly", 1), P("dictation_10h_monthly", 2), P("someone_else", 0))
        assertEquals(listOf(P("dictation_1h_monthly", 0)), myketCountable(all, { it.sku }, { it.state }))
    }

    // Review of alpha55, finding 3, and alpha56, findings 1 and 2: a restore or a hand-over that never ends is given up;
    // the waiting plan is dropped and the person told; the next tap restores first.
    @Test fun `a store that never answers the restore drops the waiting plan, says so, and a tap restores first`() {
        flow.choose(plan)
        flow.onConnected()
        now += StorePurchaseFlow.STEP_TIMEOUT_MS
        flow.tap(plan)
        assertEquals(listOf(StorePurchaseFlow.timeoutText(), "not bought"), said.take(2))
        assertTrue("no payment without a fresh restore", store.launches.isEmpty())
        assertEquals(2, store.queries.size)
        // The given-up restore's late answer is not acted on.
        store.queries[0](emptyList())
        assertTrue(store.launches.isEmpty())
        store.queries[1](listOf("token-owned"))
        assertTrue("owned: handed over, not paid twice", store.launches.isEmpty())
        assertEquals(1, store.handed.size)
    }

    @Test fun `a lost connection drops the waiting plan, says so, and frees the screen`() {
        flow.choose(plan)
        flow.onConnected()
        flow.onDisconnected()
        assertEquals(null, flow.waitingPlan)
        assertEquals(listOf("not bought"), said)
        flow.onConnected()
        assertEquals("a fresh restore runs", 2, store.queries.size)
        store.queries[1](listOf("token-9"))
        assertEquals(1, store.handed.size)
        assertTrue(store.launches.isEmpty())
        flow.onDisconnected()
        flow.onConnected()
        assertEquals(3, store.queries.size)
    }

    // Review of alpha57, rule B: every paid answer is handed over at once, whatever payment it belongs to and whatever
    // step runs; the shop grants once per purchase, so a second hand-over is safe.
    @Test fun `a paid answer for an old payment that comes during a newer restore is handed over, and no payment opens`() {
        ready()
        tapThrough()
        now += StorePurchaseFlow.LAUNCH_TIMEOUT_MS // the first payment gave no answer for long
        flow.tap(plan) // a newer restore runs
        store.launches[0].second("token-late")
        assertEquals(listOf("token-late"), store.handed.single().first)
        store.queries.last()(listOf("token-late"))
        assertEquals("no second payment", 1, store.launches.size)
        assertTrue(store.handed.all { it.first == listOf("token-late") })
    }

    // Rule C: a plan sent while a restore runs does not replace the one that restore is for.
    @Test fun `a new choice during a restore does not replace the waiting plan`() {
        flow.choose(plan)
        flow.onConnected()
        flow.choose("dictation_10h_monthly")
        assertEquals(plan, flow.waitingPlan)
        assertEquals(listOf(StorePurchaseFlow.planDroppedText()), said)
        store.queries.single()(emptyList())
        assertEquals(listOf(plan), store.launches.map { it.first })
    }

    @Test fun `a hand-over that never ends is given up, and its late end runs a restore`() {
        ready()
        flow.tap(plan) // restore
        store.queries.last()(listOf("token-1"))
        assertEquals(1, store.handed.size)
        now += StorePurchaseFlow.STEP_TIMEOUT_MS
        tapThrough(owned = emptyList()) // given up; the tap's own restore runs, and a payment opens
        assertEquals(1, store.launches.size)
        val before = store.queries.size
        store.launches.single().second(null)
        assertEquals("the tap's restore was the one due", before, store.queries.size)
        // Its late end runs a restore once the screen is free again.
        store.handDone.single()()
        assertEquals(before + 1, store.queries.size)
    }

    @Test fun `a new plan during the hand-over is dropped, and the person is told to tap again`() {
        flow.onConnected()
        store.queries.single()(listOf("token-1"))
        flow.newPlan(plan)
        assertEquals(listOf(StorePurchaseFlow.planDroppedText()), said)
        store.handDone.single()()
        assertTrue(store.launches.isEmpty())
    }

    @Test fun `a new plan during the restore for another plan never replaces it`() {
        flow.choose(plan)
        flow.onConnected()
        flow.newPlan("dictation_10h_monthly")
        assertEquals(listOf(StorePurchaseFlow.planDroppedText()), said)
        store.queries.single()(emptyList())
        assertEquals(listOf(plan), store.launches.map { it.first })
    }

    // Final review of alpha58, finding 4: a hand-over that was replaced or given up leaves a restore due, and it runs
    // when the busy step ends, with no tap.
    @Test fun `a replaced hand-over is followed by a restore when the busy step ends, with no tap`() {
        ready()
        tapThrough() // payment 1 opens
        now += StorePurchaseFlow.LAUNCH_TIMEOUT_MS // and gives no answer for long
        tapThrough(owned = listOf("token-1")) // a restore finds token-1: hand-over 1 runs
        store.launches[0].second("token-late") // payment 1's late answer: hand-over 2 replaces hand-over 1
        assertEquals(2, store.handed.size)
        val before = store.queries.size
        store.handDone[0]() // hand-over 1 ends late: hand-over 2 still runs, so nothing yet
        assertEquals(before, store.queries.size)
        store.handDone[1]() // hand-over 2 ends: the due restore runs
        assertEquals(before + 1, store.queries.size)
        store.queries.last()(listOf("token-1"))
        assertEquals("what hand-over 1 may have missed is handed over", listOf("token-1"), store.handed.last().first)
        assertEquals(1, store.launches.size)
    }

    @Test fun `the waiting plan is kept until the restore answered`() {
        flow.choose(plan)
        assertEquals(plan, flow.waitingPlan)
        flow.onConnected()
        assertEquals(plan, flow.waitingPlan)
        store.queries.single()(listOf("token-1"))
        assertEquals(null, flow.waitingPlan)
    }

    @Test fun `myket counts only purchases in the purchased state`() {
        assertTrue(myketOwnedNow(purchaseState = 0))
        assertTrue(!myketOwnedNow(purchaseState = 1))
        assertTrue(!myketOwnedNow(purchaseState = 2))
    }
}

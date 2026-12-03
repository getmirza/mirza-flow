package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review of alpha53 (1 Dec), findings 1 and 2: the plan chosen on «اشتراک‌ها» is bought by the Bazaar or Myket screen
 * only after the store's restore query answered and found nothing of ours owned. A paid purchase whose hand-over
 * failed is added instead, and no second payment starts. «خرید» tapped twice starts one purchase.
 */
class PendingPurchaseTest {
    @Test fun `nothing owned - the chosen plan is bought, once`() {
        val pending = PendingPurchase("dictation_5h_monthly")
        assertTrue(pending.waiting)
        assertEquals(PendingPurchase.Next.Buy("dictation_5h_monthly"), pending.restored(ownedAny = false))
        assertFalse(pending.waiting)
        assertEquals("the plan is used once", PendingPurchase.Next.Nothing, pending.restored(ownedAny = false))
    }

    @Test fun `an earlier purchase owned - it is handed over and no new payment starts`() {
        val pending = PendingPurchase("dictation_1h_monthly")
        assertEquals(PendingPurchase.Next.EarlierAdded, pending.restored(ownedAny = true))
        assertFalse(pending.waiting)
        assertEquals(PendingPurchase.Next.Nothing, pending.restored(ownedAny = false))
    }

    @Test fun `the restore query failed - nothing is bought and the person is told`() {
        val pending = PendingPurchase("dictation_1h_monthly")
        assertTrue("a plan was waiting: say why it was not bought", pending.restoreFailed())
        assertFalse(pending.waiting)
        assertEquals(PendingPurchase.Next.Nothing, pending.restored(ownedAny = false))
        assertFalse("nothing waited: say nothing", PendingPurchase(null).restoreFailed())
    }

    @Test fun `a plan tapped by hand drops the waiting one`() {
        val pending = PendingPurchase("dictation_1h_monthly")
        pending.drop()
        assertEquals(PendingPurchase.Next.Nothing, pending.restored(ownedAny = false))
    }

    @Test fun `no plan chosen - the restore decides nothing`() {
        val pending = PendingPurchase(null)
        assertFalse(pending.waiting)
        assertEquals(PendingPurchase.Next.Nothing, pending.restored(ownedAny = true))
        assertEquals(PendingPurchase.Next.Nothing, pending.restored(ownedAny = false))
    }

    @Test fun `an unknown sku is never bought`() {
        val pending = PendingPurchase.of("not_a_plan")
        assertFalse(pending.waiting)
        assertNull(PendingPurchase.of(null).let { if (it.waiting) "x" else null })
        assertTrue(PendingPurchase.of("dictation_10h_monthly").waiting)
    }

    @Test fun `a second tap on «خرید» within the window does nothing, a later one goes`() {
        var now = 10_000L
        val gate = TapGate(windowMs = 1_500) { now }
        assertTrue(gate.pass())
        now += 200
        assertFalse("double tap", gate.pass())
        now += 1_000
        assertFalse(gate.pass())
        now += 1_500
        assertTrue(gate.pass())
    }
}

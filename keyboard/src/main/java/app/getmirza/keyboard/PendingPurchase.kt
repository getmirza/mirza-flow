package app.getmirza.keyboard

/**
 * The plan chosen on «اشتراک‌ها» that the Bazaar or Myket screen buys by itself (review of alpha53, 1 Dec, findings 1
 * and 2): only after the store's restore query answered and found nothing of ours owned. A paid purchase whose
 * hand-over failed earlier is added instead, and no second payment starts. A failed query buys nothing; the plan
 * buttons stay. The plan is used once.
 */
class PendingPurchase(private var sku: String?) {
    sealed interface Next {
        data class Buy(val sku: String) : Next
        /** Something of ours was already owned: it is handed over, and no new payment starts. */
        data object EarlierAdded : Next
        data object Nothing : Next
    }

    val waiting: Boolean get() = sku != null

    /** The plan still waiting, to keep it when the screen is made again. */
    val waitingSku: String? get() = sku

    /** The store's restore query answered; [ownedAny]: a purchase of ours is owned and not yet used. */
    fun restored(ownedAny: Boolean): Next {
        val chosen = sku ?: return Next.Nothing
        sku = null
        return if (ownedAny) Next.EarlierAdded else Next.Buy(chosen)
    }

    /** The restore query failed: nothing is bought. True when a plan was waiting, so the person is told why. */
    fun restoreFailed(): Boolean = (sku != null).also { sku = null }

    /** The person tapped a plan on the store screen: that tap wins. */
    fun drop() { sku = null }

    companion object {
        /** Only a plan this app sells. */
        fun of(sku: String?): PendingPurchase = PendingPurchase(sku?.takeIf { SubscriptionPlans.bySku(it) != null })
    }
}

/** A tap that starts a purchase goes once (review of alpha53, 1 Dec, finding 2): a second tap within [windowMs] does nothing. */
class TapGate(private val windowMs: Long = 1_500, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var last: Long? = null

    fun pass(): Boolean {
        val now = clock()
        val before = last
        if (before != null && now - before < windowMs) return false
        last = now
        return true
    }
}

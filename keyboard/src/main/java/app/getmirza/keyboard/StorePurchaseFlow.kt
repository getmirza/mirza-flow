package app.getmirza.keyboard

import app.getmirza.qalam.tr

/**
 * The order of a store purchase on the Bazaar and Myket screens (reviews of alpha53 and alpha54). Plain Kotlin: each
 * screen gives its store's library as [Billing], and the tests give a fake one.
 *
 * - The silent restore runs first; the plan chosen on «اشتراک‌ها» ([choose]) is bought only after it answered and found
 *   nothing of ours owned. An owned earlier purchase is handed over instead; a failed restore buys nothing and says so.
 * - One thing at a time: a tap during the restore, the hand-over or an open payment screen says why nothing happens.
 * - An open payment stays open until its answer (paid, canceled, failed) or [LAUNCH_TIMEOUT_MS]; coming back to the
 *   screen without an answer does not end it, so no second payment starts beside it (check of alpha59).
 * - A plan sent to the screen while it is open ([newPlan]) goes the same way; while something runs it is dropped, and
 *   the person is told to tap again.
 */
class StorePurchaseFlow<P>(
    private val billing: Billing<P>,
    private val texts: Texts,
    private val say: (String) -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    interface Billing<P> {
        /** Our purchases the store holds that still count (purchased, not expired). Null: the query failed. */
        fun queryOwned(done: (List<P>?) -> Unit)
        /** Opens the store's payment for [sku]; [done] once: the paid purchase, or null (canceled or failed, said there). */
        fun launch(sku: String, done: (P?) -> Unit)
        /** Gives [purchases] to the shop; [earlier]: found instead of a new payment. [done] when it is over. */
        fun handOver(purchases: List<P>, silent: Boolean, earlier: Boolean, done: () -> Unit)
    }

    data class Texts(val notConnected: String, val readFailed: String, val nothingFound: String, val notBought: String)

    var connected = false
        private set
    /** When the restore or the hand-over in progress started (null: none); each ends after [STEP_TIMEOUT_MS]. */
    private var restoringSince: Long? = null
    private var handingSince: Long? = null
    /** Answers of a restore or hand-over that was given up (timeout, lost connection) are not acted on. */
    private var restoreId = 0
    private var handId = 0
    private var launchedAt: Long? = null
    private var launchId = 0
    private var pending = PendingPurchase(null)
    /**
     * A hand-over was replaced or given up, so its outcome is not known: the store is read again as soon as no step
     * runs (final review of alpha58). Checked at the end of every step ([settle]).
     */
    private var restoreDue = false

    private val purchasing: Boolean
        get() {
            val at = launchedAt ?: return false
            if (now() - at >= LAUNCH_TIMEOUT_MS) launchedAt = null
            return launchedAt != null
        }

    private val restoring: Boolean get() = restoringSince != null
    private val handing: Boolean get() = handingSince != null

    val busy: Boolean get() = restoring || handing || purchasing

    /** A restore or hand-over that has run for [STEP_TIMEOUT_MS] is given up, and the person is told (review of alpha55). */
    private fun expireSteps() {
        val t = now()
        var expired = false
        restoringSince?.let { if (t - it >= STEP_TIMEOUT_MS) { restoringSince = null; restoreId++; expired = true } }
        handingSince?.let { if (t - it >= STEP_TIMEOUT_MS) { handingSince = null; handId++; restoreDue = true; expired = true } }
        if (expired) {
            say(timeoutText())
            dropWaiting()
        }
    }

    /** A step was given up: the plan that waited on it is not bought, and the person is told (review of alpha56). */
    private fun dropWaiting() {
        if (pending.restoreFailed()) say(texts.notBought)
    }

    /** The plan chosen on «اشتراک‌ها» and not yet acted on; the screen saves it when Android makes it again. */
    val waitingPlan: String? get() = pending.waitingSku

    /** The plan chosen on «اشتراک‌ها», when the screen opens (or the saved [waitingPlan] when it is made again). */
    fun choose(sku: String?) {
        // A restore runs for the plan already chosen: that one stays (review of alpha57, rule C).
        if (restoring && pending.waiting) {
            if (PendingPurchase.of(sku).waiting) say(planDroppedText())
            return
        }
        pending = PendingPurchase.of(sku)
    }

    fun onConnected() {
        connected = true
        restore(silent = true)
    }

    /** The store's connection is gone: nothing in progress will answer now. */
    fun onDisconnected() {
        connected = false
        restoringSince = null
        handingSince = null
        restoreId++
        handId++
        dropWaiting()
    }

    /** The screen is in front again: a payment screen that gave no answer has ended. */
    /** «بازیابی خرید» ([silent] false), or the silent restore when the store connects. */
    fun restore(silent: Boolean) {
        if (!connected) {
            if (!silent) say(texts.notConnected)
            return
        }
        expireSteps()
        if (busy) {
            if (!silent) sayBusy()
            return
        }
        restoringSince = now()
        restoreDue = false // this restore is the one that was due
        val id = ++restoreId
        billing.queryOwned { owned ->
            if (id != restoreId) return@queryOwned
            restoringSince = null
            if (owned == null) {
                if (!silent) say(texts.readFailed) else if (pending.restoreFailed()) say(texts.notBought)
                return@queryOwned settle()
            }
            when (val next = pending.restored(ownedAny = owned.isNotEmpty())) {
                PendingPurchase.Next.EarlierAdded -> handOver(owned, silent = false, earlier = true)
                is PendingPurchase.Next.Buy -> startPurchase(next.sku)
                PendingPurchase.Next.Nothing ->
                    if (owned.isEmpty()) { if (!silent) say(texts.nothingFound) } else handOver(owned, silent, earlier = false)
            }
            settle()
        }
    }

    /**
     * A plan tapped on the screen. Every payment starts with a fresh restore (review of alpha56): an earlier payment
     * may have gone through without an answer, so an owned purchase is handed over and no second payment opens.
     */
    fun tap(sku: String) {
        if (!connected) {
            say(texts.notConnected)
            return
        }
        expireSteps()
        if (busy) {
            sayBusy()
            return
        }
        pending = PendingPurchase.of(sku)
        restore(silent = true)
    }

    /** A plan sent to the screen while it is open (singleTop). */
    fun newPlan(sku: String?) {
        val chosen = PendingPurchase.of(sku)
        if (!chosen.waiting) return
        expireSteps()
        // A restore, a hand-over or a payment runs: the plan waiting stays, and the new one is dropped, not kept for
        // later (check of alpha59). Not connected yet: the plan waits for the restore when the store connects.
        if (busy) {
            say(planDroppedText()) // not kept: the person taps it again afterwards
            return
        }
        pending = chosen
        if (connected) restore(silent = true)
    }

    private fun startPurchase(sku: String) {
        if (busy) {
            sayBusy()
            return
        }
        val id = ++launchId
        launchedAt = now()
        billing.launch(sku) { paid ->
            if (id == launchId) launchedAt = null
            if (paid == null) settle()
            // Every paid answer is handed over at once, whatever payment it belongs to and whatever runs now; the shop
            // grants once per purchase, so a second hand-over is safe (review of alpha57, rule B).
            if (paid != null) handOver(listOf(paid), silent = false, earlier = false)
        }
    }

    private fun handOver(purchases: List<P>, silent: Boolean, earlier: Boolean) {
        // Replacing a hand-over that still runs: its outcome will not be known, so the store is read again later.
        if (handingSince != null) restoreDue = true
        handingSince = now()
        val id = ++handId
        billing.handOver(purchases, silent, earlier) {
            if (id != handId) {
                // A hand-over replaced or given up earlier has ended now: read the store again when no step runs.
                restoreDue = true
                return@handOver settle()
            }
            handingSince = null
            if (pending.waiting) restoreDue = true
            settle()
        }
    }

    /** At the end of every step: a restore that is due runs once nothing else does. */
    private fun settle() {
        if (restoreDue && connected && !busy) {
            restoreDue = false
            restore(silent = true)
        }
    }

    private fun sayBusy() = say(if (purchasing) openText() else waitText())

    companion object {
        const val LAUNCH_TIMEOUT_MS = 120_000L
        /** A restore or a hand-over to the shop that has not ended by then is given up. */
        const val STEP_TIMEOUT_MS = 60_000L

        fun timeoutText() = tr("پاسخ دیر شد؛ دوباره امتحان کنید.", "That took too long; try again.")

        fun waitText() = tr("چند لحظه صبر کنید؛ خریدهای قبلی در حال بررسی است.", "One moment: earlier purchases are being checked.")
        /** A plan sent while something runs is not kept (check of alpha59): the person taps it again afterwards. */
        fun planDroppedText() = tr("یک خرید در جریان است؛ بعد از تمام شدنش دوباره بزنید.", "A purchase is in progress; tap again when it is done.")
        fun openText() = tr("صفحه‌ی پرداخت باز است؛ اول آن را تمام یا لغو کنید.", "The payment screen is open; finish or cancel it first.")
    }
}

/** Myket: only a purchase in the purchased state counts (0; 1 canceled, 2 refunded). Packs are one-off, with no expiry. */
fun myketOwnedNow(purchaseState: Int): Boolean = purchaseState == 0

/**
 * The Myket purchases the screen and the background sync send to the shop and consume (review of alpha55, finding 1):
 * paid ones ([myketOwnedNow]) of packs this app sells ([myketRestorableSkus]).
 */
fun <T> myketCountable(purchases: List<T>, sku: (T) -> String, state: (T) -> Int): List<T> {
    val paid = purchases.filter { myketOwnedNow(state(it)) }
    val ours = myketRestorableSkus(paid.map(sku)).toSet()
    return paid.filter { sku(it) in ours }
}

package app.getmirza.keyboard.billing

import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import app.getmirza.keyboard.PendingPurchase
import app.getmirza.keyboard.SubscriptionPlan
import app.getmirza.keyboard.SubscriptionPlans
import app.getmirza.keyboard.describe
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import ir.cafebazaar.poolakey.Connection
import ir.cafebazaar.poolakey.Payment
import ir.cafebazaar.poolakey.config.PaymentConfiguration
import ir.cafebazaar.poolakey.config.SecurityCheck
import ir.cafebazaar.poolakey.entity.PurchaseInfo
import ir.cafebazaar.poolakey.entity.PurchaseState
import ir.cafebazaar.poolakey.request.PurchaseRequest
import java.util.concurrent.Executors

/**
 * Cafe Bazaar build only: buy or restore the monthly online dictation subscription through Bazaar.
 *
 * Bazaar takes the payment; the shop checks each purchase with Bazaar's server and adds its hours to the signed-in
 * account. The local signature check is off because the server check is the one that counts (Poolakey's advice).
 * Every time the screen opens it hands Bazaar's active subscriptions to the shop again (safe to repeat), so a purchase
 * whose hand-over failed is added the next time without the user doing anything.
 */
class BazaarSubscriptionActivity : ComponentActivity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-bazaar-billing") }
    private lateinit var api: MirzaApi
    private lateinit var payment: Payment
    private var connection: Connection? = null
    private var connected = false
    /** The plan chosen on «اشتراک‌ها»: bought only after Bazaar said no subscription of ours is active (review, 1 Dec). */
    private var pending = PendingPurchase(null)
    /** A Bazaar purchase screen is open: a second tap starts nothing (review of alpha53, 1 Dec). */
    private var purchasing = false

    private val status by lazy { text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary) }
    private val message by lazy { text("", MirzaTokens.Type.body2, MirzaTokens.textPrimary) }
    private val plans by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        api = MirzaApi(Prefs(this))

        setContentView(scrollPage {
            addView(pageHeader(tr("اشتراک دیکتهٔ آنلاین", "Online dictation subscription"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card {
                addView(cardTitle(tr("وضعیت", "Status")))
                addView(status)
            })
            addView(card {
                addView(cardTitle(tr("بسته‌های ماهانه", "Monthly packages")))
                addView(text(
                    tr("پرداخت با بازار است و هر ماه خودکار تمدید می‌شود. لغو تمدید از برنامهٔ بازار انجام می‌شود. کیبرد آفلاین همیشه رایگان است.", "Paid through Bazaar and renewed every month. Cancel the renewal in the Bazaar app. Offline dictation is always free."),
                    MirzaTokens.Type.body2, MirzaTokens.textSecondary,
                ))
                addView(plans)
                addView(secondaryButton(tr("بازیابی خرید", "Restore purchase")) { restore(silent = false) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
        })

        if (!api.auth.isSignedIn) {
            status.text = tr("برای خرید اشتراک، اول وارد حساب میرزا شوید.", "Sign in to Mirza first to buy a subscription.")
            return
        }
        if (savedInstanceState == null) pending = PendingPurchase.of(intent.getStringExtra(SubscriptionPlans.EXTRA_SKU))
        drawPlans(prices = emptyMap())
        refreshStatus()
        payment = Payment(this, PaymentConfiguration(localSecurityCheck = SecurityCheck.Disable))
        connection = payment.connect {
            connectionSucceed {
                connected = true
                loadPrices()
                // The plan chosen on «اشتراک‌ها» is bought from the restore's answer, never beside it.
                restore(silent = true)
            }
            connectionFailed { error ->
                api.logTelemetry("bazaar_billing_connect_failed", mapOf("error" to error.javaClass.simpleName))
                say(tr("به بازار وصل نشد. برنامهٔ بازار نصب و به‌روز باشد و دوباره امتحان کنید.", "Could not reach Bazaar. Make sure the Bazaar app is installed and up to date."))
            }
            disconnected { connected = false }
        }
    }

    /** singleTop: a second «خرید» while this screen is open starts nothing more (review of alpha53, 1 Dec). */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        api.logTelemetry("bazaar_purchase_screen_again")
    }

    override fun onDestroy() {
        connection?.disconnect()
        io.shutdown()
        super.onDestroy()
    }

    private fun drawPlans(prices: Map<String, String>) {
        plans.removeAllViews()
        for (plan in SubscriptionPlans.all) {
            plans.addView(primaryButton(plan.label(prices[plan.sku])) { pending.drop(); buy(plan) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    /** Bazaar's own price text, so the button never shows a price the panel no longer has. */
    private fun loadPrices() {
        payment.getSubscriptionSkuDetails(SubscriptionPlans.all.map { it.sku }) {
            getSkuDetailsSucceed { details -> drawPlans(details.associate { it.sku to it.price }) }
            getSkuDetailsFailed { /* keep the owner's prices */ }
        }
    }

    private fun buy(plan: SubscriptionPlan) {
        if (!connected) {
            say(tr("هنوز به بازار وصل نشده. چند لحظه بعد دوباره بزنید.", "Not connected to Bazaar yet. Try again in a moment."))
            return
        }
        if (purchasing) return
        purchasing = true
        api.logTelemetry("bazaar_purchase_start", mapOf("sku" to plan.sku))
        payment.subscribeProduct(activityResultRegistry, PurchaseRequest(productId = plan.sku)) {
            purchaseSucceed { purchase ->
                purchasing = false
                api.logTelemetry("bazaar_purchase_paid", mapOf("sku" to purchase.productId))
                handOver(listOf(purchase), silent = false)
            }
            purchaseCanceled { purchasing = false; api.logTelemetry("bazaar_purchase_canceled", mapOf("sku" to plan.sku)) }
            purchaseFailed { error -> failed(plan, error) }
            failedToBeginFlow { error -> failed(plan, error) }
        }
    }

    private fun failed(plan: SubscriptionPlan, error: Throwable) {
        purchasing = false
        api.logTelemetry("bazaar_purchase_failed", mapOf("sku" to plan.sku, "error" to error.javaClass.simpleName))
        say(tr("خرید انجام نشد. دوباره امتحان کنید.", "The purchase did not go through. Try again."))
    }

    /** Hands Bazaar's active subscriptions of this phone to the shop again (after a failed hand-over or a new phone). */
    private fun restore(silent: Boolean) {
        if (!connected) {
            if (!silent) say(tr("هنوز به بازار وصل نشده. چند لحظه بعد دوباره بزنید.", "Not connected to Bazaar yet. Try again in a moment."))
            return
        }
        payment.getSubscribedProducts {
            querySucceed { purchases ->
                val ours = purchases.filter { it.purchaseState == PurchaseState.PURCHASED && SubscriptionPlans.bySku(it.productId) != null }
                when (val next = pending.restored(ownedAny = ours.isNotEmpty())) {
                    // An active subscription of ours (perhaps its hand-over failed): it is added, and no second one starts.
                    PendingPurchase.Next.EarlierAdded -> {
                        api.logTelemetry("bazaar_pending_skipped_owned")
                        handOver(ours, silent = false, earlier = true)
                    }
                    is PendingPurchase.Next.Buy -> SubscriptionPlans.bySku(next.sku)?.let { buy(it) }
                    PendingPurchase.Next.Nothing -> if (ours.isEmpty()) {
                        if (!silent) say(tr("خرید فعالی در بازار پیدا نشد.", "No active purchase was found in Bazaar."))
                    } else {
                        handOver(ours, silent)
                    }
                }
            }
            queryFailed {
                if (!silent) say(tr("خریدها از بازار خوانده نشد. دوباره امتحان کنید.", "Could not read purchases from Bazaar. Try again."))
                else if (pending.restoreFailed()) say(tr("اشتراک‌های قبلی از بازار خوانده نشد، برای همین خرید انجام نشد. اگر اشتراک می‌خواهید، دوباره روی آن بزنید.", "Earlier Bazaar subscriptions could not be read, so nothing was bought. Tap the plan again if you want it."))
            }
        }
    }

    private fun handOver(purchases: List<PurchaseInfo>, silent: Boolean, earlier: Boolean = false) {
        if (io.isShutdown) return // a late Bazaar answer after the screen closed; the next opening restores it
        if (!silent) say(tr("در حال ثبت خرید…", "Adding the purchase…"))
        io.execute {
            var error: Throwable? = null
            for (purchase in purchases) {
                runCatching { api.verifyBazaarSubscription(purchase.productId, purchase.purchaseToken) }
                    .onSuccess { api.logTelemetry("bazaar_purchase_verified", mapOf("sku" to purchase.productId)) }
                    .onFailure {
                        error = it
                        api.logTelemetry("bazaar_purchase_verify_failed", mapOf(
                            "sku" to purchase.productId,
                            "code" to ((it as? app.getmirza.qalam.ApiException)?.code ?: 0),
                        ))
                    }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val failure = error
                when {
                    failure != null -> say(SubscriptionPlans.verifyError(failure))
                    earlier -> say(tr("اشتراک قبلی شما در بازار پیدا شد و فعال شد. خرید تازه‌ای انجام نشد.", "Your earlier Bazaar subscription was found and is active. No new purchase was made."))
                    !silent -> say(tr("اشتراک شما فعال شد.", "Your subscription is active."))
                }
                refreshStatus()
            }
        }
    }

    private fun refreshStatus() {
        if (io.isShutdown) return
        status.text = tr("در حال خواندن…", "Loading…")
        io.execute {
            val line = runCatching { describe(api.subscription()) }
                .getOrElse { tr("اکنون اشتراک خوانده نمی‌شود.", "The subscription can't be read now.") }
            runOnUiThread { if (!isFinishing) status.text = line }
        }
    }

    private fun say(text: String) {
        message.text = text
    }
}

package app.getmirza.keyboard.billing

import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import app.getmirza.keyboard.StorePurchaseFlow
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
    /** Restore first, then buy; one thing at a time (reviews of alpha53 and alpha54; [StorePurchaseFlow]). */
    private val flow by lazy {
        StorePurchaseFlow(BazaarBilling(), StorePurchaseFlow.Texts(
            notConnected = tr("هنوز به بازار وصل نشده. چند لحظه بعد دوباره بزنید.", "Not connected to Bazaar yet. Try again in a moment."),
            readFailed = tr("خریدها از بازار خوانده نشد. دوباره امتحان کنید.", "Could not read purchases from Bazaar. Try again."),
            nothingFound = tr("خرید فعالی در بازار پیدا نشد.", "No active purchase was found in Bazaar."),
            notBought = tr("اشتراک‌های قبلی از بازار خوانده نشد، برای همین خرید انجام نشد. اگر اشتراک می‌خواهید، دوباره روی آن بزنید.", "Earlier Bazaar subscriptions could not be read, so nothing was bought. Tap the plan again if you want it."),
        ), ::say)
    }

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
                addView(secondaryButton(tr("بازیابی خرید", "Restore purchase")) { flow.restore(silent = false) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
        })

        if (!api.auth.isSignedIn) {
            status.text = tr("برای خرید اشتراک، اول وارد حساب میرزا شوید.", "Sign in to Mirza first to buy a subscription.")
            return
        }
        // Made again by Android (process ended while away, review of alpha55): the plan still waiting goes on.
        flow.choose(if (savedInstanceState == null) intent.getStringExtra(SubscriptionPlans.EXTRA_SKU) else savedInstanceState.getString(STATE_PLAN))
        drawPlans(prices = emptyMap())
        refreshStatus()
        payment = Payment(this, PaymentConfiguration(localSecurityCheck = SecurityCheck.Disable))
        connection = payment.connect {
            connectionSucceed {
                loadPrices()
                // The plan chosen on «اشتراک‌ها» is bought from the restore's answer, never beside it.
                flow.onConnected()
            }
            connectionFailed { error ->
                api.logTelemetry("bazaar_billing_connect_failed", mapOf("error" to error.javaClass.simpleName))
                say(tr("به بازار وصل نشد. برنامهٔ بازار نصب و به‌روز باشد و دوباره امتحان کنید.", "Could not reach Bazaar. Make sure the Bazaar app is installed and up to date."))
            }
            disconnected { flow.onDisconnected() }
        }
    }

    /** singleTop: a plan sent while the screen is open is restored then bought, or said to wait (review of alpha54). */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        api.logTelemetry("bazaar_purchase_screen_again")
        if (api.auth.isSignedIn) flow.newPlan(intent.getStringExtra(SubscriptionPlans.EXTRA_SKU))
    }

    /** Back from Bazaar's payment screen without an answer: «خرید» works again (review of alpha54). */
    override fun onResume() {
        super.onResume()
        flow.onResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PLAN, flow.waitingPlan)
    }

    override fun onDestroy() {
        connection?.disconnect()
        io.shutdown()
        super.onDestroy()
    }

    private fun drawPlans(prices: Map<String, String>) {
        plans.removeAllViews()
        for (plan in SubscriptionPlans.all) {
            plans.addView(primaryButton(plan.label(prices[plan.sku])) { flow.tap(plan.sku) },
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

    /** Poolakey for [StorePurchaseFlow]: Bazaar's active subscriptions of ours, its payment screen, the shop's check. */
    private inner class BazaarBilling : StorePurchaseFlow.Billing<PurchaseInfo> {
        override fun queryOwned(done: (List<PurchaseInfo>?) -> Unit) {
            payment.getSubscribedProducts {
                querySucceed { purchases ->
                    if (isFinishing) return@querySucceed
                    done(purchases.filter { it.purchaseState == PurchaseState.PURCHASED && SubscriptionPlans.bySku(it.productId) != null })
                }
                queryFailed { if (!isFinishing) done(null) }
            }
        }

        override fun launch(sku: String, done: (PurchaseInfo?) -> Unit) {
            api.logTelemetry("bazaar_purchase_start", mapOf("sku" to sku))
            fun failed(error: Throwable) {
                api.logTelemetry("bazaar_purchase_failed", mapOf("sku" to sku, "error" to error.javaClass.simpleName))
                say(tr("خرید انجام نشد. دوباره امتحان کنید.", "The purchase did not go through. Try again."))
                done(null)
            }
            runCatching {
                payment.subscribeProduct(activityResultRegistry, PurchaseRequest(productId = sku)) {
                    purchaseSucceed { purchase ->
                        api.logTelemetry("bazaar_purchase_paid", mapOf("sku" to purchase.productId))
                        done(purchase)
                    }
                    purchaseCanceled { api.logTelemetry("bazaar_purchase_canceled", mapOf("sku" to sku)); done(null) }
                    purchaseFailed { error -> failed(error) }
                    failedToBeginFlow { error -> failed(error) }
                }
            }.onFailure { failed(it) }
        }

        override fun handOver(purchases: List<PurchaseInfo>, silent: Boolean, earlier: Boolean, done: () -> Unit) {
            if (earlier) api.logTelemetry("bazaar_pending_skipped_owned")
            this@BazaarSubscriptionActivity.handOver(purchases, silent, earlier, done)
        }
    }

    private fun handOver(purchases: List<PurchaseInfo>, silent: Boolean, earlier: Boolean, done: () -> Unit) {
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
                done()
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

    private companion object {
        const val STATE_PLAN = "waiting_plan"
    }
}

package app.getmirza.keyboard.billing

import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import app.getmirza.keyboard.BuildConfig
import app.getmirza.keyboard.CoinPacks
import app.getmirza.keyboard.MyketPurchaseDecision
import app.getmirza.keyboard.StorePurchaseFlow
import app.getmirza.keyboard.myketCountable
import app.getmirza.keyboard.SubscriptionPlan
import app.getmirza.keyboard.SubscriptionPlans
import app.getmirza.keyboard.describe
import app.getmirza.keyboard.myketPurchaseDecision
import app.getmirza.qalam.ApiException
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
import ir.myket.billingclient.IabHelper
import ir.myket.billingclient.util.Purchase
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.Executors

/** Myket build only: buys, restores, verifies, and then consumes one-off dictation packs. */
class MyketSubscriptionActivity : ComponentActivity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-myket-billing") }
    private lateinit var api: MirzaApi
    private var helper: IabHelper? = null
    private var ownsConnection = false
    /** The silent restore found an earlier paid purchase while a plan was waiting: say that it was added instead. */
    private var announceEarlier = false
    /** Called when the hand-over in progress is over ([StorePurchaseFlow]). */
    private var handDone: (() -> Unit)? = null
    /** Restore first, then buy; one thing at a time (reviews of alpha53 and alpha54; [StorePurchaseFlow]). */
    private val flow by lazy {
        StorePurchaseFlow(MyketBilling(), StorePurchaseFlow.Texts(
            notConnected = tr("هنوز به مایکت وصل نشده. چند لحظه بعد دوباره بزنید.", "Not connected to Myket yet. Try again in a moment."),
            readFailed = tr("خریدها از مایکت خوانده نشد. دوباره امتحان کنید.", "Could not read purchases from Myket. Try again."),
            nothingFound = tr("خرید مصرف‌نشده‌ای در مایکت پیدا نشد.", "No unconsumed purchase was found in Myket."),
            notBought = NOT_BOUGHT,
        ), ::say)
    }
    private var prices: Map<String, String> = emptyMap()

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
            addView(pageHeader(tr("خرید بستهٔ دیکتهٔ آنلاین", "Buy an online dictation pack"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card {
                addView(cardTitle(tr("وضعیت", "Status")))
                addView(status)
            })
            addView(card {
                addView(cardTitle(tr("بسته‌های دیکته", "Dictation packs")))
                addView(text(
                    tr("پرداخت با مایکت است. پس از تأیید خرید، ساعت‌ها به حساب میرزا اضافه می‌شود. کیبرد آفلاین همیشه رایگان است.", "Payment is through Myket. After the purchase is confirmed, its hours are added to your Mirza account. Offline dictation is always free."),
                    MirzaTokens.Type.body2, MirzaTokens.textSecondary,
                ))
                addView(plans)
                addView(secondaryButton(tr("بازیابی خرید", "Restore purchase")) { if (!flow.connected) connect(); flow.restore(silent = false) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
        })

        if (!api.auth.isSignedIn) {
            status.text = tr("برای خرید بسته، اول وارد حساب میرزا شوید.", "Sign in to Mirza first to buy a pack.")
            return
        }
        // Made again by Android (process ended while away, review of alpha55): the plan still waiting goes on.
        flow.choose(if (savedInstanceState == null) intent.getStringExtra(SubscriptionPlans.EXTRA_SKU) else savedInstanceState.getString(STATE_PLAN))
        drawPlans()
        refreshStatus()
        connect()
    }

    /** singleTop: a plan sent while the screen is open is restored then bought, or said to wait (review of alpha54). */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        api.logTelemetry("myket_purchase_screen_again")
        if (api.auth.isSignedIn) flow.newPlan(intent.getStringExtra(SubscriptionPlans.EXTRA_SKU))
    }

    /** Back from Myket's payment screen without an answer: «خرید» works again (review of alpha54). */
    override fun onResume() {
        super.onResume()
        flow.onResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PLAN, flow.waitingPlan)
    }

    override fun onDestroy() {
        releaseHelper()
        io.shutdown()
        super.onDestroy()
    }

    /** Dictation packs, then coin packs; prices are Myket's own, as Myket shows them. */
    private fun drawPlans() {
        plans.removeAllViews()
        for (plan in SubscriptionPlans.all) {
            plans.addView(primaryButton(plan.label(prices[plan.sku])) { tap(plan.sku) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
        for (pack in CoinPacks.all) {
            plans.addView(primaryButton(pack.label(prices[pack.sku])) { tap(pack.sku) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    private fun connect() {
        if (flow.connected || ownsConnection || isClosing()) return
        if (BuildConfig.MYKET_RSA_KEY.isBlank()) {
            status.text = tr("کلید مایکت تنظیم نشده", "The Myket key is not configured")
            say(tr("کلید مایکت تنظیم نشده", "The Myket key is not configured"))
            api.logTelemetry("myket_billing_key_missing")
            return
        }
        if (!MyketBillingConnection.acquire()) {
            status.text = tr("خریدهای مایکت در حال بازیابی است. چند لحظه بعد دوباره بزنید.", "Myket purchases are being restored. Try again in a moment.")
            return
        }
        ownsConnection = true
        val billing = IabHelper(this, BuildConfig.MYKET_RSA_KEY)
        helper = billing
        runCatching {
            billing.startSetup { result ->
                if (isClosing()) return@startSetup
                if (result.isFailure) {
                    api.logTelemetry("myket_billing_setup_failed", mapOf("response" to result.response))
                    say(tr("به مایکت وصل نشد. برنامهٔ مایکت نصب و به‌روز باشد و دوباره امتحان کنید.", "Could not reach Myket. Make sure the Myket app is installed and up to date."))
                    releaseHelper()
                } else {
                    flow.onConnected()
                }
            }
        }.onFailure {
            api.logTelemetry("myket_billing_setup_failed", mapOf("error" to it.javaClass.simpleName))
            say(tr("به مایکت وصل نشد. دوباره امتحان کنید.", "Could not reach Myket. Try again."))
            releaseHelper()
        }
    }

    /** A plan tapped on this screen: connect first if needed; a tap during the silent restore says to wait. */
    private fun tap(sku: String) {
        if (!flow.connected) connect()
        flow.tap(sku)
    }

    private val sellableSkus: List<String> get() = SubscriptionPlans.all.map { it.sku } + CoinPacks.all.map { it.sku }

    /** Myket's billing client for [StorePurchaseFlow]: owned packs of ours, its payment screen, the shop's check. */
    private inner class MyketBilling : StorePurchaseFlow.Billing<Purchase> {
        override fun queryOwned(done: (List<Purchase>?) -> Unit) {
            val billing = helper ?: return done(null)
            runCatching {
                billing.queryInventoryAsync(true, sellableSkus) { result, inventory ->
                    if (isClosing()) return@queryInventoryAsync
                    if (result.isFailure || inventory == null) {
                        api.logTelemetry("myket_inventory_failed", mapOf("response" to result.response))
                        return@queryInventoryAsync done(null)
                    }
                    prices = sellableSkus.mapNotNull { sku -> inventory.getSkuDetails(sku)?.price?.let { sku to it } }.toMap()
                    drawPlans()
                    // Only packs of ours that are paid and not canceled or refunded (review of alpha54, finding 8).
                    done(myketCountable(inventory.allPurchases, { it.sku }, { it.purchaseState }))
                }
            }.onFailure {
                api.logTelemetry("myket_inventory_failed", mapOf("error" to it.javaClass.simpleName))
                done(null)
            }
        }

        override fun launch(sku: String, done: (Purchase?) -> Unit) {
            val billing = helper ?: return done(null)
            api.logTelemetry("myket_purchase_start", mapOf("sku" to sku))
            runCatching {
                billing.launchPurchaseFlow(this@MyketSubscriptionActivity, sku, { result, purchase ->
                    if (isClosing()) return@launchPurchaseFlow
                    if (result.isFailure || purchase == null) {
                        if (result.response == IabHelper.BILLING_RESPONSE_RESULT_USER_CANCELED) {
                            api.logTelemetry("myket_purchase_canceled", mapOf("sku" to sku))
                        } else {
                            api.logTelemetry("myket_purchase_failed", mapOf("sku" to sku, "response" to result.response))
                            say(tr("خرید انجام نشد. دوباره امتحان کنید.", "The purchase did not go through. Try again."))
                        }
                        return@launchPurchaseFlow done(null)
                    }
                    api.logTelemetry("myket_purchase_paid", mapOf("sku" to purchase.sku))
                    done(purchase)
                }, DEVELOPER_PAYLOAD)
            }.onFailure {
                api.logTelemetry("myket_purchase_failed", mapOf("sku" to sku, "error" to it.javaClass.simpleName))
                say(tr("خرید انجام نشد. دوباره امتحان کنید.", "The purchase did not go through. Try again."))
                done(null)
            }
        }

        override fun handOver(purchases: List<Purchase>, silent: Boolean, earlier: Boolean, done: () -> Unit) {
            if (earlier) {
                api.logTelemetry("myket_pending_skipped_owned")
                announceEarlier = true
            }
            handDone = done
            this@MyketSubscriptionActivity.handOver(purchases, silent)
        }
    }

    private fun handOver(purchases: List<Purchase>, silent: Boolean) {
        if (io.isShutdown) return
        if (!silent) say(tr("در حال ثبت خرید…", "Adding the purchase…"))
        processNext(ArrayDeque(purchases), silent, granted = 0, failureMessage = null)
    }

    private fun processNext(
        purchases: ArrayDeque<Purchase>,
        silent: Boolean,
        granted: Int,
        failureMessage: String?,
    ) {
        if (isClosing() || io.isShutdown) return
        val purchase = purchases.pollFirst()
        if (purchase == null) {
            handDone?.invoke()
            handDone = null
            val earlier = announceEarlier
            announceEarlier = false
            when {
                failureMessage != null -> say(failureMessage)
                granted > 0 && earlier -> say(tr("خرید قبلی شما در مایکت پیدا شد و به حساب اضافه شد. خرید تازه‌ای انجام نشد.", "Your earlier Myket purchase was found and added to your account. No new purchase was made."))
                granted > 0 && !silent -> say(tr("بسته به حساب شما اضافه شد.", "The pack was added to your account."))
            }
            refreshStatus()
            return
        }
        io.execute {
            val failure = runCatching {
                val token = purchase.token.takeIf { it.isNotBlank() }
                    ?: throw IOException("Myket purchase has no token")
                api.verifyMyketPurchase(purchase.sku, token)
            }.exceptionOrNull()
            val decision = if (failure == null) myketPurchaseDecision(httpCode = 200)
                else myketPurchaseDecision(failure = failure)
            api.logTelemetry(
                if (decision is MyketPurchaseDecision.Consume) "myket_purchase_verified" else "myket_purchase_verify_failed",
                mapOf("sku" to purchase.sku, "code" to ((failure as? ApiException)?.code ?: 0)),
            )
            runOnUiThread {
                if (isClosing()) return@runOnUiThread
                when (decision) {
                    MyketPurchaseDecision.Consume -> consume(purchase, purchases, silent, granted, failureMessage)
                    is MyketPurchaseDecision.Keep -> processNext(purchases, silent, granted, failureMessage ?: decision.message)
                }
            }
        }
    }

    private fun consume(
        purchase: Purchase,
        purchases: ArrayDeque<Purchase>,
        silent: Boolean,
        granted: Int,
        failureMessage: String?,
    ) {
        val billing = helper ?: return processNext(purchases, silent, granted, failureMessage)
        runCatching {
            billing.consumeAsync(purchase) { _, result ->
                api.logTelemetry(
                    if (result.isSuccess) "myket_purchase_consumed" else "myket_purchase_consume_failed",
                    mapOf("sku" to purchase.sku, "response" to result.response),
                )
                val consumeMessage = if (result.isFailure) {
                    tr("بسته به حساب اضافه شد؛ تکمیل خرید در مایکت کمی بعد دوباره انجام می‌شود.", "The pack was added; Myket purchase cleanup will retry later.")
                } else null
                processNext(purchases, silent, granted + 1, failureMessage ?: consumeMessage)
            }
        }.onFailure {
            api.logTelemetry("myket_purchase_consume_failed", mapOf("sku" to purchase.sku, "error" to it.javaClass.simpleName))
            val consumeMessage = tr("بسته به حساب اضافه شد؛ تکمیل خرید در مایکت کمی بعد دوباره انجام می‌شود.", "The pack was added; Myket purchase cleanup will retry later.")
            processNext(purchases, silent, granted + 1, failureMessage ?: consumeMessage)
        }
    }

    private fun refreshStatus() {
        if (io.isShutdown) return
        status.text = tr("در حال خواندن…", "Loading…")
        io.execute {
            val line = runCatching { describe(api.subscription()) }
                .getOrElse { tr("اکنون اشتراک خوانده نمی‌شود.", "The subscription can't be read now.") }
            runOnUiThread { if (!isClosing()) status.text = line }
        }
    }

    private fun releaseHelper() {
        flow.onDisconnected()
        runCatching { helper?.dispose() }
        helper = null
        if (ownsConnection) {
            ownsConnection = false
            MyketBillingConnection.release()
        }
    }

    private fun isClosing(): Boolean = isFinishing || isDestroyed

    private fun say(text: String) {
        message.text = text
    }

    private companion object {
        // The shop binds the purchase token to the signed-in account; the payload contains no credential or identity.
        const val DEVELOPER_PAYLOAD = "mirza-keyboard"
        const val STATE_PLAN = "waiting_plan"
        /** The chosen plan was not bought because Myket's earlier purchases could not be read first. */
        val NOT_BOUGHT get() = tr("خریدهای قبلی از مایکت خوانده نشد، برای همین خرید انجام نشد. اگر بسته می‌خواهید، دوباره روی آن بزنید.", "Earlier Myket purchases could not be read, so nothing was bought. Tap the pack again if you want it.")
    }
}

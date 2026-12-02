package app.getmirza.keyboard.billing

import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import app.getmirza.keyboard.BuildConfig
import app.getmirza.keyboard.CoinPacks
import app.getmirza.keyboard.MyketPurchaseDecision
import app.getmirza.keyboard.PendingPurchase
import app.getmirza.keyboard.SubscriptionPlan
import app.getmirza.keyboard.SubscriptionPlans
import app.getmirza.keyboard.describe
import app.getmirza.keyboard.myketPurchaseDecision
import app.getmirza.keyboard.myketRestorableSkus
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
    private var connected = false
    private var busy = false
    /** The plan chosen on «اشتراک‌ها»: bought only after the silent restore found nothing of ours owned. */
    private var pending = PendingPurchase(null)
    /** The silent restore found an earlier paid purchase while a plan was waiting: say that it was added instead. */
    private var announceEarlier = false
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
                addView(secondaryButton(tr("بازیابی خرید", "Restore purchase")) { restore(silent = false) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
        })

        if (!api.auth.isSignedIn) {
            status.text = tr("برای خرید بسته، اول وارد حساب میرزا شوید.", "Sign in to Mirza first to buy a pack.")
            return
        }
        if (savedInstanceState == null) pending = PendingPurchase.of(intent.getStringExtra(SubscriptionPlans.EXTRA_SKU))
        drawPlans()
        refreshStatus()
        connect()
    }

    /** singleTop: a second «خرید» while this screen is open starts nothing more (review of alpha53, 1 Dec). */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        api.logTelemetry("myket_purchase_screen_again")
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
            plans.addView(primaryButton(plan.label(prices[plan.sku])) { buy(plan.sku) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
        for (pack in CoinPacks.all) {
            plans.addView(primaryButton(pack.label(prices[pack.sku])) { buy(pack.sku) },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    private fun connect() {
        if (connected || ownsConnection || isClosing()) return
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
                    connected = true
                    restore(silent = true)
                }
            }
        }.onFailure {
            api.logTelemetry("myket_billing_setup_failed", mapOf("error" to it.javaClass.simpleName))
            say(tr("به مایکت وصل نشد. دوباره امتحان کنید.", "Could not reach Myket. Try again."))
            releaseHelper()
        }
    }

    /** A plan tapped on this screen; a plan still waiting from «اشتراک‌ها» is dropped. */
    private fun buy(sku: String) {
        pending.drop()
        startPurchase(sku)
    }

    private fun startPurchase(sku: String) {
        if (!connected) {
            connect()
            say(tr("هنوز به مایکت وصل نشده. چند لحظه بعد دوباره بزنید.", "Not connected to Myket yet. Try again in a moment."))
            return
        }
        if (busy) return
        busy = true
        api.logTelemetry("myket_purchase_start", mapOf("sku" to sku))
        val billing = helper ?: run {
            busy = false
            return
        }
        runCatching {
            billing.launchPurchaseFlow(this, sku, { result, purchase ->
                if (isClosing()) return@launchPurchaseFlow
                if (result.isFailure || purchase == null) {
                    busy = false
                    if (result.response == IabHelper.BILLING_RESPONSE_RESULT_USER_CANCELED) {
                        api.logTelemetry("myket_purchase_canceled", mapOf("sku" to sku))
                    } else {
                        api.logTelemetry("myket_purchase_failed", mapOf("sku" to sku, "response" to result.response))
                        say(tr("خرید انجام نشد. دوباره امتحان کنید.", "The purchase did not go through. Try again."))
                    }
                    return@launchPurchaseFlow
                }
                api.logTelemetry("myket_purchase_paid", mapOf("sku" to purchase.sku))
                handOver(listOf(purchase), silent = false)
            }, DEVELOPER_PAYLOAD)
        }.onFailure {
            busy = false
            api.logTelemetry("myket_purchase_failed", mapOf("sku" to sku, "error" to it.javaClass.simpleName))
            say(tr("خرید انجام نشد. دوباره امتحان کنید.", "The purchase did not go through. Try again."))
        }
    }

    private val sellableSkus: List<String> get() = SubscriptionPlans.all.map { it.sku } + CoinPacks.all.map { it.sku }

    private fun restore(silent: Boolean) {
        if (!connected) {
            connect()
            if (!silent) say(tr("هنوز به مایکت وصل نشده. چند لحظه بعد دوباره بزنید.", "Not connected to Myket yet. Try again in a moment."))
            return
        }
        if (busy) return
        busy = true
        val billing = helper ?: run {
            busy = false
            return
        }
        runCatching {
            billing.queryInventoryAsync(true, sellableSkus) { result, inventory ->
                if (isClosing()) return@queryInventoryAsync
                if (result.isFailure || inventory == null) {
                    busy = false
                    api.logTelemetry("myket_inventory_failed", mapOf("response" to result.response))
                    if (!silent) say(tr("خریدها از مایکت خوانده نشد. دوباره امتحان کنید.", "Could not read purchases from Myket. Try again."))
                    else if (pending.restoreFailed()) say(NOT_BOUGHT)
                    return@queryInventoryAsync
                }
                prices = sellableSkus.mapNotNull { sku -> inventory.getSkuDetails(sku)?.price?.let { sku to it } }.toMap()
                drawPlans()
                val purchases = inventory.allPurchases
                val ours = myketRestorableSkus(purchases.map { it.sku }).toSet()
                val owned = purchases.filter { it.sku in ours }
                when (val next = pending.restored(ownedAny = owned.isNotEmpty())) {
                    // A paid purchase whose hand-over failed: it is added, and no second payment starts (review, 1 Dec).
                    PendingPurchase.Next.EarlierAdded -> {
                        api.logTelemetry("myket_pending_skipped_owned")
                        announceEarlier = true
                        handOver(owned, silent = false)
                    }
                    is PendingPurchase.Next.Buy -> {
                        busy = false
                        startPurchase(next.sku)
                    }
                    PendingPurchase.Next.Nothing -> if (owned.isEmpty()) {
                        busy = false
                        if (!silent) say(tr("خرید مصرف‌نشده‌ای در مایکت پیدا نشد.", "No unconsumed purchase was found in Myket."))
                    } else {
                        handOver(owned, silent)
                    }
                }
            }
        }.onFailure {
            busy = false
            api.logTelemetry("myket_inventory_failed", mapOf("error" to it.javaClass.simpleName))
            if (!silent) say(tr("خریدها از مایکت خوانده نشد. دوباره امتحان کنید.", "Could not read purchases from Myket. Try again."))
            else if (pending.restoreFailed()) say(NOT_BOUGHT)
        }
    }

    private fun handOver(purchases: List<Purchase>, silent: Boolean) {
        if (io.isShutdown) return
        busy = true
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
            busy = false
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
        val billing = helper ?: return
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
        connected = false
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
        /** The chosen plan was not bought because Myket's earlier purchases could not be read first. */
        val NOT_BOUGHT get() = tr("خریدهای قبلی از مایکت خوانده نشد، برای همین خرید انجام نشد. اگر بسته می‌خواهید، دوباره روی آن بزنید.", "Earlier Myket purchases could not be read, so nothing was bought. Tap the pack again if you want it.")
    }
}

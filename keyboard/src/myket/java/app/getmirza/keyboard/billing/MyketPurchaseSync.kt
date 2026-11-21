package app.getmirza.keyboard.billing

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.getmirza.keyboard.BuildConfig
import app.getmirza.keyboard.MyketPurchaseDecision
import app.getmirza.keyboard.SubscriptionPlans
import app.getmirza.keyboard.myketPurchaseDecision
import app.getmirza.keyboard.myketRestorableSkus
import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Prefs
import ir.myket.billingclient.IabHelper
import ir.myket.billingclient.util.Purchase
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Myket-only, headless restore started by SubscriptionCard through reflection. */
object MyketPurchaseSync {
    @JvmStatic
    fun start(context: Context) {
        if (!MyketBillingConnection.acquire()) return
        Runner(context.applicationContext).start()
    }

    private class Runner(private val context: Context) {
        private val api = MirzaApi(Prefs(context))
        private val main = Handler(Looper.getMainLooper())
        private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-myket-sync") }
        private val finished = AtomicBoolean(false)
        private var helper: IabHelper? = null

        fun start() {
            if (!api.auth.isSignedIn) return finish()
            if (BuildConfig.MYKET_RSA_KEY.isBlank()) {
                api.logTelemetry("myket_billing_key_missing")
                return finish()
            }
            val billing = IabHelper(context, BuildConfig.MYKET_RSA_KEY)
            helper = billing
            runCatching {
                billing.startSetup { result ->
                    if (result.isFailure) {
                        api.logTelemetry("myket_billing_setup_failed", mapOf("response" to result.response))
                        finish()
                    } else {
                        queryOwned(billing)
                    }
                }
            }.onFailure {
                api.logTelemetry("myket_billing_setup_failed", mapOf("error" to it.javaClass.simpleName))
                finish()
            }
        }

        private fun queryOwned(billing: IabHelper) {
            runCatching {
                billing.queryInventoryAsync(false, SubscriptionPlans.all.map { it.sku }) { result, inventory ->
                    if (result.isFailure || inventory == null) {
                        api.logTelemetry("myket_inventory_failed", mapOf("response" to result.response))
                        finish()
                        return@queryInventoryAsync
                    }
                    val purchases = inventory.allPurchases
                    val ours = myketRestorableSkus(purchases.map { it.sku }).toSet()
                    verifyNext(billing, ArrayDeque(purchases.filter { it.sku in ours }))
                }
            }.onFailure {
                api.logTelemetry("myket_inventory_failed", mapOf("error" to it.javaClass.simpleName))
                finish()
            }
        }

        private fun verifyNext(billing: IabHelper, purchases: ArrayDeque<Purchase>) {
            if (finished.get()) return
            val purchase = purchases.pollFirst() ?: return finish()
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
                main.post {
                    when (decision) {
                        MyketPurchaseDecision.Consume -> consume(billing, purchase, purchases)
                        is MyketPurchaseDecision.Keep -> verifyNext(billing, purchases)
                    }
                }
            }
        }

        private fun consume(billing: IabHelper, purchase: Purchase, purchases: ArrayDeque<Purchase>) {
            runCatching {
                billing.consumeAsync(purchase) { _, result ->
                    api.logTelemetry(
                        if (result.isSuccess) "myket_purchase_consumed" else "myket_purchase_consume_failed",
                        mapOf("sku" to purchase.sku, "response" to result.response),
                    )
                    verifyNext(billing, purchases)
                }
            }.onFailure {
                api.logTelemetry("myket_purchase_consume_failed", mapOf("sku" to purchase.sku, "error" to it.javaClass.simpleName))
                verifyNext(billing, purchases)
            }
        }

        private fun finish() {
            if (!finished.compareAndSet(false, true)) return
            runCatching { helper?.dispose() }
            helper = null
            io.shutdown()
            MyketBillingConnection.release()
        }
    }
}

package app.getmirza.keyboard

import app.getmirza.qalam.ApiException

sealed interface MyketPurchaseDecision {
    data object Consume : MyketPurchaseDecision
    data class Keep(val message: String) : MyketPurchaseDecision
}

/** The server is authoritative: only its successful answer permits consuming the Myket purchase. */
fun myketPurchaseDecision(httpCode: Int? = null, failure: Throwable? = null): MyketPurchaseDecision {
    val code = (failure as? ApiException)?.code ?: httpCode
    return if (code == 200) {
        MyketPurchaseDecision.Consume
    } else {
        MyketPurchaseDecision.Keep(SubscriptionPlans.myketVerifyError(failure ?: ApiException(code ?: 0, "")))
    }
}

/** Unknown owned products (neither a dictation pack nor a coin pack) are never sent to Mirza or consumed. */
fun myketRestorableSkus(skus: Iterable<String>): List<String> =
    skus.filter { SubscriptionPlans.bySku(it) != null || CoinPacks.bySku(it) != null }

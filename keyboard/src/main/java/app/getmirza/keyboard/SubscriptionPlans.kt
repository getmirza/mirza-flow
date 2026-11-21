package app.getmirza.keyboard

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.Dates
import app.getmirza.qalam.tr

/**
 * The monthly online dictation packages (owner, 2026-11-16). The SKU ids are the products in the Bazaar and Myket
 * panels and in the shop's catalog; a store SKU cannot change after release, so these never change either.
 */
data class SubscriptionPlan(val sku: String, val hours: Int, val priceToman: Int) {
    /** «۵ ساعت در ماه، ۱۹۹ هزار تومان». [storePrice] is Bazaar's own price text when it could be read. */
    fun label(storePrice: String? = null): String {
        val price = storePrice ?: tr("${priceToman / 1000} هزار تومان", "${priceToman / 1000}k toman")
        return Dates.persianDigits(tr("$hours ساعت در ماه، $price", "$hours h a month, $price"))
    }
}

object SubscriptionPlans {
    val all = listOf(
        SubscriptionPlan("dictation_1h_monthly", hours = 1, priceToman = 99_000),
        SubscriptionPlan("dictation_5h_monthly", hours = 5, priceToman = 199_000),
        SubscriptionPlan("dictation_10h_monthly", hours = 10, priceToman = 349_000),
    )

    fun bySku(sku: String): SubscriptionPlan? = all.firstOrNull { it.sku == sku }

    /** What the user reads when the shop could not add a purchase's hours; the purchase itself stays in Bazaar. */
    fun verifyError(error: Throwable): String = when ((error as? ApiException)?.code) {
        409 -> tr("این خرید به حساب میرزای دیگری وصل است. با همان حساب وارد شوید.", "This purchase belongs to another Mirza account. Sign in with that account.")
        402 -> tr("بازار این خرید را تأیید نکرد. اگر پولی کم شده، با پشتیبانی تماس بگیرید.", "Bazaar did not confirm this purchase. If you were charged, contact support.")
        401, 403 -> tr("دوباره وارد حساب میرزا شوید.", "Sign in to Mirza again.")
        else -> tr("خرید در بازار انجام شده ولی هنوز به حساب شما اضافه نشده. چند دقیقهٔ دیگر «بازیابی خرید» را بزنید.", "The purchase is done in Bazaar but not yet added to your account. Tap «Restore» in a few minutes.")
    }

    /** What the user reads when a paid Myket pack could not be granted; the purchase stays unconsumed in Myket. */
    fun myketVerifyError(error: Throwable): String = when ((error as? ApiException)?.code) {
        409 -> tr("این خرید به حساب میرزای دیگری وصل است. با همان حساب وارد شوید.", "This purchase belongs to another Mirza account. Sign in with that account.")
        402 -> tr("مایکت این خرید را تأیید نکرد. اگر پولی کم شده، با پشتیبانی تماس بگیرید.", "Myket did not confirm this purchase. If you were charged, contact support.")
        400 -> tr("بستهٔ این خرید در میرزا پیدا نشد. خرید مصرف نشده است؛ با پشتیبانی تماس بگیرید.", "Mirza could not find this purchase's pack. It was not consumed; contact support.")
        401, 403 -> tr("دوباره وارد حساب میرزا شوید.", "Sign in to Mirza again.")
        else -> tr("خرید در مایکت انجام شده ولی هنوز به حساب شما اضافه نشده. کمی بعد «بازیابی خرید» را بزنید.", "The purchase is done in Myket but not yet added to your account. Tap «Restore» in a moment.")
    }

    /** What the user reads when the site's payment page could not be opened (site build). */
    fun siteBuyError(error: Throwable): String = when ((error as? ApiException)?.code) {
        401, 403 -> tr("دوباره وارد حساب میرزا شوید.", "Sign in to Mirza again.")
        else -> tr("صفحهٔ پرداخت اکنون باز نشد. کمی بعد دوباره امتحان کنید.", "The payment page didn't open. Try again in a moment.")
    }
}

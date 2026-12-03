package app.getmirza.keyboard

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.Dates
import app.getmirza.qalam.tr

/**
 * The monthly online dictation packages (owner, 2026-11-16). The SKU ids are the products in the Bazaar and Myket
 * panels and in the shop's catalog; a store SKU cannot change after release, so these never change either.
 */
data class SubscriptionPlan(val sku: String, val hours: Int, val priceToman: Int) {
    /**
     * The plan's name (owner, 3 Dec: "we moved away from time-limited packs"; like ChatGPT no exact amount is shown,
     * [hours] stays only for the shop and the stores).
     */
    fun name(): String = when (hours) {
        1 -> tr("پایه", "Basic")
        5 -> tr("استاندارد", "Standard")
        else -> tr("حرفه‌ای", "Pro")
    }

    /** What the plan is for, in one line. */
    fun benefit(): String = when (hours) {
        1 -> tr("برای پیام‌های کوتاه هر روز", "For short messages every day")
        5 -> tr("برای کسی که هر روز زیاد می‌نویسد", "For writing a lot every day")
        else -> tr("برای کار و نوشتن طولانی", "For work and long writing")
    }

    /** The price a month: «۱۹۹ هزار تومان در ماه». [storePrice] is the store's own price text when it could be read. */
    fun price(storePrice: String? = null): String =
        Dates.persianDigits(storePrice?.let { tr("$it در ماه", "$it a month") } ?: tr("${priceToman / 1000} هزار تومان در ماه", "${priceToman / 1000}k toman a month"))

    /** «استاندارد، ۱۹۹ هزار تومان در ماه». */
    fun label(storePrice: String? = null): String = tr("${name()}، ${price(storePrice)}", "${name()}, ${price(storePrice)}")
}

/**
 * A pay-as-you-go coin pack (owner, 22 Nov: «پرداخت به اندازه‌ی مصرف»). The SKU ids are the store products' ids and the
 * shop's (coins_100, coins_300, coins_1200). [bonus] coins are a gift inside [coins]; the price is never in the app:
 * a store shows its own price, and the site shows the shop's live price at checkout.
 */
data class CoinPack(val sku: String, val coins: Int, val bonus: Int = 0) {
    /** «۱۲۰۰ سکه (۲۰۰ سکه هدیه)، ۲۴۰٬۰۰۰ تومان». [storePrice] only when the store said it. */
    fun label(storePrice: String? = null): String {
        val count = if (bonus > 0) tr("$coins سکه ($bonus سکه هدیه)", "$coins coins ($bonus bonus)") else tr("$coins سکه", "$coins coins")
        val text = if (storePrice != null) tr("$count، $storePrice", "$count, $storePrice") else count
        return Dates.persianDigits(text)
    }
}

object CoinPacks {
    val all = listOf(
        CoinPack("coins_100", coins = 100),
        CoinPack("coins_300", coins = 300),
        CoinPack("coins_1200", coins = 1200, bonus = 200),
    )

    fun bySku(sku: String): CoinPack? = all.firstOrNull { it.sku == sku }

    fun label(pack: CoinPack, storePrice: String?): String = pack.label(storePrice)
}

object SubscriptionPlans {
    /** The plan chosen on «اشتراک‌ها»; the Bazaar and Myket screens start its purchase once they are connected. */
    const val EXTRA_SKU = "app.getmirza.keyboard.extra.PLAN_SKU"

    /** Under the plans (owner, 3 Dec): no amounts, use is fair. The server's limits wait for the owner's decision. */
    val FAIR_USE get() = tr("استفاده‌ی منصفانه", "Fair use")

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
        else -> tr("خرید در بازار انجام شده ولی هنوز به حساب شما اضافه نشده. چند دقیقه‌ی دیگر «بازیابی خرید» را بزنید.", "The purchase is done in Bazaar but not yet added to your account. Tap «Restore» in a few minutes.")
    }

    /** What the user reads when a paid Myket pack could not be granted; the purchase stays unconsumed in Myket. */
    fun myketVerifyError(error: Throwable): String = when ((error as? ApiException)?.code) {
        409 -> tr("این خرید به حساب میرزای دیگری وصل است. با همان حساب وارد شوید.", "This purchase belongs to another Mirza account. Sign in with that account.")
        402 -> tr("مایکت این خرید را تأیید نکرد. اگر پولی کم شده، با پشتیبانی تماس بگیرید.", "Myket did not confirm this purchase. If you were charged, contact support.")
        400 -> tr("بسته‌ی این خرید در میرزا پیدا نشد. خرید مصرف نشده است؛ با پشتیبانی تماس بگیرید.", "Mirza could not find this purchase's pack. It was not consumed; contact support.")
        401, 403 -> tr("دوباره وارد حساب میرزا شوید.", "Sign in to Mirza again.")
        else -> tr("خرید در مایکت انجام شده ولی هنوز به حساب شما اضافه نشده. کمی بعد «بازیابی خرید» را بزنید.", "The purchase is done in Myket but not yet added to your account. Tap «Restore» in a moment.")
    }

    /** What the user reads when the site's payment page could not be opened (site build). */
    fun siteBuyError(error: Throwable): String = when ((error as? ApiException)?.code) {
        401, 403 -> tr("دوباره وارد حساب میرزا شوید.", "Sign in to Mirza again.")
        else -> tr("صفحه‌ی پرداخت اکنون باز نشد. کمی بعد دوباره امتحان کنید.", "The payment page didn't open. Try again in a moment.")
    }
}

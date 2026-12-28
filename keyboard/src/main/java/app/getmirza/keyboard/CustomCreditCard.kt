package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import app.getmirza.qalam.Dates
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Snack
import app.getmirza.qalam.UiStyle
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException

/**
 * «اعتبار دلخواه» (owner, 20 Dec 2026): under the three packages, a number of minutes the person chooses, bought for a
 * year. The price is the shop's (1.2 coins a minute at the live dollar rate), shown before paying, and the payment is
 * always the shop's secure page, whatever store the app came from: a store cannot sell a free amount.
 */
class CustomCreditCard(
    private val activity: Activity,
    private val api: MirzaApi,
    private val io: Executor,
    private val signedIn: () -> Boolean,
    private val onSignIn: () -> Unit,
    private val gate: TapGate = TapGate(),
) {
    private var wanted = 0
    private var ask = Runnable {}
    private val priceLine = activity.text("", MirzaTokens.Type.body2, MirzaTokens.textPrimary)
    private val input = EditText(activity).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(Dates.persianDigits(DEFAULT.toString()))
        background = UiStyle.inputBg(activity)
        setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
        contentDescription = tr("تعداد دقیقه", "Minutes")
        textSize = 16f
        setTextColor(MirzaTokens.textPrimary)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                // One price a pause in typing, not one a key.
                val minutes = parse(s?.toString().orEmpty())
                wanted = minutes ?: 0
                removeCallbacks(ask)
                ask = Runnable { quote(minutes) }
                postDelayed(ask, 500)
            }
        })
    }

    val view = activity.card {
        addView(activity.cardTitle(tr("اعتبار دلخواه", "Custom credit")))
        addView(activity.text(tr("هر تعداد دقیقه که می‌خواهید، برای یک سال. هر دقیقه ۱٫۲ سکه.", "Any number of minutes, for a year. Each minute is 1.2 coins."), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        addView(priceLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(activity.text(tr("پرداخت در صفحه‌ی امن میرزا.", "Paid on Mirza's secure page."), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(activity.primaryButton(tr("خرید", "Buy")) { if (gate.pass()) buy() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
    }

    init { quote(parse(input.text.toString())) }

    private fun quote(minutes: Int?) {
        wanted = minutes ?: 0
        if (minutes == null) { priceLine.text = tr("عددی بین ${fa(MIN)} تا ${fa(MAX)} بنویسید.", "Enter a number from $MIN to $MAX."); return }
        if (!signedIn()) { priceLine.text = ""; return }
        priceLine.text = tr("در حال محاسبه…", "Calculating…")
        val asked = minutes
        try {
            io.execute {
                val price = runCatching { api.keyboardCreditQuote(asked) }
                activity.runOnUiThread {
                    if (asked != wanted || activity.isFinishing) return@runOnUiThread
                    priceLine.text = price.fold({ tr("قیمت: ${toman(it)}", "Price: ${toman(it)}") },
                        { tr("قیمت اکنون خوانده نشد.", "The price could not be read now.") })
                }
            }
        } catch (_: RejectedExecutionException) {}
    }

    private fun buy() {
        val minutes = parse(input.text.toString()) ?: return Snack.show(activity, priceLine.text.toString(), long = true)
        if (!signedIn()) return onSignIn()
        Snack.show(activity, tr("در حال باز کردن صفحه‌ی پرداخت…", "Opening the payment page…"))
        try {
            io.execute {
                val link = runCatching { api.keyboardCreditLink(minutes) }
                activity.runOnUiThread {
                    if (activity.isFinishing) return@runOnUiThread
                    link.onSuccess { url ->
                        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            .onFailure { Snack.show(activity, tr("مرورگری برای پرداخت پیدا نشد.", "No browser to pay in."), long = true) }
                    }.onFailure { Snack.show(activity, SubscriptionPlans.siteBuyError(it), long = true) }
                }
            }
        } catch (_: RejectedExecutionException) {}
    }

    companion object {
        const val MIN = 30
        const val MAX = 6000
        const val DEFAULT = 300

        /** Latin or Persian or Arabic digits to a number in range, else null. */
        fun parse(raw: String): Int? {
            val digits = raw.map { c ->
                when (c) {
                    in '۰'..'۹' -> '0' + (c - '۰')
                    in '٠'..'٩' -> '0' + (c - '٠')
                    else -> c
                }
            }.filter { it.isDigit() }.joinToString("")
            val n = digits.toIntOrNull() ?: return null
            return n.takeIf { it in MIN..MAX }
        }

        private fun fa(n: Int) = Dates.persianDigits(n.toString())

        /** «۳٬۲۴۰٬۰۰۰ ریال» as toman: the shop prices in rials, people read toman. */
        fun toman(rials: Long): String = Dates.persianDigits(
            tr("%,d تومان".format(java.util.Locale.US, rials / 10).replace(',', '٬'), "%,d toman".format(java.util.Locale.US, rials / 10)))
    }
}

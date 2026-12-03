package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.LinearLayout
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
import app.getmirza.qalam.Dates
import java.util.concurrent.Executor

/**
 * «دیکته‌ی آنلاین، ماهانه» on the keyboard app's «اشتراک‌ها» (owner-approved mockup, 1 Dec): the three monthly plans as
 * rows to choose from, where they are paid, and one «خرید». Buying goes through the build's own path ([buy]): the
 * Bazaar or Myket screen with the chosen plan, or the shop's payment page on the site build.
 */
class KeyboardPlansCard(
    private val activity: Activity,
    private val store: String = BuildConfig.STORE,
    /** A double tap on «خرید» starts one purchase (review of alpha53, 1 Dec). */
    private val gate: TapGate = TapGate(),
    private val buy: (SubscriptionPlan) -> Unit,
) {
    private var chosen = SubscriptionPlans.all.first()
    private val rows = SubscriptionPlans.all.associateWith { plan -> row(plan) }

    val view = activity.card {
        addView(activity.cardTitle(tr("دیکته‌ی آنلاین، ماهانه", "Online dictation, monthly")))
        rows.values.forEach { addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) }) }
        addView(activity.text(SubscriptionPlans.FAIR_USE, MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(activity.text(storeLine(store), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(activity.primaryButton(tr("خرید", "Buy")) { if (gate.pass()) buy(chosen) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
    }

    init { paint() }

    private fun row(plan: SubscriptionPlan): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(48)
        setPadding(activity.dp(16), activity.dp(12), activity.dp(16), activity.dp(12))
        val pick = { chosen = plan; paint() }
        setOnClickListener { pick() }
        // Owner, 3 Dec: a name, a one-line benefit and a price; no hours.
        val words = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(activity.text(plan.name(), MirzaTokens.Type.subtitle1, MirzaTokens.textPrimary).apply { setOnClickListener { pick() } })
            addView(activity.text(plan.benefit(), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { setOnClickListener { pick() } })
        }
        val price = activity.text(plan.price(), MirzaTokens.Type.body2, MirzaTokens.textSecondary)
        price.setOnClickListener { pick() }
        addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(price, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = activity.dp(8) })
        isSelected = false
        contentDescription = "${plan.label()}. ${plan.benefit()}"
    }

    /** The chosen row has the main colour's border; the others a quiet one. */
    private fun paint() = rows.forEach { (plan, row) ->
        val on = plan == chosen
        row.isSelected = on
        row.background = UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.SHAPE),
            if (on) MirzaTokens.Accent.primary else MirzaTokens.alpha(MirzaTokens.grey500, 0.48f), activity.dp(if (on) 2 else 1))
    }

    companion object {
        /** Where the plans are paid: the build's store, or the site's payment page. */
        fun storeLine(store: String) = when (store) {
            "bazaar" -> tr("پرداخت با کافه‌بازار. دیکته‌ی آفلاین و تایپ همیشه رایگان است.", "Paid through Cafe Bazaar. Offline dictation and typing are always free.")
            "myket" -> tr("پرداخت با مایکت. دیکته‌ی آفلاین و تایپ همیشه رایگان است.", "Paid through Myket. Offline dictation and typing are always free.")
            else -> tr("پرداخت در صفحه‌ی امن میرزا. دیکته‌ی آفلاین و تایپ همیشه رایگان است.", "Paid on Mirza's secure page. Offline dictation and typing are always free.")
        }

        /** The build's own way to pay for [plan]: the store's screen with the plan chosen, or the site's payment page. */
        fun defaultBuy(activity: Activity, api: MirzaApi, io: Executor): (SubscriptionPlan) -> Unit = { plan ->
            when (BuildConfig.STORE) {
                "bazaar", "myket" -> runCatching {
                    activity.startActivity(Intent().setClassName(activity, if (BuildConfig.STORE == "myket") MYKET_SCREEN else BAZAAR_SCREEN)
                        .putExtra(SubscriptionPlans.EXTRA_SKU, plan.sku))
                }
                else -> SitePurchase.open(activity, api, io, plan.sku)
            }
        }
    }
}

/**
 * Site build: gets a package's payment link from the shop and opens it in the browser; the hours show on return.
 * One link at a time per page. The wait belongs to the page that asked (review of alpha53, 1 Dec, finding 3): a page
 * closed before its link came, or an executor that refused the job, never leaves «خرید» stuck for the next page.
 */
object SitePurchase {
    private var opening: java.lang.ref.WeakReference<Activity>? = null

    private fun waitingOn(activity: Activity): Boolean =
        opening?.get()?.let { it === activity && !it.isFinishing && !it.isDestroyed } == true

    fun open(activity: Activity, api: MirzaApi, io: Executor, sku: String) {
        if (waitingOn(activity)) return
        val mine = java.lang.ref.WeakReference(activity)
        opening = mine
        Snack.show(activity, tr("در حال باز کردن صفحه‌ی پرداخت…", "Opening the payment page…"))
        val job = Runnable {
            val link = runCatching { api.keyboardPurchaseLink(sku) }
            activity.runOnUiThread {
                if (opening === mine) opening = null
                if (activity.isFinishing) return@runOnUiThread
                link.onSuccess { url ->
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { Snack.show(activity, tr("مرورگری برای پرداخت پیدا نشد.", "No browser to pay in."), long = true) }
                }.onFailure { Snack.show(activity, SubscriptionPlans.siteBuyError(it), long = true) }
            }
        }
        try {
            io.execute(job)
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            if (opening === mine) opening = null // the page is closing: nothing waits
        }
    }
}

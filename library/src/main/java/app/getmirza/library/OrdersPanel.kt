package app.getmirza.library

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import app.getmirza.qalam.Dates
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Snack
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.appLayoutDirection
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.time.Instant

/** The user's standing orders ([AgentOrder]): when, what, how the last run went, and the switch. New ones are made by saying so. */
class OrdersPanel(
    private val activity: Activity,
    private val jalali: Boolean,
    private val chat: AgentChat,
    /** Says this to Mirza, on the page of the talk. */
    private val onAsk: (String) -> Unit,
    private val signedOut: () -> Boolean = { false },
    private val onSignIn: () -> Unit = {},
    private val switch: (AgentOrder, Boolean, (Boolean) -> Unit) -> Unit = AgentRunner::switch,
) {
    val view: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = appLayoutDirection
        setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(16))
    }
    private var shown: List<Any?>? = null
    /** Tapped, not yet known to the account: the switch stays where the user put it. */
    private val moving = HashMap<String, Boolean>()

    fun render() {
        val now = listOf(chat.orders, chat.ordersLeft, chat.offline, chat.down, moving.toMap(), signedOut())
        if (now == shown) return
        shown = now
        view.removeAllViews()
        val orders = chat.orders
        when {
            signedOut() -> {
                say(tr("از حسابتان بیرون آمده‌اید. برای دیدن دستورها وارد شوید.", "You are signed out. Sign in to see the orders."))
                view.addView(activity.primaryButton(tr("ورود", "Sign in")) { onSignIn() }, LinearLayout.LayoutParams(MATCH, activity.dp(48)))
            }
            orders == null -> say(when {
                chat.offline -> tr("اینترنت نیست؛ دستورها بعد از وصل شدن دیده می‌شوند.", "No internet; the orders are shown once you are online.")
                chat.down -> tr("میرزا الان در دسترس نیست. کمی بعد دوباره ببینید.", "Mirza cannot be reached now. Look again in a while.")
                else -> tr("در حال گرفتن دستورها…", "Getting the orders…")
            })
            orders.isEmpty() -> empty()
            else -> {
                orders.forEach { view.addView(row(it)) }
                chat.ordersLeft?.let { left ->
                    val n = Dates.persianDigits(left.toString())
                    say(if (left > 0) tr("امروز همه‌ی دستورها با هم تا $n بار دیگر اجرا می‌شوند. هر بار از سکه‌های حسابتان کم می‌شود.", "Today all orders together can run $left more times. Each run uses coins of your account.")
                        else tr("سقف امروز پر شد؛ دستورها فردا ادامه پیدا می‌کنند.", "Today's limit is reached; the orders go on tomorrow."))
                }
                say(tr("برای دستور تازه یا عوض کردن یکی، در گفت‌وگو به میرزا بگویید.", "To add or change an order, tell Mirza in the talk."))
            }
        }
    }

    private fun empty() {
        say(tr("به میرزا بگویید از این به بعد چه کاری را خودش انجام دهد. اول از شما «بله» می‌گیرد، و هر وقت بخواهید همین‌جا خاموشش می‌کنید.",
            "Tell Mirza what to do by itself from now on. It asks for your “yes” first, and you can switch it off here at any time."))
        listOf(
            tr("از این به بعد هر جلسه‌ی تازه را صورت‌جلسه کن", "From now on, write minutes of every new meeting"),
            tr("هر شب ساعت ۹ کارهای جلسه‌های امروز را بگو", "Every night at 9, tell me the tasks of today's meetings"),
        ).forEach { q ->
            view.addView(activity.textButton(q) { onAsk(q) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; textDirection = View.TEXT_DIRECTION_ANY_RTL },
                LinearLayout.LayoutParams(MATCH, activity.dp(48)))
        }
    }

    private fun row(o: AgentOrder): View = activity.card(padV = 4) {
        addView(ToggleRow(activity, o.whenText, o.task).apply {
            isChecked = moving[o.id] ?: o.on
            onChange = { on -> tap(o, on) }
        })
        if (o.id in moving) addView(line(tr("در حال فرستادن…", "Sending…")))
        else if (!o.on && o.why == "no_credit") addView(line(tr("سکه‌ی حسابتان تمام شد و این دستور خاموش شد. بعد از گرفتن سکه دوباره روشنش کنید.", "Your coins ran out and this order was switched off. Switch it on again after you get coins."), MirzaTokens.Accent.error))
        if (o.inBot) addView(line(tr("نتیجه در بات می‌آید.", "The results come in the bot.")))
        o.last?.let { addView(line(last(it))) }
    }

    private fun last(r: AgentOrder.Run): String {
        val at = runCatching { Dates.whenLabel(Instant.parse(r.at).epochSecond, Dates.now(), jalali) }.getOrDefault("")
        val how = when (r.state) {
            "done" -> tr("انجام شد", "done")
            "skipped" -> if (r.reason == "switched_off") tr("پیش از اجرا خاموش شد", "switched off before it ran") else tr("مربوط نبود", "not what the order means")
            "failed" -> tr("نشد", "did not work")
            else -> tr("در حال انجام", "going on")
        }
        return listOf(tr("آخرین بار", "Last time") + ": " + at, r.title.ifEmpty { null }?.let { tr("«$it»", "“$it”") }, how).filterNotNull().joinToString(" — ")
    }

    private fun tap(o: AgentOrder, on: Boolean) {
        if (o.id in moving) { shown = null; return render() } // one at a time; put it back
        moving[o.id] = on
        render()
        switch(o, on) { ok ->
            moving -= o.id
            if (activity.isDestroyed || activity.isFinishing) {
                // Gone from the page believing it is off, while it still runs and is paid for.
                if (!ok) Snack.show(activity.applicationContext, tr("دستور «${o.whenText}» شاید عوض نشده باشد؛ دوباره نگاه کنید.", "The order “${o.whenText}” may not have changed; look again."), long = true)
                return@switch
            }
            shown = null
            render()
            Snack.show(activity, when {
                !ok -> tr("تأیید نشد؛ کلید را دوباره ببینید.", "Not confirmed; look at the switch again.")
                on -> tr("روشن شد؛ از این به بعد انجام می‌شود.", "On; it is done from now on.")
                else -> tr("خاموش شد.", "Off.")
            })
        }
    }

    private fun say(words: String) = view.addView(activity.text(words, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL },
        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4); bottomMargin = activity.dp(8) })

    private fun line(words: String, color: Int = MirzaTokens.textSecondary) =
        activity.text(words, MirzaTokens.Type.caption, color).apply { textDirection = View.TEXT_DIRECTION_ANY_RTL; setPadding(0, 0, 0, activity.dp(8)) }
}

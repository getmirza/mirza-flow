package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.GiftLevel
import app.getmirza.qalam.GiftStatus
import app.getmirza.qalam.Icon
import app.getmirza.qalam.IconView
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.UiStyle
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.pressable
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.util.concurrent.Executor

/**
 * The subscription card at the top of the main screen (owner, 3 Dec): always there, the whole card opens «اشتراک‌ها»
 * (or the sign-in when signed out), with one action. Never empty: the last known status shows at once and is read
 * again; without one, a loading line. The words come from [StatusCardModel]. The account page shows the same card.
 */
class StatusCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val io: Executor,
    private val onSignIn: () -> Unit,
    /** The session ended while the status was read: the page draws its account again. */
    private val onSignedOut: () -> Unit = {},
    /** Each new status (read or last known), for the account page's minutes. */
    private val onStatus: (DictationSubscription?) -> Unit = {},
    /** Blocking read of the status; the server's by default. */
    private val fetch: () -> DictationSubscription = { api.subscription() },
    /** On the account page, whose «اشتراک‌ها» row right under it opens the same page as «جزئیات». */
    private val onAccountPage: Boolean = false,
) {
    /** What the card shows now (tests read it). */
    var face: StatusFace? = null
        private set

    /**
     * Compact one-row mode when another primary CTA (keyboard setup) owns the screen's attention
     * (owner + Hamidi, 5 Dec 2026): no big title or button competing with the setup card.
     */
    var compact: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            face?.let { draw(it) }
        }

    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view: LinearLayout = activity.card { addView(body) }.apply {
        isClickable = true
        isFocusable = true
        foreground = pressable(activity)
        setOnClickListener { act(face?.action, wholeCard = true) }
    }

    fun refresh() {
        if (!api.auth.isSignedIn) return show(null, read = true, refreshing = false)
        val cached = StatusStore.read(prefs)
        show(cached, read = true, refreshing = true)
        val user = prefs.userId // a read that lands after an account switch is not saved under the new account
        io.execute {
            val result = runCatching { fetch() }
            result.getOrNull()?.takeIf { prefs.userId == user }?.let { StatusStore.noteEnded(prefs, cached, it); StatusStore.write(prefs, it) }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                if (result.isFailure && !api.auth.isSignedIn) {
                    show(null, read = true, refreshing = false)
                    onSignedOut()
                    return@runOnUiThread
                }
                result.fold({ show(it, read = true, refreshing = false) }, { show(cached, read = false, refreshing = false) })
            }
        }
    }

    internal fun show(sub: DictationSubscription?, read: Boolean, refreshing: Boolean) {
        val f = StatusCardModel.face(api.auth.isSignedIn, prefs.sessionEndedNotice, sub, read, refreshing,
            prefs.subscriptionEnded, System.currentTimeMillis())
        face = f
        onStatus(sub)
        draw(f)
    }

    private fun draw(f: StatusFace) {
        body.removeAllViews()
        val accent = if (f.warn) MirzaTokens.Accent.warning else MirzaTokens.Accent.primary
        val icon = when (f.kind) {
            StatusKind.SIGNED_OUT, StatusKind.SESSION_ENDED -> Icon.USER
            StatusKind.FAILED -> Icon.REFRESH
            StatusKind.LOW, StatusKind.ENDED -> Icon.WARNING
            else -> Icon.CREDIT
        }
        if (compact) {
            view.background = UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD))
            body.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(android.widget.FrameLayout(activity).apply {
                    background = UiStyle.rect(MirzaTokens.alpha(accent, MirzaTokens.SOFT_BG), activity.dp(16))
                    addView(IconView(activity, icon, accent).apply { isClickable = false },
                        android.widget.FrameLayout.LayoutParams(activity.dp(18), activity.dp(18), Gravity.CENTER))
                }, LinearLayout.LayoutParams(activity.dp(32), activity.dp(32)))
                val summary = listOfNotNull(f.title, f.amount, f.usage, f.until).filter { it.isNotBlank() }.joinToString(" · ")
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(activity.text(tr("اشتراک دیکته", "Dictation plan"), MirzaTokens.Type.label, MirzaTokens.textSecondary))
                    addView(activity.text(summary, MirzaTokens.Type.caption, MirzaTokens.textPrimary).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(12); marginEnd = activity.dp(8) })
                addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false },
                    LinearLayout.LayoutParams(activity.dp(18), activity.dp(18)))
            })
            view.contentDescription = listOfNotNull(tr("اشتراک دیکته", "Dictation plan"), f.title, f.amount, f.until)
                .filter { it.isNotBlank() }
                .joinToString(tr("، ", ", "))
            return
        }
        view.background = if (f.warn) UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD), MirzaTokens.warning.main, activity.dp(1))
        else UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD))

        // The heading line: an icon in a soft circle, «اشتراک دیکته» above the plan's name.
        body.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(android.widget.FrameLayout(activity).apply {
                background = UiStyle.rect(MirzaTokens.alpha(accent, MirzaTokens.SOFT_BG), activity.dp(20))
                addView(IconView(activity, icon, accent).apply { isClickable = false },
                    android.widget.FrameLayout.LayoutParams(activity.dp(22), activity.dp(22), Gravity.CENTER))
            }, LinearLayout.LayoutParams(activity.dp(40), activity.dp(40)))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(app.getmirza.qalam.tr("اشتراک دیکته", "Dictation plan"), MirzaTokens.Type.label, MirzaTokens.textSecondary))
                addView(activity.text(f.title, MirzaTokens.Type.subtitle1, if (f.warn) accent else MirzaTokens.textPrimary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = activity.dp(12) })
        })

        f.amount?.let {
            body.addView(activity.text(it, MirzaTokens.Type.h4), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        }
        if (f.locked) {
            // Used up (owner, 27 Dec 2026): the bar shows what is left, so it is empty, with a lock and how much was used.
            body.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(IconView(activity, Icon.LOCK, accent).apply { isClickable = false },
                    LinearLayout.LayoutParams(activity.dp(18), activity.dp(18)).apply { marginEnd = activity.dp(8) })
                addView(bar(f.progress ?: 0f, accent), LinearLayout.LayoutParams(0, activity.dp(8), 1f))
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
            f.usage?.let {
                body.addView(activity.text(it, MirzaTokens.Type.caption, MirzaTokens.textSecondary),
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(6) })
            }
        } else f.progress?.let { body.addView(bar(it, accent), LinearLayout.LayoutParams(MATCH, activity.dp(8)).apply { topMargin = activity.dp(8) }) }
        f.until?.let {
            body.addView(activity.text(it, MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(6) })
        }
        // Loading: a moving line under the heading, no second sentence (review, 3 Dec).
        if (f.kind == StatusKind.LOADING) body.addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
        }, LinearLayout.LayoutParams(MATCH, activity.dp(8)).apply { topMargin = activity.dp(12) })
        f.note?.let {
            body.addView(noteRow(it, loading = it == app.getmirza.qalam.tr("در حال به‌روز کردن…", "Updating…")),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(if (f.amount == null) 4 else 8) })
        }
        // Offline chosen when the time ran out stays on after a purchase; say so (the way back is on «جزئیات»).
        if (prefs.useOfflineModel && (f.kind == StatusKind.ACTIVE || f.kind == StatusKind.LOW)) {
            body.addView(activity.text(app.getmirza.qalam.tr("دیکته‌ی آفلاین روشن است", "Offline dictation is on"),
                MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
        }

        val label = f.button ?: StatusCardModel.label(f.action)
        val strong = f.action == StatusAction.BUY || f.action == StatusAction.RENEW || f.action == StatusAction.SIGN_IN || f.action == StatusAction.RETRY
        val button: TextView = if (strong) activity.primaryButton(label) { act(f.action, wholeCard = false) }
        else activity.secondaryButton(label) { act(f.action, wholeCard = false) }
        // The card itself is the one button for the screen reader; its inner button would be a second stop to the same place.
        button.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        if (StatusCardModel.showsButton(f.action, onAccountPage)) body.addView(button, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(16) })

        // One name for the screen reader: what the card says and what a tap does.
        view.contentDescription = listOfNotNull(app.getmirza.qalam.tr("اشتراک دیکته", "Dictation plan"), f.title, f.amount, f.usage, f.until, f.note, label).joinToString(tr("، ", ", "))
    }

    private fun act(action: StatusAction?, wholeCard: Boolean) {
        Monitoring.event("status_card_tap", mapOf("action" to (action?.name ?: "none"), "card" to wholeCard))
        when (action) {
            StatusAction.SIGN_IN -> onSignIn()
            StatusAction.RETRY -> refresh()
            else -> activity.startActivity(Intent(activity, SubscriptionsActivity::class.java))
        }
    }

    private fun noteRow(label: String, loading: Boolean) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (loading) addView(ProgressBar(activity).apply { isIndeterminate = true; styleMirza() },
            LinearLayout.LayoutParams(activity.dp(14), activity.dp(14)).apply { marginEnd = activity.dp(8) })
        addView(activity.text(label, MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun bar(left: Float, color: Int) = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progress = (left.coerceIn(0f, 1f) * 1000).toInt()
        progressTintList = android.content.res.ColorStateList.valueOf(color)
        // A track that shows on the card in light and dark (review, 3 Dec: the neutral grey vanished on paper).
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.alpha(MirzaTokens.textSecondary, 0.3f))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        // Round ends, like the card's other shapes.
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, v.height / 2f)
        }
        clipToOutline = true
    }
}

/** The last known status per account, and whether a gift or plan ran out since it was last seen. */
internal object StatusStore {
    fun read(prefs: Prefs): DictationSubscription? {
        val raw = prefs.subscriptionCache
        val user = raw.substringBefore('\n', "")
        if (user.isEmpty() || user != prefs.userId) return null
        return runCatching { DictationSubscription.parse(raw.substringAfter('\n')) }.getOrNull()
    }

    fun write(prefs: Prefs, sub: DictationSubscription) {
        if (prefs.userId.isNotEmpty()) prefs.subscriptionCache = prefs.userId + "\n" + sub.toJson()
    }

    fun noteEnded(prefs: Prefs, before: DictationSubscription?, now: DictationSubscription) {
        val wasOn = before != null && GiftStatus.level(before, System.currentTimeMillis()) != GiftLevel.NONE
        val isOn = GiftStatus.level(now, System.currentTimeMillis()) != GiftLevel.NONE
        if (isOn) prefs.subscriptionEnded = ""
        else if (wasOn) prefs.subscriptionEnded = if (before!!.trial) "gift" else "plan"
    }
}

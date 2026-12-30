package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.os.UserManagerCompat
import app.getmirza.dictation.R as DictR
import app.getmirza.keyboard.BuildConfig
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * Pure show/hide policy, store intents and wording for the in-keyboard store rating prompt
 * (the build's own store; the site's build asks for whichever store the phone has, and stays quiet with none).
 *
 * Design: never interrupt typing or drafting, never show after an error or friction, never ask for
 * a specific star count or offer rewards, and respect dismissal (14-day cooldown, never after two
 * «بعداً» taps or after tapping «امتیاز»).
 */
object MirzaRatingPolicy {
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val MIN_INSTALL_AGE_MS = 5L * DAY_MS
    const val MIN_ACTIVE_DAYS = 3
    const val MIN_CLEAN_DICTATIONS = 5
    const val MIN_ACCEPTED_REWRITES = 2
    const val MIN_SAVED_KEYS = 200L
    const val MIN_DICTATION_WORDS = 8
    const val WIN_FRESH_MS = DAY_MS
    const val FRICTION_COOLDOWN_MS = DAY_MS
    val LATER_COOLDOWN_MS: Long get() = app.getmirza.qalam.RemoteFlags.number(app.getmirza.qalam.RemoteFlags.RATING_LATER_DAYS) * DAY_MS
    const val MAX_LATER_COUNT = 2
    /** One day of being offered is one ask; this many unanswered and the strip stays away (29 Dec 2026: 323 shows, no tap). */
    const val MAX_SHOWN_DAYS = 5
    /** An ask stays available this long after it first came up, so a redraw or a change of page does not take it away. */
    const val ASK_WINDOW_MS = 2L * 60 * 1000
    const val VOICE_EDIT_MS = 5_000L
    const val REWRITE_UNDO_MS = 60_000L

    data class Input(
        val store: String,
        val nowMs: Long,
        val firstOpenAtMs: Long,
        val activeDays: Int,
        val cleanDictations: Int,
        val acceptedRewrites: Int,
        val savedKeys: Long,
        val lastCleanWinAtMs: Long,
        val lastFrictionAtMs: Long,
        val rated: Boolean,
        val laterCount: Int,
        val lastLaterAtMs: Long,
        val shownDays: Int,
        val lastShownAtMs: Long,
        val blocked: Boolean,
        val fieldEmpty: Boolean,
    )

    data class StoreTarget(val action: String, val uri: String, val storePackage: String?)

    fun supportedStore(store: String): Boolean = store == "bazaar" || store == "myket"

    fun shouldShow(i: Input): Boolean {
        if (!supportedStore(i.store) || !app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.RATING_PROMPT)) return false
        if (i.rated || i.laterCount >= MAX_LATER_COUNT) return false
        if (i.blocked || !i.fieldEmpty) return false
        if (!asking(i.nowMs, i.lastShownAtMs) &&
            (i.shownDays >= MAX_SHOWN_DAYS || (i.lastShownAtMs > 0L && i.nowMs - i.lastShownAtMs < DAY_MS))
        ) return false
        if (i.firstOpenAtMs <= 0L || i.nowMs < i.firstOpenAtMs || i.nowMs - i.firstOpenAtMs < MIN_INSTALL_AGE_MS) return false
        if (i.activeDays < MIN_ACTIVE_DAYS) return false
        if (i.lastLaterAtMs > 0L && (i.nowMs < i.lastLaterAtMs || i.nowMs - i.lastLaterAtMs < LATER_COOLDOWN_MS)) return false
        val valueReached = i.cleanDictations >= MIN_CLEAN_DICTATIONS ||
            i.acceptedRewrites >= MIN_ACCEPTED_REWRITES ||
            i.savedKeys >= MIN_SAVED_KEYS
        if (!valueReached) return false
        if (i.lastCleanWinAtMs <= 0L || i.nowMs < i.lastCleanWinAtMs || i.nowMs - i.lastCleanWinAtMs > WIN_FRESH_MS) return false
        if (i.lastFrictionAtMs > 0L && (i.nowMs < i.lastFrictionAtMs || i.nowMs - i.lastFrictionAtMs < FRICTION_COOLDOWN_MS)) return false
        return true
    }

    /** Still inside the ask that began at [lastShownAtMs]. */
    fun asking(nowMs: Long, lastShownAtMs: Long): Boolean = lastShownAtMs > 0L && nowMs - lastShownAtMs in 0..ASK_WINDOW_MS

    /** Official Bazaar / Myket comment intents first, then their web app page fallback. */
    fun storeTargets(store: String, packageName: String): List<StoreTarget> = when (store) {
        "bazaar" -> listOf(
            StoreTarget(Intent.ACTION_EDIT, "bazaar://details?id=$packageName", "com.farsitel.bazaar"),
            StoreTarget(Intent.ACTION_VIEW, "https://cafebazaar.ir/app/$packageName", null),
        )
        "myket" -> listOf(
            StoreTarget(Intent.ACTION_VIEW, "myket://comment?id=$packageName", "ir.mservices.market"),
            StoreTarget(Intent.ACTION_VIEW, "https://myket.ir/app/$packageName", null),
        )
        else -> emptyList()
    }

    /** Where the settings' row leads: the build's own store; the site's build opens whichever store the phone has. */
    fun rowTargets(store: String, packageName: String): List<StoreTarget> =
        if (supportedStore(store)) storeTargets(store, packageName)
        else (storeTargets("bazaar", packageName) + storeTargets("myket", packageName)).sortedBy { it.storePackage == null }

    /** The row in the settings: always there, for a person who is happy and wants to say so (owner, 29 Dec 2026). */
    fun rowTitle(): String = tr("به میرزا امتیاز بدهید", "Rate Mirza")
    fun rowCaption(): String = tr("اگر راضی هستید، پنج ستاره بدهید", "Happy with it? Give it five stars")

    fun storeLabel(store: String): String = when (store) {
        "bazaar" -> tr("بازار", "Bazaar")
        "myket" -> tr("مایکت", "Myket")
        else -> ""
    }

    fun voicePromptText(store: String): String {
        val name = storeLabel(store)
        return tr(
            "میرزا به کارتان آمده؟ امتیازتان در $name کمک می‌کند دیگران هم پیدایش کنند.",
            "Finding Mirza useful? Your rating on $name helps others find it.",
        )
    }

    fun topBarText(): String = tr("میرزا به کارتان آمده؟", "Finding Mirza useful?")

    fun topBarRateButton(store: String): String {
        val name = storeLabel(store)
        return tr("امتیاز در $name", "Rate on $name")
    }

    fun voiceRateButton(): String = tr("امتیاز می‌دهم", "Rate now")

    fun laterButton(): String = tr("بعداً", "Later")
}

/**
 * Local-only counters and state for the rating prompt. Keeps only counts and timestamps (never any
 * typed or dictated text), skips private/sensitive fields and locked Direct Boot state.
 */
object MirzaRatingStore {
    private const val PREFS = "mirza_rating_prompt"
    private const val K_ACTIVE_DAYS = "active_days"
    private const val K_LAST_ACTIVE_DAY = "last_active_day"
    private const val K_CLEAN_DICTATIONS = "clean_dictations"
    private const val K_ACCEPTED_REWRITES = "accepted_rewrites"
    private const val K_LAST_CLEAN_WIN = "last_clean_win_at"
    private const val K_LAST_FRICTION = "last_friction_at"
    private const val K_RATED = "rated"
    private const val K_LATER_COUNT = "later_count"
    private const val K_LAST_LATER = "last_later_at"
    private const val K_SHOWN_DAYS = "shown_days"
    private const val K_LAST_SHOWN = "last_shown_at"

    /** Replaced in unit tests so store builds and clocks can be exercised cleanly. */
    @androidx.annotation.VisibleForTesting @Volatile var storeOverride: String? = null
    @androidx.annotation.VisibleForTesting @Volatile var clock: () -> Long = System::currentTimeMillis

    @Volatile private var lastVoiceInsertAtMs = 0L
    @Volatile private var pendingDictationCredited = false
    @Volatile private var lastRewriteAtMs = 0L

    @Volatile private var installed: String? = null

    /** The store to rate on: the build's own, or on the site's build the one on the phone (owner, 30 Dec 2026); "" with none. */
    fun activeStore(context: Context): String =
        storeOverride ?: BuildConfig.STORE.ifEmpty { installed ?: installedStore(context).also { installed = it } }

    /** Asked of the phone once per process: this is read while typing. Visible through the queries of src/selfUpdate. */
    private fun installedStore(context: Context): String = STORE_APPS.firstOrNull { (_, app) ->
        runCatching { context.packageManager.getApplicationInfo(app, 0).enabled }.getOrDefault(false)
    }?.first.orEmpty()

    /** Which build asked, for the events: "site", or the store build's name. */
    val build: String get() = BuildConfig.STORE.ifEmpty { "site" }

    private val STORE_APPS = listOf("bazaar" to "com.farsitel.bazaar", "myket" to "ir.mservices.market")

    private fun prefs(context: Context): SharedPreferences? {
        if (!UserManagerCompat.isUserUnlocked(context)) return null
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    @Synchronized
    fun recordActiveDay(context: Context, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        val p = prefs(context) ?: return
        val day = nowMs / MirzaRatingPolicy.DAY_MS
        if (p.getLong(K_LAST_ACTIVE_DAY, -1L) == day) return
        p.edit()
            .putLong(K_LAST_ACTIVE_DAY, day)
            .putInt(K_ACTIVE_DAYS, p.getInt(K_ACTIVE_DAYS, 0) + 1)
            .apply()
    }

    @Synchronized
    fun recordDictationWritten(context: Context, wordCount: Int, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        lastVoiceInsertAtMs = nowMs
        if (wordCount < MirzaRatingPolicy.MIN_DICTATION_WORDS) {
            pendingDictationCredited = false
            return
        }
        val p = prefs(context) ?: return
        pendingDictationCredited = true
        p.edit()
            .putInt(K_CLEAN_DICTATIONS, p.getInt(K_CLEAN_DICTATIONS, 0) + 1)
            .putLong(K_LAST_CLEAN_WIN, nowMs)
            .apply()
    }

    /** Deletion right after a dictation insert indicates a dictation struggle, not a clean win. */
    @Synchronized
    fun recordDeleted(context: Context, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        val at = lastVoiceInsertAtMs
        if (at <= 0L || nowMs < at || nowMs - at > MirzaRatingPolicy.VOICE_EDIT_MS) return
        lastVoiceInsertAtMs = 0L
        val p = prefs(context) ?: return
        val edit = p.edit().putLong(K_LAST_FRICTION, nowMs)
        if (pendingDictationCredited) {
            pendingDictationCredited = false
            edit.putInt(K_CLEAN_DICTATIONS, (p.getInt(K_CLEAN_DICTATIONS, 0) - 1).coerceAtLeast(0))
        }
        edit.apply()
    }

    @Synchronized
    fun recordRewriteAccepted(context: Context, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        lastRewriteAtMs = nowMs
        val p = prefs(context) ?: return
        p.edit()
            .putInt(K_ACCEPTED_REWRITES, p.getInt(K_ACCEPTED_REWRITES, 0) + 1)
            .putLong(K_LAST_CLEAN_WIN, nowMs)
            .apply()
    }

    @Synchronized
    fun recordRewriteUndone(context: Context, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        val at = lastRewriteAtMs
        if (at <= 0L || nowMs < at || nowMs - at > MirzaRatingPolicy.REWRITE_UNDO_MS) return
        lastRewriteAtMs = 0L
        val p = prefs(context) ?: return
        p.edit()
            .putInt(K_ACCEPTED_REWRITES, (p.getInt(K_ACCEPTED_REWRITES, 0) - 1).coerceAtLeast(0))
            .putLong(K_LAST_FRICTION, nowMs)
            .apply()
    }

    /** Typing-only users who reached saved-keys milestone with no recent friction also get a calm window. */
    @Synchronized
    fun recordTypingSessionEnd(context: Context, savedKeys: Long, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        if (savedKeys < MirzaRatingPolicy.MIN_SAVED_KEYS) return
        val p = prefs(context) ?: return
        val friction = p.getLong(K_LAST_FRICTION, 0L)
        if (friction > 0L && nowMs >= friction && nowMs - friction < MirzaRatingPolicy.FRICTION_COOLDOWN_MS) return
        val lastWin = p.getLong(K_LAST_CLEAN_WIN, 0L)
        if (lastWin <= 0L || nowMs - lastWin > MirzaRatingPolicy.WIN_FRESH_MS / 2) {
            p.edit().putLong(K_LAST_CLEAN_WIN, nowMs).apply()
        }
    }

    @Synchronized
    fun recordFriction(context: Context, nowMs: Long = clock()) {
        if (!MirzaRatingPolicy.supportedStore(activeStore(context))) return
        val p = prefs(context) ?: return
        p.edit().putLong(K_LAST_FRICTION, nowMs).apply()
    }

    @Synchronized
    fun markRated(context: Context) {
        val p = prefs(context) ?: return
        p.edit().putBoolean(K_RATED, true).commit()
    }

    /** The offer is on the screen: that was today's ask. */
    @Synchronized
    fun markShown(context: Context, nowMs: Long = clock()) {
        val p = prefs(context) ?: return
        if (MirzaRatingPolicy.asking(nowMs, p.getLong(K_LAST_SHOWN, 0L))) return
        p.edit().putInt(K_SHOWN_DAYS, p.getInt(K_SHOWN_DAYS, 0) + 1).putLong(K_LAST_SHOWN, nowMs).apply()
    }

    @Synchronized
    fun markLater(context: Context, nowMs: Long = clock()): Int {
        val p = prefs(context) ?: return 0
        val count = p.getInt(K_LATER_COUNT, 0) + 1
        p.edit().putInt(K_LATER_COUNT, count).putLong(K_LAST_LATER, nowMs).commit()
        return count
    }

    fun shouldShow(context: Context, blocked: Boolean, fieldEmpty: Boolean, nowMs: Long = clock()): Boolean {
        val store = activeStore(context)
        if (!MirzaRatingPolicy.supportedStore(store)) return false
        val p = prefs(context) ?: return false
        val firstOpen = firstOpenAtMs(context)
        val stats = MirzaStats.read(context)
        return MirzaRatingPolicy.shouldShow(
            MirzaRatingPolicy.Input(
                store = store,
                nowMs = nowMs,
                firstOpenAtMs = firstOpen,
                activeDays = p.getInt(K_ACTIVE_DAYS, 0),
                cleanDictations = p.getInt(K_CLEAN_DICTATIONS, 0),
                acceptedRewrites = p.getInt(K_ACCEPTED_REWRITES, 0),
                savedKeys = stats.suggestionKeys + stats.swipeKeys,
                lastCleanWinAtMs = p.getLong(K_LAST_CLEAN_WIN, 0L),
                lastFrictionAtMs = p.getLong(K_LAST_FRICTION, 0L),
                rated = p.getBoolean(K_RATED, false),
                laterCount = p.getInt(K_LATER_COUNT, 0),
                lastLaterAtMs = p.getLong(K_LAST_LATER, 0L),
                shownDays = p.getInt(K_SHOWN_DAYS, 0),
                lastShownAtMs = p.getLong(K_LAST_SHOWN, 0L),
                blocked = blocked,
                fieldEmpty = fieldEmpty,
            ),
        )
    }

    private fun firstOpenAtMs(context: Context): Long {
        val saved = runCatching { Prefs(context).firstOpenAtMs }.getOrDefault(0L)
        if (saved > 0L) return saved
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
        }.getOrDefault(0L)
    }

    /** Opens the store's comment/rating page for this package; falls back to its web page if the store app is absent. */
    fun openStore(
        context: Context,
        store: String = activeStore(context),
        targets: List<MirzaRatingPolicy.StoreTarget> = MirzaRatingPolicy.storeTargets(store, context.packageName),
    ): Boolean {
        for (target in targets) {
            val intent = Intent(target.action, Uri.parse(target.uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (target.storePackage != null) intent.setPackage(target.storePackage)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

    /** The settings' row: opens the store and, as the person came by themselves, the strip does not ask again. */
    fun rateFromSettings(context: Context) {
        val store = activeStore(context)
        val opened = openStore(context, store, MirzaRatingPolicy.rowTargets(store, context.packageName))
        if (opened) markRated(context)
        Monitoring.event("rating_prompt_tapped", mapOf("build" to MirzaRatingStore.build, "store" to store.ifEmpty { "site" }, "surface" to "settings", "opened" to opened))
    }

    @Synchronized
    fun clearForTests(context: Context) {
        lastVoiceInsertAtMs = 0L
        pendingDictationCredited = false
        lastRewriteAtMs = 0L
        storeOverride = null
        installed = null
        clock = System::currentTimeMillis
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }
}

/**
 * The rating strip in [MirzaTopBar] (KEYS mode), modelled after [MirzaUpdateBar] and [MirzaOccasionBar]:
 * lowest priority below clipboard/update/occasion chips, shown only on an empty non-sensitive field,
 * disappears at the first keystroke without costing a click.
 */
class MirzaRatingBar(private val context: Context) {
    private var bar: MirzaTopBar? = null
    private var chipView: MirzaRatingChipView? = null
    private var open = false
    private var visible = false
    private var blocked = false
    private var fieldEmpty = false
    private var typing = false
    private var shownLogged = false

    fun attach(bar: MirzaTopBar, palette: TopBarPalette) {
        this.bar = bar
        chipView = MirzaRatingChipView(context, palette, onRate = ::rate, onLater = ::later).also {
            bar.setRatingRow(it.view, onShown = ::onActuallyShown)
        }
        refresh()
    }

    fun onOpen(blocked: Boolean, fieldEmpty: Boolean, visible: Boolean, restarting: Boolean = false) {
        open = true
        this.blocked = blocked
        this.fieldEmpty = fieldEmpty
        this.visible = visible
        if (!restarting) {
            typing = false
            shownLogged = false
        }
        refresh()
    }

    fun onModeVisible(visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        if (open) refresh()
    }

    fun onClose() {
        open = false
        shownLogged = false
        bar?.showRating(false)
    }

    fun onTyping() {
        if (typing) return
        typing = true
        bar?.showRating(false)
    }

    fun onPrivacyChanged(blocked: Boolean) {
        this.blocked = blocked
        if (open) refresh()
    }

    private fun refresh() {
        val show = open && visible && !typing && MirzaRatingStore.shouldShow(context, blocked = blocked, fieldEmpty = fieldEmpty)
        if (show) chipView?.bind(MirzaRatingStore.activeStore(context))
        bar?.showRating(show)
    }

    private fun onActuallyShown() {
        if (shownLogged || !open || !visible || typing) return
        val b = bar ?: return
        if (b.view.visibility != View.VISIBLE) return
        shownLogged = true
        MirzaRatingStore.markShown(context)
        Monitoring.event("rating_prompt_shown", mapOf("build" to MirzaRatingStore.build, "store" to MirzaRatingStore.activeStore(context), "surface" to "keys"))
    }

    private fun rate() {
        val store = MirzaRatingStore.activeStore(context)
        MirzaRatingStore.markRated(context)
        Monitoring.event("rating_prompt_tapped", mapOf("build" to MirzaRatingStore.build, "store" to store, "surface" to "keys"))
        bar?.showRating(false)
        MirzaRatingStore.openStore(context, store)
    }

    private fun later() {
        val store = MirzaRatingStore.activeStore(context)
        val count = MirzaRatingStore.markLater(context)
        Monitoring.event("rating_prompt_later", mapOf("build" to MirzaRatingStore.build, "store" to store, "surface" to "keys", "count" to count))
        bar?.showRating(false)
    }
}

/** One compact RTL line in [MirzaTopBar]: question, outlined accent pill naming the store, and a quiet close button. */
private class MirzaRatingChipView(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onRate: () -> Unit,
    private val onLater: () -> Unit,
) {
    private val label = TextView(context).apply {
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(palette.icon)
        setPadding(context.dp(10), 0, context.dp(6), 0)
    }

    private val pill = TextView(context).apply {
        textSize = 13f
        maxLines = 1
        gravity = Gravity.CENTER
        setTextColor(palette.accent)
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = GradientDrawable().apply {
            cornerRadius = context.dp(18).toFloat()
            setStroke(context.dp(1), palette.accent)
            setColor(palette.background)
        }
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onRate()
        }
    }

    private val close = ImageView(context).apply {
        setImageResource(DictR.drawable.sol_close)
        setColorFilter(palette.icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = MirzaRatingPolicy.laterButton()
        isClickable = true
        isFocusable = true
        setOnClickListener { onLater() }
    }

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
        addView(close, LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT))
    }

    fun bind(store: String) {
        label.text = MirzaRatingPolicy.topBarText()
        val cta = MirzaRatingPolicy.topBarRateButton(store)
        pill.text = cta
        pill.contentDescription = cta
        close.contentDescription = MirzaRatingPolicy.laterButton()
    }
}

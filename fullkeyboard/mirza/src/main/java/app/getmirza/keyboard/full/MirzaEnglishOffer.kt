package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/**
 * The English next-word model is offered to a person who types a lot of English (owner, 21 Dec 2026): a chip in the
 * keyboard's top bar ([MirzaEnglishOfferBar]) with «دانلود» and «فعلاً نه».
 *
 * The measure is counts only, kept on this phone and sent nowhere: for each of the last [DAYS] days, the letters
 * typed, the English ones among them, and the English words ended. No text is kept. Nothing is counted in private
 * mode or a sensitive field (the service's `keepsNothing`).
 *
 * The offer shows at a keyboard open, at most once every [EVERY_MS], [MAX_SHOWN] times in all, and never again after
 * the person asked for the model or said «فعلاً نه» [MAX_NOT_NOW] times.
 */
object MirzaEnglishOffer {
    const val DAYS = 7
    /** Of the letters typed in [DAYS] days, at least this share is English. */
    const val MIN_SHARE_PERCENT = 30
    /** And at least this many English words were typed in those days. */
    const val MIN_WORDS = 200
    const val EVERY_MS = 14L * 24 * 60 * 60 * 1000
    const val MAX_SHOWN = 3
    const val MAX_NOT_NOW = 2
    const val NOTICE_MS = 6_000L
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private const val PREFS = "mirza_english_offer"
    private const val KEY_DAYS = "days"
    private const val KEY_SHOWN = "shown"
    private const val KEY_LAST = "last_shown"
    private const val KEY_NOT_NOW = "not_now"
    private const val KEY_DONE = "done"

    val TEXT = { digits(tr("کلمه‌ی بعدی انگلیسی را هم حدس بزنم؟ ${MirzaModelsPage.MODEL_EN_MB} مگابایت",
        "Guess your next English word too? ${MirzaModelsPage.MODEL_EN_MB} MB")) }
    val DOWNLOAD = { tr("دانلود", "Download") }
    val NOT_NOW = { tr("فعلاً نه", "Not now") }
    /** The second step, only on a line that costs money: nothing is downloaded there without this answer. */
    val METERED_TEXT = { digits(tr("وای‌فای وصل نیست. ${MirzaModelsPage.MODEL_EN_MB} مگابایت با اینترنت همراه دانلود شود؟",
        "No Wi-Fi. Download ${MirzaModelsPage.MODEL_EN_MB} MB on mobile data?")) }
    val ON_WIFI = { tr("با وای‌فای", "On Wi-Fi") }
    val STARTED = { tr("مدل انگلیسی دانلود می‌شود.", "The English model is downloading.") }
    val WAITS_WIFI = { tr("مدل انگلیسی با وای‌فای دانلود می‌شود.", "The English model downloads on Wi-Fi.") }
    val READY = { tr("مدل انگلیسی آماده شد؛ کلمه‌ی بعدی انگلیسی پیشنهاد می‌شود.", "The English model is ready; your next English word is suggested.") }
    val REMOVED = { tr("مدل انگلیسی حذف شد.", "The English model was removed.") }

    private fun digits(s: String) = Dates.persianDigits(s)

    /** One day's counts; [day] is the day's number since 1970. */
    data class Day(val day: Long, val letters: Int = 0, val english: Int = 0, val words: Int = 0)

    /** What the person saw and answered so far. */
    data class Asked(val shown: Int = 0, val lastShown: Long = 0L, val notNow: Int = 0, val done: Boolean = false)

    fun dayOf(now: Long): Long = Math.floorDiv(now, DAY_MS)

    /** Pure: the counts of the last [DAYS] days say this person types a lot of English. */
    fun typesEnglish(days: List<Day>, today: Long): Boolean {
        val recent = days.filter { it.day in (today - DAYS + 1)..today }
        val letters = recent.sumOf { it.letters.toLong() }
        val english = recent.sumOf { it.english.toLong() }
        return recent.sumOf { it.words } >= MIN_WORDS && letters > 0 && english * 100 >= letters * MIN_SHARE_PERCENT
    }

    /** Pure: the offer's own limits allow one more look now. */
    fun allowed(now: Long, asked: Asked): Boolean =
        !asked.done && asked.notNow < MAX_NOT_NOW && asked.shown < MAX_SHOWN &&
            (asked.lastShown == 0L || now - asked.lastShown >= EVERY_MS)

    /**
     * Pure: a keyboard open now shows the offer. [listed]: the site has the model for this phone; [blocked]: private
     * mode, or a field that is not plain text (a password, a code, a terminal).
     */
    fun due(now: Long, typesEnglish: Boolean, asked: Asked, listed: Boolean, installed: Boolean, downloading: Boolean, blocked: Boolean): Boolean =
        typesEnglish && listed && !installed && !downloading && !blocked && allowed(now, asked)

    // The counts of the typing since the last flush: the main thread only, and nothing on the disk on a key.
    private var letters = 0
    private var english = 0
    private var words = 0
    private var inEnglishWord = false

    private fun isEnglish(code: Int) = code in 'a'.code..'z'.code || code in 'A'.code..'Z'.code

    /** A key the person typed. A letter is counted; what ends an English word (a space, a mark, enter) counts the word. */
    fun key(code: Int) {
        when {
            code <= 0 || code == '\''.code || code == '’'.code -> Unit // shift, delete, an apostrophe: the word goes on
            Character.isLetter(code) -> {
                letters++
                if (isEnglish(code)) english++
                inEnglishWord = isEnglish(code)
            }
            else -> wordEnded()
        }
    }

    /** The word in hand ended without a key (a suggestion was picked). */
    fun wordEnded() {
        if (inEnglishWord) words++
        inEnglishWord = false
    }

    /** A swiped word: only its length and whether its letters are English are read. */
    fun swiped(word: CharSequence) {
        val n = word.count { Character.isLetter(it) }
        if (n == 0) return
        letters += n
        if (word.all { isEnglish(it.code) || it == '\'' }) { english += n; words++ }
        inEnglishWord = false
    }

    /** The counts go to the disk when the keyboard closes; days older than [DAYS] leave. */
    fun flush(context: Context, now: Long = System.currentTimeMillis()) {
        if (letters == 0 && words == 0) return
        val prefs = prefs(context) ?: return
        val today = dayOf(now)
        val kept = decode(prefs.getString(KEY_DAYS, "")).filter { it.day in (today - DAYS + 1)..today }
        val was = kept.firstOrNull { it.day == today } ?: Day(today)
        val next = kept.filter { it.day != today } + was.copy(letters = was.letters + letters, english = was.english + english, words = was.words + words)
        prefs.edit().putString(KEY_DAYS, encode(next)).apply()
        letters = 0; english = 0; words = 0
    }

    fun encode(days: List<Day>): String = days.joinToString(";") { "${it.day},${it.letters},${it.english},${it.words}" }

    fun decode(saved: String?): List<Day> = saved.orEmpty().split(';').mapNotNull { one ->
        val n = one.split(',').map { it.toLongOrNull() ?: return@mapNotNull null }
        if (n.size != 4) null else Day(n[0], n[1].toInt(), n[2].toInt(), n[3].toInt())
    }

    fun days(context: Context): List<Day> = decode(prefs(context)?.getString(KEY_DAYS, ""))

    fun asked(context: Context): Asked = prefs(context)?.let {
        Asked(it.getInt(KEY_SHOWN, 0), it.getLong(KEY_LAST, 0L), it.getInt(KEY_NOT_NOW, 0), it.getBoolean(KEY_DONE, false))
    } ?: Asked(done = true) // a locked phone: nothing is offered

    /** The phone's own part of [due]: the counts and the limits, read from memory. */
    fun wanted(context: Context, now: Long): Boolean = allowed(now, asked(context)) && typesEnglish(days(context), dayOf(now))

    fun markShown(context: Context, now: Long) {
        val p = prefs(context) ?: return
        p.edit().putInt(KEY_SHOWN, p.getInt(KEY_SHOWN, 0) + 1).putLong(KEY_LAST, now).apply()
    }

    fun markNotNow(context: Context) {
        val p = prefs(context) ?: return
        p.edit().putInt(KEY_NOT_NOW, p.getInt(KEY_NOT_NOW, 0) + 1).apply()
    }

    /** The person asked for the model (here or on the models page): never offered again. */
    fun markDone(context: Context) {
        prefs(context)?.edit()?.putBoolean(KEY_DONE, true)?.apply()
    }

    /** The phone's line costs money now (unknown: yes). A test puts its own answer here. */
    @Volatile internal var metered: (Context) -> Boolean = { context ->
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered }.getOrNull() ?: true
    }

    /** The model is asked for: now on any line, or ([wifiOnly]) by the background look on Wi-Fi. A test puts its own here. */
    @Volatile internal var download: (Context, Boolean) -> Unit = { context, wifiOnly ->
        if (wifiOnly) MirzaPacks.downloadModelOnWifi(context, MirzaLmLanguage.ENGLISH) else MirzaPacks.downloadModelNow(context, MirzaLmLanguage.ENGLISH)
    }

    private fun prefs(context: Context): SharedPreferences? =
        if (DirectBoot.locked(context)) null else context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun clearForTests(context: Context) {
        letters = 0; english = 0; words = 0; inEnglishWord = false
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }
}

/**
 * The offer's chip in [MirzaTopBar], modelled after [MirzaRatingBar]: it comes at a keyboard open, leaves at the first
 * key (never over a word being typed) and never shows in a blocked field. [notice] says one line in the bar.
 */
class MirzaEnglishOfferBar(private val context: Context, private val notice: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var bar: MirzaTopBar? = null
    private var label: TextView? = null
    private var yes: TextView? = null
    private var no: TextView? = null
    private var open = false
    private var visible = false
    private var blocked = true
    private var typing = false
    private var opened = 0
    /** The chip asks about the paid line now ([MirzaEnglishOffer.METERED_TEXT]). */
    private var meteredStep = false
    var showing = false
        private set

    fun attach(bar: MirzaTopBar, palette: TopBarPalette) {
        this.bar = bar
        val text = TextView(context).apply {
            textSize = 13f
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textDirection = View.TEXT_DIRECTION_RTL
            setTextColor(palette.icon)
            setPadding(context.dp(10), 0, context.dp(6), 0)
        }
        fun button(filled: Boolean, onTap: () -> Unit) = TextView(context).apply {
            textSize = 13f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(if (filled) palette.accent else palette.icon)
            setPadding(context.dp(12), 0, context.dp(12), 0)
            if (filled) background = GradientDrawable().apply {
                cornerRadius = context.dp(18).toFloat()
                setStroke(context.dp(1), palette.accent)
                setColor(palette.background)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onTap()
            }
        }
        val download = button(filled = true, onTap = ::accept)
        val later = button(filled = false, onTap = ::decline)
        label = text; yes = download; no = later
        bar.setOfferRow(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(palette.background)
            visibility = View.GONE
            tag = ROW_TAG
            addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(download, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(36)))
            addView(later, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        })
        bind()
        bar.showOffer(showing)
    }

    /** An input view came up. [blocked]: private mode, or a field that is not plain text; [visible]: the keys show. */
    fun onOpen(blocked: Boolean, visible: Boolean, restarting: Boolean = false) {
        open = true
        this.blocked = blocked
        this.visible = visible
        if (restarting) { if (blocked || !visible) hide(); return }
        typing = false
        hide()
        val turn = ++opened
        val now = System.currentTimeMillis()
        if (blocked || !visible || !MirzaEnglishOffer.wanted(context, now)) return
        // The packs are read on their own thread, never here.
        MirzaPacks.post {
            val listed = MirzaPacks.modelListed(MirzaLmLanguage.ENGLISH) && !MirzaPacks.modelWanted(MirzaLmLanguage.ENGLISH)
            val installed = MirzaPacks.modelReady(MirzaLmLanguage.ENGLISH)
            main.post {
                if (turn != opened || !open || typing || !this.visible) return@post
                val due = MirzaEnglishOffer.due(now, true, MirzaEnglishOffer.asked(context), listed, installed,
                    MirzaPacks.modelDownloading(MirzaLmLanguage.ENGLISH), this.blocked)
                if (!due) return@post
                meteredStep = false
                bind()
                // Another chip or the tools hold the bar now: no look is counted, and the next open asks again.
                if (bar?.showOffer(true) != true) { bar?.showOffer(false); return@post }
                showing = true
                MirzaEnglishOffer.markShown(context, now)
            }
        }
    }

    fun onModeVisible(visible: Boolean) {
        this.visible = visible
        if (!visible) hide()
    }

    fun onPrivacyChanged(blocked: Boolean) {
        this.blocked = blocked
        if (blocked) hide()
    }

    fun onTyping() {
        typing = true
        hide()
    }

    fun onClose() {
        open = false
        opened++
        hide()
    }

    private fun hide() {
        if (!showing) return
        showing = false
        bar?.showOffer(false)
    }

    private fun bind() {
        label?.text = if (meteredStep) MirzaEnglishOffer.METERED_TEXT() else MirzaEnglishOffer.TEXT()
        label?.contentDescription = label?.text
        yes?.text = MirzaEnglishOffer.DOWNLOAD()
        no?.text = if (meteredStep) MirzaEnglishOffer.ON_WIFI() else MirzaEnglishOffer.NOT_NOW()
    }

    private fun accept() {
        if (!showing) return
        // On a line that costs money the chip asks once more; nothing is downloaded there without that answer.
        if (!meteredStep && MirzaEnglishOffer.metered(context)) {
            meteredStep = true
            bind()
            label?.let { it.announceForAccessibility(it.text) }
            return
        }
        MirzaEnglishOffer.markDone(context)
        hide()
        MirzaEnglishOffer.download(context, false)
        notice(MirzaEnglishOffer.STARTED())
    }

    private fun decline() {
        if (!showing) return
        hide()
        if (meteredStep) {
            // «با وای‌فای»: the person wants the model, only not on this line.
            MirzaEnglishOffer.markDone(context)
            MirzaEnglishOffer.download(context, true)
            notice(MirzaEnglishOffer.WAITS_WIFI())
        } else {
            MirzaEnglishOffer.markNotNow(context)
        }
    }

    companion object {
        const val ROW_TAG = "english_offer_row"
    }
}

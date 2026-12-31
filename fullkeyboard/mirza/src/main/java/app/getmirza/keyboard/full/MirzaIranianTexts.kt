package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.dp
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Iranian occasions with ready messages (spec ه۳) and verses and courtesy phrases (spec ه۵), WP I3. The text comes
 * from the «iranian_texts» content pack, with the built-in copy in assets ([ASSET]); keyboard/IRANIAN_CONTENT.md is
 * the reviewer note. Nothing is offered by itself except the occasion's chip on its own day, nothing is offered in a
 * private or sensitive field, and nothing is sent anywhere: a tap writes the text into the field, that is all.
 */
class MirzaIranianTexts(val occasions: List<Occasion>, val verses: List<Verse>, val phrases: List<Phrase>) {
    data class MonthDay(val month: Int, val day: Int) : Comparable<MonthDay> {
        override fun compareTo(other: MonthDay) = compareValuesBy(this, other, { it.month }, { it.day })
    }

    sealed class Rule {
        /** Jalali days [from] to [to] of every year. */
        data class Fixed(val from: MonthDay, val to: MonthDay) : Rule()
        /** Chaharshanbe-Suri: the Tuesday evening before the last Wednesday of the Jalali year. */
        object LastTuesday : Rule()
        /** Hijri occasions: the Jalali days listed in the pack's date rows (from the published calendar, not computed). */
        object Table : Rule()
    }

    data class Occasion(val id: String, val title: String, val rule: Rule, val days: Set<MirzaJalali.Date>, val messages: List<String>) {
        fun isOn(day: LocalDate): Boolean {
            val j = MirzaJalali.of(day)
            return when (rule) {
                is Rule.Fixed -> MonthDay(j.month, j.day).let { it >= rule.from && it <= rule.to }
                Rule.LastTuesday -> day.dayOfWeek == DayOfWeek.TUESDAY && MirzaJalali.of(day.plusDays(1)).month == 12 &&
                    MirzaJalali.of(day.plusDays(8)).month == 1
                Rule.Table -> j in days
            }
        }
    }

    data class Verse(val category: String, val text: String, val source: String)
    data class Phrase(val category: String, val text: String)

    /** The occasions of [day], in the pack's order. */
    fun on(day: LocalDate): List<Occasion> = occasions.filter { it.isOn(day) }

    val verseCategories: List<String> get() = verses.map { it.category }.distinct()
    val phraseCategories: List<String> get() = phrases.map { it.category }.distinct()

    companion object {
        const val ASSET = "iranian_texts.tsv"
        /** The longest text a line may hold: a message or a verse, not an essay. */
        const val MAX_TEXT = 280
        const val VERSE_BREAK = " / "

        private val monthDay = Regex("^(\\d{2})/(\\d{2})$")
        private val date = Regex("^(\\d{4})/(\\d{2})/(\\d{2})$")
        private val id = Regex("^[a-z0-9_]{1,32}$")
        private val LEAP = setOf(1, 5, 9, 13, 17, 22, 26, 30) // the 33-year cycle, as MirzaJalali counts
        private val poets = setOf("حافظ", "سعدی", "مولانا", "فردوسی", "خیام", "باباطاهر")

        /** The texts in use (null until read: no chip and an empty page). */
        @Volatile var loaded: MirzaIranianTexts? = null
            set(value) {
                field = value
                synchronized(listeners) { listeners.toList() }.forEach { it() }
            }

        // Weak: the bar holds its own listener, so a bar that was never closed (a destroyed service) is not kept alive here.
        private val listeners: MutableSet<() -> Unit> = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(java.util.WeakHashMap()))

        internal fun addListener(listener: () -> Unit) { listeners.add(listener) }

        internal fun listenerCount() = listeners.size

        internal fun removeListener(listener: () -> Unit) { listeners.remove(listener) }

        /** Today, as the phone's clock says; tests set another day. */
        @Volatile var today: () -> LocalDate = { LocalDate.now() }

        /** Reads the pack (or the built-in copy) off the main thread; a pack that does not parse is dropped. */
        fun install(context: Context) {
            val app = context.applicationContext
            Thread({ MirzaPacks.load(app, MirzaPackKind.IRANIAN_TEXTS) { text -> loaded = parse(text) ?: error("iranian texts") } }, "mirza-iranian").start()
        }

        /**
         * The texts of a pack, or null when any line is bad (a pack is good as a whole or not used): an unknown record,
         * a wrong field count, a bad rule or day, a text longer than [MAX_TEXT], a verse without its source or its two
         * hemistichs, an occasion with no message, a table occasion with no day, or a row of an unknown occasion.
         */
        fun parse(text: String): MirzaIranianTexts? {
            data class Head(val title: String, val rule: Rule)
            val heads = LinkedHashMap<String, Head>()
            val days = HashMap<String, MutableSet<MirzaJalali.Date>>()
            val messages = HashMap<String, MutableList<String>>()
            val verses = ArrayList<Verse>()
            val phrases = ArrayList<Phrase>()
            fun ok(s: String) = s.isNotBlank() && s == s.trim() && s.length <= MAX_TEXT &&
                s.none { Character.isISOControl(it) || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
            for (line in text.lineSequence()) {
                if (line.isEmpty() || line.startsWith("#")) continue
                val f = line.split('\t')
                if (!f.all(::ok)) return null
                when (f[0]) {
                    "occasion" -> {
                        if (f.size != 4 || !id.matches(f[1]) || f[1] in heads) return null
                        heads[f[1]] = Head(f[2], rule(f[3]) ?: return null)
                    }
                    "date" -> {
                        if (f.size != 3 || heads[f[1]]?.rule != Rule.Table) return null
                        val m = date.find(f[2]) ?: return null
                        val (y, mo, d) = m.destructured.toList().map(String::toInt)
                        if (mo !in 1..12 || d !in 1..(if (mo <= 6) 31 else 30)) return null
                        if (mo == 12 && d == 30 && y % 33 !in LEAP) return null // Esfand 30 only in a leap year
                        days.getOrPut(f[1]) { HashSet() } += MirzaJalali.Date(y, mo, d)
                    }
                    "message" -> {
                        if (f.size != 3 || f[1] !in heads) return null
                        messages.getOrPut(f[1]) { ArrayList() } += f[2]
                    }
                    "verse" -> {
                        if (f.size != 4 || f[2].split(VERSE_BREAK).size != 2) return null
                        val (poet, work) = f[3].split('،', limit = 2).let {
                            if (it.size != 2) return null
                            it
                        }
                        if (poet !in poets || work.isBlank()) return null
                        verses += Verse(f[1], f[2], f[3])
                    }
                    "phrase" -> {
                        if (f.size != 3) return null
                        phrases += Phrase(f[1], f[2])
                    }
                    else -> return null
                }
            }
            val occasions = heads.map { (k, h) ->
                val msgs = messages[k].orEmpty()
                val ds = days[k].orEmpty()
                if (msgs.isEmpty() || (h.rule == Rule.Table && ds.isEmpty())) return null
                Occasion(k, h.title, h.rule, ds, msgs)
            }
            if (occasions.isEmpty() && verses.isEmpty() && phrases.isEmpty()) return null
            return MirzaIranianTexts(occasions, verses, phrases)
        }

        private fun rule(s: String): Rule? = when {
            s == "table" -> Rule.Table
            s == "j:last-tuesday" -> Rule.LastTuesday
            s.startsWith("j:") -> {
                val parts = s.removePrefix("j:").split('-')
                val md = parts.map { p -> monthDay.find(p)?.destructured?.let { (m, d) -> MonthDay(m.toInt(), d.toInt()) } ?: return null }
                if (md.size !in 1..2 || md.any { it.month !in 1..12 || it.day !in 1..31 } || md.last() < md.first()) null
                else Rule.Fixed(md.first(), md.last())
            }
            else -> null
        }

        /** The text a tap writes: a verse's two hemistichs on two lines where the field takes lines. */
        fun toWrite(text: String, multiLine: Boolean) = if (multiLine) text.replace(VERSE_BREAK, "\n") else text
    }
}

/** The «مناسبت‌ها» setting (spec ه۳: the person can switch occasions off) and the chip closed for one day. */
object MirzaOccasions {
    private const val PREF = "mirza_occasions"
    private const val CLOSED = "mirza_occasion_closed"

    fun isOn(context: Context) = DirectBootAwareSharedPreferences.create(context).getBoolean(PREF, true)
    fun set(context: Context, on: Boolean) = DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()

    fun closedDay(context: Context): String? = DirectBootAwareSharedPreferences.create(context).getString(CLOSED, null)
    fun close(context: Context, day: LocalDate) = DirectBootAwareSharedPreferences.create(context).edit().putString(CLOSED, day.toString()).apply()

    /**
     * The occasion whose chip shows now, or null: switched off, a private or sensitive field ([blocked]), closed for
     * [day], or no occasion that day.
     */
    fun chip(texts: MirzaIranianTexts?, day: LocalDate, on: Boolean, closed: String?, blocked: Boolean): MirzaIranianTexts.Occasion? =
        if (!on || !app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.OCCASIONS) || blocked || closed == day.toString()) null else texts?.on(day)?.firstOrNull()
}

/**
 * The occasion's chip in the top bar (spec ه۳), like the update chip: shown when the keyboard opens on the day,
 * gone at the first key. The service calls [attach], [onOpen] and [onTyping].
 */
class MirzaOccasionBar(private val context: Context, private val onMessages: () -> Unit) {
    private var bar: MirzaTopBar? = null
    private var row: MirzaOccasionChipView? = null
    private var blocked = false
    private var typing = false
    private var open = false
    private val main = Handler(Looper.getMainLooper())
    private val refreshAfterLoad = Runnable { if (open) refresh() }
    private val onLoad: () -> Unit = { main.post(refreshAfterLoad) }

    fun attach(bar: MirzaTopBar, palette: TopBarPalette) {
        this.bar = bar
        row = MirzaOccasionChipView(context, palette, onTap = { typing = true; refresh(); onMessages() }, onClose = {
            MirzaOccasions.close(context, MirzaIranianTexts.today())
            refresh()
        }).also { bar.setOccasionRow(it.view) }
        refresh()
    }

    /** The keyboard opened; [blocked]: a private or sensitive field. */
    fun onOpen(blocked: Boolean, restarting: Boolean = false) {
        open = true
        this.blocked = blocked
        if (!restarting) typing = false // a restart in the same field (after a sent message) keeps «typed today»
        MirzaIranianTexts.addListener(onLoad)
        refresh()
    }

    fun onClose() {
        open = false
        MirzaIranianTexts.removeListener(onLoad)
        main.removeCallbacks(refreshAfterLoad)
    }

    fun onTyping() {
        if (typing) return
        typing = true
        bar?.showOccasion(false)
    }

    fun onPrivacyChanged(blocked: Boolean) {
        this.blocked = blocked
        if (open) refresh()
    }

    private fun refresh() {
        val o = if (!open || typing || blocked) null else MirzaOccasions.chip(
            MirzaIranianTexts.loaded, MirzaIranianTexts.today(), MirzaOccasions.isOn(context), MirzaOccasions.closedDay(context), blocked,
        )
        o?.let { row?.bind(it) }
        bar?.showOccasion(o != null)
    }
}

/** The chip row: the occasion's name by the microphone, «پیام‌ها», and «بستن». */
class MirzaOccasionChipView(context: Context, palette: TopBarPalette, onTap: () -> Unit, onClose: () -> Unit) {
    private val label = TextView(context).apply {
        textSize = 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(palette.icon)
        setPadding(context.dp(10), 0, context.dp(6), 0)
    }

    private val pill = TextView(context).apply {
        text = MESSAGES
        contentDescription = MESSAGES
        textSize = 14f
        maxLines = 1
        gravity = Gravity.CENTER
        setTextColor(palette.accent)
        setPadding(context.dp(14), 0, context.dp(14), 0)
        background = GradientDrawable().apply {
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

    private val close = ImageView(context).apply {
        setImageResource(DictR.drawable.sol_close)
        setColorFilter(palette.icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = tr("بستن", "Close")
        isClickable = true
        isFocusable = true
        setOnClickListener { onClose() }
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

    fun bind(o: MirzaIranianTexts.Occasion) {
        label.text = o.title
    }

    companion object {
        val MESSAGES get() = tr("پیام‌ها", "Messages")
    }
}

/**
 * The «شعر و پیام» page (spec ه۵, and the occasion's messages of ه۳), opened only by the person: from «بیشتر» or the
 * occasion's chip. Tabs at the top (today's occasions, «شعر», «تعارف»), the categories under them, and the texts; a tap
 * writes one ([onPick]) and the keys come back.
 */
class MirzaIranianTextsPanel(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onPick: (String) -> Unit,
    private val onKeys: () -> Unit,
) {
    private val tabs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
    private val categories = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var tab: String = VERSES

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(palette.background)
        visibility = View.GONE
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }, LinearLayout.LayoutParams(0, context.dp(44), 1f))
                addView(MirzaKeysButton.make(context, palette, KEYS) { onKeys() }, LinearLayout.LayoutParams(context.dp(48), context.dp(44)))
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(44)),
        )
        addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(categories) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(40)))
        addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE

    /** Opens on today's occasion when [occasion] is true and there is one, else on the verses. */
    fun show(height: Int, bottomInset: Int, occasion: Boolean) {
        view.layoutParams = view.layoutParams?.apply { this.height = height }
        view.setPadding(0, 0, 0, bottomInset)
        view.visibility = View.VISIBLE
        val today = todays()
        tab = if (occasion && today.isNotEmpty()) OCCASIONS else VERSES
        render()
    }

    fun hide() {
        view.visibility = View.GONE
    }

    private fun todays() = if (MirzaOccasions.isOn(context)) {
        MirzaIranianTexts.loaded?.on(MirzaIranianTexts.today()).orEmpty()
    } else {
        emptyList()
    }

    private var category: String? = null

    private fun render() {
        val texts = MirzaIranianTexts.loaded
        val today = todays()
        tabs.removeAllViews()
        for (t in listOfNotNull(OCCASIONS.takeIf { today.isNotEmpty() }, VERSES, PHRASES)) {
            tabs.addView(chip(if (t == OCCASIONS) today.joinToString("، ") { it.title } else t, t == tab) { tab = t; category = null; render() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        }
        val cats = when (tab) {
            VERSES -> texts?.verseCategories.orEmpty()
            PHRASES -> texts?.phraseCategories.orEmpty()
            else -> emptyList()
        }
        if (category !in cats) category = cats.firstOrNull()
        categories.removeAllViews()
        for (c in cats) categories.addView(chip(c, c == category) { category = c; render() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        categories.visibility = if (cats.isEmpty()) View.GONE else View.VISIBLE
        list.removeAllViews()
        when (tab) {
            OCCASIONS -> today.flatMap { it.messages }.forEach { item(it, null) }
            VERSES -> texts?.verses.orEmpty().filter { it.category == category }.forEach { item(it.text, it.source) }
            else -> texts?.phrases.orEmpty().filter { it.category == category }.forEach { item(it.text, null) }
        }
    }

    /** One text: a tap writes it; a verse shows its source under it (the source is not written). */
    private fun item(text: String, source: String?) {
        list.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
            contentDescription = text
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply { setColor(palette.background) }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onPick(text)
            }
            addView(TextView(context).apply {
                this.text = text.replace(MirzaIranianTexts.VERSE_BREAK, "\n")
                textSize = 16f
                setTextColor(palette.icon)
                textDirection = View.TEXT_DIRECTION_RTL
            })
            if (source != null) addView(TextView(context).apply {
                this.text = source
                textSize = 12f
                setTextColor(palette.icon)
                alpha = 0.7f
                textDirection = View.TEXT_DIRECTION_RTL
            })
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit) = TextView(context).apply {
        text = label
        contentDescription = label
        textSize = 14f
        maxLines = 1
        gravity = Gravity.CENTER
        setTextColor(if (selected) palette.accent else palette.icon)
        setPadding(context.dp(12), 0, context.dp(12), 0)
        isClickable = true
        isFocusable = true
        isSelected = selected
        setOnClickListener { onClick() }
    }

    companion object {
        const val OCCASIONS = "occasions"
        val VERSES get() = tr("شعر", "Poetry")
        val PHRASES get() = tr("تعارف", "Courtesies")
        val KEYS get() = tr("صفحه‌کلید", "Keyboard")
    }
}

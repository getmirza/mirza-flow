package app.getmirza.qalam

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import app.getmirza.qalam.UiStyle.styleOutlined

/**
 * One row of a file list: (a tile with the kind's icon), the title, "امروز ۱۰:۲۰ · ۴۸ دقیقه", and a small
 * label only when there is something to say about the text (being made, failed, only on the phone).
 * Used on Home (without the tile, as in the design) and on the Files page.
 */
/**
 * [onGetText]: when given, a file without text (or whose text stopped) shows a button for it right in the row —
 * «گرفتن متن» or «دوباره» — so it can be started from Home and Files without opening the file (owner, 3 Nov).
 */
fun fileRow(
    context: Context,
    entry: FileEntry,
    jalali: Boolean,
    withTile: Boolean,
    onHold: (() -> Unit)? = null,
    onGetText: (() -> Unit)? = null,
    onClick: () -> Unit,
): View {
    // A recording whose title is already its date (an automatic name) does not say the time twice.
    val dated = entry.recording?.let { FileMeta.titleShowsDate(it.name) } == true
    val meta = listOf(if (dated) "" else FileMeta.whenLabel(entry.whenSec, jalali), Dates.duration(entry.durationMs)).filter { it.isNotEmpty() }.joinToString(Dates.SEPARATOR)
    val words = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(context.text(entry.title, MirzaTokens.Type.subtitle2).singleLine())
        if (meta.isNotEmpty()) addView(context.text(meta, MirzaTokens.Type.caption, MirzaTokens.textSecondary).singleLine())
    }
    return LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
        isClickable = true
        background = pressable(context)
        contentDescription = entry.title
        setOnClickListener { onClick() }
        // Holding a row opens its menu (rename, move, share, delete).
        if (onHold != null) setOnLongClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onHold()
            true
        }
        if (withTile) addView(context.iconTile(entry.kind.icon), LinearLayout.LayoutParams(context.dp(MirzaTokens.Size.TILE), context.dp(MirzaTokens.Size.TILE)).apply { marginEnd = context.dp(12) })
        addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        val action = onGetText?.let { getTextButton(context, entry, it) }
        (action ?: statusChip(context, entry))?.let { addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) }) }
    }
}

/** «گرفتن متن» for a recording that has none, «دوباره» for a text that stopped; nothing otherwise. */
private fun getTextButton(context: Context, entry: FileEntry, onTap: () -> Unit): View? {
    if (entry.kind == FileKind.DICTATION || entry.remote != null) return null
    val (label, color) = when {
        entry.status == FileStatus.FAILED -> tr("دوباره", "Retry") to MirzaTokens.Accent.error
        entry.status == FileStatus.NONE && entry.recording != null -> tr("گرفتن متن", "Get text") to MirzaTokens.Accent.primary
        else -> return null
    }
    return context.text(label, MirzaTokens.Type.label, color).apply {
        gravity = Gravity.CENTER
        minHeight = context.dp(32)
        setPadding(context.dp(12), 0, context.dp(12), 0)
        background = UiStyle.rect(MirzaTokens.alpha(color, MirzaTokens.SOFT_BG), context.dp(MirzaTokens.Radius.CHIP))
        isClickable = true
        contentDescription = "$label · ${entry.title}"
        setOnClickListener { onTap() }
    }
}

/** The label of a row's text, or none when the text is simply ready (the normal case needs no label). */
private fun statusChip(context: Context, entry: FileEntry): View? {
    if (entry.kind == FileKind.DICTATION) return null
    val (label, tone) = when {
        entry.status == FileStatus.WORKING -> (entry.percent?.let { tr("در حال ارسال · ${Dates.persianDigits(it.toString())}٪", "Uploading · ${Dates.persianDigits(it.toString())}%") } ?: if (entry.source != null) tr("در حال خواندن", "Reading") else tr("در حال آماده شدن", "Getting ready")) to Tone.ACTIVE
        entry.status == FileStatus.FAILED -> tr("خطا", "Error") to Tone.ERROR
        // In the account only: the file is not on this phone (a new phone, a reinstall, or made in the bot).
        entry.sync == SyncState.SERVER_ONLY -> tr("فقط روی سرور", "Only on server") to Tone.MUTED
        entry.status == FileStatus.READY -> return null
        entry.sync == SyncState.SYNCED -> tr("همگام‌شده", "Synced") to Tone.MUTED
        else -> tr("فقط روی گوشی", "Only on phone") to Tone.MUTED
    }
    return context.chip(label, tone)
}

/**
 * The Files page: search, kind filters, and every file, newest first, grouped under day headings.
 * It only draws; the Activity gives it the entries with [show] and decides what a tap opens.
 */
class FilesScreen(
    private val context: Context,
    private val onOpen: (FileEntry) -> Unit,
    private val onHold: (FileEntry) -> Unit = {},
    /** «+ افزودن»: a link, or a file from the phone. */
    private val onAdd: () -> Unit = {},
    /** «گرفتن متن» / «دوباره» in a row. */
    private val onGetText: (FileEntry) -> Unit = {},
    /** The library this page shows ([Library]); today always «کتابخانهٔ اصلی». */
    private val library: Library = Library.MAIN,
    /** «ضبط‌های قبلی»: true = «پیدا کردن» (ask to read audio), false = «لازم نیست». */
    private val onOlder: (Boolean) -> Unit = {},
) {
    /**
     * Shown until answered, while the app cannot see recordings it no longer owns: after a reinstall they are still
     * on the phone, and this is how they come back (with their texts, from the account).
     */
    private val olderCard: View = context.card {
        addView(context.text(tr("ضبط‌های قبلی را برگردانید", "Bring back earlier recordings"), MirzaTokens.Type.subtitle1))
        addView(context.text(
            tr("اگر میرزا را پاک و دوباره نصب کرده‌اید، ضبط‌هایتان هنوز روی گوشی است. با اجازهٔ دیدن فایل‌های صوتی، دوباره اینجا می‌آیند و متنشان از حساب شما برمی‌گردد.", "If you removed and reinstalled Mirza, your recordings are still on the phone. Allow access to audio files and they come back here, with their text from your account."),
            MirzaTokens.Type.body2, MirzaTokens.textSecondary,
        ), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(context.primaryButton(tr("پیدا کردن", "Find them")) { onOlder(true) })
            addView(context.textButton(tr("لازم نیست", "Not needed")) { onOlder(false) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(12) })
        })
    }

    /** Shows or hides «ضبط‌های قبلی». */
    fun showOlderCard(show: Boolean) {
        olderCard.visibility = if (show) View.VISIBLE else View.GONE
    }

    private var all: List<FileEntry> = emptyList()
    private var kind: FileKind? = null
    private var query = ""
    private var jalali = true

    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    val view: View = context.scrollPage {
        addView(context.pageHeader(tr("کتابخانه", "Library"), context.textButton(tr("+ افزودن", "+ Add")) { onAdd() }.apply { contentDescription = tr("افزودن: اسکن سند، لینک یا فایل", "Add: scan a document, a link or a file") }))
        // The active library: new files go into it (owner, 4 Nov). Today there is one, so it is a plain line.
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(IconView(context, Icon.FILES, MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(16), context.dp(16)).apply { marginEnd = context.dp(6) })
            addView(context.text(library.name, MirzaTokens.Type.subtitle2, MirzaTokens.Accent.primary))
            contentDescription = tr("کتابخانهٔ فعال: ${library.name}", "Active library: ${library.name}")
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(olderCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(searchBox(), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(chips, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(context.card(padV = 4) { addView(list) })
    }

    init {
        drawChips()
    }

    /** Gives the page everything it can show; the page filters it itself. */
    fun show(entries: List<FileEntry>, jalali: Boolean) {
        all = FileEntries.newestFirst(entries)
        this.jalali = jalali
        drawChips()
        drawList()
    }

    /** Opens the page on one kind (Home's tr("همه", "All") for dictations, for example). */
    fun filter(kind: FileKind?) {
        this.kind = kind
        drawChips()
        drawList()
    }

    private fun drawList() {
        list.removeAllViews()
        val shown = FileEntries.filter(all, kind, query).take(MAX_ROWS)
        if (shown.isEmpty()) {
            list.addView(context.text(if (all.isEmpty()) EMPTY else NO_MATCH, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply {
                setPadding(0, context.dp(12), 0, context.dp(12))
            })
            return
        }
        val now = Dates.now()
        var lastDay = ""
        shown.forEach { entry ->
            val day = if (entry.whenSec > 0) Dates.dayLabel(entry.whenSec, now, jalali) else ""
            if (day != lastDay) {
                lastDay = day
                list.addView(context.text(day, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { setPadding(0, context.dp(12), 0, context.dp(4)) })
            }
            list.addView(fileRow(context, entry, jalali, withTile = true, onHold = { onHold(entry) }, onGetText = { onGetText(entry) }) { onOpen(entry) })
        }
    }

    /** tr("همه", "All") plus one chip per kind that has at least one file. */
    private fun drawChips() {
        chips.removeAllViews()
        val kinds = FileKind.entries.filter { k -> all.any { it.kind == k } }
        (listOf<Pair<String, FileKind?>>(tr("همه", "All") to null) + kinds.map { it.label to it }).forEach { (label, value) ->
            chips.addView(
                context.choiceChip(label, selected = kind == value) {
                    kind = value
                    drawChips()
                    drawList()
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = context.dp(8) },
            )
        }
    }

    private fun searchBox() = EditText(context).apply {
        hint = tr("جستجو در عنوان و متن فایل‌ها", "Search titles and text")
        styleOutlined()
        isSingleLine = true
        startIcon(Icon.SEARCH, MirzaTokens.textSecondary)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                drawList()
            }
        })
    }

    private companion object {
        const val MAX_ROWS = 300
        val EMPTY: String get() = tr("هنوز فایلی ندارید. با دکمهٔ قرمز پایین یک جلسه ضبط کنید، با «+ افزودن» یک لینک یا فایل بیاورید، یا چیزی را با میرزا به اشتراک بگذارید.", "No files yet. Record a meeting with the red button below, bring a link or a file with “+ Add”, or share something with Mirza.")
        val NO_MATCH: String get() = tr("چیزی پیدا نشد.", "Nothing found.")
    }
}

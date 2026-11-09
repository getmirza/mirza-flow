package app.getmirza.qalam

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import app.getmirza.library.FileState
import app.getmirza.library.LibraryInfo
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
    /** The phone will send this file (signed in, sync on): a file not yet sent is «منتظر ارسال», not «فقط روی گوشی». */
    waiting: Boolean = false,
    /** The Files page names the ready state too («متن آماده»); Home leaves it out (the normal case needs no label). */
    showReady: Boolean = false,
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
        (action ?: statusChip(context, entry, waiting, showReady))?.let { addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) }) }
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

/** The one plain word of a row ([FileState]); none for a ready text unless [showReady]. */
private fun statusChip(context: Context, entry: FileEntry, waiting: Boolean, showReady: Boolean): View? {
    if (entry.kind == FileKind.DICTATION) return null
    val state = LibraryStates.of(entry, waiting)
    if (state == FileState.READY && !showReady) return null
    val label = if (state == FileState.SENDING && entry.percent != null) "${state.word} · ${Dates.persianDigits(entry.percent.toString())}${if (AppLanguage.isFa) "٪" else "%"}" else state.word
    return context.chip(label, state.tone)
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
    /** «+ تازه» next to the library chips: ask for a name and make the library. */
    private val onNewLibrary: () -> Unit = {},
    /** «از کتابخانه بپرس» (built in a later stage; the card says so). */
    private val onAsk: () -> Unit = {},
    /** «شروع با یک ضبط» in the first-run explanation. */
    private val onFirstRecord: () -> Unit = {},
    /** True when the phone will send files (signed in, sync on): not yet sent = «منتظر ارسال». */
    /** The bars above the list (recording, update, setup; [LibraryTop]) and the credit chip at the header's end. */
    private val bars: View? = null,
    private val credit: View? = null,
    private val waiting: () -> Boolean = { false },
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
    private var libraries: List<LibraryInfo> = emptyList()
    private var libraryId: String? = null

    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val libraryChips = android.widget.HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; tag = "row" })
    }

    private val searchField: EditText = searchBox()

    private val listCard: View = context.card(padV = 4) { addView(list) }

    /** Shown only while the library is empty: what it is, and three ways to fill it (definition §4, 5). */
    private val firstRunBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.Accent.primary, MirzaTokens.SOFT_BG), context.dp(MirzaTokens.Radius.CARD))
            setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
            addView(context.text(tr("کتابخانهٔ شما", "Your library"), MirzaTokens.Type.h4))
            addView(context.text(tr("هر چیزی که ضبط، اسکن یا وارد کنید اینجا جمع می‌شود. متنش درمی‌آید و می‌توانید بخوانید، جست‌وجو کنید و از آن بپرسید.", "Whatever you record, scan or bring in is collected here. Its text is made, and you can read it, search it and ask it questions."), MirzaTokens.Type.body2), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(context.card {
            fun way(icon: Icon, title: String, hint: String, tint: Int) = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(app.getmirza.qalam.IconView(context, icon, tint).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(12) })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(context.text(title, MirzaTokens.Type.subtitle2))
                    addView(context.text(hint, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }
            addView(way(Icon.MIC, tr("ضبط کنید", "Record"), tr("جلسه، مکالمه، یادداشت صوتی", "A meeting, a conversation, a voice note"), MirzaTokens.Accent.error))
            addView(way(Icon.SCAN, tr("اسکن کنید", "Scan"), tr("سند، کتاب، کاغذ", "A document, a book, a paper"), MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
            addView(way(Icon.LINK_OUT, tr("لینک یا فایل بیاورید", "Bring a link or a file"), tr("از ربات تلگرام هم می‌آید", "It also comes from the Telegram bot"), MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(context.text(tr("فایل اصلی هیچ‌وقت خودکار پاک نمی‌شود. اگر پرونده‌ای را از کتابخانه بردارید، فقط از فهرست برداشته می‌شود.", "The original file is never deleted automatically. Taking a file out of the library only removes it from the list."), MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(context.primaryButton(tr("شروع با یک ضبط", "Start with a recording"), Icon.MIC) { onFirstRecord() })
    }

    /** «از کتابخانه بپرس»: built in a later stage, so the card says «به‌زودی» (it is not faked). */
    private val askCard: View = context.card {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        setOnClickListener { onAsk() }
        addView(app.getmirza.qalam.IconView(context, Icon.CHAT, MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.text(tr("از کتابخانه بپرس", "Ask the library"), MirzaTokens.Type.subtitle2))
            addView(context.text(tr("از میان پرونده‌هایتان جواب بگیرید", "Get answers from your files"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(context.chip(tr("به‌زودی", "Soon"), Tone.MUTED))
        visibility = View.GONE
    }

    val view: View = context.scrollPage {
        addView(context.pageHeader(tr("کتابخانه", "Library"), LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            credit?.let { addView(it) }
            addView(context.textButton(tr("+ افزودن", "+ Add")) { onAdd() }.apply { contentDescription = tr("افزودن: اسکن سند، لینک یا فایل", "Add: scan a document, a link or a file") })
        }))
        bars?.let { addView(it) }
        addView(libraryChips, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(firstRunBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(olderCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(searchField, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(chips, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(listCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(askCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
    }

    init {
        drawChips()
        drawLibraryChips()
    }

    /** Gives the page everything it can show; the page filters it itself. */
    fun show(entries: List<FileEntry>, jalali: Boolean) {
        all = FileEntries.newestFirst(entries)
        this.jalali = jalali
        drawChips()
        drawList()
        drawLibraryChips()
    }

    /** Opens the page on one kind (Home's tr("همه", "All") for dictations, for example). */
    fun filter(kind: FileKind?) {
        this.kind = kind
        drawChips()
        drawList()
    }

    /** The libraries the account has (chips above the list). Empty until the account has answered: one chip then. */
    fun showLibraries(found: List<LibraryInfo>) {
        libraries = found
        if (libraryId != null && found.none { it.id == libraryId }) libraryId = null
        drawLibraryChips()
        drawChips()
        drawList()
    }

    private fun defaultLibraryId() = libraries.firstOrNull { it.isDefault }?.id

    /** The entries of the library being shown (all of them until the libraries are known). */
    private fun inLibrary(): List<FileEntry> {
        if (libraries.isEmpty()) return all
        val wanted = libraryId ?: defaultLibraryId()
        val main = defaultLibraryId()
        return all.filter { (it.libraryId?.takeIf { id -> id.isNotBlank() } ?: main) == wanted }
    }

    private fun drawLibraryChips() {
        val row = libraryChips.findViewWithTag<LinearLayout>("row") ?: return
        row.removeAllViews()
        val main = defaultLibraryId()
        fun count(id: String?) = if (libraries.isEmpty()) all.size else all.count { (it.libraryId?.takeIf { l -> l.isNotBlank() } ?: main) == id }
        val shown = libraries.ifEmpty { listOf(LibraryInfo("", library.name, true, false)) }
        val selected = libraryId ?: shown.firstOrNull { it.isDefault }?.id
        shown.forEach { lib ->
            row.addView(
                context.choiceChip("${lib.name}${Dates.SEPARATOR}${Dates.persianDigits(count(lib.id.ifEmpty { null }).toString())}", selected = lib.id == selected) {
                    libraryId = lib.id.ifEmpty { null }
                    drawLibraryChips(); drawChips(); drawList()
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = context.dp(8) },
            )
        }
        row.addView(context.choiceChip(tr("+ تازه", "+ New"), selected = false) { onNewLibrary() }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = context.dp(8) })
    }

    private fun drawList() {
        list.removeAllViews()
        val scoped = inLibrary()
        // A library with nothing in it yet: the explanation (only when the whole library is empty), else a short line.
        firstRunBox.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        searchField.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        chips.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        listCard.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        askCard.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        val shown = FileEntries.filter(scoped, kind, query).take(MAX_ROWS)
        if (shown.isEmpty()) {
            list.addView(context.text(if (scoped.isEmpty()) tr("این کتابخانه هنوز پرونده‌ای ندارد. از صفحهٔ هر پرونده می‌توانید آن را به اینجا منتقل کنید.", "This library has no files yet. Open a file and move it here.") else NO_MATCH, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply {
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
            list.addView(fileRow(context, entry, jalali, withTile = true, onHold = { onHold(entry) }, onGetText = { onGetText(entry) }, waiting = waiting(), showReady = true) { onOpen(entry) })
        }
    }

    /** tr("همه", "All") plus one chip per kind that has at least one file. */
    private fun drawChips() {
        chips.removeAllViews()
        val kinds = FileKind.entries.filter { k -> inLibrary().any { it.kind == k } }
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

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
        // Stopped only for want of an account: that is a first try, not a failure.
        FileStates.isSignInError(entry.source?.error) -> tr("گرفتن متن", "Get text") to MirzaTokens.Accent.primary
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
    /** «از قلم بپرس»: the question, and the shown library's id and name (null = every file). */
    private val onAsk: (String, String?, String?) -> Unit = { _, _, _ -> },
    /** «گفت‌وگوهای قبلی»: the saved conversations, without asking anything. */
    private val onHistory: () -> Unit = {},
    /** The account circle: settings. */
    private val onAccount: () -> Unit = {},
    private val signedIn: () -> Boolean = { false },
    /** The rows of the empty library: a file of the phone, and a link. */
    private val onPickFile: () -> Unit = {},
    private val onLink: () -> Unit = {},
    /** True when the phone will send files (signed in, sync on): not yet sent = «منتظر ارسال». */
    /** The bars above the list (recording, update, setup; [LibraryTop]). */
    private val bars: View? = null,
    private val waiting: () -> Boolean = { false },
    /** What a swipe on this row does: delete (left) and share (right); null = that side does not move. */
    private val swipes: (FileEntry) -> Pair<(() -> Unit)?, (() -> Unit)?> = { null to null },
    /** «دانلود همه‌ی فایل‌های فقط روی سرور» in the libraries' menu, with how many there are. */
    private val onDownloadAll: (Int) -> Unit = {},
) {
    /**
     * Shown until answered, while the app cannot see recordings it no longer owns: after a reinstall they are still
     * on the phone, and this is how they come back (with their texts, from the account).
     */
    private val olderCard: View = context.card {
        addView(context.text(tr("ضبط‌های قبلی را برگردانید", "Bring back earlier recordings"), MirzaTokens.Type.subtitle1))
        addView(context.text(
            tr("اگر میرزا را پاک و دوباره نصب کرده‌اید، ضبط‌هایتان هنوز روی گوشی است. با اجازه‌ی دیدن فایل‌های صوتی، دوباره اینجا می‌آیند و متنشان از حساب شما برمی‌گردد.", "If you removed and reinstalled Mirza, your recordings are still on the phone. Allow access to audio files and they come back here, with their text from your account."),
            MirzaTokens.Type.body2, MirzaTokens.textSecondary,
        ), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(context.primaryButton(tr("پیدا کردن", "Find them")) { onOlder(true) })
            addView(context.textButton(tr("لازم نیست", "Not needed")) { onOlder(false) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(12) })
        })
    }

    private var older = false

    /** Whether earlier recordings may be on the phone where the app cannot see them ([drawOlder] picks where to say it). */
    fun showOlder(show: Boolean) {
        older = show
        drawOlder()
    }

    private fun drawOlder() {
        olderCard.visibility = if (older && signedIn() && !(loaded && all.isEmpty())) View.VISIBLE else View.GONE
        olderLine.visibility = if (older) View.VISIBLE else View.GONE
        olderFoot.visibility = if (older && !signedIn() && all.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private var all: List<FileEntry> = emptyList()
    /** False until the first [show]: an unread list is not an empty library. */
    private var loaded = false
    private var kind: FileKind? = null
    private var query = ""
    private var jalali = true
    private var libraries: List<LibraryInfo> = emptyList()
    private var libraryId: String? = null

    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    /** «کتابخانه‌ی من ▾»: a tap lists the libraries. */
    private val title = context.text("", MirzaTokens.Type.h6).singleLine().apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = context.dp(48)
        isClickable = true
        setOnClickListener { openLibraries() }
    }
    private val account = android.widget.FrameLayout(context).apply {
        isClickable = true
        contentDescription = tr("حساب و تنظیمات", "Account and settings")
        setOnClickListener { onAccount() }
    }

    private val searchField: EditText = searchBox()

    private val listCard: View = context.card(padV = 4) { addView(list) }

    private val olderLine = olderButton()
    /** The same line under the list, for someone without an account who has recorded already. */
    private val olderFoot = olderButton()

    private fun olderButton() = context.textButton(tr("قبلاً میرزا داشتید؟ ضبط‌های قبلی را پیدا کنید", "Used Mirza before? Find your earlier recordings")) { onOlder(true) }.apply {
        gravity = Gravity.CENTER
        minHeight = context.dp(48)
        visibility = View.GONE
    }

    /**
     * Shown only while the library is empty. Recording and scanning are the two big buttons right under it, so it only
     * points at them; its rows are the other two ways in, and each does what it says (owner, 27 Dec: three calls to
     * record on one page, and rows that looked like buttons but were not).
     */
    private val firstRunBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        addView(context.text(tr("اولین پرونده‌تان را بسازید", "Make your first file"), MirzaTokens.Type.h5), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(16) })
        addView(context.text(tr("با دکمه‌ی قرمز پایین جلسه یا صدایتان را ضبط کنید. متن و خلاصه‌اش همین‌جا می‌آید.", "Record a meeting or your voice with the red button below. Its text and summary come here."), MirzaTokens.Type.body1, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8); bottomMargin = context.dp(24) })
        addView(context.text(tr("یا چیزی را که دارید بیاورید", "Or bring something you have"), MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(8) })
        addView(context.card(padV = 4) {
            fun way(icon: Icon, title: String, hint: String, onTap: () -> Unit) = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = context.dp(64)
                isClickable = true
                background = pressable(context)
                contentDescription = "$title. $hint"
                setOnClickListener { onTap() }
                addView(app.getmirza.qalam.IconView(context, icon, MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(12) })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(context.text(title, MirzaTokens.Type.subtitle2))
                    addView(context.text(hint, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(app.getmirza.qalam.IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(20), context.dp(20)))
            }
            addView(way(Icon.FILES, tr("فایل از گوشی", "A file from the phone"), tr("صدا، ویدیو، PDF، Word یا عکس", "Audio, video, PDF, Word or a photo")) { onPickFile() })
            addView(way(Icon.GLOBE, tr("لینک", "A link"), tr("یوتیوب، توییت، اینستاگرام یا صفحه‌ی وب", "YouTube, a tweet, Instagram or a web page")) { onLink() })
        })
        addView(olderLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
    }

    /** Under the search bar while it has text: the same words, asked instead of searched. */
    private val askText = context.text("", MirzaTokens.Type.subtitle2, MirzaTokens.soft(Tone.ACTIVE).text)
    private val askRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        visibility = View.GONE
        background = UiStyle.rect(MirzaTokens.soft(Tone.ACTIVE).background, context.dp(MirzaTokens.Radius.CARD))
        setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        setOnClickListener {
            val question = query.trim()
            if (question.isEmpty()) return@setOnClickListener onHistory()
            val asked = askedLibrary()
            // Cleared before asking, so a second tap or coming back cannot ask (and charge) the same thing again.
            // Signed out the words stay, to be asked after signing in.
            if (signedIn()) {
                searchField.setText("")
                searchField.clearFocus()
            }
            onAsk(question, asked?.id, asked?.name)
        }
        addView(app.getmirza.qalam.IconView(context, Icon.CHAT, MirzaTokens.soft(Tone.ACTIVE).text).apply { isClickable = false },
            LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { marginEnd = context.dp(12) })
        addView(askText, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    /** With one library the question goes to every file; with more, to the shown one. */
    private fun askedLibrary(): LibraryInfo? =
        if (libraries.size < 2) null else libraries.firstOrNull { it.id == (libraryId ?: defaultLibraryId()) }

    val view: View = context.scrollPage {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.HEADER)
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(context.iconButton(Icon.PLUS, tr("افزودن: لینک یا فایل", "Add: a link or a file")) { onAdd() })
            addView(account, LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply { marginStart = context.dp(8) })
        })
        bars?.let { addView(it) }
        addView(firstRunBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(searchField, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(askRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(olderCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(chips, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(listCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(olderFoot, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(View(context), LinearLayout.LayoutParams(MATCH, context.dp(CaptureDock.ROOM_DP)))
    }

    init {
        drawChips()
        drawTitle()
        showAccount()
    }

    /** Gives the page everything it can show; the page filters it itself. */
    fun show(entries: List<FileEntry>, jalali: Boolean) {
        all = FileEntries.newestFirst(entries)
        loaded = true
        this.jalali = jalali
        drawChips()
        drawList()
        drawTitle()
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
        drawTitle()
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

    private fun shownLibraries() = libraries.ifEmpty { listOf(LibraryInfo("", library.name, true, false)) }

    private fun drawTitle() {
        val shown = shownLibraries()
        val current = shown.firstOrNull { it.id == libraryId } ?: shown.firstOrNull { it.isDefault } ?: shown.first()
        title.text = "${current.name} ▾"
        title.contentDescription = tr("${current.name}؛ تغییر کتابخانه", "${current.name}; change library")
    }

    /** The libraries, with how many files each holds, and a new one at the end. */
    fun openLibraries() {
        val main = defaultLibraryId()
        fun count(id: String?) = if (libraries.isEmpty()) all.size else all.count { (it.libraryId?.takeIf { l -> l.isNotBlank() } ?: main) == id }
        val selected = libraryId ?: shownLibraries().firstOrNull { it.isDefault }?.id
        val rows = shownLibraries().map { lib ->
            val files = Dates.persianDigits(count(lib.id.ifEmpty { null }).toString())
            SheetItem(if (lib.id == selected) Icon.CHECK else Icon.FILES, lib.name, tr("$files پرونده", "$files files")) {
                libraryId = lib.id.ifEmpty { null }
                drawTitle(); drawChips(); drawList()
            }
        }
        val remote = all.count { it.remote != null }
        val download = if (remote == 0) emptyList() else listOf(
            SheetItem(Icon.DOWNLOAD, tr("دانلود همه‌ی فایل‌های فقط روی سرور", "Download all files that are only on the server"), tr("${Dates.persianDigits(remote.toString())} فایل؛ فقط متن و عنوان", "$remote files; only the text and the title")) { onDownloadAll(remote) },
        )
        MirzaSheet.show(context, tr("کتابخانه‌ها", "Libraries"), rows + SheetItem(Icon.PLUS, tr("کتابخانه‌ی تازه", "New library")) { onNewLibrary() } + download)
    }

    /** The account circle: the photo, else the name's first letter, else a person (signed out). */
    fun showAccount() {
        account.removeAllViews()
        val size = android.widget.FrameLayout.LayoutParams(context.dp(32), context.dp(32), Gravity.CENTER)
        val photo = if (signedIn()) ProfilePhotoRow.kept(context) else null
        val letter = if (signedIn()) Prefs(context).userDisplayName.trim().take(1).ifEmpty { tr("م", "M") } else ""
        val face: View = when {
            photo != null -> android.widget.ImageView(context).apply {
                setImageBitmap(photo)
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setOval(0, 0, view.width, view.height)
                }
                clipToOutline = true
            }
            letter.isNotEmpty() -> context.text(letter, MirzaTokens.Type.subtitle2, MirzaTokens.soft(Tone.ACTIVE).text).apply {
                gravity = Gravity.CENTER
                background = UiStyle.oval(MirzaTokens.soft(Tone.ACTIVE).background)
            }
            else -> app.getmirza.qalam.IconView(context, Icon.USER, MirzaTokens.textSecondary).apply {
                isClickable = false
                setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
                background = UiStyle.oval(MirzaTokens.neutral)
            }
        }
        account.addView(face, size)
    }

    /** Under the bar: earlier conversations while it is empty and in use; asking once there are words, matches or not. */
    private fun drawAskRow() {
        val typed = query.isNotBlank()
        val history = !typed && searchField.hasFocus() && signedIn()
        askRow.visibility = if (typed || history) View.VISIBLE else View.GONE
        askText.text = when {
            history -> tr("گفت‌وگوهای قبلی", "Earlier conversations")
            signedIn() -> tr("از قلم بپرس", "Ask Qalam")
            else -> tr("برای پرسیدن وارد شوید", "Sign in to ask")
        }
    }

    private fun drawList() {
        list.removeAllViews()
        val scoped = inLibrary()
        // A library with nothing in it yet: the explanation (only when the whole library is empty), else a short line.
        firstRunBox.visibility = if (loaded && all.isEmpty()) View.VISIBLE else View.GONE
        searchField.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        chips.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        listCard.visibility = if (all.isEmpty()) View.GONE else View.VISIBLE
        drawOlder()
        drawAskRow()
        val shown = FileEntries.filter(scoped, kind, query).take(MAX_ROWS)
        if (shown.isEmpty()) {
            list.addView(context.text(if (scoped.isEmpty()) tr("این کتابخانه هنوز پرونده‌ای ندارد. از صفحه‌ی هر پرونده می‌توانید آن را به اینجا منتقل کنید.", "This library has no files yet. Open a file and move it here.") else NO_MATCH, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply {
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
            val row = fileRow(context, entry, jalali, withTile = true, onHold = { onHold(entry) }, onGetText = { onGetText(entry) }, waiting = waiting(), showReady = true) { onOpen(entry) }
            val (delete, share) = swipes(entry)
            list.addView(SwipeRow(context, row, delete, share))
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
        hint = tr("بپرس یا جست‌وجو کن…", "Ask or search…")
        styleOutlined()
        isSingleLine = true
        startIcon(Icon.SEARCH, MirzaTokens.textSecondary)
        // Posted: the row that listens for this is made after the field.
        setOnFocusChangeListener { v, _ -> v.post { drawAskRow() } }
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
        val EMPTY: String get() = tr("هنوز فایلی ندارید. با دکمه‌ی قرمز پایین یک جلسه ضبط کنید، با «+ افزودن فایل» یک لینک یا فایل بیاورید، یا چیزی را با میرزا به اشتراک بگذارید.", "No files yet. Record a meeting with the red button below, bring a link or a file with “+ Add file”, or share something with Mirza.")
        val NO_MATCH: String get() = tr("چیزی پیدا نشد.", "Nothing found.")
    }
}

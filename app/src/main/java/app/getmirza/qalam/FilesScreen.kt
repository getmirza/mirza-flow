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
 * One row of the library: a tile with the kind's icon, the title, "امروز ۱۰:۲۰ • ۴۸ دقیقه", and at its end only what is
 * still to be done or waited for (owner, 28 Dec: «فقط روی سرور» on every row said nothing and hid what mattered).
 * [onGetText]: a file without text (or whose text stopped) gets «گرفتن متن» or «دوباره» right in the row (owner, 3 Nov).
 * [around]: for a file found by its text, the words around the match.
 */
private fun fileRow(context: Context, entry: FileEntry, jalali: Boolean, around: String?, onHold: () -> Unit, onGetText: () -> Unit, onClick: () -> Unit): View {
    // A recording whose title is already its date (an automatic name) does not say the time twice.
    val dated = entry.recording?.let { FileMeta.titleShowsDate(it.name) } == true
    val meta = listOf(
        if (dated) "" else FileMeta.whenLabel(entry.whenSec, jalali),
        Dates.duration(entry.durationMs),
        if (entry.remote != null && entry.status == FileStatus.NONE) tr("بدون متن", "No text") else "",
    ).filter { it.isNotEmpty() }.joinToString(Dates.SEPARATOR)
    val words = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        // A Latin title starts where the others do.
        addView(context.text(entry.title, MirzaTokens.Type.subtitle2).singleLine().apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_START }, LinearLayout.LayoutParams(MATCH, WRAP))
        if (around != null) addView(context.text(around, MirzaTokens.Type.caption).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; textAlignment = View.TEXT_ALIGNMENT_VIEW_START }, LinearLayout.LayoutParams(MATCH, WRAP))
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
        setOnLongClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onHold()
            true
        }
        addView(context.iconTile(entry.kind.icon), LinearLayout.LayoutParams(context.dp(MirzaTokens.Size.TILE), context.dp(MirzaTokens.Size.TILE)).apply { marginEnd = context.dp(12) })
        addView(words, LinearLayout.LayoutParams(0, WRAP, 1f))
        (getTextButton(context, entry, onGetText) ?: statusChip(context, entry))?.let { addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) }) }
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

/** The word of a row while something is under way or failed ([FileState]); none when there is nothing to do or wait for. */
private fun statusChip(context: Context, entry: FileEntry): View? {
    if (entry.kind == FileKind.DICTATION) return null
    val state = LibraryStates.of(entry, waiting = false)
    if (state !in setOf(FileState.SENDING, FileState.EXTRACTING, FileState.FAILED)) return null
    val label = if (state == FileState.SENDING && entry.percent != null) "${state.word} · ${Dates.persianDigits(entry.percent.toString())}${if (AppLanguage.isFa) "٪" else "%"}" else state.word
    return context.chip(label, state.tone)
}

/**
 * The library, the app's one main page. The header and the search row stay at the top; under them the bars, the filters
 * and every file scroll, newest first, grouped under day headings. It only draws; the Activity gives it the entries with
 * [show] and decides what a tap opens.
 */
class FilesScreen(
    private val context: Context,
    private val onOpen: (FileEntry) -> Unit,
    private val onHold: (FileEntry) -> Unit = {},
    /** «گرفتن متن» / «دوباره» in a row. */
    private val onGetText: (FileEntry) -> Unit = {},
    /** «ضبط‌های قبلی»: true = find them, false = put the row away. */
    private val onOlder: (Boolean) -> Unit = {},
    /** «کتابخانه‌ی تازه» in the libraries: ask for a name and make it. */
    private val onNewLibrary: () -> Unit = {},
    /** «بپرس»: what was typed (empty: only open the page), the shown library's id and name (null = every file), and which button. */
    private val onAsk: (question: String, libraryId: String?, libraryName: String?, from: String) -> Unit = { _, _, _, _ -> },
    /** The account circle: settings. */
    private val onAccount: () -> Unit = {},
    private val signedIn: () -> Boolean = { false },
    /** The rows of the empty library. */
    private val onPickFile: () -> Unit = {},
    private val onLink: () -> Unit = {},
    private val onSignIn: () -> Unit = {},
    /** The bars above the list (recording, update, setup; [LibraryTop]). */
    private val bars: View? = null,
    /** What a swipe on this row does: delete (left) and share (right); null = that side does not move. */
    private val swipes: (FileEntry) -> Pair<(() -> Unit)?, (() -> Unit)?> = { null to null },
    /** «آوردن همه روی گوشی» in the libraries' menu, with how many there are. */
    private val onDownloadAll: (Int) -> Unit = {},
    /** The texts of the files that are only in the account; reading them blocks, so a search runs on [background]. */
    private val texts: () -> TextIndex? = { null },
    private val background: java.util.concurrent.Executor = java.util.concurrent.Executor { it.run() },
) {
    /** One row to draw: the file, and for one found by its text the words around the match. */
    private class Row(val entry: FileEntry, val around: String?)

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Shown until answered, while the app cannot see recordings it no longer owns: after a reinstall they are still
     * on the phone, and this is how they come back (with their texts, from the account).
     */
    private val olderRow: View = context.card(padV = 4) {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        setOnClickListener { onOlder(true) }
        addView(context.text(tr("ضبط‌های قبلی این گوشی را پیدا کنید", "Find this phone's earlier recordings"), MirzaTokens.Type.body2), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(context.iconButton(Icon.CLOSE, tr("بستن", "Close"), MirzaTokens.textSecondary) { onOlder(false) })
    }

    private var older = false

    /** Whether earlier recordings may be on the phone where the app cannot see them ([drawOlder] picks where to say it). */
    fun showOlder(show: Boolean) {
        older = show
        drawOlder()
    }

    private fun drawOlder() {
        olderRow.visibility = if (older && signedIn() && all.isNotEmpty()) View.VISIBLE else View.GONE
        olderLine.visibility = if (older) View.VISIBLE else View.GONE
        olderFoot.visibility = if (older && !signedIn() && all.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private var all: List<FileEntry> = emptyList()
    /** False until the first [show]: an unread list is not an empty library. */
    private var loaded = false
    /** The account's files are on their way for the first time: the page says so instead of «make your first file». */
    private var arriving = false
    /** Texts the search does not know yet. */
    private var unread = 0
    /** Who the page was last drawn for: signing out changes the page even when the files stay the same. */
    private var drawnSignedIn = false
    private var kind: FileKind? = null
    /** [Dates.monthKey] of the month being shown; null = all of them. */
    private var month: Int? = null
    /** What the list shows now, and how many of its rows are on the page: more are added as the page is scrolled. */
    private var rows: List<Row> = emptyList()
    /** The view of each drawn row, in the order of [rows]. */
    private val rowViews = ArrayList<View>()
    /** What a search that is still running was asked: a list read again meanwhile must not lose it. */
    private var toTop = false
    private var drawn = 0
    private var drawnFor: Boolean? = null
    private var lastDay = ""
    /** The search on its way: an older one that ends later is dropped. */
    private var searchId = 0
    private var query = ""
    private var jalali = true
    private var libraries: List<LibraryInfo> = emptyList()
    private var libraryId: String? = null

    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val chips = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    /** «کتابخانه»; with more than one, the shown one's name with ▾, and a tap lists them. */
    private val title = context.text("", MirzaTokens.Type.h6).singleLine().apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = context.dp(48)
        setOnClickListener { openLibraries() }
    }
    private val account = android.widget.FrameLayout(context).apply {
        isClickable = true
        contentDescription = tr("حساب و تنظیمات", "Account and settings")
        setOnClickListener { onAccount() }
    }

    private val searchField: EditText = searchBox()
    private val clearSearch = context.iconButton(Icon.CLOSE, tr("پاک کردن جست‌وجو", "Clear the search"), MirzaTokens.textSecondary) { searchField.setText("") }.apply { visibility = View.GONE }
    /** Always there, so asking Mirza is found without knowing about it (owner, 28 Dec: the keys are not where one looks). */
    private val searchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(android.widget.FrameLayout(context).apply {
            addView(searchField, android.widget.FrameLayout.LayoutParams(MATCH, WRAP))
            addView(clearSearch, android.widget.FrameLayout.LayoutParams(context.dp(48), context.dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(context.secondaryButton(tr("بپرس", "Ask"), Icon.CHAT) { ask("button") }.apply { contentDescription = tr("بپرس از پرونده‌هایتان", "Ask about your files") },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = context.dp(8) })
    }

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
     * Shown only while the library is empty, and the first thing a new user sees (owner, 28 Dec: the first start is
     * wrong): what the app is for, the ways in, and what comes out. There is no page before it; signing in is asked
     * when something needs it. The buttons for recording and scanning are right under it, so it only points at them.
     */
    private val signInWay = way(Icon.USER, tr("حساب میرزا دارید؟ وارد شوید", "Have a Mirza account? Sign in"), tr("پرونده‌های بات و سایت هم همین‌جا می‌آیند", "Your files from the bot and the website come here too")) { onSignIn() }
    private val firstRunBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        AppIdentity.tagline?.let { does ->
            val name = AppIdentity.displayName
            addView(context.text(tr("${name.fa}: ${does.fa}", "${name.en}: ${does.en}"), MirzaTokens.Type.body2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
        }
        addView(context.text(tr("جلسه را ضبط کنید؛ صورت‌جلسه‌اش را بگیرید", "Record the meeting; get its minutes"), MirzaTokens.Type.h5).apply { androidx.core.view.ViewCompat.setAccessibilityHeading(this, true) },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
        addView(context.text(tr("با دکمه‌ی قرمز پایین شروع کنید. متن و خلاصه همین‌جا می‌آید.", "Start with the red button below. The text and the summary come here."), MirzaTokens.Type.body1, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8); bottomMargin = context.dp(16) })
        addView(context.card(padV = 4) {
            addView(signInWay)
            addView(way(Icon.FILES, tr("فایل از گوشی", "A file from the phone"), tr("صدا، ویدیو، PDF، Word یا عکس", "Audio, video, PDF, Word or a photo")) { onPickFile() })
            addView(way(Icon.GLOBE, tr("لینک", "A link"), tr("یوتیوب، توییت، اینستاگرام یا صفحه‌ی وب", "YouTube, a tweet, Instagram or a web page")) { onLink() })
        })
        addView(sampleMinutes())
        addView(olderLine, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun way(icon: Icon, title: String, hint: String, onTap: () -> Unit) = LinearLayout(context).apply {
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

    /** What comes out of a meeting, as a made-up example that says it is one. */
    private fun sampleMinutes() = context.card(padV = 16) {
        fun part(heading: String, vararg lines: String) {
            addView(context.text(heading, MirzaTokens.Type.subtitle2), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
            lines.forEach { addView(context.text("•  $it", MirzaTokens.Type.body2, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) }) }
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text(tr("صورت‌جلسه‌ی هفتگی فروش", "Weekly sales minutes"), MirzaTokens.Type.subtitle1))
                addView(context.text(tr("از ۴۵ دقیقه ضبط", "From a 45-minute recording"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(context.chip(tr("نمونه", "Example"), Tone.MUTED))
        })
        part(tr("تصمیم‌ها", "Decisions"), tr("قیمت تازه از اول ماه اجرا می‌شود.", "The new price starts next month."))
        part(tr("کارها", "Tasks"),
            tr("سارا: فهرست مشتری‌ها، تا شنبه", "Sara: the customer list, by Saturday"),
            tr("رضا: متن اطلاعیه، تا دوشنبه", "Reza: the announcement, by Monday"))
    }

    /** Just signed in: the account's list is being read for the first time. */
    private val arrivingBox = context.card(padV = 24) {
        gravity = Gravity.CENTER_HORIZONTAL
        addView(android.widget.ProgressBar(context), LinearLayout.LayoutParams(context.dp(32), context.dp(32)))
        addView(context.text(tr("در حال آوردن پرونده‌هایتان…", "Bringing your files…"), MirzaTokens.Type.subtitle1).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(12) })
        addView(context.text(tr("به اینترنت نیاز دارد. تا آن وقت می‌توانید ضبط کنید.", "This needs the internet. You can record meanwhile."), MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4) })
        visibility = View.GONE
    }

    /** Asks what is typed; with nothing typed it opens the page of questions and earlier conversations. */
    private fun ask(from: String) {
        val question = query.trim()
        val asked = askedLibrary()
        // Cleared before asking, so a second tap or coming back cannot ask (and charge) the same thing again.
        // Signed out the words stay, to be asked after signing in.
        if (signedIn() && question.isNotEmpty()) {
            searchField.setText("")
            searchField.clearFocus()
        }
        onAsk(question, asked?.id, asked?.name, from)
    }

    /** With one library the question goes to every file; with more, to the shown one. */
    private fun askedLibrary(): LibraryInfo? =
        if (libraries.size < 2) null else libraries.firstOrNull { it.id == (libraryId ?: defaultLibraryId()) }

    private val scroll = context.scrollPage {
        bars?.let { addView(it) }
        addView(arrivingBox)
        addView(firstRunBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(olderRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(listCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
        addView(olderFoot, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(View(context), LinearLayout.LayoutParams(MATCH, context.dp(CaptureDock.ROOM_DP)))
    }

    init { scroll.isVerticalScrollBarEnabled = false } // the thumb is the bar

    val view: View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = context.dp(MirzaTokens.Size.SCREEN_PADDING)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.HEADER)
            setPadding(side, 0, side, 0)
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(account, LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { marginStart = context.dp(8) })
        })
        addView(searchRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = side; rightMargin = side; bottomMargin = context.dp(12) })
        addView(FastScrollThumb.wrap(scroll) { addRowsNearEnd() }, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    init {
        drawChips()
        drawTitle()
        showAccount()
    }

    /** Gives the page everything it can show; the page filters it itself. */
    fun show(entries: List<FileEntry>, jalali: Boolean, arriving: Boolean = false, unread: Int = 0) {
        val newest = FileEntries.newestFirst(entries)
        val account = signedIn()
        this.unread = if (account) unread else 0
        // Read again and nothing changed: the page stays as it is, under the finger.
        if (loaded && newest == all && jalali == this.jalali && arriving == this.arriving && account == drawnSignedIn) return
        drawnSignedIn = account
        all = newest
        loaded = true
        this.arriving = arriving
        this.jalali = jalali
        drawChips()
        find(keepPlace = true)
        drawTitle()
    }

    /** The libraries the account has (chips above the list). Empty until the account has answered: one chip then. */
    fun showLibraries(found: List<LibraryInfo>) {
        if (found == libraries) return
        libraries = found
        if (libraryId != null && found.none { it.id == libraryId }) libraryId = null
        drawTitle()
        drawChips()
        find(keepPlace = true)
    }

    private fun defaultLibraryId() = libraries.firstOrNull { it.isDefault }?.id

    /** The entries of the library being shown (all of them until the libraries are known). */
    private fun inLibrary(): List<FileEntry> {
        if (libraries.isEmpty()) return all
        val wanted = libraryId ?: defaultLibraryId()
        val main = defaultLibraryId()
        return all.filter { (it.libraryId?.takeIf { id -> id.isNotBlank() } ?: main) == wanted }
    }

    private fun shownLibraries() = libraries.ifEmpty { listOf(LibraryInfo("", Library.MAIN.name, true, false)) }

    private fun drawTitle() {
        val shown = shownLibraries()
        val current = shown.firstOrNull { it.id == libraryId } ?: shown.firstOrNull { it.isDefault } ?: shown.first()
        val several = shown.size > 1
        title.text = if (several) "${current.name} ▾" else Page.FILES.label
        title.contentDescription = if (several) tr("${current.name}؛ تغییر کتابخانه", "${current.name}; change library") else title.text
        title.isClickable = several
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
                drawTitle(); drawChips(); find()
            }
        }
        val remote = all.count { it.remote != null }
        val download = if (remote == 0) emptyList() else listOf(
            SheetItem(Icon.DOWNLOAD, tr("آوردن همه روی گوشی", "Bring them all to the phone"), tr("${Dates.persianDigits(remote.toString())} پرونده؛ فقط متن و عنوان", "$remote files; only the text and the title")) { onDownloadAll(remote) },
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

    /** What the filters and the search leave, then drawn. A search reads texts, so it runs on [background]. */
    private fun find(keepPlace: Boolean = false) {
        val id = ++searchId
        if (!keepPlace) toTop = true
        val scoped = inLibrary().filter { (kind == null || it.kind == kind) && (month == null || Dates.monthKey(it.whenSec, jalali) == month) }
        val words = FileEntries.words(query)
        if (words.isEmpty()) return draw(scoped.map { Row(it, null) })
        background.execute {
            val index = texts()
            val found = FileEntries.filter(scoped, null, query, inAccountTexts = index?.having(words).orEmpty())
                .mapIndexed { i, entry -> Row(entry, if (i < AROUND_ROWS) around(entry, words, index) else null) }
            main.post { if (id == searchId) { val asked = toTop; draw(found); if (asked) reportSearch(words.size, found) } }
        }
    }

    /** The words around the first word of the search that the row's own title does not show. */
    private fun around(entry: FileEntry, words: List<String>, index: TextIndex?): String? {
        val title = FileEntries.normalize(entry.title)
        val word = words.firstOrNull { !title.contains(it) } ?: return null
        return entry.remote?.serverId?.let { index?.around(it, word) } ?: FileEntries.around(entry.text, word)
    }

    /** Once per search, when the typing has stopped. Never the words. */
    private fun reportSearch(words: Int, found: List<Row>) {
        main.removeCallbacksAndMessages(REPORT)
        androidx.core.os.HandlerCompat.postDelayed(main, {
            Monitoring.event("library_search", mapOf("words" to words, "found" to found.size, "by_text" to found.count { it.around != null }, "total" to all.size, "unread" to unread))
        }, REPORT, REPORT_AFTER_MS)
    }

    private fun draw(found: List<Row>) {
        val keepPlace = !toTop
        toTop = false
        val empty = loaded && all.isEmpty()
        firstRunBox.visibility = if (empty && !arriving) View.VISIBLE else View.GONE
        arrivingBox.visibility = if (loaded && arriving) View.VISIBLE else View.GONE
        signInWay.visibility = if (signedIn()) View.GONE else View.VISIBLE
        val some = if (all.isEmpty()) View.GONE else View.VISIBLE
        searchRow.visibility = some
        chips.visibility = some
        listCard.visibility = some
        drawOlder()
        val old = rows
        rows = found
        if (keepPlace && found.isNotEmpty() && drawnFor == jalali && old.size == found.size && old.indices.all { sameFile(old[it].entry, found[it].entry) }) return redrawChanged(old)
        val place = if (keepPlace) drawn else 0
        drawnFor = jalali
        drawn = 0
        lastDay = ""
        list.removeAllViews()
        rowViews.clear()
        if (!keepPlace) scroll.scrollTo(0, 0)
        if (rows.isEmpty()) return drawNothing()
        addRows(maxOf(CHUNK, place))
    }

    private fun sameFile(a: FileEntry, b: FileEntry) =
        a.whenSec == b.whenSec && a.recording?.id == b.recording?.id && a.source?.id == b.source?.id && a.remote?.uid == b.remote?.uid && a.dictation?.uid == b.dictation?.uid

    /** The same files in the same order (an upload went on, a text came): only the rows that changed are made again, under the finger. */
    private fun redrawChanged(old: List<Row>) {
        for (at in 0 until drawn) {
            if (old[at].entry == rows[at].entry && old[at].around == rows[at].around) continue
            val place = list.indexOfChild(rowViews[at])
            list.removeViewAt(place)
            rowViews[at] = rowView(at).also { list.addView(it, place) }
        }
    }

    /** Nothing to list: why, and for a search what else can be done with the same words. */
    private fun drawNothing() {
        val searched = query.isNotBlank()
        val why = when {
            searched && unread > 0 -> tr("چیزی پیدا نشد. متن ${Dates.persianDigits(unread.toString())} پرونده هنوز برای جست‌وجو آماده نشده؛ کمی بعد دوباره امتحان کنید.", "Nothing found. The text of $unread files is not ready for search yet; try again a little later.")
            searched || kind != null || month != null -> tr("چیزی پیدا نشد.", "Nothing found.")
            else -> tr("این کتابخانه هنوز پرونده‌ای ندارد. از صفحه‌ی هر پرونده می‌توانید آن را به اینجا منتقل کنید.", "This library has no files yet. Open a file and move it here.")
        }
        list.addView(context.text(why, MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { setPadding(0, context.dp(12), 0, context.dp(12)) })
        if (searched && (kind != null || month != null)) list.addView(context.secondaryButton(tr("جست‌وجو در همه‌ی پرونده‌ها", "Search every file"), Icon.SEARCH) { kind = null; month = null; drawChips(); find() }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(8) })
        if (searched) list.addView(context.secondaryButton(tr("همین را از میرزا بپرس", "Ask Mirza this"), Icon.CHAT) { ask("nothing_found") }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.dp(12) })
    }

    /** The next rows are put up before the end of the last ones is reached. */
    private fun addRowsNearEnd() {
        if (drawn < rows.size && scroll.scrollY + scroll.height * 3 > scroll.getChildAt(0).height) addRows(drawn + CHUNK)
    }

    /** Puts up the rows until [until] of them are on the page. */
    private fun addRows(until: Int) {
        val now = Dates.now()
        for (at in drawn until minOf(until, rows.size)) {
            val entry = rows[at].entry
            val day = if (entry.whenSec > 0) Dates.dayLabel(entry.whenSec, now, jalali) else ""
            if (day != lastDay) {
                lastDay = day
                list.addView(context.text(day, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { setPadding(0, context.dp(12), 0, context.dp(4)) })
            }
            rowViews += rowView(at).also { list.addView(it) }
        }
        drawn = minOf(until, rows.size)
    }

    private fun rowView(at: Int): View {
        val (entry, around) = rows[at].let { it.entry to it.around }
        val row = fileRow(context, entry, jalali, around, onHold = { onHold(entry) }, onGetText = { onGetText(entry) }) {
            if (query.isNotBlank()) Monitoring.event("library_search_open", mapOf("rank" to at + 1, "found" to rows.size, "by_text" to (around != null)))
            onOpen(entry)
        }
        val (delete, share) = swipes(entry)
        return SwipeRow(context, row, delete, share)
    }

    /** «همه» plus one chip per kind that has at least one file, and the month. */
    private fun drawChips() {
        chips.removeAllViews()
        fun add(chip: View) = chips.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = context.dp(8) })
        val files = inLibrary()
        val kinds = FileKind.entries.filter { k -> files.any { it.kind == k } }
        (listOf<Pair<String, FileKind?>>(tr("همه", "All") to null) + kinds.map { it.label to it }).forEach { (label, value) ->
            add(context.choiceChip(label, selected = kind == value) { kind = value; drawChips(); find() })
        }
        // Files of one month only need no month to pick.
        val months = files.groupingBy { Dates.monthKey(it.whenSec, jalali) }.eachCount().filterKeys { it > 0 }.toSortedMap(reverseOrder())
        if (month != null && month !in months) month = null
        if (months.size > 1 || month != null) add(context.choiceChip("${month?.let { Dates.monthLabel(it, jalali) } ?: tr("زمان", "Date")} ▾", selected = month != null) { pickMonth(months) }.apply {
            contentDescription = tr("نشان دادن پرونده‌های یک ماه", "Show the files of one month")
        })
    }

    private fun pickMonth(months: Map<Int, Int>) {
        fun choose(key: Int?) {
            month = key
            Monitoring.event("library_month", mapOf("all" to (key == null), "months" to months.size))
            drawChips()
            find()
        }
        MirzaSheet.show(context, tr("پرونده‌های کدام ماه؟", "Files of which month?"),
            listOf(SheetItem(if (month == null) Icon.CHECK else Icon.CALENDAR, tr("همه‌ی زمان‌ها", "Any time")) { choose(null) }) + months.map { (key, count) ->
                val files = Dates.persianDigits(count.toString())
                SheetItem(if (month == key) Icon.CHECK else Icon.CALENDAR, Dates.monthLabel(key, jalali) + Dates.SEPARATOR + tr("$files پرونده", "$files files")) { choose(key) }
            })
    }

    private fun searchBox() = EditText(context).apply {
        hint = tr("جست‌وجو در عنوان و متن", "Search titles and texts")
        styleOutlined()
        isSingleLine = true
        startIcon(Icon.SEARCH, MirzaTokens.textSecondary)
        // Room for the ✕ at the end; Latin words start beside the icon too, not under the ✕.
        layoutDirection = appLayoutDirection
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        setPaddingRelative(context.dp(MirzaTokens.Size.INPUT_PAD_H), paddingTop, context.dp(44), paddingBottom)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                clearSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                // Every letter would be a search of its own: wait for a short pause. Emptied, the list is back at once.
                searchId++
                main.removeCallbacksAndMessages(null)
                if (query.isBlank()) find() else main.postDelayed({ find() }, TYPING_PAUSE_MS)
            }
        })
    }

    private companion object {
        /** Rows put on the page at a time; a library of years is never drawn in one go. */
        const val CHUNK = 60
        /** Only the first results say where the words are: nobody reads that far down, and each costs a read. */
        const val AROUND_ROWS = 100
        const val TYPING_PAUSE_MS = 200L
        const val REPORT_AFTER_MS = 1_500L
        const val REPORT = "report"
    }
}

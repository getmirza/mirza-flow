package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import app.getmirza.library.AskActivity
import app.getmirza.library.DownloadResult
import app.getmirza.library.LibraryApi
import app.getmirza.library.LibraryDirectory
import app.getmirza.library.LibraryFileActivity
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors

/**
 * The app's main screen: two pages (the library is the first, then settings) and the bottom menu with the record button.
 * The keyboard and the bubble left Qalam (owner, 24 Nov); who had them sees a notice ([KeyboardMove]).
 *
 * This class only wires things together. Each page draws itself (FilesScreen with the bars of LibraryTop,
 * AccountScreen); recordings are started by RecordStarter and live in RecorderService; files come from
 * FileRepository. What is left here: which page is showing, handing each page its data, and what Android
 * sends to the app (sign-in coming back, a shared file, a permission answer).
 */
class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-main") }
    /** Reads the list from the phone itself, on its own queue: it never waits behind a call to the server on [io]. */
    private val lists = Executors.newSingleThreadExecutor { Thread(it, "mirza-lists") }
    /** Only [lists] touches it: the rows of this screen were put up once. */
    private var listed = false
    private var appliedDark = false
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var files: FileRepository
    private lateinit var starter: RecordStarter

    private lateinit var dock: CaptureDock
    private lateinit var top: LibraryTop
    private lateinit var filesPage: FilesScreen
    private lateinit var accountPage: AccountScreen
    /** «پشتیبان بدون اینترنت» offered on the library page, once, after the first online text. */
    private lateinit var backupOffer: BackupCard
    private var signInView: View? = null
    /** The first-run steps while they are on screen. */
    private var onboarding: OnboardingScreen? = null
    private val pages = HashMap<Page, View>()
    private var page = Page.FILES

    private var recordings = emptyList<FileEntry>()
    private var sources = emptyList<FileEntry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        files = FileRepository(this, api)
        starter = RecordStarter(this)
        // Before the first run can end below: who sees the keyboard's moved notice is fixed from the first run as it
        // was when this version started.
        KeyboardMove.showNotice(this, prefs)

        setContentView(buildScreen())
        page = savedInstanceState?.getString(KEY_PAGE)?.let { runCatching { Page.valueOf(it) }.getOrNull() } ?: Page.FILES
        show(page)
        RecorderHub.addListener(recorderListener)
        LibraryTranscriber.get(this).addListener(textsListener)
        Sources.get(this).addListener(textsListener)
        handle(intent)
        checkForUpdate()
        // Not when the app opened with a shared file: its own message must stay on screen.
        if (savedInstanceState == null && onboarding == null && intent?.action == Intent.ACTION_MAIN) starter.hintHold()
    }

    private fun buildScreen(): View {
        top = LibraryTop(this, topActions)
        backupOffer = BackupCard(this, prefs, api, library = true).also { top.addCard(it.view) }
        filesPage = FilesScreen(this, onOpen = { openFile(it) }, onHold = { fileMenu(it) }, onAdd = { addSheet() }, onGetText = { getText(it) }, library = Library.active(prefs), onOlder = { olderRecordings(it) },
            onNewLibrary = { newLibrary() },
            onAsk = { question, libraryId, name -> openAsk("search", question, libraryId, name) },
            onAccount = { show(Page.ACCOUNT) },
            onHistory = { startActivity(AskActivity.intent(this)) },
            signedIn = { api.auth.isSignedIn },
            onPickFile = { Monitoring.event("empty_library_tap", mapOf("way" to "file")); pickFile() },
            onLink = { Monitoring.event("empty_library_tap", mapOf("way" to "link")); askLink() },
            waiting = { api.auth.isSignedIn && prefs.librarySync },
            bars = top.view,
            swipes = { swipes(it) },
            onDownloadAll = { confirmDownloadAll(it) })
        accountPage = AccountScreen(this, prefs, api, accountActions)
        pages[Page.FILES] = filesPage.view
        pages[Page.ACCOUNT] = accountPage.view
        dock = CaptureDock(this, onRecordTap = { starter.tap() }, onRecordHold = { starter.hold() }, onScan = { startScan("dock") })

        val content = FrameLayout(this)
        pages.values.forEach { content.addView(it, FrameLayout.LayoutParams(MATCH, MATCH)) }
        val root = FrameLayout(this).apply {
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            // The library scrolls under the record and scan buttons.
            addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
            addView(dock, FrameLayout.LayoutParams(MATCH, WRAP, android.view.Gravity.BOTTOM))
        }
        if (!prefs.onboardingCompleted) {
            // The first run: one page (owner, 27 Dec). No keyboard step: it left Qalam (owner, 24 Nov).
            val firstRun = OnboardingScreen(
                this, prefs, api,
                onSignedIn = { afterSignIn(null) },
                askMicrophone = { requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_DICTATION_MIC) },
                onDone = { finishSignInPage() },
                keyboardStep = false,
                onePage = true,
            )
            // A run restored past its last step (an older version stopped at the keyboard) ends inside the constructor.
            if (!prefs.onboardingCompleted) {
                onboarding = firstRun
                signInView = firstRun.view
                root.addView(signInView, FrameLayout.LayoutParams(MATCH, MATCH))
            }
        }
        // System bars and the on-screen keyboard: pad the screen so nothing hides under them; hide the buttons while typing.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            showDock()
            WindowInsetsCompat.CONSUMED
        }
        return root
    }

    private var typing = false

    private fun showDock() {
        dock.visibility = if (typing || page != Page.FILES) View.GONE else View.VISIBLE
    }

    // ---- Pages ---------------------------------------------------------------------------------------

    private fun show(target: Page) {
        page = target
        pages.forEach { (p, v) -> v.visibility = if (p == target) View.VISIBLE else View.GONE }
        showDock()
        updateBack()
        if (signInView == null) Monitoring.screen(target.screen)
        currentFocus?.let { getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0) }
        when (target) {
            Page.FILES -> { filesPage.showAccount(); loadFiles() }
            Page.ACCOUNT -> accountPage.refresh {}
        }
    }

    /** Reloads the lists in the background; the pages redraw after each part arrives. */
    private fun loadFiles() {
        refreshOlderCard()
        LibrarySyncing.kick(this)
        val jalali = prefs.usesJalali()
        loadLibraries()
        lists.execute {
            // Just opened: the rows go up first; reading every text (for search) takes longer and comes after.
            if (!listed) readFiles(jalali, withText = false)
            listed = true
            readFiles(jalali, withText = true)
        }
        // Texts the app lost (a reinstall) come back from the account by themselves; the lists redraw when they do.
        TextRecovery.runInBackground(this) { outcome ->
            if ((outcome?.recovered ?: 0) > 0) main.post { if (!isDestroyed) loadFiles() }
        }
    }

    /** The chips above the list: the kept libraries at once, the account's own list when it answers. */
    private fun loadLibraries() {
        val directory = LibraryDirectory(this)
        filesPage.showLibraries(directory.cached())
        if (!api.auth.isSignedIn) return
        io.execute {
            val fresh = runCatching { directory.refresh(api) }.getOrDefault(emptyList())
            main.post { if (!isDestroyed && fresh.isNotEmpty()) filesPage.showLibraries(fresh) }
        }
    }

    /** «+ تازه»: asks for a name and makes the library in the account. */
    private fun newLibrary() {
        if (!api.auth.isSignedIn) return signIn()
        MirzaDialog.askText(this, tr("کتابخانه‌ی تازه", "New library"), "", tr("ساخت", "Create"), message = tr("مثلاً «جلسات کاری»", "For example “Work meetings”")) { name ->
            io.execute {
                val made = LibraryApi(api).create(name)
                if (made != null) LibraryDirectory(this).add(made)
                main.post {
                    if (isDestroyed) return@post
                    if (made == null) Snack.show(this, tr("کتابخانه ساخته نشد؛ اتصال و نام را بررسی کنید.", "The library could not be made; check the connection and the name."), long = true)
                    else {
                        Snack.show(this, tr("کتابخانه‌ی «${made.name}» ساخته شد.", "Library “${made.name}” was made."))
                        loadLibraries()
                        // The second one: show where one moves between them.
                        if (LibraryDirectory(this).cached().size == 2) filesPage.openLibraries()
                    }
                }
            }
        }
    }

    private fun showFiles() {
        val jalali = prefs.usesJalali()
        val all = FileEntries.newestFirst(recordings + sources)
        top.showSummary(LibrarySummary.line(all, api.auth.isSignedIn, prefs.librarySync))
        filesPage.show(all, jalali)
    }

    /** «از قلم بپرس» under the search bar: a new conversation that starts with what was typed. */
    private fun openAsk(from: String, question: String, libraryId: String?, libraryName: String?) {
        Monitoring.event("ask_entry", mapOf("from" to from))
        if (!api.auth.isSignedIn) {
            Snack.show(this, tr("برای پرسیدن از کتابخانه وارد حساب میرزا شوید.", "Sign in to Mirza to ask your library."))
            return signIn()
        }
        startActivity(AskActivity.intent(this, question, libraryId, libraryName))
    }

    private fun openFile(entry: FileEntry) {
        Monitoring.event("file_open", mapOf("kind" to entry.kind.name.lowercase()))
        // Recordings, links, documents and entries only in the account all open on the library's file page.
        AppLibraryHost.key(entry)?.let { startActivity(LibraryFileActivity.intent(this, it)); return }
        entry.recording?.let { item ->
            startActivity(Intent(this, RecordingReviewActivity::class.java).putExtra(RecordingReviewActivity.EXTRA_ID, item.id))
            return
        }
        entry.source?.let { startActivity(SourceActivity.intent(this, it.id)); return }
        entry.remote?.let { openRemote(entry, it); return }
        val text = entry.dictation?.text ?: return
        // A dictation's own page comes with the file page (step 5); until then its text with a copy button.
        MirzaDialog.show(this, entry.title, text, listOf(
            DialogButton(tr("بستن", "Close")),
            DialogButton(tr("کپی", "Copy"), DialogButton.Style.PRIMARY) {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(tr("میرزا", "Mirza"), text))
                Snack.show(this, tr("کپی شد", "Copied"))
            },
        ))
    }

    /**
     * An entry that is only in the account: its text is read from the server (or from the copy kept here) and shown.
     * Reading it makes nothing again and costs nothing.
     */
    private fun openRemote(entry: FileEntry, row: SyncRow) {
        io.execute {
            val result = RemoteTexts(this, api).read(row)
            main.post {
                if (isDestroyed) return@post
                val found = (result as? RemoteTexts.Result.Found)?.text
                val message = found ?: when (result) {
                    RemoteTexts.Result.Unreachable -> tr("الان نمی‌شود متن را از حساب گرفت؛ اتصال را بررسی کنید و دوباره باز کنید.", "Can't reach the account now; check the connection and open it again.")
                    else -> tr("برای این مورد هنوز متنی ساخته نشده یا فایلش روی گوشی نیست.", "This one has no text yet, and its file isn't on this phone.")
                }
                MirzaDialog.show(this, entry.title, message, listOfNotNull(
                    DialogButton(tr("بستن", "Close")),
                    found?.let { text ->
                        DialogButton(tr("کپی", "Copy"), DialogButton.Style.PRIMARY) {
                            getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(tr("میرزا", "Mirza"), text))
                            Snack.show(this, tr("کپی شد", "Copied"))
                        }
                    },
                ))
            }
        }
    }

    /** Takes an entry that is only in the account out of the library. The account is told; no file is deleted anywhere. */
    private fun confirmRemoveRemote(row: SyncRow) {
        MirzaDialog.show(this, tr("از کتابخانه برداشته شود؟", "Remove from the library?"),
            tr("فقط از فهرست کتابخانه برداشته می‌شود. هیچ فایلی پاک نمی‌شود.", "It only leaves the library list. No file is deleted."), listOf(
                DialogButton(tr("نه", "No")),
                DialogButton(tr("برداشتن", "Remove"), DialogButton.Style.DANGER) {
                    io.execute { LibraryDb.get(this).tombstoneRow(row.uid); LibrarySyncing.kick(this); main.post { if (!isDestroyed) loadFiles() } }
                },
            ))
    }

    /** «دانلود روی گوشی» on a row: the entry's text and title become a file of this phone ([RemoteDownloads]). */
    private fun downloadRemote(row: SyncRow) {
        if (!api.auth.isSignedIn) return signIn()
        Snack.show(this, tr("در حال دانلود متن روی گوشی…", "Downloading the text to the phone…"))
        io.execute {
            val result = runCatching { RemoteDownloads.get(this).download(row.uid, api) }.getOrDefault(DownloadResult.Failed)
            Monitoring.event("remote_download", mapOf("from" to "row", "result" to result::class.java.simpleName))
            main.post {
                if (isDestroyed) return@post
                Snack.show(this, when (result) {
                    is DownloadResult.Done -> tr("روی گوشی ذخیره شد: متن و عنوان.", "Saved on the phone: the text and the title.") +
                        if (result.fromCopy) " " + tr("حساب در دسترس نبود؛ آخرین متنی که روی گوشی بود ذخیره شد.", "Your account couldn't be reached; the text last read on this phone was saved.") else ""
                    DownloadResult.NoText -> tr("متن این پرونده هنوز آماده نیست؛ چیزی برای دانلود نیست.", "This file's text is not ready yet; there is nothing to download.")
                    DownloadResult.SignedOut -> tr("برای دانلود وارد حساب شوید.", "Sign in to download.")
                    DownloadResult.Unreachable -> tr("دانلود نشد؛ اتصال را بررسی کنید و دوباره بزنید.", "Not downloaded; check the connection and tap again.")
                    DownloadResult.Failed -> tr("روی گوشی ذخیره نشد؛ دوباره بزنید.", "It could not be saved on the phone; tap again.")
                }, long = (result as? DownloadResult.Done)?.fromCopy != false)
                loadFiles()
            }
        }
    }

    /** «دانلود همه‌ی فایل‌های فقط روی سرور»: says what comes (only the text and the title), then runs in the background. */
    private fun confirmDownloadAll(count: Int) {
        if (!api.auth.isSignedIn) return signIn()
        val n = Dates.persianDigits(count.toString())
        MirzaDialog.show(this, tr("دانلود همه‌ی فایل‌های فقط روی سرور", "Download all files that are only on the server"),
            tr("$n فایل؛ فقط متن و عنوان. صدا یا عکس اصلی در حساب می‌ماند و چیزی از حساب پاک نمی‌شود. فایلی که متنش هنوز آماده نیست رد می‌شود.", "$count files; only the text and the title. The original audio or picture stays in your account and nothing is deleted there. A file whose text is not ready yet is skipped."), listOf(
                DialogButton(tr("لغو", "Cancel")),
                DialogButton(tr("دانلود", "Download"), DialogButton.Style.PRIMARY) {
                    val started = RemoteDownloads.get(this).downloadAll(api) { result ->
                        main.post {
                            if (isDestroyed) return@post
                            val done = Dates.persianDigits(result.done.toString())
                            val total = Dates.persianDigits(result.total.toString())
                            val failed = Dates.persianDigits(result.failed.toString())
                            val why = when (result.stop) {
                                RemoteDownload.Stop.SIGNED_OUT -> tr("برای ادامه وارد حساب شوید.", "Sign in to go on.")
                                RemoteDownload.Stop.UNREACHABLE -> tr("حساب در دسترس نبود؛ برای ادامه دوباره بزنید.", "Your account couldn't be reached; tap again to go on.")
                                RemoteDownload.Stop.NOT_SAVED -> tr("فایل‌ها روی گوشی ذخیره نشدند؛ فضای گوشی را بررسی کنید و دوباره بزنید.", "The files could not be saved on the phone; check its free space and tap again.")
                                null -> if (result.failed > 0) tr("$failed فایل دانلود نشد؛ برای آن‌ها دوباره بزنید.", "${result.failed} could not be downloaded; tap again for them.") else ""
                            }
                            Snack.show(this, listOf(tr("$done از $total دانلود شد.", "${result.done} of ${result.total} downloaded."), why).filter { it.isNotEmpty() }.joinToString(" "), long = true)
                            loadFiles()
                        }
                    }
                    Snack.show(this, if (started) tr("دانلود شروع شد؛ فایل‌ها یکی‌یکی «روی گوشی» می‌شوند.", "The download started; the files turn «On phone» one by one.") else tr("دانلود در حال انجام است.", "The download is already running."))
                },
            ))
    }

    /**
     * «گرفتن متن» or «دوباره» pressed on a row of the library: the text is asked for right there, without opening
     * the file. The tap is the user's yes to spending credit, as on the file page.
     */
    private fun getText(entry: FileEntry) {
        // Without an account a recording's text can still be written on the phone, when the speech model is there.
        val onPhone = entry.recording?.let { val texts = LibraryTranscriber.get(this); !texts.job(it).done && texts.phoneReady() } == true
        if (!api.auth.isSignedIn && !onPhone) return signIn()
        entry.recording?.let { item ->
            // A text made before but unreadable now comes back from the account, at no cost; it is not made again.
            if (LibraryTranscriber.get(this).job(item).done) {
                Monitoring.event("text_asked", mapOf("from" to "row", "lost" to true))
                restoreText(item)
                return
            }
            if (LibraryTranscriber.get(this).isLookedFor(item.id)) return Snack.show(this, tr("در حساب شما دنبال متن این ضبط می‌گردیم…", "Looking for this recording's text in your account…"))
            LibraryTranscriber.get(this).start(item)
            Monitoring.event("text_asked", mapOf("from" to "row", "retry" to (entry.status == FileStatus.FAILED)))
            Snack.show(this, tr("متن در راه است؛ خودش می‌آید.", "The text is on its way; it will come by itself."))
        }
        entry.source?.let { src ->
            Sources.get(this).start(src.id)
            Monitoring.event("text_asked", mapOf("from" to "row", "kind" to "source"))
            Snack.show(this, tr("دوباره خوانده می‌شود.", "Reading it again."))
        }
        loadFiles()
    }

    /** «ضبط‌های قبلی» answered: ask to read audio files, or put the card away. */
    private fun olderRecordings(find: Boolean) {
        Monitoring.event("older_recordings", mapOf("find" to find))
        if (find) requestPermissions(arrayOf(RecordingLibrary.READ_AUDIO), REQ_OLDER_RECORDINGS)
        else { prefs.olderRecordingsCardClosed = true; refreshOlderCard() }
    }

    /** The card is for someone who comes back to an account; a new user gets one quiet line in the empty library. */
    private fun refreshOlderCard() = filesPage.showOlder(!RecordingLibrary.canSeeOlder(this) && !prefs.olderRecordingsCardClosed)

    /** Brings a lost text back from the account; when the account does not have it, the row offers to make it again. */
    private fun restoreText(item: LibraryItem) {
        Snack.show(this, tr("در حال برگرداندن متن از حساب شما…", "Bringing the text back from your account…"))
        TextRecovery.runInBackground(this, force = true) { outcome ->
            val back = RecordingTexts.get(this).read(item) is RecordingTexts.Result.Found
            // Only an answer from the account may send the recording back to «گرفتن متن» (which costs credit).
            val notThere = !back && outcome != null
            if (notThere) LibraryTranscriber.get(this).forgetLostText(item)
            main.post {
                if (isDestroyed) return@post
                Snack.show(this, when {
                    back -> tr("متن برگشت.", "The text is back.")
                    notThere -> tr("این متن در حساب شما پیدا نشد. با «گرفتن متن» دوباره ساخته می‌شود.", "This text was not found in your account. «Get text» makes it again.")
                    else -> tr("حساب شما در دسترس نبود. کمی بعد دوباره امتحان کنید.", "Your account couldn't be reached. Try again a little later.")
                }, long = !back)
                loadFiles()
            }
        }
    }

    private val recordingActions by lazy { RecordingActions(this, io) }

    /** Swipe on a row: left deletes (after asking), right shares; the same actions as the held menu. */
    private fun swipes(entry: FileEntry): Pair<(() -> Unit)?, (() -> Unit)?> {
        fun swiped(side: String, run: () -> Unit): () -> Unit = { Monitoring.event("file_swipe", mapOf("side" to side)); run() }
        entry.recording?.let { item ->
            return swiped("delete") { recordingActions.confirmDelete(item) { loadFiles(); Snack.show(this, tr("حذف شد", "Deleted")) } } to
                swiped("share") { recordingActions.share(item) }
        }
        entry.remote?.let { row -> return swiped("delete") { confirmRemoveRemote(row) } to null }
        entry.source?.let { source -> return swiped("delete") { confirmDeleteSource(source) } to swiped("share") { shareSource(source) } }
        val text = entry.dictation?.text ?: return null to null
        return null to swiped("share") { shareDictation(text) }
    }

    private fun shareSource(source: SourceItem) {
        io.execute {
            val body = source.mdUri?.let { TextFiles.read(this, Uri.parse(it)) }?.let(TranscriptDoc::body).orEmpty()
            main.post {
                if (isDestroyed) return@post
                val text = body.ifBlank { source.url.orEmpty() }
                val originals = OriginalFile.sourceItems(this, source)
                if (text.isBlank() && originals.isEmpty()) Snack.show(this, tr("هنوز چیزی برای اشتراک نیست", "Nothing to share yet"))
                else TextExport(this).sheet(source.title, text, originals)
            }
        }
    }

    private fun shareDictation(text: String) =
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), tr("اشتراک", "Share")))

    /** The menu of a held row: what can be done to a file without opening it. */
    private fun fileMenu(entry: FileEntry) {
        Monitoring.event("file_menu", mapOf("kind" to entry.kind.name.lowercase()))
        entry.recording?.let { item ->
            MirzaSheet.show(this, entry.title, listOf(
                SheetItem(Icon.AUDIO_FILE, tr("باز کردن", "Open")) { openFile(entry) },
                SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) { recordingActions.askRename(item) { loadFiles() } },
                SheetItem(Icon.MOVE, tr("انتقال به پوشه‌ی دیگر", "Move to another folder")) { recordingActions.askMove(item) { loadFiles() } },
                SheetItem(Icon.SHARE, tr("اشتراک", "Share")) { recordingActions.share(item) },
                SheetItem(Icon.TRASH, tr("حذف", "Delete"), danger = true) {
                    recordingActions.confirmDelete(item) { loadFiles(); Snack.show(this, tr("حذف شد", "Deleted")) }
                },
            ))
            return
        }
        entry.remote?.let { row ->
            MirzaSheet.show(this, entry.title, listOf(
                SheetItem(Icon.TEXT, tr("باز کردن", "Open")) { openFile(entry) },
                SheetItem(Icon.DOWNLOAD, tr("دانلود روی گوشی", "Download to phone"), tr("فقط متن و عنوان", "Only the text and the title")) { downloadRemote(row) },
                SheetItem(Icon.TRASH, tr("برداشتن از کتابخانه", "Remove from library"), danger = true) { confirmRemoveRemote(row) },
            ))
            return
        }
        entry.source?.let { source ->
            val items = ArrayList<SheetItem>()
            items += SheetItem(Icon.TEXT, tr("باز کردن", "Open")) { openFile(entry) }
            items += SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) {
                MirzaDialog.askText(this, tr("تغییر نام", "Rename"), source.title, tr("ذخیره", "Save")) { name -> io.execute { Sources.get(this).rename(source.id, name) } }
            }
            items += SheetItem(Icon.SHARE, tr("اشتراک", "Share")) { shareSource(source) }
            source.url?.let { link -> items += SheetItem(Icon.LINK_OUT, tr("باز کردن لینک", "Open link")) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } } }
            if (source.error != null) items += SheetItem(Icon.REFRESH, tr("دوباره امتحان کنید", "Try again")) { io.execute { Sources.get(this).start(source.id) } }
            items += SheetItem(Icon.TRASH, tr("حذف", "Delete"), danger = true) { confirmDeleteSource(source) }
            MirzaSheet.show(this, entry.title, items)
            return
        }
        val text = entry.dictation?.text ?: return
        MirzaSheet.show(this, entry.title, listOf(
            SheetItem(Icon.COPY, tr("کپی", "Copy")) {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(tr("میرزا", "Mirza"), text))
                Snack.show(this, tr("کپی شد", "Copied"))
            },
            SheetItem(Icon.SHARE, tr("اشتراک", "Share")) { shareDictation(text) },
        ))
    }

    private fun confirmDeleteSource(source: SourceItem) {
        MirzaDialog.show(this, tr("حذف؟", "Delete?"), tr("«${source.title}» با متن و خروجی‌هایش از گوشی پاک می‌شود.", "“${source.title}” and its text and outputs will be removed from the phone."), listOf(
            DialogButton(tr("لغو", "Cancel")),
            DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
                io.execute {
                    runCatching { Sources.get(this).delete(source.id) }
                    main.post { if (!isDestroyed) { loadFiles(); Snack.show(this, tr("حذف شد", "Deleted")) } }
                }
            },
        ))
    }

    // ---- Adding a link or a file (plan §5.5) -------------------------------------------------------------

    /** «+ افزودن»: paste a link, or pick a file from the phone. */
    private fun addSheet() {
        Monitoring.event("add_sheet", emptyMap())
        MirzaSheet.show(this, tr("افزودن", "Add"), listOf(
            SheetItem(Icon.SCAN, tr("اسکن سند", "Scan a document"), tr("برگه، رسید، کتاب یا کارت را با دوربین بگیرید", "Capture a page, receipt, book or card with the camera")) { startScan("add_sheet") },
            SheetItem(Icon.GLOBE, tr("چسباندن لینک", "Paste a link"), tr("یوتیوب، توییت، اینستاگرام، تلگرام، صفحه‌ی وب", "YouTube, a tweet, Instagram, Telegram, a web page")) { askLink() },
            SheetItem(Icon.TEXT, tr("فایل از گوشی", "File from phone"), tr("عکس، PDF، Word، متن یا صدا", "Photo, PDF, Word, text or audio")) { pickFile() },
        ), subtitle = tr("متن، عنوان و خلاصه‌اش خودش می‌آید. خواندن لینک و سند از اعتبارتان کم می‌کند.", "Its text, title and summary come by themselves. Reading links and documents uses your credit."))
    }

    /** «اسکن سند» (plan §5.12): the camera with the live page box. */
    private fun startScan(from: String) {
        Monitoring.event("scan_open", mapOf("from" to from))
        startActivity(Intent(this, ScanActivity::class.java))
    }

    private fun askLink() {
        // A link already copied is offered, so pasting is one tap.
        val clip = runCatching { getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
        val copied = SourceLinks.firstUrl(clip).orEmpty()
        MirzaDialog.askText(this, tr("چسباندن لینک", "Paste a link"), copied, tr("افزودن", "Add"), leftToRight = true) { text -> addLink(text) }
    }

    private fun addLink(text: String) {
        val item = Sources.get(this).addLink(text) ?: return Snack.show(this, tr("لینکی پیدا نشد؛ نشانی باید با https:// شروع شود.", "No link found; the address must start with https://."), long = true)
        if (!api.auth.isSignedIn) Snack.show(this, tr("برای خواندن لینک وارد حساب میرزا شوید؛ لینک نگه داشته شد.", "Sign in to Mirza to read the link; the link has been kept."), long = true)
        else Snack.show(this, tr("«${item.title}» اضافه شد؛ متنش خودش می‌آید.", "“${item.title}” added; its text will come by itself."))
        show(Page.FILES)
        loadFiles()
    }

    private fun pickFile() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, PICKABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { startActivityForResult(pick, REQ_PICK_FILE) }.onFailure { Snack.show(this, tr("انتخاب فایل باز نشد", "The file picker didn't open")) }
    }

    /** Files picked or shared: audio and video join the recordings, the rest become sources. */
    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun addFiles(uris: List<Uri>, typeHint: String? = null) {
        if (uris.isEmpty()) return
        // By the file's own type, else the share's type, else its name (some apps report no type for a voice file).
        val (audio, other) = uris.partition { uri ->
            isAudioOrVideo(contentResolver.getType(uri)) || isAudioOrVideo(typeHint) || AUDIO_NAME.containsMatchIn(displayName(uri))
        }
        if (audio.isNotEmpty()) keepShared(audio)
        if (other.isEmpty()) return
        Snack.show(this, tr("فایل به میرزا اضافه می‌شود…", "Adding the file to Mirza…"))
        io.execute {
            var failed = 0
            var tooLarge = 0
            other.forEach { uri ->
                runCatching { Sources.get(this).addFile(uri, typeHint?.takeUnless { it.endsWith("/*") }) }.onFailure { e ->
                    if (e is Sources.TooLarge) tooLarge++ else { failed++; Report.problem("source_add_failed", e.message ?: e::class.java.simpleName, e) }
                }
            }
            main.post {
                if (isDestroyed) return@post
                if (tooLarge > 0) Snack.show(this, tr("فایل بزرگ‌تر از ۵۰ مگابایت است و اضافه نشد.", "The file is larger than 50 MB and wasn't added."), long = true)
                else if (failed > 0) Snack.show(this, tr("${Dates.persianDigits(failed.toString())} فایل خوانده نشد", "${Dates.persianDigits(failed.toString())} file(s) couldn't be read"), long = true)
                else if (!api.auth.isSignedIn && !OcrModel.isReady(this)) Snack.show(this, tr("برای خواندن فایل وارد حساب میرزا شوید؛ فایل نگه داشته شد.", "Sign in to Mirza to read the file; the file has been kept."), long = true)
                show(Page.FILES)
                loadFiles()
            }
        }
    }

    private val topActions = object : LibraryTop.Actions {
        override fun openRecording() = starter.tap()
        override fun stopRecording() {
            openWhenSaved = true
            savedJoins = RecorderHub.state.edit != null
            RecorderService.stop(this@MainActivity)
        }
        override fun signIn() = this@MainActivity.signIn()
        override fun openKeyboardApp() = KeyboardMove.open(this@MainActivity)
        override fun update() = updater.updateNow()
        override fun installUpdate() = updater.installNow()
        override fun cancelUpdate() = updater.cancelDownload()
        override fun closeMovedNotice() {
            KeyboardMove.close(this@MainActivity)
            refreshMovedNotice()
        }
    }

    private val accountActions = object : AccountScreen.Actions {
        override fun signedIn() = afterSignIn(null)
        override fun signedOut() {
            updater.accountChanged()
            showFiles()
            filesPage.showAccount()
        }
        override fun redraw() = recreate()
        override fun back() = show(Page.FILES)
        override fun checkUpdate(done: () -> Unit) = updater.check(manual = true, onDone = done)
        override fun update() = updater.updateNow()
        override fun installUpdate() = updater.installNow()
        override fun cancelUpdate() = updater.cancelDownload()
    }

    private fun refreshMovedNotice() = top.showMovedNotice(KeyboardMove.showNotice(this, prefs))

    // ---- The recording in progress (every page shows it through the menu; the library page also with a bar) ----------

    /** The recorder reports many times a second; the screen redraws at most every [RECORDER_FRAME_MS]. */
    private var recorderRedrawPending = false
    private var lastPhase = RecorderHub.state.phase
    private val recorderListener: (RecorderHub.State) -> Unit = {
        if (!recorderRedrawPending) {
            recorderRedrawPending = true
            main.postDelayed({ recorderRedrawPending = false; showRecorder() }, RECORDER_FRAME_MS)
        }
    }

    private fun showRecorder() {
        if (isDestroyed) return
        val state = RecorderHub.state
        dock.showRecorder(state)
        top.showRecorder(state)
        // A recording just ended or started: the lists change (the new file appears, or the running one leaves them).
        if ((state.phase == RecorderHub.Phase.IDLE) != (lastPhase == RecorderHub.Phase.IDLE)) loadFiles()
        // Ended from the library's recording bar: open the new file, the same as ending on the recording page.
        if (openWhenSaved && state.phase == RecorderHub.Phase.IDLE && state.lastSaved != null) {
            openWhenSaved = false
            // A clip for an earlier recording goes back to that recording's editor.
            startActivity(if (savedJoins) Intent(this, RecordingReviewActivity::class.java).putExtra(RecordingReviewActivity.EXTRA_ID, state.lastSaved.id)
                else AppLibraryHost.recordingPage(this, state.lastSaved.id, "recorded"))
        }
        lastPhase = state.phase
    }

    /** Set when the user ended the recording from the recording bar; cleared once the saved file is opened. */
    private var openWhenSaved = false
    private var savedJoins = false

    /** A text changed (percent, ready, title): the recordings are read again, at most once a second. */
    private var recordingsReloadPending = false
    private val textsListener: () -> Unit = {
        main.post {
            if (!recordingsReloadPending) {
                recordingsReloadPending = true
                main.postDelayed({
                    recordingsReloadPending = false
                    if (!isDestroyed && page != Page.ACCOUNT) loadRecordings()
                }, 1_000)
            }
        }
    }

    private fun loadRecordings() {
        val jalali = prefs.usesJalali()
        lists.execute { readFiles(jalali, withText = true) }
    }

    /** On [lists]. */
    private fun readFiles(jalali: Boolean, withText: Boolean) {
        val found = runCatching { files.recordings(jalali, withText) }.getOrDefault(emptyList())
        val added = runCatching { files.sources(withText) + files.remoteOnly() }.getOrDefault(emptyList())
        main.post { if (!isDestroyed) { recordings = found; sources = added; showFiles() } }
    }

    // ---- What Android sends ----------------------------------------------------------------------------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        when {
            SignIn.isCallback(intent.data) -> {
                val uri = intent.data!!
                intent.data = null // a rebuilt screen must not use the same code twice
                SignIn.finish(uri, prefs, api, { io.execute(it) }) { error -> main.post { afterSignIn(error) } }
            }
            SignIn.isTelegramReturn(intent.data) -> {
                val uri = intent.data!!
                intent.data = null
                SignIn.finishTelegram(uri, prefs, api, { io.execute(it) }) { error -> main.post { afterSignIn(error) } }
            }
            intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE -> {
                val uris = SharedAudio.uris(intent)
                // Formatted text arrives as a CharSequence, not a String.
                val sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                val sharedType = intent.type
                intent.action = null
                // A shared link (from YouTube, Telegram, a browser…) comes as text; files come as streams.
                when {
                    // Audio and video shares keep the path they always had, whatever type each file reports.
                    uris.isNotEmpty() && isAudioOrVideo(sharedType) -> keepShared(uris)
                    uris.isNotEmpty() -> addFiles(uris, sharedType)
                    sharedText != null -> addLink(sharedText)
                }
            }
        }
    }

    /** The sign-in card, or the first screen's panel, starts here; when the account is signed in, [afterSignIn] goes on. */
    private fun signIn() = SignIn.start(this, api) { afterSignIn(null) }

    private fun afterSignIn(error: String?) {
        if (isDestroyed) return
        if (error != null) return Snack.show(this, error, long = true)
        // During the first run the next step is trying dictation; otherwise the sign-in page simply closes.
        onboarding?.signedIn() ?: run {
            finishSignInPage()
            Snack.show(this, tr("وارد شدید", "You're signed in"))
        }
        // Signed in through the browser from a file's page: that page is gone, so its text starts and it opens again.
        AppLibraryHost.continueAsked(this) { SignedInTasks.run(this) }
        accountPage.refresh { filesPage.showAccount() }
        loadFiles()
    }

    private fun finishSignInPage() {
        prefs.onboardingCompleted = true
        signInView?.let { (it.parent as? FrameLayout)?.removeView(it) }
        signInView = null
        onboarding?.destroy()
        onboarding = null
        updateBack()
        Monitoring.event("onboarding_done", mapOf("signed_in" to api.auth.isSignedIn))
        Monitoring.screen(page.screen)
    }

    /** A shared audio file is kept on the phone first; one file opens at once, several show in Files. */
    private fun keepShared(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (!Recorder.isSupported) return Snack.show(this, tr("نگه داشتن فایل صوتی به اندروید ۱۰ یا بالاتر نیاز دارد", "Keeping audio files needs Android 10 or later"), long = true)
        Snack.show(this, tr("فایل به میرزا اضافه می‌شود…", "Adding the file to Mirza…"))
        io.execute {
            val (kept, failed) = SharedAudio.keep(this, uris)
            main.post {
                if (isDestroyed) return@post
                if (failed > 0) Snack.show(this, if (kept.isEmpty()) tr("این فایل خوانده نشد؛ فقط فایل صوتی پشتیبانی می‌شود", "This file couldn't be read; only audio files are supported") else tr("${Dates.persianDigits(failed.toString())} فایل خوانده نشد", "${Dates.persianDigits(failed.toString())} file(s) couldn't be read"), long = true)
                when (kept.size) {
                    0 -> Unit
                    1 -> startActivity(AppLibraryHost.recordingPage(this, kept[0].id, "shared"))
                    else -> show(Page.FILES)
                }
                loadFiles()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        starter.onPermissionResult(requestCode, permissions, grantResults)
        OwnVoiceRow.onMicAnswer(this, requestCode)
        if (requestCode == REQ_DICTATION_MIC) onboarding?.refresh()
        if (requestCode == REQ_DICTATION_MIC) MicPermission.afterResult(this)
        if (requestCode == REQ_OLDER_RECORDINGS) {
            val granted = RecordingLibrary.canSeeOlder(this)
            Monitoring.event("older_recordings_permission", mapOf("granted" to granted))
            refreshOlderCard()
            if (granted) {
                loadFiles()
                TextRecovery.runInBackground(this, force = true) { main.post { if (!isDestroyed) loadFiles() } }
            }
        }
    }

    @Deprecated("Activity-based result API; this screen is a plain Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (recordingActions.onActivityResult(requestCode, resultCode)) return
        if (accountPage.onActivityResult(requestCode, resultCode, data)) return
        starter.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null) {
            val picked = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
            addFiles(picked)
        }
    }

    // ---- Lifecycle ---------------------------------------------------------------------------------------

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) onboarding?.refresh()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) onboarding?.stopped()
    }

    override fun onResume() {
        super.onResume()
        if (Appearance.changed(this, appliedDark)) { recreate(); return }
        showRecorder()
        refreshMovedNotice()
        if (prefs.onboardingCompleted) SessionNotice.showIfNeeded(this, prefs, api) { afterSignIn(null) }
        onboarding?.refresh()
        accountPage.refresh { filesPage.showAccount() }
        filesPage.showAccount()
        backupOffer.refresh()
        // Texts that wait for the internet are written on the phone when it has the speech model and there is none.
        io.execute { runCatching { LibraryTranscriber.get(this).recheckWaiting() } }
        loadFiles()
        // Back from «اجازهٔ نصب» in the settings the waiting update continues; otherwise it looks for a new version
        // again when the last look is old.
        updater.onResume()
        // A recording that ended by itself (microphone lost, the phone closed the service) says why, once.
        RecorderHub.takeNotice()?.let { Snack.show(this, it, long = true) }
    }

    override fun onPause() {
        updater.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PAGE, page.name)
    }

    /**
     * Back goes to the library first; from the library it leaves the app (a recording keeps running). On Android 13+ back
     * arrives through a callback that is registered only while another page is showing, so from the library the
     * system's own back (with its animation) takes over.
     */
    private val backToHome by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT >= 33) android.window.OnBackInvokedCallback { show(backTarget()) } else null
    }
    private var backRegistered = false

    private fun updateBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val wanted = page != Page.FILES && signInView == null
        if (wanted == backRegistered) return
        backRegistered = wanted
        val callback = backToHome ?: return
        if (wanted) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
    }

    @Suppress("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page != Page.FILES && signInView == null) show(backTarget()) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Back from any page but the library goes to the library. */
    private fun backTarget() = Page.FILES

    override fun onDestroy() {
        RecorderHub.removeListener(recorderListener)
        LibraryTranscriber.get(this).removeListener(textsListener)
        Sources.get(this).removeListener(textsListener)
        accountPage.destroy()
        backupOffer.destroy()
        starter.destroy()
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        lists.shutdownNow()
        super.onDestroy()
    }

    /** A newer version is downloaded and installed from inside the app (AppUpdater). */
    // The newer-version card is on the library page and on Settings; both always show the same thing.
    private val updater by lazy {
        AppUpdater(this, io, api,
            onOffer = { offer -> top.showUpdate(offer); accountPage.showUpdate(offer) },
            onState = { state -> top.showUpdateProgress(state); accountPage.showUpdateProgress(state) })
    }

    private fun checkForUpdate() = updater.check(manual = false)

    companion object {
        private const val KEY_PAGE = "page"
        private const val REQ_DICTATION_MIC = 31
        private const val REQ_OLDER_RECORDINGS = 71
        private const val REQ_PICK_FILE = 32
        private val AUDIO_NAME = Regex("\\.(m4a|mp3|ogg|oga|opus|wav|aac|amr|flac|3gp|mp4|mkv|webm|mov)$", RegexOption.IGNORE_CASE)

        private fun isAudioOrVideo(type: String?) = type != null && (type.startsWith("audio/") || type.startsWith("video/"))
        /** What «فایل از گوشی» offers; the server reads pictures, PDF and Office files, a text is read on the phone. */
        private val PICKABLE = arrayOf(
            "image/*", "application/pdf", "text/plain", "text/markdown", "audio/*", "video/*",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        )
        private const val RECORDER_FRAME_MS = 200L
    }
}

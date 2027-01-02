package app.getmirza.keyboard.full

import app.getmirza.keyboard.R
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.os.SystemClock
import android.view.Window
import com.anysoftkeyboard.mirza.MirzaSpeed
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.AppLog
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.OfflineEngine
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.QualityAccumulator
import app.getmirza.qalam.QualityFieldGate
import app.getmirza.qalam.QualityHub
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.RemoteWords
import app.getmirza.qalam.TraceFieldGate
import app.getmirza.qalam.VoicePanel
import app.getmirza.qalam.tr
import android.view.inputmethod.ExtractedTextRequest
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import com.menny.android.anysoftkeyboard.R as AskR
import com.menny.android.anysoftkeyboard.SoftKeyboard

/** Fields whose own keyboard is a number pad: Enter keeps it. */
private val PAD_KINDS = setOf(FieldKind.PHONE, FieldKind.NUMBER, FieldKind.ONE_TIME_CODE, FieldKind.CARD)

/** Fields that open with the keys, whatever mode was left (password: spec پ۹; phone and e-mail: owner, 23 Dec 2026). */
private val KEYS_KINDS = setOf(FieldKind.PASSWORD, FieldKind.PHONE, FieldKind.EMAIL)

/**
 * Unified IME service for «کیبورد کامل میرزا» (app.getmirza.keyboard.full).
 *
 * Hosts Mirza's [VoicePanel] as the default view and AnySoftKeyboard's full keyboard view
 * (Persian Samsung-like layout, English, Arabic, swipe typing, 3 suggestions, 5-button toolbar)
 * inside one root container so switching between voice and keys is instant and keeps both
 * engines' state intact. It opens in the mode last left: voice the first time ([KeyboardModeController]).
 */
open class MirzaFullKeyboardService : SoftKeyboard() {
    private val modeController by lazy { KeyboardModeController(KeyboardModeController.PrefsStore(this)) }
    internal lateinit var voicePanel: VoicePanel

    /**
     * The offline voice text being written, as the Persian rules changed it (A4): the model's words and one record per
     * changed word, with offsets from the start of the written text. Null for any other voice text. Memory only;
     * [recordOfflineTidy] gives the records to the word-level restore once the text is in the field.
     */
    internal var lastOfflineTidy: PersianTidy.Result? = null
        private set

    /** The own-word records are the ones [recordOfflineTidy] just made, and the keyboard changed nothing since. */
    private var offlineTidyFresh = false
    private var frameMetricsOn = false

    private var voiceView: View? = null
    /** The floating box, while the keyboard floats sideways. */
    private var floatFrame: MirzaFloatFrame? = null
    private val floating by lazy { MirzaFloatingStore(this) }
    /** A back key press this service took in [onKeyDown]; its key-up is consumed too. */
    private var backPressHandled = false
    private var askShell: FrameLayout? = null
    private var topBar: MirzaTopBar? = null
    /** The password manager's suggestions, over the top bar; and which answer of the system is on it. */
    private var autofillRow: MirzaAutofillRow? = null
    private var autofillAnswer = 0
    private var cardRow: MirzaCardWarningRow? = null
    private var cardWarned = false
    private val cardCheck = Runnable { checkForCard() }
    private var vaultRow: MirzaVaultRow? = null
    private val vaultCheck = Runnable { checkForVault() }
    private val caretCheck = Runnable { caretToEndAfterSpace() }
    /** Counts the keys, so a late answer about the caret never moves it after the person went on. */
    private var spaceKeys = 0
    /** The last one-word thing written outside a password field, per app: the name a kept password goes with. */
    private var lastName: Pair<String, String>? = null

    /** A password typed and not yet kept: offered again on the screen after the sign-in. In memory only. */
    private var heldLogin: HeldLogin? = null

    private class HeldLogin(val app: String, val user: String, val password: String, val until: Long)
    /** A password waiting for the phone's lock: the field it was asked for, and until when it may still go there. */
    private var waitingFill: WaitingFill? = null

    private class WaitingFill(val field: List<Any?>, val until: Long, var unlocked: Boolean = false)
    /** Changes only when another field (or another kind of field) takes the keys; a restart of the same one does not. */
    private var guardSession = 0
    private var guardedField: List<Any?>? = null
    /** The warning shown now, by what and where: «×» closes it for good. */
    private var warnKey: String? = null
    private var emojiPanel: MirzaEmojiPanel? = null
    /**
     * Mirza's clipboard (spec ک): its page in the keys' frame and its «ready» chip in the top bar. Its settings and
     * history live in credential-protected storage, so it is created only after the first unlock ([clip], B3).
     */
    private val clipboard by lazy { MirzaClipboard(this, isPrivate = ::privateNow, personPrivate = { userPrivate }) }
    private var clipboardReady = false
    private val clip: MirzaClipboard? get() = if (clipboardReady) clipboard else null
    private var clipPanel: MirzaClipboardPanel? = null
    /** Spec ک۱: the clipboard search strip; while it is open the keys type into its query, never into the field. */
    private var clipSearch: MirzaClipSearchBar? = null
    /** Screenshots, image send and crop (spec ک۵–ک۷, B4); like the clipboard, only after the first unlock. */
    private val shotFeature by lazy {
        MirzaShotFeature(
            this,
            MirzaShots(this, blocked = { privateNow() || !MirzaShots.allows(fieldDigits.field.kind) }, source = shotSource(), io = shotIo()),
            closePages = ::closePages,
            frame = { askContainerView?.let { (it.height - resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)).coerceAtLeast(0) to it.bottomPadding } },
            showClip = { topBar?.showClip(it) },
            session = { inputSession },
        ).also { feature ->
            // Read only when allowed (not private, not a sensitive field, with access): kept like a copy.
            feature.shots.onSeen = { shot -> clip?.store?.addShot(shot.uri, tr("عکس صفحه", "Screenshot"), shot.takenAt) }
        }
    }
    private val shots: MirzaShotFeature? get() = if (clipboardReady) shotFeature else null
    /** The phone's image library and the worker that reads it; tests give fakes (KeyboardHarness). */
    internal open fun shotSource(): ShotSource = MediaStoreShotSource(this)
    internal open fun shotIo(): java.util.concurrent.Executor = MirzaShots.defaultIo

    /** An image sticker goes into the open field as a picture, or to the share sheet; never as text (owner, 16 Dec 2026). */
    private fun sendSticker(pack: MirzaStickers.Pack, item: MirzaStickers.Item) {
        val info = currentInputEditorInfo
        val ic = currentInputConnection
        shotIo().execute {
            val result = MirzaStickers.send(this, info, ic, pack, item)
            Monitoring.event("keyboard_sticker", mapOf("action" to result.name.lowercase(), "pack" to pack.id))
            if (result == MirzaImageSend.Result.FAILED) {
                android.os.Handler(android.os.Looper.getMainLooper()).post { app.getmirza.qalam.Snack.show(applicationContext, tr("استیکر فرستاده نشد.", "The sticker wasn't sent.")) }
            }
        }
    }

    /** Where the text before a word is read (F2: off the main thread). Tests run it on the main looper. */
    internal open fun beforeWordReader(): java.util.concurrent.Executor = MirzaBeforeWord.defaultReader
    /** The update chip in the top bar and the keyboard's on-screen state for silent installs (spec ر۷, U1). */
    private val updateBar by lazy { MirzaUpdateBar(this) { window?.window?.decorView } }
    /** Occasions, verses and courtesy phrases (spec ه۳, ه۵, WP I3): the occasion's chip and the «شعر و پیام» page. */
    private val occasionBar by lazy { MirzaOccasionBar(this) { openIranianTexts(occasion = true) } }
    /** In-keyboard store rating strip (Cafe Bazaar / Myket builds only; site builds never show it). */
    private val ratingBar by lazy { MirzaRatingBar(this) }
    private val englishOffer by lazy { MirzaEnglishOfferBar(this, ::sayNotice) }
    private var iranianPanel: MirzaIranianTextsPanel? = null
    private var editPanel: MirzaEditPanel? = null
    /** Ctrl and Alt of the code page (spec پ۱۶): armed by a tap, used by the next key. */
    private val modifiers = MirzaModifiers()
    /** Code mode (spec پ۱۷): the code page is open, or the person chose it for this app. Two flags, read on the key path. */
    private var codePageOpen = false
    /** «صفحه‌ی عددی» ([MirzaNumberPage]) is on the screen. */
    private val numberPageOpen: Boolean get() = currentKeyboard?.keyboardId == com.anysoftkeyboard.keyboards.KeyboardSwitcher.MIRZA_NUMBER_PAGE_ID
    private var codeChoice = false
    private val codeOn: Boolean get() = codePageOpen || codeChoice
    /** The top bar offers code mode now (a terminal app with no choice yet); gone at the first key. */
    private var codeOffered = false
    private var codeChip: MirzaCodeChipView? = null
    private var oneHandedState = 0 // 0 = merged, 1 = right, 2 = left
    /** The cursor is at the field's start (an empty field): the top bar shows its buttons, not old suggestions. */
    private var cursorAtStart = true
    private val api by lazy { MirzaApi(Prefs(this)) }
    /** The first-run funnel's store (only the install id and what was sent). */
    private val funnelPrefs by lazy { Prefs(this) }
    /** The last «مرتب کن»: the text before, and the text now at its place, for «برگردان» (V2: also after restored words). */
    private var tidyUndo: MirzaTidyUndo? = null
    private var rewritePanel: MirzaRewritePanel? = null
    private var rewriteProposal: MirzaRewrite.Proposal? = null
    private var rewriteRunning = false
    private var voiceRewriteReview = false
    /**
     * The Persian transcript the voice English review holds (V4 review 1). Whenever the review ends without the
     * person's choice written, it goes into the field as a normal dictation ([discardRewrite]): never lost.
     */
    private var voiceTranscript: String? = null
    /** What the AI row shows for its server request (spec ب۶), and the request itself (timer, cancel). */
    private val aiHandler by lazy { android.os.Handler(mainLooper) }
    private val serverActions by lazy {
        ServerActionRunner(
            ServerActionState(),
            main = object : ServerActionRunner.MainThread {
                override fun post(block: () -> Unit) { aiHandler.post(block) }
                override fun postDelayed(delayMs: Long, block: () -> Unit): ServerActionState.Cancellable {
                    val task = Runnable(block)
                    aiHandler.postDelayed(task, delayMs)
                    return ServerActionState.Cancellable { aiHandler.removeCallbacks(task) }
                }
            },
            background = { work -> Thread(work, "mirza-ai").start() },
            session = { editorSession },
        )
    }
    private val serverAction get() = serverActions.state
    /** Counts editor sessions: a server answer is applied only in the session that asked for it. */
    private var editorSession = 0

    /** How the last word was written, for the first backspace after it (spec پ۴, پ۴ب). */
    private val lastWord = MirzaLastWord()
    /** Counts the times a field opens or closes: a [lastWord] record is valid only in the session that wrote it. */
    private var inputSession = 0
    /** The checked cursor for the engine's undo of an auto-correction ([revertLastWord]); -1: none. */
    private var revertEnd = -1
    /** The person's words the keyboard changed in this field, for the cursor on a word (spec پ۴الف). Memory only. */
    private val ownWords = MirzaOwnWords()
    /** Set while the engine restarts suggestions on the word at the cursor: the change found there, if any. */
    private var ownWordRestarting: MirzaOwnWords.Change? = null
    /** The change whose typed word the strip shows now; a tap on that word restores it. */
    private var ownWordOffer: MirzaOwnWords.Change? = null
    /** The own word the strip shows now, also after its offer was dropped: its chip then does nothing. */
    private var ownWordShown: MirzaOwnWords.Change? = null
    /**
     * Words the person restored twice are not auto-corrected again (spec پ۴). One worker reads and writes the list
     * in order (B4), only after the first unlock (B3), in the app's credential-protected no-backup folder.
     */
    private val restoredStore by lazy { MirzaRestoredWordsStore.shared(applicationContext) }
    private val restoredWords get() = restoredStore.words
    /** True while a key is handled: what the key itself writes (a swipe word confirmed by the next letter) is not a pick. */
    private var handlingKey = false
    /** Digits follow the field: the number row's shape, the per-app choice, paste shapes (spec پ۹, ع۱–ع۵; B1, B2). */
    private val fieldDigits = MirzaFieldDigits({ MirzaDigitMemoryStore.peek() }) { MirzaLetterDigits.shape() }
    private val digitHandler by lazy { android.os.Handler(mainLooper) }
    private val digitRefresh = Runnable { refreshDigitRowOffMain() }
    /** The selected text the «بیشتر» row offered to convert (ع۴); the tap converts only this exact selection. */
    private var digitOffer: SelectionSnapshot? = null
    /**
     * The last conversion: the converted selection and the text it replaced (D-3). While the selection is exactly that,
     * the next tap writes the original back exactly; any other edit or selection forgets it.
     */
    private var digitUndo: Pair<SelectionSnapshot, String>? = null
    /** The last key typed a digit and nothing else moved the cursor since (D-4): the number goes on. */
    private var digitRunOpen = false
    /** The shape of the chip's first choice (ع۳); null: the chip pastes the text as copied only. */
    private var chipDigitShape: DigitShape? = null

    private val dictsChanged: () -> Unit = { runCatching { setDictionariesForCurrentKeyboard() } }

    override fun onCreate() {
        // Owner, 27 Nov: the phone lists one Mirza keyboard, not one per language (set before the engine reports them).
        MirzaOneSystemEntry.start(this)
        // A keyboard started after the phone's look changed takes the theme of now before its first view (review of alpha74).
        MirzaLook.apply(this)
        // Owner, 6 Dec 2026: a corrected word is only corrected in place; the engine's pop text is off for everyone.
        com.anysoftkeyboard.ime.AnySoftKeyboardPopText.sMirzaNoPopText = true
        super.onCreate()
        MirzaPacks.installTables()
        // A downloaded word list is used the moment it is checked: the engine rebuilds its dictionaries then.
        MirzaLanguageDicts.listen(dictsChanged)
        // Its settings are in storage that opens with the first unlock; before it, Android throws on opening them.
        DirectBoot.whenUnlocked(this) { MirzaLanguageDicts.ensure(this, com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardFactory(this).enabledIds) }
        DirectBoot.whenUnlocked(this) { MirzaExitReport.start(this) } // a native crash or a freeze of the last run
        MirzaNextWordLm.start(this) // the language model's next words (test build): loaded off the main thread
        MirzaSwipeRanking.install() // A7: swipe candidates ranked by letter coverage too
        com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaSpaceSlide = spaceLanguageSlide // A7, ن۲: the space-bar slide (language or cursor)
        com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaDisableKeyboardSwipes = true // owner, 6 Dec: fast letter swipes never trigger legacy language/symbol switches
        com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaSymbolsSlide = symbolsSlide
        MirzaTouchBias.install(this) // A6: probability-sized touch areas
        MirzaDiagLog.install(this) // the keys' diagnostic log, while «ثبت گزارش عیب‌یابی» is on (owner, 14 Dec 2026)
        DirectBoot.whenUnlocked(this) { MirzaTouchDrift.shared.load(this) } // step 1: the learned thumb drift (local only); its file opens with the first unlock
        MirzaWrongLanguage.install(this) // پ۱۳: the other language's word by key position
        freeVoiceEdgesForBack()
        voicePanel = VoicePanel(
            ims = this,
            onShowKeys = { switchToKeys() },
            // The voice panel's colours are old (the look changed): a new view, given the keys the engine already chose,
            // so it never stands empty (review of alpha74: this ran after the keys were set, the empty panel after a
            // night switch). The keys' theme is set where the look changes (onConfigurationChanged, onCreate), not here.
            rebuild = {
                setInputView(onCreateInputView())
                currentKeyboard?.let { setKeyboardForView(it) }
            },
        )
        hookVoicePrivacy()
        voicePanel.onCreate()
        // A dictation result can arrive after the person went back to the keys: it is not what they typed (R4).
        voicePanel.beforeWrite = { occasionBar.onTyping(); ratingBar.onTyping(); beforeKeyboardEdit(null) }
        // A4: text of the phone's Persian model skips the server cleanup; Mirza's Persian writing rules tidy it. The
        // language is the one of the model that decoded this result, not the current choice (review A4-3).
        voicePanel.offlineText = { text, language ->
            lastOfflineTidy = if (language == "fa") PersianTidy.tidy(text) else null
            lastOfflineTidy?.text ?: text
        }
        voicePanel.offlineWritten = ::recordOfflineTidy
        // V5 (spec ص۷, ص۸): voice commands, and the typed words as hints for speech recognition.
        voicePanel.voiceCommands = true
        // The voice screen's fixed row (owner, 27 Nov): its Enter is the keys' Enter, with the same picture (ن۱).
        voicePanel.keysRow = VoicePanel.KeysRow(
            enter = { onKey(KeyCodes.ENTER, null, 0, intArrayOf(KeyCodes.ENTER), true) },
            enterIcon = {
                (askContainerView?.standardKeyboardView as? AnyKeyboardViewBase)?.getDrawableForKeyCode(KeyCodes.ENTER)
                    ?.current?.constantState?.newDrawable(resources)?.mutate()
            },
        )
        voicePanel.reviewEnglishTranscript = { startAiEdit(MirzaRewrite.ENGLISH, it) }
        voicePanel.privateNow = ::privateNow
        voicePanel.sensitiveField = { fieldDigits.field.sensitive }
        // The voice screen's space, and spoken words, can be taken by an app as «accept my suggestion» too
        // (owner, 27 Dec 2026).
        voicePanel.aroundSpace = { write -> watchCaret(space = true, write) }
        voicePanel.dictationWritten = { written ->
            mainHandler.removeCallbacks(caretCheck)
            spaceKeys++
            CARET_CHECKS_MS.forEach { mainHandler.postDelayed(caretCheck, it) }
            MirzaStats.voiceWritten(written) // م۹, memory only
            if (!keepsNothing()) MirzaRatingStore.recordDictationWritten(this, MirzaStats.countWords(written))
            voiceDictated(written)
        }
        voicePanel.dictationReplaced = ::voiceDictated
        voicePanel.onDictationFailed = { voiceDictated("") }
        voicePanel.onDictationFriction = {
            if (!keepsNothing()) MirzaRatingStore.recordFriction(this)
        }
        voicePanel.onVoiceDelete = {
            if (!keepsNothing()) MirzaRatingStore.recordDeleted(this)
        }
        voicePanel.ratingOffer = { buildVoiceRatingOffer() }
        MirzaPacks.onModelInstalled = { language ->
            if (language == MirzaLmLanguage.ENGLISH) mainHandler.post {
                if (isInputViewShown) sayNotice(MirzaEnglishOffer.READY(voice = runCatching { MirzaEnglishVoice.ready(this) }.getOrDefault(false)))
            }
        }
        app.getmirza.qalam.ModelDownloads.listen(englishVoiceChanged)
        voicePanel.typedWords = { typedWords(applicationContext) }
        voicePanel.typedWordsVersion = { UserWords.version.get() }
        // B3: before the first unlock after a restart the app's own storage is closed; Android throws on opening it.
        DirectBoot.whenUnlocked(this) {
            restoredStore.load()
            MirzaDigitMemoryStore.get(this)
            MirzaSymbolStore.get(this)
            MirzaSavedTextStore.get(this)
            MirzaCodeModeStore.get(this)
            clipboardReady = true
            clipboard.start()
            // Pins kept on the account (owner, 16 Dec 2026): read in the background when due; never on the typing path.
            MirzaPinSync.get(this).maybeSync()
            // An input view made while locked has no clipboard row: make it again.
            if (topBar != null) setInputView(onCreateInputView())
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideCheck)
        stallWatch.stop()
        MirzaLanguageDicts.unlisten(dictsChanged)
        if (beforeWordLazy.isInitialized()) beforeWord.reset() // a late answer never reaches a destroyed service
        if (com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaSpaceSlide === spaceLanguageSlide) com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaSpaceSlide = null
        if (com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaSymbolsSlide === symbolsSlide) com.anysoftkeyboard.keyboards.views.AnyKeyboardView.sMirzaSymbolsSlide = null
        digitHandler.removeCallbacks(digitRefresh)
        digitAsk++ // a read on its way labels nothing
        occasionBar.onClose()
        ratingBar.onClose()
        englishOffer.onClose()
        if (MirzaClipVariants.digitHook === pasteDigits) MirzaClipVariants.digitHook = null
        MirzaPacks.onModelInstalled = null
        app.getmirza.qalam.ModelDownloads.unlisten(englishVoiceChanged)
        endEditorSession()
        clipPanel?.detach()
        clip?.stop()
        shots?.shots?.stop()
        voicePanel.onDestroy()
        super.onDestroy()
    }

    private var askContainerView: KeyboardViewContainerView? = null
    private var spaceLanguagePill: MirzaSpaceLanguagePill? = null
    private var cursorModeOverlay: MirzaCursorModeOverlay? = null
    private var currentLanguage = "fa"
    private var persianUseNoted = false
    /** The English keys are up: where the English next-word model may be asked ([lmLanguage]). */
    private var englishActive = false
    private var englishStarted = false

    /**
     * Persian and English use Vazirmatn (SIL OFL 1.1, licenses/Vazirmatn-OFL.txt); Arabic uses Noto Sans Arabic, a typeface
     * drawn for Arabic (SIL OFL 1.1, licenses/NotoSansArabic-OFL.txt), so Arabic letters are not shown in a Persian typeface
     * (owner, 22 Nov; Vazirmatn replaces Estedad on the keys, owner 4 Dec).
     */
    private fun applyFont(language: String) {
        val arabic = language == "ar"
        val regular = runCatching { ResourcesCompat.getFont(this, if (arabic) R.font.noto_sans_arabic_medium else R.font.vazirmatn_regular) }.getOrNull()
        val bold = runCatching { ResourcesCompat.getFont(this, if (arabic) R.font.noto_sans_arabic_bold else R.font.vazirmatn_bold) }.getOrNull()
        (askContainerView?.standardKeyboardView as? AnyKeyboardViewBase)?.setCustomTypeface(regular, bold)
        askContainerView?.candidateView?.setCustomTypeface(regular, bold)
        askContainerView?.candidateView?.setRightToLeft(language == "fa" || language == "ar")
        spaceLanguagePill?.setTypeface(bold ?: regular)
    }

    override fun onAlphabetKeyboardSet(keyboard: com.anysoftkeyboard.keyboards.AnyKeyboard) {
        // Owner, 27 Nov: a capital at the start of a sentence is for Latin letters only. Persian and Arabic have no
        // capitals; their shift is another page of letters and must never come by itself.
        if (keyboard.autoCap && !MirzaAutoCapital.allowed(keyboard.keys.map { it.primaryCode })) keyboard.autoCap = false
        super.onAlphabetKeyboardSet(keyboard)
        val language = keyboard.defaultDictionaryLocale?.substringBefore('_')?.substringBefore('-') ?: "fa"
        MirzaTypoFix.persianActive = language == "fa"
        // The next-word model is downloaded only once the keyboard was used in Persian (MirzaPacks.noteUse).
        if (language == "fa" && !persianUseNoted) { persianUseNoted = true; MirzaPacks.noteUse("persian") }
        // The English model is downloaded only once the person asked for it ([MirzaEnglishOffer], the models page;
        // owner, 21 Dec 2026); it is loaded when the English keys first come up.
        englishActive = language == "en"
        if (englishActive && !englishStarted) {
            englishStarted = true
            MirzaNextWordLm.english.start(this)
        }
        MirzaTouchBias.shared.language = language
        if (language == "fa") MirzaTypoFix.setKeys(MirzaTypoFixKeys.of(keyboard))
        if (language != currentLanguage) {
            currentLanguage = language
            applyFont(language)
        }
        refreshDigitRow(keyboard)
        keepTopBarRoom()
        // The symbols page closed (spec م۲): its row goes and the counts are written, off the main thread.
        topBar?.setSymbols(null)
        // پ۱۶: Ctrl and Alt stay only on the step from the code page straight to the letters; another language clears them.
        if (!codePageOpen) disarm()
        setCodePage(false)
        MirzaSymbolStore.save()
        keyAccess?.pageShown(MirzaKeyNames.language(language))
    }

    /**
     * A symbols page opened. The bar keeps its tools: no symbols there (owner, 28 Nov: "Samsung shows no dot, question
     * mark or bracket up there, and it is not needed; the keys have them"). Spec م۲ is withdrawn; the code page is in «⋯».
     */
    override fun onSymbolsKeyboardSet(keyboard: com.anysoftkeyboard.keyboards.AnyKeyboard) {
        super.onSymbolsKeyboardSet(keyboard)
        val pad = fieldDigits.field.kind in PAD_KINDS
        topBar?.setSymbols(if (pad) null else emptyList())
        val codePage = keyboard.keyboardId == com.anysoftkeyboard.keyboards.KeyboardSwitcher.MIRZA_CODE_PAGE_ID
        if (!codePage) disarm()
        setCodePage(codePage)
        if (codePage) showModifiers()
        keyAccess?.pageShown(if (codePage) tr("صفحه‌ی کد", "Code page") else if (numberPageOpen) tr("صفحه‌ی عددی", "Number page") else MirzaKeyNames.symbols())
    }

    /**
     * The engine hides its suggestion strip where it predicts nothing (phone, number, password fields; suggestions
     * off), and Mirza's top bar sits on the strip's room: the bar went with it, and with it the clipboard chip that
     * pastes a copied number into a phone field (ع۳). The bar is the keyboard's own row, so its room stays.
     */
    private fun keepTopBarRoom() {
        inputViewContainer?.setActionsStripVisibility(true)
        syncTopBarVisibility()
    }

    /** The keys as the screen reader sees them (ا۵); told when another page is set. */
    private var keyAccess: MirzaKeyAccessibility? = null

    /** The look the input view was made with ([MirzaLook.key]); a change in settings makes the view again at the next open. */
    private var builtLook: String? = null
    /** Tests: the look the view on the screen was made with. */
    @androidx.annotation.VisibleForTesting internal val shownLook: String? get() = builtLook

    /** What the server says that is built into the view: the words of its labels, and whether it may float. */
    private fun remoteLook() = RemoteWords.words to RemoteFlags.on(RemoteFlags.FLOATING)
    @androidx.annotation.VisibleForTesting internal var builtRemote: Pair<Map<String, String>, Boolean>? = null

    override fun onCreateInputView(): View {
        // The theme is not switched here (alpha74: switching it while the view was being made left the new view without
        // keys, an empty panel under the top bar); onConfigurationChanged sets it for the new look first.
        builtLook = MirzaLook.key(this)
        closeLanguageSheet() // a new view (a rotation): the list belonged to the old one, as the engine's dialogs do
        MirzaKeyFont.load(this) // before the engine makes the key view and sets its theme
        // Before the engine makes the key view: its keys are built to this width.
        builtRemote = remoteLook()
        AnyKeyboardViewBase.sMirzaBoxWidth = if (MirzaFloating.landscape(this) && floating.on && RemoteFlags.on(RemoteFlags.FLOATING)) MirzaFloating.width(this) else 0
        val askContainer = super.onCreateInputView() as KeyboardViewContainerView
        AnyKeyboardViewBase.sMirzaLitKey = java.util.function.Consumer { how ->
            if (litTold.add(how)) app.getmirza.qalam.Report.problem("key_lit", how) // once each per process
        }
        keyAccess = (askContainer.standardKeyboardView as? AnyKeyboardViewBase)?.let { MirzaKeyAccessibility.install(it, this) }
        val stripHeight = resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)

        discardRewrite()
        val bar = MirzaTopBar(
            context = this,
            palette = resolvePalette(),
            onToolbarAction = ::handleToolbarAction,
            onOverflowAction = ::handleOverflowAction,
            onAiAction = ::handleAiAction,
            onRewrite = { startAiEdit(it) },
            translateChoices = {
                val f = wholeField()
                val text = if (f == null) "" else if (f.selStart == f.selEnd) f.text else f.text.substring(f.selStart, f.selEnd)
                val locales = com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardFactory(this).enabledAddOns.map { it.keyboardLocale.orEmpty() }
                MirzaTranslateTargets.choices(text, locales)
            },
            onTranslate = { startAiEdit(MirzaRewrite.ENGLISH, target = it.code) },
            onWrite = { openWriter(it) },
            ownToneOffered = { toneProfile() != null },
            onOverflowOpen = ::offerDigitConversion,
            onSymbol = { s -> s.codePointAt(0).let { onKey(it, null, 0, intArrayOf(it), true) } },
            onCodePage = { onKey(MirzaCodeKeys.CODE_PAGE, null, 0, intArrayOf(MirzaCodeKeys.CODE_PAGE), true) },
        )
        topBar = bar
        codeChip = MirzaCodeChipView(
            this,
            resolvePalette(),
            onToggle = { if (armedOnLetters) disarm() else chooseCodeMode(!codeChoice) },
            onClose = { if (armedOnLetters) disarm() else chooseCodeMode(false) },
            onKey = { code -> onKey(code, null, 0, intArrayOf(code), true) },
            onEdit = { action -> handleEditAction(action) },
        )
            .also { bar.setCodeRow(it.view) }
        syncCodeRow()
        bar.setRewritesOffered(!keepsNothing())
        bar.setAiAvailable(!fieldDigits.field.sensitive)
        // A bar built after voice text was tidied (A4: the voice screen was up) still offers «برگردان».
        if (tidyUndo != null) bar.setAiState(tr("مرتب شد", "Tidied"), true)
        val emoji = MirzaEmojiPanel(
            context = this,
            palette = resolvePalette(),
            onEmoji = { ui("emoji_pick"); beforeKeyboardEdit(selectionNow()); onText(null, it); if (toneLearns()) tone.text(it) },
            onDelete = { ownWordsEditAtCursor(); super.onKey(KeyCodes.DELETE, null, 0, intArrayOf(KeyCodes.DELETE), true) },
            onKeys = ::closePages,
            onUi = { ui(it) },
            onSticker = ::sendSticker,
        )
        emojiPanel = emoji
        clipSearch?.close()
        clipPanel?.detach() // the old page leaves the store's listeners (C5)
        clipPanel = null
        clipSearch = null
        val clips = clip?.let { clipboard ->
            val clipChip = MirzaClipChipView(
                this,
                resolvePalette(),
                onPaste = { clipboard.takeChip()?.let(::pasteClip) },
                onClose = { clipboard.dismissChip() },
                // The field's digit shape (ع۳): the same clip, its digits converted at the tap.
                onPasteConverted = { clipboard.takeChip()?.let { text -> pasteClip(chipDigitShape?.let { Digits.to(text, it) } ?: text) } },
            )
            bar.setClipRow(shotFeature.chipRow(resolvePalette(), clipChip.view) { clipboard.chip.shown != null })
            clipboard.onChipChanged = { shown ->
                shown?.let { clipChip.bind(it, chipChoice(it, clipboard)) }
                shotFeature.syncChips()
            }
            // A rebuilt bar starts with the chip already offered, before the update row can claim the place (U-5).
            clipboard.chip.shown?.let { shown -> clipChip.bind(shown, chipChoice(shown, clipboard)); bar.showClip(true) }
            val palette = resolvePalette()
            val search = MirzaClipSearchBar(
                this, palette,
                onPick = { item -> closePages(); pasteClip(item.text) },
                onClose = { togglePage(ToolbarAction.CLIPBOARD) },
            )
            clipSearch = search
            MirzaClipboardPanel(
                this, palette, clipboard, onPaste = ::pasteClip, onKeys = ::closeClipPage,
                shots = shotFeature.shots, onShot = shotFeature::onAction, search = search, onFile = shotFeature::sendFile,
                onPrivateOff = { switchPrivate(false, "clipboard") },
            )
        }
        val crop = shots?.createCropPanel(resolvePalette())
        val rewrite = MirzaRewritePanel(this, resolvePalette())
        rewritePanel = rewrite
        clipPanel = clips
        bar.setPrivateRow(MirzaPrivateBar.row(this, resolvePalette(), MirzaPrivateBar.TEXT, MirzaPrivateBar.ROW_TAG) { switchPrivate(false, "bar") }.apply { visibility = View.GONE })
        bar.showPrivate(userPrivate)
        updateBar.attach(bar, resolvePalette())
        occasionBar.attach(bar, resolvePalette())
        ratingBar.attach(bar, resolvePalette())
        englishOffer.attach(bar, resolvePalette())
        val iranian = MirzaIranianTextsPanel(this, resolvePalette(), onPick = ::writeIranianText, onKeys = ::closePages)
        iranianPanel = iranian
        val edit = MirzaEditPanel(this, resolvePalette(), onAction = ::handleEditAction, onKeys = ::closePages)
        editPanel = edit
        val pill = MirzaSpaceLanguagePill(this, resolvePalette())
        spaceLanguagePill = pill
        val cursorMode = MirzaCursorModeOverlay(this, resolvePalette())
        cursorModeOverlay = cursorMode

        askContainerView = askContainer
        askContainer.candidateView?.apply {
            setEvenDistribution(true)
            // The start-edge toggle and the mic take their room from the strip (owner, 26 Nov).
            setPadding(bar.toggleSlotWidthPx, 0, bar.micSlotWidthPx, 0)
        }
        applyFont(currentLanguage)
        hideAskStripActions(askContainer)
        askContainer.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                if (child != null && isAskStripAction(child)) {
                    child.visibility = View.GONE
                }
                syncTopBarVisibility()
            }

            override fun onChildViewRemoved(parent: View?, child: View?) {
                syncTopBarVisibility()
            }
        })

        val shell = FrameLayout(this).apply {
            addView(
                askContainer,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                bar.view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    stripHeight,
                    Gravity.TOP,
                ),
            )
            clipSearch?.let { addView(it.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stripHeight, Gravity.TOP)) }
            val vault = MirzaVaultRow(context, resolvePalette())
            vaultRow = vault
            vault.closed = { heldLogin = null }
            addView(vault.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stripHeight, Gravity.TOP))
            val autofill = MirzaAutofillRow(context, resolvePalette(), onPick = { ui("autofill_pick") }, onClose = { ui("autofill_close") })
            autofillRow = autofill
            addView(autofill.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stripHeight, Gravity.TOP))
            val card = MirzaCardWarningRow(context) {
                warnKey?.let { MirzaCardGuard.close(this@MirzaFullKeyboardService, it) }
                app.getmirza.qalam.Monitoring.event("phishing_warning_closed", emptyMap<String, Any?>())
            }
            cardRow = card
            addView(card.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stripHeight, Gravity.TOP))
            // The emoji page covers the strip and the keys; its height is set to theirs when it opens.
            addView(
                emoji.view,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM),
            )
            clips?.let { addView(it.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM)) }
            crop?.let { addView(it.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM)) }
            addView(iranian.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
            addView(edit.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
            addView(rewrite.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
            addView(
                pill.view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                ),
            )
            addView(
                cursorMode.view,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
            )
        }
        askShell = shell

        // Speed (spec س۴): an empty frame holds the voice panel's place; the panel is built on the first show of voice.
        val voice = FrameLayout(this)
        voiceView = voice

        val root = object : FrameLayout(this) {
            // The keys alone give the height (owner, 27 Nov: "the height still changes in voice mode"). A plain frame
            // took the taller of the keys and the voice screen's own content, so the tools bar or a tools page made
            // the keyboard taller.
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                measureChild(shell, widthSpec, heightSpec)
                var height = shell.measuredHeight
                // Sideways the voice screen is one row of keys: it takes its own, smaller height (owner, 22 Dec 2026).
                if (voice.visibility == View.VISIBLE && voicePanel.ownHeight) {
                    measureChild(voice, widthSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                    height = minOf(voice.measuredHeight, height)
                }
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            }
        }.apply {
            // One fixed frame (owner, 24 Nov): the voice panel fills the space of the keys, so switching never
            // changes the keyboard's height. The keys stay laid out (invisible) under the voice panel.
            addView(
                voice,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.BOTTOM,
                ),
            )
            addView(
                shell,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM,
                ),
            )
        }
        syncModeVisibility()
        // Speed meter (spec س): the next drawn frame closes an open or a switch measurement.
        root.viewTreeObserver.addOnDrawListener { MirzaSpeed.frameDrawn() }
        floatFrame = null
        val boxWidth = AnyKeyboardViewBase.sMirzaBoxWidth
        voicePanel.boxed = boxWidth > 0
        if (boxWidth == 0) return root
        val palette = resolvePalette()
        return MirzaFloatFrame(
            this, root, boxWidth, floating, palette.background, palette.icon,
            onDock = { setFloating(false) },
            onMoved = { ui("float_moved") },
        ).also { floatFrame = it; clearNavBar() }
    }

    /** Floating, the window covers the app: its bar under the box stays clear. */
    private fun clearNavBar() {
        val win = window?.window ?: return
        win.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) win.isNavigationBarContrastEnforced = false
    }

    /** Floats or docks the keyboard: the view is made again at the new width and started on the same field. */
    private fun setFloating(on: Boolean) {
        ui(if (on) "float_on" else "float_off")
        closePages()
        floating.on = on
        setInputView(onCreateInputView())
        window?.window?.let { if (!on) voicePanel.configureWindow(it) }
        currentInputEditorInfo?.let { onStartInputView(it, false) }
    }

    private var appliedPersianLayout = com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId
    private var appliedSpaceLanguage = MirzaSpaceLanguage.on

    override fun onStartInputView(attribute: EditorInfo, restarting: Boolean) {
        redo.reset()
        lifecycle.startInputView(restarting, SystemClock.elapsedRealtime())
        if (!restarting) {
            mainHandler.removeCallbacks(cardCheck)
            cardRow?.hide()
            cardWarned = false
        }
        // Chrome and web views move from one field to the next with a «restart»: that is another field too.
        val guarded = fieldIdentity(attribute)
        val anotherField = !restarting || guarded != guardedField
        if (anotherField) {
            guardedField = guarded
            guardSession++
            mainHandler.removeCallbacks(vaultCheck)
            cardRow?.hide()
            cardWarned = false
            vaultRow?.hide()
            // The misses: what was last read of the old field is reported; the new one is never read for it.
            mainHandler.removeCallbacks(voiceSeen)
            voiceFix.take()?.let { reportMiss(MirzaMisses.voiceFix(it.before, it.after, it.ms, MirzaMisses.lang(currentLanguage), System.currentTimeMillis())) }
            missReset()
        }
        // Phone evidence, 19 Dec 2026 (Bale): Send empties the field and restarts the input with an empty selection; no
        // selection report with the old text comes. Same field, text was there, now empty, symbols page: letters back.
        val sendCleared = viewField == (attribute.packageName to attribute.fieldId) && attribute.initialSelStart <= 0 &&
            attribute.initialSelEnd <= 0 && lastSelEnd >= 2 && !isInAlphabetKeyboardMode && !codePageOpen
        // ChatGPT (phone, 19 Dec 2026): Send hides the keyboard and reports nothing. An empty field opened afresh on a
        // symbols page, as on Samsung, starts on the letters.
        val freshEmpty = !restarting && attribute.initialSelStart <= 0 && attribute.initialSelEnd <= 0 && !isInAlphabetKeyboardMode && !codePageOpen
        lastSelEnd = 0
        viewField = attribute.packageName to attribute.fieldId
        MirzaSpeed.waitForFrame(MirzaSpeed.OPEN, SystemClock.uptimeMillis())
        // C3: font size or high contrast changed in settings since the view was made (two preference reads at open).
        if (builtLook != null && builtLook != MirzaLook.key(this)) {
            app.getmirza.qalam.AppLanguage.applyTo(this)
            MirzaLook.apply(this)
            setInputView(onCreateInputView())
        } else if (!restarting && builtRemote != null && builtRemote != remoteLook()) {
            // New words or no floating from the server: in the view from the next opening, never in the middle of typing.
            val floated = AnyKeyboardViewBase.sMirzaBoxWidth > 0
            setInputView(onCreateInputView())
            if (floated && AnyKeyboardViewBase.sMirzaBoxWidth == 0) window?.window?.let { voicePanel.configureWindow(it) }
        }
        // Owner, 6 Dec: flush keyboard cache whenever Persian layout or language-key mode changed in settings.
        // 21 Dec: the layout file, not only «all letters»: the Apple template has its own rows.
        val persianLayout = com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId
        if (appliedPersianLayout != persianLayout || appliedSpaceLanguage != MirzaSpaceLanguage.on) {
            appliedPersianLayout = persianLayout
            appliedSpaceLanguage = MirzaSpaceLanguage.on
            onAddOnsCriticalChange()
        }
        // Read first: the engine picks the keys inside super, and the number row is labelled for this field then.
        fieldDigits.start(attribute)
        appAskedNoSuggestions = attribute.inputType and EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0 // پ۱۴ rule 3: the app's own flag
        // Set together with «auto-correct» or «auto-complete» the flag contradicts itself (Google Keep's note): such a field keeps correction.
        appRefusedCorrection = appAskedNoSuggestions &&
            attribute.inputType and (EditorInfo.TYPE_TEXT_FLAG_AUTO_CORRECT or EditorInfo.TYPE_TEXT_FLAG_AUTO_COMPLETE) == 0
        startCodeMode()
        if ((sendCleared || freshEmpty) && fieldDigits.field.kind !in PAD_KINDS) {
            // The field must still be empty then: an app that rewrites its text on every key (amounts, masks) restarts with 0/0 too.
            digitHandler.post { if (!isInAlphabetKeyboardMode && fieldIsEmpty()) onKey(KeyCodes.KEYBOARD_MODE_CHANGE, null, 0, intArrayOf(KeyCodes.KEYBOARD_MODE_CHANGE), true) }
        }
        if (!restarting) privateInSession = false
        // A sign-in since the last open, or a sync that failed offline: picked up here, in the background.
        if (!restarting) MirzaPinSync.peek()?.maybeSync()
        layerWord = null
        parenOpened = false
        digitRunOpen = false
        digitOffer = null
        digitUndo = null
        MirzaClipVariants.digitHook = pasteDigits
        super.onStartInputView(attribute, restarting)
        stopLearningInSensitiveField()
        keepTopBarRoom()
        hideAskStripActions(inputViewContainer)
        modeController.onStartInputView(restarting, keysField = fieldDigits.field.kind in KEYS_KINDS)
        clipFromVoice = false // the pages close below, and the saved mode shows again
        if (!ratingBlocked()) MirzaRatingStore.recordActiveDay(this)
        if (modeController.mode == KeyboardMode.VOICE) ensureVoiceView()
        voicePanel.onStartInputView(restarting)
        closePages()
        cursorAtStart = attribute.initialSelStart <= 0 && attribute.initialSelEnd <= 0
        MirzaTouchBias.shared.fieldAllows = MirzaTouchBias.allows(fieldDigits.field.kind, isPredictionOn())
        MirzaTouchBias.shared.resetPresses()
        touchWordStart = cursorAtStart
        pushTouchContext()
        inputSession++
        // keyboard/QUALITY_TELEMETRY.md: a new input context. The detailed trace has the stricter field gate (docs/KEYBOARD_TRACE_V2_2026-12.md).
        val detailField = if (keepsNothing()) null else TraceFieldGate.fieldClass(currentInputEditorInfo?.inputType, currentInputEditorInfo?.imeOptions)
        quality?.inputStarted(keepsNothing() || fieldDigits.field.kind != FieldKind.TEXT ||
            !QualityFieldGate.safeText(attribute.inputType, attribute.hintText), detailField, MirzaTouchBias.shared.language,
            structured = codeOn || appAskedNoSuggestions || fieldDigits.field.forceAscii)
        lastWord.clear()
        clearOwnWords()
        words?.notFromKeys()
        topBar?.showToolbar()
        topBar?.setIncognito(privateNow())
        // A sensitive field (a password, a code, a card or IBAN, a phone, an e-mail): no «میرزا» row, nothing of it goes
        // to a server (D-5; C2 review 1, finding 2).
        topBar?.setRewritesOffered(!keepsNothing())
        topBar?.setAiAvailable(!fieldDigits.field.sensitive)
        clip?.onStartInput(attribute)
        offerPasteAgainIfEmpty()
        // Off for everyone (owner, 14 Dec 2026) but the accounts the server names (owner, 31 Dec 2026).
        // Locked after a restart, the account is not readable yet: no line.
        MirzaSpellCheck.systemMarksEnabled = !DirectBoot.locked(this) && RemoteFlags.on(RemoteFlags.SPELL_MARKS) && app.getmirza.qalam.Prefs(this).spellMarks
        // A tap in the text that also opened the keyboard: no cursor move is reported once the keys show, so the
        // word there is read a moment later (owner, 30 Dec 2026).
        mainHandler.removeCallbacks(wordAtOpen)
        mainHandler.postDelayed(wordAtOpen, WORD_AT_OPEN_MS)
        shots?.shots?.onStartInput()
        MirzaUpdates.keyboardPrivate = privateNow()
        com.anysoftkeyboard.mirza.MirzaDiag.sPaused = keepsNothing() // nothing of a sensitive field or private mode
        updateBar.onOpen(passwordField = fieldDigits.field.kind == FieldKind.PASSWORD)
        occasionBar.onOpen(blocked = keepsNothing(), restarting = restarting)
        ratingBar.onOpen(blocked = ratingBlocked(), fieldEmpty = isFieldEmpty(), visible = modeController.mode == KeyboardMode.KEYS && !voiceRewriteReview, restarting = restarting)
        englishOffer.onOpen(blocked = englishOfferBlocked(), visible = modeController.mode == KeyboardMode.KEYS && !voiceRewriteReview, restarting = restarting)
        if (!restarting) runCatching { MirzaVoices.resume(this) } // a download the person asked for goes on
        topBar?.setIranianTextsAvailable(!keepsNothing())
        MirzaPacks.onKeyboardOpen()
        if (!restarting) remindModels()
        if (!restarting) {
            // Another field: a running request would write into it, so it ends here.
            endEditorSession()
            tidyUndo = null
            topBar?.setAiState(null, false)
        }
        refreshDigitRow()
        syncCodeRow()
        syncModeVisibility()
        if (anotherField) guardField()
        fillWhenUnlocked()
        if (!restarting) MirzaVaultBackup.retry(this)
    }

    /** The input session moved to a field, shown or not: a copy made now is judged by that field (C1). */
    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        lifecycle.startInput(restarting, SystemClock.elapsedRealtime())
        startedInfo = attribute
        if (!restarting) endIdeaBox() // an idea box never goes into another field
        discardRewrite()
        if (attribute?.packageName != fieldDigits.field.packageName) toneFlush() // K3: the typing belongs to the app it was typed in
        // Read first (C2 review 2, finding 2): the engine decides private mode for this field inside super, shown or not.
        fieldDigits.start(attribute)
        beforeWord.reset()
        heldDelete.release() // a hold never goes on into another input session
        super.onStartInput(attribute, restarting)
        clip?.onInputSession(attribute)
        voicePanel.onInputRestarted(restarting) // a voice command's undo never crosses an input restart (V5, review 2)
        // Back from the lock's screen the field can have the keys while the keyboard is not drawn yet.
        if (waitingFill != null) mainHandler.post(::fillWhenUnlocked)
    }

    override fun onFinishInput() {
        lifecycle.finishInput(SystemClock.elapsedRealtime())
        endIdeaBox()
        discardRewrite()
        heldDelete.release()
        voicePanel.onInputRestarted()
        super.onFinishInput()
    }

    /** Mirza's clipboard has its own privacy rules; the engine keeps no clipboard copy in memory (C1). */
    override fun isEngineClipboardHistoryAllowed(): Boolean = false

    override fun onFinishInputView(finishingInput: Boolean) {
        dropWritingHint(passed = false)
        lifecycle.finishInputView(finishingInput, SystemClock.elapsedRealtime())
        closeAutofillRow()
        mainHandler.removeCallbacks(cardCheck)
        cardRow?.hide()
        cardWarned = false
        mainHandler.removeCallbacks(vaultCheck)
        vaultRow?.hide()
        guardedField = null
        closeLanguageSheet()
        spaceLanguagePill?.hideNow()
        cursorModeOverlay?.hide()
        // The keyboard closed: an answer must not edit a field the user no longer sees.
        endEditorSession()
        swipeNoticeTimer.removeCallbacks(hideSwipeNotice)
        topBar?.showNotice(null)
        inputSession++
        lastWord.clear()
        layerWord = null
        clearOwnWords()
        mainHandler.removeCallbacks(wordAtOpen)
        mainHandler.removeCallbacks(selectionOffer)
        selectedWord = null
        clip?.onFinishInput()
        voiceEnd()
        missReset()
        MirzaWordReports.misses?.flush()
        words?.flush() // off the typing path: the reporter sends on its own thread (spec ا۶)
        shots?.shots?.onFinishInput()
        closePages()
        MirzaSymbolStore.save()
        MirzaStats.flush(this) // م۹: the counts go to disk when the keyboard closes, never on a key
        if (!keepsNothing() && MirzaRatingPolicy.supportedStore(MirzaRatingStore.activeStore(this))) {
            val c = MirzaStats.read(this)
            MirzaRatingStore.recordTypingSessionEnd(this, c.suggestionKeys + c.swipeKeys)
        }
        MirzaTypingDaily.flush(this)
        MirzaEnglishOffer.flush(this)
        MirzaNextWordLm.savePersonal(this) // card 133dcxZR: the personal layer, on the model's thread
        toneFlush() // K3: the same for «لحن‌یاد»
        digitHandler.removeCallbacks(digitRefresh)
        digitAsk++ // a read on its way labels nothing
        fieldDigits.finish()
        digitOffer = null
        digitUndo = null
        if (MirzaClipVariants.digitHook === pasteDigits) MirzaClipVariants.digitHook = null
        updateBar.onClose()
        occasionBar.onClose()
        ratingBar.onClose()
        englishOffer.onClose()
        modeController.onFinishInputView()
        voicePanel.onFinishInputView()
        quality?.inputEnded()
        super.onFinishInputView(finishingInput)
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        if (!frameMetricsOn) {
            frameMetricsOn = true
            // Slow frames of the keyboard window (spec س۶), counted off the main thread.
            win.addOnFrameMetricsAvailableListener({ _, metrics, _ ->
                MirzaSpeed.frame(metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION) / 1_000_000.0)
            }, android.os.Handler(MirzaSpeedThread.looper))
        }
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        voicePanel.configureWindow(win)
        if (floatFrame != null) clearNavBar()
        // Taps on the system's navigation bar under the keys go to the keys (MirzaNavBarStripTouches).
        val callback = win.callback
        if (callback != null && callback !is MirzaNavBarStripTouches) {
            win.callback = MirzaNavBarStripTouches(callback) { inputView as? View }
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (modeController.mode == KeyboardMode.VOICE && !voiceRewriteReview) {
            voicePanel.computeInsets(outInsets)
        }
        val frame = floatFrame ?: return
        val height = window?.window?.decorView?.height ?: return
        // The app keeps its full height under the box, and every touch outside the box is the app's.
        outInsets.contentTopInsets = height
        outInsets.visibleTopInsets = height
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        val box = android.graphics.Rect().also(frame::boxRect)
        outInsets.touchableRegion.set(box)
        // The system's buttons under the box (hide, switch keyboard) are drawn in this window.
        val bar = frame.systemBar
        if (bar > 0) outInsets.touchableRegion.op(0, height - bar, frame.width, height, android.graphics.Region.Op.UNION)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // The keys' theme for the new look, from this service's own configuration (the application's can still be the
        // old one: a light phone got dark keys, review of alpha73), before Android makes the view again.
        MirzaLook.apply(this)
        // Android makes the input view again here (no handled config changes in mirza_full_method.xml) and starts it
        // on the field when it is shown. A second view made after that has no keys: the empty panel after night mode
        // was switched (emulator, 3 Dec; MirzaNightModeKeysTest).
        super.onConfigurationChanged(newConfig)
    }

    /** Keep the keys clean: show only the incognito watermark when private mode is active. */
    override fun generateWatermark(): MutableList<Drawable> {
        val list = mutableListOf<Drawable>()
        if (suggest.isIncognitoMode) {
            ContextCompat.getDrawable(this, AskR.drawable.ic_watermark_incognito)?.let { list.add(it) }
        }
        return list
    }

    override fun onKey(
        primaryCode: Int,
        key: Keyboard.Key?,
        multiTapIndex: Int,
        nearByKeyCodes: IntArray?,
        fromUI: Boolean,
    ) {
        mirzaCheckComposingLost() // a field that dropped the composing region: before this key changes the word
        watchCaret(space = primaryCode == KeyCodes.SPACE) { onKeyHandled(primaryCode, key, multiTapIndex, nearByKeyCodes, fromUI) }
        writingHintAfterKey(primaryCode)
    }

    // ---- Writing hint (owner, 30 Dec 2026) ----

    private var writingHint: MirzaWritingHint.Hint? = null

    private fun writingHintAfterKey(primaryCode: Int) {
        // Shift, layout and other command keys leave the line; anything written or deleted takes it away.
        if (primaryCode <= 0 && primaryCode != KeyCodes.DELETE) return
        val previous = writingHint
        // Deleting may be the person fixing it by hand: not counted against the reminders.
        if (primaryCode == KeyCodes.DELETE) return dropWritingHint(passed = false)
        // The clipboard search and the idea box take the keys: nothing goes to the app's field.
        val next = if (clipSearch?.isOpen == true || ideaKind != null) null else nextWritingHint(primaryCode)
        // «خوبی ؟» and then its space: the same mistake, one reminder.
        if (previous != null && next != null && next.kind == previous.kind && next.old == previous.old + primaryCode.toChar()) {
            showWritingHint(next)
            return
        }
        dropWritingHint(passed = true)
        if (next != null) {
            showWritingHint(next)
            MirzaWritingHint.shown(next.kind)
        }
    }

    private fun nextWritingHint(primaryCode: Int): MirzaWritingHint.Hint? {
        if (!RemoteFlags.on(RemoteFlags.WRITING_HINT) || primaryCode.toChar() !in " .،؛؟!" || !MirzaTypoFix.persianActive) return null
        if (keepsNothing() || fieldDigits.field.kind != FieldKind.TEXT || appAskedNoSuggestions) return null
        // Before the field is read: nothing to find for someone who turned it off or muted every kind.
        if (MirzaWritingHint.Kind.entries.none { MirzaWritingHint.offers(this, it) }) return null
        val before = editConnection?.getTextBeforeCursor(WRITING_HINT_READ, 0) ?: return null
        return MirzaWritingHint.find(before)?.takeIf { MirzaWritingHint.offers(this, it.kind) }
    }

    private fun showWritingHint(hint: MirzaWritingHint.Hint) {
        val bar = topBar ?: return
        writingHint = hint
        bar.showHint(MirzaPrivateBar.row(this, resolvePalette(), MirzaWritingHint.text(hint), MirzaWritingHint.ROW_TAG,
            button = MirzaWritingHint.APPLY, second = MirzaWritingHint.CLOSE, onSecond = ::muteWritingHint) { applyWritingHint() })
    }

    /** [passed]: the person went on without it. */
    private fun dropWritingHint(passed: Boolean) {
        val hint = writingHint ?: return
        writingHint = null
        topBar?.showHint(null)
        if (passed) MirzaWritingHint.passed(this, hint.kind)
    }

    private fun applyWritingHint() {
        val hint = writingHint ?: return
        dropWritingHint(passed = false)
        if (currentComposedWord.typedWord.isNotEmpty()) return
        val ic = editConnection ?: return
        // The text may have changed since, or a word may be selected: then nothing is touched.
        val now = snapshot(hint.old.length) ?: return
        if (now.selStart != now.selEnd || !now.before.endsWith(hint.old)) return
        markExpectingSelectionUpdate()
        ic.beginBatchEdit()
        ic.deleteSurroundingText(hint.old.length, 0)
        ic.commitText(hint.new, 1)
        ic.endBatchEdit()
        mWordRevertLength = 0
        MirzaWritingHint.applied(this, hint.kind)
    }

    private fun muteWritingHint() {
        val hint = writingHint ?: return
        dropWritingHint(passed = false)
        MirzaWritingHint.mute(this, hint.kind)
        sayNotice(MirzaWritingHint.MUTED)
    }

    /** Runs [write]; after a space into an empty field, looks where the app left the caret. */
    private fun watchCaret(space: Boolean, write: () -> Unit) {
        mainHandler.removeCallbacks(caretCheck)
        spaceKeys++
        // Only a space into an empty field: anywhere else a caret near the start is the person's own tap.
        val atStart = lastSelEnd <= 0
        write()
        if (space && atStart) CARET_CHECKS_MS.forEach { mainHandler.postDelayed(caretCheck, it) }
    }

    /**
     * T3 Code takes a space as «accept my suggestion», puts its text in the field and may leave the caret after the first
     * letter (before its own fix; owner, 26 Dec 2026). A space just typed cannot itself leave one letter that
     * is no space before the caret and text after it, so then the caret goes to the end.
     */
    private fun caretToEndAfterSpace() {
        // Only where it was asked for (owner, 27 Dec 2026): T3 Code and its preview and dev builds.
        if (currentInputEditorInfo?.packageName?.startsWith(T3_CODE_PACKAGE) != true) return
        // Only a caret near the start can be this: typing further on costs no read.
        if (lastSelEnd > 1) return
        val ic = currentInputConnection ?: return
        val session = guardSession
        val key = spaceKeys
        beforeWordReader().execute {
            val before = runCatching { ic.getTextBeforeCursor(2, 0) }.getOrNull() ?: return@execute
            if (before.length != 1 || before[0].isWhitespace()) return@execute
            val after = runCatching { ic.getTextAfterCursor(CARET_LOOK_AHEAD, 0) }.getOrNull() ?: return@execute
            if (after.length < MIN_SWAPPED || after.length >= CARET_LOOK_AHEAD) return@execute
            mainHandler.post {
                if (session != guardSession || key != spaceKeys) return@post
                val end = before.length + after.length
                ic.setSelection(end, end)
            }
        }
    }

    /**
     * Monitoring (owner, 20 Dec 2026): what a person reaches for first after leaving the voice screen for the keys, so
     * a need the voice screen did not meet shows. Only the kind of key and the seconds; never the character itself.
     */
    private fun logFirstKeyAfterVoice(code: Int) {
        val since = voiceBackAt
        if (since == 0L) return
        voiceBackAt = 0L
        val ms = SystemClock.elapsedRealtime() - since
        if (ms > 120_000 || !countsTyping() || !QualityHub.consentOn(this)) return
        val kind = when {
            code == 32 -> "space"
            code == 10 || code == KeyCodes.ENTER -> "enter"
            code == KeyCodes.DELETE || code == KeyCodes.DELETE_WORD -> "delete"
            code == KeyCodes.MODE_SYMBOLS -> "symbols"
            code < 0 -> "key_$code"
            Character.isDigit(code) -> "digit"
            Character.isLetter(code) -> "letter"
            else -> "punctuation"
        }
        api.logTelemetry("voice_to_keys_next", mapOf("kind" to kind, "ms" to ms.toString()))
    }

    /** A button of the keyboard (emoji, clipboard, settings, …): the quality log as before, and the first use after the voice screen. */
    private fun ui(name: String) {
        quality?.uiAction(name)
        val since = voiceBackAt
        if (since == 0L) return
        voiceBackAt = 0L
        val ms = SystemClock.elapsedRealtime() - since
        if (ms > 120_000 || !countsTyping() || !QualityHub.consentOn(this)) return
        api.logTelemetry("voice_to_keys_next", mapOf("kind" to name, "ms" to ms.toString()))
    }

    private fun onKeyHandled(
        primaryCode: Int,
        key: Keyboard.Key?,
        multiTapIndex: Int,
        nearByKeyCodes: IntArray?,
        fromUI: Boolean,
    ) {
        layerKey = primaryCode
        // Any key ends the wait of a dot's correction; only a letter right after the dot takes the typed word back.
        val afterDot = dotCorrected
        dotCorrected = null
        logFirstKeyAfterVoice(primaryCode)
        // This key ends a slide from «۱۲۳» (read once; an early return below leaves the page as it is).
        val afterSlide = symbolsBySlide && primaryCode != KeyCodes.MODE_SYMBOLS
        if (afterSlide) symbolsBySlide = false
        // Spec ک۱: while the clipboard search is open, letters, space and backspace edit its query.
        clipSearch?.takeIf { it.isOpen }?.let { if (it.onKey(primaryCode)) return }
        // The idea box (owner, 20 Dec): while it is open, typing goes only into its buffer, never into the app's field.
        if (ideaKind != null && ideaKey(primaryCode)) return
        // Spec پ۱۶, پ۱۷: the code page's own keys, and a key pressed with Ctrl or Alt armed (two compares otherwise).
        // A key that writes: the words of a dictation written at its stop are the person's now (also a space or Enter,
        // and a key the code keys take).
        if (primaryCode > 0) voicePanel.personTyped()
        if (primaryCode == KeyCodes.MIRZA_NUMBER_PAGE) {
            // Only that it was opened: no field, no key.
            if (keyboardSwitcher.mirzaShowNumberPage(currentInputEditorInfo)) Monitoring.event(MirzaNumberPage.OPENED)
            return
        }
        if ((primaryCode <= MirzaCodeKeys.CODE_PAGE || modifiers.armed || codeOffered) && codeKey(primaryCode)) return
        if (primaryCode > 0) healPredictions("key")
        // A held backspace (owner, 15 and 26 Nov): this repeat deletes a letter, a word, or waits (constant time).
        val held = if (primaryCode == KeyCodes.DELETE) heldDelete.step(SystemClock.uptimeMillis(), fieldDigits.field.kind != FieldKind.PASSWORD) else MirzaHeldDelete.Step.LETTER
        if (held == MirzaHeldDelete.Step.SKIP) return
        // full_typing_daily (owner, 2 Dec): counts only, and nothing in private mode or a sensitive field.
        // The first-run funnel: the first word typed and ended by a space (owner, 2 Dec); not in a private or sensitive field.
        if (primaryCode == KeyCodes.SPACE && currentComposedWord.typedWord.isNotEmpty() && !keepsNothing() && !DirectBoot.locked(this)) // locked: its store is closed
            app.getmirza.qalam.FirstRun.of(funnelPrefs).step(app.getmirza.qalam.FirstRun.Step.FIRST_TYPED_WORD, app.getmirza.qalam.FirstRun.Result.DONE)
        if (countsTyping()) typingDaily().apply {
            keyAfterPick(delete = primaryCode == KeyCodes.DELETE)
            if (primaryCode > 0 && Character.isLetter(primaryCode)) typedLetter()
        }
        // The English model's offer: counts only, on this phone only ([MirzaEnglishOffer]).
        if (!keepsNothing()) MirzaEnglishOffer.key(primaryCode)
        updateBar.onTyping()
        occasionBar.onTyping()
        ratingBar.onTyping()
        englishOffer.onTyping()
        if (primaryCode == KeyCodes.DELETE && !keepsNothing()) MirzaRatingStore.recordDeleted(this)
        lmAsk++ // a model answer on its way was for the text before this key
        spaceSlide.forget()
        if (primaryCode > 0) topBar?.onTyped() // a typed letter or space brings the suggestions back (owner, 26 Nov)
        digitUndo = null
        if (afterDot != null && primaryCode > 0 && Character.isLetter(primaryCode)) restoreDotCorrected(afterDot)
        if (primaryCode > 0 || primaryCode in DELETE_KEYS) ownWordsEditAtCursor() else if (primaryCode !in NON_EDITING_KEYS) clearOwnWords()
        // Before any delete: a swiped or picked word goes whole on this key (the branches below return early).
        if (primaryCode == KeyCodes.DELETE || primaryCode == KeyCodes.DELETE_WORD) {
            if (keepsNothing()) redo.reset() else redo.erasing(currentComposedWord.typedWord.toString(), SystemClock.elapsedRealtime(),
                wholeWord = primaryCode == KeyCodes.DELETE_WORD) { editConnection?.getTextBeforeCursor(64, 0) }
        }
        when (primaryCode) {
            KeyCodes.VOICE_INPUT -> {
                switchToVoice()
                voicePanel.startListening()
                return
            }
            KeyCodes.SETTINGS -> {
                openMirzaSettings()
                return
            }
            KeyCodes.DELETE -> if (deleteWholeWord() || deleteMarkedParenthesis() || (held == MirzaHeldDelete.Step.WORD && deleteHeldWord())) {
                touchWordStart = false
                pushTouchContext()
                clip?.onTyping()
                shots?.shots?.onTyping()
                syncTopBarVisibility()
                return
            }
        }
        // Another key ends the whole-word backspace; a separator may start a new one (an auto-correction).
        if (primaryCode != KeyCodes.DELETE) lastWord.clear()
        countKey(primaryCode)
        voiceFix.keyed()
        // Enter is not typing: a fresh copy stays offered after it (owner, 8 Dec), and one typing moved aside returns.
        if (primaryCode != KeyCodes.ENTER) clip?.onTyping() else clip?.onEnter()
        shots?.shots?.onTyping()
        // The Persian number row types the digit it shows (ع۱); its long press is the person's choice (ع۲).
        val letters = if (isInAlphabetKeyboardMode) currentKeyboard else null
        val code0 = fieldDigits.onKey(primaryCode, key, letters, privateNow() || codeOn) {
            // D-4: the field is read once per number, at its first digit (emulator: median 1.7 ms, p95 8.6 ms per
            // read); the next digits of the same run are known to follow a digit. Timed in debug builds.
            if (digitRunOpen) return@onKey DIGIT_BEFORE
            val t = SystemClock.elapsedRealtimeNanos()
            currentInputConnection?.getTextBeforeCursor(2, 0).also {
                if (app.getmirza.keyboard.BuildConfig.DEBUG) android.util.Log.d("MirzaDigitIpc", "us=${(SystemClock.elapsedRealtimeNanos() - t) / 1000}")
            }
        }
        // پ۱۴ (owner, 11 Dec 2026, after test build alpha3): each bracket key writes what its label means, «(» U+0028 and
        // «)» U+0029. One exception: on the Persian keys, the key «)» pressed at the start of a line opens, U+0028.
        // The same for «[ ]», «{ }», «< >» and the guillemets ([MirzaParentheses.isBracket]; Ali, 11 Dec 2026).
        val isBracketKey = MirzaParentheses.isBracket(primaryCode)
        val parenLook = if (MirzaParentheses.isBracket(code0)) lazy(LazyThreadSafetyMode.NONE) { snapshot(PAREN_LOOK) } else null
        // Owner, 12 Dec 2026 (alpha15 on his phone): on the Persian keys the glyph drawn is the glyph on the key. After a
        // right-to-left letter the bracket is drawn mirrored, so the key stores the other bracket of its pair; the
        // guesses below (line start, opens after a space, a smiley) are for the other places only.
        val bracketBranch = when {
            parenLook == null || !persianBracketKeys() -> MirzaBracketDiagnostic.BRANCH_ELSE
            drawnRightToLeft(parenLook) -> MirzaBracketDiagnostic.BRANCH_RTL_GLYPH
            // Owner, 22 Dec 2026: a line with no letter yet; each key of a pair stores its own bracket ([MirzaParentheses.mirrorsOnBareLine]).
            MirzaParentheses.mirrorsOnBareLine(code0) && onBareLine(parenLook) -> MirzaBracketDiagnostic.BRANCH_LINE_START
            !MirzaParentheses.onlyCloses(code0) -> MirzaBracketDiagnostic.BRANCH_ELSE
            opensAfterSpace(parenLook, code0) -> MirzaBracketDiagnostic.BRANCH_OPENS
            else -> MirzaBracketDiagnostic.BRANCH_ELSE
        }
        val identity = when (bracketBranch) {
            MirzaBracketDiagnostic.BRANCH_ELSE -> code0
            MirzaBracketDiagnostic.BRANCH_OPENS -> MirzaParentheses.openingOf(code0)
            else -> MirzaParentheses.mirrorOf(code0) // at a line's start the mirror of a closing bracket is its opening one
        }
        // Rule 3 (a closing bracket after a space joins the word before it) only when one of its kind is open on the line:
        // after a right-to-left letter the key «(» stores a closing bracket also where nothing is open.
        if (isBracketKey) bracketMayJoin = bracketBranch != MirzaBracketDiagnostic.BRANCH_RTL_GLYPH ||
            !MirzaParentheses.isClosing(identity) || MirzaParentheses.openOnLine(parenLook?.value?.before ?: "", identity)
        // A beta test build logs what the key did (read before the key: the lazy read is the one the rules used).
        val bracketLog = isBracketKey && MirzaBracketDiagnostic.logOn
        val logComposing = bracketLog && currentComposedWord.typedWord.isNotEmpty()
        val logLook = if (bracketLog) parenLook?.value ?: snapshot(PAREN_LOOK) else null
        val logRead = when { !bracketLog -> ""; logLook == null -> "none"; logLook.selStart != logLook.selEnd -> "range"; else -> "ok" }
        stretchMark = null
        if (isBracketKey) { bracketKey = identity; bracketAt = -1; bracketMarkAt = -1 }
        else if (primaryCode > 0 || primaryCode in DELETE_KEYS) bracketKey = 0
        val parenChoice = if (MirzaParentheses.isBracket(identity)) parenChoice(identity, parenLook) else null
        val code = if (parenChoice != null) MirzaParentheses.written(identity, parenChoice.swapped) else identity
        if (isBracketKey) { pressedBracket = primaryCode; writtenBracket = code }
        if (parenOpened && code > 0) markOpenedLine(MirzaParentheses.isLeftToRightLetter(code)) // پ۱۴
        if (code > 0) wordStartsFromKeys(code)
        else if (primaryCode == KeyCodes.DELETE && beforeWordLazy.isInitialized()) beforeWord.wordEdited()
        // Where the bracket goes (review of 2aae5827): a field that answers reads late shows the text before the key, so
        // the read-back below trusts only a cursor one place on. With a word being typed the late text ends in a letter.
        val bracketFrom = when {
            !isBracketKey -> BRACKET_FROM_UNKNOWN
            currentComposedWord.typedWord.isNotEmpty() -> BRACKET_FROM_WORD
            // The one read serves the English keys too (review of alpha17, finding 3): the flip memory needs the line.
            parenLook != null -> parenLook.value?.selStart ?: BRACKET_FROM_UNKNOWN
            else -> snapshot(0)?.selStart ?: BRACKET_FROM_UNKNOWN
        }
        // Owner, 13 Dec 2026 (alpha16): one commit per bracket key. The mark the rules chose goes in the commit of the
        // bracket; an app learned to flip a bracket (this run of the keyboard, [hostFlips]) gets the pre-mirrored one.
        val commitsBracket = isBracketKey && code > 0
        val bracketMark = if (commitsBracket) parenChoice?.mark else null
        val flipKey = if (commitsBracket && MirzaParentheses.mirrorOf(code) != code) flipKeyOf(parenLook, bracketMark != null) else null
        val preMirrored = flipKey != null && hostFlips[flipKey] == true
        handlingKey = true
        mMirzaSeparatorWritten = 0
        mMirzaCommitFor = if (commitsBracket) code else 0
        mMirzaCommitAs = if (preMirrored) MirzaParentheses.mirrorOf(code) else 0
        mMirzaCommitMark = bracketMark ?: 0.toChar()
        try {
            super.onKey(code, key, multiTapIndex, if (code == primaryCode) nearByKeyCodes else intArrayOf(code), fromUI)
        } finally {
            mMirzaCommitFor = 0; mMirzaCommitAs = 0; mMirzaCommitMark = 0.toChar()
            handlingKey = false
            mixedKeptAsTyped = false // asked inside the key only (spec پ۷)
            // The separator that ends a fenced word is itself handled inside the fence (C2 review 2, finding 5). A
            // half-space or a vowel mark is part of the word: the fence goes on.
            if (code > 0 && !MirzaOwnWords.isWordChar(code)) privacyFence = false
            if (primaryCode > 0 || primaryCode in DELETE_KEYS) spaceTyped = primaryCode == KeyCodes.SPACE
        }
        // Owner's phone, 12 Dec 2026 (alpha14, Telegram and Bale): such an app mirrors a bracket right after it is committed
        // in a line that has right-to-left letters. The bracket the rules chose is read back before anything else reads
        // it (the mark below, the undo of a correction) and written once more where the app flipped it.
        val engineWrote = commitsBracket && mMirzaSeparatorWritten == code
        bracketEdits = if (isBracketKey) mMirzaSeparatorEdits else 0
        val markWentIn = engineWrote && bracketMark != null && mMirzaSeparatorMarked
        val host = if (engineWrote) keepWrittenBracket(code, mMirzaSeparatorSpaceAfter, bracketFrom, if (markWentIn) bracketMark else null, preMirrored, flipKey)
            else MirzaBracketDiagnostic.Host.UNCHECKED
        // The mark right after the bracket of an auto-corrected word: the engine's undo of the correction takes it too.
        // It went in the bracket's own commit when the engine wrote both; otherwise it is written now (a second edit).
        val markedAfterWord = if (markWentIn) noteCommittedMark(bracketMark!!, mMirzaSeparatorSpaceAfter)
            else parenChoice?.mark?.let { markClosedStretch(code.toChar(), it) } == true
        if (markedAfterWord && mWordRevertLength > 0) mWordRevertLength += 1
        if (bracketLog) logBracket(key, primaryCode, "${code.toChar()}${stretchMark ?: ""}", bracketBranch, logComposing, logRead, logLook?.before, host, bracketEdits)
        digitRunOpen = code in 1 until 0x10000 && Digits.isDigit(code.toChar())
        // Enter on a symbols page goes back to the letters, as on Samsung (owner, 28 Nov). The code page (lines of code)
        // and the number pads stay. A colon after a digit too (owner, 10 Dec, Hamidi's «۲۲:۵۲»), when the letters have
        // a Persian number row: the next digits come from it, while the symbols page keeps its Latin digits. Owner, 17 Dec
        // 2026 («۲-3» came out mixed): every sign that sits between numbers, and only when this page's digits are not the
        // shape of the digit before the sign (with the same digits in both places the page stays).
        if ((primaryCode == KeyCodes.ENTER || (primaryCode in NUMBER_SIGNS && !numberPageOpen && signNeedsLetterDigits(primaryCode.toChar()))) && !isInAlphabetKeyboardMode && !codePageOpen && fieldDigits.field.kind !in PAD_KINDS) {
            onKey(KeyCodes.KEYBOARD_MODE_CHANGE, null, 0, intArrayOf(KeyCodes.KEYBOARD_MODE_CHANGE), true)
        }
        if (afterSlide) lettersAfterSlide(primaryCode)
        if (code != primaryCode || (code < 0x10000 && Digits.isDigit(code.toChar()))) {
            Digits.shapeOf(code.toChar())?.let { shape -> digitAsk++; labelDigitRow(letters, fieldDigits.shapeAfterDigit(shape, letters)) }
        }
        if (toneLearns()) { if (code > 0) tone.key(code) else if (primaryCode == KeyCodes.DELETE) tone.delete() } // K3, constant time
        // A6: a separator starts a word; a backspace leaves unknown what is before the cursor.
        if (code > 0) touchWordStart = !MirzaOwnWords.isWordChar(code) else if (primaryCode == KeyCodes.DELETE) touchWordStart = false
        learnTouchDrift(primaryCode, code)
        pushTouchContext()
        // After the first backspace (an auto-correction undone, or a normal delete) the next ones delete letters.
        if (primaryCode == KeyCodes.DELETE) lastWord.clear()
        // A correction made by this key is bound to what is in the field now, or dropped (B1).
        else if (lastWord.origin == MirzaLastWord.Origin.CORRECTED) {
            if (mWordRevertLength > 0) lastWord.bindCorrection(mWordRevertLength, inputSession, snapshot(mWordRevertLength), marked = markedAfterWord)
            else lastWord.clear()
            recordOwnWord()
        }
        syncTopBarVisibility()
    }

    // ---- Probability-sized touch areas (A6, spec پ۴ج) ------------------------------------------------------------

    /** The cursor follows a separator or the start of the field, so an empty word is the start of a word. */
    private var touchWordStart = false

    /** Step 1 (owner, 6 Dec 2026): learns the thumb drift from «letter, backspace, neighbouring letter»; local only. */
    private fun learnTouchDrift(primaryCode: Int, code: Int) {
        if (keepsNothing()) return
        val drift = MirzaTouchDrift.shared
        val now = SystemClock.uptimeMillis()
        when {
            primaryCode == KeyCodes.DELETE -> drift.onDelete(now)
            code > 0 && primaryCode > 0 && Character.isLetter(primaryCode) -> {
                val t = MirzaTouchDrift.Touch(MirzaTouchAreas.sLastTouchX, MirzaTouchAreas.sLastTouchY, MirzaTouchAreas.sLastKeyX, MirzaTouchAreas.sLastKeyY, MirzaTouchAreas.sLastKeyW, MirzaTouchAreas.sLastKeyH)
                val learned = drift.onLetter(primaryCode, t, now)
                if (t.keyW > 0) drift.publish(t.keyW, t.keyH) // also applies a drift loaded from the preferences
                if (learned && drift.samples % 8 == 0 && !DirectBoot.locked(this)) drift.save(this) // before the first unlock its file is closed
            }
            else -> drift.onOther()
        }
    }

    /** The letters before the cursor in the composed word, for the next touch (never read on the touch path). */
    private fun pushTouchContext() {
        MirzaTouchBias.shared.setContext(currentComposedWord.typedWord, currentComposedWord.cursorPosition(), touchWordStart)
        askTouchLm()
    }

    /** Counts the touch contexts pushed: the model's next letters are kept only for the last one. */
    @Volatile private var touchAsk = 0

    /**
     * The next-word model's next letters for the touch areas ([MirzaTouchBias.setModelRow]): asked on its worker after
     * the context is pushed; until the answer comes (and where the model may not read the text: [lmAllowedHere]) the
     * touch areas use the letter table alone.
     */
    private fun askTouchLm() {
        val ask = ++touchAsk
        val bias = MirzaTouchBias.shared
        val ready = MirzaNextWordLm.ready()
        val word = currentComposedWord.typedWord.let { it.subSequence(0, currentComposedWord.cursorPosition().coerceIn(0, it.length)).toString() }
        val language = bias.table?.language(bias.language)
        if (ready == null || language == null || bias.language != "fa" || !lmAllowedHere() || (word.isEmpty() && !touchWordStart) || ownWordRestarting != null) {
            bias.setModelRow(null, null)
            return
        }
        val (gen, lm) = ready
        val prefix = MirzaNextWordLm.prefix(word) ?: return bias.setModelRow(null, null)
        val ic = currentInputConnection ?: return
        val asked = MirzaNextWordLm.LOOK_BEHIND + word.length
        val cut = privateInSession
        MirzaNextWordLm.worker.execute {
            if (ask != touchAsk || !MirzaNextWordLm.isCurrent(gen)) return@execute
            val before = runCatching { ic.getTextBeforeCursor(asked, 0) }.getOrNull() ?: return@execute
            val context = MirzaNextWordLm.context(before, word, cut = before.length >= asked)?.let { if (cut) emptyList() else it } ?: return@execute
            val row = runCatching { MirzaTouchBias.nextLetters(language, prefix, lm.completions(context, prefix)) }.getOrNull() ?: return@execute
            mainHandler.post { if (ask == touchAsk && MirzaNextWordLm.isCurrent(gen)) bias.setModelRow(word, row) }
        }
    }

    override fun onPress(primaryCode: Int) {
        if (primaryCode == KeyCodes.DELETE) heldDelete.press(SystemClock.uptimeMillis(), MirzaDeleteSpeed.speed())
        MirzaTouchBias.shared.pressDown()
        super.onPress(primaryCode)
    }

    override fun onRelease(primaryCode: Int) {
        if (primaryCode == KeyCodes.DELETE) heldDelete.release()
        // Case 14: the engine matches the release with the code it handled (the stored bracket), not the key pressed.
        val handled = if (primaryCode == pressedBracket) writtenBracket else primaryCode
        if (primaryCode == pressedBracket) pressedBracket = 0
        super.onRelease(handled)
        MirzaTouchBias.shared.pressUp()
    }

    /** A6: a long press that acted (a popup, a long-press code) took the key's press; no release comes for it. */
    override fun onLongPressDone(key: Keyboard.Key) {
        super.onLongPressDone(key)
        if (!key.repeatable) MirzaTouchBias.shared.pressUp()
    }

    // ---- My own word on the cursor (spec پ۴الف) ---------------------------------------------------------------------

    /** A correction bound to the field ([MirzaLastWord.bindCorrection]): its word and place, outside private mode. */
    private fun recordOwnWord() {
        if (lastWord.origin != MirzaLastWord.Origin.CORRECTED || lastWord.end < 0 || privateNow()) return
        // The separator after the word, and the direction mark after a closing bracket (review of 0f179489).
        val written = lastWord.text.trimEnd(MirzaParentheses.RLM, MirzaParentheses.LRM).dropLast(1)
        ownWords.record(lastWord.typed, written, lastWord.end - lastWord.text.length, inputSession, lastWord.typedFromKeys)
        // The field up to the cursor as the keyboard knows it now: every later report is compared with it (R1).
        ownWords.measured(ownWordsTextBefore())
    }

    /** The keyboard is about to write at the cursor (last known, no read of the field on the key path). */
    private fun ownWordsEditAtCursor() {
        if (!ownWords.isEmpty) ownWords.editAt(minOf(mGlobalSelectionStartPositionDangerous, mGlobalCursorPositionDangerous))
    }

    private fun clearOwnWords() {
        ownWords.clear()
        ownWordOffer = null
    }

    // ---- What the keyboard itself writes (wave 2b review O-1, X-1) --------------------------------------------------

    /** The keyboard edited the field since the last selection report (the digit run, D-4). */
    private var ownEditSinceReport = false
    /** Characters the keyboard's own edits deleted since the last report: their place moves back that far. */
    private var pendingDeleted = 0
    /** A composing region the keyboard marked since the last report: a following write replaces text from there. */
    private var pendingRegion = Int.MAX_VALUE
    private var connectionTarget: android.view.inputmethod.InputConnection? = null
    private var connectionWrapper: android.view.inputmethod.InputConnection? = null

    /**
     * The connection the engine and Mirza write through (review R3): the app's own connection, with each edit noted
     * first ([noteOwnEdit]). The framework accessor [getCurrentInputConnection] is left as it is.
     */
    override fun getEditConnection(): android.view.inputmethod.InputConnection? {
        if (clipSearch?.isOpen == true) return null // ک۱: a swipe or the engine writes nothing into the field meanwhile
        val target = super.getEditConnection() ?: return null // the engine's own noting of the cursor (س۲) stays
        if (target !== connectionTarget) {
            connectionTarget = target
            // Bank Melli's app doubles a composing word ([MirzaPlainTextConnection]).
            val plain = currentInputEditorInfo?.packageName == "ir.bmi.bam.nativeweb"
            connectionWrapper = OwnEditConnection(if (plain) MirzaPlainTextConnection(target) else target, ::noteOwnEdit)
        }
        return connectionWrapper
    }

    /** The framework's own key sending (sendKeyChar) writes through the app's connection: noted here (R3). */
    override fun sendKeyChar(charCode: Char) {
        noteOwnEdit(OwnEditConnection.Kind.INSERT, 0)
        super.sendKeyChar(charCode)
    }

    /**
     * The keyboard is about to change the field: where it may change it, from what the engine last heard of the
     * selection and the word being composed, minus what was deleted since (a lower bound; a wrong guess only drops more).
     */
    private fun noteOwnEdit(kind: OwnEditConnection.Kind, count: Int) {
        ownEditSinceReport = true
        val sel = minOf(mGlobalSelectionStartPositionDangerous, mGlobalCursorPositionDangerous)
        val composing = mGlobalCandidateStartPositionDangerous.takeIf { it >= 0 } ?: sel
        val at = minOf(sel, composing) - pendingDeleted
        when (kind) {
            OwnEditConnection.Kind.SELECT -> ownWords.ownEdit(Int.MAX_VALUE)
            // Marking a region changes no text; the write that follows replaces from its start.
            OwnEditConnection.Kind.REGION -> { pendingRegion = minOf(pendingRegion, count); ownWords.ownEdit(Int.MAX_VALUE) }
            OwnEditConnection.Kind.INSERT -> ownWords.ownEdit(minOf(at, pendingRegion))
            OwnEditConnection.Kind.DELETE -> { ownWords.ownEdit(at - count); pendingDeleted += count }
            OwnEditConnection.Kind.AT -> ownWords.ownEdit(count)
            // The app pastes, cuts, undoes or sends: what it writes was not typed here (R4).
            OwnEditConnection.Kind.ANYWHERE -> { ownWords.ownEdit(0); endTypedState() }
        }
    }

    /**
     * The text from the field's start to the cursor for the own-word check after the keyboard's own edit (R1): one
     * read, cheaper than the whole field (emulator: the whole-field read cost a median of 5 ms). Asked for more than
     * the limit, an answer shorter than that starts at the field's start; a longer field gives null.
     */
    private fun ownWordsTextBefore(): CharSequence? {
        val ic = currentInputConnection ?: return null
        val t = SystemClock.elapsedRealtimeNanos()
        return runCatching { ic.getTextBeforeCursor(OWN_WORDS_TEXT_LIMIT + 1, 0)?.takeIf { it.length <= OWN_WORDS_TEXT_LIMIT } }.getOrNull().also {
            if (app.getmirza.keyboard.BuildConfig.DEBUG) android.util.Log.d("MirzaOwnWordRead", "before us=${(SystemClock.elapsedRealtimeNanos() - t) / 1000}")
        }
    }

    /** One read of the field's whole text for the own-word check (R1); null when the app does not say or it is long. */
    private fun ownWordsText(): CharSequence? {
        val ic = editConnection ?: return null
        val t = SystemClock.elapsedRealtimeNanos()
        return runCatching {
            val e = ic.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = OWN_WORDS_TEXT_LIMIT }, 0) ?: return@runCatching null
            val text = e.text ?: return@runCatching null
            text.takeIf { e.startOffset == 0 && it.length <= OWN_WORDS_TEXT_LIMIT }
        }.getOrNull().also {
            if (app.getmirza.keyboard.BuildConfig.DEBUG) android.util.Log.d("MirzaOwnWordRead", "us=${(SystemClock.elapsedRealtimeNanos() - t) / 1000}")
        }
    }

    /** What only holds while the person types: the whole-word backspace, the undo of a correction, the digit run. */
    private fun endTypedState() {
        words?.notFromKeys() // a paste, an emoji, a conversion: what follows is not a word from the keys (spec ا۶)
        digitUndo = null
        digitRunOpen = false
        lastWord.clear()
        mWordRevertLength = 0
        parenOpened = false // پ۱۴: what follows the parenthesis was not typed
    }

    /** One checked read of the selection now, as a range; null when the app does not say. */
    private fun selectionNow(): IntRange? = snapshot(0)?.let { it.selStart..it.selEnd }

    /**
     * X-1: the keyboard is about to change the field in a way the person did not type (paste, digit conversion, emoji,
     * voice, «مرتب کن» / «برگردان», a restored own word). The whole-word backspace and the undo of a correction end;
     * the own-word records before [range] stay, the rest go; without a checked [range] they all go. A restore of
     * [restoring] instead moves the later records by exactly its length change.
     */
    private fun beforeKeyboardEdit(range: IntRange?, restoring: MirzaOwnWords.Change? = null, exact: Boolean = false) {
        offlineTidyFresh = false
        endTypedState()
        voiceFix.edited()
        ownWordOffer = null
        when {
            restoring != null -> ownWords.restored(restoring, exact)
            range != null && range.first >= 0 -> ownWords.editAt(range.first)
            else -> ownWords.clear()
        }
    }

    /**
     * One coherent read around the cursor for [MirzaOwnWords.at]: Android 12+ answers in one call; older phones use the
     * extracted text. Null when the app does not answer or does not know the offsets.
     */
    private fun ownWordField(): MirzaOwnWords.Field? {
        val ic = editConnection ?: return null
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                ic.getSurroundingText(OWN_WORD_AROUND, OWN_WORD_AROUND, 0)?.takeIf { it.offset >= 0 }?.let { st ->
                    val a = st.selectionStart
                    val b = st.selectionEnd
                    if (a < 0 || b < a || b > st.text.length) return@runCatching null
                    // A short reply does not prove the field ends there (O-1): [ownWordAtCursor] checks a word at its end.
                    return@runCatching MirzaOwnWords.Field(st.text, st.offset, st.offset + a, st.offset + b, false)
                }
            }
            val e = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return@runCatching null
            val text = e.text ?: return@runCatching null
            val a = e.selectionStart
            val b = e.selectionEnd
            if (e.startOffset < 0 || a < 0 || b < a || b > text.length) return@runCatching null
            MirzaOwnWords.Field(text, e.startOffset, e.startOffset + a, e.startOffset + b, false)
        }.getOrNull()
    }

    /**
     * The change whose written word the cursor is on, checked twice (V2 review 1, findings 2 and 4). One read around
     * the cursor finds it. Only then: a word at that read's end needs one short read after the cursor that ends exactly
     * at the word's end (the field ends there); and one read of the whole field ([full], else read now) must still hold
     * the text the keyboard verified and agree with the first read. Anything else: null.
     */
    private fun ownWordAtCursor(full: CharSequence? = null): MirzaOwnWords.Change? {
        if (ownWords.isEmpty || privateNow()) return null
        val ic = editConnection ?: return null
        val f = ownWordField() ?: return ownWordRefused("no read")
        val sure = ownWords.at(f, inputSession)
        val change = sure ?: ownWords.at(f.copy(toFieldEnd = true), inputSession) ?: return ownWordRefused("no word")
        if (sure == null) {
            val rest = change.written.substring(f.selEnd - change.start)
            val after = runCatching { ic.getTextAfterCursor(rest.length + 1, 0) }.getOrNull() ?: return ownWordRefused("no after")
            if (after.toString() != rest) return ownWordRefused("not the end")
        }
        val whole = (full ?: ownWordsText())?.toString() ?: return ownWordRefused("no whole")
        if (!ownWords.confirms(whole)) return ownWordRefused("changed")
        if (!whole.regionMatches(f.offset, f.text.toString(), 0, f.text.length)) return ownWordRefused("reads differ")
        return change
    }

    /** Debug builds only: why no own word is offered (a reason, never the text). */
    private fun ownWordRefused(reason: String): MirzaOwnWords.Change? {
        if (app.getmirza.keyboard.BuildConfig.DEBUG) android.util.Log.d("MirzaOwnWordRead", "refused: $reason")
        return null
    }

    /** Inside the engine's restart on the word the cursor moved onto: the model offers other words for that place. */
    private var restartingWord = false
    /** That word and the cursor's place in it: while both hold, a pick replaces the word where it stands. */
    private var cursorWord: Pair<String, Int>? = null

    /**
     * A space, or a mark that takes none before it, already follows the word being written: a pick adds no second one.
     * A new line after it counts only for a word the cursor moved onto ([atCursor]); while writing, the space is wanted.
     */
    private fun wordIsFollowed(atCursor: Boolean): Boolean {
        val rest = currentComposedWord.typedWord.length - currentComposedWord.cursorPosition()
        val after = editConnection?.getTextAfterCursor(rest + 1, 0) ?: return false
        val next = after.getOrNull(rest.coerceAtLeast(0)) ?: return false
        return next in " \u00a0،.؛:؟!,;?)]}»" || (atCursor && next == '\n')
    }

    /** The engine restarts suggestions on the word at the cursor: the typed word of a change there joins them. */
    private val wordAtOpen = Runnable {
        val ic = editConnection ?: return@Runnable
        // Typing that already started is left alone, and so is a selection.
        if (currentComposedWord.typedWord.isNotEmpty()) return@Runnable
        if (!ic.getSelectedText(0).isNullOrEmpty()) return@Runnable offerForSelection()
        if (!RemoteFlags.on(RemoteFlags.WORD_AT_OPEN)) return@Runnable
        // Only a cursor inside a word, as a tap on it leaves it. At a word's end (a draft, a field just opened) the bar
        // keeps its paste chip, update line and buttons. One character each side: the field is not read further.
        fun letter(text: CharSequence?, last: Boolean) = !text.isNullOrEmpty() && !isWordSeparator((if (last) text.last() else text.first()).code)
        if (!letter(ic.getTextBeforeCursor(1, 0), true) || !letter(ic.getTextAfterCursor(1, 0), false)) return@Runnable
        // A new session has no report yet, and the engine places the word from the last one: ask the field.
        val at = selectionNow()?.takeIf { it.first == it.last } ?: return@Runnable
        mGlobalSelectionStartPositionDangerous = at.first
        mGlobalCursorPositionDangerous = at.last
        // The field's start as it was at the first open may be stale: with it the bar keeps the tools over the words.
        cursorAtStart = false
        performRestartWordSuggestion(ic)
    }

    /** The word the strip is offering replacements for, while the person has it selected. */
    private var selectedWord: String? = null
    private val selectionOffer = Runnable { offerForSelection() }

    /** A whole word selected (owner, 31 Dec 2026: select the misspelled word and pick the right one). Nothing is
     *  composed or moved: the selection stays as the person made it, and typing over it works as before. */
    private fun offerForSelection() {
        if (!RemoteFlags.on(RemoteFlags.WORD_SELECTED) || fieldDigits.field.kind == FieldKind.PASSWORD) return
        val ic = editConnection ?: return
        val word = ic.getSelectedText(0)?.toString() ?: return
        fun letter(c: Char) = c == '\u200c' || !isWordSeparator(c.code)
        if (word.length !in 2..MAX_SELECTED || !word.all(::letter)) return
        // A part of a longer word is not replaced.
        if (ic.getTextBeforeCursor(1, 0)?.lastOrNull()?.let(::letter) == true) return
        if (ic.getTextAfterCursor(1, 0)?.firstOrNull()?.let(::letter) == true) return
        val list = mirzaSuggestionsFor(word)
        if (list.none { it.toString() != word }) return
        lmAsk++
        selectedWord = word
        super.setSuggestions(list, -1)
        topBar?.setSuggestionsVisible(MirzaTopBarPolicy.showSuggestions(list.size, false))
        syncTopBarVisibility()
        Monitoring.event(SELECTED_WORD_EVENT, mapOf("result" to "shown"))
    }

    /** The paste chip that typing moved aside comes back to an emptied field. */
    private fun offerPasteAgainIfEmpty() {
        val c = clip ?: return
        if (!c.chip.isTypedOver) return
        val ic = editConnection ?: return
        // An empty answer on both sides; no answer (null) says nothing.
        if (ic.getTextBeforeCursor(1, 0)?.isEmpty() == true && ic.getTextAfterCursor(1, 0)?.isEmpty() == true) c.onFieldEmpty()
    }

    override fun performRestartWordSuggestion(ic: android.view.inputmethod.InputConnection) {
        ownWordOffer = null
        beforeWord.reset()
        words?.notFromKeys() // the word at the cursor may be pasted text (spec ا۶)
        // One privacy rule for the offer and the tap (O-2): nothing in private mode.
        ownWordRestarting = if (spaceSlide.active) null else ownWordAtCursor() // A7: read once after a slide
        cursorWord = null
        restartingWord = true
        try {
            super.performRestartWordSuggestion(ic)
            val word = currentComposedWord.typedWord.toString()
            if (word.isNotEmpty()) cursorWord = word to currentComposedWord.cursorPosition()
        } finally {
            restartingWord = false
            ownWordRestarting = null
            pushTouchContext()
        }
    }

    /**
     * The person tapped their own word: it replaces the written word at its recorded place, checked again in one read
     * of the field just now. Any mismatch, no reply or a refused edit leaves the text as it is.
     */
    private fun restoreOwnWord(change: MirzaOwnWords.Change) {
        val ic = editConnection ?: return
        val full = ownWordsText()?.toString() ?: return clearSuggestions()
        if (ownWordAtCursor(full) != change) return clearSuggestions()
        // Nothing else of the keyboard is waiting for a report: the text after the restore is known exactly (R1).
        val clean = !ownWords.hasPending
        lastWord.clear()
        mWordRevertLength = 0
        // A word «مرتب کن» changed (V2): written only into the field just read, checked again in the batch and after.
        if (change.tidy) {
            abortCorrectionAndResetPredictionState(false)
            return writeInField(full, change.start, change.end, change.typed) { result ->
                when (result) {
                    MirzaRangeEdit.FieldResult.NOT_WRITTEN -> clearSuggestions()
                    MirzaRangeEdit.FieldResult.UNSURE -> {
                        tidyUndo = null
                        beforeKeyboardEdit(null)
                    }
                    MirzaRangeEdit.FieldResult.VERIFIED -> {
                        beforeKeyboardEdit(null, restoring = change, exact = clean)
                        // «برگردان» follows it; the server's change teaches the typing nothing.
                        tidyUndo?.restored(change, full)
                    }
                }
            }
        }
        ic.beginBatchEdit()
        abortCorrectionAndResetPredictionState(false)
        val replaced = ic.setComposingRegion(change.start, change.end) && ic.setComposingText(change.typed, 1)
        ic.finishComposingText()
        ic.endBatchEdit()
        if (!replaced) return
        beforeKeyboardEdit(null, restoring = change, exact = clean)
        if (privateNow()) return
        // The same signal as a backspace restore (spec پ۴): restored twice, never corrected again. A word picked from
        // the bar as typed is learned (D2).
        quality?.confirmedRestore()
        restoredStore.restored(change.typed)
        learn(change.typed)
        // The record holds only words the keys typed and the keyboard corrected, so this one may be reported.
        if (mayReportWord()) words?.reportRestore(change.typed, change.written.trim(), change.fromKeys, fieldDigits.field.kind, privateNow())
    }

    // ---- Backspace after a word written in one action (spec پ۴, پ۴ب) -------------------------------------------------

    /**
     * One coherent read of the field: up to [before] characters before the cursor and the selection, in field offsets
     * (B1). Android 12+ answers in one call; older phones use the extracted text. Null when the app does not answer
     * or does not know the offsets: callers then do an ordinary backspace.
     */
    private fun snapshot(before: Int): MirzaLastWord.Snapshot? {
        val ic = editConnection ?: return null
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                ic.getSurroundingText(before, 0, 0)?.takeIf { it.offset >= 0 }?.let { st ->
                    val a = st.selectionStart
                    val b = st.selectionEnd
                    if (a < 0 || b < a || b > st.text.length) return@runCatching null
                    return@runCatching MirzaLastWord.Snapshot(st.text.subSequence(0, a), st.offset + a, st.offset + b)
                }
            }
            val e = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return@runCatching null
            val text = e.text ?: return@runCatching null
            val a = e.selectionStart
            val b = e.selectionEnd
            if (e.startOffset < 0 || a < 0 || b < a || b > text.length) return@runCatching null
            MirzaLastWord.Snapshot(text.subSequence(maxOf(0, a - before), a), e.startOffset + a, e.startOffset + b)
        }.getOrNull()
    }

    /**
     * Text the person did not type as the tracked word is about to go in (paste, voice, «مرتب کن», emoji): the
     * whole-word delete and the undo of a correction end here (X1).
     */
    private fun foreignInsert() = beforeKeyboardEdit(selectionNow())

    /** Text from a key's popup, quick text or the emoji page goes in at the cursor (R4: one checked read of where). */
    override fun onText(key: Keyboard.Key?, text: CharSequence?) {
        clipSearch?.takeIf { it.isOpen }?.let { if (text != null) it.onText(text); return }
        if (ideaKind != null) { if (text != null) ideaAppend(text.toString()); return }
        dropWritingHint(passed = false) // an emoji or a popup's text went in after the mistake
        dotCorrected = null
        mirzaCheckComposingLost()
        voicePanel.personTyped() // as a key that writes ([onKeyHandled])
        beforeKeyboardEdit(selectionNow())
        bracketKey = 0
        val textBracketLog = MirzaBracketDiagnostic.logOn && text != null && text.any { MirzaParentheses.isBracket(it.code) }
        val textComposing = textBracketLog && currentComposedWord.typedWord.isNotEmpty()
        val textLook = if (textBracketLog) snapshot(PAREN_LOOK) else null
        super.onText(key, text)
        if (textBracketLog) {
            val read = when { textLook == null -> "none"; textLook.selStart != textLook.selEnd -> "range"; else -> "ok" }
            logBracket(key, 0, text!!, MirzaBracketDiagnostic.BRANCH_TEXT_KEY, textComposing, read, textLook?.before, MirzaBracketDiagnostic.Host.UNCHECKED, 1)
        }
        if (text != null) quality?.typed(text.toString())
        touchWordStart = false
        pushTouchContext()
    }

    /** The symbols page was opened by a slide off «۱۲۳» (coordinator, 3 Dec, iPhone), not by a tap. */
    private var symbolsBySlide = false

    /** A slide off «۱۲۳» opens the symbols page on the letters (not on the code page or in the clipboard search). */
    private val symbolsSlide = object : com.anysoftkeyboard.keyboards.views.AnyKeyboardView.MirzaSymbolsSlide {
        override fun symbolsSlideAllowed() = isInAlphabetKeyboardMode && !codePageOpen && clipSearch?.isOpen != true

        override fun openSymbolsForSlide() {
            onKey(KeyCodes.MODE_SYMBOLS, null, 0, intArrayOf(KeyCodes.MODE_SYMBOLS), true)
            symbolsBySlide = !isInAlphabetKeyboardMode
        }
    }

    /**
     * After the key a slide from «۱۲۳» lifted on: a character (digit, sign, space) brings the letters back; a function
     * key (backspace, shift, the page keys) leaves the page as it is. Either way the slide is over.
     */
    /** The colon just typed follows a digit, and the letters show Persian digits to go on with (review, 10 Dec). */
    /**
     * [sign] was just typed right after a digit, the letters have a Persian number row (it goes on in the number's
     * shape), and the digits of the page now shown are of the other shape: the next digit would come out mixed.
     */
    private fun signNeedsLetterDigits(sign: Char): Boolean {
        if (MirzaFieldDigits.rowKeys(getCurrentAlphabetKeyboard()).isEmpty()) return false
        val before = currentInputConnection?.getTextBeforeCursor(2, 0) ?: return false
        if (before.length != 2 || before[1] != sign) return false
        val number = Digits.shapeOf(before[0]) ?: return false
        val page = currentKeyboard?.keys?.firstNotNullOfOrNull { key ->
            key.primaryCode.takeIf { it in 1 until 0x10000 }?.let { Digits.shapeOf(it.toChar()) }
        }
        return page != null && page != number
    }

    private fun lettersAfterSlide(primaryCode: Int) {
        if (primaryCode > 0 && !isInAlphabetKeyboardMode) {
            onKey(KeyCodes.KEYBOARD_MODE_CHANGE, null, 0, intArrayOf(KeyCodes.KEYBOARD_MODE_CHANGE), true)
        }
    }

    /** A new touch: a slide from «۱۲۳» that lifted on no key is over (the page stays). */
    override fun onFirstDownKey(primaryCode: Int) {
        symbolsBySlide = false
        super.onFirstDownKey(primaryCode)
    }

    /** The finger lifted on no key: a slide from «۱۲۳» ends there and the page stays (review, 3 Dec). */
    override fun onCancel() {
        symbolsBySlide = false
        super.onCancel()
    }

    /** The first backspace after a swipe word or a picked word deletes the word and its automatic space at once. */
    private fun deleteWholeWord(): Boolean {
        if (lastWord.origin != MirzaLastWord.Origin.SWIPE && lastWord.origin != MirzaLastWord.Origin.PICKED) return false
        val swiped = lastWord.origin == MirzaLastWord.Origin.SWIPE
        val ic = editConnection ?: return false.also { lastWord.clear() }
        val length = lastWord.backspace(snapshot(lastWord.lookBehind), inputSession)
        if (length == 0) {
            if (swiped && !currentComposedWord.isEmpty) abortCorrectionAndResetPredictionState(false)
            return false
        }
        val gone = ic.getTextBeforeCursor(length, 0)?.toString()
        ic.beginBatchEdit()
        // Ends the word in progress (a swiped word is still being composed) and the engine's pending swipe.
        abortCorrectionAndResetPredictionState(false)
        val deleted = ic.deleteSurroundingText(length, 0)
        ic.endBatchEdit()
        if (deleted && toneLearns()) tone.deleteWord() // K3
        if (deleted) {
            if (swiped) rejectSwipedWord(gone)
            if (swiped) quality?.swipeDeletedFirstBackspace()
            quality?.deleted(clustersDeleted(gone, length), word = true)
        }
        // The app refused: the key is not lost, it does an ordinary backspace (B2).
        return deleted
    }

    private val heldDelete = MirzaHeldDelete()

    /**
     * A held backspace in its word steps: the word before the cursor goes with the spaces after it. The strip stays
     * empty while the hold goes on; when the finger lifts, the engine takes up the word at the cursor as after any
     * backspace (its onRelease).
     */
    private fun deleteHeldWord(): Boolean {
        val ic = editConnection
        // No answer from the app, or a selection: an ordinary backspace.
        val length = ic?.let(::heldWordBefore)?.let { MirzaHeldDelete.wordLength(it) } ?: 0
        var deleted = false
        var gone: String? = null
        if (ic != null && length > 0) {
            gone = ic.getTextBeforeCursor(length, 0)?.toString()
            ic.beginBatchEdit()
            abortCorrectionAndResetPredictionState(false)
            deleted = ic.deleteSurroundingText(length, 0)
            ic.endBatchEdit()
        }
        if (deleted && toneLearns()) tone.deleteWord() // K3
        if (deleted) quality?.deleted(clustersDeleted(gone, length), word = true)
        // The hold must not get slower than its letters were in a field that cannot do word steps.
        if (!deleted) heldDelete.wordFailed()
        return deleted
    }

    /**
     * What a word step reads: at most [MirzaHeldDelete.LOOK_BEHIND] characters before the cursor, in one call, and
     * never the whole field (before Android 12, and in apps without the newer read, a long field would cost every
     * step). Null: no answer, or a selection.
     */
    private fun heldWordBefore(ic: android.view.inputmethod.InputConnection): CharSequence? = runCatching {
        val st = if (android.os.Build.VERSION.SDK_INT >= 31) ic.getSurroundingText(MirzaHeldDelete.LOOK_BEHIND, 0, 0) else null
        if (st != null) {
            val a = st.selectionStart
            if (a < 0 || a != st.selectionEnd || a > st.text.length) null else st.text.subSequence(0, a)
        } else if (mGlobalSelectionStartPositionDangerous != mGlobalCursorPositionDangerous) {
            null
        } else {
            ic.getTextBeforeCursor(MirzaHeldDelete.LOOK_BEHIND, 0)
        }
    }.getOrNull()

    /**
     * A drag on the letters while swipe cannot run here (owner, 2 Dec): its reason, its start and how far it went.
     * Nothing is written for it; the key under the finger at the end is typed as before, and [onGestureTypingInputDone]
     * says why once per field ([MirzaSwipeNotice]).
     */
    private class SwipeProbe(val reason: MirzaSwipeNotice.Reason, val x: Int, val y: Int, var far: Long = 0)

    /** The gesture under way: where it started, and whether its swipe is counted yet (keyboard/QUALITY_TELEMETRY.md). */
    private class GestureStart(val x: Int, val y: Int, var counted: Boolean = false)
    private var gestureStart: GestureStart? = null
    private fun squaredMove(dx: Int, dy: Int): Long = dx.toLong() * dx + dy.toLong() * dy

    /** A finger that moved about one key (8 % of the width, as for the swipe notice) has left the first key. */
    private fun swipeLeaveSquared(): Long {
        val key = (resources.displayMetrics.widthPixels * 0.08f).toLong()
        return key * key
    }

    /** Grapheme clusters of the [deleted] text; [units] (UTF-16) when the app gave no text back. */
    private fun clustersDeleted(deleted: String?, units: Int): Int =
        deleted?.takeIf { it.isNotEmpty() }?.let { QualityAccumulator.clusterCount(it) } ?: units
    private var swipeProbe: SwipeProbe? = null
    /** The input session in which the swipe line was said (once per field). */
    private var swipeNoticeSession = -1
    private val hideSwipeNotice = Runnable { topBar?.showNotice(null) }
    private val swipeNoticeTimer = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onGestureTypingInputStart(x: Int, y: Int, key: AnyKeyboard.AnyKey, eventTime: Long): Boolean {
        swipeProbe = null
        dotCorrected = null
        mirzaCheckComposingLost()
        if (clipSearch?.isOpen == true) return false
        // The server switched swipe typing off (RemoteFlags, read from memory): the touch is a tap.
        if (!RemoteFlags.on(RemoteFlags.SWIPE)) {
            gestureStart = null
            return false
        }
        val alphabet = currentKeyboard != null && currentKeyboard === currentAlphabetKeyboard
        val letter = !key.isFunctional && Character.isLetter(key.primaryCode)
        // A swipe is counted when the finger leaves the first key (onGestureTypingInput), never for a tap.
        gestureStart = if (letter && isGestureTypingOn) GestureStart(x, y) else null
        if (letter) healPredictions("swipe")
        val reason = if (!letter || swipeNoticeSession == inputSession) null else MirzaSwipeNotice.reason(
            swipeOn = isGestureTypingOn,
            alphabet = alphabet,
            predictionOn = isPredictionOn(),
            layoutSupports = isGestureTypingSupportedFor(currentAlphabetKeyboard),
            detectorReady = isGestureDetectorReady(),
            codeMode = codeOn,
        )
        // A field with suggestions off gets no swipe words (a password): no swipe there, whatever the decoder holds.
        if (reason == null) {
            if (missOut != null) swipePath.start(eventTime)
            return isPredictionOn() && super.onGestureTypingInputStart(x, y, key, eventTime)
        }
        swipeProbe = SwipeProbe(reason, x, y)
        return true
    }

    override fun onGestureTypingInput(x: Int, y: Int, eventTime: Long) {
        gestureStart?.let { g ->
            if (!g.counted && squaredMove(x - g.x, y - g.y) >= swipeLeaveSquared()) {
                g.counted = true
                quality?.swipeAttempt()
            }
        }
        val probe = swipeProbe ?: run {
            if (missOut != null) swipePath.add(x, y, eventTime)
            return super.onGestureTypingInput(x, y, eventTime)
        }
        val dx = (x - probe.x).toLong()
        val dy = (y - probe.y).toLong()
        probe.far = maxOf(probe.far, dx * dx + dy * dy)
    }

    override fun onGestureTypingInputDone(): Boolean {
        swipeProbe?.let { probe ->
            swipeProbe = null
            // A drag over more than about one key, not a wobble of a tap.
            val key = (resources.displayMetrics.widthPixels * 0.08f).toLong()
            if (probe.far >= key * key && swipeNoticeSession != inputSession) {
                swipeNoticeSession = inputSession
                topBar?.let { bar ->
                    bar.showNotice(MirzaSwipeNotice.text(probe.reason))
                    swipeNoticeTimer.removeCallbacks(hideSwipeNotice)
                    swipeNoticeTimer.postDelayed(hideSwipeNotice, MirzaSwipeNotice.SHOW_MS)
                }
                // No usage event or log in private mode or a sensitive field (password, code, card…), as for the clipboard
                // (review of alpha54, finding 3).
                if (!keepsNothing()) {
                    val info = currentInputEditorInfo
                    app.getmirza.qalam.AppLog.d(
                        "swipe",
                        "unavailable reason=${probe.reason.wire} inputType=0x${Integer.toHexString(info?.inputType ?: 0)} " +
                            "imeOptions=0x${Integer.toHexString(info?.imeOptions ?: 0)} kind=${fieldDigits.field.kind} " +
                            "pred=${isPredictionOn()} codeOn=$codeOn",
                    )
                    Monitoring.event(
                        MirzaSwipeNotice.EVENT,
                        MirzaSwipeNotice.props(
                            reason = probe.reason,
                            field = fieldDigits.field.kind,
                            inputType = info?.inputType,
                            showSuggestions = isShowSuggestionsEnabled(),
                        ) + lifecycle.props(SystemClock.elapsedRealtime()),
                    )
                }
            }
            return false
        }
        ownWordsEditAtCursor()
        beforeWord.reset()
        val ic = editConnection
        val charBefore = ic?.getTextBeforeCursor(1, 0)?.lastOrNull()
        val written = super.onGestureTypingInputDone()
        if (written) {
            occasionBar.onTyping()
            ratingBar.onTyping()
            englishOffer.onTyping()
        }
        // The first word of an empty field (owner, 27 Nov): the engine fills the strip inside the call above, before
        // the app reports the cursor past the word, so the bar still took the field for empty and kept its buttons.
        if (written && cursorAtStart) {
            cursorAtStart = false
            topBar?.setSuggestionsVisible(MirzaTopBarPolicy.showSuggestions(inputViewContainer?.candidateView?.suggestions.orEmpty().size, false))
        }
        if (written && ic != null) {
            val word = currentComposedWord.typedWord.toString()
            quality?.swipeInserted(QualityAccumulator.clusterCount(word))
            wordFinished(MirzaRedoProbe.Origin.SWIPE, word, word)
            missSwiped(word)
            lastWord.swiped(word, charBefore, inputSession, snapshot(word.length + 1))
            if (!keepsNothing()) {
                MirzaStats.swiped(word) // م۹
                MirzaEnglishOffer.swiped(word)
                if (countsTyping()) typingDaily().swiped(word.length - 1)
            }
            if (toneLearns()) tone.word(word, space = false) // K3
            layerWord = layerCapture(word)
        } else {
            lastWord.clear()
        }
        return written
    }

    override fun pickSuggestionManually(index: Int, suggestion: CharSequence, withAutoSpaceEnabled: Boolean) {
        lmAsk++ // a model answer on its way was for the text before this pick
        selectedWord?.takeIf { !handlingKey }?.let { word ->
            selectedWord = null
            val ic = editConnection
            if (ic != null && ic.getSelectedText(0)?.toString() == word && suggestion.toString() != word) {
                ic.commitText(suggestion, 1)
                Monitoring.event(SELECTED_WORD_EVENT, mapOf("result" to "picked"))
            }
            return clearSuggestions()
        }
        dotCorrected = null
        mirzaCheckComposingLost()
        // By place in the strip, not by label: two masked or cut labels can be the same (review of #85).
        val saved = savedOffers.getOrNull(index - savedOffersAt)?.takeIf { index >= savedOffersAt && it.label == suggestion.toString() }
        savedOffers = emptyList()
        if (saved != null && !handlingKey) return writeSavedText(saved)
        val offer = ownWordOffer
        val shown = ownWordShown
        ownWordOffer = null
        // The chip of an offer that was dropped since (a report, V2 review 1 finding 2): it writes nothing anywhere.
        if (offer == null && shown != null && !handlingKey && suggestion.toString() == shown.typed) return clearSuggestions()
        // The person's own word, offered for the word at the cursor: only that word changes, with no space after it.
        if (offer != null && !handlingKey && suggestion.toString() == offer.typed) {
            if (privateNow()) return clearSuggestions()
            return restoreOwnWord(offer)
        }
        ownWordsEditAtCursor()
        val typed = currentComposedWord.typedWord.toString()
        val atCursor = !handlingKey && typed.isNotEmpty() && cursorWord?.first == typed
        val swiped = lastWord.origin == MirzaLastWord.Origin.SWIPE
        // Any word edited in the middle of a sentence, not only the untouched one (owner, 24 Dec 2026). A swiped word
        // confirming itself keeps its space: the next swipe counts on it.
        val autoSpace = withAutoSpaceEnabled &&
            !(!handlingKey && !(swiped && suggestion.toString() == typed) && wordIsFollowed(atCursor))
        // Read before the engine writes the word: it shows the next strip, which sets [modelOnly] anew (field data,
        // 9 Dec 2026: picks_from_model was always 0).
        val fromModel = suggestion.toString() in modelOnly
        // A next word (nothing typed): the pairs it came from (card 31JOTgnz), read before the engine asks for the next ones.
        val pairs = if (typed.isNotEmpty()) null else when (suggestion.toString()) {
            in com.anysoftkeyboard.dictionaries.SuggestionsProvider.sMirzaLearnedNextWords -> MirzaTypingDaily.Pairs.LEARNED
            in com.anysoftkeyboard.dictionaries.SuggestionsProvider.sMirzaTableNextWords -> MirzaTypingDaily.Pairs.TABLE
            else -> null
        }
        val fromPersonal = fromModel && suggestion.toString() in layerOnStrip
        val offeredAtPick = offered
        if (!handlingKey && typed.isNotEmpty() && !swiped) missTyped(suggestion.toString(), typed)
        super.pickSuggestionManually(index, suggestion, autoSpace)
        if (!handlingKey) wordFinished(MirzaRedoProbe.Origin.TYPED, suggestion.toString(), typed, offeredAtPick, picked = true)
        // A picked word: read now with the words before it; the personal layer learns it at the next question.
        if (!handlingKey) layerWord = layerCapture(suggestion)
        if (!handlingKey) spaceTyped = false // a space the bar added: a closing bracket still goes before it
        // Another suggestion for the swiped word: a correction (the other choice is not counted).
        if (!handlingKey && swiped && suggestion.toString() != typed) quality?.swipePickedOther()
        if (!handlingKey && swiped && suggestion.toString() != typed) missSwipeFixed(typed, suggestion.toString(), "pick")
        // A word picked from the strip: the cause for a delete that follows it (counts only, never the word).
        // Not when a new gesture or a letter only confirms the swiped word (the engine calls this with the word itself).
        if (!handlingKey && !(swiped && suggestion.toString() == typed)) quality?.suggestionPicked(QualityAccumulator.clusterCount(suggestion.toString()))
        // The detailed trace: a pick of the person's own typed word is a suggestion turned down; any other pick takes one.
        quality?.apply {
            if (!handlingKey && typed.isNotEmpty()) if (suggestion.toString() == typed) suggestionRejected() else suggestionAccepted()
            textChangedElsewhere()
        }
        // D2: the person chose their own typed word from the bar: a sure sign it is meant, so it is learned now.
        if (!handlingKey && typed.isNotEmpty() && suggestion.toString() == typed) learn(typed)
        if (!handlingKey && typed.isNotEmpty()) reportWord(WordReporter.Kind.PICK, typed, suggestion.toString(), suggestion.toString())
        val ic = editConnection
        if (handlingKey || ic == null) return lastWord.clear()
        if (!keepsNothing()) {
            MirzaStats.suggestionPicked(typed, suggestion, autoSpace) // م۹
            MirzaEnglishOffer.wordEnded()
            if (countsTyping()) typingDaily().picked(index, fromModel = fromModel,
                savedKeys = (suggestion.length - typed.length).coerceAtLeast(0) + if (autoSpace) 1 else 0, pairs = pairs, personal = fromPersonal)
            if (countsTyping() && atCursor && fromModel) typingDaily().cursorWord(picked = true)
        }
        if (toneLearns()) tone.word(suggestion, autoSpace, typed) // K3
        // Owner, 7 Dec 2026: backspace after a picked suggestion edits the word letter by letter («انضباطی» -> «انضباط»),
        // instead of deleting the whole word; saved-shortcut expansions still undo whole via [writeSavedText].
        lastWord.clear()
    }

    override fun commitWordToInput(wordToCommit: CharSequence, typedWord: CharSequence) {
        // Spec پ۷: space or punctuation never writes a word of the other script in place of the typed one.
        val crossScript = handlingKey && !MirzaMixedScript.sameScript(typedWord, wordToCommit)
        val written = if (crossScript) typedWord else wordToCommit
        val unchanged = written.contentEquals(typedWord)
        mixedKeptAsTyped = crossScript || (handlingKey && unchanged && mixedHeld == typedWord.toString())
        mixedHeld = null
        val committed = if (inSeparator && unchanged) spellChecked(written) else written
        super.commitWordToInput(committed, typedWord)
        val changed = handlingKey && typedWord.isNotEmpty() && !committed.contentEquals(typedWord)
        wordFinished(if (changed) MirzaRedoProbe.Origin.AUTO else MirzaRedoProbe.Origin.TYPED, committed.toString(), typedWord.toString())
        // An auto-corrected word is a correction event, not a word the bar failed to offer.
        if (handlingKey) if (changed) noOffer.cancel() else missTyped(committed.toString(), typedWord.toString())
        if (handlingKey && typedWord.isNotEmpty() && !committed.contentEquals(typedWord)) quality?.autoApplied()
        // Space or punctuation wrote another word than the one typed: an auto-correction.
        if (handlingKey) lastWord.corrected(typedWord.toString(), written.toString(), fromKeys = words?.typingFromKeys == true && !privacyFence)
        if (handlingKey && !unchanged) quality?.apply { suggestionAccepted(); textChangedElsewhere() } // an auto-correction took a suggestion
        if (handlingKey && !unchanged) logAutoCorrect("autocorrect_applied", throttled = true)
        if (handlingKey && !unchanged) reportWord(WordReporter.Kind.AUTO_CORRECT, typedWord.toString(), written.toString(), written.toString())
        // A dot wrote another word than the one typed: a letter right after the dot puts the typed word back ([restoreDotCorrected]).
        if (handlingKey && inSeparator && separatorCode == '.'.code && !committed.contentEquals(typedWord) && typedWord.isNotEmpty())
            dotCorrected = DotCorrected(typedWord.toString(), committed.toString(), inputSession)
        // A word typed from the keys and ended by space or punctuation: read now with the words before it; the personal
        // layer learns it at the next question. The half-space key ends the engine's word inside a Persian word
        // («می‌خرم»): nothing is learned there, the whole word is at the space after it.
        if (handlingKey) layerWord = if (!wordTakenUp && layerKey != com.anysoftkeyboard.mirza.MirzaKeyIcon.HALF_SPACE) layerCapture(written) else null
    }

    /** The word a dot auto-corrected: what was typed, what was written, and in which input session. */
    private class DotCorrected(val typed: String, val written: String, val session: Int)

    /** Set by the dot that corrected a word; taken by the next key ([onKeyHandled]). */
    private var dotCorrected: DotCorrected? = null

    /** How often a letter after a dot put the typed word back (tests read it). */
    private var dotRestoreSeen = 0

    /**
     * Owner, 22 Dec 2026 (a site's address: «digikala.com» became «digital.com»). A letter typed right after the dot
     * that auto-corrected a word, with no space: it was no sentence end, so the typed word goes back. One read checks
     * that the written word and its dot are still right before the cursor (no cursor move, nothing in between);
     * otherwise nothing changes. This is not the person's own undo: nothing is learned from it, the word is not kept
     * from later corrections, and the correction's waiting word report is taken back. Counted without any text.
     */
    private fun restoreDotCorrected(change: DotCorrected) {
        if (change.session != inputSession || currentComposedWord.typedWord.isNotEmpty()) return
        val ic = editConnection ?: return
        val there = change.written + "."
        val snap = snapshot(there.length) ?: return
        if (snap.selStart != snap.selEnd || !snap.before.endsWith(there)) return
        ic.beginBatchEdit()
        val replaced = ic.deleteSurroundingText(there.length, 0) && ic.commitText(change.typed + ".", 1)
        ic.endBatchEdit()
        if (!replaced) return
        dotRestoreSeen++
        mWordRevertLength = 0 // the engine's backspace undo was for the written word
        layerWord = null // the personal layer does not learn the word the dot wrote
        ownWords.dropAt(snap.selEnd - there.length) // the typed word is back: its record is used up
        words?.takeBack(change.typed, change.written)
        if (countsTyping()) Monitoring.event(
            "full_dot_correction_restored",
            mapOf("package" to (fieldDigits.field.packageName ?: ""), "field" to fieldDigits.field.kind.name),
        )
    }

    /**
     * The engine undoes an auto-correction (or its own last insert) on backspace. It may do so only for the correction
     * the keyboard recorded, still exactly at the cursor (B1): one checked read of the field decides. Anything else
     * is an ordinary one-character backspace.
     */
    override fun revertLastWord() {
        val length = mWordRevertLength
        val snap = if (length > 0 && lastWord.origin == MirzaLastWord.Origin.CORRECTED && lastWord.text.length == length) snapshot(length) else null
        if (length > 0 && !lastWord.matches(snap, inputSession)) {
            lastWord.clear()
            mWordRevertLength = 0
            return super.revertLastWord() // with nothing to revert, the engine sends one backspace
        }
        val restoring = length > 0
        if (restoring) revertedAtMs = SystemClock.elapsedRealtime()
        if (restoring) quality?.apply { suggestionRejected(); textChangedElsewhere() } // the person undid an auto-correction
        if (restoring) logAutoCorrect("autocorrect_undone", throttled = false)
        if (restoring) redo.reverted(SystemClock.elapsedRealtime())
        val typed = lastWord.typed
        val written = lastWord.text
        val typedFromKeys = lastWord.typedFromKeys
        val correctedAt = if (restoring && lastWord.end >= 0) lastWord.end - lastWord.text.length else -1
        revertEnd = snap?.selEnd ?: -1
        try {
            super.revertLastWord()
            if (restoring && currentComposedWord.typedWord.toString() == typed) quality?.confirmedRestore()
        } finally {
            revertEnd = -1
        }
        lastWord.clear()
        layerWord = null
        // The typed word is back: its own-word record is used up (O-2).
        if (restoring && currentComposedWord.typedWord.toString() == typed && correctedAt >= 0) ownWords.dropAt(correctedAt)
        // Not in private mode (also on in password fields): nothing is learned there.
        if (restoring && currentComposedWord.typedWord.toString() == typed && !privateNow()) {
            restoredStore.restored(typed)
            if (mayReportWord()) words?.reportRestore(typed, written.trim(), typedFromKeys, fieldDigits.field.kind, privateNow()) // the record holds the space too
            // D2: restored twice, so the person insists on it: never corrected again, and learned.
            if (!restoredWords.mayCorrect(typed)) learn(typed)
        }
    }

    /** Every word the personal dictionary gains is a voice hint for the next dictation (spec ص۸, review 1). */
    override fun addWordToDictionary(word: String) {
        super.addWordToDictionary(word)
        if (!privateNow()) voicePanel.wordLearned(word)
    }

    override fun removeFromUserDictionary(wordToRemove: String) {
        super.removeFromUserDictionary(wordToRemove)
        voicePanel.wordForgotten(wordToRemove)
    }

    /** A plain-text one-time-code field is private too (review 1, finding 5): one rule for learning and hints. */
    override fun fieldAsksPrivate(info: EditorInfo?): Boolean = MirzaPrivacy.fieldAsksPrivate(fieldDigits.field.kind)

    /** The saved texts the strip offers now (spec پ۱۲); a tap on one writes [MirzaSavedTexts.Offer.text]. */
    private var savedOffers: List<MirzaSavedTexts.Offer> = emptyList()
    /** The strip's place of the first of [savedOffers]. */
    private var savedOffersAt = 0

    /**
     * Writes a saved text in place of the typed shortcut, with a space after it, as a picked word (one backspace takes
     * it out, spec پ۴ب). It goes around the engine's pick: nothing of it is learned, no next word is linked to it.
     * One read checks the shortcut is right before the cursor; otherwise the text is left as it is.
     */
    private fun writeSavedText(offer: MirzaSavedTexts.Offer) {
        val ic = editConnection ?: return
        val typed = currentComposedWord.typedWord.toString()
        ownWordsEditAtCursor()
        lastWord.clear()
        ic.beginBatchEdit()
        try {
            abortCorrectionAndResetPredictionState(false)
            if (typed.isEmpty() || ic.getTextBeforeCursor(typed.length, 0)?.toString() != typed) return
            ic.deleteSurroundingText(typed.length, 0)
            ic.commitText(offer.text + " ", 1)
        } finally {
            ic.endBatchEdit()
        }
        lastWord.picked(offer.text, inputSession, snapshot(offer.text.length + 2))
    }

    /** Puts [word] in the personal dictionary (not in private mode; a word the dictionaries know stays as it is). */
    private fun learn(word: String) {
        if (!mayLearnTypedWord() || suggest.isValidWord(word)) return
        addWordToDictionary(word)
    }

    /** Swiped words the person deleted with the first backspace: not offered by the next swipe only (owner, 21 Dec 2026); after that swipe they can come back. */
    private val swipeRejected = LinkedHashSet<String>()

    /** Tests that swipe the same word again and again start each swipe with an empty list. */
    internal fun clearSwipeRejected() = swipeRejected.clear()

    private fun rejectSwipedWord(gone: CharSequence?) {
        val word = gone?.toString()?.trim().orEmpty()
        if (word.isEmpty()) return
        swipeRejected.remove(word)
        swipeRejected.add(word)
        if (swipeRejected.size > 50) swipeRejected.remove(swipeRejected.first())
    }

    /** D2: an offensive word (score 1 in the Persian list) is never written by a swipe; it stays typeable. */
    override fun filterGestureCandidates(candidates: MutableList<String>) {
        if (swipeRejected.isNotEmpty()) {
            candidates.removeAll { it in swipeRejected }
            swipeRejected.clear()
        }
        val fixer = MirzaTypoFix.fixer
        if (fixer != null && MirzaTypoFix.persianActive) candidates.removeAll { fixer.isOffensive(it) }
        // پ۱۴: the swipe gives a word, and the engine writes the first one right after this.
        // A swipe that gives no word writes no mark; the parenthesis still waits for its first letter.
        if (parenOpened && candidates.isNotEmpty()) markOpenedLine(MirzaParentheses.isLeftToRightLetter(candidates[0].codePointAt(0)))
    }

    /** پ۱۴ (K2): a swiped word right after an opening bracket gets no space before it («(they», not «( they»). */
    override fun isGestureJoinedTo(codePointBefore: Int): Boolean {
        var code = codePointBefore
        // Re-review of a357e345: a bracket may carry the keyboard's mark after it (rules 1c, 1d, 3); the engine passes
        // only the last character, so look past the mark to the bracket (one Backspace takes both, so they are one).
        if (code == MirzaParentheses.RLM.code || code == MirzaParentheses.LRM.code) {
            val tail = runCatching { editConnection?.getTextBeforeCursor(2, 0) }.getOrNull() ?: return false
            if (!MirzaParentheses.endsWithClosingMark(tail)) return false
            code = tail[tail.length - 2].code
        }
        // Case 14: «(» and «)» are stored swapped on right-to-left keys, so right after a bracket key its identity (the
        // opening key or the closing key) decides, not the stored character.
        if (bracketKey != 0 && MirzaParentheses.isBracket(code)) return MirzaParentheses.isOpening(bracketKey)
        return MirzaParentheses.opens(code)
    }

    /** Where the app reported the cursor after the bracket key (-1: not reported yet). */
    private var bracketAt = -1

    /** The cursor moved from where the bracket key left it (a tap, the app): the key no longer decides a swiped word's space. */
    private fun bracketReport(selStart: Int, selEnd: Int) {
        if (selStart == selEnd && bracketAt < 0) { bracketAt = selEnd; return } // the report of the bracket's own edit
        if (isOwnSelectionReport) return
        if (selStart != selEnd || (selEnd != bracketAt && selEnd != bracketMarkAt)) bracketKey = 0
    }

    /** The cursor after the keyboard's mark right after the bracket key's bracket (-1: none): the key still decides there. */
    private var bracketMarkAt = -1

    /** The bracket key pressed last and the character handled for it (for [onRelease]); 0: none. */
    private var pressedBracket = 0
    private var writtenBracket = 0

    override fun mirzaBracketKeyMeaning(primaryCode: Int): Int =
        if (MirzaParentheses.isBracket(primaryCode) && bracketKey != 0) bracketKey else primaryCode

    /** When the engine last undid a correction, and when [MirzaBracketDiagnostic.EVENT] was last sent (0: never). */
    private var revertedAtMs = 0L
    private var bracketNotJoinedAtMs = 0L

    override fun mirzaBracketNotJoined(
        before: CharSequence, wasPredicting: Boolean, lastKeyWasSpace: Boolean, autoCorrectOn: Boolean,
        swapPunctuationAndSpace: Boolean,
    ) {
        if (keepsNothing()) return
        val now = SystemClock.elapsedRealtime()
        if (bracketNotJoinedAtMs != 0L && now - bracketNotJoinedAtMs < MirzaBracketDiagnostic.MIN_GAP_MS) return
        bracketNotJoinedAtMs = now
        val info = currentInputEditorInfo
        Monitoring.event(
            MirzaBracketDiagnostic.EVENT,
            MirzaBracketDiagnostic.props(
                before, wasPredicting, lastKeyWasSpace, autoCorrectOn, swapPunctuationAndSpace,
                info?.inputType ?: 0, info?.packageName,
                revertedAtMs != 0L && now - revertedAtMs < MirzaBracketDiagnostic.REVERT_WINDOW_MS,
            ),
        )
    }

    /**
     * Ali and the owner, 11 Dec 2026: the other closing brackets join the word before a space, as «)» does. Only in
     * ordinary text: a password or another non-text field keeps every bracket where it is typed.
     */
    override fun mirzaClosingBracketJoins(separatorKey: Int): Boolean =
        MirzaParentheses.onlyCloses(separatorKey) && fieldDigits.field.kind == FieldKind.TEXT && bracketMayJoin

    /** False when the bracket key just pressed stored a closing bracket that has nothing open to close (rule 3). */
    private var bracketMayJoin = true

    /** The bracket key (U+0028 for the key labelled «(», U+0029 for «)») that wrote the last character; 0 when it was not one. */
    private var bracketKey = 0

    /** The last key was the space key (not a space the suggestion bar added). */
    private var spaceTyped = false

    /**
     * Owner, 11 Dec 2026: a closing bracket typed after a space joins the word before it, as a comma does
     * («سلام )» → «سلام) »; [mirzaClosingBracketJoins]). An opening parenthesis stays after a typed space.
     */
    override fun isSpaceSwapCharacter(primaryCode: Int): Boolean =
        !(spaceTyped && (primaryCode in KEPT_AFTER_TYPED_SPACE || (MirzaParentheses.isClosing(primaryCode) && !mirzaClosingBracketJoins(primaryCode)))) &&
            super.isSpaceSwapCharacter(primaryCode)

    /**
     * The direction mark a bracket key's bracket takes ([meaningChoice]): none on the code page or in code mode.
     */
    private fun parenChoice(shown: Int, look: Lazy<MirzaLastWord.Snapshot?>?, web: Boolean = true): MirzaParentheses.Choice =
        if (codeChoice) PLAIN else meaningChoice(shown, look, web)

    /**
     * The rule by meaning: [shown] is the bracket the key means ([persianBracketKeys]); the
     * opening bracket takes U+200F after it where it would otherwise be drawn against the word before it
     * ([MirzaParentheses.opensNeedsMark]). Ordinary text, the Persian keys, not the code page. Whether suggestions are on does
     * not matter (review of alpha17, 13 Dec 2026, finding 2): [persianBracketKeys] stores the mirror of the key's bracket after a
     * right-to-left letter in every such field, and where the line may be drawn left to right that bracket is drawn against the
     * key without this mark. The glyph drawn is the glyph on the key (owner), so the mark goes with the swap. (The mark before an
     * opening bracket at a line's start, [markOpenedLine], is another rule and keeps its suggestions condition.)
     */
    private fun meaningChoice(shown: Int, look: Lazy<MirzaLastWord.Snapshot?>?, web: Boolean): MirzaParentheses.Choice {
        if (fieldDigits.field.kind != FieldKind.TEXT || codePageOpen) return PLAIN
        if (currentAlphabetKeyboard?.isLeftToRightLanguage != false) return PLAIN
        val before = look?.value?.before ?: return PLAIN
        val ltrBox = web && MirzaParentheses.mayDrawLeftToRight(currentInputEditorInfo?.inputType ?: 0)
        if (!MirzaParentheses.opensNeedsMark(before, "", ltrBox)) return PLAIN
        val after = runCatching { editConnection?.getTextAfterCursor(PAREN_LOOK, 0) }.getOrNull() ?: ""
        return if (MirzaParentheses.opensNeedsMark(before, after, ltrBox)) MirzaParentheses.Choice(false, MirzaParentheses.RLM) else PLAIN
    }

    /**
     * Review 3 of ae70ac73: [mark] right after the closing bracket [bracket] the key just wrote (before the space the
     * engine may have moved behind it after a picked word). It is the keyboard's own: one backspace takes it with the
     * bracket ([deleteMarkedParenthesis]).
     */
    /** Returns true when the mark went right after the bracket at the cursor (not behind a space). */
    private fun markClosedStretch(bracket: Char, mark: Char): Boolean {
        val ic = editConnection ?: return false
        val now = snapshot(2) ?: return false
        if (now.selStart != now.selEnd) return false
        val before = now.before
        val behindSpace = before.length >= 2 && before[before.length - 2] == bracket && before.last() == ' '
        if (!before.endsWith(bracket.toString()) && !behindSpace) return false
        markExpectingSelectionUpdate() // the engine takes the reports of this edit for its own
        ic.beginBatchEdit()
        var atCursor = false
        if (!behindSpace) {
            bracketEdits += 1
            if (ic.commitText(mark.toString(), 1)) {
                ownMarks.wrote(now.selStart, inputSession); atCursor = true; stretchMark = mark
                bracketMarkAt = now.selStart + 1 // re-review of a357e345: a swiped word there still follows the key (K2)
            }
        } else {
            bracketEdits += 1
            if (ic.deleteSurroundingText(1, 0)) {
                bracketEdits += 1
                if (ic.commitText("$mark ", 1)) { ownMarks.wrote(now.selStart - 1, inputSession); stretchMark = mark }
            }
        }
        ic.endBatchEdit()
        return atCursor
    }

    /**
     * The bracket key's bracket [stored] as the app holds it (one short read; the engine wrote it last, followed by [mark]
     * when the mark went in the same commit, and a space when it joined the word before). An app that mirrored it to the
     * other bracket of its pair gets that other bracket in its place, in one batch edit, and mirrors it again to [stored];
     * that is read back once. One try per key: an app that still holds another bracket keeps it. An app that does not mirror
     * sees no edit. [from]: the start of the selection before the key ([BRACKET_FROM_WORD]: a word was being typed;
     * [BRACKET_FROM_UNKNOWN]: not known).
     *
     * What the read shows is learned per [flipKey] ([hostFlips]; owner, 13 Dec 2026: one commit per key, no flicker): an app
     * that flipped the bracket of a plain commit is written the pre-mirrored bracket from then on ([preMirrored]). When the
     * pre-mirrored bracket was not flipped, the guess is forgotten and [stored] is written at once, the one correction.
     */
    private fun keepWrittenBracket(
        stored: Int, spaceAfter: Boolean, from: Int, mark: Char?, preMirrored: Boolean, flipKey: String?,
    ): MirzaBracketDiagnostic.Host {
        val ic = editConnection ?: return MirzaBracketDiagnostic.Host.UNCHECKED
        val mirror = MirzaParentheses.mirrorOf(stored)
        if (mirror == stored || from == BRACKET_FROM_UNKNOWN) return MirzaBracketDiagnostic.Host.UNCHECKED
        val tail = (mark?.toString() ?: "") + if (spaceAfter) " " else ""
        val n = 1 + tail.length
        fun bracketIn(before: CharSequence): Int? =
            before.takeIf {
                it.length == n && (mark == null || it[1] == mark) && (!spaceAfter || it[n - 1] == ' ' || it[n - 1] == '\u00A0')
            }?.get(0)?.code
        val first = snapshot(n) ?: return MirzaBracketDiagnostic.Host.UNCHECKED
        // Without a word typed the key moved the cursor one place on (the bracket, or the space it took for «bracket space»),
        // and one more for the mark committed with it.
        val moved = if (mark != null) 2 else 1
        if (first.selStart != first.selEnd || (from != BRACKET_FROM_WORD && first.selStart != from + moved)) return MirzaBracketDiagnostic.Host.UNCHECKED
        when (bracketIn(first.before)) {
            stored -> return if (preMirrored) MirzaBracketDiagnostic.Host.LEARNED else MirzaBracketDiagnostic.Host.KEPT
            mirror -> {}
            else -> return MirzaBracketDiagnostic.Host.UNCHECKED
        }
        // The app mirrored a plain commit (learn it), or kept the pre-mirrored bracket it was expected to flip (forget it).
        if (preMirrored) hostFlips.remove(flipKey)
        val again = if (preMirrored) stored else mirror
        markExpectingSelectionUpdate() // the engine takes the reports of this edit for its own
        ic.beginBatchEdit()
        bracketEdits += 1
        var wrote = ic.deleteSurroundingText(n, 0)
        if (wrote) { bracketEdits += 1; wrote = ic.commitText(again.toChar() + tail, 1) }
        ic.endBatchEdit()
        val now = snapshot(n)
        val held = wrote && now != null && now.selStart == first.selStart && now.selEnd == now.selStart && bracketIn(now.before) == stored
        if (held && !preMirrored && flipKey != null) {
            if (hostFlips.size >= HOST_FLIPS_MAX) hostFlips.clear()
            hostFlips[flipKey] = true
        }
        return when {
            !held -> MirzaBracketDiagnostic.Host.FAILED
            preMirrored -> MirzaBracketDiagnostic.Host.FORGOTTEN
            else -> MirzaBracketDiagnostic.Host.CORRECTED
        }
    }

    /**
     * Apps that flip a bracket, learned from the read-back in [keepWrittenBracket], this run of the keyboard only (nothing is
     * stored; a restart learns again with one correction). The key: [flipKeyOf].
     */
    private val hostFlips = HashMap<String, Boolean>()

    /** Commit and delete calls the bracket key made (the engine's, the correction's, a late mark's), for [logBracket]. */
    private var bracketEdits = 0

    /**
     * Where an app's flipping is learned: the app, its kind of field (class, variation, multi-line: a web text box is not the
     * address bar), whether the line before the cursor has a right-to-left letter, and whether a mark goes in the commit.
     * Null when the text before the key is not known.
     */
    private fun flipKeyOf(look: Lazy<MirzaLastWord.Snapshot?>?, withMark: Boolean): String? {
        if (look == null) return null
        val now = look.value?.takeIf { it.selStart == it.selEnd } ?: return null
        val info = currentInputEditorInfo ?: return null
        val kind = info.inputType and (android.text.InputType.TYPE_MASK_CLASS or android.text.InputType.TYPE_MASK_VARIATION or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        val line = now.before.takeLastWhile { it != '\n' }
        val rtl = line.any { Character.getDirectionality(it).let { d -> d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC } }
        return "${info.packageName}|$kind|rtl=$rtl|mark=$withMark"
    }

    /**
     * The engine wrote [mark] in the commit of the bracket: the keyboard's own mark, as [markClosedStretch] would have
     * written it. Returns true when it is right after the bracket at the cursor (not behind a space).
     */
    private fun noteCommittedMark(mark: Char, spaceAfter: Boolean): Boolean {
        stretchMark = mark
        val now = snapshot(2) ?: return false
        if (now.selStart != now.selEnd) return false
        ownMarks.wrote(now.selStart - if (spaceAfter) 2 else 1, inputSession)
        if (!spaceAfter) bracketMarkAt = now.selStart // a swiped word there still follows the key (K2)
        return !spaceAfter
    }

    /** The mark [markClosedStretch] wrote for the key being handled (null: none), for [logBracket]. */
    private var stretchMark: Char? = null

    /** [MirzaBracketDiagnostic.pressLine] to logcat, after the key; the text after the key is read once more. */
    private fun logBracket(
        key: Keyboard.Key?, primaryCode: Int, committed: CharSequence, branch: String, composing: Boolean, read: String,
        before: CharSequence?, host: MirzaBracketDiagnostic.Host, edits: Int,
    ) {
        val label = key?.label?.takeIf { it.length == 1 }?.get(0)?.code ?: primaryCode
        val after = runCatching { editConnection?.getTextBeforeCursor(3, 0) }.getOrNull()
        android.util.Log.i(
            MirzaBracketDiagnostic.TAG,
            MirzaBracketDiagnostic.pressLine(
                label, committed, branch, composing, read, before, after, host, persianBracketKeys(),
                currentInputEditorInfo?.packageName, app.getmirza.keyboard.BuildConfig.UPDATE_CHANNEL, edits,
            ),
        )
    }

    /** Right-to-left keys in ordinary text, not in code mode or on the code page. */
    private fun persianBracketKeys(): Boolean =
        !codeOn && fieldDigits.field.kind == FieldKind.TEXT && currentAlphabetKeyboard?.isLeftToRightLanguage == false

    /** [MirzaParentheses.bareLine] at the cursor, with nothing selected. */
    private fun onBareLine(look: Lazy<MirzaLastWord.Snapshot?>): Boolean {
        val now = look.value ?: return false
        return now.selStart == now.selEnd && MirzaParentheses.bareLine(now.before)
    }

    /** [MirzaParentheses.drawnRightToLeft] at the cursor, with nothing selected. */
    private fun drawnRightToLeft(look: Lazy<MirzaLastWord.Snapshot?>): Boolean {
        val now = look.value ?: return false
        return now.selStart == now.selEnd && MirzaParentheses.drawnRightToLeft(now.before)
    }

    /** [MirzaParentheses.opensAfterSpace] at the cursor, with nothing selected. */
    private fun opensAfterSpace(look: Lazy<MirzaLastWord.Snapshot?>, closing: Int): Boolean {
        val now = look.value ?: return false
        return now.selStart == now.selEnd && MirzaParentheses.opensAfterSpace(now.before, closing)
    }

    override fun getRevertCursorPosition(): Int = revertEnd

    override fun isAutoCorrect(): Boolean =
        // Owner, 22 Dec 2026: a text field whose app asks for no suggestions (Google's search box, an app's search box, a
        // page's input with autocorrect off) keeps the strip and swipe ([mirzaHonorNoSuggestionsFlag]) and is not corrected.
        !codeOn && !appRefusedCorrection && super.isAutoCorrect() && restoredWords.mayCorrect(currentComposedWord.typedWord) && mixedScriptMayCorrect() &&
            !MirzaCodeLikeWord.skipsCorrection(if (inSeparator) separatorCode else 0, if (beforeWord.ready) beforeWord.text else null)

    /**
     * Spec پ۷ (A5): the text before the word being typed, read once per word. F2 (spec س۳): read off the main thread,
     * started when the word starts; a suggestion update never waits for the app.
     */
    private val beforeWordLazy = lazy { MirzaBeforeWord(beforeWordReader()) { mainHandler.post(it) } }
    private val beforeWord by beforeWordLazy
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /** Inside the engine's separator (space, punctuation, a digit: any non-letter): the word's decision is made here. */
    private var inSeparator = false

    /** The key that ends the word while [inSeparator]; 0 otherwise. */
    private var separatorCode = 0

    override fun handleSeparator(primaryCode: Int) {
        // The key's identity: what its label shows. [primaryCode] is what is written (swapped on right-to-left keys).
        val opening = MirzaParentheses.isOpening(if (bracketKey != 0) bracketKey else primaryCode)
        // پ۱۴ (owner, 4 Dec): each parenthesis key writes what its label means, everywhere: «(» the opening U+0028,
        // «)» the closing U+0029. Nothing is mirrored here or in the engine; a right-to-left line draws U+0028 as «)»
        // at the right of the words it encloses, which is the Persian shape.
        val rtl = currentAlphabetKeyboard?.isLeftToRightLanguage == false
        inSeparator = true
        separatorCode = primaryCode
        try { super.handleSeparator(primaryCode) } finally { inSeparator = false; separatorCode = 0 }
        parenOpenedChar = primaryCode.toChar()
        parenOpened = rtl && opening && MirzaParentheses.isBracket(primaryCode) && fieldDigits.field.kind == FieldKind.TEXT && isPredictionOn() && !appAskedNoSuggestions
        parenOpenedAt = -1
    }

    // ---- Parentheses (spec پ۱۴, keyboard/PARENTHESES.md) -------------------------------------------------------------

    /**
     * The field's no-suggestions flag as the app set it, before the 5 Dec override ([mirzaHonorNoSuggestionsFlag]) that
     * keeps suggestions and swipe on in web and chat boxes. Rule 3 reads this one: such a field often holds a code, a
     * user name or a search word, and a hidden mark there does harm.
     */
    private var appAskedNoSuggestions = false
    private var appRefusedCorrection = false

    /** The last character written is an opening parenthesis from right-to-left keys in a text field with suggestions. */
    private var parenOpened = false

    /** Where the app reported the cursor after that parenthesis (-1: not reported yet). */
    private var parenOpenedAt = -1

    /** The character the opening key wrote (U+0029 on right-to-left keys by the case 14 rule, U+0028 otherwise). */
    private var parenOpenedChar = '('

    /** The marks the keyboard wrote itself: only these go with their parenthesis on backspace. */
    private val ownMarks = MirzaParentheses.OwnMarks()

    /** The app reports the cursor: once it is not where the parenthesis left it, the next letter is not its first one. */
    private fun parenOpenedReport(selStart: Int, selEnd: Int) {
        if (isOwnSelectionReport) return // the late report of an edit before the parenthesis
        if (selStart == selEnd && parenOpenedAt < 0) parenOpenedAt = selEnd
        else if (selStart != selEnd || selEnd != parenOpenedAt) parenOpened = false
    }

    /**
     * The first character after an opening parenthesis from the Persian keys. A Latin letter ([latin]) at the start of
     * a line would turn the line left to right in a field that follows its first letter, and «(test) سلام» would
     * show the Latin word at the left: the right-to-left mark goes before the parenthesis. One read of the field, only
     * here; where the app does not tell the place of the cursor, no mark is written (it could not be known again).
     */
    private fun markOpenedLine(latin: Boolean) {
        parenOpened = false
        if (!latin) return
        val ic = editConnection ?: return
        val now = snapshot(MirzaParentheses.LOOK_BEHIND) ?: return
        if (now.selStart != now.selEnd || !MirzaParentheses.opensLine(now.before, parenOpenedChar)) return
        markExpectingSelectionUpdate() // the engine takes the reports of this edit for its own
        ic.beginBatchEdit()
        if (ic.deleteSurroundingText(1, 0)) {
            ic.commitText("${MirzaParentheses.RLM}$parenOpenedChar", 1)
            ownMarks.wrote(now.selStart - 1, inputSession)
            if (bracketAt >= 0) bracketAt += 1 // the mark moved the bracket one place on
        }
        ic.endBatchEdit()
    }

    /** A backspace on a parenthesis with a mark the keyboard wrote takes both, so no invisible character is left behind. */
    private fun deleteMarkedParenthesis(): Boolean {
        val ic = editConnection ?: return false
        // A pending auto-correction undo goes first: the engine takes the word, its bracket and the mark back together.
        if (mWordRevertLength > 0 && lastWord.origin == MirzaLastWord.Origin.CORRECTED && lastWord.end >= 0) return false
        // One short read per Backspace (two characters, never the whole field where the app has no Android 12 read);
        // the place of the cursor is read only when a bracket and a mark end the text.
        val tail = runCatching { ic.getTextBeforeCursor(2, 0) }.getOrNull() ?: return false
        if (!MirzaParentheses.endsWithClosingMark(tail) && (!ownMarks.any(inputSession) || !MirzaParentheses.endsWithMarked(tail))) return false
        val now = snapshot(2) ?: return false
        if (now.selStart != now.selEnd) return false
        // A bracket with a direction mark right after it (review of 0f179489): one unit, whoever wrote it and whatever
        // happened to the field since (the keyboard hidden and shown again, text put in earlier in the line). An invisible
        // mark is never left behind alone.
        if (MirzaParentheses.endsWithClosingMark(now.before)) {
            ownMarks.take(now.selStart - 1, inputSession)
            markExpectingSelectionUpdate()
            return ic.deleteSurroundingText(2, 0).also { if (it) quality?.deleted(2) }
        }
        // Rule 3's mark before an opening bracket: only the keyboard's own (a mark someone else wrote stays theirs).
        if (!ownMarks.any(inputSession) || !MirzaParentheses.endsWithMarked(now.before)) return false
        if (!ownMarks.take(now.selStart - 2, inputSession)) return false
        markExpectingSelectionUpdate()
        return ic.deleteSurroundingText(2, 0).also { if (it) quality?.deleted(2) }
    }

    private fun startBeforeWordRead() {
        val ic = currentInputConnection ?: return
        val from = currentComposedWord.cursorPosition()
        beforeWord.start(
            from,
            read = { ic.getTextBeforeCursor(MirzaMixedScript.LOOK_BEHIND + from + MirzaBeforeWord.SLACK, 0) },
            wordBeforeCursor = { currentComposedWord.typedWord.let { it.subSequence(0, currentComposedWord.cursorPosition().coerceIn(0, it.length)) } },
        ) {
            // The answer changes what space does with this word: the bar's mark follows (one more update, ~1 ms).
            val typed = currentComposedWord.typedWord
            if (typed.isNotEmpty() && MirzaMixedScript.mayCorrect(typed, null) != MirzaMixedScript.mayCorrect(typed, beforeWord.text)) {
                performUpdateSuggestions()
            }
        }
    }

    /** Space leaves a Latin word in a Persian sentence, an address and the like as typed (MirzaMixedScript). */
    private fun mixedScriptMayCorrect(): Boolean {
        val word = currentComposedWord
        if (word.isEmpty) return true
        if (!beforeWord.ready) {
            if (inSeparator) {
                // A separator came before the answer (a word typed within one read): read now, as A5 did.
                val at = word.cursorPosition()
                beforeWord.set(runCatching { currentInputConnection?.getTextBeforeCursor(MirzaMixedScript.LOOK_BEHIND + at, 0) }
                    .getOrNull()?.let { if (it.length >= at) it.subSequence(0, it.length - at) else null })
            } else if (!beforeWord.started) {
                startBeforeWordRead()
            }
        }
        return MirzaMixedScript.mayCorrect(word.typedWord, beforeWord.text).also { if (!it) mixedHeld = word.typedWord.toString() }
    }

    /** The engine's words for the word being typed (spec م۷: they go with an underlined word); the bar's offers not. */
    private var spellWords: List<CharSequence> = emptyList()

    /** Spec م۷ (extended to English and Arabic, owner 5 Dec): an unknown word ended as typed gets the misspelled mark. */
    private fun spellChecked(word: CharSequence): CharSequence {
        if (!MirzaSpellCheck.systemMarksEnabled) return word
        if (!isPredictionOn() || privacyFence || keepsNothing() || fieldDigits.field.kind != FieldKind.TEXT) return word
        // A name field: names are in no list.
        val type = currentInputEditorInfo?.inputType ?: 0
        if (type and EditorInfo.TYPE_MASK_VARIATION == EditorInfo.TYPE_TEXT_VARIATION_PERSON_NAME) return word
        val typed = word.toString()
        val lang = currentAlphabetKeyboard?.defaultDictionaryLocale?.lowercase(java.util.Locale.ROOT).orEmpty()
        return when {
            lang.startsWith("en") -> {
                if (!suggest.isValidWord("the")) return word // dictionary still loading
                if (!MirzaSpellCheck.suspectEnglish(typed) { suggest.isValidWord(it) }) return word
                val offers = if (spellWords.firstOrNull()?.toString() == typed) {
                    MirzaSuggestionsPolicy.trim(spellWords, -1).suggestions.map { it.toString() }.filter { MirzaSpellCheck.isEnglishWord(it, minLetters = 1) }
                } else emptyList()
                MirzaSpellCheck.mark(this, typed, offers, MirzaSpellCheck.ENGLISH)
            }
            lang.startsWith("ar") -> {
                if (!suggest.isValidWord("في")) return word // dictionary not loaded / not downloaded
                if (!MirzaSpellCheck.suspectArabic(typed) { suggest.isValidWord(it) }) return word
                val offers = if (spellWords.firstOrNull()?.toString() == typed) {
                    MirzaSuggestionsPolicy.trim(spellWords, -1).suggestions.map { it.toString() }.filter { MirzaSpellCheck.isArabicWord(it, minLetters = 1) }
                } else emptyList()
                MirzaSpellCheck.mark(this, typed, offers, MirzaSpellCheck.ARABIC)
            }
            lang.startsWith("fa") || MirzaTypoFix.persianActive -> {
                val fixer = MirzaTypoFix.fixer
                if (!MirzaSpellCheck.suspect(typed, fixer) { suggest.isValidWord(it) }) return word
                val offers = if (spellWords.firstOrNull()?.toString() == typed) {
                    MirzaSuggestionsPolicy.trim(spellWords, -1).suggestions.map { it.toString() }.filter { offer ->
                        fixer != null && offer.split(' ').let { parts -> parts.size <= 2 && parts.all { it.isNotEmpty() && fixer.isPersianWord(it) } }
                    }
                } else emptyList()
                MirzaSpellCheck.mark(this, typed, offers, MirzaSpellCheck.PERSIAN)
            }
            else -> word
        }
    }

    /** The last word this rule left as typed, and whether the word just written is one (never learned: review of #89). */
    private var mixedHeld: String? = null
    private var mixedKeptAsTyped = false

    override fun setSuggestions(
        suggestions: List<CharSequence>,
        highlightedSuggestionIndex: Int,
    ) {
        if (writingHint != null && currentComposedWord.typedWord.isNotEmpty()) dropWritingHint(passed = true) // the next word, also by swipe
        selectedWord = null // a strip of the engine's own: a pick is no longer for the selection
        val ask = ++lmAsk // a model answer still on its way was for the strip before this one
        showSuggestions(suggestions, highlightedSuggestionIndex, emptyList())
        askLm(ask, suggestions, highlightedSuggestionIndex)
    }

    // ---- Next words and completions from the language model (test build, MirzaNextWordLm) ---------------------------

    /** Counts the strips the engine set: the model's answer is shown only on the strip it was asked for. */
    @Volatile private var lmAsk = 0

    /** Inside the engine's strip after a finished word (the next words). */
    private var lmNextWords = false

    override fun setNextWordSuggestions(suggestions: List<CharSequence>) {
        lmNextWords = true
        try { super.setNextWordSuggestions(suggestions) } finally { lmNextWords = false }
    }

    /**
     * Asks the model for the strip just shown: Persian or English keys (each its own model, [lmLanguage]), an ordinary
     * text field with suggestions on, not private.
     * The words before the cursor are read and the model runs on [MirzaNextWordLm.worker]; the answer is shown when
     * the strip and the typed word are still the same. Space writes what it wrote before: [MirzaNextWordLm.merge].
     */
    private fun askLm(ask: Int, suggestions: List<CharSequence>, highlighted: Int) {
        // The person's last word with the words before it, as read when it was written: taught now (never in private),
        // to the Persian model's layer, whatever keys are up now.
        layerWord?.let { (before, word) ->
            val (_, persian) = MirzaNextWordLm.ready() ?: return@let
            layerWord = null
            if (!privateInSession && !privacyFence) MirzaNextWordLm.worker.execute { runCatching { persian.wrote(before, word) } }
        }
        val language = lmLanguage() ?: return
        val model = MirzaNextWordLm.of(language)
        val (gen, lm) = model.ready() ?: return
        val typed = currentComposedWord.typedWord.toString()
        if (typed.isEmpty() && !lmNextWords) return // a cleared strip, a hint: not a place for next words
        if (!lmAllowedHere(language)) return
        // The cursor moved onto a word: other words for its place, from the words before it (not completions of it).
        val atCursor = restartingWord && typed.isNotEmpty()
        val cursor = currentComposedWord.cursorPosition()
        if (ownWordRestarting != null || (!atCursor && cursor != typed.length)) return
        val prefix = language.prefix(typed)?.let { if (atCursor) "" else it } ?: return
        val left = if (atCursor) typed.substring(0, cursor.coerceIn(0, typed.length)) else typed
        val ic = currentInputConnection ?: return
        val asked = MirzaNextWordLm.LOOK_BEHIND + left.length
        // After a private stretch in this field the model gets no words before (as [privacyBoundary] cuts the engine's).
        val cut = privateInSession
        // The shift key is on (a sentence starts): the English model's lower-case word gets its capital.
        val capital = mShiftKeyState.isActive
        MirzaNextWordLm.worker.execute {
            if (ask != lmAsk || !model.isCurrent(gen)) return@execute
            val before = runCatching { ic.getTextBeforeCursor(asked, 0) }.getOrNull()
            val context = before?.let { language.context(it, left, cut = it.length >= asked) }?.let { if (cut) emptyList() else it }
            // More keys came while this waited: only the last strip is answered; a model switched off since is not asked.
            if (ask != lmAsk || !model.isCurrent(gen) || context == null || (atCursor && cut)) return@execute
            val fixer = MirzaTypoFix.fixer
            val started = System.nanoTime()
            // A word offered for «می‌» keeps the half-space the person typed; an offensive word is never offered (D1).
            fun offered(word: String) =
                word != typed && (atCursor || '\u200c' !in typed || word.startsWith(typed)) && fixer?.isOffensive(word) != true && !language.offensive(word)
            val own = runCatching { lm.words(context, prefix) }
                .onFailure { android.util.Log.w("MirzaNextWordLm", "no answer: ${it.javaClass.simpleName}") }.getOrDefault(emptyList())
                .map { language.shown(it, typed, capital) }.filter(::offered)
            // This answer's, on this thread (the layer is the Persian model's).
            val fromLayer = if (language == MirzaLmLanguage.PERSIAN) MirzaNextWordLm.personalWords else emptySet()
            // The tables' completions of the word ranked with the model's own words; past the key's time limit
            // (MAX_P95_MS from the start of this answer) the model's own words alone, as before.
            val toRank = if (atCursor) own else MirzaNextWordLm.toRank(suggestions, highlighted, typed, own, language)
            val scores = if (toRank.size == own.size) null else runCatching {
                lm.score(context, toRank.map { language.clean(it) }, started + (MirzaNextWordLm.MAX_P95_MS * 1e6).toLong())
            }.getOrNull()
            if (toRank.size != own.size) {
                // full_typing_daily (card 31JOTgnz): a completion question the model did not answer by its deadline.
                val late = System.nanoTime() >= started + (MirzaNextWordLm.MAX_P95_MS * 1e6).toLong()
                mainHandler.post { if (countsTyping()) typingDaily().lmAsked(swipe = false, late = late) }
            }
            val words = MirzaNextWordLm.ranked(toRank, scores, own.size).filter(::offered)
            if (words.isEmpty()) return@execute
            mainHandler.post {
                if (ask == lmAsk && currentComposedWord.typedWord.toString() == typed && model.isCurrent(gen)) {
                    showSuggestions(suggestions, highlighted, words, fromLayer)
                    if (atCursor && countsTyping()) typingDaily().cursorWord(picked = false)
                }
            }
        }
    }

    /** The language whose next-word model the keys now up may ask; null: a language without one. */
    private fun lmLanguage(): MirzaLmLanguage? = when {
        MirzaTypoFix.persianActive -> MirzaLmLanguage.PERSIAN
        englishActive -> MirzaLmLanguage.ENGLISH
        else -> null
    }

    /**
     * Where the next-word model of [language] may read the words before the cursor: that language's keys, an ordinary
     * text field (not a password, code, card, e-mail…) with suggestions on, and not private mode (by the person or by
     * the field). The swipe's ranking, the touch areas and the personal layer ask for Persian only: the English model
     * gives the strip's words alone (its use in swipe is not measured yet).
     */
    private fun lmAllowedHere(language: MirzaLmLanguage = MirzaLmLanguage.PERSIAN): Boolean =
        RemoteFlags.on(RemoteFlags.NEXT_WORD_MODEL) && lmLanguage() == language && isPredictionOn() && !privacyFence && !keepsNothing() && fieldDigits.field.kind == FieldKind.TEXT

    /**
     * The swipe's candidates ranked again with the next-word model and the words before the cursor ([MirzaSwipeLm]).
     * The model runs on its worker; the swipe waits at most [MirzaSwipeLm.BUDGET_MS] for it, else keeps the decoder's order.
     */
    override fun rankGestureCandidates(candidates: MutableList<String>, weights: List<Double>) {
        if (!RemoteFlags.on(RemoteFlags.SWIPE_MODEL) || candidates.size < 2 || weights.size < candidates.size || !lmAllowedHere()) return
        val (gen, lm) = MirzaNextWordLm.ready() ?: return
        val ic = currentInputConnection ?: return
        val words = candidates.take(MirzaSwipeLm.TOP).map { MirzaNextWordLm.clean(it) }
        val deadline = System.nanoTime() + MirzaSwipeLm.BUDGET_MS * 1_000_000L
        val cut = privateInSession
        val task = java.util.concurrent.FutureTask<DoubleArray?> {
            if (System.nanoTime() > deadline || !MirzaNextWordLm.isCurrent(gen)) return@FutureTask null
            val before = ic.getTextBeforeCursor(MirzaNextWordLm.LOOK_BEHIND, 0) ?: return@FutureTask null
            // A word glued to the cursor gets a space before the swiped word: it is a word before.
            val glued = before.lastOrNull()?.let { it.isLetterOrDigit() || it == '\u200c' } == true
            val context = MirzaNextWordLm.context(if (glued) "$before " else before, "", cut = before.length >= MirzaNextWordLm.LOOK_BEHIND)
                ?.let { if (cut) emptyList() else it } ?: return@FutureTask null
            lm.score(context, words, deadline)
        }
        MirzaNextWordLm.worker.execute(task)
        val scores = runCatching { task.get(maxOf(0L, deadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS) }.getOrNull()
        // full_typing_daily (card 31JOTgnz): no answer and the deadline passed (not a field where nothing was asked).
        val late = System.nanoTime() >= deadline
        if ((scores != null || late) && countsTyping()) typingDaily().lmAsked(swipe = true, late = late)
        val ranked = MirzaSwipeLm.rerank(candidates, weights, scores)
        if (ranked !== candidates) {
            candidates.clear()
            candidates.addAll(ranked)
        }
    }


    /** Words on the strip that only the next-word model gave (full_typing_daily's source of a pick). */
    private var modelOnly: Set<String> = emptySet()
    /** Words on the strip that the personal layer brought in, from the answer this strip shows (picks_from_personal). */
    private var layerOnStrip: Set<String> = emptySet()

    /**
     * The words before and the word the person just typed (from the keys), swiped or picked, until the next question
     * teaches them to the personal layer (card 133dcxZR). Dropped when the cursor moves elsewhere, the field changes or
     * private mode changes: only the person's own writing is learned, never text the cursor walks over (review of 38796346).
     */
    private var layerWord: Pair<List<String>, String>? = null
    /** The key being handled ([onKey]): the half-space key ends no word for the personal layer. */
    private var layerKey = 0

    /**
     * [word], just written, with the words before it, read now on the main thread for the personal layer. The emulator
     * check of 364d670a: read later on the model's worker, after the next keys had landed, only half the words typed at
     * 0.35 s a key were learned. A word typed with the half-space key («می‌خرم») may reach here as its last part
     * («خرم»): the whole word before the cursor is learned, with its half-space, as the model has it. Punctuation right
     * after the word is left out ([MirzaNextWordLm.written]). Null: nothing is learned here.
     */
    private fun layerCapture(word: CharSequence): Pair<List<String>, String>? {
        if (privacyFence || privateInSession || !lmAllowedHere() || MirzaNextWordLm.ready() == null) return null
        val key = MirzaPersonalLm.key(MirzaNextWordLm.clean(word).trim())
        if (key.isEmpty()) return null
        val asked = MirzaNextWordLm.LOOK_BEHIND + word.length
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(asked, 0) }.getOrNull() ?: return null
        val done = MirzaNextWordLm.written(before, "", cut = before.length >= asked)?.takeIf { it.isNotEmpty() } ?: return null
        val last = done.last()
        val whole = MirzaPersonalLm.key(last)
        if (whole != key && !('\u200c' in last && whole.endsWith(key))) return null
        return done.dropLast(1) to last
    }
    private fun typingDaily() = MirzaTypingDaily.get(this)
    /** The keyboard quality counters (keyboard/QUALITY_TELEMETRY.md); null when the build flag or the switch is off. */
    private val quality get() = QualityHub.telemetry

    private val redo = MirzaRedoProbe()
    private var offered: List<String> = emptyList()

    /** Counts what replaced an erased word; only the two names leave the phone, never a word. */
    private fun wordFinished(origin: MirzaRedoProbe.Origin, written: String, typed: String, offers: List<String> = offered, picked: Boolean = false) {
        if (keepsNothing()) return redo.reset()
        redo.finished(origin, written, typed, offers, SystemClock.elapsedRealtime())?.let {
            quality?.redo(it.origin.name.lowercase(), it.outcome.name.lowercase())
            // A swiped word erased and another written in its place: the swipe was read wrong (a test build's misses).
            if (it.origin == MirzaRedoProbe.Origin.SWIPE && it.outcome != MirzaRedoProbe.Outcome.SAME)
                missSwipeFixed(redo.replaced, written.trim(), if (origin == MirzaRedoProbe.Origin.SWIPE) "swipe" else if (picked) "pick" else "typed")
        }
    }
    /** A key that is not a whole-word delete: a character is typed, a backspace deletes one, a cursor key moves the caret. */
    private fun countKey(primaryCode: Int) {
        val q = quality ?: return
        when {
            primaryCode == KeyCodes.DELETE -> q.deleted(1)
            primaryCode == KeyCodes.ARROW_LEFT || primaryCode == KeyCodes.ARROW_RIGHT || primaryCode == KeyCodes.ARROW_UP ||
                primaryCode == KeyCodes.ARROW_DOWN || primaryCode == KeyCodes.MOVE_HOME || primaryCode == KeyCodes.MOVE_END -> { redo.reset(); q.caretMoved() }
            primaryCode > 0 && primaryCode != KeyCodes.ENTER && primaryCode != KeyCodes.TAB && Character.isValidCodePoint(primaryCode) ->
                q.typed(String(Character.toChars(primaryCode)))
            else -> q.keyEvent()
        }
    }
    /** full_typing_daily counts: not in private mode or a sensitive field, and not with the usage switch off (review of alpha61). */
    private fun countsTyping() = !keepsNothing() && app.getmirza.qalam.Monitoring.usageAllowed()

    /** The strip: the engine's [suggestions], and the language model's words [lmWords] for the same text once they are known. */
    private fun showSuggestions(suggestions: List<CharSequence>, highlightedSuggestionIndex: Int, lmWords: List<String>, fromLayer: Set<String> = emptySet()) {
        val own = ownWordRestarting?.takeIf { suggestions.isNotEmpty() }
        // Spec پ۷: the bar does not mark a word of the other script as the one space writes (commitWordToInput keeps it out).
        val spaceAt = highlightedSuggestionIndex.takeIf { it < 0 || MirzaMixedScript.sameScript(currentComposedWord.typedWord, suggestions.getOrNull(it) ?: "") } ?: -1
        val (list, highlighted) = if (own == null) suggestions to spaceAt
            else MirzaOwnWords.offer(own.typed, suggestions, spaceAt)
        // Spec پ۱۲: a saved shortcut or «امروز» offers its text beside the typed word (one map read; not in a password field).
        val typedNow = currentComposedWord.typedWord
        savedOffers = if (fieldDigits.field.kind == FieldKind.PASSWORD || typedNow.isEmpty()) emptyList() else MirzaSavedTextStore.peek()?.offers(typedNow).orEmpty() + wrongLanguageOffer(typedNow)
        spellWords = if (!keepsNothing() && typedNow.isNotEmpty()) list else emptyList()
        val merged = MirzaSavedTexts.merge(MirzaNextWordLm.merge(list, highlighted, typedNow, lmWords), highlighted, savedOffers)
        savedOffersAt = merged.offersAt
        val trimmed = MirzaSuggestionsPolicy.trim(merged.list, merged.highlighted)
        // What the person sees: the places a replacement word is looked up in.
        offered = trimmed.suggestions.map { it.toString() }
        redo.reoffered(offered)
        // The misses (a test build): what the bar shows for this count of letters; the person's saved texts are left out.
        if (typedNow.isNotEmpty() && missOut != null) noOffer.strip(typedNow.length, if (savedOffers.isEmpty()) offered else offered.filter { w -> savedOffers.none { it.label == w } })
        // full_typing_daily: which words on the strip only the next-word model gave.
        modelOnly = lmWords.filter { w -> list.none { it.toString() == w } }.toSet()
        layerOnStrip = modelOnly intersect fromLayer
        // Hamidi, 2 Dec: the first time a word of the model shows on this phone, one line says what it is (once).
        // A bubble above the strip, never in the suggestions' place (coordinator, 2 Dec); marked as shown only once it shows.
        if (!keepsNothing() && trimmed.suggestions.any { it.toString() in modelOnly } && !MirzaNextWordHint.shown(this)) {
            topBar?.view?.let { strip ->
                val palette = resolvePalette()
                val toggleW = topBar?.toggleSlotWidthPx ?: 0
                val micW = topBar?.micSlotWidthPx ?: 0
                val avail = (strip.width - toggleW - micW).coerceAtLeast(0)
                val rtlStrip = currentLanguage == "fa" || currentLanguage == "ar"
                val firstX = if (rtlStrip) (strip.width - micW - avail / 6) else (toggleW + avail / 6)
                strip.post {
                    if (!MirzaNextWordHint.shown(this) && MirzaNextWordHint.showBubble(strip, firstX, palette.icon, palette.background) != null)
                        MirzaNextWordHint.markShown(this)
                }
            }
        }
        if (countsTyping() && trimmed.suggestions.isNotEmpty()) typingDaily().apply {
            val fromModel = trimmed.suggestions.count { it.toString() in modelOnly }
            shown(model = fromModel, tables = trimmed.suggestions.size - fromModel)
            if (lmWords.isNotEmpty()) lmActive(true)
        }
        ownWordOffer = own?.takeIf { trimmed.suggestions.any { s -> s.toString() == it.typed } }
        ownWordShown = ownWordOffer
        super.setSuggestions(trimmed.suggestions, trimmed.highlightedIndex)
        if (isPredictionOn() && isShowSuggestionsEnabled() && (typedNow.isNotEmpty() || lmNextWords)) {
            quality?.suggestions(trimmed.suggestions.isNotEmpty())
        }
        hideAskStripActions(inputViewContainer)
        topBar?.setSuggestionsVisible(MirzaTopBarPolicy.showSuggestions(trimmed.suggestions.size, cursorAtStart))
        syncTopBarVisibility()
    }

    /**
     * Spec پ۱۳: the word meant when the other language's letters were on («sghl» → «سلام»), offered beside the typed
     * word like a saved text: never written by Space, nothing learned. Only in ordinary text fields, not in private mode.
     */
    private fun wrongLanguageOffer(typed: CharSequence): List<MirzaSavedTexts.Offer> {
        if (!RemoteFlags.on(RemoteFlags.WRONG_LANGUAGE)) return emptyList()
        if (typed.length < MirzaWrongLanguage.MIN_LENGTH || privacyFence || keepsNothing() || fieldDigits.field.kind != FieldKind.TEXT) return emptyList()
        val layout = currentAlphabetKeyboard?.keyboardId
        if (layout != MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID && layout != MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID) return emptyList()
        val word = MirzaWrongLanguage.offer(typed) ?: return emptyList()
        // A word the person's dictionary or the Persian lists know (the real-word table too) is meant as typed.
        if (suggest.isValidWord(typed) || MirzaTypoFix.fixer?.listed(typed.toString()) == true) return emptyList()
        return listOf(MirzaSavedTexts.Offer(word, word, sensitive = false))
    }

    /** A7: the space-bar slide's cursor work; its deferred reads run once at the end ([reportOwnWords] and the offer). */
    private val spaceSlide = MirzaSpaceSlideControl(
        connection = { if (clipSearch?.isOpen == true) null else currentInputConnection },
        selection = { mGlobalSelectionStartPositionDangerous to mGlobalCursorPositionDangerous },
        catchUp = {
            reportOwnWords(mGlobalSelectionStartPositionDangerous, mGlobalCursorPositionDangerous)
            if (!ownWords.isEmpty) editConnection?.let { performRestartWordSuggestion(it) }
        },
        pressCancelled = { MirzaTouchBias.shared.pressUp() }, // A6 counts the space press as ended
        stepStarts = { forgetUnreportedOwnEdits() }, // س۲: the slide's reports are moves, not late typing
        multiLine = { (currentInputEditorInfo?.inputType ?: 0) and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 },
    )

    /** ن۲ (owner, 27 Nov): with the setting on, the space-bar slide switches the language; off, it is [spaceSlide]'s. */
    private val spaceLanguageSlide = MirzaSpaceLanguageSlide(
        cursor = spaceSlide,
        pressCancelled = { MirzaTouchBias.shared.pressUp() },
        onLanguageSlideEnd = { spaceLanguagePill?.release() },
        onCursorSlide = { on ->
            if (on) cursorModeOverlay?.show(askContainerView?.standardKeyboardView as? View) else cursorModeOverlay?.hide()
        },
    ) { next ->
        // The languages that are on, in the language key's order; from a symbols page the letters last shown count.
        val ids = keyboardSwitcher.enabledKeyboardsBuilders.map { it.id.toString() }
        val at = ids.indexOf(currentAlphabetKeyboard?.keyboardId?.toString())
        if (at >= 0 && ids.size > 1) {
            val fromName = currentAlphabetKeyboard?.keyboardName
            keyboardSwitcher.nextAlphabetKeyboard(currentInputEditorInfo, ids[(at + (if (next) 1 else ids.size - 1)) % ids.size])
            val toName = currentAlphabetKeyboard?.keyboardName ?: ""
            val density = resources.displayMetrics.density
            val spaceHeight = (askContainerView?.standardKeyboardView as? AnyKeyboardViewBase)
                ?.keyboard?.keys?.firstOrNull { it.primaryCode == KeyCodes.SPACE }?.height ?: Math.round(50f * density)
            val anchorBottomPx = spaceHeight + (askContainerView?.bottomPadding ?: 0) + Math.round(12f * density)
            spaceLanguagePill?.show(fromName, toName, movedRight = next, anchorBottomPx = anchorBottomPx)
            true
        } else {
            false
        }
    }

    /** One read of the field, only while there are own-word records (R1): no time window, the text decides. */
    private fun reportOwnWords(newSelStart: Int, newSelEnd: Int) {
        if (!ownWords.isEmpty) {
            // After the keyboard's own edit at or past the verified text the text up to the cursor is enough (the usual
            // typing); anything else reads the whole field.
            val prefixEnough = ownWords.hasPending && newSelStart == newSelEnd && newSelEnd >= ownWords.verifiedLength
            ownWords.onReport(if (prefixEnough) ownWordsTextBefore() else ownWordsText())
            if (ownWords.isEmpty) ownWordOffer = null
            if (ownWords.isEmpty) ownWordRefused("dropped at a report (prefix=$prefixEnough)")
        } else {
            ownWords.onReport(null)
        }
    }

    /** Where the cursor was at the last report of this field; a Send that restarts the input shows it was text before. */
    private var lastSelEnd = 0

    private fun fieldIsEmpty(): Boolean {
        val ic = currentInputConnection ?: return false
        return ic.getTextBeforeCursor(1, 0)?.isEmpty() == true && ic.getTextAfterCursor(1, 0)?.isEmpty() == true
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        // Before the engine restarts suggestions at the cursor (O-1): a field change the keyboard did not make drops
        // the own-word records first, so no offer is made from a stale place.
        // The digit run goes on only through the echo of the digit itself: one character on, nothing selected (D-4).
        val appEdit = !ownEditSinceReport // the app or a tap changed the field, not this keyboard
        if (!ownEditSinceReport || newSelStart != newSelEnd || newSelEnd - oldSelEnd !in 0..1) digitRunOpen = false
        // A tap, or text the app or voice put in: what follows does not replace the erased word.
        if (appEdit && kotlin.math.abs(newSelEnd - oldSelEnd) > 1) redo.reset()
        if (!ownEditSinceReport) {
            touchWordStart = false // A6: the app or a tap moved the cursor
            layerWord = null // nothing the cursor walks over is learned
        }
        ownEditSinceReport = false
        if (appEdit) dropWritingHint(passed = false) // the cursor or the text moved under the line
        // An open write of «مرتب کن» or a restore: the app's report may show it applied (final review).
        if (pendingWrite != null) finishPendingWrite(force = false)
        pendingDeleted = 0
        pendingRegion = Int.MAX_VALUE
        // A7 (review 1, finding 4): a space-bar slide's own cursor moves are read once, after its last place.
        if (!spaceSlide.deferReads(newSelStart)) reportOwnWords(newSelStart, newSelEnd)
        digitUndo?.first?.let { if (it.start != newSelStart || it.end != newSelEnd) digitUndo = null }
        if (topBar?.isAiOpen == true) syncFieldEmpty()
        if (newSelStart == 0 && newSelEnd == 0) offerPasteAgainIfEmpty()
        voicePanel.onSelectionReported(newSelStart, newSelEnd, candidatesStart) // an editor change ends a voice command's undo (V5, review 3)
        // A marked dictation (a test build's misses): the field is read once the person pauses, never on a key.
        if (voiceFix.watching) {
            mainHandler.removeCallbacks(voiceSeen)
            mainHandler.postDelayed(voiceSeen, VOICE_READ_MS)
        }
        mainHandler.removeCallbacks(selectionOffer)
        if (selectedWord != null) {
            selectedWord = null
            // A letter or swipe typed over the selection is composing now: its strip stays.
            if (currentComposedWord.typedWord.isEmpty()) clearSuggestions()
        }
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // After the engine: it drops the strip for a selection. Dragging the handles reports many times over.
        if (newSelStart != newSelEnd) mainHandler.postDelayed(selectionOffer, SELECTION_SETTLE_MS)
        if (parenOpened) parenOpenedReport(newSelStart, newSelEnd) // پ۱۴
        if (bracketKey != 0) bracketReport(newSelStart, newSelEnd)
        // Moving the cursor away from the word ends its whole-word backspace (spec پ۴ب).
        lastWord.onSelection(newSelStart, newSelEnd, inputSession) { snapshot(lastWord.lookBehind) }
        lastSelEnd = newSelEnd
        holdPassword()
        // A card number is 16 digits: looked for once typing pauses, off the key path.
        mainHandler.removeCallbacks(vaultCheck)
        mainHandler.postDelayed(vaultCheck, CARD_CHECK_MS)
        if (!cardWarned && newSelStart == newSelEnd && newSelEnd >= 16) {
            mainHandler.removeCallbacks(cardCheck)
            mainHandler.postDelayed(cardCheck, CARD_CHECK_MS)
        }
        val atStart = newSelStart <= 0 && newSelEnd <= 0
        // Owner, 24 Nov: with no suggestions the bar shows its buttons. Deleting everything left the last word's
        // suggestions on the strip (emulator: «س سال سه» in an empty field).
        if (atStart && !cursorAtStart) topBar?.setSuggestionsVisible(false)
        cursorAtStart = atStart
        if (atStart) touchWordStart = true
        // As Samsung (owner, 19 Dec 2026): the app's Send button emptied a field that held text; a symbols page goes back to
        // the letters, as it does after this keyboard's own Enter. Backspace and the number pads and the code page stay.
        if (appEdit && atStart && oldSelEnd >= 2 && fieldIsEmpty() && !isInAlphabetKeyboardMode && !codePageOpen && fieldDigits.field.kind !in PAD_KINDS) {
            onKey(KeyCodes.KEYBOARD_MODE_CHANGE, null, 0, intArrayOf(KeyCodes.KEYBOARD_MODE_CHANGE), true)
        }
        pushTouchContext()
        // The text around the cursor may now want the other digits (ع۱): checked once typing pauses, off the key path.
        if (MirzaFieldDigits.rowKeys(if (isInAlphabetKeyboardMode) currentKeyboard else null).isNotEmpty()) {
            digitHandler.removeCallbacks(digitRefresh)
            digitAsk++ // an answer read before this report is stale
            digitHandler.postDelayed(digitRefresh, DIGIT_REFRESH_MS)
        }
    }

    // ---- A card number about to be given away ----------------------------------------------------------------------

    /** The warning now over the bar, or null (tests read it). */
    internal val cardWarning: String? get() = cardRow?.message

    /** Taps «×» on the warning (tests). */
    internal fun cardWarningClose() {
        cardRow?.view?.findViewWithTag<View>(MirzaCardWarningRow.CLOSE_TAG)?.performClick()
    }

    private fun checkForCard() {
        val ic = currentInputConnection ?: return
        val target = currentInputEditorInfo?.packageName ?: return
        val session = inputSession
        beforeWordReader().execute {
            val before = runCatching { ic.getTextBeforeCursor(CARD_LOOK_BEHIND, 0) }.getOrNull() ?: return@execute
            if (!MirzaCardGuard.endsWithCard(before)) return@execute
            val reason = MirzaCardGuard.reason(this, target) ?: return@execute
            val key = "card|$reason|$target"
            if (MirzaCardGuard.isClosed(this, key)) return@execute
            mainHandler.post {
                if (session != inputSession || cardWarned) return@post
                warnKey = key
                warn(reason)
            }
        }
    }

    private fun warn(reason: MirzaCardGuard.Reason) {
        if (!RemoteFlags.on(RemoteFlags.RISK_WARNING)) return
        cardWarned = true
        cardRow?.show(MirzaCardGuard.message(reason))
        // The reason only: no app, no digit.
        app.getmirza.qalam.Monitoring.event("phishing_warning_shown", mapOf("reason" to reason.name))
    }

    // ---- What to say or offer as a field opens ---------------------------------------------------------------------

    /** The offers now over the bar (tests read and tap them). */
    internal val vaultOffers: MirzaVaultRow? get() = vaultRow

    /** A password or card field in a risky place is warned about before a key is typed; else what is kept is offered. */
    private fun guardField() {
        val info = currentInputEditorInfo ?: return
        val target = info.packageName ?: return
        val kind = fieldDigits.field.kind
        val session = guardSession
        val hint = info.hintText
        val formLike = fieldDigits.field.formLike || MirzaVault.isNameField(hint)
        val web = isWebField(info.inputType)
        val secret = isHiddenPassword(info.inputType)
        val browser = MirzaCardGuard.isBrowser(target)
        // Left the password field: a tap on «sign in» takes it away before most people look at the bar.
        if (heldLogin?.let { SystemClock.elapsedRealtime() >= it.until } == true) heldLogin = null
        // Not on a password field, a shown one included: there the field itself is what would be kept.
        val later = kind != FieldKind.PASSWORD && kind != FieldKind.CARD && kind != FieldKind.ONE_TIME_CODE
        val held = heldLogin?.takeIf { RemoteFlags.on(RemoteFlags.VAULT_OFFER) && it.app == target && later && !secret && !privateNow() }
        beforeWordReader().execute {
            var reason: MirzaCardGuard.Reason? = null
            if (kind == FieldKind.PASSWORD || kind == FieldKind.CARD) {
                reason = MirzaCardGuard.reason(this, target)
            }
            // A sign-in is for an app's own fields only: a web page inside any app may be anybody's.
            val login = if (browser || web) null else MirzaVault.login(this, target)
            val values = when {
                kind == FieldKind.PASSWORD || kind == FieldKind.CARD -> emptyList()
                MirzaVault.isNationalField(hint) -> MirzaVault.values(this, MirzaVault.Kind.NATIONAL)
                kind == FieldKind.PHONE -> MirzaVault.values(this, MirzaVault.Kind.MOBILE)
                kind == FieldKind.EMAIL -> (listOfNotNull(login?.user) + MirzaVault.values(this, MirzaVault.Kind.EMAIL)).distinct()
                kind == FieldKind.TEXT && formLike -> listOfNotNull(login?.user)
                else -> emptyList()
            }.filter { it.isNotEmpty() }
            val password = login?.password?.takeIf { secret }
            // A sign-in field is where a new phone misses its passwords, and where an unkept phrase matters.
            val signIn = kind == FieldKind.PASSWORD || kind == FieldKind.EMAIL || kind == FieldKind.PHONE || formLike
            val unseen = kind == FieldKind.PASSWORD && MirzaVault.backup(this)?.let { it.phrase.isNotEmpty() && !it.seen } == true
            val restore = signIn && !unseen && MirzaVaultBackup.offerRestore(this)
            mainHandler.post {
                if (session != guardSession) return@post
                // The warning lies over the offer: «×» uncovers it.
                reason?.let {
                    val key = "field|$it|$target"
                    if (!MirzaCardGuard.isClosed(this, key)) {
                        warnKey = key
                        warn(it)
                    }
                }
                val more = listOfNotNull(
                    // Not what is already kept.
                    held?.takeIf { it.password != login?.password }?.let { keepOffer { saveLogin(it.app, it.user, it.password) } },
                    if (unseen) phraseOffer(tr("عبارت بازیابی را نگه دارید", "Keep your recovery phrase")) else null,
                    if (restore) restoreOffer() else null,
                )
                if (password == null && values.isEmpty()) {
                    if (more.isNotEmpty()) vaultRow?.show(more)
                    return@post
                }
                val offers = if (password != null) {
                    val name = login.user.takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()
                    // Only into an empty field, so the offer does not stand over a password already there.
                    if (!fieldIsEmpty()) return@post
                    listOf(tr("پر کردن رمز$name", "Fill the password$name") to { askThenFill() })
                } else {
                    // An empty field only: what is already written is not replaced.
                    if (!fieldIsEmpty()) return@post
                    values.map { value -> value to { fill(session, value, "value") } }
                }
                vaultRow?.show(offers + more)
                app.getmirza.qalam.Monitoring.event("vault_offered", mapOf("what" to if (password != null) "password" else "value"))
            }
        }
    }

    /** A field of a web page, in a browser or in a web view inside an app. */
    private fun isWebField(inputType: Int): Boolean = inputType and EditorInfo.TYPE_MASK_CLASS == EditorInfo.TYPE_CLASS_TEXT &&
        inputType and EditorInfo.TYPE_MASK_VARIATION in WEB_VARIATIONS

    /** A field the app itself declares a hidden password of its own screen: the only place a password is kept or filled. */
    private fun isHiddenPassword(inputType: Int): Boolean {
        val variation = inputType and EditorInfo.TYPE_MASK_VARIATION
        return when (inputType and EditorInfo.TYPE_MASK_CLASS) {
            EditorInfo.TYPE_CLASS_TEXT -> variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
            EditorInfo.TYPE_CLASS_NUMBER -> variation == EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** The whole field, or null when the app does not answer. */
    private fun wholeField(ic: InputConnection): String? = runCatching {
        val before = ic.getTextBeforeCursor(VAULT_LOOK, 0) ?: return null
        val after = ic.getTextAfterCursor(VAULT_LOOK, 0) ?: return null
        before.toString() + after.toString()
    }.getOrNull()

    private fun fieldIdentity(info: EditorInfo): List<Any?> = listOf(info.packageName, info.fieldId, info.inputType, info.imeOptions, info.hintText?.toString())

    private fun askThenFill() {
        val field = guardedField ?: return
        val asked = WaitingFill(field, SystemClock.elapsedRealtime() + FILL_WAIT_MS)
        waitingFill = asked
        MirzaUnlock.ask(this) { ok ->
            mainHandler.post {
                if (!ok) {
                    if (waitingFill === asked) waitingFill = null
                    return@post
                }
                asked.unlocked = true
                fillWhenUnlocked()
            }
        }
    }

    /** The lock's screen takes the focus; the password goes in once the field that asked for it has it back. */
    private fun fillWhenUnlocked() {
        val waiting = waitingFill ?: return
        if (SystemClock.elapsedRealtime() > waiting.until) {
            waitingFill = null
            return
        }
        // The field that has the keys now, not only the last one the keyboard was shown for.
        if (!waiting.unlocked || currentInputEditorInfo?.let { fieldIdentity(it) } != waiting.field) return
        val target = currentInputEditorInfo?.packageName ?: return
        waitingFill = null
        beforeWordReader().execute {
            // Read again: the app under that name must still be the one the password was kept for.
            val password = MirzaVault.login(this, target)?.password ?: return@execute
            mainHandler.post {
                // Judged by the field itself: the keyboard may have been drawn again, for this very field, meanwhile.
                if (currentInputEditorInfo?.let { fieldIdentity(it) } != waiting.field) return@post
                vaultRow?.hide()
                fill(guardSession, password, "password")
            }
        }
    }

    private fun fill(session: Int, value: String, what: String) {
        if (session != guardSession) return
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        ic.finishComposingText()
        val before = ic.getTextBeforeCursor(VAULT_LOOK, 0)?.length ?: 0
        val after = ic.getTextAfterCursor(VAULT_LOOK, 0)?.length ?: 0
        ic.deleteSurroundingText(before, after)
        ic.commitText(value, 1)
        ic.endBatchEdit()
        app.getmirza.qalam.Monitoring.event("vault_filled", mapOf("what" to what))
    }

    /** Once typing pauses: offers to keep what now fills the field. Nothing is kept without that tap. */
    private fun checkForVault() {
        if (!RemoteFlags.on(RemoteFlags.VAULT_OFFER)) return
        val info = currentInputEditorInfo ?: return
        val target = info.packageName ?: return
        val ic = currentInputConnection ?: return
        val kind = fieldDigits.field.kind
        val session = guardSession
        val hint = info.hintText
        val secret = isHiddenPassword(info.inputType)
        val appOwnSecret = secret && !MirzaCardGuard.isBrowser(target) && !isWebField(info.inputType)
        // Only a field that looks like part of a sign-in gives the name a password goes with.
        val namesPerson = kind == FieldKind.EMAIL || kind == FieldKind.PHONE || fieldDigits.field.formLike || MirzaVault.isNameField(hint)
        if (kind == FieldKind.CARD || kind == FieldKind.ONE_TIME_CODE) return
        // A password field is always private to the engine; there only the person's own switch stops the offer.
        if (userPrivate || (kind != FieldKind.PASSWORD && privateNow())) return
        if (kind == FieldKind.PASSWORD && !appOwnSecret) return
        // Only a field that may hold one of the things kept is read: a chat or a note is never looked at.
        if (kind != FieldKind.PASSWORD && !namesPerson && !MirzaVault.isNationalField(hint)) return
        beforeWordReader().execute {
            val whole = wholeField(ic) ?: return@execute
            val text = whole.trim()
            if (kind == FieldKind.PASSWORD) {
                if (whole.length < MIN_PASSWORD || whole.length >= VAULT_LOOK) return@execute
                if (MirzaVault.login(this, target)?.password == whole) return@execute
                mainHandler.post {
                    if (session != guardSession) return@post
                    vaultRow?.show(listOf(keepOffer { keepPassword(session, target) }))
                }
                return@execute
            }
            var what = MirzaVault.kindOf(text)
            // Ten digits may be many things: a national code is taken only from a field that asks for it.
            if (what == MirzaVault.Kind.NATIONAL && !MirzaVault.isNationalField(hint)) what = null
            val known = what != null && Digits.toLatin(text) in MirzaVault.values(this, what)
            mainHandler.post {
                if (session != guardSession) return@post
                if (namesPerson && text.isNotEmpty() && text.length <= MAX_NAME && text.none { it.isWhitespace() }) lastName = target to text
                if (what == null || known) {
                    // The field no longer holds what was offered.
                    if (vaultRow?.shown?.isNotEmpty() == true && text.isNotEmpty()) vaultRow?.hide()
                } else {
                    vaultRow?.show(listOf(tr("ذخیره‌ی $text برای دفعه‌ی بعد", "Keep $text for next time") to {
                        beforeWordReader().execute {
                            if (MirzaVault.keep(this, what, text)) {
                                app.getmirza.qalam.Monitoring.event("vault_saved", mapOf("what" to what.name))
                                backUpByItself()
                            }
                        }
                    }))
                }
            }
        }
    }

    /**
     * Read at every change of an app's own password field, not at the typing pause: a quick tap on «sign in» takes the
     * field away, and a copy from the last pause could be a cut-off password. An emptied field keeps the last one: apps
     * clear it as they sign in.
     */
    private fun holdPassword() {
        if (!RemoteFlags.on(RemoteFlags.VAULT_OFFER)) return
        val info = currentInputEditorInfo ?: return
        val target = info.packageName ?: return
        if (fieldDigits.field.kind != FieldKind.PASSWORD || userPrivate) return
        if (!isHiddenPassword(info.inputType) || isWebField(info.inputType) || MirzaCardGuard.isBrowser(target)) {
            // A password corrected while it is shown (the «eye» button) makes the held one an old one.
            val held = heldLogin?.takeIf { it.app == target } ?: return
            val shown = wholeField(currentInputConnection ?: return)
            if (!shown.isNullOrEmpty() && shown != held.password) heldLogin = null
            return
        }
        val whole = wholeField(currentInputConnection ?: return) ?: return
        if (whole.isEmpty()) return
        heldLogin = if (whole.length < MIN_PASSWORD || whole.length >= VAULT_LOOK) null
        else HeldLogin(target, nameFor(target), whole, SystemClock.elapsedRealtime() + HELD_LOGIN_MS)
    }

    private fun keepPassword(session: Int, target: String) {
        if (session != guardSession || currentInputEditorInfo?.packageName != target) return
        // Read at the tap: what is in the field now, not what was there when the offer came.
        val password = wholeField(currentInputConnection ?: return) ?: return
        if (password.length < MIN_PASSWORD || password.length >= VAULT_LOOK) return
        saveLogin(target, nameFor(target), password)
    }

    private fun nameFor(target: String) = lastName?.takeIf { it.first == target }?.second.orEmpty()

    private fun keepOffer(keep: () -> Unit): Pair<String, () -> Unit> =
        tr("ذخیره‌ی رمز برای دفعه‌ی بعد", "Keep this password for next time") to keep

    private fun saveLogin(target: String, user: String, password: String) {
        heldLogin = null
        vaultRow?.hide()
        beforeWordReader().execute {
            if (MirzaVault.keepLogin(this, target, user, password)) {
                app.getmirza.qalam.Monitoring.event("vault_saved", mapOf("what" to "password"))
                backUpByItself()
            }
        }
    }

    /** The first thing kept goes to the account by itself (owner, 26 Dec 2026); the row says so and what is left to do. */
    private fun backUpByItself() {
        val session = guardSession
        MirzaVaultBackup.io.execute {
            val offer = when (val result = MirzaVaultBackup.auto(this)) {
                is MirzaVaultBackup.Result.Done -> result.phrase?.let { phraseOffer(tr("پشتیبان گرفته شد · عبارت بازیابی را نگه دارید", "Backed up · keep your recovery phrase")) }
                MirzaVaultBackup.Result.Exists -> restoreOffer()
                MirzaVaultBackup.Result.SignedOut -> tr("برای ماندن رمزها روی گوشی تازه، وارد حساب شوید", "Sign in so your passwords survive a new phone") to ::openMirza
                else -> null
            } ?: return@execute
            mainHandler.post { if (session == guardSession) vaultRow?.show(listOf(offer)) }
        }
    }

    private fun phraseOffer(words: String): Pair<String, () -> Unit> = words to { openVault(MirzaVaultActivity.SHOW_PHRASE) }

    private fun restoreOffer(): Pair<String, () -> Unit> =
        tr("رمزهای قبلی‌تان را برگردانید", "Bring your passwords back") to { openVault(MirzaVaultActivity.RESTORE) }

    private fun openVault(task: String) {
        startActivity(Intent(this, MirzaVaultActivity::class.java).putExtra(MirzaVaultActivity.TASK, task).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openMirza() {
        packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---- Digits follow the field (spec پ۹, ع۱–ع۵) -------------------------------------------------------------------

    /** Labels the Persian number row for the field and the text before the cursor (one read of the field). */
    private fun refreshDigitRow(keyboard: com.anysoftkeyboard.keyboards.AnyKeyboard? = if (isInAlphabetKeyboardMode) currentKeyboard else null) {
        if (MirzaFieldDigits.rowKeys(keyboard).isEmpty()) return
        digitAsk++ // this read is newer than one on its way
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(DIGIT_LOOK_BEHIND, 0) }.getOrNull() ?: ""
        labelDigitRow(keyboard, fieldDigits.wanted(before, keyboard))
    }

    /** Counts the reads for the number row: only the answer to the last one labels it. */
    private var digitAsk = 0

    /**
     * The same refresh once typing pauses (after each cursor report), with the field read on the reading worker (owner,
     * 14 Dec 2026: «the keyboard feels slow»). The read is a round trip to the app, which is busy drawing the letter just
     * typed; on the main thread it held up the next touch. The labels are set on the main thread, if nothing changed.
     */
    private fun refreshDigitRowOffMain() {
        val keyboard = if (isInAlphabetKeyboardMode) currentKeyboard else null
        if (MirzaFieldDigits.rowKeys(keyboard).isEmpty()) return
        val ic = currentInputConnection ?: return refreshDigitRow(keyboard)
        val ask = ++digitAsk
        beforeWordReader().execute {
            val before = runCatching { ic.getTextBeforeCursor(DIGIT_LOOK_BEHIND, 0) }.getOrNull() ?: ""
            mainHandler.post {
                val now = if (isInAlphabetKeyboardMode) currentKeyboard else null
                if (ask == digitAsk && now === keyboard && currentInputConnection === ic) labelDigitRow(keyboard, fieldDigits.wanted(before, keyboard))
            }
        }
    }

    private fun labelDigitRow(keyboard: com.anysoftkeyboard.keyboards.AnyKeyboard?, shape: DigitShape?) {
        // پ۱۷: code mode types Latin digits, whatever the field and the text before the cursor.
        if (fieldDigits.label(keyboard, if (codeOn) DigitShape.LATIN else shape)) (askContainerView?.standardKeyboardView as? AnyKeyboardViewBase)?.invalidateAllKeys()
    }

    /** The paste target now: the field's digit shape at the cursor, none in a password field (ع۳, ع۵). */
    private fun readPasteTarget(): DigitShape? {
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(DIGIT_LOOK_BEHIND, 0) }.getOrNull()
        return fieldDigits.updatePasteTarget(before, currentAlphabetKeyboard)
    }

    /** The clip variants' digit hook (ع۳): the target is read when the page or the chip is shown. */
    private val pasteDigits: (String, ClipKind) -> List<MirzaClipVariants.Variant> = { text, _ -> Digits.pasteChoices(text, fieldDigits.pasteTarget) }

    /** The chip's first choice: the clip in the field's digit shape, when it differs (never for a password clip). */
    private fun chipChoice(shown: MirzaClipChip.Shown, clipboard: MirzaClipboard): MirzaClipVariants.Variant? {
        chipDigitShape = null
        if (shown.masked) return null
        val text = clipboard.chip.pasteText() ?: return null
        val target = readPasteTarget() ?: return null
        val choice = Digits.pasteChoices(text, target).firstOrNull() ?: return null
        chipDigitShape = target
        return choice
    }

    /** One coherent read of the selection and its range; null when nothing is selected or the app does not say. */
    private fun selection(): SelectionSnapshot? {
        val ic = editConnection ?: return null
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                ic.getSurroundingText(0, 0, 0)?.takeIf { it.offset >= 0 }?.let { st ->
                    val a = st.selectionStart
                    val b = st.selectionEnd
                    if (a < 0 || b <= a || b > st.text.length) return@runCatching null
                    return@runCatching SelectionSnapshot(st.text.subSequence(a, b).toString(), st.offset + a, st.offset + b)
                }
            }
            val e = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return@runCatching null
            val text = e.text ?: return@runCatching null
            val a = e.selectionStart
            val b = e.selectionEnd
            if (e.startOffset < 0 || a < 0 || b <= a || b > text.length) return@runCatching null
            SelectionSnapshot(text.subSequence(a, b).toString(), e.startOffset + a, e.startOffset + b)
        }.getOrNull()
    }

    /** «بیشتر» opens: offer «عدد لاتین» or «عدد فارسی» when the selection has digits (ع۴; never in a password field). */
    private fun offerDigitConversion() {
        val snap = if (fieldDigits.field.allowsConversion) selection() else null
        if (digitUndo != null && digitUndo?.first != snap) digitUndo = null
        val target = snap?.let { Digits.toggleTarget(it.text) }
        digitOffer = snap?.takeIf { target != null }
        topBar?.setDigitAction(
            when (target) {
                DigitShape.LATIN -> tr("عدد لاتین", "Latin digits")
                DigitShape.PERSIAN -> tr("عدد فارسی", "Persian digits")
                null -> null
            },
        )
    }

    /**
     * Converts the digits of the selection the row offered (ع۴): only when the field's selection is still exactly that
     * text at that range (one read); else nothing changes. The converted text stays selected, so a second tap undoes it.
     */
    private fun convertSelectedDigits() {
        val offered = digitOffer ?: return
        digitOffer = null
        if (!fieldDigits.field.allowsConversion) return
        val ic = editConnection ?: return
        val now = selection() ?: return
        if (now != offered) return
        // The second tap on the converted selection gives back exactly what was there (D-3: mixed shapes, marks).
        val back = digitUndo?.takeIf { it.first == now }?.second
        // The characters bordering the selection: a part of «1.2.3» is judged as the whole number (R8).
        val before = runCatching { ic.getTextBeforeCursor(DIGIT_CONTEXT, 0) }.getOrNull() ?: ""
        val after = runCatching { ic.getTextAfterCursor(DIGIT_CONTEXT, 0) }.getOrNull() ?: ""
        val converted = back ?: Digits.toggleTarget(now.text)?.let { Digits.to(now.text, it, before, after) } ?: return
        if (converted == now.text || converted.length != now.text.length) return
        beforeKeyboardEdit(now.start..now.end) // the checked range (O-3)
        abortCorrectionAndResetPredictionState(false)
        val result = MirzaRangeEdit.replace(ic, now, converted, rangeReplace = android.os.Build.VERSION.SDK_INT >= 34, read = ::selection)
        // The exact restore is armed only when the converted text is verified selected (R8).
        digitUndo = if (result == MirzaRangeEdit.Result.WRITTEN_SELECTED && back == null) SelectionSnapshot(converted, now.start, now.end) to now.text else null
    }

    /** WorkManager switching its receiver in this app (the update download) is no add-on change: the keys stay (U1). */
    override fun onCriticalPackageChanged(eventIntent: Intent) {
        val changed = eventIntent.getStringArrayExtra(Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST)
        if (MirzaOwnPackageChange.componentsOnly(eventIntent.action, eventIntent.data?.schemeSpecificPart, packageName, changed)) return
        super.onCriticalPackageChanged(eventIntent)
    }

    override fun getSettingsInputMethodId(): String =
        ComponentName(application, app.getmirza.qalam.FlowKeyboardService::class.java).flattenToShortString()

    // ---- Mode switching & toolbar actions -------------------------------------------------------

    /** When the person came back from the voice screen to the keys (0: not waiting); the first key they use is logged. */
    private var voiceBackAt = 0L

    private fun switchToKeys() {
        voiceBackAt = SystemClock.elapsedRealtime()
        if (modeController.mode == KeyboardMode.VOICE) quality?.returnToKeys()
        voicePanel.qualityBackToTyping()
        // Nothing is written here. Records of offline voice text made since the last edit stay, also the word right
        // before the cursor (A4: the last dictated word must be restorable); any other state ends as before.
        if (offlineTidyFresh) { endTypedState(); ownWordOffer = null } else foreignInsert()
        MirzaSpeed.waitForFrame(MirzaSpeed.SWITCH, SystemClock.uptimeMillis())
        modeController.showKeys()
        syncModeVisibility()
        voiceMark()
    }

    private fun switchToVoice() {
        voiceEnd()
        // Close emoji / utility overlay if open before switching back to voice.
        closePages()
        handleCloseRequest()
        // A word still being typed is finished first, as before a paste: dictated text is written with commitText,
        // which would replace the unfinished word (V5 review 4, B).
        abortCorrectionAndResetPredictionState(false)
        editConnection?.finishComposingText()
        beforeKeyboardEdit(null) // voice text goes in without the keys, anywhere the cursor goes

        MirzaSpeed.waitForFrame(MirzaSpeed.SWITCH, SystemClock.uptimeMillis())
        voicePanel.closeTools()
        modeController.showVoice()
        syncModeVisibility()
    }

    private fun ensureVoiceView() {
        val holder = voiceView as? FrameLayout ?: return
        if (holder.childCount > 0) return
        holder.addView(voicePanel.createView(), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // The window is already shown: ask for the insets again, or the panel's bottom padding misses the system bar.
        ViewCompat.requestApplyInsets(holder)
    }

    private fun syncModeVisibility() {
        if (modeController.mode == KeyboardMode.VOICE) ensureVoiceView()
        val isVoice = modeController.mode == KeyboardMode.VOICE && !voiceRewriteReview
        voiceView?.visibility = if (isVoice) View.VISIBLE else View.GONE
        com.anysoftkeyboard.mirza.MirzaDiag.voice(isVoice)
        askShell?.visibility = if (isVoice) View.INVISIBLE else View.VISIBLE
        ratingBar.onModeVisible(modeController.mode == KeyboardMode.KEYS && !voiceRewriteReview)
        englishOffer.onModeVisible(modeController.mode == KeyboardMode.KEYS && !voiceRewriteReview)
        syncTopBarVisibility()
    }

    // Inline autofill: the engine's own handler put an icon in its strip, which Mirza hides, so the suggestions of a
    // password manager were nowhere. They go to Mirza's own row. The request does not wait for the view: the system
    // asks at the first focus, before the keyboard is made, and «no view yet» told it we show none.
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest {
        val height = resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)
        val width = resources.displayMetrics.widthPixels
        val least = Size(minOf(resources.getDimensionPixelSize(AskR.dimen.inline_suggestion_min_width), width), minOf(resources.getDimensionPixelSize(AskR.dimen.inline_suggestion_min_height), height))
        val style = UiVersions.newStylesBuilder().addStyle(InlineSuggestionUi.newStyleBuilder().build()).build()
        val spec = InlinePresentationSpec.Builder(least, Size(width, height)).setStyle(style).build()
        return InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(MAX_AUTOFILL_CHIPS).build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val row = autofillRow ?: return false
        val answer = ++autofillAnswer
        row.clear()
        val suggestions = if (RemoteFlags.on(RemoteFlags.AUTOFILL)) response.inlineSuggestions.take(MAX_AUTOFILL_CHIPS) else emptyList()
        if (suggestions.isEmpty()) return false
        ui("autofill_shown")
        val height = resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)
        val size = Size(ViewGroup.LayoutParams.WRAP_CONTENT, height)
        // The pinned ones (the manager's own button) first, as the system asks.
        suggestions.sortedByDescending { it.info.isPinned }.forEachIndexed { at, suggestion ->
            // Chips are inflated later and in any order: each takes its own place. A late one of an old answer is dropped.
            suggestion.inflate(this, size, mainExecutor) { chip ->
                if (chip != null && answer == autofillAnswer) row.add(chip, at)
            }
        }
        return true
    }

    private fun closeAutofillRow() {
        autofillAnswer++
        autofillRow?.clear()
    }

    private fun syncTopBarVisibility() {
        val bar = topBar?.view ?: return
        val candidateView = inputViewContainer?.candidateView
        val stripVisible = candidateView == null || candidateView.visibility == View.VISIBLE
        bar.visibility = if (stripVisible) View.VISIBLE else View.GONE
    }

    private fun handleToolbarAction(action: ToolbarAction) {
        when (action) {
            ToolbarAction.EMOJI -> togglePage(ToolbarAction.EMOJI)
            // Mirza's page, not the engine's dialog: that one showed nothing after a restart (owner, 25 Nov).
            ToolbarAction.CLIPBOARD -> togglePage(ToolbarAction.CLIPBOARD)
            ToolbarAction.AI -> ui("ai_open") // the rows are inside MirzaTopBar
            ToolbarAction.MORE -> ui("more_open")
            ToolbarAction.MIC -> { switchToVoice(); voicePanel.startListening() }
        }
    }

    /** Closes the emoji and clipboard pages, and the tool buttons show again (owner, 26 Nov). */
    private fun closePages() {
        discardRewrite()
        if (emojiPanel?.isShowing == true) ui("emoji_close")
        if (clipPanel?.isShowing == true) ui("clip_close")
        clipSearch?.close()
        emojiPanel?.hide()
        clipPanel?.hide()
        iranianPanel?.hide()
        editPanel?.hide()
        disarm() // پ۱۶: a page opened or the keyboard closed
        shots?.closeCrop()
        topBar?.setOpenPage(null)
    }

    /** The clipboard page was opened from the voice screen: closing it goes back there. */
    private var clipFromVoice = false

    /**
     * The voice screen's clipboard button (owner, 31 Dec 2026: the same clipboard in both modes): the keys' own page,
     * with its bar, search and screenshots. The saved mode stays voice, so a hidden keyboard opens on voice again.
     */
    private fun openClipboardFromVoice() {
        // As in [switchToKeys], without counting it as a return to typing.
        if (offlineTidyFresh) { endTypedState(); ownWordOffer = null } else foreignInsert()
        modeController.peekKeys()
        syncModeVisibility()
        val open = {
            if (clipPanel?.isShowing != true) togglePage(ToolbarAction.CLIPBOARD)
            clipFromVoice = true
            ui("clip_open_from_voice")
        }
        // Sideways the voice screen is shorter than the keys: the page is sized after they are laid out again.
        val frame = askContainerView
        if (voicePanel.ownHeight && frame != null) frame.post(open) else open()
    }

    private fun closeClipPage() {
        closePages()
        returnToVoice()
    }

    private fun returnToVoice() {
        if (!clipFromVoice) return
        clipFromVoice = false
        modeController.endPeek()
        syncModeVisibility()
    }

    /**
     * The emoji and clipboard buttons open their page below the bar and close it on a second tap. The bar stays as it
     * is, so the button that opened the page is where it was (owner, 26 Nov).
     */
    private fun togglePage(action: ToolbarAction) {
        val container = askContainerView ?: return
        val wasOpen = if (action == ToolbarAction.EMOJI) emojiPanel?.isShowing == true else clipPanel?.isShowing == true
        closePages()
        if (wasOpen) {
            if (action == ToolbarAction.CLIPBOARD) returnToVoice()
            return
        }
        clipFromVoice = false
        // The page takes the keys' frame under the strip: the bar is above it.
        val height = (container.height - resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)).coerceAtLeast(0)
        if (action == ToolbarAction.EMOJI) {
            emojiPanel?.show(height, container.bottomPadding)
        } else {
            readPasteTarget()
            clipPanel?.show(height, container.bottomPadding)
        }
        val opened = if (action == ToolbarAction.EMOJI) emojiPanel?.isShowing == true else clipPanel?.isShowing == true
        topBar?.setOpenPage(if (opened) action else null)
        if (opened) ui(if (action == ToolbarAction.EMOJI) "emoji_open" else "clip_open")
    }

    /**
     * The back key (owner, 26 Nov: "when we press back, the keyboard must close"). The engine's own popups close first.
     * Otherwise the keyboard hides, also with a Mirza page or row open; those reset, so the next open shows the keys.
     */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.repeatCount == 0) {
            // With the keyboard dismissed the framework still sends BACK while a field is bound: the app must get it.
            // Not super: the framework's default answer consumes BACK even then (checked with the test harness).
            if (!isInputViewShown) return false.also { com.anysoftkeyboard.mirza.MirzaDiag.hide(com.anysoftkeyboard.mirza.MirzaDiag.SRC_KEY, com.anysoftkeyboard.mirza.MirzaDiag.HIDE_NOT_SHOWN) }
            backPressHandled = true
            if (handleCloseRequest()) return true.also { com.anysoftkeyboard.mirza.MirzaDiag.hide(com.anysoftkeyboard.mirza.MirzaDiag.SRC_KEY, com.anysoftkeyboard.mirza.MirzaDiag.HIDE_CLOSED_OTHER) }
            closeByBack(com.anysoftkeyboard.mirza.MirzaDiag.SRC_KEY)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Back with no engine popup open: Mirza's pages and rows reset and the system is asked to hide the keyboard. */
    private fun closeByBack(source: Int = com.anysoftkeyboard.mirza.MirzaDiag.SRC_GESTURE) {
        com.anysoftkeyboard.mirza.MirzaDiag.hide(source, com.anysoftkeyboard.mirza.MirzaDiag.HIDE_REQUESTED)
        ui("hide_tap")
        closePages()
        topBar?.closeRows()
        requestHideSelf(0)
        mainHandler.removeCallbacks(hideCheck)
        mainHandler.postDelayed(hideCheck, 1_500)
    }

    /**
     * The Back gesture (owner, 27 Nov: "also the side-swipe Back gesture must close the keyboard"). From Android 14 the
     * engine takes the gesture with a callback on the keyboard's window, and Back then never comes as a key. That
     * callback hid the window itself, past [onKeyDown]: no page was closed and the system was not asked. It now does
     * what the Back key does.
     */
    override fun createDismissAnimationHelper(): com.anysoftkeyboard.ime.MainKeyboardBackAnimationHelper? =
        com.anysoftkeyboard.ime.MainKeyboardBackAnimationHelper.create(
            { window?.window },
            { inputViewContainer },
            { closeByBack() },
            { areAnimationsEnabled() },
        )

    /**
     * Android keeps both screen edges of every keyboard's window out of the Back gesture, so a swipe that starts on an
     * edge key is typing (Gboard has the same). The voice screen has no key at the edge, and there the owner's
     * side-swipe did nothing: while it is shown the edges are given back to the gesture. The system sets its rule
     * again at every layout, so this is checked before each frame; it changes nothing while the keys are shown.
     */
    private fun freeVoiceEdgesForBack() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val decor = window?.window?.decorView ?: return
        decor.viewTreeObserver.addOnPreDrawListener {
            val voice = voiceView?.visibility == View.VISIBLE
            if (voice && decor.systemGestureExclusionRects.isNotEmpty()) decor.systemGestureExclusionRects = emptyList()
            true
        }
    }

    /** The key-up of a back press handled above is consumed too: the system must not hide the keyboard a second time. */
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && backPressHandled) {
            backPressHandled = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleOverflowAction(action: OverflowAction) {
        when (action) {
            OverflowAction.ONE_HANDED -> {
                oneHandedState = (oneHandedState + 1) % 3
                val code = when (oneHandedState) {
                    1 -> KeyCodes.COMPACT_LAYOUT_TO_RIGHT
                    2 -> KeyCodes.COMPACT_LAYOUT_TO_LEFT
                    else -> KeyCodes.MERGE_LAYOUT
                }
                dispatchFunctionKey(code)
            }
            OverflowAction.FLOATING -> setFloating(true)
            OverflowAction.UNDO -> dispatchFunctionKey(KeyCodes.UNDO)
            OverflowAction.REDO -> dispatchFunctionKey(KeyCodes.REDO)
            OverflowAction.INCOGNITO -> {
                // The person's switch; a field that asks for private mode keeps it on whatever the switch says (X3).
                switchPrivate(!userPrivate, "more")
            }
            OverflowAction.TEXT_SELECT -> openEditPage()
            OverflowAction.CODE_PAGE -> onKey(MirzaCodeKeys.CODE_PAGE, null, 0, intArrayOf(MirzaCodeKeys.CODE_PAGE), true)
            OverflowAction.IRANIAN_TEXTS -> openIranianTexts(occasion = false)
            OverflowAction.SETTINGS -> openMirzaSettings()
            OverflowAction.WHATS_NEW -> runCatching {
                startActivity(Intent(this, MirzaWhatsNewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MirzaWhatsNewActivity.EXTRA_FROM, "more"))
            }
            OverflowAction.REPORT_PROBLEM -> runCatching {
                startActivity(Intent(this, MirzaDiagReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            OverflowAction.CONVERT_DIGITS -> convertSelectedDigits()
        }
    }

    /** The person's «خصوصی» switch, from «بیشتر», the bar's line or the clipboard page's. */
    private fun switchPrivate(on: Boolean, source: String) {
        if (on) MirzaPrivateBar.report(true, source) // before it starts: nothing is sent in private mode
        setIncognito(on, true)
        topBar?.setIncognito(privateNow())
        if (on) return
        MirzaPrivateBar.report(false, source)
        // Only where a new copy is kept now: not in an e-mail or password field, nor with the history off.
        if (clip != null && clip?.notKept() == null && MirzaClipStore.isHistoryOn(this)) sayNotice(MirzaPrivateBar.TURNED_OFF)
    }

    /** The «شعر و پیام» page below the bar, on today's occasion when the chip opened it. */
    private fun openIranianTexts(occasion: Boolean) {
        val container = askContainerView ?: return
        closePages()
        if (keepsNothing()) return
        val height = (container.height - resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)).coerceAtLeast(0)
        iranianPanel?.show(height, container.bottomPadding, occasion)
        ui("iranian_open")
        topBar?.setOpenPage(ToolbarAction.MORE)
    }

    /** A tap on a text: written at the cursor like an emoji, and the keys come back. Nothing is sent or kept. */
    private fun writeIranianText(text: String) {
        closePages()
        if (keepsNothing()) return
        val multiLine = (currentInputEditorInfo?.inputType ?: 0) and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        onText(null, MirzaIranianTexts.toWrite(text, multiLine))
    }

    // ---- «میرزا» (AI) row: tidy the text with the dictation cleanup, and put it back -------------------------------

    /** Android 14+ replaces a range in one call (InputConnection.replaceText). */
    private val rangeReplaceAvailable: Boolean get() = android.os.Build.VERSION.SDK_INT >= 34

    /** One read of the whole field and its selection, no length limit; null when the app does not say or gives a slice. */
    private fun wholeField(): FieldSnapshot? = runCatching {
        val e = editConnection?.getExtractedText(ExtractedTextRequest(), 0) ?: return@runCatching null
        val text = e.text?.toString() ?: return@runCatching null
        val a = minOf(e.selectionStart, e.selectionEnd)
        val b = maxOf(e.selectionStart, e.selectionEnd)
        if (e.startOffset != 0 || a < 0 || b > text.length) null else FieldSnapshot(text, a, b)
    }.getOrNull()

    /**
     * The AI row needs a text to work on (a user, 20 Dec 2026): in an empty field it offers only «نویسنده» and says so.
     * A field that does not give its text counts as not empty, so nothing is hidden by a guess.
     */
    private fun syncFieldEmpty() {
        topBar?.setFieldEmpty(wholeField()?.text?.isBlank() == true)
    }

    /** What «مرتب کن» asked for: the whole field read at the request, and the range it tidies (the selection, else all). */
    private class TidySource(val whole: String, val start: Int, val end: Int) {
        val text: String get() = whole.substring(start, end)
    }

    /** The selected text, else the whole field, with its place (V2 review 1, finding 3); null when the app does not say. */
    private fun tidySource(): TidySource? {
        val f = wholeField() ?: return null
        val selected = f.selStart < f.selEnd && f.text.substring(f.selStart, f.selEnd).isNotBlank()
        return if (selected) TidySource(f.text, f.selStart, f.selEnd) else TidySource(f.text, 0, f.text.length)
    }

    /**
     * «برگردان» (spec ص۴): the person's text goes back exactly in place of the tidy text, with any words already restored
     * one by one (V2), only when the whole field is exactly as the keyboard left it (checked again in the write's
     * batch, and the result read back). Any other text there, or private mode: nothing changes.
     */
    private fun restoreTidy(done: (MirzaRangeEdit.FieldResult) -> Unit) {
        val no = MirzaRangeEdit.FieldResult.NOT_WRITTEN
        val undo = tidyUndo ?: return done(no)
        if (privateNow()) return done(no)
        val field = undo.field ?: return done(no)
        val after = undo.after ?: return done(no)
        if (!undo.matches(wholeField()?.text ?: return done(no))) return done(no)
        beforeKeyboardEdit(null)
        abortCorrectionAndResetPredictionState(false)
        writeInField(field, undo.start, undo.start + after.length, undo.before, done)
    }

    /** A write [MirzaRangeEdit.replaceInField] left open: judged at the app's next report or after [WRITE_WAIT_MS]. */
    private class PendingWrite(
        val field: String, val start: Int, val end: Int, val text: String, val session: Int,
        val done: (MirzaRangeEdit.FieldResult) -> Unit,
    ) {
        lateinit var timeout: Runnable
    }

    private var pendingWrite: PendingWrite? = null

    /**
     * Writes [text] in place of [start]–[end] of the field that read [field], checked ([MirzaRangeEdit.replaceInField]),
     * then calls [done] with the result. When the range replacement is not visible yet, the app's next selection report
     * may only confirm it; the fallback write comes after [WRITE_WAIT_MS] at the earliest and only when the field still
     * reads [field] (final review: an older Compose field applies the edit on a later frame; writing again at once could
     * double the text).
     */
    private fun writeInField(field: String, start: Int, end: Int, text: String, done: (MirzaRangeEdit.FieldResult) -> Unit) {
        val ic = editConnection ?: return done(MirzaRangeEdit.FieldResult.NOT_WRITTEN)
        finishPendingWrite(force = true) // one open write at a time
        val result = MirzaRangeEdit.replaceInField(ic, field, start, end, text, rangeReplaceAvailable, ::wholeField)
        if (result != null) return done(result)
        val pending = PendingWrite(field, start, end, text, editorSession, done)
        pending.timeout = Runnable { if (pendingWrite === pending) finishPendingWrite(force = true) }
        pendingWrite = pending
        aiHandler.postDelayed(pending.timeout, WRITE_WAIT_MS)
    }

    /** The open write: confirmed when visible; with [force] (the wait is over) judged, with the checked fallback. */
    private fun finishPendingWrite(force: Boolean) {
        val p = pendingWrite ?: return
        val ic = editConnection
        val result = when {
            // Another field, or private mode since: the person's text is not written again (V2 review 1, finding 6).
            ic == null || p.session != editorSession || privateNow() -> MirzaRangeEdit.FieldResult.UNSURE
            force -> MirzaRangeEdit.afterWait(ic, p.field, p.start, p.end, p.text, ::wholeField)
            else -> MirzaRangeEdit.visible(p.field, p.start, p.end, p.text, ::wholeField) ?: return
        }
        pendingWrite = null
        aiHandler.removeCallbacks(p.timeout)
        p.done(result)
    }

    /**
     * A write the app took but changed (V2 review 2 B: a WebView's no-break spaces, a single-line field's newlines, a
     * length filter): when the text before and after the range is untouched, what stands between them is the tidy text
     * as the app keeps it, and «برگردان» can put the person's text back in its place. Null: not sure.
     */
    private fun tidyAsWritten(source: TidySource, raw: String): MirzaTidyUndo? {
        val now = wholeField()?.text ?: return null
        val prefix = source.whole.substring(0, source.start)
        val suffix = source.whole.substring(source.end)
        if (now.length < prefix.length + suffix.length || !now.startsWith(prefix) || !now.endsWith(suffix)) return null
        return MirzaTidyUndo(raw, now.substring(source.start, now.length - suffix.length), source.start, now)
    }

    /**
     * After «مرتب کن» wrote the tidy text (V2): each changed word is recorded as an own word, so the cursor on it
     * offers the person's word and one tap restores only that word. Checked against one read of the field just now.
     */
    private fun recordTidyWords(changes: List<MirzaOwnWords.Change>, undo: MirzaTidyUndo) {
        if (changes.isEmpty() || privateNow()) return
        ownWords.recordTidy(changes.map { it.copy(start = it.start + undo.start) }, inputSession)
        ownWords.measured(ownWordsText()?.takeIf { undo.matches(it) })
        if (ownWords.isEmpty) ownWordRefused("tidy records not kept")
    }

    /**
     * Offline voice text the Persian rules changed was just written (A4): as after «مرتب کن», each changed word is
     * recorded as an own word (the cursor on it offers the model's word; one tap restores only that word) and
     * «برگردان» in the «میرزا» row puts the model's whole text back. Only when one read of the field shows the written
     * text ending at the cursor; any doubt, private mode or a sensitive field ([keepsNothing]): no records, the text
     * stays as written.
     */
    private fun recordOfflineTidy() {
        // One privacy rule for every sink: private mode or a sensitive field keeps nothing of the dictated text.
        if (keepsNothing()) { lastOfflineTidy = null; return }
        val tidy = lastOfflineTidy?.takeIf { it.changes.isNotEmpty() } ?: return
        val f = wholeField() ?: return
        val start = f.selStart - tidy.text.length
        if (f.selStart != f.selEnd || start < 0 || !f.text.regionMatches(start, tidy.text, 0, tidy.text.length)) return
        val undo = MirzaTidyUndo(tidy.original, tidy.text, start, f.text)
        tidyUndo = undo
        recordTidyWords(tidy.changes, undo)
        offlineTidyFresh = !ownWords.isEmpty
        topBar?.setAiState(tr("مرتب شد", "Tidied"), true)
    }

    private fun handleAiAction(action: MirzaTopBar.AiAction) {
        val bar = topBar ?: return
        when (action) {
            MirzaTopBar.AiAction.RESTORE -> {
                if (!keepsNothing()) MirzaRatingStore.recordRewriteUndone(this)
                if (privateNow()) tidyUndo = null
                restoreTidy { result ->
                    tidyUndo = null
                    (topBar ?: bar).setAiState(
                        when (result) {
                            MirzaRangeEdit.FieldResult.VERIFIED -> tr("متن قبلی برگشت", "Your earlier text is back")
                            MirzaRangeEdit.FieldResult.UNSURE -> WRITTEN_CHECK
                            MirzaRangeEdit.FieldResult.NOT_WRITTEN -> tr("متن عوض شده؛ برگرداندن ممکن نیست", "The text has changed; it cannot be undone")
                        },
                        false,
                    )
                }
            }
            MirzaTopBar.AiAction.OPEN -> {
                syncFieldEmpty()
                // Signed out: the row offers «ورود» at once, before any tap on «مرتب کن». Not over «برگردان» for
                // offline voice text (A4): that needs no account.
                if (tidyUndo == null && !serverAction.running && !privateNow() && !api.auth.isSignedIn) {
                    serverAction.start(privateMode = false, signedIn = false, online = true)?.let(::showServerRow)
                } else if (!serverAction.running && !serverAction.signInNeedsFreshSession()) {
                    bar.setAiState(null, tidyUndo != null)
                }
            }
            MirzaTopBar.AiAction.SIGN_IN -> {
                Monitoring.event("keyboard_ai_sign_in")
                // The server refused the saved session (401): drop it here, so the account page offers a real
                // sign-in instead of showing the user as signed in. Only this keyboard's «ورود» does this.
                if (serverAction.signInNeedsFreshSession()) api.auth.signOut()
                openMirzaSettings() // Mirza's account page shows the sign-in when signed out
            }
            MirzaTopBar.AiAction.CANCEL -> serverActions.cancel()?.let {
                discardRewrite()
                reportAi(it.outcome, 0, 0)
                showServerRow(it)
            }
            MirzaTopBar.AiAction.TIDY -> startAiEdit()
            MirzaTopBar.AiAction.ACCEPT -> ideaKind?.let { writeIdea(it) } ?: acceptRewrite(usePersian = false)
            MirzaTopBar.AiAction.USE_PERSIAN -> acceptRewrite(usePersian = true)
            MirzaTopBar.AiAction.REJECT, MirzaTopBar.AiAction.CLOSE -> {
                if (ideaKind != null) {
                    ideaKind = null
                    ideaBuffer.clear()
                    if (action == MirzaTopBar.AiAction.REJECT) { topBar?.setAiState(null, tidyUndo != null); return }
                }
                discardRewrite()
            }
        }
    }

    /** The «نویسنده» kind waiting for the person's idea in the box (null: no idea box is open). */
    private var ideaKind: MirzaTranslateTargets.Target? = null
    private val ideaBuffer = MirzaIdeaBuffer()

    /** A «نویسنده» option: with text in the field it writes at once; with none it opens the idea box. */
    private fun openWriter(kind: MirzaTranslateTargets.Target) {
        if (wholeField()?.text?.isBlank() == true) {
            ideaKind = kind
            ideaBuffer.clear()
            showIdeaBox()
        } else startAiEdit(MirzaRewrite.WRITE, writeKind = kind.code)
    }

    private fun endIdeaBox() {
        ideaKind = null
        ideaBuffer.clear()
    }

    private fun showIdeaBox() {
        val kind = ideaKind ?: return
        topBar?.showIdea(tr(kind.fa, kind.en), ideaBuffer.text)
    }

    /** A key while the idea box is open: true when the box took it; layout keys pass. */
    private fun ideaKey(code: Int): Boolean {
        if (!ideaBuffer.key(code, inputView?.isShifted == true)) return false
        showIdeaBox()
        return true
    }

    private fun ideaAppend(text: String) {
        ideaBuffer.append(text)
        showIdeaBox()
    }

    /** «بنویس»: the typed idea goes into the (empty) field and the existing writer takes it from there. Nothing typed: the box stays. */
    private fun writeIdea(kind: MirzaTranslateTargets.Target) {
        val idea = ideaBuffer.text.trim()
        if (idea.isEmpty()) { showIdeaBox(); return }
        ideaKind = null
        ideaBuffer.clear()
        editConnection?.commitText(idea, 1)
        startAiEdit(MirzaRewrite.WRITE, writeKind = kind.code)
    }

    /**
     * Run the existing cleanup gate and timeout for every operation in the Mirza row. With [transcript] (a voice
     * dictation for the English review): true when the review holds it; false when the review cannot show, and the
     * caller writes the Persian as a normal dictation (V4 review 1: a dictation is never lost).
     */
    private fun startAiEdit(style: MirzaRewrite? = null, transcript: String? = null, target: String? = null, writeKind: String? = null): Boolean {
        val bar = topBar ?: return false
        // The server switched the «میرزا» row's edits off (RemoteFlags): nothing is sent, and the row says so.
        if (!RemoteFlags.on(RemoteFlags.REWRITE)) {
            if (transcript == null) bar.setAiState(tr("rewrite_off", "این قابلیت موقتاً در دسترس نیست", "This is off for now"), tidyUndo != null)
            return false
        }
        // K3: «مثل خودم» goes with the description of the person's tone in this app, or not at all.
        val ownTone = if (style == MirzaRewrite.OWN) toneProfile() ?: return false else null
        // The voice review's place is read first: nothing is started that could leave the transcript without a home.
        val voiceSource = if (transcript == null) null else {
            if (keepsNothing() || style == null || transcript.isBlank() || voiceTranscript != null) return false
            wholeField()?.let { TidySource(it.text, it.selStart, it.selEnd) } ?: return false
        }
        val gate = serverAction.start(keepsNothing(), api.auth.isSignedIn, OfflineEngine.isOnline(this), editorSession) ?: return false
        val id = serverAction.currentId
        if (gate.outcome != ServerActionState.Outcome.RUNNING && transcript == null) {
            reportAi(gate.outcome, 0, 0, style)
            showServerRow(gate)
            return false
        }
        val source = voiceSource ?: when {
            style == null -> tidySource()
            else -> wholeField()?.let { f ->
                if (f.selStart == f.selEnd) TidySource(f.text, 0, f.text.length) else TidySource(f.text, f.selStart, f.selEnd)
            }
        }
        if (source == null) {
            serverAction.abandon(id)
            bar.setAiState(tr("این برنامه متنش را نمی‌دهد", "This app does not share its text"), tidyUndo != null)
            return false
        }
        val text = transcript ?: source.text
        if (text.isBlank()) {
            serverAction.abandon(id)
            bar.setAiState(tr("اول چیزی بنویسید", "Write something first"), tidyUndo != null, fadeAfterMs = MirzaTopBar.AI_HINT_MS)
            return false
        }
        val session = editorSession
        if (transcript != null) {
            voicePanel.qualityEditEnter()
            voiceTranscript = transcript
            voiceRewriteReview = true
            bar.openAi()
            syncModeVisibility()
        }
        if (gate.outcome != ServerActionState.Outcome.RUNNING) {
            // Signed out or offline: nothing is sent, and the review offers the Persian alone.
            offerRewrite(style!!, source, session, transcript, null, emptyList(), gate)
            return true
        }
        if (style == null) {
            bar.setAiState(MirzaPrivacy.TIDY_RUNNING, false, gate.button)
        } else {
            rewriteRunning = true
            bar.showRewriteRunning(tr("در حال بازنویسی…", "Rewriting…"), gate.button)
        }
        val started = SystemClock.uptimeMillis()
        // K3: a server from before «مثل خودم» answers 422 to it; trying again later would not help, so the row says so.
        val notOnServer = java.util.concurrent.atomic.AtomicBoolean()
        serverActions.launch(
            id,
            work = { register ->
                val answer = try {
                    api.cleanup(
                        text, null,
                        timeoutMs = ServerActionState.TIMEOUT_MS,
                        onCall = { call -> register { call.cancel() } },
                        style = style?.wire,
                        toneProfile = ownTone,
                        targetLanguage = target,
                        writeKind = writeKind,
                        tidy = style == null,
                    ).first
                } catch (e: app.getmirza.qalam.ApiException) {
                    if (style == MirzaRewrite.OWN && e.code == 422) notOnServer.set(true)
                    throw e
                }
                answer to if (style?.wordRestore != false) MirzaTidyDiff.changes(text, answer) else emptyList()
            },
        ) { ended, answer ->
            val refused = notOnServer.get() && ended.outcome == ServerActionState.Outcome.SERVER_ERROR
            // An empty answer is a failure of the server, never text to offer: «بگذار» would erase the person's text.
            val answer = answer?.takeIf { it.first.isNotBlank() }
            val blank = answer == null && ended.outcome == ServerActionState.Outcome.SUCCESS
            val row = when {
                refused -> ended.copy(message = ServerActionState.NOT_ON_SERVER)
                blank -> ServerActionState.emptyAnswer()
                else -> ended
            }
            rewriteRunning = false
            reportAi(row.outcome, text.length, SystemClock.uptimeMillis() - started, style)
            if (style != null) {
                offerRewrite(style, source, session, transcript, answer?.first, answer?.second.orEmpty(), row)
            } else if (answer == null) {
                showServerRow(row)
            } else if (answer.first.trim() == text.trim()) {
                topBar?.setAiState(tr("متن مرتب بود", "The text was already tidy"), false, fadeAfterMs = MirzaTopBar.AI_HINT_MS)
            } else if (!app.getmirza.qalam.KeptWords.enough(text, answer.first)) {
                // The answer dropped much of the text (cut short, or a summary): shown beside the person's text, and
                // written only if they choose it (owner, 27 Nov 2026: a long dictation was almost all lost).
                offerRewrite(MirzaRewrite.TIDY, source, session, null, answer.first, answer.second, row.copy(message = SHORT_ANSWER))
            } else {
                writeAiEdit(source, text, answer.first, answer.second, tr("مرتب شد", "Tidied"))
            }
        }
        return true
    }

    private fun offerRewrite(
        style: MirzaRewrite,
        source: TidySource,
        session: Int,
        transcript: String?,
        answer: String?,
        changes: List<MirzaOwnWords.Change>,
        row: ServerActionState.Row,
    ) {
        // A voice review that cannot show ends here, and [discardRewrite] writes its Persian as a normal dictation.
        val bar = topBar ?: return discardRewrite()
        val container = askContainerView ?: return discardRewrite()
        if (keepsNothing() || !bar.isAiOpen) return discardRewrite()
        if (session != editorSession || wholeField()?.text != source.whole) {
            if (transcript != null) return discardRewrite()
            return bar.setAiState(tr("متن عوض شد؛ دوباره بزنید", "The text changed; tap again"), tidyUndo != null, fadeAfterMs = MirzaTopBar.AI_HINT_MS)
        }
        if (answer == null && transcript == null) return showServerRow(row)
        val proposal = MirzaRewrite.Proposal(style, source.whole, source.start, source.end, answer, changes, session, transcript)
        rewriteProposal = proposal
        val height = (container.height - resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)).coerceAtLeast(0)
        rewritePanel?.show(proposal.style, proposal.text, proposal.original, height, container.bottomPadding)
        bar.setAiState(row.message, tidyUndo != null, row.button)
        bar.showProposal(hasRewrite = proposal.text != null, usePersian = transcript != null)
    }

    private fun acceptRewrite(usePersian: Boolean) {
        val proposal = rewriteProposal ?: return
        val answer = (if (usePersian) proposal.transcript else proposal.text) ?: return
        // The person chose: from here the transcript is written by this choice, or below as a normal dictation.
        val voice = voiceTranscript
        voiceTranscript = null
        discardRewrite()
        if (keepsNothing() || !proposal.stillFits(wholeField()?.text, editorSession)) {
            if (voice != null) return writeUnreviewed(voice)
            return topBar?.setAiState(tr("متن عوض شد؛ دوباره بزنید", "The text changed; tap again"), tidyUndo != null, fadeAfterMs = MirzaTopBar.AI_HINT_MS) ?: Unit
        }
        val source = TidySource(proposal.whole, proposal.start, proposal.end)
        // «برگردان» gives back what the field held in that place: for a dictation, the selection it replaced (often
        // nothing), not the transcript (V4 review 1, finding 3). The transcript stays in Recent Dictations.
        val restoreText = if (proposal.transcript != null) source.text else proposal.original
        writeAiEdit(source, restoreText, answer, if (usePersian) emptyList() else proposal.changes, null, voice)
        if (!usePersian && !keepsNothing()) MirzaRatingStore.recordRewriteAccepted(this)
    }

    /**
     * The rewrite in the row ends with nothing written: the request, the proposal and its page go. A voice review's
     * Persian then goes into the field as a normal dictation (V4 review 1: the row closed, the field or the text
     * changed, private mode, the view rebuilt; a dictation is never lost).
     */
    private fun discardRewrite() {
        if (!rewriteRunning && rewriteProposal == null && !voiceRewriteReview) return
        if (rewriteRunning) serverActions.cancel()
        rewriteRunning = false
        rewriteProposal = null
        rewritePanel?.hide()
        topBar?.setAiState(null, tidyUndo != null)
        if (voiceRewriteReview) {
            voiceRewriteReview = false
            syncModeVisibility()
        }
        val unreviewed = voiceTranscript ?: return
        voiceTranscript = null
        writeUnreviewed(unreviewed)
    }

    /** The voice panel writes [persian] as a normal dictation, and both the panel and the row say so. */
    private fun writeUnreviewed(persian: String) {
        voicePanel.writeUnreviewed(persian)
        topBar?.setAiState(VoicePanel.UNREVIEWED, tidyUndo != null)
    }

    private fun writeAiEdit(
        source: TidySource,
        original: String,
        resultText: String,
        changes: List<MirzaOwnWords.Change>,
        success: String?,
        /** A voice review's Persian: written as a normal dictation when [resultText] cannot be written. */
        unreviewed: String? = null,
    ) {
        if (editConnection == null || wholeField()?.text != source.whole) {
            if (unreviewed != null) return writeUnreviewed(unreviewed)
            return topBar?.setAiState(tr("متن عوض شد؛ دوباره بزنید", "The text changed; tap again"), false, fadeAfterMs = MirzaTopBar.AI_HINT_MS) ?: Unit
        }
        beforeKeyboardEdit(null)
        abortCorrectionAndResetPredictionState(false)
        tidyUndo = null
        val session = editorSession
        writeInField(source.whole, source.start, source.end, resultText) { outcome ->
            if (session != editorSession || keepsNothing()) {
                if (unreviewed != null) voicePanel.qualityEndUnknown()
                return@writeInField
            }
            val bar = topBar
            when (outcome) {
                MirzaRangeEdit.FieldResult.NOT_WRITTEN ->
                    if (unreviewed != null) writeUnreviewed(unreviewed) else bar?.setAiState(tr("متن عوض شد؛ دوباره بزنید", "The text changed; tap again"), false, fadeAfterMs = MirzaTopBar.AI_HINT_MS)
                MirzaRangeEdit.FieldResult.UNSURE -> {
                    if (unreviewed != null) voicePanel.qualityEndUnknown() // not known what the field holds: no insert
                    tidyUndo = tidyAsWritten(source, original)
                    bar?.setAiState(if (tidyUndo != null) success else WRITTEN_CHECK, tidyUndo != null)
                }
                MirzaRangeEdit.FieldResult.VERIFIED -> {
                    if (unreviewed != null) voicePanel.qualityEdited(unreviewed, resultText)
                    val written = source.whole.substring(0, source.start) + resultText + source.whole.substring(source.end)
                    val undo = MirzaTidyUndo(original, resultText, source.start, written)
                    tidyUndo = undo
                    recordTidyWords(changes, undo)
                    bar?.setAiState(success, true)
                }
            }
        }
    }

    /** The field closed or changed, or the service ends: the running request ends and can no longer edit text. */
    private fun endEditorSession() {
        editorSession++
        discardRewrite()
        finishPendingWrite(force = true) // another field: reported unsure, nothing written
        serverActions.cancel()?.let { reportAi(it.outcome, 0, 0) }
    }

    /** Private mode on, by the user or by the field (password, no-learning): a running request stops (spec ا۱). */
    override fun setIncognito(enable: Boolean, byUser: Boolean) {
        if (enable) quality?.fieldTurnedSensitive()
        val was = privateNow()
        super.setIncognito(enable, byUser)
        if (byUser) {
            userPrivate = enable
            topBar?.showPrivate(enable)
        }
        val on = privateNow()
        com.anysoftkeyboard.mirza.MirzaDiag.sPaused = keepsNothing()
        if (on != was) {
            privacyBoundary()
            topBar?.setIranianTextsAvailable(!keepsNothing())
            occasionBar.onPrivacyChanged(keepsNothing())
            ratingBar.onPrivacyChanged(ratingBlocked())
            englishOffer.onPrivacyChanged(englishOfferBlocked())
            if (keepsNothing() && iranianPanel?.isShowing == true) closePages()
            if (clipSearch?.isOpen == true) closePages()
        }
        if (::voicePanel.isInitialized) voicePanel.privacyChanged() // hints picked or queued before the switch are not sent (V5, review 3)
        MirzaUpdates.keyboardPrivate = on
        clip?.onPrivateMode(on)
        clipPanel?.onPrivateMode()
        shots?.onPrivateMode(on)
        // Private mode keeps nothing of what was typed (O-2): the own-word records and an offer on the strip go.
        if (on && (!ownWords.isEmpty || ownWordOffer != null)) {
            clearOwnWords()
            clearSuggestions()
        }
        // «برگردان» keeps the person's text in memory: private mode ends it and its button (V2 review 1, finding 6).
        if (on && tidyUndo != null) {
            tidyUndo = null
            topBar?.setAiState(null, false)
        }
        topBar?.setRewritesOffered(!keepsNothing())
        if (on && toneBuffer.isInitialized()) tone.clear() // K3: private mode keeps nothing of what was typed before it
        if (on) discardRewrite()
        if (on) serverActions.cancel(ServerActionState.Outcome.PRIVATE_MODE)?.let {
            reportAi(it.outcome, 0, 0)
            showServerRow(it)
        }
    }

    /** The person's own «خصوصی» switch (the engine keeps the same value). */
    private var userPrivate = false

    /**
     * Private mode as it applies now (spec ا۱; X3): the person's switch OR the field's requirement (a password, or
     * IME_FLAG_NO_PERSONALIZED_LEARNING), decided by the engine's one rule, [effectiveIncognito]. Every place that
     * keeps or sends something reads this: clipboard history and chip, restored words, word learning, usage events
     * with a value from the text, «مرتب کن».
     */
    private fun privateNow(): Boolean = suggest.isIncognitoMode

    /** The one way words leave the keyboard (spec ا۶): [WordReporter] decides; constant time on the typing path. */
    private val words: WordReporter? get() = MirzaWordReports.reporter

    private var autoCorrectLoggedAt = 0L

    /**
     * Owner, 21 Dec 2026: find where an auto-correction goes wrong (a captcha turned into a word). The app and the field
     * kind only, never a word: the words go through [reportWord] and its consent. «applied» at most once in 10 s.
     */
    private fun logAutoCorrect(event: String, throttled: Boolean) {
        if (!countsTyping() || !QualityHub.consentOn(this)) return
        val now = SystemClock.elapsedRealtime()
        if (throttled && autoCorrectLoggedAt != 0L && now - autoCorrectLoggedAt < 10_000L) return
        if (throttled) autoCorrectLoggedAt = now
        app.getmirza.qalam.Monitoring.event(
            event,
            mapOf("package" to (fieldDigits.field.packageName ?: ""), "field" to fieldDigits.field.kind.name),
        )
    }

    private fun mayReportWord(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return !privacyFence && !keepsNothing() &&
            QualityFieldGate.safeText(info.inputType, info.hintText)
    }

    private fun reportWord(kind: WordReporter.Kind, typed: String, suggested: String, chosen: String) {
        // An IBAN field is TEXT for the digits (V5): the one sensitive rule decides here too.
        if (!mayReportWord()) return
        words?.report(kind, typed, suggested, chosen, fieldDigits.field.kind, privateNow())
    }

    // ---- Misses (owner, 1 Jan 2027; keyboard/WORD_REPORTING.md): a test build only, after their own notice ------------

    /** The misses' reporter while they are on. Null in every build for the public: then no hook of the misses does any work. */
    private val missOut: WordReporter? get() = MirzaWordReports.misses?.takeIf { it.consented && !MirzaMisses.addressField(currentInputEditorInfo) }

    /** Of the bar's words only a shipped dictionary's go with a miss: a contact's name or the person's own word stays on the phone. */
    internal var missSendable: (String) -> Boolean = { getSuggest()?.isShippedWord(it) == true }
    private val noOffer = MirzaNoOffer()
    private val swipePath = MirzaSwipePath()
    private val voiceFix = MirzaVoiceFix()

    /** The last swiped word while a fix of it may still come: the word, the bar's words, the finger's way and the keys. */
    private class Swiped(val written: String, val guesses: List<String>, val path: IntArray, val keys: String)
    private var missSwipe: Swiped? = null
    /** The letter keys of the keyboard the last swipe ran on, as JSON; made again only for another keyboard or size. */
    private var missKeys = "[]"
    private var missKeysOf: Any? = null
    private var missKeysSize = 0L

    /** One miss goes to the reporter under the same rule as a word ([mayReportWord]); the reporter checks the rest. */
    private fun reportMiss(json: String?) {
        if (json == null || !mayReportWord()) return
        missOut?.reportMiss(json, fieldDigits.field.kind, privateNow())
    }

    /** Another field or private mode: nothing of the misses is carried over. */
    private fun missReset() {
        mainHandler.removeCallbacks(voiceSeen)
        voiceFix.reset()
        missSwipe = null
        noOffer.cancel()
    }

    /** A word from the keys ended as [word] (typed out, or picked from the bar with [typed] in the keys): was it offered? */
    private fun missTyped(word: String, typed: String) {
        if (missOut == null || words?.typingFromKeys != true || wordTakenUp || privacyFence) return noOffer.cancel()
        // A word picked from the bar was not typed whole: a contact's name or a learned word stays on the phone.
        if (word != typed && !missSendable(word)) return noOffer.cancel()
        reportMiss(noOffer.finish(word, typed, MirzaMisses.lang(currentLanguage), System.currentTimeMillis(), missSendable))
    }

    /** A swipe wrote [word]: it is kept, with what the bar shows for it, until the person changes it or moves on. */
    private fun missSwiped(word: String) {
        missSwipe = null
        noOffer.cancel()
        val kb = currentAlphabetKeyboard
        if (missOut == null || kb == null || !mayReportWord()) return
        val path = swipePath.end(kb.minWidth, kb.height) ?: return
        val size = kb.minWidth.toLong() shl 32 or kb.height.toLong()
        if (kb !== missKeysOf || size != missKeysSize) {
            missKeysOf = kb
            missKeysSize = size
            missKeys = MirzaMisses.keys(
                kb.keys.filter { Character.isLetter(it.primaryCode) }.map { Triple(String(Character.toChars(it.primaryCode)), it.x + it.width / 2, it.y + it.height / 2) },
                kb.minWidth, kb.height,
            )
        }
        missSwipe = Swiped(word, offered.filter { w -> savedOffers.none { it.label == w } && missSendable(w) }, path, missKeys)
    }

    /** The person put [chosen] in the place of the swiped word [written]: by a word of the bar, another swipe or the keys. */
    private fun missSwipeFixed(written: String?, chosen: String, via: String) {
        val swipe = missSwipe ?: return
        missSwipe = null
        // The keyboard's own words (what the swipe wrote, a pick, a second swipe) go only from a shipped dictionary.
        if (!missSendable(swipe.written) || (via != "typed" && !missSendable(chosen))) return
        if (swipe.written == written) reportMiss(MirzaMisses.swipeFix(swipe.written, swipe.guesses, chosen, via, swipe.path, swipe.keys, MirzaMisses.lang(currentLanguage), System.currentTimeMillis()))
    }

    /** The field's whole text and the cursor in one read; null: the app does not say, text is selected, or it is long. */
    private fun missField(): Pair<String, Int>? = runCatching {
        val e = editConnection?.getExtractedText(ExtractedTextRequest().apply { hintMaxChars = MISS_FIELD_LIMIT }, 0) ?: return null
        val text = e.text ?: return null
        if (e.startOffset != 0 || e.selectionStart != e.selectionEnd || e.selectionEnd !in 0..text.length || text.length > MISS_FIELD_LIMIT) null
        else text.toString() to e.selectionEnd
    }.getOrNull()

    /** The voice screen wrote [text] (empty: the dictation failed). Marked at once when the keys are already up. */
    private fun voiceDictated(text: String) {
        if (missOut == null || !mayReportWord()) return voiceFix.reset()
        voiceFix.dictated(text, SystemClock.elapsedRealtime())
        if (modeController.mode == KeyboardMode.KEYS) voiceMark()
    }

    /** The person is on the keys: the last dictation is marked where the field holds it. One read, never on a key. */
    private fun voiceMark() {
        if (missOut == null || !voiceFix.pending) return
        // The gate first: a field that reports nothing is never read.
        if (!mayReportWord()) return voiceFix.reset()
        val field = missField() ?: return voiceFix.reset()
        voiceFix.toKeys(field.first, field.second)
    }

    private val voiceSeen = Runnable { voiceRead() }

    private fun voiceRead() {
        if (!voiceFix.watching) return
        if (missOut == null || !mayReportWord()) return voiceFix.reset()
        missField()?.let { voiceFix.seen(it.first, SystemClock.elapsedRealtime()) }
    }

    /** The person leaves the marked dictation (back to voice, the keyboard closes): what the keys changed in it, if anything. */
    private fun voiceEnd() {
        mainHandler.removeCallbacks(voiceSeen)
        voiceRead()
        val fix = voiceFix.take() ?: return
        reportMiss(MirzaMisses.voiceFix(fix.before, fix.after, fix.ms, MirzaMisses.lang(currentLanguage), System.currentTimeMillis()))
    }

    // ---- «لحن‌یاد» (K3, spec ص۹): counts of the person's own typing, per app, kept on the phone ----------------------

    /** What the keys typed since the field opened; memory only, read into counts when the keyboard closes. */
    private val toneBuffer = lazy(LazyThreadSafetyMode.NONE) { MirzaTone.Buffer() }
    private val tone by toneBuffer

    /** A test asks: has any key work been done for «لحن‌یاد» since the keyboard started? */
    internal val toneBufferMade: Boolean get() = toneBuffer.isInitialized()

    /**
     * Typing is counted here: «لحن‌یاد» is on, this app's own switch is on, and this is an ordinary text field outside
     * private mode. Every use of [tone] on a key stands behind it, so while it is false no key does any work for it.
     */
    private fun toneLearns(): Boolean =
        MirzaToneStore.countsIn(fieldDigits.field.packageName) && !privacyFence && !keepsNothing() && fieldDigits.field.kind == FieldKind.TEXT

    /** The typing of the field that closes becomes counts for its app; the text is dropped. Never on a key. */
    private fun toneFlush() {
        if (toneBuffer.isInitialized()) MirzaToneStore.learn(this, fieldDigits.field.packageName, tone.take())
    }

    /** The person's tone in this app for «مثل خودم»; null: off, not enough typing, private mode or a sensitive field. */
    private fun toneProfile(): String? = if (keepsNothing()) null else MirzaToneStore.profile(fieldDigits.field.packageName)

    // ---- One privacy decision for every sink (C2 review 1, findings 1, 2, 3, 7) -------------------------------------

    /** Private mode, or a sensitive field ([FieldContext.sensitive]): nothing is learnt, kept or sent. */
    private fun keepsNothing(): Boolean = privateNow() || fieldDigits.field.sensitive

    /** True where the store rating strip must stay away: private, non-text, sensitive or search fields. */
    private fun ratingBlocked(): Boolean {
        if (keepsNothing() || fieldDigits.field.kind != FieldKind.TEXT) return true
        val action = (startedInfo?.imeOptions ?: 0) and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
        return action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    }

    /** True only when the editor has no text around the cursor (never interrupt an unfinished draft). */
    private fun isFieldEmpty(): Boolean {
        val ic = currentInputConnection ?: return false
        return runCatching {
            ic.getSelectedText(0).isNullOrEmpty() &&
                ic.getTextBeforeCursor(1, 0).isNullOrEmpty() &&
                ic.getTextAfterCursor(1, 0).isNullOrEmpty()
        }.getOrDefault(false)
    }

    private fun buildVoiceRatingOffer(): VoicePanel.RatingOffer? {
        if (modeController.mode != KeyboardMode.VOICE || voiceRewriteReview) return null
        if (!MirzaRatingStore.shouldShow(this, blocked = ratingBlocked(), fieldEmpty = isFieldEmpty())) return null
        val store = MirzaRatingStore.activeStore(this)
        return VoicePanel.RatingOffer(
            text = MirzaRatingPolicy.voicePromptText(store),
            rateLabel = MirzaRatingPolicy.voiceRateButton(),
            laterLabel = MirzaRatingPolicy.laterButton(),
            onRate = {
                MirzaRatingStore.markRated(this)
                Monitoring.event("rating_prompt_tapped", mapOf("build" to MirzaRatingStore.build, "store" to store, "surface" to "voice"))
                MirzaRatingStore.openStore(this, store)
            },
            onLater = {
                val count = MirzaRatingStore.markLater(this)
                Monitoring.event("rating_prompt_later", mapOf("build" to MirzaRatingStore.build, "store" to store, "surface" to "voice", "count" to count))
            },
            onShown = {
                MirzaRatingStore.markShown(this)
                Monitoring.event("rating_prompt_shown", mapOf("build" to MirzaRatingStore.build, "store" to store, "surface" to "voice"))
            },
        )
    }

    private val hideModelsNotice = Runnable { topBar?.showNotice(null) }

    /** One line in the top bar for a few seconds (the English model's offer: started, ready). */
    private fun sayNotice(text: String) {
        topBar?.showNotice(text)
        mainHandler.removeCallbacks(hideModelsNotice)
        mainHandler.postDelayed(hideModelsNotice, MirzaEnglishOffer.NOTICE_MS)
    }

    /**
     * A speech model the person asked for ([MirzaVoices]): it starts once the one download slot is free,
     * and its end is said in the bar, with the next-word model named too when that is on the phone.
     */
    private val englishVoiceChanged = app.getmirza.qalam.ModelDownloads.Listener { finished ->
        runCatching { MirzaVoices.resume(this) }
        if (finished != null && finished.language == "en" && isInputViewShown) MirzaPacks.post {
            val words = MirzaPacks.modelReady(MirzaLmLanguage.ENGLISH)
            mainHandler.post { if (isInputViewShown) sayNotice(MirzaEnglishOffer.READY(words = words, voice = true)) }
        }
    }

    /** The English model is never offered in private mode, a sensitive field, or a field that is not plain text (a password, a code, a terminal). */
    private fun englishOfferBlocked(): Boolean = keepsNothing() || fieldDigits.field.kind != FieldKind.TEXT || codeOn || codeOffered

    /** The skipped next-word model, now and then ([MirzaModelsReminder]); the check waits on the packs thread, not here. */
    private fun remindModels() {
        if (keepsNothing() || MirzaPacks.modelDownloading) return
        val now = System.currentTimeMillis()
        if (!MirzaModelsReminder.due(now, modelReady = false, downloading = false, blocked = false, lastShown = MirzaModelsReminder.lastShown(this))) return
        val app = applicationContext
        MirzaPacks.post {
            val ready = MirzaPacks.modelReady()
            mainHandler.post {
                if (!MirzaModelsReminder.due(now, ready, MirzaPacks.modelDownloading, keepsNothing(), MirzaModelsReminder.lastShown(app))) return@post
                val bar = topBar ?: return@post
                MirzaModelsReminder.shown(app, now)
                Monitoring.event("models_reminder_shown")
                bar.showNotice(MirzaModelsReminder.TEXT()) { MirzaModelsActivity.open(app) }
                mainHandler.removeCallbacks(hideModelsNotice)
                mainHandler.postDelayed(hideModelsNotice, MirzaModelsReminder.SHOW_MS)
            }
        }
    }

    /**
     * Voice follows the keys (findings 1, 7): the same privacy decision for Recent Dictations and the voice timing, and
     * the keys' clipboard is the only one (the voice panel's own writer and list stay off).
     */
    private fun hookVoicePrivacy() {
        // Private mode and the sensitive-field rule reach voice through privateNow and sensitiveField (set in onCreate).
        voicePanel.openKeysClipboard = ::openClipboardFromVoice
    }

    /**
     * A sensitive field the engine would predict in (a text field named as a card, an IBAN or a code; an e-mail
     * field): prediction and the engine's learning stay off for this input session (finding 2). Private mode is left
     * to passwords and codes, so the paste chip still offers a copied number here (ع۳).
     */
    private fun stopLearningInSensitiveField() {
        privacyFence = false
        if (fieldDigits.field.sensitive && isPredictionOn()) abortCorrectionAndResetPredictionState(true)
    }

    /**
     * True from a change of private mode until the next separator (finding 3): a word typed across the change has a
     * private part, so it is neither learnt nor reported, and its correction cannot be reported on a restore.
     */
    private var privacyFence = false

    /** Private mode changed while the field is open (finding 3). */
    private fun privacyBoundary() {
        // The word being typed ends here, as written: the text on screen does not change. The next-word context goes.
        if (!currentComposedWord.isEmpty) abortCorrectionAndResetPredictionState(false) else suggest.resetNextWordSentence()
        lastWord.clear()
        clearOwnWords()
        words?.notFromKeys()
        privacyFence = true
        privateInSession = true
        layerWord = null
        missReset()
    }

    /** Private mode was on at some time while this field has been open: part of its text was typed in private. */
    private var privateInSession = false

    /** The word being typed was taken up from the field by the cursor, not started from the keys. */
    private var wordTakenUp = false

    override fun canRestartWordSuggestion(): Boolean = super.canRestartWordSuggestion().also { if (it) wordTakenUp = true }

    /**
     * Asked by the engine before its own learning, and by [learn] (C2 review 2, finding 5): nothing in private mode or
     * a sensitive field, nothing inside the fence, and no word the cursor took up again in a field where private mode
     * was on at some time: such a word may have been typed in private. Constant time.
     */
    override fun mayLearnTypedWord(): Boolean = !codeOn && !privacyFence && !keepsNothing() && !(privateInSession && wordTakenUp) && !mixedKeptAsTyped

    /**
     * Constant time on the key path (finding 8): the composer's own emptiness, no copy of the word. The fence ends
     * after its separator was handled ([onKey]), not before.
     */
    private fun wordStartsFromKeys(code: Int) {
        if (!Character.isLetter(code) || !currentComposedWord.isEmpty) return
        wordTakenUp = false
        beforeWord.reset()
        // F2: the read starts with the word, off the main thread; only where space may correct (never a password field).
        if (super.isAutoCorrect()) startBeforeWordRead()
        if (!privacyFence) words?.wordFromKeys()
        if (missOut != null) noOffer.start()
    }

    private fun showServerRow(row: ServerActionState.Row) {
        topBar?.setAiState(row.message, tidyUndo != null, row.button)
    }

    /** One usage event per outcome: counts and timings only, never the text. */
    private fun reportAi(outcome: ServerActionState.Outcome, chars: Int, ms: Long, style: MirzaRewrite? = null) {
        Monitoring.event("keyboard_ai", ServerActionState.eventProps(style?.wire ?: "tidy", outcome, chars, ms))
    }

    /** Writes a clipboard item into the field, as typed text: no styling, no word correction over it. */
    private fun pasteClip(text: String) {
        val ic = editConnection ?: return
        foreignInsert()
        abortCorrectionAndResetPredictionState(false)
        ic.beginBatchEdit()
        ic.finishComposingText()
        ic.commitText(text, 1)
        ic.endBatchEdit()
        quality?.pasted(text)
        ui("clip_paste")
    }

    // ---- Edit page, code page and code mode (spec پ۱۵–پ۱۷, keyboard/CODE_AND_MATH.md) -------------------------------

    /** The edit page below the bar, in the keys' frame. */
    private fun openEditPage() {
        val container = askContainerView ?: return
        ui("edit_open")
        closePages()
        val height = (container.height - resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)).coerceAtLeast(0)
        editPanel?.show(height, container.bottomPadding, fieldDigits.field.sensitive)
    }

    /**
     * A button of the edit page. Copy, cut, paste and select all are the app's own menu actions; undo and redo are
     * Ctrl+Z and Ctrl+Shift+Z key events, so an app that knows them undoes its own way; the cursor keys are key events.
     */
    private fun handleEditAction(action: EditAction) {
        // A password or another sensitive field: nothing of it goes to the clipboard through the keyboard.
        if (action in MirzaEditPanel.SENSITIVE_HIDDEN && fieldDigits.field.sensitive) return
        val menu = when (action) {
            EditAction.SELECT_ALL -> android.R.id.selectAll
            EditAction.COPY -> android.R.id.copy
            EditAction.CUT -> android.R.id.cut
            EditAction.PASTE -> android.R.id.paste
            else -> 0
        }
        when {
            menu != 0 -> {
                if (menu == android.R.id.cut || menu == android.R.id.paste) foreignInsert()
                clearOwnWords()
                lastWord.clear()
                abortCorrectionAndResetPredictionState(false)
                editConnection?.performContextMenuAction(menu)
            }
            action == EditAction.SELECT_WORD -> selectWordAtCursor()
            // The same Ctrl (and Shift) a key of the code page sends: both bits, on the key down and the key up.
            action == EditAction.UNDO || action == EditAction.REDO -> {
                clearOwnWords() // undo and redo change text anywhere
                lastWord.clear()
                abortCorrectionAndResetPredictionState(false)
                val ctrl = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
                sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_Z, if (action == EditAction.REDO) ctrl or SHIFT_META else ctrl)
                syncTopBarVisibility()
            }
            else -> dispatchFunctionKey(
                when (action) {
                    EditAction.LEFT -> KeyCodes.ARROW_LEFT
                    EditAction.RIGHT -> KeyCodes.ARROW_RIGHT
                    EditAction.UP -> KeyCodes.ARROW_UP
                    EditAction.DOWN -> KeyCodes.ARROW_DOWN
                    EditAction.LINE_START -> KeyCodes.MOVE_HOME
                    else -> KeyCodes.MOVE_END
                },
            )
        }
    }

    /** Selects the word the cursor is in or beside; nothing when no letter is beside the cursor. */
    private fun selectWordAtCursor() {
        val ic = editConnection ?: return
        abortCorrectionAndResetPredictionState(false)
        val at = selectionNow() ?: return
        val before = ic.getTextBeforeCursor(OWN_WORD_AROUND, 0) ?: return
        val after = ic.getTextAfterCursor(OWN_WORD_AROUND, 0) ?: ""
        var b = 0
        while (b < before.length && MirzaOwnWords.isWordChar(before[before.length - 1 - b].code)) b++
        var a = 0
        while (a < after.length && MirzaOwnWords.isWordChar(after[a].code)) a++
        if (a + b > 0) ic.setSelection(at.first - b, at.last + a)
    }

    /**
     * A key while the code page's keys matter (called only for Mirza's own key codes, with Ctrl or Alt armed, or with
     * the code-mode offer shown). True: the key is done.
     */
    private fun codeKey(primaryCode: Int): Boolean {
        if (codeOffered && primaryCode > 0) { codeOffered = false; syncCodeRow() }
        when (primaryCode) {
            MirzaCodeKeys.CODE_PAGE -> {
                keyboardSwitcher.mirzaShowCodePage(currentInputEditorInfo)
                return true
            }
            MirzaCodeKeys.CTRL, MirzaCodeKeys.ALT -> {
                modifiers.toggle(primaryCode)
                showModifiers()
                syncCodeRow() // the code keys row lights Ctrl and Alt too
                return true
            }
        }
        if (!modifiers.armed) return false
        val stroke = MirzaCodeKeys.stroke(primaryCode)
        if (stroke == null) {
            // A shift key, or the key to the letters, keeps Ctrl and Alt armed; a character no PC key types ends them.
            if (primaryCode > 0) disarm()
            return false
        }
        clearOwnWords()
        lastWord.clear()
        abortCorrectionAndResetPredictionState(false)
        val shift = stroke.shift || (primaryCode > 0 && Character.isLetter(primaryCode) && mShiftKeyState.isActive)
        val info = currentInputEditorInfo
        val raw = info == null || info.inputType == android.text.InputType.TYPE_NULL ||
            MirzaCodeMode.isTerminal(fieldDigits.field.packageName)
        val action = MirzaCodeKeys.shortcut(stroke.keyCode, modifiers.ctrl, modifiers.alt, shift, raw)
        if (action != null) {
            disarm()
            handleEditAction(action)
            return true
        }
        sendDownUpKeyEvents(stroke.keyCode, modifiers.meta or if (shift) SHIFT_META else 0)
        disarm()
        return true
    }

    /**
     * Ctrl and Alt show their state on the key: «[Ctrl]» while armed. On the code page the key back to the letters
     * names them as the symbols pages do: «اب» for Persian, «ABC» for the others.
     */
    private fun showModifiers() {
        var changed = false
        for (key in currentKeyboard?.keys.orEmpty()) {
            val label = when (key.primaryCode) {
                MirzaCodeKeys.CTRL -> if (modifiers.ctrl) "[Ctrl]" else "Ctrl"
                MirzaCodeKeys.ALT -> if (modifiers.alt) "[Alt]" else "Alt"
                KeyCodes.KEYBOARD_MODE_CHANGE -> if (!codePageOpen) continue else if (currentLanguage == "fa") "اب" else "ABC"
                else -> continue
            }
            if (key.label?.toString() != label) { key.label = label; changed = true }
        }
        if (changed) (askContainerView?.standardKeyboardView as? AnyKeyboardViewBase)?.invalidateAllKeys()
    }

    /**
     * Ctrl and Alt stop waiting (spec پ۱۶, K1 review 1): they live on the code page and on the letters reached straight
     * from it, where the top bar shows them. Every other page, another language, an opened page (emoji, clipboard,
     * edit, voice), the closed keyboard and a new field clear them, so a shortcut is never sent by surprise.
     */
    private fun disarm() {
        if (!modifiers.clear()) return
        showModifiers()
        syncCodeRow()
    }

    private val armedOnLetters: Boolean get() = modifiers.armed && !codePageOpen

    /** A field opened: the person's choice for its app; a terminal app with no choice yet gets the offer. */
    private fun startCodeMode() {
        val field = fieldDigits.field
        val choice = if (field.kind == FieldKind.PASSWORD) false else MirzaCodeModeStore.peek()?.choice(field.packageName)
        codeChoice = choice == true
        codeOffered = choice == null && MirzaCodeMode.isTerminal(field.packageName)
        modifiers.clear()
    }

    private fun setCodePage(open: Boolean) {
        if (codePageOpen == open) return
        val was = codeOn
        codePageOpen = open
        codeModeChanged(was)
        syncCodeRow()
    }

    /** The switch in the top bar (or the offer's close button): the choice is kept for this app. */
    private fun chooseCodeMode(on: Boolean) {
        val was = codeOn
        codeChoice = on && fieldDigits.field.kind != FieldKind.PASSWORD
        codeOffered = false
        MirzaCodeModeStore.peek()?.set(fieldDigits.field.packageName, codeChoice)
        codeModeChanged(was)
        syncCodeRow()
    }

    private fun codeModeChanged(was: Boolean) {
        if (codeOn == was) return
        // The word being typed ends as written: nothing on screen changes.
        if (codeOn) abortCorrectionAndResetPredictionState(false)
        MirzaTouchBias.shared.fieldAllows = MirzaTouchBias.allows(fieldDigits.field.kind, isPredictionOn())
        refreshDigitRow()
        keepTopBarRoom()
    }

    /** The code-mode row shows on the code page, while code mode is on for this app, as the offer in a terminal app, or while Ctrl/Alt is armed. */
    private fun syncCodeRow() {
        val armed = armedOnLetters
        if (armed) codeChip?.bindArmed(modifiers.ctrl, modifiers.alt)
        else codeChip?.bind(codeChoice, offer = (codeOffered || codeChoice) && !codePageOpen)
        // Code mode on: the code keys row, with Ctrl and Alt lit while armed (owner, 14 Dec 2026).
        if (codeOn) codeChip?.bindKeys(codeChoice, modifiers.ctrl, modifiers.alt)
        topBar?.showCode(codePageOpen || codeChoice || codeOffered || armed, overSuggestions = armed)
    }

    /** پ۱۷: in code mode nothing is predicted, corrected or completed; the engine writes each key as it is. */
    override fun isPredictionOn(): Boolean = !codeOn && super.isPredictionOn()

    /** The order of the last start and finish calls, for the events of report A (owner, 10 Dec 2026). */
    private val lifecycle = MirzaInputLifecycle()

    /**
     * Report A (owner, 10 Dec 2026): suggestions and swipe stopped in the middle of typing in a web chat editor, in a
     * plain text field, code mode off. Android can finish the input view (predictions off until the view starts again)
     * and restart the input in the same field without starting the view. A key or a swipe that starts in such a field
     * turns predictions on again, as the start of the view would have, and one event says so (no text). Never in a
     * password, a field whose app asked for no suggestions (where that is honoured), a sensitive field, a field that is
     * not plain text, in code mode or with suggestions turned off in the settings.
     */
    /** The field of the last onStartInput, shown or not, for [healPredictions]. */
    private var startedInfo: EditorInfo? = null
    /** The field (package, field id) of the last onStartInputView, for [healPredictions]. */
    private var viewField: Pair<String?, Int>? = null
    /** The input session that sent the last self-heal event: one event per session at most. */
    private var healEventSession = -1

    private fun healPredictions(trigger: String) {
        if (super.isPredictionOn() || codeOn || !isShowSuggestionsEnabled() || !currentInputStarted) return
        // Review of 18a7f8cb: only with the keys on the screen (not hardware keys with the view hidden), and only when the
        // last onStartInput has the package and field id of the last onStartInputView (hypothesis 1 restarts the same
        // field; another field waits for its own start). An app may reuse a field id for another kind of field, so this is
        // not proof of the same field: the kind and flags of the field now are checked below, from the restart's EditorInfo.
        if (!isInputViewShown()) return
        val info = startedInfo ?: return
        if (viewField != (info.packageName to info.fieldId)) return
        val field = fieldDigits.field
        if (field.kind != FieldKind.TEXT || field.sensitive || !predictionsBelongIn(info)) return
        mirzaRestorePredictionOn()
        if (!super.isPredictionOn()) return
        MirzaTouchBias.shared.fieldAllows = MirzaTouchBias.allows(field.kind, isPredictionOn())
        if (keepsNothing() || healEventSession == inputSession) return
        healEventSession = inputSession
        val now = SystemClock.elapsedRealtime()
        app.getmirza.qalam.AppLog.d("predictions", "restored trigger=$trigger inputType=0x${Integer.toHexString(info.inputType)} lifecycle=${lifecycle.order()}")
        Monitoring.event(MirzaPredictionHeal.EVENT, MirzaPredictionHeal.props(trigger, field.kind, info.inputType, lifecycle.props(now)))
    }

    /**
     * The checks the engine's onStartInputView makes before it turns predictions on, on [info]: the text class, not a
     * password variation (password, visible password, web password), and no «no suggestions» flag that Mirza honours
     * there ([mirzaHonorNoSuggestionsFlag]). The e-mail, address and one-time-code kinds and sensitive fields are ruled
     * out before this, by [fieldDigits].
     */
    private fun predictionsBelongIn(info: EditorInfo): Boolean {
        if (info.inputType and EditorInfo.TYPE_MASK_CLASS != EditorInfo.TYPE_CLASS_TEXT) return false
        when (info.inputType and EditorInfo.TYPE_MASK_VARIATION) {
            EditorInfo.TYPE_TEXT_VARIATION_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            -> return false
        }
        return !mirzaHonorNoSuggestionsFlag(info, info.inputType and EditorInfo.TYPE_MASK_FLAGS)
    }

    internal fun isPredictionOnForTests(): Boolean = isPredictionOn()

    /** How often a field of this keyboard service lost the composing region (tests read it). */
    private var composingLostSeen = 0

    /**
     * Owner, 22 Dec 2026 (Bank Melli's app): the field dropped the composing region of the word being typed; the engine
     * now writes it letter by letter. Counted once per field, without any text: the app, the kind of field and its flags,
     * on the channel of «autocorrect_applied» (the quality summary's fields are a closed list on the server).
     */
    override fun onMirzaComposingLost(verified: Boolean) {
        composingLostSeen++
        if (!countsTyping()) return
        val inputType = currentInputEditorInfo?.inputType ?: 0
        Monitoring.event(
            "full_composing_lost",
            mapOf(
                "package" to (fieldDigits.field.packageName ?: ""),
                "field" to fieldDigits.field.kind.name,
                "input_variation" to (inputType and EditorInfo.TYPE_MASK_VARIATION),
                "no_suggestions_flag" to (inputType and EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0),
                "sdk" to android.os.Build.VERSION.SDK_INT,
                "verified" to verified,
            ),
        )
    }

    override fun mirzaAllowCancelSuggestionsAction(): Boolean = false

    override fun mirzaAllowClearGestureStripAction(): Boolean = false

    override fun mirzaDisablePredictionOnWindowHidden(): Boolean = false

    /**
     * Owner, 5 Dec 2026: web/chat editors (such as T3 Code, Chrome/WebView contenteditable boxes) routinely set
     * TYPE_TEXT_FLAG_NO_SUGGESTIONS to suppress browser autofill, which killed both suggestions and swipe. Like Gboard
     * and Samsung, ignore NO_SUGGESTIONS on ordinary non-sensitive text fields, while still honoring it on passwords,
     * URLs, emails, filter boxes, numbers, OTP/card/IBAN fields, force-ASCII fields, and terminals (TYPE_NULL).
     * Code mode disables predictions dynamically via [isPredictionOn] so toggling it off restores them mid-field.
     */
    override fun mirzaHonorNoSuggestionsFlag(attribute: EditorInfo, textFlag: Int): Boolean {
        val textClass = (attribute.inputType and EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT
        val variation = attribute.inputType and EditorInfo.TYPE_MASK_VARIATION
        val field = MirzaFieldDigits.contextOf(attribute)
        if (textClass && variation != EditorInfo.TYPE_TEXT_VARIATION_FILTER &&
            field.kind == FieldKind.TEXT && !field.sensitive && !field.forceAscii
        ) return false
        return super.mirzaHonorNoSuggestionsFlag(attribute, textFlag)
    }

    /**
     * Code mode, and a field that asks for raw keys (TYPE_NULL: a terminal such as Termux): a space and a period stay
     * where they were typed (review, 5 Dec: «git add .» came out as «git add. »).
     */
    override fun mirzaPlainSeparators(): Boolean =
        codeOn || currentInputEditorInfo?.let { it.inputType and EditorInfo.TYPE_MASK_CLASS == EditorInfo.TYPE_NULL } == true

    override fun mirzaKeepsPageOnSpace(): Boolean = codePageOpen || numberPageOpen

    /** Owner, 22 Dec 2026: an address or e-mail field (a browser's address bar too) keeps two spaces as two spaces. */
    override fun mirzaDoubleSpacePeriodHere(): Boolean = fieldDigits.field.kind != FieldKind.URL && fieldDigits.field.kind != FieldKind.EMAIL

    private fun dispatchFunctionKey(code: Int) {
        clearOwnWords() // undo and redo change text anywhere
        super.onKey(code, null, 0, intArrayOf(code), true)
        syncTopBarVisibility()
    }

    private fun openMirzaSettings() {
        ui("settings_open")
        val intent = Intent(VoicePanel.ACTION_SETTINGS).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
    }

    /** The language list on a held language key; null when closed. */
    @androidx.annotation.VisibleForTesting
    internal var languageSheet: android.app.Dialog? = null

    /**
     * A held language key (owner's screenshot, 5 Dec: Android's grey list did not look like the app): the app's own
     * bottom menu, the language now in use ticked, and its last row opens Mirza's settings, not the engine's old ones.
     */
    override fun showLanguageSelectionDialog() {
        closeLanguageSheet()
        ui("lang_sheet_open")
        val token = (inputView as? View)?.windowToken ?: return
        // The sheet takes its colours from MirzaTokens while it is built; an app screen open in this process keeps its own.
        val appDark = app.getmirza.qalam.MirzaTokens.dark
        app.getmirza.qalam.MirzaTokens.dark = MirzaFullKeyboardApp.isDarkLook(this)
        try {
            val current = currentAlphabetKeyboard?.keyboardId
            val languages = keyboardSwitcher.enabledKeyboardsBuilders.map { builder ->
                val id = builder.id
                app.getmirza.qalam.SheetItem(if (id == current) app.getmirza.qalam.Icon.CHECK else app.getmirza.qalam.Icon.KEYBOARD, builder.name.toString()) {
                    keyboardSwitcher.nextAlphabetKeyboard(currentInputEditorInfo, id)
                }
            }
            val settings = app.getmirza.qalam.SheetItem(app.getmirza.qalam.Icon.SETTINGS, tr("تنظیم زبان‌ها", "Language settings")) { openMirzaSettings() }
            // Owner, 13 Dec 2026: a way to another keyboard, as Samsung's keyboard has.
            val other = app.getmirza.qalam.SheetItem(app.getmirza.qalam.Icon.KEYBOARD, tr("کیبورد دیگر", "Another keyboard")) {
                runCatching { (getSystemService(android.view.inputmethod.InputMethodManager::class.java)).showInputMethodPicker() }
            }
            languageSheet = app.getmirza.qalam.MirzaSheet.show(this, tr("انتخاب زبان", "Choose a language"), languages + other + settings) { dialog ->
                // On the keyboard's window, and never taking the focus from the app (as the engine's dialogs: Chrome
                // would close the keyboard, and the list with it).
                dialog.window?.let { window ->
                    val lp = window.attributes
                    lp.token = token
                    lp.type = android.view.WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
                    lp.flags = lp.flags or android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or android.view.WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                    window.attributes = lp
                }
                dialog.setCanceledOnTouchOutside(true)
                dialog.setOnDismissListener { if (languageSheet === it) languageSheet = null }
            }
        } finally {
            app.getmirza.qalam.MirzaTokens.dark = appDark
        }
    }

    private fun closeLanguageSheet(): Boolean {
        val sheet = languageSheet ?: return false
        languageSheet = null
        sheet.dismiss()
        return true
    }

    override fun handleCloseRequest(): Boolean = closeLanguageSheet() || super.handleCloseRequest()

    override fun onWindowShown() {
        super.onWindowShown()
        com.anysoftkeyboard.mirza.MirzaDiag.window(true)
        windowOnScreen = true
        mainHandler.removeCallbacks(hideCheck)
        stallWatch.start()
    }

    override fun onWindowHidden() {
        windowOnScreen = false
        mainHandler.removeCallbacks(hideCheck)
        stallWatch.stop()
        super.onWindowHidden()
    }

    // The freeze report (owner, 23 Dec 2026): a stalled keyboard, and one that stays after it was asked to close.
    private var windowOnScreen = false
    private val litTold = mutableSetOf<String>()
    private var hideFailures = 0
    private val stallWatch by lazy {
        MirzaStallWatch({ mainHandler.post(it) }, { android.os.Looper.getMainLooper().thread.stackTrace })
    }
    private val hideCheck = Runnable {
        if (windowOnScreen && isInputViewShown && hideFailures++ < 5) app.getmirza.qalam.Report.problem("keyboard_hide_failed", "still on screen after Back")
    }

    private fun resolvePalette(): TopBarPalette = MirzaLook.palette(this)

    private fun hideAskStripActions(container: KeyboardViewContainerView?) {
        if (container == null) return
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (isAskStripAction(child)) {
                child.visibility = View.GONE
            }
        }
    }

    private fun isAskStripAction(view: View): Boolean =
        view.getTag(AskR.id.keyboard_container_provider_tag_id) != null
}

/** A password manager rarely has more than a few; the system is asked for no more. */
private const val MAX_AUTOFILL_CHIPS = 8
private const val RESTORED_WORDS_FILE = "mirza_restored_words.txt"
/** How far back the digit shape looks for the last letter or number (ع۱). */
/** Case 14b: how far before the cursor an open bracket is looked for (the line is counted inside it). */
private const val PAREN_LOOK = 200
/** Before a bracket key: a word was being typed (its letters stand where the bracket goes), or the cursor is not known. */
private const val BRACKET_FROM_WORD = -2
/** Apps remembered as flipping a bracket ([hostFlips]); more than this clears the memory. */
private const val HOST_FLIPS_MAX = 200
private const val BRACKET_FROM_UNKNOWN = -1
private val PLAIN = MirzaParentheses.Choice(false, null)

/** Closing brackets (and the bracket keys' other character) that stay after a space typed with the space key (report A). */
private val KEPT_AFTER_TYPED_SPACE = setOf('('.code)

private const val DIGIT_LOOK_BEHIND = 48
/** The number row is checked against the text this long after the cursor last moved (typing bursts read nothing). */
private const val CARD_CHECK_MS = 350L
private const val CARD_LOOK_BEHIND = 32
private const val VAULT_LOOK = 128
private const val MIN_PASSWORD = 4
private const val MAX_NAME = 64
/** Once the app has had a frame, and once for a slow one. */
private val CARET_CHECKS_MS = longArrayOf(150, 500)
private const val CARET_LOOK_AHEAD = 512
private const val WRITING_HINT_READ = 48
        /** After the keyboard opens: the keys are on screen by then. */
        const val WORD_AT_OPEN_MS = 300L
        private const val SELECTION_SETTLE_MS = 150L
        private const val MAX_SELECTED = 32
        const val SELECTED_WORD_EVENT = "keyboard_selected_word"
private const val T3_CODE_PACKAGE = "com.t3tools.t3code"
private const val MIN_SWAPPED = 4
/** How long the phone's lock may take before the password is no longer put in. */
private const val FILL_WAIT_MS = 60_000L
private const val HELD_LOGIN_MS = 2 * 60_000L
private val WEB_VARIATIONS = setOf(
    EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
    EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD,
)
private const val DIGIT_REFRESH_MS = 120L


/** Characters read on each side of a selection to judge its numbers whole (R8). */
private const val DIGIT_CONTEXT = 24

/** What the digit key's read stands for while a number is being typed (D-4): one digit before the cursor. */
private const val DIGIT_BEFORE = "0"

/** How long an app may take to show a range replacement before the checked fallback write (final review). */
private const val WRITE_WAIT_MS = 500L

/** A write the app took but changed, so the keyboard cannot tell exactly what is there now (V2 review 2 B). */
private val WRITTEN_CHECK get() = tr("متن نوشته شد؛ آن را نگاه کنید", "The text is written; check it")
/** Beside a «مرتب کن» answer that is offered, not written: it holds much less than the person's text. */
private val SHORT_ANSWER get() = tr("کوتاه‌تر از متن شما", "Shorter than your text")

/** The longest field the own-word check reads whole (R1); a longer one drops the records at its next report. */
private const val OWN_WORDS_TEXT_LIMIT = 4_000
/** The misses (a test build): a longer field is not read for a changed dictation; the read waits for this long a pause. */
private const val MISS_FIELD_LIMIT = 20_000
private const val VOICE_READ_MS = 700L

/** Characters read on each side of the cursor to check a changed word (spec پ۴الف). */
private const val OWN_WORD_AROUND = 64

/** Keys that delete at the cursor: like letters, they drop only the changed words at or after it (spec پ۴الف). */
private const val SHIFT_META = android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON
private val DELETE_KEYS = setOf(KeyCodes.DELETE, KeyCodes.DELETE_WORD, KeyCodes.FORWARD_DELETE)

/** Keys that change no text: they keep the person's own words (spec پ۴الف). Every other function key drops them. */
private val NON_EDITING_KEYS = setOf(
    KeyCodes.SHIFT, KeyCodes.SHIFT_LOCK, KeyCodes.ALT, KeyCodes.CTRL, KeyCodes.CTRL_LOCK,
    KeyCodes.MODE_SYMBOLS, KeyCodes.MODE_ALPHABET, KeyCodes.KEYBOARD_CYCLE, KeyCodes.KEYBOARD_REVERSE_CYCLE,
    KeyCodes.KEYBOARD_MODE_CHANGE, KeyCodes.ARROW_LEFT, KeyCodes.ARROW_RIGHT, KeyCodes.ARROW_UP, KeyCodes.ARROW_DOWN,
    KeyCodes.MOVE_HOME, KeyCodes.MOVE_END,
)

/** One small background thread for the frame timings. */
private object MirzaSpeedThread {
    val looper: android.os.Looper by lazy { android.os.HandlerThread("mirza-speed").apply { start() }.looper }
}

/**
 * The app's connection, with each write noted first (review R3): what kind of change and how many characters. Every
 * method that may change the field is covered, also the newer ones (text attributes, range replacement, handwriting);
 * reads pass through untouched. Image insertion (commitContent) goes through the app's own connection, not this one.
 */
private class OwnEditConnection(
    target: android.view.inputmethod.InputConnection,
    private val note: (Kind, Int) -> Unit,
) : android.view.inputmethod.InputConnectionWrapper(target, false) {
    enum class Kind { INSERT, DELETE, SELECT, REGION, AT, ANYWHERE }

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean { note(Kind.INSERT, 0); return super.commitText(text, newCursorPosition) }
    override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: android.view.inputmethod.TextAttribute?): Boolean { note(Kind.INSERT, 0); return super.commitText(text, newCursorPosition, textAttribute) }
    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean { note(Kind.INSERT, 0); return super.setComposingText(text, newCursorPosition) }
    override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: android.view.inputmethod.TextAttribute?): Boolean { note(Kind.INSERT, 0); return super.setComposingText(text, newCursorPosition, textAttribute) }
    override fun setComposingRegion(start: Int, end: Int): Boolean { note(Kind.REGION, minOf(start, end)); return super.setComposingRegion(start, end) }
    override fun setComposingRegion(start: Int, end: Int, textAttribute: android.view.inputmethod.TextAttribute?): Boolean { note(Kind.REGION, minOf(start, end)); return super.setComposingRegion(start, end, textAttribute) }
    override fun finishComposingText(): Boolean { note(Kind.SELECT, 0); return super.finishComposingText() }
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean { note(Kind.DELETE, beforeLength); return super.deleteSurroundingText(beforeLength, afterLength) }
    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean { note(Kind.DELETE, beforeLength * 2); return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength) }
    override fun sendKeyEvent(event: android.view.KeyEvent?): Boolean {
        when (event?.keyCode) {
            android.view.KeyEvent.KEYCODE_DEL -> if (event.action == android.view.KeyEvent.ACTION_DOWN) note(Kind.DELETE, 2) else note(Kind.SELECT, 0)
            in NAVIGATION_KEYS -> note(Kind.SELECT, 0)
            // Ctrl+V, Ctrl+X, Ctrl+Z: the app pastes, cuts or undoes anywhere.
            else -> note(if (event?.isCtrlPressed == true) Kind.ANYWHERE else Kind.INSERT, 0)
        }
        return super.sendKeyEvent(event)
    }
    override fun commitCompletion(text: android.view.inputmethod.CompletionInfo?): Boolean { note(Kind.INSERT, 0); return super.commitCompletion(text) }
    override fun commitCorrection(correctionInfo: android.view.inputmethod.CorrectionInfo?): Boolean { note(Kind.AT, correctionInfo?.offset ?: 0); return super.commitCorrection(correctionInfo) }
    override fun setSelection(start: Int, end: Int): Boolean { note(Kind.SELECT, 0); return super.setSelection(start, end) }
    override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: android.view.inputmethod.TextAttribute?): Boolean { note(Kind.AT, minOf(start, end)); return super.replaceText(start, end, text, newCursorPosition, textAttribute) }
    // The app decides what these do (paste, cut, undo, send): anything may change.
    override fun performContextMenuAction(id: Int): Boolean {
        note(if (id == android.R.id.copy || id == android.R.id.selectAll) Kind.SELECT else Kind.ANYWHERE, 0)
        return super.performContextMenuAction(id)
    }
    override fun performEditorAction(editorAction: Int): Boolean { note(Kind.ANYWHERE, 0); return super.performEditorAction(editorAction) }
    override fun performHandwritingGesture(gesture: android.view.inputmethod.HandwritingGesture, executor: java.util.concurrent.Executor?, consumer: java.util.function.IntConsumer?) { note(Kind.ANYWHERE, 0); super.performHandwritingGesture(gesture, executor, consumer) }
    override fun commitContent(inputContentInfo: android.view.inputmethod.InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean { note(Kind.INSERT, 0); return super.commitContent(inputContentInfo, flags, opts) }

    private companion object {
        val NAVIGATION_KEYS = setOf(
            android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_UP,
            android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_MOVE_HOME, android.view.KeyEvent.KEYCODE_MOVE_END,
            android.view.KeyEvent.KEYCODE_SHIFT_LEFT, android.view.KeyEvent.KEYCODE_CTRL_LEFT,
        )
    }
}

/** The signs that sit between numbers: a time, a range, sums, a date, a result (owner, 10 and 17 Dec 2026). */
private val NUMBER_SIGNS = intArrayOf(':'.code, '-'.code, '+'.code, '×'.code, '÷'.code, '/'.code, '='.code)

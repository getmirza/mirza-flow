package app.getmirza.keyboard.full

import app.getmirza.keyboard.R
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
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
import app.getmirza.dictation.R as DictR
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.OfflineEngine
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.VoicePanel
import android.view.inputmethod.ExtractedTextRequest
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.KeyboardViewContainerView
import com.menny.android.anysoftkeyboard.R as AskR
import com.menny.android.anysoftkeyboard.SoftKeyboard

/**
 * Unified IME service for «کیبرد کامل میرزا» (app.getmirza.keyboard.full).
 *
 * Hosts Mirza's [VoicePanel] as the default view and AnySoftKeyboard's full keyboard view
 * (Persian Samsung-like layout, English, Arabic, swipe typing, 3 suggestions, 5-button toolbar)
 * inside one root container so switching between voice and keys is instant and keeps both
 * engines' state intact. It opens in the mode last left: voice the first time ([KeyboardModeController]).
 */
open class MirzaFullKeyboardService : SoftKeyboard() {
    private val modeController by lazy { KeyboardModeController(KeyboardModeController.PrefsStore(this)) }
    private lateinit var voicePanel: VoicePanel
    private var frameMetricsOn = false

    private var voiceView: View? = null
    private var askShell: FrameLayout? = null
    private var topBar: MirzaTopBar? = null
    private var emojiPanel: MirzaEmojiPanel? = null
    /** Mirza's clipboard (spec ک): its page in the keys' frame and its «ready» chip in the top bar. */
    private val clipboard by lazy { MirzaClipboard(this, isPrivate = { suggest.isIncognitoMode }) }
    private var clipPanel: MirzaClipboardPanel? = null
    private var oneHandedState = 0 // 0 = merged, 1 = right, 2 = left
    /** The cursor is at the field's start (an empty field): the top bar shows its buttons, not old suggestions. */
    private var cursorAtStart = true
    private val api by lazy { MirzaApi(Prefs(this)) }
    /** The last «مرتب کن»: the text before and after, for «برگردان». */
    private var tidyBefore: String? = null
    private var tidyAfter: String? = null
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
    /** Words the person restored twice are not auto-corrected again (spec پ۴); read from the phone off the main thread. */
    private val restoredWords = MirzaRestoredWords()
    /** True while a key is handled: what the key itself writes (a swipe word confirmed by the next letter) is not a pick. */
    private var handlingKey = false

    override fun onCreate() {
        super.onCreate()
        voicePanel = VoicePanel(
            ims = this,
            onShowKeys = { switchToKeys() },
            rebuild = { (application as? MirzaFullKeyboardApp)?.syncSystemTheme(); setInputView(onCreateInputView()) },
        )
        voicePanel.onCreate()
        val prefs = restoredWordsPrefs()
        Thread({ restoredWords.load(prefs.getString(RESTORED_WORDS_KEY, "") ?: "") }, "mirza-restored-words").start()
        clipboard.start()
    }

    private fun restoredWordsPrefs() = applicationContext.getSharedPreferences(RESTORED_WORDS_PREFS, MODE_PRIVATE)

    override fun onDestroy() {
        endEditorSession()
        clipboard.stop()
        voicePanel.onDestroy()
        super.onDestroy()
    }

    private var askContainerView: KeyboardViewContainerView? = null
    private var currentLanguage = "fa"

    /**
     * Persian and English use Mirza's Estedad; Arabic uses Noto Sans Arabic, a typeface drawn for Arabic (SIL OFL 1.1,
     * licenses/NotoSansArabic-OFL.txt), so Arabic letters are not shown in a Persian typeface (owner, 22 Nov).
     */
    private fun applyFont(language: String) {
        val arabic = language == "ar"
        val regular = runCatching { ResourcesCompat.getFont(this, if (arabic) R.font.noto_sans_arabic_medium else DictR.font.estedad_medium) }.getOrNull()
        val bold = runCatching { ResourcesCompat.getFont(this, if (arabic) R.font.noto_sans_arabic_bold else DictR.font.estedad_bold) }.getOrNull()
        (askContainerView?.standardKeyboardView as? AnyKeyboardViewBase)?.setCustomTypeface(regular, bold)
        askContainerView?.candidateView?.setCustomTypeface(regular, bold)
    }

    override fun onAlphabetKeyboardSet(keyboard: com.anysoftkeyboard.keyboards.AnyKeyboard) {
        super.onAlphabetKeyboardSet(keyboard)
        val language = keyboard.defaultDictionaryLocale?.substringBefore('_')?.substringBefore('-') ?: "fa"
        MirzaTypoFix.persianActive = language == "fa"
        if (language == "fa") MirzaTypoFix.setKeys(MirzaTypoFixKeys.of(keyboard))
        if (language != currentLanguage) {
            currentLanguage = language
            applyFont(language)
        }
    }

    override fun onCreateInputView(): View {
        val askContainer = super.onCreateInputView() as KeyboardViewContainerView
        val stripHeight = resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)

        val bar = MirzaTopBar(
            context = this,
            palette = resolvePalette(),
            onToolbarAction = ::handleToolbarAction,
            onOverflowAction = ::handleOverflowAction,
            onAiAction = ::handleAiAction,
        )
        topBar = bar
        val emoji = MirzaEmojiPanel(
            context = this,
            palette = resolvePalette(),
            onEmoji = { onText(null, it) },
            onDelete = { super.onKey(KeyCodes.DELETE, null, 0, intArrayOf(KeyCodes.DELETE), true) },
            onKeys = { emojiPanel?.hide() },
        )
        emojiPanel = emoji
        val clipChip = MirzaClipChipView(this, resolvePalette(), onPaste = { clipboard.takeChip()?.let(::pasteClip) }, onClose = { clipboard.dismissChip() })
        bar.setClipRow(clipChip.view)
        clipboard.onChipChanged = { shown ->
            shown?.let(clipChip::bind)
            topBar?.showClip(shown != null)
        }
        val clips = MirzaClipboardPanel(this, resolvePalette(), clipboard, onPaste = ::pasteClip, onKeys = { clipPanel?.hide() })
        clipPanel = clips

        askContainerView = askContainer
        askContainer.candidateView?.apply {
            setEvenDistribution(true)
            setPadding(0, 0, bar.micSlotWidthPx, 0)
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
            // The emoji page covers the strip and the keys; its height is set to theirs when it opens.
            addView(
                emoji.view,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM),
            )
            addView(clips.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
        }
        askShell = shell

        val voice = voicePanel.createView()
        voiceView = voice

        val root = FrameLayout(this).apply {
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
        return root
    }

    override fun onStartInputView(attribute: EditorInfo, restarting: Boolean) {
        MirzaSpeed.waitForFrame(MirzaSpeed.OPEN, SystemClock.uptimeMillis())
        super.onStartInputView(attribute, restarting)
        hideAskStripActions(inputViewContainer)
        modeController.onStartInputView(restarting)
        voicePanel.onStartInputView(restarting)
        emojiPanel?.hide()
        clipPanel?.hide()
        cursorAtStart = attribute.initialSelStart <= 0 && attribute.initialSelEnd <= 0
        lastWord.clear()
        topBar?.showToolbar()
        topBar?.setIncognito(suggest.isIncognitoMode)
        clipboard.onStartInput(attribute)
        if (!restarting) {
            // Another field: a running request would write into it, so it ends here.
            endEditorSession()
            tidyBefore = null
            tidyAfter = null
            topBar?.setAiState(null, false)
        }
        syncModeVisibility()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // The keyboard closed: an answer must not edit a field the user no longer sees.
        endEditorSession()
        lastWord.clear()
        clipboard.onFinishInput()
        clipPanel?.hide()
        modeController.onFinishInputView()
        voicePanel.onFinishInputView()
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
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (modeController.mode == KeyboardMode.VOICE) {
            voicePanel.computeInsets(outInsets)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        (application as? MirzaFullKeyboardApp)?.syncSystemTheme()
        super.onConfigurationChanged(newConfig)
        setInputView(onCreateInputView())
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
            KeyCodes.DELETE -> if (deleteWholeWord()) {
                clipboard.onTyping()
                syncTopBarVisibility()
                return
            }
        }
        // Another key ends the whole-word backspace; a separator may start a new one (an auto-correction).
        if (primaryCode != KeyCodes.DELETE) lastWord.clear()
        clipboard.onTyping()
        handlingKey = true
        try {
            super.onKey(primaryCode, key, multiTapIndex, nearByKeyCodes, fromUI)
        } finally {
            handlingKey = false
        }
        // After the first backspace (an auto-correction undone, or a normal delete) the next ones delete letters.
        if (primaryCode == KeyCodes.DELETE) lastWord.clear()
        syncTopBarVisibility()
    }

    // ---- Backspace after a word written in one action (spec پ۴, پ۴ب) -------------------------------------------------

    /** The first backspace after a swipe word or a picked word deletes the word and its automatic space at once. */
    private fun deleteWholeWord(): Boolean {
        if (lastWord.origin != MirzaLastWord.Origin.SWIPE && lastWord.origin != MirzaLastWord.Origin.PICKED) return false
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(lastWord.lookBehind, 0) ?: ""
        val length = lastWord.backspace(before, !ic.getSelectedText(0).isNullOrEmpty())
        if (length == 0) return false
        ic.beginBatchEdit()
        // Ends the word in progress (a swiped word is still being composed) and the engine's pending swipe.
        abortCorrectionAndResetPredictionState(false)
        ic.deleteSurroundingText(length, 0)
        ic.endBatchEdit()
        return true
    }

    override fun onGestureTypingInputDone(): Boolean {
        val ic = currentInputConnection
        val charBefore = ic?.getTextBeforeCursor(1, 0)?.lastOrNull()
        val written = super.onGestureTypingInputDone()
        if (written && ic != null) {
            val word = currentComposedWord.typedWord.toString()
            lastWord.swiped(word, charBefore, ic.getTextBeforeCursor(word.length + 1, 0) ?: "")
        }
        return written
    }

    override fun pickSuggestionManually(index: Int, suggestion: CharSequence, withAutoSpaceEnabled: Boolean) {
        super.pickSuggestionManually(index, suggestion, withAutoSpaceEnabled)
        val ic = currentInputConnection
        if (handlingKey || ic == null) return lastWord.clear()
        lastWord.picked(suggestion.toString(), ic.getTextBeforeCursor(suggestion.length + 2, 0) ?: "")
    }

    override fun commitWordToInput(wordToCommit: CharSequence, typedWord: CharSequence) {
        super.commitWordToInput(wordToCommit, typedWord)
        // Space or punctuation wrote another word than the one typed: an auto-correction.
        if (handlingKey) lastWord.corrected(typedWord.toString(), wordToCommit.toString())
    }

    override fun revertLastWord() {
        val restoring = lastWord.origin == MirzaLastWord.Origin.CORRECTED && shouldRevertOnDelete()
        val typed = lastWord.typed
        super.revertLastWord()
        // Not in private mode (also on in password fields): nothing is learned there.
        if (restoring && currentComposedWord.typedWord.toString() == typed && !suggest.isIncognitoMode && restoredWords.restored(typed)) {
            val text = restoredWords.serialize()
            val prefs = restoredWordsPrefs()
            Thread({ prefs.edit().putString(RESTORED_WORDS_KEY, text).commit() }, "mirza-restored-words").start()
        }
    }

    override fun isAutoCorrect(): Boolean = super.isAutoCorrect() && restoredWords.mayCorrect(currentComposedWord.typedWord)

    override fun setSuggestions(
        suggestions: List<CharSequence>,
        highlightedSuggestionIndex: Int,
    ) {
        val trimmed = MirzaSuggestionsPolicy.trim(suggestions, highlightedSuggestionIndex)
        super.setSuggestions(trimmed.suggestions, trimmed.highlightedIndex)
        hideAskStripActions(inputViewContainer)
        topBar?.setSuggestionsVisible(MirzaTopBarPolicy.showSuggestions(trimmed.suggestions.size, cursorAtStart))
        syncTopBarVisibility()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // Moving the cursor away from the word ends its whole-word backspace (spec پ۴ب).
        lastWord.onSelection(newSelStart != newSelEnd) { currentInputConnection?.getTextBeforeCursor(lastWord.lookBehind, 0) ?: "" }
        val atStart = newSelStart <= 0 && newSelEnd <= 0
        // Owner, 24 Nov: with no suggestions the bar shows its buttons. Deleting everything left the last word's
        // suggestions on the strip (emulator: «س سال سه» in an empty field).
        if (atStart && !cursorAtStart) topBar?.setSuggestionsVisible(false)
        cursorAtStart = atStart
    }

    override fun getSettingsInputMethodId(): String =
        ComponentName(application, MirzaFullKeyboardService::class.java).flattenToShortString()

    // ---- Mode switching & toolbar actions -------------------------------------------------------

    private fun switchToKeys() {
        MirzaSpeed.waitForFrame(MirzaSpeed.SWITCH, SystemClock.uptimeMillis())
        modeController.showKeys()
        syncModeVisibility()
    }

    private fun switchToVoice() {
        // Close emoji / utility overlay if open before switching back to voice.
        emojiPanel?.hide()
        clipPanel?.hide()
        handleCloseRequest()
        MirzaSpeed.waitForFrame(MirzaSpeed.SWITCH, SystemClock.uptimeMillis())
        modeController.showVoice()
        syncModeVisibility()
    }

    private fun syncModeVisibility() {
        val isVoice = modeController.mode == KeyboardMode.VOICE
        voiceView?.visibility = if (isVoice) View.VISIBLE else View.GONE
        askShell?.visibility = if (isVoice) View.INVISIBLE else View.VISIBLE
        syncTopBarVisibility()
    }

    private fun syncTopBarVisibility() {
        val bar = topBar?.view ?: return
        val candidateView = inputViewContainer?.candidateView
        val stripVisible = candidateView == null || candidateView.visibility == View.VISIBLE
        bar.visibility = if (stripVisible) View.VISIBLE else View.GONE
    }

    private fun handleToolbarAction(action: ToolbarAction) {
        when (action) {
            ToolbarAction.EMOJI -> askContainerView?.let { clipPanel?.hide(); emojiPanel?.show(it.height, it.bottomPadding) }
            // Mirza's page, not the engine's dialog: that one showed nothing after a restart (owner, 25 Nov).
            ToolbarAction.CLIPBOARD -> askContainerView?.let { emojiPanel?.hide(); clipPanel?.show(it.height, it.bottomPadding) }
            ToolbarAction.AI, ToolbarAction.MORE -> { /* rows inside MirzaTopBar */ }
            ToolbarAction.MIC -> { switchToVoice(); voicePanel.startListening() }
        }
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
            OverflowAction.UNDO -> dispatchFunctionKey(KeyCodes.UNDO)
            OverflowAction.REDO -> dispatchFunctionKey(KeyCodes.REDO)
            OverflowAction.INCOGNITO -> {
                val next = !suggest.isIncognitoMode
                setIncognito(next, true)
                topBar?.setIncognito(next)
            }
            OverflowAction.TEXT_SELECT -> dispatchFunctionKey(KeyCodes.UTILITY_KEYBOARD)
            OverflowAction.SETTINGS -> openMirzaSettings()
        }
    }

    // ---- «میرزا» (AI) row: tidy the text with the dictation cleanup, and put it back -------------------------------

    /** The selected text, else the whole field; null when the app does not share its text. */
    private fun fieldText(): Pair<String, Boolean>? {
        val ic = currentInputConnection ?: return null
        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrBlank()) return selected to true
        val all = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString() ?: return null
        return all to false
    }

    /** Puts [new] in place of [old], when [old] is still the selection or the whole field. False: the text changed. */
    private fun replaceText(old: String, new: String): Boolean {
        val ic = currentInputConnection ?: return false
        val (now, selection) = fieldText() ?: return false
        if (now != old) return false
        abortCorrectionAndResetPredictionState(false)
        ic.beginBatchEdit()
        ic.finishComposingText()
        if (!selection) ic.setSelection(0, old.length)
        ic.commitText(new, 1)
        ic.endBatchEdit()
        return true
    }

    private fun handleAiAction(action: MirzaTopBar.AiAction) {
        val bar = topBar ?: return
        when (action) {
            MirzaTopBar.AiAction.RESTORE -> {
                val before = tidyBefore
                val after = tidyAfter
                val ok = before != null && after != null && replaceText(after, before)
                tidyBefore = null
                tidyAfter = null
                bar.setAiState(if (ok) "متن قبلی برگشت" else "متن عوض شده؛ برگرداندن ممکن نیست", false)
            }
            MirzaTopBar.AiAction.OPEN -> {
                // Signed out: the row offers «ورود» at once, before any tap on «مرتب کن».
                if (!serverAction.running && !suggest.isIncognitoMode && !api.auth.isSignedIn) {
                    serverAction.start(privateMode = false, signedIn = false, online = true)?.let(::showServerRow)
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
                reportAi(it.outcome, 0, 0)
                showServerRow(it)
            }
            MirzaTopBar.AiAction.TIDY -> {
                // Private mode is checked here, before the field is read (spec ا۱).
                val gate = serverAction.start(suggest.isIncognitoMode, api.auth.isSignedIn, OfflineEngine.isOnline(this), editorSession) ?: return
                if (gate.outcome != ServerActionState.Outcome.RUNNING) {
                    reportAi(gate.outcome, 0, 0)
                    return showServerRow(gate)
                }
                val id = serverAction.currentId
                val (text, _) = fieldText() ?: run {
                    serverAction.abandon(id)
                    return bar.setAiState("این برنامه متنش را نمی‌دهد", false)
                }
                if (text.isBlank()) {
                    serverAction.abandon(id)
                    return bar.setAiState("اول چیزی بنویسید", false)
                }
                bar.setAiState("در حال مرتب کردن…", false, gate.button)
                val started = SystemClock.uptimeMillis()
                serverActions.launch(
                    id,
                    work = { register ->
                        // Every call (the sign-in renewal, then the cleanup) is registered, so cancel and the time
                        // limit stop whichever is running; a call made after the end is cancelled at once.
                        api.cleanup(text, null, timeoutMs = ServerActionState.TIMEOUT_MS, onCall = { call -> register { call.cancel() } }).first
                    },
                ) { row, tidy ->
                    reportAi(row.outcome, text.length, SystemClock.uptimeMillis() - started)
                    // The current top bar: the view may have been rebuilt (rotation, theme) while the request ran.
                    val current = topBar
                    when {
                        tidy == null -> showServerRow(row)
                        tidy.trim() == text.trim() -> current?.setAiState("متن مرتب بود", false)
                        replaceText(text, tidy) -> {
                            tidyBefore = text
                            tidyAfter = tidy
                            current?.setAiState("مرتب شد", true)
                        }
                        else -> current?.setAiState("متن عوض شد؛ دوباره بزنید", false)
                    }
                }
            }
        }
    }

    /** The field closed or changed, or the service ends: the running request ends and can no longer edit text. */
    private fun endEditorSession() {
        editorSession++
        serverActions.cancel()?.let { reportAi(it.outcome, 0, 0) }
    }

    /** Private mode on, by the user or by the field (password, no-learning): a running request stops (spec ا۱). */
    override fun setIncognito(enable: Boolean, byUser: Boolean) {
        super.setIncognito(enable, byUser)
        clipboard.onPrivateMode(enable)
        if (enable) serverActions.cancel(ServerActionState.Outcome.PRIVATE_MODE)?.let {
            reportAi(it.outcome, 0, 0)
            showServerRow(it)
        }
    }

    private fun showServerRow(row: ServerActionState.Row) {
        topBar?.setAiState(row.message, false, row.button)
    }

    /** One usage event per outcome: counts and timings only, never the text. */
    private fun reportAi(outcome: ServerActionState.Outcome, chars: Int, ms: Long) {
        Monitoring.event("keyboard_ai", ServerActionState.eventProps("tidy", outcome, chars, ms))
    }

    /** Writes a clipboard item into the field, as typed text: no styling, no word correction over it. */
    private fun pasteClip(text: String) {
        val ic = currentInputConnection ?: return
        abortCorrectionAndResetPredictionState(false)
        ic.beginBatchEdit()
        ic.finishComposingText()
        ic.commitText(text, 1)
        ic.endBatchEdit()
    }

    private fun dispatchFunctionKey(code: Int) {
        super.onKey(code, null, 0, intArrayOf(code), true)
        syncTopBarVisibility()
    }

    private fun openMirzaSettings() {
        val intent = Intent(VoicePanel.ACTION_SETTINGS).apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
    }

    private fun resolvePalette(): TopBarPalette =
        if (MirzaFullKeyboardApp.isDarkLook(this)) TopBarPalette.DARK else TopBarPalette.LIGHT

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

private const val RESTORED_WORDS_PREFS = "mirza_restored_words"
private const val RESTORED_WORDS_KEY = "words"

/** One small background thread for the frame timings. */
private object MirzaSpeedThread {
    val looper: android.os.Looper by lazy { android.os.HandlerThread("mirza-speed").apply { start() }.looper }
}

package app.getmirza.qalam

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType
import java.io.File
import java.util.concurrent.Executors

/**
 * One output of a file on a page of its own, full screen: the summary, minutes, booklet or a translation, read
 * from the file's text and shown as formatted text. «ویرایش» turns the page into an editor of the same text;
 * there are also copy, share, «از نو بساز» (make it again) and delete. Making outputs is [FileOutputs].
 *
 * With [EXTRA_EDIT] it is only the editor, opened from the file's own page (for the summary, or for the file's text,
 * [TEXT]): «تمام» and back save and return there.
 */
class OutputActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var appliedDark = true
    /** The recording or source this output belongs to, once loaded. */
    private var fileId: Long? = null
    private var key = ""
    private var label = ""
    private var content = ""
    private var editing = false

    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var bodyScroll: ScrollView
    private lateinit var editor: EditText
    private lateinit var editorScroll: ScrollView
    private lateinit var viewActions: LinearLayout
    private lateinit var editActions: LinearLayout

    private val isSummary get() = key == OutputKind.SUMMARY.id
    private val isText get() = key == TEXT
    private val editOnly get() = intent.getBooleanExtra(EXTRA_EDIT, false)

    private val markwon by lazy { ReadingMarkdown.create(this) }

    /** A new version arrived (made again): show it, unless the user is in the middle of editing. */
    private val changed: () -> Unit = { main.post { if (!isDestroyed && !editing) load() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        key = intent.getStringExtra(EXTRA_KEY).orEmpty()
        label = if (isText) tr("متن", "Text") else OutputRequest.fromKey(key)?.label ?: ""
        setContentView(buildUi())
        FileOutputs.get(this).addListener(changed)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
        load()
        Monitoring.screen("output")
        Monitoring.event("output_open", mapOf("key" to key))
    }

    override fun onDestroy() {
        FileOutputs.get(this).removeListener(changed)
        main.removeCallbacks(autoSave)
        if (::editorBar.isInitialized) editorBar.destroy()
        io.shutdown()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "GestureBackNavigation")
    override fun onBackPressed() = handleBack()

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    top = b.top; bottom = b.bottom
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
                }
                v.setPadding(dp(8), top, dp(8), bottom)
                insets
            }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { handleBack() })
        titleView = text(label, MirzaTokens.Type.subtitle1).singleLine()
        bar.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
        viewActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(Icon.PENCIL, tr("ویرایش", "Edit")) { startEditing() })
            addView(iconButton(Icon.COPY, tr("کپی همه", "Copy all")) { copy() })
            addView(iconButton(Icon.SHARE, tr("اشتراک", "Share")) { share() })
            addView(iconButton(Icon.MORE, tr("گزینه‌های بیشتر", "More options")) { menu() })
        }
        editActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(saveState, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) })
            addView(textButton(tr("تمام", "Done")) { stopEditing() })
        }
        bar.addView(viewActions)
        bar.addView(editActions)
        root.addView(bar)

        bodyView = text("", MirzaTokens.Type.body1).apply {
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(8), dp(8), dp(8), dp(24))
        }
        bodyScroll = ScrollView(this).apply { addView(bodyView) }
        root.addView(bodyScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // The editor shows the text as written (Markdown: «## » a heading, «- » a list item), so nothing is lost.
        editor = EditText(this).apply {
            applyType(MirzaTokens.Type.body1)
            setTextColor(MirzaTokens.textPrimary)
            background = null
            gravity = Gravity.TOP
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(8), dp(8), dp(8), dp(24))
        }
        // Headings, lists, checklists and bold show as they read (plan §5.7); the file keeps plain Markdown.
        MarkdownStyler(editor)
        editor.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                if (!editing) return
                main.removeCallbacks(autoSave)
                main.postDelayed(autoSave, AUTO_SAVE_MS)
                saveState.text = if (hasUnsavedEdit()) tr("تغییر کرد", "Changed") else ""
            }
        })
        editorScroll = ScrollView(this).apply { visibility = View.GONE; isFillViewport = true; addView(editor, ViewGroup.LayoutParams(MATCH, WRAP)) }
        root.addView(editorScroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        editorBar = EditorBar(this, editor, Prefs(this), MirzaApi(Prefs(this)), from = "output_editor", askMicrophone = {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
        })
        editorBar.view.visibility = View.GONE
        root.addView(editorBar.view, LinearLayout.LayoutParams(MATCH, WRAP))
        return root
    }

    private lateinit var editorBar: EditorBar
    /** «تغییر کرد» / «در حال ذخیره…» / «ذخیره شد» while editing. */
    private val saveState by lazy { text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary) }
    private val autoSave = Runnable { if (editing && hasUnsavedEdit()) save(leave = false) }

    private fun load() {
        val id = intent.getLongExtra(EXTRA_ID, -1)
        io.execute {
            // The file is a recording or a link/document; its name comes from whichever it is.
            val recording = RecordingLibrary(this).get(id)
            val name = recording?.let { FileMeta.title(it.name, Prefs(this).usesJalali(), madeSec = it.createdSec) }
                ?: Sources.get(this).get(id)?.title
                ?: RemoteDocs.title(this, id)
            val uri = FileOutputs.get(this).textUri(id)
            val doc = uri?.let { TextFiles.read(this, it) }
            val output = doc?.let {
                if (isText) TranscriptDoc.Output(TEXT, tr("متن", "Text"), TranscriptDoc.body(it))
                else if (isSummary) TranscriptDoc.summary(it)?.let { s -> TranscriptDoc.Output(key, OutputKind.SUMMARY.label, s) }
                else TranscriptDoc.outputs(it).firstOrNull { o -> o.key == key }
            }
            val remaking = FileOutputs.get(this).pending(id).any { it.key == key && it.error == null }
            main.post {
                // While the user is typing, a refresh must not pull the text out from under them.
                if (isDestroyed || isFinishing || editing) return@post
                if (name == null || output == null) {
                    if (!remaking) { Snack.show(this, tr("این خروجی پیدا نشد", "This output was not found")); finish() }
                    return@post
                }
                fileId = id
                label = output.label
                content = output.markdown
                titleView.text = "${output.label} · $name"
                // Only the drawing is mirrored; copy, share and the editor keep the text as written.
                markwon.setMarkdown(bodyView, MarkdownEdit.forReading(content))
                if (editOnly) return@post startEditing()
                if (remaking) Snack.show(this, tr("نسخه‌ی تازه در حال ساختن است", "A new version is being made"))
            }
        }
    }

    // ---- Editing ------------------------------------------------------------------------------------

    private fun startEditing() {
        if (fileId == null) return
        editing = true
        editor.setText(content)
        showEditor(true)
        editor.requestFocus()
        // A file's own text can be hours long: its editor opens where the text begins.
        editor.setSelection(if (isText) 0 else editor.text.length)
        getSystemService(InputMethodManager::class.java)?.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
        Monitoring.event("output_edit_start", mapOf("key" to key))
    }

    private fun showEditor(on: Boolean) {
        editorScroll.visibility = if (on) View.VISIBLE else View.GONE
        bodyScroll.visibility = if (on) View.GONE else View.VISIBLE
        editActions.visibility = if (on) View.VISIBLE else View.GONE
        viewActions.visibility = if (on) View.GONE else View.VISIBLE
        editorBar.view.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) saveState.text = ""
    }

    private fun hasUnsavedEdit() = editing && editor.text.toString().trim() != content.trim()

    /** «تمام» and back: save what changed and leave the editor. Nothing is ever thrown away. */
    private fun stopEditing() = save(leave = true)

    /**
     * Writes the text into the file. [leave]: close the editor after (otherwise the automatic save every few
     * seconds). An emptied text is not saved (the output is deleted from «⋯» instead).
     */
    private fun save(leave: Boolean, then: (() -> Unit)? = null) {
        main.removeCallbacks(autoSave)
        if (leave) getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(editor.windowToken, 0)
        if (!hasUnsavedEdit()) {
            if (leave) { left(); then?.invoke() } else saveState.text = tr("ذخیره شد", "Saved")
            return
        }
        val text = editor.text.toString().trim()
        if (text.isEmpty()) {
            // The automatic save just waits; leaving says the earlier text stays.
            if (editOnly) {
                if (leave) MirzaDialog.show(this, tr("متن خالی ذخیره نمی‌شود", "An empty text is not saved"), tr("متن قبلی سر جایش می‌ماند.", "The earlier text stays as it was."), listOf(
                    DialogButton(tr("ادامه‌ی ویرایش", "Keep editing")),
                    DialogButton(tr("خروج", "Leave"), DialogButton.Style.PRIMARY) { left() },
                ))
                return
            }
            return Snack.show(this, tr("متن خالی است؛ برای پاک کردن از «⋯» «حذف» را بزنید.", "The text is empty; to remove it, tap “Delete” in “⋯”."))
        }
        val id = fileId ?: return
        saveState.text = tr("در حال ذخیره…", "Saving…")
        io.execute {
            val ok = runCatching {
                val uri = FileOutputs.get(this).textUri(id) ?: error("no text file")
                TextFiles.update(this, uri) { doc ->
                    if (isText) {
                        // A blank file (left by an earlier failed save) must never replace the good copy.
                        if (doc.isNotBlank()) File(filesDir, "text-backup").apply { mkdirs() }.let { dir -> File(dir, "$id.md").writeText(doc) }
                        TranscriptDoc.withBody(doc, text)
                    } else if (isSummary) TranscriptDoc.withSummary(doc, text) else TranscriptDoc.withOutput(doc, key, label, text)
                }
            }.onFailure { Report.problem("text_save_failed", it::class.java.simpleName) }.isSuccess
            Monitoring.event("output_edit_save", mapOf("key" to key, "ok" to ok, "auto" to !leave))
            main.post {
                if (isDestroyed) return@post
                if (!ok) {
                    saveState.text = tr("ذخیره نشد", "Not saved")
                    // The way out must not depend on the save: leaving without it is the user's choice, said plainly.
                    if (leave) MirzaDialog.show(this, tr("ذخیره نشد", "Not saved"), tr("متن همین‌جا مانده. اگر خارج شوید، تغییرهای ذخیره‌نشده از بین می‌رود.", "The text is still here. If you leave, the changes that were not saved are lost."), listOf(
                        DialogButton(tr("خروج بدون ذخیره", "Leave without saving"), DialogButton.Style.DANGER) { left() },
                        DialogButton(tr("دوباره", "Try again"), DialogButton.Style.PRIMARY) { save(leave = true, then) },
                    )) else Snack.show(this, tr("ذخیره نشد؛ متن همین‌جا مانده. دوباره امتحان کنید.", "Not saved; the text is still here. Try again."))
                    return@post
                }
                content = text
                markwon.setMarkdown(bodyView, MarkdownEdit.forReading(content))
                if (leave) left() else {
                    saveState.text = tr("ذخیره شد", "Saved")
                }
                then?.invoke()
            }
        }
    }

    /** Everything is saved: back to reading, or to the file's page when only the editor was opened. */
    private fun left() {
        editing = false
        editorBar.cancel()
        if (editOnly) finish() else showEditor(false)
    }

    override fun onPause() {
        // Leaving the app mid-edit: save now, not in three seconds.
        if (editing && hasUnsavedEdit()) save(leave = false)
        if (::editorBar.isInitialized) editorBar.cancel()
        super.onPause()
    }

    private fun handleBack() {
        if (!editing) return finish()
        stopEditing()
    }

    // ---- Copy, share, make again, delete --------------------------------------------------------------

    private fun copy() {
        if (content.isBlank()) return
        Monitoring.event("output_copy_all", mapOf("key" to key, "chars" to content.length))
        // Read as it pastes into a chat: no heading marks or list dashes (the file keeps them).
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, ReadableCopy.of(content)))
        Snack.show(this, tr("همه‌ی «$label» کپی شد", "All of “$label” copied"))
    }

    /** Text, PDF, picture or read aloud ([TextExport]). */
    private fun share() {
        if (content.isBlank()) return
        TextExport(this).sheet(titleView.text.toString(), content)
    }

    private fun menu() {
        val it = fileId ?: return
        val request = OutputRequest.fromKey(key) ?: return
        MirzaSheet.show(this, label, listOf(
            SheetItem(Icon.COPY, tr("کپی همه‌ی متن", "Copy the whole text"), tr("برای کپی یک بخش، روی کلمه نگه دارید و بکشید", "To copy a part, hold a word and drag")) { copy() },
            SheetItem(Icon.REFRESH, tr("از نو بساز", "Make again"), tr("نسخه‌ی تازه جای این می‌نشیند؛ از اعتبارتان کم می‌شود", "A new version replaces this one; it uses your credit")) {
                FileOutputs.get(this).request(it, request, fresh = true)
                Snack.show(this, tr("نسخه‌ی تازه در حال ساختن است؛ می‌توانید صفحه را ببندید.", "A new version is being made; you can close this page."))
            },
            SheetItem(Icon.TRASH, tr("حذف این خروجی", "Delete this output"), danger = true) { confirmDelete(it) },
        ))
    }

    private fun confirmDelete(it: Long) {
        MirzaDialog.show(this, tr("حذف «$label»؟", "Delete “$label”?"), tr("فقط همین خروجی پاک می‌شود؛ خود فایل و متنش می‌مانند.", "Only this output is removed; the file and its text stay."), listOf(
            DialogButton(tr("لغو", "Cancel")),
            DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
                io.execute {
                    val ok = runCatching {
                        val uri = FileOutputs.get(this).textUri(it) ?: error("no text file")
                        TextFiles.update(this, uri) { doc -> if (isSummary) TranscriptDoc.withoutSummary(doc) else TranscriptDoc.withoutOutput(doc, key) }
                    }.isSuccess
                    Monitoring.event("output_delete", mapOf("key" to key, "ok" to ok))
                    main.post {
                        if (isDestroyed) return@post
                        if (ok) finish() else Snack.show(this, tr("حذف نشد؛ دوباره امتحان کنید.", "Not deleted; try again."))
                    }
                }
            },
        ))
    }

    companion object {
        private const val EXTRA_ID = "recording_id"
        private const val EXTRA_KEY = "output_key"
        private const val REQ_MIC = 21
        /** Plan §5.7: the editor saves by itself this long after the last change. */
        private const val AUTO_SAVE_MS = 3_000L

        /** The key of the file's own text, beside the outputs' keys. */
        const val TEXT = "text"
        private const val EXTRA_EDIT = "edit"

        fun editIntent(context: Context, id: Long, key: String): Intent = intent(context, id, key).putExtra(EXTRA_EDIT, true)

        fun intent(context: Context, id: Long, key: String): Intent =
            Intent(context, OutputActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_KEY, key)
    }
}

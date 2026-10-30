package app.getmirza.qalam

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.noties.markwon.Markwon

/**
 * Opens a text file the user chose, or one another app handed over ("Open with"): Markdown is
 * rendered, JSON / SRT / HTML / plain text are shown as text. Any of them can be edited and saved
 * back. If the original cannot be written (read-only provider), the text is saved as a new file.
 */
class MarkdownActivity : Activity() {
    private var appliedDark = true
    private var uri: Uri? = null
    private var name: String? = null
    private var kind = DocKind.TEXT
    private var text = ""
    private var editing = false
    private var dirty = false

    private lateinit var markwon: Markwon
    private lateinit var titleView: TextView
    private lateinit var body: FrameBody
    private lateinit var modeButton: Button
    private lateinit var saveButton: Button

    private class FrameBody(val scroll: ScrollView, val viewer: TextView, val editor: EditText)

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        markwon = Markwon.create(this)
        buildUi()
        registerBack()
        val incoming = intent?.data ?: intent?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (incoming != null) load(incoming) else pickFile()
    }

    private fun buildUi() {
        val pad = dp(12)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        titleView = TextView(this).apply { textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setPadding(pad, pad, pad, 0) }
        modeButton = Button(this).apply { text = "ویرایش"; setOnClickListener { toggleEditing() } }
        saveButton = Button(this).apply { text = "ذخیره"; isEnabled = false; setOnClickListener { save() } }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, 0, pad, 0)
            addView(modeButton)
            addView(saveButton)
            addView(Button(this@MarkdownActivity).apply { text = "اشتراک"; setOnClickListener { share() } })
            addView(Button(this@MarkdownActivity).apply { text = "باز کردن فایل دیگر"; setOnClickListener { pickFile() } })
        }
        val viewer = TextView(this).apply {
            textSize = 16f
            setTextIsSelectable(true)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            setPadding(pad, pad, pad, pad)
        }
        val editor = EditText(this).apply {
            textSize = 15f
            gravity = Gravity.TOP
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            background = null
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (editing && s?.toString() != this@MarkdownActivity.text) markDirty()
                }
            })
        }
        // A ScrollView takes one child only; the viewer and the editor (one of them hidden) share a column.
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(viewer, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(editor, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val scroll = ScrollView(this).apply { addView(column, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
        body = FrameBody(scroll, viewer, editor)
        root.addView(titleView)
        root.addView(android.widget.HorizontalScrollView(this).apply { addView(bar) })
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun pickFile() {
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, TextDocs.pickerMimeTypes)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        runCatching { startActivityForResult(open, REQUEST_OPEN) }
            .onFailure { Toast.makeText(this, "انتخاب فایل در این گوشی ممکن نیست.", Toast.LENGTH_LONG).show(); finish() }
    }

    private fun load(source: Uri) {
        Thread({
            val result = runCatching {
                val displayName = contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: source.lastPathSegment
                val bytes = contentResolver.openInputStream(source)!!.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        if (out.size() > TextDocs.MAX_BYTES) error("too large")
                    }
                    out.toByteArray()
                }
                Triple(displayName, contentResolver.getType(source), String(bytes, Charsets.UTF_8))
            }
            runOnUiThread {
                result.fold(
                    onSuccess = { (n, mime, content) -> show(source, n, TextDocs.kindOf(n, mime), content) },
                    onFailure = {
                        Report.problem("text_open_failed", it.message ?: it::class.java.simpleName, it)
                        val tooLarge = it.message == "too large"
                        Toast.makeText(this, if (tooLarge) "این فایل برای باز کردن در اپ زیادی بزرگ است." else "فایل باز نشد.", Toast.LENGTH_LONG).show()
                        if (uri == null) finish()
                    },
                )
            }
        }, "mirza-text-open").start()
    }

    private fun show(source: Uri?, fileName: String?, docKind: DocKind, content: String) {
        uri = source
        name = fileName
        kind = docKind
        text = if (docKind == DocKind.JSON) TextDocs.prettyJson(content) ?: content else content
        editing = false
        dirty = false
        titleView.text = fileName ?: "متن"
        body.editor.setText(text)
        render()
    }

    private fun render() {
        body.viewer.visibility = if (editing) View.GONE else View.VISIBLE
        body.editor.visibility = if (editing) View.VISIBLE else View.GONE
        body.editor.typeface = if (kind == DocKind.MARKDOWN || kind == DocKind.TEXT) Typeface.DEFAULT else Typeface.MONOSPACE
        modeButton.text = if (editing) "نمایش" else "ویرایش"
        saveButton.isEnabled = dirty
        if (!editing) {
            val current = body.editor.text.toString()
            if (kind == DocKind.MARKDOWN) markwon.setMarkdown(body.viewer, current)
            else {
                body.viewer.typeface = if (kind == DocKind.TEXT) Typeface.DEFAULT else Typeface.MONOSPACE
                body.viewer.text = current
            }
        }
    }

    private fun toggleEditing() {
        editing = !editing
        render()
    }

    private fun markDirty() {
        if (!dirty) {
            dirty = true
            saveButton.isEnabled = true
        }
    }

    private fun currentText() = body.editor.text.toString()

    private fun save(then: (() -> Unit)? = null) {
        val target = uri
        val content = currentText()
        Thread({
            val ok = target != null && runCatching {
                contentResolver.openOutputStream(target, "wt")!!.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            }.onFailure { Report.problem("text_save_failed", it.message ?: it::class.java.simpleName, it) }.isSuccess
            runOnUiThread {
                if (ok) {
                    text = content
                    dirty = false
                    saveButton.isEnabled = false
                    Toast.makeText(this, "ذخیره شد", Toast.LENGTH_SHORT).show()
                    then?.invoke()
                } else {
                    saveAsNewFile(content, then)
                }
            }
        }, "mirza-text-save").start()
    }

    private var pendingSaveAs: Pair<String, (() -> Unit)?>? = null

    /** The original is read-only (or gone): ask where to put a copy, so nothing typed is lost. */
    private fun saveAsNewFile(content: String, then: (() -> Unit)?) {
        pendingSaveAs = content to then
        val create = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_TITLE, TextDocs.saveAsName(name, kind))
        runCatching { startActivityForResult(create, REQUEST_SAVE_AS) }
            .onFailure { Toast.makeText(this, "ذخیره ممکن نشد؛ متن را با «اشتراک» جای دیگر بفرستید.", Toast.LENGTH_LONG).show() }
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, currentText())
        startActivity(Intent.createChooser(send, "اشتراک"))
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val chosen = data?.data
        when (requestCode) {
            REQUEST_OPEN -> if (resultCode == RESULT_OK && chosen != null) {
                runCatching { contentResolver.takePersistableUriPermission(chosen, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                load(chosen)
            } else if (uri == null) finish()
            REQUEST_SAVE_AS -> {
                val (_, then) = pendingSaveAs ?: return
                pendingSaveAs = null
                if (resultCode != RESULT_OK || chosen == null) return
                uri = chosen
                name = contentResolver.query(chosen, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
                titleView.text = name ?: "متن"
                save(then)
            }
        }
    }

    /** Android 13+ delivers back through this callback (the app opts into predictive back); older versions use [onBackPressed]. */
    private fun registerBack() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "GestureBackNavigation")
    override fun onBackPressed() = handleBack()

    private fun handleBack() {
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setMessage("تغییرات ذخیره نشده‌اند.")
            .setPositiveButton("ذخیره و خروج") { _, _ -> save { finish() } }
            .setNegativeButton("دور انداختن") { _, _ -> dirty = false; finish() }
            .setNeutralButton("ادامه", null)
            .show()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val REQUEST_OPEN = 41
        const val REQUEST_SAVE_AS = 42
    }
}

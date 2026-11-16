package app.getmirza.library

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.Icon
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Snack
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.appLayoutDirection
import app.getmirza.qalam.dp
import app.getmirza.qalam.iconButton
import app.getmirza.qalam.singleLine
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.util.concurrent.Executors

/**
 * «بپرس»: a conversation with the whole library (definition row 6). The answer cites files and moments; a tap on one
 * opens that file's page and plays from the moment. Files whose text is not ready are left out and the answer says
 * which (rule 3). It needs the internet and a signed-in account; the page says so when either is missing.
 */
class AskActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var host: LibraryHost? = null
    private var panel: AskPanel? = null
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        val h = LibraryHost.get() ?: return finish()
        host = h
        val p = AskPanel(this, h.api(), AskScope.Library(), onCitation = { c -> openCitation(c) }, onChanged = {
            if (::scroll.isInitialized) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        })
        panel = p
        setContentView(buildUi(p))
        Monitoring.screen("library_ask")
        Monitoring.event("ask_open", mapOf("scope" to "library"))
    }

    override fun onDestroy() {
        panel?.release()
        io.shutdown()
        super.onDestroy()
    }

    private fun buildUi(p: AskPanel): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            addView(iconButton(Icon.ARROW_START, tr("بازگشت", "Back")) { finish() })
            addView(text(tr("بپرس از کتابخانه", "Ask the library"), MirzaTokens.Type.subtitle1).singleLine(), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(4) })
            addView(iconButton(Icon.REFRESH, tr("گفت‌وگوی تازه", "New conversation")) { askClear() })
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(LinearLayout(this@AskActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(16))
                addView(p.messagesView, LinearLayout.LayoutParams(MATCH, WRAP))
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setBackgroundColor(MirzaTokens.background)
            addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            addView(p.inputView, LinearLayout.LayoutParams(MATCH, WRAP))
            setOnApplyWindowInsetsListener { v, insets ->
                val top: Int; val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    top = b.top; bottom = b.bottom
                } else {
                    @Suppress("DEPRECATION") run { top = insets.systemWindowInsetTop; bottom = insets.systemWindowInsetBottom }
                }
                v.setPadding(0, top, 0, bottom)
                insets
            }
        }
    }

    private fun askClear() {
        val p = panel ?: return
        if (!p.hasMessages) return
        MirzaDialog.show(this, tr("گفت‌وگوی تازه؟", "New conversation?"), tr("پرسش‌ها و پاسخ‌های قبلی پاک می‌شود. پرونده‌ها دست نمی‌خورند.", "The earlier questions and answers are cleared. Your files are untouched."), listOf(
            DialogButton(tr("نه", "No")),
            DialogButton(tr("پاک کن", "Clear"), DialogButton.Style.PRIMARY) { p.clear() },
        ))
    }

    /** A citation: that file's page, playing from the cited moment. A file no longer in the list says so. */
    private fun openCitation(c: AskCitation) {
        val sourceId = c.sourceId ?: return showQuote(c)
        val h = host ?: return
        io.execute {
            val key = h.keyForServerId(sourceId)
            main.post {
                if (isDestroyed) return@post
                if (key == null) {
                    Snack.show(this, tr("این پرونده دیگر در کتابخانه نیست.", "This file is no longer in the library."))
                    showQuote(c)
                } else {
                    startActivity(LibraryFileActivity.intent(this, key, startMs = c.startMs))
                }
            }
        }
    }

    private fun showQuote(c: AskCitation) {
        MirzaDialog.show(this, c.title.ifBlank { tr("نشانی", "Source") }, c.quote, listOf(DialogButton(tr("باشد", "OK"), DialogButton.Style.PRIMARY)))
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, AskActivity::class.java)
    }
}

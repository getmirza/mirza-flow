package app.getmirza.keyboard

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Icon
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineDictations
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.Report
import app.getmirza.qalam.UiStyle.styleOutlined
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.startIcon
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.concurrent.Executors

/**
 * «همه‌ی نوشته‌ها»: every dictation of the account, newest first, with search. A page of [WritingsPager.STEP] shows at
 * first; «نمایش بیشتر» brings the next page, so the whole history can be read. A tap on a text copies it.
 */
class WritingsActivity : android.app.Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-history") }
    private lateinit var api: MirzaApi
    private val pager by lazy {
        WritingsPager(
            { query, limit -> api.fetchHistory(query.ifBlank { null }, scope = "dictation", limit = limit) },
            local = { query -> OfflineDictations.history(this, query) }, // the phone's own, never on the server (owner, 4 Dec)
        )
    }
    private val rows by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private val status by lazy { text("", MirzaTokens.Type.body2, MirzaTokens.textSecondary).apply { setPadding(0, dp(12), 0, dp(12)) } }
    private val moreButton by lazy { secondaryButton(tr("نمایش بیشتر", "Show more")) { load(more = true) }.apply { visibility = View.GONE } }
    private var query = ""
    /** Every request gets a number; an answer that is not the latest one is dropped (a newer search started). */
    private var requestNo = 0
    private val search = Runnable { load(more = false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        api = MirzaApi(Prefs(this))

        val field = EditText(this).apply {
            hint = tr("جستجو در نوشته‌ها", "Search your writing")
            styleOutlined()
            isSingleLine = true
            startIcon(Icon.SEARCH, MirzaTokens.textSecondary)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty().trim()
                    main.removeCallbacks(search)
                    main.postDelayed(search, SEARCH_DELAY_MS)
                }
            })
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(MirzaTokens.Size.SCREEN_PADDING)
            setPadding(pad, 0, pad, dp(24))
            addView(pageHeader(tr("همه‌ی نوشته‌ها", "All writing"), textButton(tr("بستن", "Close")) { finish() }))
            addView(field, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })
            addView(rows)
            addView(status)
            addView(moreButton, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isFocusableInTouchMode = true // the search field does not grab the keyboard when the page opens
            clipToPadding = false
            addView(column)
        }
        val root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        Monitoring.screen("keyboard_app_history")
        load(more = false)
    }

    override fun onDestroy() {
        main.removeCallbacks(search)
        io.shutdown()
        super.onDestroy()
    }

    private fun load(more: Boolean) {
        val signedIn = api.auth.isSignedIn
        val mine = ++requestNo
        val asked = query
        moreButton.isEnabled = false
        if (!more) say(tr("در حال دریافت…", "Loading…")) else status.text = tr("در حال دریافت…", "Loading…")
        io.execute {
            val result = runCatching { if (more) pager.more(asked) else pager.first(asked, signedIn) }
            main.post {
                if (isDestroyed || mine != requestNo) return@post
                moreButton.isEnabled = true
                result.onSuccess { show(signedIn) }.onFailure {
                    if (it !is java.io.IOException) Report.problem("keyboard_history_failed", it.message ?: it::class.java.simpleName, it)
                    say(tr("نوشته‌ها دریافت نشد. بعداً دوباره سر بزنید.", "Couldn't load your writing. Check again later."))
                }
            }
        }
    }

    private fun show(signedIn: Boolean) {
        rows.removeAllViews()
        pager.items.forEachIndexed { i, item ->
            if (i > 0) rows.addView(rowDivider(this))
            rows.addView(writingRow(item, maxLines = ROW_LINES))
        }
        val none = pager.items.isEmpty()
        status.text = when {
            // Signed out: the phone's own dictations, then the line that says the rest comes after signing in.
            !signedIn -> tr("بعد از ورود به حساب، متن‌هایی که با صدا نوشته‌اید اینجا می‌آید.", "After you sign in, what you wrote by voice shows here.")
            none && query.isNotEmpty() -> tr("چیزی پیدا نشد.", "Nothing found.")
            none -> tr("هنوز نوشته‌ای نیست. در هر برنامه‌ای میکروفون آبی کیبورد میرزا را بزنید و حرف بزنید.", "Nothing yet. In any app, tap the Mirza keyboard's blue microphone and speak.")
            !pager.hasMore -> tr("همه‌ی نوشته‌ها همین‌هاست (${pager.items.size}).", "That is all of it (${pager.items.size}).")
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
        moreButton.visibility = if (pager.hasMore) View.VISIBLE else View.GONE
    }

    private fun say(message: String) {
        rows.removeAllViews()
        status.text = message
        status.visibility = View.VISIBLE
        moreButton.visibility = View.GONE
    }

    private companion object {
        const val SEARCH_DELAY_MS = 400L
        const val ROW_LINES = 6
    }
}

package app.getmirza.keyboard.full

import android.app.Activity
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.UiStyle.styleOutlined
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.segmented
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import com.anysoftkeyboard.keyboards.MirzaSymbolsPresets

/**
 * «چیدن نمادها» (owner, 23 Dec 2026): the person's own symbols pages. Tapping two keys swaps them, on one page or
 * across the two; a selected key can also take any other symbol. Every change is saved at once and makes «دلخواه» the
 * chosen layout. Digits, delete and the bottom row stay where they are.
 */
class MirzaSymbolsEditorActivity : Activity() {
    private var persian = true
    private var selected: Int? = null // page (0 or 1) * PAGE_SLOTS + slot
    private val pages by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private var changed = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background

        val symbol = EditText(this).apply {
            styleOutlined()
            hint = tr("نماد تازه", "New symbol")
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(2))
        }
        val page = scrollPage {
            addView(pageHeader(tr("چیدن نمادها", "Arrange the symbols"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card {
                addView(text(tr("دو نماد را یکی پس از دیگری بزن تا جایشان عوض شود. برای گذاشتن نماد دیگر، خانه را بزن، نماد را بنویس و «بگذار» را بزن.", "Tap two symbols to swap them. To put another symbol on a key, tap the key, type the symbol and tap «Put»."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
                addView(segmented(this@MirzaSymbolsEditorActivity, listOf(tr("فارسی", "Persian"), tr("انگلیسی", "English")), 0) { i ->
                    persian = i == 0
                    selected = null
                    draw()
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12) })
                addView(pages)
                addView(symbol, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
                addView(primaryButton(tr("بگذار", "Put")) {
                    val at = selected
                    val c = symbol.text.toString().trim().singleOrNull()
                    when {
                        at == null -> say(tr("اول یک خانه را بزن.", "Tap a key first."))
                        c == null || !MirzaSymbolsLayout.isSymbol(c) -> say(tr("یک نماد تک‌نویسه بنویس.", "Type one plain character."))
                        else -> {
                            val all = symbols()
                            all[at] = c
                            symbol.setText("")
                            save(all)
                        }
                    }
                })
            })
            addView(card {
                addView(text(tr("از نو، مثل:", "Start again from:"), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
                addView(row(MirzaSymbolsLayout.Choice.entries.filter { it != MirzaSymbolsLayout.Choice.CUSTOM }.map { choice ->
                    textButton(tr(choice.fa, choice.en)) {
                        save((read(choice.engine, false) + read(choice.engine, true)).toCharArray())
                    }
                }))
            })
        }
        // Below the status bar and above the keyboard, like the other pages.
        val root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        draw()
    }

    override fun onStop() {
        // How often the editor was used, never which symbols.
        if (changed > 0) Monitoring.event(EDITED, mapOf("n" to changed))
        changed = 0
        super.onStop()
    }

    private fun say(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun read(preset: Int, second: Boolean) = MirzaSymbolsPresets.symbols(preset, persian, second)

    /** Both pages of the shown language as the keyboard has them now. */
    private fun symbols(): CharArray {
        val preset = MirzaSymbolsLayout.get(this).engine
        return (read(preset, false) + read(preset, true)).toCharArray()
    }

    private fun save(both: CharArray) {
        val all = MirzaSymbolsLayout.custom(this).toMutableList()
        // The other language keeps what it showed before «دلخواه» was chosen.
        val preset = MirzaSymbolsLayout.get(this).engine
        for (second in listOf(false, true)) {
            val other = MirzaSymbolsPresets.pageIndex(!persian, second)
            if (MirzaSymbolsLayout.get(this) != MirzaSymbolsLayout.Choice.CUSTOM) all[other] = MirzaSymbolsPresets.symbols(preset, !persian, second)
            val from = if (second) MirzaSymbolsPresets.PAGE_SLOTS else 0
            all[MirzaSymbolsPresets.pageIndex(persian, second)] = String(both, from, MirzaSymbolsPresets.PAGE_SLOTS)
        }
        MirzaSymbolsLayout.setCustom(this, all)
        if (MirzaSymbolsLayout.get(this) != MirzaSymbolsLayout.Choice.CUSTOM) {
            MirzaSymbolsLayout.set(this, MirzaSymbolsLayout.Choice.CUSTOM)
            Monitoring.event(MirzaSymbolsLayout.EVENT, MirzaSymbolsLayout.props(MirzaSymbolsLayout.Choice.CUSTOM))
        }
        changed++
        selected = null
        draw()
    }

    private fun tap(at: Int) {
        val first = selected
        if (first == null || first == at) {
            selected = if (first == null) at else null
            draw()
            return
        }
        val all = symbols()
        all[first] = all[at].also { all[at] = all[first] }
        save(all)
    }

    private fun draw() {
        val all = symbols()
        pages.removeAllViews()
        for (page in 0..1) {
            pages.addView(text(if (page == 0) tr("صفحه‌ی اول", "First page") else tr("صفحه‌ی دوم", "Second page"), MirzaTokens.Type.body1).apply { setPadding(0, dp(12), 0, dp(4)) })
            var at = page * MirzaSymbolsPresets.PAGE_SLOTS
            for (size in ROWS) {
                pages.addView(row(List(size) { key(all[at + it], at + it) }))
                at += size
            }
        }
    }

    /** One row of keys, left to right as on the keyboard, whatever the page's direction. */
    private fun row(views: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        gravity = Gravity.CENTER_HORIZONTAL
        for (view in views) addView(view, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    private fun key(c: Char, at: Int) = Button(this).apply {
        text = c.toString()
        textDirection = View.TEXT_DIRECTION_LTR
        isAllCaps = false
        textSize = 18f
        minWidth = 0
        minimumWidth = 0
        setPadding(0, 0, 0, 0)
        minimumHeight = dp(48)
        isSelected = at == selected
        backgroundTintList = ColorStateList.valueOf(if (at == selected) MirzaTokens.Accent.primary else MirzaTokens.background)
        setTextColor(if (at == selected) MirzaTokens.background else MirzaTokens.textPrimary)
        setOnClickListener { tap(at) }
    }

    companion object {
        const val EDITED = "keyboard_symbols_edited"
        private val ROWS = listOf(10, 10, 7)
    }
}

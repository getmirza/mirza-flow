package app.getmirza.keyboard.full

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Icon
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.UiStyle.styleOutlined
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.iconButton
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr

/**
 * «متن‌های آماده» (spec پ۱۲): the person's saved texts, each behind a short word. Typing the word offers the text in
 * the keyboard's bar. The list stays on this phone ([MirzaSavedTextStore], no backup); an IBAN or a card number is
 * shown masked here and in the bar.
 */
class MirzaSavedTextsActivity : Activity() {
    private val list by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private val texts by lazy { MirzaSavedTextStore.get(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background

        val shortcut = EditText(this).apply {
            styleOutlined()
            hint = tr("واژهٔ کوتاه (مثلاً «آدرس»)", "Short word (e.g. «adr»)")
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(MirzaSavedTexts.MAX_SHORTCUT))
        }
        val body = EditText(this).apply {
            styleOutlined()
            hint = tr("متن", "Text")
            minLines = 2
            filters = arrayOf(android.text.InputFilter.LengthFilter(MirzaSavedTexts.MAX_TEXT))
        }
        val page = scrollPage {
            addView(pageHeader(tr("متن‌های آماده", "Saved texts"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card {
                addView(text(tr("واژهٔ کوتاه را بنویس تا متن در نوار بالای کیبرد بیاید. «امروز» تاریخ امروز را می‌دهد. این متن‌ها فقط روی همین گوشی می‌مانند.", "Type the short word and the text shows in the keyboard's bar. «امروز» gives today's date. These texts stay on this phone."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
                addView(shortcut, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
                addView(body, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(primaryButton(tr("افزودن", "Add")) {
                    if (texts.add(shortcut.text.toString(), body.text.toString())) {
                        shortcut.setText("")
                        body.setText("")
                        draw()
                    } else {
                        Toast.makeText(this@MirzaSavedTextsActivity, tr("یک واژهٔ بی‌فاصله و یک متن بنویس.", "Write one word without spaces and a text."), Toast.LENGTH_SHORT).show()
                    }
                }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
            addView(card { addView(list) })
        }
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
        // The file is read in the background the first time: draw again once it is in.
        MirzaSavedTextStore.afterLoad { runOnUiThread { draw() } }
    }

    private fun draw() {
        if (isFinishing) return
        list.removeAllViews()
        val all = texts.all
        if (all.isEmpty()) {
            list.addView(text(tr("هنوز متنی نیست.", "No texts yet."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            return
        }
        all.forEachIndexed { i, item ->
            if (i > 0) list.addView(rowDivider(this))
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(text(item.shortcut, MirzaTokens.Type.body1))
                    val sensitive = MirzaSavedTexts.isSensitive(item.text)
                    addView(text(if (sensitive) MirzaSavedTexts.label(item.text, true) else item.text, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { maxLines = 2 })
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(iconButton(Icon.TRASH, tr("حذف ${item.shortcut}", "Delete ${item.shortcut}"), MirzaTokens.textSecondary) {
                    texts.remove(item)
                    draw()
                })
            })
        }
    }
}

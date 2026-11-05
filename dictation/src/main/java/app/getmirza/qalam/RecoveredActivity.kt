package app.getmirza.qalam

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Lists dictation texts that were recovered after an interruption, each with copy and delete. */
class RecoveredActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(list) })
        title = tr("دیکته‌های بازیابی‌شده", "Recovered dictations")
        render()
    }

    private fun render() {
        list.removeAllViews()
        val items = DictationRecovery.recoveredStore(this).list()
        if (items.isEmpty()) {
            list.addView(TextView(this).apply { text = tr("چیزی برای بازیابی نیست.", "Nothing to recover."); textSize = 16f; gravity = Gravity.CENTER })
            return
        }
        for ((id, text) in items) {
            list.addView(TextView(this).apply {
                this.text = text
                textSize = 16f
                setTextIsSelectable(true)
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setPadding(0, pad(), 0, pad() / 2)
            })
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(Button(this@RecoveredActivity).apply {
                    this.text = tr("کپی", "Copy")
                    setOnClickListener {
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("dictation", text))
                        Snack.show(this@RecoveredActivity, tr("کپی شد", "Copied"))
                    }
                })
                addView(Button(this@RecoveredActivity).apply {
                    this.text = tr("حذف", "Delete")
                    setOnClickListener {
                        DictationRecovery.recoveredStore(this@RecoveredActivity).remove(id)
                        render()
                    }
                })
            })
        }
    }

    private fun pad() = (12 * resources.displayMetrics.density).toInt()
}

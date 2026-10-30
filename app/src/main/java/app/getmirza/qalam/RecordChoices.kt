package app.getmirza.qalam

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.applyType

/**
 * "چه چیزی ضبط شود؟": the sheet that opens on a long press of the red button.
 * Three kinds of recording; the Activity says what each one starts.
 */
object RecordChoices {
    fun show(context: Context, onInPerson: () -> Unit, onOnline: () -> Unit, onCall: () -> Unit) {
        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        fun choice(icon: Int, title: String, hint: String, action: () -> Unit) = choiceRow(context, icon, title, hint) {
            dialog.dismiss()
            action()
        }

        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = topRounded(context)
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 24))
            addView(handle(context))
            addView(
                TextView(context).apply {
                    text = "چه چیزی ضبط شود؟"
                    applyType(MirzaTokens.Type.h6)
                    setTextColor(MirzaTokens.textPrimary)
                    setPadding(0, dp(context, 16), 0, dp(context, 8))
                },
            )
            addView(choice(R.drawable.ic_rec_person, "جلسهٔ حضوری", "میکروفون گوشی", onInPerson))
            addView(choice(R.drawable.ic_rec_online, "جلسهٔ آنلاین", "میت، بله، اسکای‌روم · صدای گوشی و میکروفون", onOnline))
            addView(choice(R.drawable.ic_rec_call, "تماس تلفنی", "صدای تماس و میکروفون", onCall))
        }
        dialog.setContentView(sheet)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
        dialog.show()
    }

    private fun choiceRow(context: Context, icon: Int, title: String, hint: String, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, 64)
        isClickable = true
        setOnClickListener { onClick() }
        addView(
            FrameLayout(context).apply {
                background = UiStyle.rect(MirzaTokens.neutral, dp(context, MirzaTokens.Radius.SHAPE))
                addView(
                    ImageView(context).apply {
                        setImageResource(icon)
                        setColorFilter(MirzaTokens.Accent.primary)
                    },
                    FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.CENTER),
                )
            },
            LinearLayout.LayoutParams(dp(context, 40), dp(context, 40)).apply { marginEnd = dp(context, 16) },
        )
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = title
                    applyType(MirzaTokens.Type.subtitle2)
                    setTextColor(MirzaTokens.textPrimary)
                })
                addView(TextView(context).apply {
                    text = hint
                    applyType(MirzaTokens.Type.caption)
                    setTextColor(MirzaTokens.textSecondary)
                })
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    private fun handle(context: Context) = View(context).apply {
        background = UiStyle.rect(MirzaTokens.grey600, dp(context, 2))
        layoutParams = LinearLayout.LayoutParams(dp(context, 40), dp(context, 4)).apply { gravity = Gravity.CENTER_HORIZONTAL }
    }

    private fun topRounded(context: Context) = GradientDrawable().apply {
        setColor(MirzaTokens.paper)
        val r = dp(context, MirzaTokens.Radius.CARD).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun dp(context: Context, value: Int) = UiStyle.px(context, value)
}

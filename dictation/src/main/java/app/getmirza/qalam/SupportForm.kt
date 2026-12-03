package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.ExecutorService

/**
 * Reaching support from inside an app (owner, 15 Nov): a message to the team (needs sign-in), Bale and email.
 * Shared by the full app's settings and the keyboard app's account page. The app name and version in the email
 * come from [AppIdentity].
 */
class SupportForm(private val activity: Activity, private val api: MirzaApi, private val io: ExecutorService) {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var messageField: EditText

    /** Opened from a failure's «گزارش» (alpha62): its code goes first in the message; the person writes the rest. */
    fun prefillCode(code: String) {
        val safe = UserErrors.safeCode(code) // the intent's extra is not trusted as it is
        val line = tr("کد خطا: $safe", "Error code: $safe")
        if (!messageField.text.contains(line)) messageField.setText("$line\n")
        messageField.setSelection(messageField.text.length)
        messageField.requestFocus()
    }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(activity.text(tr("مشکل یا پیشنهادی دارید؟ بنویسید؛ مستقیم به تیم میرزا می‌رسد.", "A problem or a suggestion? Write it; it goes straight to the Mirza team."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        val message = EditText(activity).apply {
            styleOutlined()
            hint = tr("پیام شما…", "Your message…")
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            filters = arrayOf(android.text.InputFilter.LengthFilter(2000))
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        val contact = EditText(activity).apply {
            styleOutlined()
            hint = tr("راه تماس با شما (اختیاری)", "How to reach you (optional)")
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
        }
        messageField = message
        addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(contact, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        lateinit var send: TextView
        send = activity.primaryButton(tr("ارسال پیام", "Send message")) {
            val text = message.text.toString().trim()
            if (text.isEmpty()) return@primaryButton Snack.show(activity, tr("اول پیام را بنویسید", "Write the message first"))
            if (!api.auth.isSignedIn) return@primaryButton Snack.show(activity, tr("برای ارسال از اپ وارد شوید، یا در بله پیام دهید", "Sign in to send from the app, or message us on Bale"))
            send.isEnabled = false
            io.execute {
                val result = runCatching { api.sendSupport(text, contact.text.toString(), device()) }
                main.post {
                    if (activity.isDestroyed) return@post
                    send.isEnabled = true
                    result.onSuccess { message.setText(""); Snack.show(activity, tr("پیام رسید؛ به‌زودی پاسخ می‌دهیم", "Message received; we'll reply soon")) }
                    result.onFailure { Snack.show(activity, tr("ارسال نشد؛ می‌توانید در بله پیام دهید", "Not sent; you can message us on Bale")) }
                }
            }
        }
        addView(send, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(activity.secondaryButton(tr("پیام در بله", "Message on Bale"), Icon.CHAT) { open(SUPPORT_BALE_URL) }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
            addView(activity.secondaryButton(tr("ایمیل", "Email"), Icon.MAIL) {
                val app = tr(AppIdentity.displayName.fa, AppIdentity.displayName.en)
                val body = "\n\n—\n$app ${AppIdentity.versionName} (${AppIdentity.versionCode}) · ${device()}"
                open("mailto:$SUPPORT_EMAIL?subject=${Uri.encode(tr("پشتیبانی $app", "$app support"))}&body=${Uri.encode(body)}")
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
    }

    private fun device() = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"

    private fun open(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Snack.show(activity, tr("برنامه‌ای برای باز کردن این پیوند پیدا نشد", "No app found to open this link")) }
    }

    private companion object {
        const val SUPPORT_BALE_URL = "https://ble.ir/mirzabenevis_bot"
        const val SUPPORT_EMAIL = "support@getmirza.ir"
    }
}

/**
 * «بررسی به‌روزرسانی» (owner, 9 Nov): while the app asks, a turning circle and «در حال بررسی…» show the tap was
 * taken, and the button cannot be tapped twice. [check] starts the look and calls its argument when the answer came.
 */
fun Activity.updateCheckRow(check: (done: () -> Unit) -> Unit): View {
    val spinner = ProgressBar(this).apply {
        isIndeterminate = true
        indeterminateTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.Accent.primary)
        visibility = View.GONE
    }
    lateinit var button: TextView
    button = textButton(tr("بررسی به‌روزرسانی", "Check for updates")) {
        if (!button.isEnabled) return@textButton
        button.isEnabled = false
        button.text = tr("در حال بررسی…", "Checking…")
        button.setTextColor(MirzaTokens.textSecondary)
        spinner.visibility = View.VISIBLE
        check {
            button.isEnabled = true
            button.text = tr("بررسی به‌روزرسانی", "Check for updates")
            button.setTextColor(MirzaTokens.Accent.primary)
            spinner.visibility = View.GONE
        }
    }
    return LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(spinner, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        addView(button)
    }
}

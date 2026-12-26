package app.getmirza.keyboard.full

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat
import app.getmirza.qalam.tr

/**
 * A warning before a bank card is given away (owner, 26 Dec 2026). The keyboard cannot see a page's address, but it
 * sees that a card number was written, and where: in a browser (a copied gateway behind a text-message link) or in an
 * app that no store installed (the fake «ابلاغیه» apps). Looked at on the phone only; nothing is kept or sent.
 */
object MirzaCardGuard {
    enum class Reason { BROWSER, OUTSIDE_STORE, BROWSER_PASSWORD }

    fun isBrowser(app: String) = app in BROWSERS

    private val BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "com.sec.android.app.sbrowser", "org.mozilla.firefox",
        "com.microsoft.emmx", "com.opera.browser", "com.opera.mini.native", "com.brave.browser",
        "com.mi.globalbrowser", "com.duckduckgo.mobile.android", "com.kiwibrowser.browser",
        "org.mozilla.fenix", "org.mozilla.focus", "com.vivaldi.browser", "com.yandex.browser", "com.chrome.dev",
        "com.chrome.canary", "com.opera.gx", "com.UCMobile.intl", "org.chromium.chrome", "com.mi.browser",
    )
    private val STORES = setOf(
        "com.farsitel.bazaar", "ir.mservices.market", "com.android.vending", "com.sec.android.app.samsungapps",
        "com.xiaomi.mipicks", "com.xiaomi.market", "com.huawei.appmarket",
    )

    /** [text] (what stands before the cursor) ends with a bank card number: 16 digits, Iranian range, Luhn. */
    fun endsWithCard(text: CharSequence): Boolean {
        val digits = StringBuilder()
        var i = text.length - 1
        while (i >= 0 && digits.length <= 16) {
            val c = text[i--]
            val d = Character.digit(c, 10) // Persian and Arabic digits too
            if (d >= 0) digits.append(d) else if (c != ' ' && c != '-' && c != '\u200c' && c != '\u200e' && c != '\u200f') break
        }
        if (digits.length != 16) return false
        digits.reverse()
        if (digits[0] != '5' && digits[0] != '6') return false
        var sum = 0
        for (k in 0 until 16) {
            var v = digits[k] - '0'
            if (k % 2 == 0) { v *= 2; if (v > 9) v -= 9 }
            sum += v
        }
        return sum % 10 == 0
    }

    /**
     * The name of an app that no store installed and that may read the screen (accessibility) or the notifications,
     * where one-time passwords arrive; null when there is none. Mirza's own apps do not count.
     */
    fun reader(context: Context): String? = runCatching {
        val screen = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .mapNotNull { it.resolveInfo?.serviceInfo?.packageName }
        val notes = NotificationManagerCompat.getEnabledListenerPackages(context)
        (screen + notes).firstOrNull { !it.startsWith("app.getmirza.") && reason(context, it) == Reason.OUTSIDE_STORE }?.let { app ->
            context.packageManager.getApplicationInfo(app, 0).loadLabel(context.packageManager).toString()
        }
    }.getOrNull()

    /** [name] is what [reader] found. */
    fun readerMessage(name: String): String = tr(
        "«$name» از فروشگاه نصب نشده و می‌تواند صفحه یا پیامک رمز تو را بخواند. اگر آن را نمی‌شناسی، حذفش کن.",
        "No store installed “$name”, and it can read your screen or your password messages. Remove it if you do not know it.",
    )

    /** Why a card number written in [app] is worth a warning, or null. An app Android will not describe gets none. */
    fun reason(context: Context, app: String): Reason? {
        if (app == context.packageName) return null
        if (app in BROWSERS) return Reason.BROWSER
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(app, 0)
            if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) return null
            val installer = if (Build.VERSION.SDK_INT >= 30) {
                pm.getInstallSourceInfo(app).installingPackageName
            } else {
                @Suppress("DEPRECATION") pm.getInstallerPackageName(app)
            }
            if (installer in STORES) null else Reason.OUTSIDE_STORE
        }.getOrNull()
    }

    fun message(reason: Reason): String = when (reason) {
        Reason.BROWSER -> tr(
            "پیش از رمز دوم، نشانی صفحه را ببین: درگاه بانک به shaparak.ir ختم می‌شود.",
            "Before the second password, check the address: a bank gateway ends in shaparak.ir.",
        )
        Reason.BROWSER_PASSWORD -> tr(
            "پیش از نوشتن رمز، نشانی صفحه را ببین. اگر از لینک پیامک آمده‌ای، رمز ننویس.",
            "Before typing a password, check the address. If a text-message link brought you here, do not type it.",
        )
        Reason.OUTSIDE_STORE -> tr(
            "این برنامه از فروشگاه نصب نشده. اگر لینکش با پیامک آمده، رمز ننویس.",
            "No store installed this app. If its link came by text message, do not type a password.",
        )
    }
}

/** The warning as one row over the top bar; «×» gives the bar back. */
class MirzaCardWarningRow(context: Context, private val onClose: () -> Unit) {
    private val words = TextView(context).apply {
        textSize = 12f
        maxLines = 2
        gravity = Gravity.CENTER
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        setTextColor(Color.BLACK)
    }

    val view: View = LinearLayout(context).apply {
        visibility = View.GONE
        isClickable = true
        setBackgroundColor(Color.rgb(255, 213, 79))
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(
            TextView(context).apply {
                text = "×"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.BLACK)
                contentDescription = tr("بستن هشدار", "Close the warning")
                tag = CLOSE_TAG
                setOnClickListener { hide(); onClose() }
            },
            LinearLayout.LayoutParams((40 * context.resources.displayMetrics.density).toInt(), LinearLayout.LayoutParams.MATCH_PARENT),
        )
    }

    val message: String? get() = words.text.toString().takeIf { view.visibility == View.VISIBLE }

    fun show(message: String) {
        words.text = message
        view.visibility = View.VISIBLE
    }

    fun hide() {
        view.visibility = View.GONE
    }

    companion object {
        const val CLOSE_TAG = "mirza_card_warning_close"
    }
}

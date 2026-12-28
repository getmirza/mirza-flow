package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import app.getmirza.qalam.AppLog
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.Snack
import app.getmirza.qalam.tr
import com.anysoftkeyboard.mirza.MirzaDiag
import java.util.concurrent.Executors

/**
 * «ارسال گزارش مشکل» (owner, 14 Dec 2026), from the keyboard's «بیشتر» row and from Settings: the consent text, then
 * the report ([MirzaDiagLog]) goes out only through the app the person picks, as «فرستادن فایل گزارش» does
 * (DiagnosticLogRows). No server endpoint takes it without the account: `/dictation/telemetry` logs the account id with
 * the body and `/dictation/quality` refuses any other kind (keyboard/QUALITY_TELEMETRY.md).
 */
class MirzaDiagReportActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var acting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MirzaDiagLog.install(this)
        val empty = MirzaDiag.snapshot().count == 0
        val dialog = if (!MirzaDiagLog.recording && empty) {
            MirzaDialog.show(this, TITLE, "$OFF\n\n$WHAT\n\n$NOT", listOf(
                DialogButton(tr("انصراف", "Cancel")),
                DialogButton(tr("روشن کن", "Turn on"), DialogButton.Style.PRIMARY) { turnOn() },
            ))
        } else {
            MirzaDialog.show(this, TITLE, "$WHY\n\n$WHAT\n\n$NOT\n\n$SEND", listOf(
                DialogButton(tr("انصراف", "Cancel")),
                DialogButton(tr("ارسال", "Send"), DialogButton.Style.PRIMARY) { send() },
            ))
        }
        // The button's action runs after the dismiss: decide on the next turn of the main loop.
        dialog.setOnDismissListener { window.decorView.post { if (!acting && !isFinishing) finish() } }
    }

    private fun turnOn() {
        Prefs(this).debugLog = true
        AppLog.fileEnabled = true
        Snack.show(applicationContext, tr("روشن شد. مشکل را یک بار دیگر پیش بیاورید و دوباره «ارسال گزارش مشکل» را بزنید.", "Turned on. Make the problem happen once more, then tap “Report a problem” again."), long = true)
        finish()
    }

    private fun send() {
        acting = true
        val app = applicationContext
        Executors.newSingleThreadExecutor().execute {
            val file = runCatching { MirzaDiagLog.writeReport(app) }.getOrNull()
            main.post {
                if (isDestroyed) return@post
                if (file == null) {
                    Snack.show(app, tr("هنوز رویدادی ثبت نشده است.", "Nothing has been recorded yet."))
                    return@post finish()
                }
                val uri = runCatching { FileProvider.getUriForFile(this, "$packageName.logs", file) }.getOrNull()
                if (uri == null) {
                    Snack.show(app, tr("گزارش فرستاده نشد.", "The report couldn't be sent."))
                    return@post finish()
                }
                val share = Intent(Intent.ACTION_SEND)
                    .setType("application/json")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
                    .putExtra(Intent.EXTRA_SUBJECT, tr("گزارش مشکل کیبورد میرزا", "Mirza keyboard problem report"))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { startActivity(Intent.createChooser(share, TITLE)) }
                    .onFailure { Snack.show(app, tr("برنامه‌ای برای فرستادن پیدا نشد.", "No app found to send it.")) }
                finish()
            }
        }
    }

    companion object {
        const val SUPPORT_EMAIL = "support@getmirza.ir"
        val TITLE get() = tr("ارسال گزارش مشکل", "Report a problem")
        val WHY get() = tr(
            "این گزارش برای پیدا کردن علت ضربه‌ای است که حرف دیگری نوشت، پنجره‌ای که باز ماند یا دکمه‌ی پنهان کردنی که کار نکرد. فقط وقتی «ارسال» را بزنید از گوشی بیرون می‌رود.",
            "This report helps find why a tap typed another key, a popup stayed open, or the hide button did nothing. It leaves the phone only when you tap “Send”.",
        )
        val WHAT get() = tr(
            "در گزارش هست: آخرین ۲۰۰۰ رویداد کیبورد؛ برای هر ضربه، نوع کلید (حرف، عدد، نشانه یا کلید کاری مثل فاصله و پاک کردن)، اینکه کلید زیر انگشت همان کلیدی بود که نوشته شد یا نه، فاصله‌ی ضربه از وسط کلید، زمان، فشار و اندازه‌ی لمس؛ باز و بسته شدن پنجره‌های کیبورد، دکمه‌ی پنهان کردن، تغییر زبان و صفحه، دیکته و حالت کم‌مصرف؛ نسخه‌ی کیبورد، مدل گوشی و نسخه‌ی اندروید.",
            "In the report: the keyboard's last 2000 events; for each tap, the kind of key (letter, digit, sign, or a key like space or delete), whether the key under the finger is the one that was typed, how far from the key's centre the tap was, its time, pressure and touch size; popups opening and closing, the hide button, language and page changes, dictation and power saving; the keyboard's version, the phone model and the Android version.",
        )
        val NOT get() = tr(
            "در گزارش نیست: هیچ متنی که نوشته‌اید، اینکه کدام حرف یا عدد را زدید، پیشنهادها، مسیر تایپ کشیدنی، نام برنامه‌ای که در آن نوشتید، نام و حساب شما. در کادر رمز، کد، کارت، تلفن و ایمیل و در حالت خصوصی چیزی ثبت نمی‌شود.",
            "Not in the report: any text you wrote, which letter or digit you typed, suggestions, swipe paths, the app you typed in, your name or account. Nothing is recorded in password, code, card, phone or e-mail fields, or in private mode.",
        )
        val SEND get() = tr(
            "پس از «ارسال»، خودتان برنامه‌ای را برای فرستادن انتخاب می‌کنید (مثلاً ایمیل یا بله). نشانی یا نام کاربری شما در آن برنامه همراه پیام به تیم میرزا می‌رسد.",
            "After “Send” you pick the app to send it with (e-mail or Bale, for example). Your address or user name in that app reaches the Mirza team with it.",
        )
        val OFF get() = tr(
            "ثبت رویدادهای کیبورد خاموش است، پس گزارشی برای فرستادن نیست. با «روشن کن»، کیبورد از این پس این رویدادها را فقط روی همین گوشی نگه می‌دارد. سپس مشکل را یک بار دیگر پیش بیاورید و دوباره «ارسال گزارش مشکل» را بزنید. «ثبت گزارش عیب‌یابی» در «پشتیبانی» تنظیمات آن را خاموش می‌کند و رویدادها پاک می‌شود.",
            "Recording the keyboard's events is off, so there is no report to send. “Turn on” keeps these events on this phone only, from now on. Then make the problem happen once more and tap “Report a problem” again. “Keep a diagnostic log” under Support in Settings turns it off, and the events are deleted.",
        )
    }
}
